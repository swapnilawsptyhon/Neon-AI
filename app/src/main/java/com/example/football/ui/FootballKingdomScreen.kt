package com.example.football.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.WorkspacePremium
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.ai.BackendChatHistoryTurn
import com.example.ai.BackendChatResult
import com.example.football.CoachChatMessage
import com.example.football.CoachUiState
import com.example.football.FootballDataClient
import com.example.football.FootballKingdomCatalog
import com.example.football.FootballKingdomEngine
import com.example.football.FootballKingdomUiState
import com.example.football.FootballKingdomViewModel
import com.example.football.FootballMatchesUiState
import com.example.football.FootballPlayerProgress
import com.example.football.KingdomTab
import com.example.football.QuizDifficulty
import com.example.football.ProgressionPath
import com.example.model.NeonMembershipTier
import com.example.quota.NeonQuotaState

@Composable
fun FootballKingdomScreen(
    onClose: () -> Unit,
    membershipTier: NeonMembershipTier = NeonMembershipTier.FREE,
    modifier: Modifier = Modifier,
    viewModel: FootballKingdomViewModel = viewModel(),
    initialTab: KingdomTab? = null,
    coachDraft: String? = null,
    relevantMemories: (String) -> List<String> = { emptyList() },
    footballDataClient: FootballDataClient? = null,
    onOpenBackendSettings: () -> Unit = {},
    quotaState: NeonQuotaState? = null,
    onAuthorizeCoachRequest: (suspend (requestId: String) -> String?)? = null,
    onReleaseCoachRequest: (suspend (requestId: String) -> Unit)? = null,
    onProxyCoachRequest: (suspend (prompt: String, systemInstruction: String, history: List<BackendChatHistoryTurn>, requestId: String) -> BackendChatResult)? = null
) {
    val context = LocalContext.current
    LaunchedEffect(
        context,
        initialTab,
        footballDataClient,
        onAuthorizeCoachRequest,
        onReleaseCoachRequest,
        onProxyCoachRequest
    ) {
        footballDataClient?.let { viewModel.attachFootballDataClient(it) }
        if (onAuthorizeCoachRequest != null && onReleaseCoachRequest != null) {
            viewModel.attachQuotaHooks(onAuthorizeCoachRequest, onReleaseCoachRequest)
        }
        onProxyCoachRequest?.let { viewModel.attachProxyCoachHook(it) }
        viewModel.attachStorage(context)
        initialTab?.let { viewModel.selectTab(it) }
    }

    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val coachMessages by viewModel.coachMessages.collectAsStateWithLifecycle()
    val coachState by viewModel.coachState.collectAsStateWithLifecycle()
    val selectedCompetition by viewModel.selectedCompetition.collectAsStateWithLifecycle()
    val feedMode by viewModel.feedMode.collectAsStateWithLifecycle()
    val selectedSeason by viewModel.selectedSeason.collectAsStateWithLifecycle()
    val matchesUiState by viewModel.matchesUiState.collectAsStateWithLifecycle()
    val expandedMatchId by viewModel.expandedMatchId.collectAsStateWithLifecycle()
    val matchEventsState by viewModel.matchEventsState.collectAsStateWithLifecycle()

    BackHandler(onBack = onClose)

    FootballKingdomContent(
        uiState = uiState,
        coachMessages = coachMessages,
        coachState = coachState,
        onClose = onClose,
        onRetryLoad = viewModel::reload,
        onSelectTab = viewModel::selectTab,
        onSelectSkillFilter = viewModel::selectSkillFilter,
        onLogSkill = viewModel::completeSkillDrill,
        onLogSkillWithSummary = { skill, summary -> viewModel.completeSkillDrill(skill, summary) },
        onClaimChallenge = viewModel::claimDailyChallenge,
        onSelectQuizOption = viewModel::selectQuizOption,
        onNextQuiz = viewModel::advanceQuiz,
        onStartNewQuiz = viewModel::startNewQuiz,
        onEquipTitle = viewModel::equipTitle,
        onUpdateProfile = viewModel::updateProfile,
        onResetProgress = viewModel::resetAllProgress,
        onAskCoach = { question -> viewModel.askCoach(question, membershipTier, relevantMemories(question)) },
        onDismissCoachError = viewModel::clearCoachError,
        onClearCoachHistory = viewModel::clearCoachHistory,
        onDismissStatus = viewModel::clearStatusMessage,
        coachDraft = coachDraft,
        selectedCompetition = selectedCompetition,
        feedMode = feedMode,
        selectedSeason = selectedSeason,
        matchesUiState = matchesUiState,
        expandedMatchId = expandedMatchId,
        matchEventsState = matchEventsState,
        onSelectCompetition = viewModel::selectCompetition,
        onSelectFeedMode = viewModel::selectFeedMode,
        onSelectSeason = viewModel::selectSeason,
        onRefreshMatches = { viewModel.refreshMatchesFeed(forceRefresh = true) },
        onToggleMatchEvents = viewModel::toggleMatchEvents,
        onOpenBackendSettings = onOpenBackendSettings,
        quotaState = quotaState,
        modifier = modifier
    )
}

