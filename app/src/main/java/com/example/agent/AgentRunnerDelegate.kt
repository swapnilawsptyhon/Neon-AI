package com.example.agent

import com.example.ai.AiCouncilUiState
import com.example.football.KingdomTab
import com.example.model.EngineUsed
import com.example.model.NeonPersona
import com.example.travel.FlightBookingValidator
import com.example.travel.FlightSearchRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Collections
import java.util.Locale

/**
 * Generated specialist response delivered back to the studio chat timeline.
 */
data class AgentGeneratedMessage(
    val idPrefix: String,
    val text: String,
    val engineUsed: EngineUsed,
    val fallbackTriggered: Boolean,
    val latencyMs: Long
)

/**
 * Lightweight, testable host hooks connecting [AgentRunnerDelegate] to the owning ViewModel.
 */
data class AgentRunnerCallbacks(
    val enabledMemoryTexts: () -> List<String>,
    val requireActionConfirmation: () -> Boolean,
    val selectedPersona: () -> NeonPersona,
    val isLiveFlightBackendConfigured: () -> Boolean,
    val currentTimestamp: () -> String,
    val classifyBackendIntent: suspend (goal: String, memories: List<String>, todayIso: String) -> BackendIntentResult?,
    val classifyLocalIntent: suspend (goal: String, memories: List<String>, todayIso: String) -> Pair<AgentIntentPlan, String>,
    val addMemory: (String) -> String?,
    val addPlannerTask: (title: String, dateIso: String, timeLabel: String, category: String, reminderEnabled: Boolean) -> Unit,
    val openFlightsTab: () -> Unit,
    val startLiveFlightSearch: (FlightSearchRequest) -> Unit,
    val openFlightCheckoutTab: () -> Unit,
    val openFootballKingdom: (tab: KingdomTab, coachDraft: String?) -> Unit,
    val runResearchCouncil: suspend (topic: String) -> AiCouncilUiState,
    val runSpecialistPrompt: suspend (instruction: String, personaOverride: NeonPersona?) -> AgentGeneratedMessage,
    val deliverMessage: (AgentGeneratedMessage) -> Unit,
    val logWarning: (String) -> Unit = {},
    val logError: (String, Throwable) -> Unit = { _, _ -> },
    val authorizeQuotaRequest: suspend (requestId: String, module: String) -> String? = { _, _ -> null },
    val releaseQuotaRequest: suspend (requestId: String) -> Unit = {},
    val classifyBackendIntentWithRequest: (suspend (goal: String, memories: List<String>, todayIso: String, requestId: String) -> BackendIntentResult?)? = null,
    val runResearchCouncilWithRequest: (suspend (topic: String, requestId: String) -> AiCouncilUiState)? = null,
    val runSpecialistPromptWithRequest: (suspend (instruction: String, personaOverride: NeonPersona?, requestId: String) -> AgentGeneratedMessage)? = null
)

/**
 * Cohesive orchestrator for Neon's multi-step agent lifecycle:
 * UNDERSTAND → PLAN → SELECT TOOL → EXECUTE → VERIFY → RESPOND.
 *
 * Enforces run-ID isolation (preventing stale coroutine overwrites or phantom deliveries
 * after cancellation/replacement), duplicate in-flight step guards, strict status transitions
 * for approve/skip/retry, NEEDS_INPUT & approval barriers, and [NeonToolRegistry] policy traces.
 */
