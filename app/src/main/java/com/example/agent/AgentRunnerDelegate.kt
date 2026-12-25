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
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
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
    val logError: (String, Throwable) -> Unit = { _, _ -> }
)

/**
 * Cohesive orchestrator for Neon's multi-step agent lifecycle:
 * intent classification (backend Gemini → keyless Firebase AI Logic),
 * NEEDS_INPUT & approval barriers, parallel safe tool execution,
 * and [NeonToolRegistry] policy verification & trace capture.
 */
class AgentRunnerDelegate(
    private val scope: CoroutineScope,
    private val callbacks: AgentRunnerCallbacks,
    private val todayIsoProvider: () -> String = { FlightBookingValidator.todayIsoDate() },
    private val defaultDateProvider: () -> String = { FlightBookingValidator.defaultDepartureDate(7) }
) {
    private val _activeAgentRun = MutableStateFlow<AgentRun?>(null)
    val activeAgentRun: StateFlow<AgentRun?> = _activeAgentRun.asStateFlow()

    private var agentRunnerJob: Job? = null

    fun startAgentTask(rawGoal: String) {
        val clean = rawGoal.trim()
        if (clean.isEmpty()) return
        agentRunnerJob?.cancel()
        val enabledMemories = callbacks.enabledMemoryTexts()
        val startedAt = callbacks.currentTimestamp()
        val analyzingRun = NeonAgentPlanner.buildAnalyzingRun(
            goal = clean,
            enabledMemoryCount = enabledMemories.size,
            nowLabel = startedAt
        )
        _activeAgentRun.value = analyzingRun

        agentRunnerJob = scope.launch {
            val todayIso = todayIsoProvider()
            var backendFailureNote: String? = null

            when (val backendResult = callbacks.classifyBackendIntent(clean, enabledMemories, todayIso)) {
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
                        existingRunId = analyzingRun.id,
                        intentSourceLabel = "Backend Gemini • ${backendResult.model}$routingLabel",
                        todayIso = todayIso
                    )
                    _activeAgentRun.value = plannedRun
                    runPendingAgentSteps()
                    return@launch
                }

                is BackendIntentResult.NotConfigured, null -> Unit

                is BackendIntentResult.Failure -> {
                    backendFailureNote = backendResult.message
                    callbacks.logWarning("Backend intent failed, attempting Firebase AI Logic: ${backendResult.message}")
                }
            }

            try {
                val (localPlan, engineDisplayName) = callbacks.classifyLocalIntent(clean, enabledMemories, todayIso)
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
                    existingRunId = analyzingRun.id,
                    intentSourceLabel = sourceLabel,
                    todayIso = todayIso
                )
                _activeAgentRun.value = plannedRun
                runPendingAgentSteps()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                callbacks.logError("Agent intent classification failed", e)
                val localError = e.localizedMessage
                    ?: "Unable to understand goal with Neon AI. Check connection and retry."
                val combinedError = if (backendFailureNote != null) {
                    "Backend: $backendFailureNote | On-device: $localError"
                } else {
                    localError
                }
                _activeAgentRun.value = NeonAgentPlanner.buildFailedAnalysisRun(
                    goal = clean,
                    errorMessage = combinedError,
                    enabledMemoryCount = enabledMemories.size,
                    nowLabel = startedAt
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
        _activeAgentRun.value = updated
        advanceAgentRun()
        return null
    }

    fun approveAgentStep(stepId: String) {
        val current = _activeAgentRun.value ?: return
        val target = current.steps.firstOrNull { it.id == stepId } ?: return
        if (target.status != AgentStepStatus.WAITING_APPROVAL) return
        _activeAgentRun.value = NeonAgentPlanner.updateStep(current, stepId) {
            it.copy(requiresApproval = false, status = AgentStepStatus.PENDING)
        }
        advanceAgentRun()
    }

    fun skipAgentStep(stepId: String) {
        val current = _activeAgentRun.value ?: return
        _activeAgentRun.value = NeonAgentPlanner.updateStep(current, stepId) {
            it.copy(status = AgentStepStatus.SKIPPED, resultSummary = "Skipped by user.")
        }
        advanceAgentRun()
    }

    fun retryAgentStep(stepId: String) {
        val current = _activeAgentRun.value ?: return
        val target = current.steps.firstOrNull { it.id == stepId } ?: return
        if (target.toolType == AgentToolType.ANALYZE_CONTEXT && current.steps.size == 1) {
            startAgentTask(current.goal)
            return
        }
        _activeAgentRun.value = NeonAgentPlanner.updateStep(current, stepId) {
            it.copy(status = AgentStepStatus.PENDING, errorMessage = null, resultSummary = null)
        }
        advanceAgentRun()
    }

    fun dismissAgentRun() {
        agentRunnerJob?.cancel()
        _activeAgentRun.value = null
    }

    private fun advanceAgentRun() {
        if (agentRunnerJob?.isActive == true) return
        agentRunnerJob = scope.launch {
            runPendingAgentSteps()
        }
    }

    private suspend fun runPendingAgentSteps() {
        while (true) {
            val run = _activeAgentRun.value ?: break
            val batch = NeonAgentPlanner.parallelBatch(run.steps)
            if (batch.isEmpty()) break
            if (batch.size == 1 && batch.first().requiresApproval) {
                val approvalStep = batch.first()
                _activeAgentRun.update { current ->
                    current?.let {
                        NeonAgentPlanner.updateStep(it, approvalStep.id) { step ->
                            step.copy(status = AgentStepStatus.WAITING_APPROVAL)
                        }
                    }
                }
                break
            }
            val batchIds = batch.map { it.id }.toSet()
            _activeAgentRun.update { current ->
                current?.let { active ->
                    val updated = active.steps.map { step ->
                        if (step.id in batchIds) step.copy(status = AgentStepStatus.RUNNING, errorMessage = null) else step
                    }
                    active.copy(steps = updated, status = NeonAgentPlanner.deriveRunStatus(updated))
                }
            }
            if (batch.size == 1) {
                executeAgentStep(batch.first())
            } else {
                coroutineScope {
                    batch.map { step ->
                        async { executeAgentStep(step) }
                    }.awaitAll()
                }
            }
        }
    }

    private suspend fun executeAgentStep(step: AgentStep) {
        val run = _activeAgentRun.value ?: return
        val executionResult = NeonToolRegistry.executeWithPolicy(step) {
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
                AgentToolType.SEARCH_FLIGHTS -> executeFlightSearch(step)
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
                    when (val councilResult = callbacks.runResearchCouncil(topic)) {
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
                    val message = callbacks.runSpecialistPrompt(
                        "Act as Neon's Senior Code Architect. For this engineering task:\n$task\n\nProvide:\n1. Architecture & modules\n2. Key edge cases & security checks\n3. Minimal unit test plan.",
                        NeonPersona.ARCHITECT
                    )
                    deliverSpecialistMessage(
                        message = message,
                        emptyError = "Code Architect returned empty output.",
                        successPrefix = "Code architecture & test plan delivered"
                    )
                }
                AgentToolType.DOCUMENT_SYNTHESIS -> {
                    val topic = step.payload["topic"].orEmpty().ifBlank { run.goal }
                    val message = callbacks.runSpecialistPrompt(
                        "Act as Neon's Document Specialist. Produce a crisp, well-structured brief for:\n$topic\n\nInclude: Executive Summary, Key Points, and Next Actions.",
                        null
                    )
                    deliverSpecialistMessage(
                        message = message,
                        emptyError = "Document Specialist returned empty output.",
                        successPrefix = "Structured document brief delivered"
                    )
                }
                AgentToolType.AI_BRIEF -> {
                    val currentRun = _activeAgentRun.value ?: run
                    val handoffContext = NeonAgentPlanner.buildSynthesisContext(currentRun, step.id)
                    val briefInstruction = if (handoffContext.isNotBlank()) {
                        "Create a concise 3-bullet action brief (no fluff) synthesizing these completed agent outputs:\n$handoffContext\n\nOriginal goal:\n${run.goal}"
                    } else {
                        "Create a concise 3-bullet action brief (no fluff) for this goal:\n${run.goal}"
                    }
                    val message = callbacks.runSpecialistPrompt(briefInstruction, null)
                    deliverSpecialistMessage(
                        message = message,
                        emptyError = "AI brief returned empty output.",
                        successPrefix = "Action brief delivered to chat via"
                    )
                }
            }
        }

        when (executionResult) {
            is ToolExecutionResult.Succeeded -> _activeAgentRun.update { current ->
                current?.let {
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
            }
            is ToolExecutionResult.NeedsInput -> _activeAgentRun.update { current ->
                current?.let {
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
            }
            is ToolExecutionResult.Failed -> _activeAgentRun.update { current ->
                current?.let {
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
    }

    private fun executeFlightSearch(step: AgentStep): ToolActionOutput {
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
        callbacks.openFlightsTab()
        return if (callbacks.isLiveFlightBackendConfigured()) {
            callbacks.startLiveFlightSearch(req)
            ToolActionOutput.Success("Opened Flight Shop & started live fare search for $origin → $dest ($dateIso).")
        } else {
            ToolActionOutput.Success("Validated $origin → $dest ($dateIso). Connect your backend in Controls → Backend for live offers, or use official airline checkout inside Neon Shop.")
        }
    }

    private fun deliverSpecialistMessage(
        message: AgentGeneratedMessage,
        emptyError: String,
        successPrefix: String
    ): ToolActionOutput {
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
