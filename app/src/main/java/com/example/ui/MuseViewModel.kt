package com.example.ui

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.ai.MuseAgentEngine
import com.example.model.MuseActionState
import com.example.model.MuseApprovalItem
import com.example.model.MuseApprovalKind
import com.example.model.MuseApprovalStatus
import com.example.model.MuseAuditEntry
import com.example.model.MuseChatMessage
import com.example.model.MuseEmailPriority
import com.example.model.MuseGoal
import com.example.model.MuseHeartbeat
import com.example.model.MuseIdea
import com.example.model.MuseMemoryItem
import com.example.model.MuseRiskLevel
import com.example.model.MuseSection
import com.example.model.MuseSentinelPolicy
import com.example.model.MuseSideThread
import com.example.model.MuseSpace
import com.example.model.MuseSpaceItem
import com.example.model.MuseStoryboard
import com.example.model.MuseSubscriptionAudit
import com.example.model.MuseSubscriptionCycle
import com.example.model.MuseSubscriptionItem
import com.example.model.MuseSubscriptionStatus
import com.example.model.MuseTriagedEmail
import com.example.model.riskLevel
import com.example.muse.MusePersistedState
import com.example.muse.MuseWorkspaceStore
import com.example.muse.SentinelPrivacyFilter
import com.example.muse.SubscriptionPortals
import com.example.work.MuseHeartbeatWorker
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