class AgentRunnerDelegate(
    private val scope: CoroutineScope,
    private val callbacks: AgentRunnerCallbacks,
    private val todayIsoProvider: () -> String = { FlightBookingValidator.todayIsoDate() },
    private val defaultDateProvider: () -> String = { FlightBookingValidator.defaultDepartureDate(7) }
) {
    private val _activeAgentRun = MutableStateFlow<AgentRun?>(null)
    val activeAgentRun: StateFlow<AgentRun?> = _activeAgentRun.asStateFlow()

    @Volatile
    private var activeRunId: String? = null
    private var agentRunnerJob: Job? = null
    private val inFlightStepIds: MutableSet<String> = Collections.synchronizedSet(mutableSetOf())

    fun startAgentTask(rawGoal: String) {
        val clean = rawGoal.trim()
        if (clean.isEmpty()) return
        cancelActiveJob()
        val enabledMemories = callbacks.enabledMemoryTexts()
        val startedAt = callbacks.currentTimestamp()
        val analyzingRun = NeonAgentPlanner.buildAnalyzingRun(
            goal = clean,
            enabledMemoryCount = enabledMemories.size,
            nowLabel = startedAt
        )
        val runId = analyzingRun.id
        activeRunId = runId
        _activeAgentRun.value = analyzingRun

        agentRunnerJob = scope.launch {
            val todayIso = todayIsoProvider()
            var backendFailureNote: String? = null
            var quotaReserved = false
            var planReady = false

            try {
                val quotaDenyReason = callbacks.authorizeQuotaRequest(runId, "agent")
                if (!isCurrentRun(runId)) return@launch
                if (quotaDenyReason != null) {
                    replaceRunIfCurrent(
                        runId,
                        NeonAgentPlanner.buildFailedAnalysisRun(
                            goal = clean,
                            errorMessage = quotaDenyReason,
                            enabledMemoryCount = enabledMemories.size,
                            nowLabel = startedAt
                        ).copy(id = runId)
                    )
                    return@launch
                }
                quotaReserved = true

                val backendResult = try {
                    val withRequest = callbacks.classifyBackendIntentWithRequest
                    if (withRequest != null) {
                        withRequest(clean, enabledMemories, todayIso, runId)
                    } else {
                        callbacks.classifyBackendIntent(clean, enabledMemories, todayIso)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    callbacks.logWarning("Backend intent threw unexpectedly, attempting Firebase AI Logic: ${e.localizedMessage}")
                    BackendIntentResult.Failure(e.localizedMessage ?: "Backend intent request failed.")
                }
                if (!isCurrentRun(runId)) return@launch

                when (backendResult) {
                    is BackendIntentResult.Success -> {
                        val routingLabel = backendResult.routing?.status
                            ?.takeIf { it.isNotBlank() && it != "READY" }
                            ?.let { " • $it" }
                            .orEmpty()
                        val plannedRun = NeonAgentPlanner.buildPlanFromIntent(
                            goal = clean,
                            intent = backendResult.plan,
                            enabledMemoryCount = enabledMemories.size,
                            requireActionConfirmation = callbacks.requireActionConfirmation(),
                            defaultDateIso = defaultDateProvider(),
                            nowLabel = startedAt,
                            existingRunId = runId,
                            intentSourceLabel = "Backend Gemini • ${backendResult.model}$routingLabel",
                            todayIso = todayIso
                        )
                        if (!replaceRunIfCurrent(runId, plannedRun)) return@launch
                        planReady = true
                        runPendingAgentSteps(runId)
                        return@launch
                    }

                    is BackendIntentResult.NotConfigured, null -> Unit

                    is BackendIntentResult.Failure -> {
                        backendFailureNote = backendResult.message
                        callbacks.logWarning("Backend intent failed, attempting Firebase AI Logic: ${backendResult.message}")
                    }
                }

                val (localPlan, engineDisplayName) = callbacks.classifyLocalIntent(clean, enabledMemories, todayIso)
                if (!isCurrentRun(runId)) return@launch
                val sourceLabel = if (backendFailureNote != null) {
                    "Firebase AI Logic • backend unavailable"
                } else {
                    "Firebase AI Logic • $engineDisplayName"
                }
                val plannedRun = NeonAgentPlanner.buildPlanFromIntent(
                    goal = clean,
                    intent = localPlan,
                    enabledMemoryCount = enabledMemories.size,
                    requireActionConfirmation = callbacks.requireActionConfirmation(),
                    defaultDateIso = defaultDateProvider(),
                    nowLabel = startedAt,
                    existingRunId = runId,
                    intentSourceLabel = sourceLabel,
                    todayIso = todayIso
                )
                if (!replaceRunIfCurrent(runId, plannedRun)) return@launch
                planReady = true
                runPendingAgentSteps(runId)
            } catch (e: CancellationException) {
                if (quotaReserved && !planReady) {
                    withContext(NonCancellable) {
                        callbacks.releaseQuotaRequest(runId)
                    }
                }
                throw e
            } catch (e: Exception) {
                if (quotaReserved && !planReady) {
                    callbacks.releaseQuotaRequest(runId)
                }
                if (!isCurrentRun(runId)) return@launch
                callbacks.logError("Agent intent classification failed", e)
                val localError = e.localizedMessage
                    ?: "Unable to understand goal with Neon AI. Check connection and retry."
                val combinedError = if (backendFailureNote != null) {
                    "Backend: $backendFailureNote | On-device: $localError"
                } else {
                    localError
                }
                replaceRunIfCurrent(
                    runId,
                    NeonAgentPlanner.buildFailedAnalysisRun(
                        goal = clean,
                        errorMessage = combinedError,
                        enabledMemoryCount = enabledMemories.size,
                        nowLabel = startedAt
                    ).copy(id = runId)
                )
            }
        }
    }

    fun submitAgentFlightRoute(
        stepId: String,
        origin: String,
        dest: String,
        dateIso: String,
        returnDate: String = "",
        adults: String = ""
    ): String? {
        val current = _activeAgentRun.value ?: return "No active agent task."
        val target = current.steps.firstOrNull { it.id == stepId }
            ?: return "Flight step is no longer active."
        if (target.toolType != AgentToolType.SEARCH_FLIGHTS || target.status != AgentStepStatus.NEEDS_INPUT) {
            return "This step is not waiting for flight route details."
        }
        val dateErr = FlightBookingValidator.validateDepartureDate(dateIso)
        if (dateErr != null) return dateErr
        val (updated, routeErr) = NeonAgentPlanner.resolveFlightRoute(
            run = current,
            stepId = stepId,
            rawOrigin = origin,
            rawDest = dest,
            rawDateIso = dateIso,
            rawReturnDateIso = returnDate,
            rawAdults = adults
        )
        if (routeErr != null) return routeErr
        if (!replaceRunIfCurrent(current.id, updated)) return "Active agent task changed."
        advanceAgentRun(current.id)
        return null
    }

    fun approveAgentStep(stepId: String) {
        val current = _activeAgentRun.value ?: return
        val target = current.steps.firstOrNull { it.id == stepId } ?: return
        if (target.status != AgentStepStatus.WAITING_APPROVAL) return
        val updated = NeonAgentPlanner.updateStep(current, stepId) {
            it.copy(requiresApproval = false, status = AgentStepStatus.PENDING)
        }
        if (replaceRunIfCurrent(current.id, updated)) {
            advanceAgentRun(current.id)
        }
    }

    fun skipAgentStep(stepId: String) {
        val current = _activeAgentRun.value ?: return
        val target = current.steps.firstOrNull { it.id == stepId } ?: return
        val skippable = target.status == AgentStepStatus.PENDING ||
            target.status == AgentStepStatus.NEEDS_INPUT ||
            target.status == AgentStepStatus.WAITING_APPROVAL ||
            target.status == AgentStepStatus.FAILED
        if (!skippable) return
        val updated = NeonAgentPlanner.updateStep(current, stepId) {
            it.copy(status = AgentStepStatus.SKIPPED, resultSummary = "Skipped by user.", errorMessage = null)
        }
        if (replaceRunIfCurrent(current.id, updated)) {
            advanceAgentRun(current.id)
        }
    }

    fun retryAgentStep(stepId: String) {
        val current = _activeAgentRun.value ?: return
        val target = current.steps.firstOrNull { it.id == stepId } ?: return
        if (target.status != AgentStepStatus.FAILED) return
        if (target.toolType == AgentToolType.ANALYZE_CONTEXT && current.steps.size == 1) {
            startAgentTask(current.goal)
            return
        }
        val updated = NeonAgentPlanner.updateStep(current, stepId) {
            it.copy(
                status = AgentStepStatus.PENDING,
                errorMessage = null,
                resultSummary = null,
                durationMs = 0L,
                attempts = 0,
                verified = false,
                recoveredFromRetry = false
            )
        }
        if (replaceRunIfCurrent(current.id, updated)) {
            advanceAgentRun(current.id)
        }
    }

    fun dismissAgentRun() {
        activeRunId = null
        cancelActiveJob()
        _activeAgentRun.value = null
    }

    private fun cancelActiveJob() {
        agentRunnerJob?.cancel()
        agentRunnerJob = null
        inFlightStepIds.clear()
    }

    private fun isCurrentRun(runId: String): Boolean =
        activeRunId == runId && _activeAgentRun.value?.id == runId

    private fun replaceRunIfCurrent(runId: String, next: AgentRun): Boolean {
        var replaced = false
        _activeAgentRun.update { current ->
            if (current != null && current.id == runId && activeRunId == runId) {
                replaced = true
                next
            } else {
                current
            }
        }
        return replaced
    }

    private fun updateRunIfCurrent(runId: String, transform: (AgentRun) -> AgentRun) {
        _activeAgentRun.update { current ->
            if (current != null && current.id == runId && activeRunId == runId) {
                transform(current)
            } else {
                current
            }
        }
    }

    private fun advanceAgentRun(runId: String) {
        val existing = agentRunnerJob
        if (existing?.isActive == true) {
            // Ensure pending work made available right as the previous job finishes is not missed.
            existing.invokeOnCompletion { cause ->
                if (cause == null && isCurrentRun(runId)) {
                    val run = _activeAgentRun.value
                    if (run != null && NeonAgentPlanner.parallelBatch(run.steps).isNotEmpty()) {
                        scope.launch {
                            if (isCurrentRun(runId) && agentRunnerJob?.isActive != true) {
                                runPendingAgentSteps(runId)
                            }
                        }
                    }
                }
            }
            return
        }
        agentRunnerJob = scope.launch {
            runPendingAgentSteps(runId)
        }
    }

    private suspend fun runPendingAgentSteps(runId: String) {
        while (isCurrentRun(runId)) {
            currentCoroutineContext().ensureActive()
            val run = _activeAgentRun.value ?: break
            val batch = NeonAgentPlanner.parallelBatch(run.steps)
                .filterNot { it.id in inFlightStepIds }
            if (batch.isEmpty()) break

            if (batch.size == 1 && batch.first().requiresApproval) {
                val approvalStep = batch.first()
                updateRunIfCurrent(runId) {
                    NeonAgentPlanner.updateStep(it, approvalStep.id) { step ->
                        step.copy(status = AgentStepStatus.WAITING_APPROVAL)
                    }
                }
                break
            }

            val claimed = batch.filter { inFlightStepIds.add(it.id) }
            if (claimed.isEmpty()) break
            val claimedIds = claimed.map { it.id }.toSet()
            updateRunIfCurrent(runId) { active ->
                val updated = active.steps.map { step ->
                    if (step.id in claimedIds) step.copy(status = AgentStepStatus.RUNNING, errorMessage = null) else step
                }
                active.copy(steps = updated, status = NeonAgentPlanner.deriveRunStatus(updated))
            }

            try {
                if (claimed.size == 1) {
                    executeAgentStep(runId, claimed.first())
                } else {
                    coroutineScope {
                        claimed.map { step ->
                            async { executeAgentStep(runId, step) }
                        }.awaitAll()
                    }
                }
            } finally {
                inFlightStepIds.removeAll(claimedIds)
            }
        }
    }

    private suspend fun executeAgentStep(runId: String, step: AgentStep) {
        val run = _activeAgentRun.value?.takeIf { it.id == runId } ?: return
        val executionResult = NeonToolRegistry.executeWithPolicy(step) {
            currentCoroutineContext().ensureActive()
            if (!isCurrentRun(runId)) {
                throw CancellationException("Agent run was replaced or dismissed.")
            }
            when (step.toolType) {
                AgentToolType.ANALYZE_CONTEXT -> {
                    val activeMem = callbacks.enabledMemoryTexts().size
                    ToolActionOutput.Success(
                        "Context ready: ${callbacks.selectedPersona().title} • $activeMem active memory item(s)."
                    )
                }
                AgentToolType.SAVE_MEMORY -> {
                    val text = step.payload["memoryText"].orEmpty().trim()
                    val saveError = callbacks.addMemory(text)
                    if (saveError != null) {
                        ToolActionOutput.Error(saveError, retryable = false)
                    } else {
                        ToolActionOutput.Success("Saved locally to Neon Memory: \"$text\"")
                    }
                }
                AgentToolType.ADD_PLANNER_TASK -> {
                    val title = step.payload["title"].orEmpty().ifBlank { run.goal.take(90) }
                    val dateIso = step.payload["dateIso"].orEmpty().ifBlank { todayIsoProvider() }
                    val category = step.payload["category"].orEmpty().ifBlank { "Daily" }
                    callbacks.addPlannerTask(title, dateIso, "09:00", category, true)
                    ToolActionOutput.Success("Added \"$title\" to Daily Planner ($category • $dateIso).")
                }
                AgentToolType.SEARCH_FLIGHTS -> executeFlightSearch(runId, step)
                AgentToolType.OPEN_FLIGHT_CHECKOUT -> {
                    callbacks.openFlightCheckoutTab()
                    ToolActionOutput.Success(
                        "Handoff approved. Opened Flights tab — no payment has been charged or confirmed yet until the provider verifies the transaction."
                    )
                }
                AgentToolType.OPEN_FOOTBALL_KINGDOM -> {
                    val tabName = step.payload["tab"].orEmpty().uppercase(Locale.US)
                    val targetTab = KingdomTab.entries.firstOrNull { it.name == tabName } ?: KingdomTab.HOME
                    val coachDraft = step.payload["coachDraft"]?.takeIf { it.isNotBlank() }
                    callbacks.openFootballKingdom(targetTab, coachDraft)
                    ToolActionOutput.Success(
                        "Opened Neon Football Kingdom (${targetTab.name.lowercase(Locale.US).replaceFirstChar(Char::uppercase)})."
                    )
                }
                AgentToolType.RESEARCH_COUNCIL -> {
                    val topic = step.payload["topic"].orEmpty().ifBlank { run.goal }
                    val councilResult = callbacks.runResearchCouncilWithRequest?.invoke(topic, runId)
                        ?: callbacks.runResearchCouncil(topic)
                    when (councilResult) {
                        is AiCouncilUiState.Completed ->
                            ToolActionOutput.Success("${councilResult.result.completedCount}/${councilResult.result.totalRequested} AI research sections ready below.")
                        is AiCouncilUiState.NotConfigured ->
                            ToolActionOutput.Success("5-AI backend not configured yet — showing official handoff links.")
                        is AiCouncilUiState.Error ->
                            ToolActionOutput.Error(councilResult.message, retryable = true)
                        else ->
                            ToolActionOutput.Success("Research council updated.")
                    }
                }
                AgentToolType.CODE_ARCHITECT -> {
                    val task = step.payload["task"].orEmpty().ifBlank { run.goal }
                    val instruction = "Act as Neon's Senior Code Architect. For this engineering task:\n$task\n\nProvide:\n1. Architecture & modules\n2. Key edge cases & security checks\n3. Minimal unit test plan."
                    val message = callbacks.runSpecialistPromptWithRequest?.invoke(instruction, NeonPersona.ARCHITECT, runId)
                        ?: callbacks.runSpecialistPrompt(instruction, NeonPersona.ARCHITECT)
                    deliverSpecialistMessage(
                        runId = runId,
                        message = message,
                        emptyError = "Code Architect returned empty output.",
                        successPrefix = "Code architecture & test plan delivered"
                    )
                }
                AgentToolType.DOCUMENT_SYNTHESIS -> {
                    val topic = step.payload["topic"].orEmpty().ifBlank { run.goal }
                    val instruction = "Act as Neon's Document Specialist. Produce a crisp, well-structured brief for:\n$topic\n\nInclude: Executive Summary, Key Points, and Next Actions."
                    val message = callbacks.runSpecialistPromptWithRequest?.invoke(instruction, null, runId)
                        ?: callbacks.runSpecialistPrompt(instruction, null)
                    deliverSpecialistMessage(
                        runId = runId,
                        message = message,
                        emptyError = "Document Specialist returned empty output.",
                        successPrefix = "Structured document brief delivered"
                    )
                }
                AgentToolType.AI_BRIEF -> {
                    val currentRun = _activeAgentRun.value?.takeIf { it.id == runId } ?: run
                    val handoffContext = NeonAgentPlanner.buildSynthesisContext(currentRun, step.id)
                    val briefInstruction = if (handoffContext.isNotBlank()) {
                        "Create a concise 3-bullet action brief (no fluff) synthesizing these completed agent outputs:\n$handoffContext\n\nOriginal goal:\n${run.goal}"
                    } else {
                        "Create a concise 3-bullet action brief (no fluff) for this goal:\n${run.goal}"
                    }
                    val message = callbacks.runSpecialistPromptWithRequest?.invoke(briefInstruction, null, runId)
                        ?: callbacks.runSpecialistPrompt(briefInstruction, null)
                    deliverSpecialistMessage(
                        runId = runId,
                        message = message,
                        emptyError = "AI brief returned empty output.",
                        successPrefix = "Action brief delivered to chat via"
                    )
                }
            }
        }

        if (!isCurrentRun(runId)) return
        when (executionResult) {
            is ToolExecutionResult.Succeeded -> updateRunIfCurrent(runId) {
                NeonAgentPlanner.updateStep(it, step.id) { existing ->
                    existing.copy(
                        status = AgentStepStatus.SUCCEEDED,
                        resultSummary = executionResult.summary,
                        errorMessage = null,
                        durationMs = executionResult.durationMs,
                        attempts = executionResult.attempts,
                        verified = executionResult.verified,
                        recoveredFromRetry = executionResult.recoveredFromRetry
                    )
                }
            }
            is ToolExecutionResult.NeedsInput -> updateRunIfCurrent(runId) {
                NeonAgentPlanner.updateStep(it, step.id) { existing ->
                    existing.copy(
                        status = AgentStepStatus.NEEDS_INPUT,
                        title = executionResult.title,
                        description = executionResult.description,
                        errorMessage = null,
                        durationMs = executionResult.durationMs,
                        attempts = executionResult.attempts,
                        verified = false,
                        recoveredFromRetry = false
                    )
                }
            }
            is ToolExecutionResult.Failed -> updateRunIfCurrent(runId) {
                NeonAgentPlanner.updateStep(it, step.id) { existing ->
                    existing.copy(
                        status = AgentStepStatus.FAILED,
                        errorMessage = executionResult.errorMessage,
                        durationMs = executionResult.durationMs,
                        attempts = executionResult.attempts,
                        verified = false,
                        recoveredFromRetry = false
                    )
                }
            }
        }
    }

    private fun executeFlightSearch(runId: String, step: AgentStep): ToolActionOutput {
        val origin = NeonAgentPlanner.normalizeIata(step.payload["origin"])
        val dest = NeonAgentPlanner.normalizeIata(step.payload["dest"])
        val dateIso = step.payload["dateIso"].orEmpty().ifBlank { defaultDateProvider() }
        val cabin = step.payload["cabin"].orEmpty().ifBlank { "Economy" }
        if (origin == null || dest == null || origin == dest) {
            return ToolActionOutput.NeedsInput(
                title = "Airport route required",
                description = "Enter valid 3-letter origin and destination airports (for example, AUS → CDG) to search flights."
            )
        }
        val adults = step.payload["adults"]?.toIntOrNull()?.coerceIn(1, 6) ?: 1
        val returnDate = (step.payload["returnDateIso"] ?: step.payload["returnDate"])
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
        val req = FlightSearchRequest(
            originCode = origin,
            destCode = dest,
            departureDate = dateIso,
            cabinClass = cabin,
            adults = adults,
            returnDate = returnDate
        )
        val validationError = FlightBookingValidator.validateSearchRequest(req)
        if (validationError != null) {
            return ToolActionOutput.Error(validationError, retryable = false)
        }
        if (!isCurrentRun(runId)) {
            throw CancellationException("Agent run was replaced or dismissed.")
        }
        callbacks.openFlightsTab()
        return if (callbacks.isLiveFlightBackendConfigured()) {
            callbacks.startLiveFlightSearch(req)
            ToolActionOutput.Success("Opened Flight Shop & started live fare search for $origin → $dest ($dateIso).")
        } else {
            ToolActionOutput.Success("Validated $origin → $dest ($dateIso). Connect your backend in Controls → Backend for live offers, or use official airline checkout inside Neon Shop.")
        }
    }

    private suspend fun deliverSpecialistMessage(
        runId: String,
        message: AgentGeneratedMessage,
        emptyError: String,
        successPrefix: String
    ): ToolActionOutput {
        currentCoroutineContext().ensureActive()
        if (!isCurrentRun(runId)) {
            throw CancellationException("Agent run was replaced or dismissed.")
        }
        val reply = message.text.trim()
        if (reply.isEmpty()) {
            return ToolActionOutput.Error(emptyError, retryable = true)
        }
        callbacks.deliverMessage(message.copy(text = reply))
        return ToolActionOutput.Success(
            if (successPrefix.endsWith("via")) {
                "$successPrefix ${message.engineUsed.displayName}."
            } else {
                "$successPrefix (${message.engineUsed.displayName})."
            }
        )
    }
}