@Composable
fun FootballKingdomContent(
    uiState: FootballKingdomUiState,
    coachMessages: List<CoachChatMessage>,
    coachState: CoachUiState,
    onClose: () -> Unit,
    onRetryLoad: () -> Unit,
    onSelectTab: (KingdomTab) -> Unit,
    onSelectSkillFilter: (ProgressionPath?) -> Unit,
    onLogSkill: (com.example.football.FootballSkill) -> Unit,
    onClaimChallenge: (com.example.football.DailyChallenge) -> Unit,
    onSelectQuizOption: (Int) -> Unit,
    onNextQuiz: () -> Unit,
    onStartNewQuiz: (QuizDifficulty) -> Unit,
    onEquipTitle: (String) -> Unit,
    onUpdateProfile: (String, String, String) -> Unit,
    onResetProgress: () -> Unit,
    onAskCoach: (String) -> Unit,
    onDismissCoachError: () -> Unit,
    onDismissStatus: () -> Unit,
    modifier: Modifier = Modifier,
    coachDraft: String? = null,
    onLogSkillWithSummary: ((com.example.football.FootballSkill, String) -> Unit)? = null,
    onClearCoachHistory: () -> Unit = {},
    selectedCompetition: String = "PL",
    feedMode: FootballFeedMode = FootballFeedMode.FIXTURES,
    selectedSeason: String = "current",
    matchesUiState: FootballMatchesUiState = FootballMatchesUiState.Idle,
    expandedMatchId: Int? = null,
    matchEventsState: com.example.football.MatchEventsUiState = com.example.football.MatchEventsUiState.Idle,
    onSelectCompetition: (String) -> Unit = {},
    onSelectFeedMode: (FootballFeedMode) -> Unit = {},
    onSelectSeason: (String) -> Unit = {},
    onRefreshMatches: () -> Unit = {},
    onToggleMatchEvents: (Int) -> Unit = {},
    onOpenBackendSettings: () -> Unit = {},
    quotaState: NeonQuotaState? = null
) {
    var showProfileDialog by remember { mutableStateOf(false) }
    var showResetDialog by remember { mutableStateOf(false) }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(KingdomColors.BackgroundBrush)
            .statusBarsPadding()
            .navigationBarsPadding(),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 840.dp)
        ) {
            // Top bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                IconButton(
                    onClick = onClose,
                    modifier = Modifier.testTag("kingdom_close_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "Back to Neon AI",
                        tint = KingdomColors.TextPrimary
                    )
                }
                Icon(
                    imageVector = Icons.Rounded.WorkspacePremium,
                    contentDescription = null,
                    tint = KingdomColors.RoyalGold,
                    modifier = Modifier.size(22.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "NEON FOOTBALL KINGDOM",
                        style = MaterialTheme.typography.titleMedium,
                        color = KingdomColors.GoldBright,
                        fontWeight = FontWeight.ExtraBold
                    )
                    Text(
                        text = "Train • Level Up • Rule the Pitch",
                        style = MaterialTheme.typography.labelSmall,
                        color = KingdomColors.TextSecondary
                    )
                }
                if (quotaState != null && quotaState.tier == NeonMembershipTier.FREE && quotaState.dailyLimit != null) {
                    val left = (quotaState.remainingToday ?: 0).coerceAtLeast(0)
                    val accent = if (left == 0) KingdomColors.AlertCoral else KingdomColors.RoyalGold
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = accent.copy(alpha = 0.16f),
                        border = BorderStroke(1.dp, accent.copy(alpha = 0.55f)),
                        modifier = Modifier.testTag("kingdom_quota_pill")
                    ) {
                        Text(
                            text = "FREE $left/${quotaState.dailyLimit}",
                            style = MaterialTheme.typography.labelSmall,
                            color = accent,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                        )
                    }
                }
            }

            when (uiState) {
                FootballKingdomUiState.Loading -> {
                    KingdomLoadingState(modifier = Modifier.weight(1f))
                }
                is FootballKingdomUiState.Error -> {
                    KingdomErrorState(
                        message = uiState.message,
                        onRetry = onRetryLoad,
                        modifier = Modifier.weight(1f)
                    )
                }
                is FootballKingdomUiState.Ready -> {
                    // Tab pill bar
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(KingdomTab.entries, key = { it.name }) { tab ->
                            val selected = uiState.selectedTab == tab
                            Surface(
                                shape = RoundedCornerShape(50),
                                color = if (selected) {
                                    KingdomColors.RoyalGold.copy(alpha = 0.2f)
                                } else {
                                    KingdomColors.SurfaceElevated
                                },
                                border = BorderStroke(
                                    1.dp,
                                    if (selected) KingdomColors.RoyalGold else KingdomColors.Outline
                                ),
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .clickable { onSelectTab(tab) }
                                    .testTag("kingdom_tab_${tab.name.lowercase()}")
                            ) {
                                Text(
                                    text = tab.label,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = if (selected) KingdomColors.GoldBright else KingdomColors.TextSecondary,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                                )
                            }
                        }
                    }

                    // Transient status banner
                    uiState.statusMessage?.let { note ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = KingdomColors.GoldContainer,
                            border = BorderStroke(1.dp, KingdomColors.RoyalGold.copy(alpha = 0.7f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 4.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = note,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = KingdomColors.GoldBright,
                                    modifier = Modifier.weight(1f)
                                )
                                IconButton(onClick = onDismissStatus) {
                                    Icon(
                                        imageVector = Icons.Rounded.Close,
                                        contentDescription = "Dismiss message",
                                        tint = KingdomColors.GoldBright,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }

                    AnimatedContent(
                        targetState = uiState.selectedTab,
                        transitionSpec = { fadeIn() togetherWith fadeOut() },
                        label = "kingdom_tab_content",
                        modifier = Modifier.weight(1f)
                    ) { tab ->
                        when (tab) {
                            KingdomTab.HOME -> KingdomDashboardSection(
                                state = uiState,
                                onNavigateTab = onSelectTab,
                                onOpenPathSkills = { path ->
                                    onSelectSkillFilter(path)
                                    onSelectTab(KingdomTab.SKILLS)
                                },
                                onEditProfile = { showProfileDialog = true },
                                modifier = Modifier.fillMaxSize()
                            )
                            KingdomTab.MATCHES -> KingdomMatchesSection(
                                selectedCompetition = selectedCompetition,
                                feedMode = feedMode,
                                uiState = matchesUiState,
                                onSelectCompetition = onSelectCompetition,
                                onSelectFeedMode = onSelectFeedMode,
                                onRefresh = onRefreshMatches,
                                onOpenBackendSettings = onOpenBackendSettings,
                                selectedSeason = selectedSeason,
                                onSelectSeason = onSelectSeason,
                                expandedMatchId = expandedMatchId,
                                matchEventsState = matchEventsState,
                                onToggleMatchEvents = onToggleMatchEvents,
                                modifier = Modifier.fillMaxSize()
                            )
                            KingdomTab.PATHS -> KingdomPathsSection(
                                state = uiState,
                                onOpenPathSkills = { path ->
                                    onSelectSkillFilter(path)
                                    onSelectTab(KingdomTab.SKILLS)
                                },
                                modifier = Modifier.fillMaxSize()
                            )
                            KingdomTab.CHALLENGES -> KingdomDailySection(
                                state = uiState,
                                onClaimChallenge = onClaimChallenge,
                                modifier = Modifier.fillMaxSize()
                            )
                            KingdomTab.SKILLS -> KingdomSkillLibrarySection(
                                state = uiState,
                                onFilterChange = onSelectSkillFilter,
                                onLogSkill = onLogSkill,
                                onLogSkillWithSummary = onLogSkillWithSummary,
                                modifier = Modifier.fillMaxSize()
                            )
                            KingdomTab.QUIZ -> KingdomQuizSection(
                                state = uiState,
                                onSelectOption = onSelectQuizOption,
                                onNext = onNextQuiz,
                                onStartNewQuiz = onStartNewQuiz,
                                modifier = Modifier.fillMaxSize()
                            )
                            KingdomTab.COACH -> KingdomCoachSection(
                                messages = coachMessages,
                                coachState = coachState,
                                onAskCoach = onAskCoach,
                                onDismissError = onDismissCoachError,
                                onClearHistory = onClearCoachHistory,
                                initialDraft = coachDraft,
                                modifier = Modifier.fillMaxSize()
                            )
                            KingdomTab.BADGES -> KingdomBadgesSection(
                                state = uiState,
                                onEquipTitle = onEquipTitle,
                                modifier = Modifier.fillMaxSize()
                            )
                            KingdomTab.STATS -> KingdomStatsSection(
                                state = uiState,
                                onRequestReset = { showResetDialog = true },
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                    }

                    if (showProfileDialog) {
                        EditPlayerProfileDialog(
                            initialName = uiState.progress.playerName,
                            initialPosition = uiState.progress.preferredPosition,
                            initialFoot = uiState.progress.preferredFoot,
                            onDismiss = { showProfileDialog = false },
                            onSave = { name, pos, foot ->
                                showProfileDialog = false
                                onUpdateProfile(name, pos, foot)
                            }
                        )
                    }

                    if (showResetDialog) {
                        AlertDialog(
                            onDismissRequest = { showResetDialog = false },
                            containerColor = KingdomColors.SurfaceElevated,
                            title = { Text("Reset Kingdom Progress?", color = KingdomColors.GoldBright) },
                            text = {
                                Text(
                                    "This clears all local XP, streaks, daily completions, badges, and activity history.",
                                    color = KingdomColors.TextSecondary
                                )
                            },
                            confirmButton = {
                                Button(
                                    onClick = {
                                        showResetDialog = false
                                        onResetProgress()
                                    },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = KingdomColors.AlertCoral,
                                        contentColor = KingdomColors.Obsidian
                                    )
                                ) {
                                    Text("Reset", fontWeight = FontWeight.Bold)
                                }
                            },
                            dismissButton = {
                                TextButton(onClick = { showResetDialog = false }) {
                                    Text("Cancel", color = KingdomColors.TextSecondary)
                                }
                            }
                        )
                    }
                }
            }
        }
    }
}