class MuseViewModel(
    private val engine: MuseAgentEngine = MuseAgentEngine()
) : ViewModel() {

    private var store: MuseWorkspaceStore? = null
    private var appContext: Context? = null
    private var authorizeQuotaHook: (suspend (requestId: String) -> String?)? = null
    private var releaseQuotaHook: (suspend (requestId: String) -> Unit)? = null

    private val _selectedSection = MutableStateFlow(MuseSection.HOME)
    val selectedSection: StateFlow<MuseSection> = _selectedSection.asStateFlow()

    private val _goals = MutableStateFlow<List<MuseGoal>>(emptyList())
    val goals: StateFlow<List<MuseGoal>> = _goals.asStateFlow()

    private val _approvals = MutableStateFlow<List<MuseApprovalItem>>(emptyList())
    val approvals: StateFlow<List<MuseApprovalItem>> = _approvals.asStateFlow()

    private val _memories = MutableStateFlow<List<MuseMemoryItem>>(emptyList())
    val memories: StateFlow<List<MuseMemoryItem>> = _memories.asStateFlow()

    private val _spaces = MutableStateFlow<List<MuseSpace>>(emptyList())
    val spaces: StateFlow<List<MuseSpace>> = _spaces.asStateFlow()

    private val _storyboards = MutableStateFlow<List<MuseStoryboard>>(emptyList())
    val storyboards: StateFlow<List<MuseStoryboard>> = _storyboards.asStateFlow()

    private val _ideas = MutableStateFlow<List<MuseIdea>>(emptyList())
    val ideas: StateFlow<List<MuseIdea>> = _ideas.asStateFlow()

    private val _threads = MutableStateFlow<List<MuseSideThread>>(emptyList())
    val threads: StateFlow<List<MuseSideThread>> = _threads.asStateFlow()

    private val _activeThreadId = MutableStateFlow<String?>(null)
    val activeThreadId: StateFlow<String?> = _activeThreadId.asStateFlow()

    private val _heartbeats = MutableStateFlow<List<MuseHeartbeat>>(emptyList())
    val heartbeats: StateFlow<List<MuseHeartbeat>> = _heartbeats.asStateFlow()

    private val _sentinelPolicy = MutableStateFlow(MuseSentinelPolicy())
    val sentinelPolicy: StateFlow<MuseSentinelPolicy> = _sentinelPolicy.asStateFlow()

    private val _auditLog = MutableStateFlow<List<MuseAuditEntry>>(emptyList())
    val auditLog: StateFlow<List<MuseAuditEntry>> = _auditLog.asStateFlow()

    private val _triagedEmails = MutableStateFlow<List<MuseTriagedEmail>>(emptyList())
    val triagedEmails: StateFlow<List<MuseTriagedEmail>> = _triagedEmails.asStateFlow()

    private val _subscriptions = MutableStateFlow<List<MuseSubscriptionItem>>(emptyList())
    val subscriptions: StateFlow<List<MuseSubscriptionItem>> = _subscriptions.asStateFlow()

    private val _latestSubAudit = MutableStateFlow<MuseSubscriptionAudit?>(null)
    val latestSubAudit: StateFlow<MuseSubscriptionAudit?> = _latestSubAudit.asStateFlow()

    private val _actionState = MutableStateFlow<MuseActionState>(MuseActionState.Idle)
    val actionState: StateFlow<MuseActionState> = _actionState.asStateFlow()

    fun attachContext(context: Context) {
        val ctx = context.applicationContext
        appContext = ctx
        if (store != null) return
        val localStore = MuseWorkspaceStore(ctx)
        store = localStore
        val loaded = localStore.load()
        _goals.value = loaded.goals
        _approvals.value = loaded.approvals
        _memories.value = loaded.memories
        _spaces.value = loaded.spaces
        _storyboards.value = loaded.storyboards
        _ideas.value = loaded.ideas
        _threads.value = loaded.threads
        _activeThreadId.value = loaded.threads.firstOrNull()?.id
        _heartbeats.value = loaded.heartbeats
        _sentinelPolicy.value = loaded.sentinelPolicy
        _auditLog.value = loaded.auditLog
        _triagedEmails.value = loaded.triagedEmails
        _subscriptions.value = loaded.subscriptions
    }

    fun attachQuotaHooks(
        authorize: suspend (requestId: String) -> String?,
        release: suspend (requestId: String) -> Unit
    ) {
        authorizeQuotaHook = authorize
        releaseQuotaHook = release
    }

    fun refreshFromStore() {
        val loaded = store?.load() ?: return
        _heartbeats.value = loaded.heartbeats
        _auditLog.value = loaded.auditLog
    }

    fun selectSection(section: MuseSection) {
        _selectedSection.value = section
        if (_actionState.value is MuseActionState.Error) {
            _actionState.value = MuseActionState.Idle
        }
    }

    fun clearError() {
        if (_actionState.value is MuseActionState.Error) {
            _actionState.value = MuseActionState.Idle
        }
    }

    fun dispatchSmartCommand(
        rawText: String,
        onOpenCardsWallet: () -> Unit = {}
    ) {
        val trimmed = rawText.trim()
        if (trimmed.isEmpty()) return
        val lower = trimmed.lowercase(Locale.US)

        when {
            lower.contains("email") || lower.contains("inbox") ||
                lower.contains("mail") || lower.contains("reply") -> {
                selectSection(MuseSection.EMAILS)
                if (trimmed.length > 60) {
                    triageEmail(trimmed)
                }
            }

            lower.contains("sub") || lower.contains("cancel") ||
                lower.contains("netflix") || lower.contains("spotify") ||
                lower.contains("prime") || lower.contains("disney") -> {
                selectSection(MuseSection.SUBS)
                if (lower.contains("audit") && _subscriptions.value.isNotEmpty()) {
                    runSubscriptionAudit()
                }
            }

            lower.contains("flight") || lower.contains("fly") ||
                lower.contains("airline") || lower.contains("ticket") ||
                lower.contains("airport") -> {
                selectSection(MuseSection.FLIGHTS)
            }

            lower.contains("card") || lower.contains("wallet") ||
                lower.contains("visa") || lower.contains("mastercard") ||
                lower.contains("amex") -> {
                onOpenCardsWallet()
            }

            lower.contains("space") || lower.contains("tracker") ||
                lower.contains("habit") || lower.contains("counter") -> {
                selectSection(MuseSection.SPACES)
                generateSpace(trimmed)
            }

            lower.contains("storyboard") || lower.contains("video") ||
                lower.contains("reel") || lower.contains("30s") ||
                lower.contains("scene") -> {
                selectSection(MuseSection.CREATE)
                generateStoryboard(trimmed)
            }

            lower.contains("idea") || lower.contains("suggest") ||
                lower.contains("feed") -> {
                selectSection(MuseSection.IDEAS)
                refreshIdeas()
            }

            lower.contains("routine") || lower.contains("heartbeat") ||
                lower.contains("schedule") || lower.contains("check-in") -> {
                selectSection(MuseSection.ROUTINES)
            }

            lower.contains("memory") || lower.contains("remember") -> {
                selectSection(MuseSection.MEMORY)
                val memoryBody = trimmed
                    .replaceFirst(Regex("^(please\\s+)?remember(\\s+that)?\\s+", RegexOption.IGNORE_CASE), "")
                    .trim()
                if (lower.startsWith("remember") || lower.startsWith("please remember")) {
                    if (memoryBody.isNotBlank()) {
                        addMemory(memoryBody)
                    }
                }
            }

            lower.contains("sentinel") || lower.contains("audit") ||
                lower.contains("security") -> {
                selectSection(MuseSection.SENTINEL)
            }

            else -> {
                selectSection(MuseSection.GOALS)
                planGoal(trimmed)
            }
        }
    }

    // --- Goals ---

    fun planGoal(goalPrompt: String) {
        val trimmed = goalPrompt.trim()
        if (trimmed.isEmpty() || _actionState.value is MuseActionState.Running) return
        val sanitized = applySentinelRedaction(trimmed, "Goal Planner")
        val requestId = "muse_goal_${UUID.randomUUID().toString().take(10)}"
        _actionState.value = MuseActionState.Running("Planning goal & approvals…")
        viewModelScope.launch {
            var quotaReserved = false
            var completed = false
            try {
                val deny = authorizeQuotaHook?.invoke(requestId)
                if (deny != null) {
                    _actionState.value = MuseActionState.Error(deny)
                    return@launch
                }
                quotaReserved = true
                val result = engine.planGoal(sanitized, _memories.value)
                completed = true
                _goals.update { listOf(result.goal) + it }
                if (result.approvals.isNotEmpty()) {
                    _approvals.update { result.approvals + it }
                }
                recordAuditInternal(
                    action = "Goal Planned",
                    detail = "${result.goal.title} (${result.approvals.size} approval item(s) gated)",
                    risk = if (result.approvals.any { it.kind.riskLevel == MuseRiskLevel.HIGH }) {
                        MuseRiskLevel.HIGH
                    } else {
                        MuseRiskLevel.LOW
                    },
                    outcome = "Allowed"
                )
                persist()
                _actionState.value = MuseActionState.Idle
            } catch (ce: CancellationException) {
                if (quotaReserved && !completed) {
                    withContext(NonCancellable) { releaseQuotaHook?.invoke(requestId) }
                }
                throw ce
            } catch (e: Exception) {
                if (quotaReserved && !completed) {
                    releaseQuotaHook?.invoke(requestId)
                }
                _actionState.value = MuseActionState.Error(
                    e.message?.takeIf { it.isNotBlank() } ?: "Couldn't plan goal right now. Try again."
                )
            }
        }
    }

    fun toggleGoalStep(goalId: String, stepId: String) {
        _goals.update { list ->
            list.map { goal ->
                if (goal.id != goalId) goal else goal.copy(
                    steps = goal.steps.map { step ->
                        if (step.id == stepId) step.copy(isDone = !step.isDone) else step
                    }
                )
            }
        }
        persist()
    }

    fun deleteGoal(goalId: String) {
        val title = _goals.value.firstOrNull { it.id == goalId }?.title.orEmpty()
        _goals.update { it.filterNot { g -> g.id == goalId } }
        _approvals.update { it.filterNot { a -> a.goalId == goalId && a.status == MuseApprovalStatus.PENDING } }
        if (title.isNotBlank()) {
            recordAuditInternal("Goal Deleted", title, MuseRiskLevel.LOW, "Removed")
        }
        persist()
    }

    // --- Approvals ---

    fun updateApprovalStatus(approvalId: String, status: MuseApprovalStatus) {
        val item = _approvals.value.firstOrNull { it.id == approvalId }
        _approvals.update { list ->
            list.map { current ->
                if (current.id == approvalId) current.copy(status = status) else current
            }
        }
        if (item != null) {
            recordAuditInternal(
                action = "Approval ${status.label}",
                detail = "${item.title} [${item.kind.label}]",
                risk = item.kind.riskLevel,
                outcome = status.label
            )
        }
        persist()
    }

    // --- Proactive Ideas Feed ---

    fun refreshIdeas() {
        if (_actionState.value is MuseActionState.Running) return
        val requestId = "muse_ideas_${UUID.randomUUID().toString().take(10)}"
        _actionState.value = MuseActionState.Running("Generating proactive ideas…")
        viewModelScope.launch {
            var quotaReserved = false
            var completed = false
            try {
                val deny = authorizeQuotaHook?.invoke(requestId)
                if (deny != null) {
                    _actionState.value = MuseActionState.Error(deny)
                    return@launch
                }
                quotaReserved = true
                val fresh = engine.generateProactiveIdeas(_goals.value, _spaces.value, _memories.value)
                completed = true
                _ideas.value = fresh
                recordAuditInternal(
                    action = "Ideas Refreshed",
                    detail = "Generated ${fresh.size} proactive ideas from active context",
                    risk = MuseRiskLevel.LOW,
                    outcome = "Allowed"
                )
                persist()
                _actionState.value = MuseActionState.Idle
            } catch (ce: CancellationException) {
                if (quotaReserved && !completed) {
                    withContext(NonCancellable) { releaseQuotaHook?.invoke(requestId) }
                }
                throw ce
            } catch (e: Exception) {
                if (quotaReserved && !completed) {
                    releaseQuotaHook?.invoke(requestId)
                }
                _actionState.value = MuseActionState.Error(
                    e.message?.takeIf { it.isNotBlank() } ?: "Couldn't generate ideas right now."
                )
            }
        }
    }

    fun dismissIdea(ideaId: String) {
        _ideas.update { it.filterNot { idea -> idea.id == ideaId } }
        persist()
    }

    fun launchIdeaAsGoal(idea: MuseIdea) {
        _ideas.update { it.filterNot { current -> current.id == idea.id } }
        _selectedSection.value = MuseSection.GOALS
        persist()
        planGoal(idea.suggestedAction)
    }

    // --- Isolated Side Chats ---

    fun createThread(title: String, contextGoalTitle: String = "") {
        val trimmed = title.trim().ifBlank { "Side Chat" }
        val thread = MuseSideThread(
            id = UUID.randomUUID().toString(),
            title = trimmed,
            contextGoalTitle = contextGoalTitle.trim(),
            messages = emptyList(),
            updatedAt = nowTimestamp()
        )
        _threads.update { listOf(thread) + it }
        _activeThreadId.value = thread.id
        recordAuditInternal(
            action = "Side Chat Created",
            detail = if (contextGoalTitle.isNotBlank()) "$trimmed ($contextGoalTitle)" else trimmed,
            risk = MuseRiskLevel.LOW,
            outcome = "Allowed"
        )
        persist()
    }

    fun selectThread(threadId: String?) {
        _activeThreadId.value = threadId
    }

    fun sendThreadMessage(threadId: String, text: String) {
        val trimmed = text.trim()
        if (trimmed.isEmpty() || _actionState.value is MuseActionState.Running) return
        val target = _threads.value.firstOrNull { it.id == threadId } ?: return
        val sanitized = applySentinelRedaction(trimmed, "Side Chat")
        val requestId = "muse_thread_${UUID.randomUUID().toString().take(10)}"
        _actionState.value = MuseActionState.Running("Muse replying in ${target.title}…")
        viewModelScope.launch {
            var quotaReserved = false
            var completed = false
            try {
                val deny = authorizeQuotaHook?.invoke(requestId)
                if (deny != null) {
                    _actionState.value = MuseActionState.Error(deny)
                    return@launch
                }
                quotaReserved = true
                val now = nowTimestamp()
                val userMsg = MuseChatMessage(
                    id = UUID.randomUUID().toString(),
                    isUser = true,
                    text = trimmed,
                    timestamp = now
                )
                val priorMessages = _threads.value.firstOrNull { it.id == threadId }?.messages ?: target.messages
                _threads.update { list ->
                    list.map { th ->
                        if (th.id == threadId) th.copy(messages = th.messages + userMsg, updatedAt = now) else th
                    }
                }
                persist()

                val (reply, modelUsed) = engine.replySideThread(
                    threadTitle = target.title,
                    contextGoalTitle = target.contextGoalTitle,
                    history = priorMessages,
                    userMessage = sanitized,
                    memories = _memories.value
                )
                val cleanReply = reply.trim()
                if (cleanReply.isBlank()) {
                    releaseQuotaHook?.invoke(requestId)
                    _actionState.value = MuseActionState.Error("Muse returned an empty reply. Try again.")
                    return@launch
                }
                completed = true
                val assistantMsg = MuseChatMessage(
                    id = UUID.randomUUID().toString(),
                    isUser = false,
                    text = cleanReply,
                    modelUsed = modelUsed,
                    timestamp = nowTimestamp()
                )
                _threads.update { list ->
                    list.map { th ->
                        if (th.id == threadId) {
                            th.copy(messages = th.messages + assistantMsg, updatedAt = assistantMsg.timestamp)
                        } else {
                            th
                        }
                    }
                }
                persist()
                _actionState.value = MuseActionState.Idle
            } catch (ce: CancellationException) {
                if (quotaReserved && !completed) {
                    withContext(NonCancellable) { releaseQuotaHook?.invoke(requestId) }
                }
                throw ce
            } catch (e: Exception) {
                if (quotaReserved && !completed) {
                    releaseQuotaHook?.invoke(requestId)
                }
                _actionState.value = MuseActionState.Error(
                    e.message?.takeIf { it.isNotBlank() } ?: "Couldn't get reply in side chat."
                )
            }
        }
    }

    fun deleteThread(threadId: String) {
        _threads.update { it.filterNot { th -> th.id == threadId } }
        if (_activeThreadId.value == threadId) {
            _activeThreadId.value = _threads.value.firstOrNull()?.id
        }
        persist()
    }

    // --- Scheduled Heartbeats & Routines ---

    fun addHeartbeat(title: String, prompt: String, intervalHours: Int) {
        val cleanTitle = title.trim()
        val cleanPrompt = prompt.trim().ifBlank { "Summarize active goals and pending approvals." }
        if (cleanTitle.isEmpty()) return
        val safeHours = intervalHours.coerceIn(1, 168)
        val hb = MuseHeartbeat(
            id = UUID.randomUUID().toString(),
            title = cleanTitle,
            prompt = cleanPrompt,
            intervalHours = safeHours,
            isEnabled = true
        )
        _heartbeats.update { listOf(hb) + it }
        appContext?.let { MuseHeartbeatWorker.scheduleHeartbeat(it, hb.id, hb.intervalHours) }
        recordAuditInternal(
            action = "Routine Scheduled",
            detail = "$cleanTitle (every ${safeHours}h)",
            risk = MuseRiskLevel.LOW,
            outcome = "Active"
        )
        persist()
    }

    fun toggleHeartbeat(heartbeatId: String) {
        var toggled: MuseHeartbeat? = null
        _heartbeats.update { list ->
            list.map { hb ->
                if (hb.id == heartbeatId) {
                    val updated = hb.copy(isEnabled = !hb.isEnabled)
                    toggled = updated
                    updated
                } else {
                    hb
                }
            }
        }
        toggled?.let { hb ->
            appContext?.let { ctx ->
                if (hb.isEnabled) {
                    MuseHeartbeatWorker.scheduleHeartbeat(ctx, hb.id, hb.intervalHours)
                } else {
                    MuseHeartbeatWorker.cancelHeartbeat(ctx, hb.id)
                }
            }
            recordAuditInternal(
                action = if (hb.isEnabled) "Routine Enabled" else "Routine Paused",
                detail = hb.title,
                risk = MuseRiskLevel.LOW,
                outcome = if (hb.isEnabled) "Active" else "Paused"
            )
        }
        persist()
    }

    fun runHeartbeatNow(heartbeatId: String) {
        if (_actionState.value is MuseActionState.Running) return
        val hb = _heartbeats.value.firstOrNull { it.id == heartbeatId } ?: return
        val requestId = "muse_hb_${UUID.randomUUID().toString().take(10)}"
        _actionState.value = MuseActionState.Running("Running check-in: ${hb.title}…")
        viewModelScope.launch {
            var quotaReserved = false
            var completed = false
            try {
                val deny = authorizeQuotaHook?.invoke(requestId)
                if (deny != null) {
                    _actionState.value = MuseActionState.Error(deny)
                    return@launch
                }
                quotaReserved = true
                val (brief, modelUsed) = engine.generateHeartbeatBrief(
                    heartbeatTitle = hb.title,
                    heartbeatPrompt = hb.prompt,
                    goals = _goals.value,
                    approvals = _approvals.value,
                    spaces = _spaces.value,
                    memories = _memories.value
                )
                completed = true
                val now = nowTimestamp()
                _heartbeats.update { list ->
                    list.map { current ->
                        if (current.id == heartbeatId) {
                            current.copy(lastRunAt = "$now • $modelUsed", lastBrief = brief.trim())
                        } else {
                            current
                        }
                    }
                }
                recordAuditInternal(
                    action = "Heartbeat Executed",
                    detail = hb.title,
                    risk = MuseRiskLevel.LOW,
                    outcome = "Completed"
                )
                persist()
                _actionState.value = MuseActionState.Idle
            } catch (ce: CancellationException) {
                if (quotaReserved && !completed) {
                    withContext(NonCancellable) { releaseQuotaHook?.invoke(requestId) }
                }
                throw ce
            } catch (e: Exception) {
                if (quotaReserved && !completed) {
                    releaseQuotaHook?.invoke(requestId)
                }
                _actionState.value = MuseActionState.Error(
                    e.message?.takeIf { it.isNotBlank() } ?: "Couldn't run check-in right now."
                )
            }
        }
    }

    fun deleteHeartbeat(heartbeatId: String) {
        appContext?.let { MuseHeartbeatWorker.cancelHeartbeat(it, heartbeatId) }
        _heartbeats.update { it.filterNot { hb -> hb.id == heartbeatId } }
        persist()
    }

    // --- Memory ---

    fun addMemory(text: String, category: String = "Preference") {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return
        val item = MuseMemoryItem(
            id = UUID.randomUUID().toString(),
            text = trimmed,
            category = category,
            isActive = true
        )
        _memories.update { listOf(item) + it }
        recordAuditInternal("Memory Saved", "[$category] $trimmed", MuseRiskLevel.LOW, "Active")
        persist()
    }

    fun toggleMemory(memoryId: String) {
        _memories.update { list ->
            list.map { m -> if (m.id == memoryId) m.copy(isActive = !m.isActive) else m }
        }
        persist()
    }

    fun deleteMemory(memoryId: String) {
        _memories.update { it.filterNot { m -> m.id == memoryId } }
        persist()
    }

    // --- Spaces ---

    fun generateSpace(prompt: String) {
        val trimmed = prompt.trim()
        if (trimmed.isEmpty() || _actionState.value is MuseActionState.Running) return
        val sanitized = applySentinelRedaction(trimmed, "Spaces Builder")
        val requestId = "muse_space_${UUID.randomUUID().toString().take(10)}"
        _actionState.value = MuseActionState.Running("Building custom Space…")
        viewModelScope.launch {
            var quotaReserved = false
            var completed = false
            try {
                val deny = authorizeQuotaHook?.invoke(requestId)
                if (deny != null) {
                    _actionState.value = MuseActionState.Error(deny)
                    return@launch
                }
                quotaReserved = true
                val space = engine.generateSpace(sanitized, _memories.value)
                completed = true
                _spaces.update { listOf(space) + it }
                recordAuditInternal("Space Created", space.title, MuseRiskLevel.LOW, "Allowed")
                persist()
                _actionState.value = MuseActionState.Idle
            } catch (ce: CancellationException) {
                if (quotaReserved && !completed) {
                    withContext(NonCancellable) { releaseQuotaHook?.invoke(requestId) }
                }
                throw ce
            } catch (e: Exception) {
                if (quotaReserved && !completed) {
                    releaseQuotaHook?.invoke(requestId)
                }
                _actionState.value = MuseActionState.Error(
                    e.message?.takeIf { it.isNotBlank() } ?: "Couldn't create Space right now. Try again."
                )
            }
        }
    }

    fun toggleSpaceItem(spaceId: String, itemId: String) {
        _spaces.update { list ->
            list.map { sp ->
                if (sp.id != spaceId) sp else sp.copy(
                    items = sp.items.map { item ->
                        if (item.id == itemId) item.copy(isDone = !item.isDone) else item
                    }
                )
            }
        }
        persist()
    }

    fun adjustSpaceCounter(spaceId: String, itemId: String, delta: Int) {
        _spaces.update { list ->
            list.map { sp ->
                if (sp.id != spaceId) sp else sp.copy(
                    items = sp.items.map { item ->
                        if (item.id == itemId) {
                            item.copy(count = (item.count + delta).coerceAtLeast(0))
                        } else {
                            item
                        }
                    }
                )
            }
        }
        persist()
    }

    fun addSpaceItem(spaceId: String, label: String) {
        val trimmed = label.trim()
        if (trimmed.isEmpty()) return
        _spaces.update { list ->
            list.map { sp ->
                if (sp.id != spaceId) sp else sp.copy(
                    items = sp.items + MuseSpaceItem(
                        id = UUID.randomUUID().toString(),
                        label = trimmed,
                        target = if (sp.isCounterMode) 1 else 0
                    )
                )
            }
        }
        persist()
    }

    fun deleteSpace(spaceId: String) {
        _spaces.update { it.filterNot { sp -> sp.id == spaceId } }
        persist()
    }

    // --- Creative Studio ---

    fun generateStoryboard(creativePrompt: String) {
        val trimmed = creativePrompt.trim()
        if (trimmed.isEmpty() || _actionState.value is MuseActionState.Running) return
        val sanitized = applySentinelRedaction(trimmed, "Creative Studio")
        val requestId = "muse_story_${UUID.randomUUID().toString().take(10)}"
        _actionState.value = MuseActionState.Running("Directing 30s storyboard…")
        viewModelScope.launch {
            var quotaReserved = false
            var completed = false
            try {
                val deny = authorizeQuotaHook?.invoke(requestId)
                if (deny != null) {
                    _actionState.value = MuseActionState.Error(deny)
                    return@launch
                }
                quotaReserved = true
                val storyboard = engine.generateStoryboard(sanitized, _memories.value)
                completed = true
                _storyboards.update { listOf(storyboard) + it }
                recordAuditInternal(
                    action = "Storyboard Created",
                    detail = "${storyboard.title} (${storyboard.totalDurationSec}s)",
                    risk = MuseRiskLevel.LOW,
                    outcome = "Allowed"
                )
                persist()
                _actionState.value = MuseActionState.Idle
            } catch (ce: CancellationException) {
                if (quotaReserved && !completed) {
                    withContext(NonCancellable) { releaseQuotaHook?.invoke(requestId) }
                }
                throw ce
            } catch (e: Exception) {
                if (quotaReserved && !completed) {
                    releaseQuotaHook?.invoke(requestId)
                }
                _actionState.value = MuseActionState.Error(
                    e.message?.takeIf { it.isNotBlank() } ?: "Couldn't generate storyboard right now. Try again."
                )
            }
        }
    }

    fun deleteStoryboard(storyboardId: String) {
        _storyboards.update { it.filterNot { sb -> sb.id == storyboardId } }
        persist()
    }

    // --- Sentinel Security Layer ---

    fun updateSentinelPolicy(policy: MuseSentinelPolicy) {
        _sentinelPolicy.value = policy
        recordAuditInternal(
            action = "Sentinel Policy Updated",
            detail = "Approvals=${policy.requireApprovalForSensitive}, MaskPII=${policy.maskSensitiveData}, HostGuard=${policy.strictHostGuard}",
            risk = MuseRiskLevel.MEDIUM,
            outcome = "Updated"
        )
        persist()
    }

    fun recordAudit(action: String, detail: String, risk: MuseRiskLevel, outcome: String) {
        recordAuditInternal(action, detail, risk, outcome)
        persist()
    }

    fun clearAuditLog() {
        _auditLog.value = emptyList()
        persist()
    }

    private fun applySentinelRedaction(raw: String, source: String): String {
        if (!_sentinelPolicy.value.maskSensitiveData) return raw
        val result = SentinelPrivacyFilter.redact(raw)
        if (result.redactionCount > 0) {
            recordAuditInternal(
                action = "Sentinel Redacted PII",
                detail = "Masked ${result.redactionCount} sensitive item(s) before $source request",
                risk = MuseRiskLevel.MEDIUM,
                outcome = "Redacted"
            )
        }
        return result.sanitized
    }

    private fun recordAuditInternal(
        action: String,
        detail: String,
        risk: MuseRiskLevel,
        outcome: String
    ) {
        if (!_sentinelPolicy.value.auditAllEvents) return
        val entry = MuseAuditEntry(
            id = UUID.randomUUID().toString(),
            action = action,
            detail = detail,
            risk = risk,
            outcome = outcome,
            timestamp = nowTimestamp()
        )
        _auditLog.update { (listOf(entry) + it).take(MuseWorkspaceStore.MAX_AUDIT_ENTRIES) }
    }

    private fun nowTimestamp(): String =
        SimpleDateFormat("MMM d • HH:mm", Locale.getDefault()).format(Date())

    // --- Email Triage ---

    fun triageEmail(rawEmailText: String) {
        val trimmed = rawEmailText.trim()
        if (trimmed.isEmpty() || _actionState.value is MuseActionState.Running) return
        val sanitized = applySentinelRedaction(trimmed, "Email Triage")
        val requestId = "muse_email_${UUID.randomUUID().toString().take(10)}"
        _actionState.value = MuseActionState.Running("Triaging email via Firebase AI…")
        viewModelScope.launch {
            var quotaReserved = false
            var completed = false
            try {
                val deny = authorizeQuotaHook?.invoke(requestId)
                if (deny != null) {
                    _actionState.value = MuseActionState.Error(deny)
                    return@launch
                }
                quotaReserved = true
                val result = engine.triageEmail(sanitized, _memories.value)
                completed = true
                _triagedEmails.update { listOf(result) + it }
                recordAuditInternal(
                    action = "Email Triaged",
                    detail = "${result.subject} [${result.priority.label}]",
                    risk = if (result.priority == MuseEmailPriority.URGENT) MuseRiskLevel.MEDIUM else MuseRiskLevel.LOW,
                    outcome = "Analyzed"
                )
                persist()
                _actionState.value = MuseActionState.Idle
            } catch (ce: CancellationException) {
                if (quotaReserved && !completed) {
                    withContext(NonCancellable) { releaseQuotaHook?.invoke(requestId) }
                }
                throw ce
            } catch (e: Exception) {
                if (quotaReserved && !completed) {
                    releaseQuotaHook?.invoke(requestId)
                }
                _actionState.value = MuseActionState.Error(
                    e.message?.takeIf { it.isNotBlank() } ?: "Couldn't triage email right now."
                )
            }
        }
    }

    fun deleteTriagedEmail(emailId: String) {
        _triagedEmails.update { it.filterNot { e -> e.id == emailId } }
        persist()
    }

    fun queueEmailReplyApproval(email: MuseTriagedEmail) {
        val approval = MuseApprovalItem(
            id = UUID.randomUUID().toString(),
            goalId = null,
            title = "Reply: ${email.subject}",
            detail = email.suggestedReply.ifBlank { "Follow up with ${email.sender} regarding: ${email.summary}" },
            kind = MuseApprovalKind.EMAIL,
            actionPayload = "Re: ${email.subject}",
            createdAt = nowTimestamp()
        )
        _approvals.update { listOf(approval) + it }
        recordAuditInternal("Reply Queued", approval.title, MuseRiskLevel.MEDIUM, "Pending Approval")
        _selectedSection.value = MuseSection.APPROVALS
        persist()
    }

    // --- Subscriptions Manager & Cancel Assistant ---

    fun addSubscription(
        name: String,
        amount: Double,
        cycle: MuseSubscriptionCycle,
        category: String = "General",
        renewalNote: String = ""
    ) {
        val cleanName = name.trim()
        if (cleanName.isEmpty()) return
        val item = MuseSubscriptionItem(
            id = UUID.randomUUID().toString(),
            name = cleanName,
            amount = amount.coerceAtLeast(0.0),
            cycle = cycle,
            category = category.trim().ifBlank { "General" },
            renewalNote = renewalNote.trim(),
            cancelUrl = SubscriptionPortals.findCancelUrl(cleanName),
            status = MuseSubscriptionStatus.ACTIVE
        )
        _subscriptions.update { listOf(item) + it }
        recordAuditInternal("Subscription Added", "$cleanName ($${String.format(Locale.US, "%.2f", item.amount)}/${cycle.label})", MuseRiskLevel.LOW, "Tracked")
        persist()
    }

    fun addSubscriptionFromEmail(email: MuseTriagedEmail) {
        val name = email.detectedSubscriptionName.ifBlank { email.sender }
        addSubscription(
            name = name,
            amount = email.detectedAmount,
            cycle = MuseSubscriptionCycle.MONTHLY,
            category = "Detected",
            renewalNote = "Detected from email: ${email.subject}"
        )
        _selectedSection.value = MuseSection.SUBS
    }

    fun updateSubscriptionStatus(subId: String, status: MuseSubscriptionStatus) {
        val sub = _subscriptions.value.firstOrNull { it.id == subId }
        _subscriptions.update { list ->
            list.map { item -> if (item.id == subId) item.copy(status = status) else item }
        }
        if (sub != null) {
            recordAuditInternal("Subscription ${status.label}", sub.name, MuseRiskLevel.MEDIUM, status.label)
        }
        persist()
    }

    fun deleteSubscription(subId: String) {
        _subscriptions.update { it.filterNot { s -> s.id == subId } }
        persist()
    }

    fun queueSubscriptionCancelApproval(sub: MuseSubscriptionItem) {
        val draft = "Hello ${sub.name} Support,\n\nPlease cancel my ${sub.cycle.label.lowercase()} subscription (${sub.name}) effective immediately and confirm no further charges will occur.\n\nThank you."
        val approval = MuseApprovalItem(
            id = UUID.randomUUID().toString(),
            goalId = null,
            title = "Cancel ${sub.name}",
            detail = draft,
            kind = MuseApprovalKind.PURCHASE,
            actionPayload = "Cancel Subscription: ${sub.name}",
            createdAt = nowTimestamp()
        )
        _approvals.update { listOf(approval) + it }
        updateSubscriptionStatus(sub.id, MuseSubscriptionStatus.CANCEL_QUEUED)
        _selectedSection.value = MuseSection.APPROVALS
    }

    fun runSubscriptionAudit() {
        val active = _subscriptions.value.filter { it.status != MuseSubscriptionStatus.CANCELLED }
        if (active.isEmpty() || _actionState.value is MuseActionState.Running) return
        val requestId = "muse_sub_${UUID.randomUUID().toString().take(10)}"
        _actionState.value = MuseActionState.Running("Auditing subscriptions for savings…")
        viewModelScope.launch {
            var quotaReserved = false
            var completed = false
            try {
                val deny = authorizeQuotaHook?.invoke(requestId)
                if (deny != null) {
                    _actionState.value = MuseActionState.Error(deny)
                    return@launch
                }
                quotaReserved = true
                val audit = engine.auditSubscriptions(active, _memories.value)
                completed = true
                _latestSubAudit.value = audit
                val flaggedSet = audit.flaggedNames.map { it.lowercase() }.toSet()
                if (flaggedSet.isNotEmpty()) {
                    _subscriptions.update { list ->
                        list.map { item ->
                            if (item.status == MuseSubscriptionStatus.ACTIVE &&
                                flaggedSet.any { item.name.lowercase().contains(it) || it.contains(item.name.lowercase()) }
                            ) {
                                item.copy(status = MuseSubscriptionStatus.REVIEW)
                            } else {
                                item
                            }
                        }
                    }
                }
                recordAuditInternal(
                    action = "Subscription Audit",
                    detail = "${audit.headline} (Est. save $${String.format(Locale.US, "%.2f", audit.estimatedMonthlySavings)}/mo)",
                    risk = MuseRiskLevel.LOW,
                    outcome = "Completed"
                )
                persist()
                _actionState.value = MuseActionState.Idle
            } catch (ce: CancellationException) {
                if (quotaReserved && !completed) {
                    withContext(NonCancellable) { releaseQuotaHook?.invoke(requestId) }
                }
                throw ce
            } catch (e: Exception) {
                if (quotaReserved && !completed) {
                    releaseQuotaHook?.invoke(requestId)
                }
                _actionState.value = MuseActionState.Error(
                    e.message?.takeIf { it.isNotBlank() } ?: "Couldn't audit subscriptions right now."
                )
            }
        }
    }

    // --- Flights Approval Handoff ---

    fun queueFlightApproval(origin: String, dest: String, date: String, cabin: String, airlineName: String) {
        val route = "${origin.uppercase()} → ${dest.uppercase()}"
        val approval = MuseApprovalItem(
            id = UUID.randomUUID().toString(),
            goalId = null,
            title = "Book Flight: $route",
            detail = "Carrier: $airlineName • Date: $date • Cabin: $cabin. Review live pricing on Google Flights or the airline site before completing checkout.",
            kind = MuseApprovalKind.TRAVEL,
            actionPayload = route,
            createdAt = nowTimestamp()
        )
        _approvals.update { listOf(approval) + it }
        recordAuditInternal("Flight Queued for Approval", "$route ($airlineName)", MuseRiskLevel.MEDIUM, "Pending Approval")
        _selectedSection.value = MuseSection.APPROVALS
        persist()
    }

    private fun persist() {
        store?.save(
            MusePersistedState(
                goals = _goals.value,
                approvals = _approvals.value,
                memories = _memories.value,
                spaces = _spaces.value,
                storyboards = _storyboards.value,
                ideas = _ideas.value,
                threads = _threads.value,
                heartbeats = _heartbeats.value,
                sentinelPolicy = _sentinelPolicy.value,
                auditLog = _auditLog.value,
                triagedEmails = _triagedEmails.value,
                subscriptions = _subscriptions.value
            )
        )
    }
}
