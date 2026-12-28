package com.example.football

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.ai.BackendChatHistoryTurn
import com.example.ai.BackendChatResult
import com.example.ai.NeonAiEngine
import com.example.football.ui.FootballFeedMode
import com.example.model.NeonMembershipTier
import com.example.model.NeonPersona
import com.example.model.RoutingMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

/**
 * ViewModel powering Neon Football Kingdom.
 * Reuses the existing keyless [NeonAiEngine] for the text-only AI Football Coach.
 */
class FootballKingdomViewModel(
    private val aiEngine: NeonAiEngine = NeonAiEngine(),
    initialRepository: FootballKingdomRepository = InMemoryFootballKingdomStorage()
) : ViewModel() {

    private var repository: FootballKingdomRepository = initialRepository
    private var storageAttached = false
    private var footballDataClient: FootballDataClient = FootballDataClient(rawBaseUrl = "")
    private var matchesJob: Job? = null
    private var matchEventsJob: Job? = null
    private var authorizeQuotaHook: (suspend (requestId: String) -> String?)? = null
    private var releaseQuotaHook: (suspend (requestId: String) -> Unit)? = null
    private var proxyCoachHook: (suspend (prompt: String, systemInstruction: String, history: List<BackendChatHistoryTurn>, requestId: String) -> BackendChatResult)? = null

    private val _selectedCompetition = MutableStateFlow("PL")
    val selectedCompetition: StateFlow<String> = _selectedCompetition.asStateFlow()

    private val _feedMode = MutableStateFlow(FootballFeedMode.FIXTURES)
    val feedMode: StateFlow<FootballFeedMode> = _feedMode.asStateFlow()

    private val _selectedSeason = MutableStateFlow("current")
    val selectedSeason: StateFlow<String> = _selectedSeason.asStateFlow()

    private val _matchesUiState = MutableStateFlow<FootballMatchesUiState>(FootballMatchesUiState.Idle)
    val matchesUiState: StateFlow<FootballMatchesUiState> = _matchesUiState.asStateFlow()

    private val _expandedMatchId = MutableStateFlow<Int?>(null)
    val expandedMatchId: StateFlow<Int?> = _expandedMatchId.asStateFlow()

    private val _matchEventsState = MutableStateFlow<MatchEventsUiState>(MatchEventsUiState.Idle)
    val matchEventsState: StateFlow<MatchEventsUiState> = _matchEventsState.asStateFlow()

    private val _uiState = MutableStateFlow<FootballKingdomUiState>(FootballKingdomUiState.Loading)
    val uiState: StateFlow<FootballKingdomUiState> = _uiState.asStateFlow()

    private val _coachMessages = MutableStateFlow<List<CoachChatMessage>>(
        listOf(
            CoachChatMessage(
                id = "coach_welcome",
                isUser = false,
                text = "Welcome to Neon Football Kingdom. I'm your text-based AI Football Coach powered by Neon AI. Ask me for a personalized drill plan, weak-foot workout, tactical advice, or rules breakdown. Note: I provide text coaching only and cannot analyze video clips."
            )
        )
    )
    val coachMessages: StateFlow<List<CoachChatMessage>> = _coachMessages.asStateFlow()

    private val _coachState = MutableStateFlow<CoachUiState>(CoachUiState.Idle)
    val coachState: StateFlow<CoachUiState> = _coachState.asStateFlow()

    init {
        loadFromRepository()
    }

    fun attachStorage(context: Context) {
        if (storageAttached) return
        repository = SharedPreferencesFootballKingdomStorage(context.applicationContext)
        storageAttached = true
        loadFromRepository()
    }

    fun attachFootballDataClient(client: FootballDataClient) {
        footballDataClient = client
    }

    fun attachQuotaHooks(
        authorize: suspend (requestId: String) -> String?,
        release: suspend (requestId: String) -> Unit
    ) {
        authorizeQuotaHook = authorize
        releaseQuotaHook = release
    }

    fun attachProxyCoachHook(
        proxy: suspend (
            prompt: String,
            systemInstruction: String,
            history: List<BackendChatHistoryTurn>,
            requestId: String
        ) -> BackendChatResult
    ) {
        proxyCoachHook = proxy
    }

    fun selectCompetition(code: String) {
        if (_selectedCompetition.value == code && _matchesUiState.value !is FootballMatchesUiState.Idle) return
        _selectedCompetition.value = code
        _expandedMatchId.value = null
        _matchEventsState.value = MatchEventsUiState.Idle
        refreshMatchesFeed(forceRefresh = false)
    }

    fun selectFeedMode(mode: FootballFeedMode) {
        if (_feedMode.value == mode && _matchesUiState.value !is FootballMatchesUiState.Idle) return
        _feedMode.value = mode
        _expandedMatchId.value = null
        _matchEventsState.value = MatchEventsUiState.Idle
        refreshMatchesFeed(forceRefresh = false)
    }

    fun selectSeason(season: String) {
        if (_selectedSeason.value == season && _matchesUiState.value !is FootballMatchesUiState.Idle) return
        _selectedSeason.value = season
        _expandedMatchId.value = null
        _matchEventsState.value = MatchEventsUiState.Idle
        if (season != "current" && (_feedMode.value == FootballFeedMode.LIVE || _feedMode.value == FootballFeedMode.STANDINGS)) {
            _feedMode.value = FootballFeedMode.RESULTS
        }
        refreshMatchesFeed(forceRefresh = false)
    }

    fun toggleMatchEvents(matchId: Int) {
        if (matchId <= 0) return
        if (_expandedMatchId.value == matchId) {
            _expandedMatchId.value = null
            _matchEventsState.value = MatchEventsUiState.Idle
            return
        }
        _expandedMatchId.value = matchId
        matchEventsJob?.cancel()
        _matchEventsState.value = MatchEventsUiState.Loading(matchId)
        val comp = _selectedCompetition.value
        matchEventsJob = viewModelScope.launch {
            when (val res = footballDataClient.getMatchEvents(comp, matchId)) {
                is FootballDataResult.Success ->
                    _matchEventsState.value = MatchEventsUiState.Loaded(res.data)
                is FootballDataResult.NotConfigured ->
                    _matchEventsState.value = MatchEventsUiState.Error(matchId, res.message)
                is FootballDataResult.Failure ->
                    _matchEventsState.value = MatchEventsUiState.Error(matchId, res.message)
            }
        }
    }

    fun refreshMatchesFeed(forceRefresh: Boolean = false) {
        matchesJob?.cancel()
        val comp = _selectedCompetition.value
        val mode = _feedMode.value
        val season = _selectedSeason.value
        _matchesUiState.value = FootballMatchesUiState.Loading
        matchesJob = viewModelScope.launch {
            if (mode == FootballFeedMode.STANDINGS && season == "current") {
                when (val result = footballDataClient.getStandings(comp, forceRefresh = forceRefresh)) {
                    is FootballDataResult.Success ->
                        _matchesUiState.value = FootballMatchesUiState.LoadedStandings(result.data)
                    is FootballDataResult.NotConfigured ->
                        _matchesUiState.value = FootballMatchesUiState.NotConfigured(result.message)
                    is FootballDataResult.Failure ->
                        _matchesUiState.value = FootballMatchesUiState.Error(result.message)
                }
            } else {
                when (
                    val result = footballDataClient.getMatches(
                        competitionCode = comp,
                        status = mode.wireStatus,
                        season = season,
                        forceRefresh = forceRefresh
                    )
                ) {
                    is FootballDataResult.Success ->
                        _matchesUiState.value = FootballMatchesUiState.LoadedMatches(result.data)
                    is FootballDataResult.NotConfigured ->
                        _matchesUiState.value = FootballMatchesUiState.NotConfigured(result.message)
                    is FootballDataResult.Failure ->
                        _matchesUiState.value = FootballMatchesUiState.Error(result.message)
                }
            }
        }
    }

    fun reload() {
        _uiState.value = FootballKingdomUiState.Loading
        loadFromRepository()
    }

    private fun loadFromRepository() {
        runCatching {
            val progress = repository.loadProgress()
            val today = FootballKingdomEngine.todayIso()
            val currentTab = (_uiState.value as? FootballKingdomUiState.Ready)?.selectedTab ?: KingdomTab.HOME
            val currentFilter = (_uiState.value as? FootballKingdomUiState.Ready)?.selectedSkillFilter
            val currentQuiz = (_uiState.value as? FootballKingdomUiState.Ready)?.quizSession
                ?: QuizSessionState(questions = FootballKingdomCatalog.quizQuestions.shuffled().take(5))
            FootballKingdomUiState.Ready(
                progress = progress,
                rankSummary = FootballKingdomEngine.rankSummaryFor(progress.totalXp),
                dailyChallenges = FootballKingdomCatalog.dailyChallengesForDate(today),
                todayDateIso = today,
                badges = FootballKingdomEngine.evaluateBadges(progress),
                titles = FootballKingdomEngine.evaluateTitles(progress),
                selectedTab = currentTab,
                selectedSkillFilter = currentFilter,
                quizSession = currentQuiz
            )
        }.onSuccess { ready ->
            _uiState.value = ready
        }.onFailure { err ->
            _uiState.value = FootballKingdomUiState.Error(
                err.localizedMessage ?: "Unable to load Football Kingdom progress."
            )
        }
    }

    private fun persistAndEmit(
        updated: FootballPlayerProgress,
        message: String? = null,
        quizSession: QuizSessionState? = null
    ) {
        val current = _uiState.value as? FootballKingdomUiState.Ready ?: return
        runCatching {
            repository.saveProgress(updated)
        }.onFailure { err ->
            _uiState.value = current.copy(
                statusMessage = "Failed to save locally: ${err.localizedMessage ?: "storage error"}"
            )
            return
        }
        val today = FootballKingdomEngine.todayIso()
        _uiState.value = current.copy(
            progress = updated,
            rankSummary = FootballKingdomEngine.rankSummaryFor(updated.totalXp),
            dailyChallenges = FootballKingdomCatalog.dailyChallengesForDate(today),
            todayDateIso = today,
            badges = FootballKingdomEngine.evaluateBadges(updated),
            titles = FootballKingdomEngine.evaluateTitles(updated),
            quizSession = quizSession ?: current.quizSession,
            statusMessage = message
        )
    }

    fun selectTab(tab: KingdomTab) {
        val current = _uiState.value as? FootballKingdomUiState.Ready ?: return
        _uiState.value = current.copy(selectedTab = tab, statusMessage = null)
        if (tab == KingdomTab.MATCHES && _matchesUiState.value is FootballMatchesUiState.Idle) {
            refreshMatchesFeed()
        }
    }

    fun selectSkillFilter(path: ProgressionPath?) {
        val current = _uiState.value as? FootballKingdomUiState.Ready ?: return
        _uiState.value = current.copy(selectedSkillFilter = path)
    }

    fun clearStatusMessage() {
        val current = _uiState.value as? FootballKingdomUiState.Ready ?: return
        _uiState.value = current.copy(statusMessage = null)
    }

    fun updateProfile(name: String, position: String, preferredFoot: String) {
        val current = _uiState.value as? FootballKingdomUiState.Ready ?: return
        val cleanName = name.trim().ifBlank { "Rising Star" }.take(28)
        val cleanPos = position.trim().ifBlank { "Midfielder" }.take(24)
        val cleanFoot = preferredFoot.trim().ifBlank { "Right" }.take(12)
        val updated = current.progress.copy(
            playerName = cleanName,
            preferredPosition = cleanPos,
            preferredFoot = cleanFoot
        )
        persistAndEmit(updated, message = "Player profile updated")
    }

    fun equipTitle(titleId: String) {
        val current = _uiState.value as? FootballKingdomUiState.Ready ?: return
        val target = current.titles.firstOrNull { it.id == titleId && it.isUnlocked } ?: return
        persistAndEmit(
            current.progress.copy(equippedTitleId = target.id),
            message = "Equipped title: ${target.label}"
        )
    }

    fun completeSkillDrill(skill: FootballSkill, trainingSummary: String? = null) {
        val current = _uiState.value as? FootballKingdomUiState.Ready ?: return
        val oldRank = current.rankSummary.currentRank
        val updated = FootballKingdomEngine.completeSkill(current.progress, skill)
        val newRank = FootballKingdomEngine.rankForXp(updated.totalXp)
        val summarySuffix = trainingSummary?.takeIf { it.isNotBlank() }?.let { " • $it" }.orEmpty()
        val note = if (newRank != oldRank) {
            "+${skill.xpReward} XP • Ranked up to ${newRank.title}!$summarySuffix"
        } else {
            "+${skill.xpReward} XP • ${skill.name}$summarySuffix"
        }
        persistAndEmit(updated, message = note)
    }

    fun claimDailyChallenge(challenge: DailyChallenge) {
        val current = _uiState.value as? FootballKingdomUiState.Ready ?: return
        if (FootballKingdomEngine.isChallengeClaimed(current.progress, challenge)) {
            _uiState.value = current.copy(statusMessage = "Already claimed today")
            return
        }
        val oldRank = current.rankSummary.currentRank
        val updated = FootballKingdomEngine.completeDailyChallenge(current.progress, challenge)
        val newRank = FootballKingdomEngine.rankForXp(updated.totalXp)
        val note = if (newRank != oldRank) {
            "+${challenge.xpReward} XP • Promoted to ${newRank.title}!"
        } else {
            "Challenge cleared! +${challenge.xpReward} XP"
        }
        persistAndEmit(updated, message = note)
    }

    fun startNewQuiz(difficulty: QuizDifficulty = QuizDifficulty.MIXED) {
        val current = _uiState.value as? FootballKingdomUiState.Ready ?: return
        val nextSession = QuizSessionState(
            questions = FootballKingdomCatalog.questionsForQuiz(difficulty),
            difficulty = difficulty
        )
        _uiState.value = current.copy(quizSession = nextSession, statusMessage = null)
    }

    fun selectQuizOption(optionIndex: Int) {
        val current = _uiState.value as? FootballKingdomUiState.Ready ?: return
        val session = current.quizSession
        if (session.isFinished || session.selectedOptionIndex != null) return
        val activeQuestion = session.questions.getOrNull(session.currentIndex) ?: return
        if (optionIndex !in activeQuestion.options.indices) return
        val isCorrect = optionIndex == activeQuestion.correctIndex
        _uiState.value = current.copy(
            quizSession = session.copy(
                selectedOptionIndex = optionIndex,
                correctCount = if (isCorrect) session.correctCount + 1 else session.correctCount
            )
        )
    }

    fun advanceQuiz() {
        val current = _uiState.value as? FootballKingdomUiState.Ready ?: return
        val session = current.quizSession
        if (session.isFinished || session.selectedOptionIndex == null) return
        val nextIdx = session.currentIndex + 1
        if (nextIdx < session.questions.size) {
            _uiState.value = current.copy(
                quizSession = session.copy(
                    currentIndex = nextIdx,
                    selectedOptionIndex = null
                )
            )
        } else {
            val (updatedProgress, earnedXp) = FootballKingdomEngine.recordQuizResult(
                progress = current.progress,
                correctCount = session.correctCount,
                totalQuestions = session.questions.size
            )
            persistAndEmit(
                updated = updatedProgress,
                message = "Quiz finished! +$earnedXp XP added to Football Genius",
                quizSession = session.copy(isFinished = true, earnedXp = earnedXp)
            )
        }
    }

    fun resetAllProgress() {
        runCatching {
            repository.resetProgress()
        }.onSuccess {
            val fresh = FootballPlayerProgress()
            val today = FootballKingdomEngine.todayIso()
            val current = _uiState.value as? FootballKingdomUiState.Ready
            _uiState.value = FootballKingdomUiState.Ready(
                progress = fresh,
                rankSummary = FootballKingdomEngine.rankSummaryFor(0),
                dailyChallenges = FootballKingdomCatalog.dailyChallengesForDate(today),
                todayDateIso = today,
                badges = FootballKingdomEngine.evaluateBadges(fresh),
                titles = FootballKingdomEngine.evaluateTitles(fresh),
                selectedTab = current?.selectedTab ?: KingdomTab.HOME,
                quizSession = QuizSessionState(
                    questions = FootballKingdomCatalog.quizQuestions.shuffled().take(5)
                ),
                statusMessage = "Progress reset locally"
            )
        }.onFailure { err ->
            val current = _uiState.value as? FootballKingdomUiState.Ready ?: return@onFailure
            _uiState.value = current.copy(
                statusMessage = "Could not reset: ${err.localizedMessage ?: "error"}"
            )
        }
    }

    fun askCoach(
        question: String,
        membershipTier: NeonMembershipTier = NeonMembershipTier.FREE,
        preferences: List<String> = emptyList()
    ) {
        val clean = question.trim()
        if (clean.isEmpty() || _coachState.value is CoachUiState.Thinking) return
        val progress = (_uiState.value as? FootballKingdomUiState.Ready)?.progress
            ?: FootballPlayerProgress()

        val requestId = "coach_${UUID.randomUUID().toString().take(12)}"
        _coachState.value = CoachUiState.Thinking()

        viewModelScope.launch {
            var quotaReserved = false
            var completed = false
            try {
                val prompt = FootballKingdomEngine.buildCoachContextPrompt(progress, clean, preferences)
                val coachTurns = _coachMessages.value
                    .filter { it.id != "coach_welcome" }
                    .takeLast(12)
                    .map { msg ->
                        BackendChatHistoryTurn(
                            role = if (msg.isUser) "user" else "model",
                            text = msg.text
                        )
                    }
                val proxy = proxyCoachHook
                if (proxy != null) {
                    val userMsg = CoachChatMessage(
                        id = "u_${UUID.randomUUID().toString().take(8)}",
                        isUser = true,
                        text = clean
                    )
                    val previousMessages = _coachMessages.value
                    _coachMessages.value = previousMessages + userMsg
                    when (val proxyResult = proxy(
                        prompt,
                        NeonPersona.SOCCER.systemInstruction,
                        coachTurns,
                        requestId
                    )) {
                        is BackendChatResult.Success -> {
                            completed = true
                            _coachMessages.value = _coachMessages.value + CoachChatMessage(
                                id = "c_${UUID.randomUUID().toString().take(8)}",
                                isUser = false,
                                text = proxyResult.text.trim(),
                                engineLabel = proxyResult.model
                            )
                            _coachState.value = CoachUiState.Idle
                            return@launch
                        }

                        is BackendChatResult.QuotaExceeded -> {
                            _coachMessages.value = previousMessages
                            _coachState.value = CoachUiState.Error(proxyResult.message)
                            return@launch
                        }

                        is BackendChatResult.AuthRejected -> {
                            _coachMessages.value = previousMessages
                            _coachState.value = CoachUiState.Error(proxyResult.message)
                            return@launch
                        }

                        is BackendChatResult.Failure -> {
                            _coachState.value = CoachUiState.Error(proxyResult.message)
                            return@launch
                        }

                        is BackendChatResult.NotConfigured -> {
                            _coachMessages.value = previousMessages
                        }
                    }
                }

                val denyMessage = authorizeQuotaHook?.invoke(requestId)
                if (denyMessage != null) {
                    _coachState.value = CoachUiState.Error(denyMessage)
                    return@launch
                }
                quotaReserved = true

                val priorHistory = buildCoachHistory(_coachMessages.value)
                val userMsg = CoachChatMessage(
                    id = "u_${UUID.randomUUID().toString().take(8)}",
                    isUser = true,
                    text = clean
                )
                _coachMessages.value = _coachMessages.value + userMsg

                val result = aiEngine.streamChatTurn(
                    history = priorHistory,
                    userText = prompt,
                    attachedImage = null,
                    persona = NeonPersona.SOCCER,
                    routingMode = RoutingMode.AUTO_FAILOVER,
                    membershipTier = membershipTier,
                    researchNotes = null,
                    onStatusChange = { _, _, _ -> },
                    onChunkText = { partial, _, _, _ ->
                        _coachState.value = CoachUiState.Thinking(partialText = partial)
                    }
                )
                val reply = result.value.trim()
                if (reply.isBlank()) {
                    releaseQuotaHook?.invoke(requestId)
                    _coachState.value = CoachUiState.Error("Coach returned an empty response. Try again.")
                    return@launch
                }
                completed = true
                _coachMessages.value = _coachMessages.value + CoachChatMessage(
                    id = "c_${UUID.randomUUID().toString().take(8)}",
                    isUser = false,
                    text = reply,
                    engineLabel = result.engineUsed.displayName
                )
                _coachState.value = CoachUiState.Idle
            } catch (e: CancellationException) {
                if (quotaReserved && !completed) {
                    withContext(NonCancellable) {
                        releaseQuotaHook?.invoke(requestId)
                    }
                }
                throw e
            } catch (e: Exception) {
                if (quotaReserved && !completed) {
                    releaseQuotaHook?.invoke(requestId)
                }
                _coachState.value = CoachUiState.Error(
                    e.localizedMessage ?: "Unable to reach AI Football Coach right now. Check connection and retry."
                )
            }
        }
    }

    fun clearCoachHistory() {
        _coachMessages.value = listOf(WELCOME_MESSAGE)
        _coachState.value = CoachUiState.Idle
    }

    fun clearCoachError() {
        if (_coachState.value is CoachUiState.Error) {
            _coachState.value = CoachUiState.Idle
        }
    }

    companion object {
        private const val WELCOME_ID = "coach_welcome"
        private const val MAX_COACH_HISTORY_TURNS = 10
        private val WELCOME_MESSAGE = CoachChatMessage(
            id = WELCOME_ID,
            isUser = false,
            text = "Welcome to Neon Football Kingdom. I'm your text-based AI Football Coach powered by Neon AI. Ask me for a personalized drill plan, weak-foot workout, tactical advice, or rules breakdown. Note: I provide text coaching only and cannot analyze video clips."
        )

        internal fun buildCoachHistory(
            messages: List<CoachChatMessage>
        ): List<com.google.firebase.ai.type.Content> =
            messages
                .asSequence()
                .filter { it.id != WELCOME_ID && it.text.isNotBlank() }
                .toList()
                .takeLast(MAX_COACH_HISTORY_TURNS)
                .map { msg ->
                    com.google.firebase.ai.type.content(if (msg.isUser) "user" else "model") {
                        text(msg.text)
                    }
                }
    }
}