@Preview(showBackground = true, widthDp = 412, heightDp = 892)
@Composable
private fun PreviewFootballKingdomScreen() {
    val sampleProgress = FootballPlayerProgress(
        playerName = "Alex",
        preferredPosition = "Winger",
        preferredFoot = "Left",
        totalXp = 980,
        pathXp = mapOf(
            ProgressionPath.BALL_MASTERY.id to 280,
            ProgressionPath.DRIBBLE_KING.id to 340,
            ProgressionPath.GOAL_MACHINE.id to 200,
            ProgressionPath.FOOTBALL_GENIUS.id to 160
        ),
        totalSessionsLogged = 8,
        streakDays = 4,
        bestQuizScorePercent = 80
    )
    FootballKingdomContent(
        uiState = FootballKingdomUiState.Ready(
            progress = sampleProgress,
            rankSummary = FootballKingdomEngine.rankSummaryFor(sampleProgress.totalXp),
            dailyChallenges = FootballKingdomCatalog.dailyChallengesForDate("2026-12-24"),
            todayDateIso = "2026-12-24",
            badges = FootballKingdomEngine.evaluateBadges(sampleProgress),
            titles = FootballKingdomEngine.evaluateTitles(sampleProgress)
        ),
        coachMessages = emptyList(),
        coachState = CoachUiState.Idle,
        onClose = {},
        onRetryLoad = {},
        onSelectTab = {},
        onSelectSkillFilter = {},
        onLogSkill = {},
        onClaimChallenge = {},
        onSelectQuizOption = {},
        onNextQuiz = {},
        onStartNewQuiz = {},
        onEquipTitle = {},
        onUpdateProfile = { _, _, _ -> },
        onResetProgress = {},
        onAskCoach = {},
        onDismissCoachError = {},
        onDismissStatus = {}
    )
}
