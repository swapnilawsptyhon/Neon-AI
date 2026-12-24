package com.example.agent

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/**
 * Pure planner & state-machine reducer for Neon AI's multi-step agent runs.
 * Intent classification runs via Firebase AI Logic (see NeonAiEngine.classifyAgentIntent);
 * this object converts structured intents into permission-gated steps without guessing
 * missing flight routes or falling back to hardcoded defaults.
 */
object NeonAgentPlanner {

    private val IATA_REGEX = Regex("^[A-Z]{3}$")
    private val ISO_DATE_REGEX = Regex("^\\d{4}-\\d{2}-\\d{2}$")

    fun buildAnalyzingRun(
        goal: String,
        enabledMemoryCount: Int,
        nowLabel: String = SimpleDateFormat("HH:mm", Locale.US).format(Date())
    ): AgentRun {
        val cleanGoal = goal.trim()
        return AgentRun(
            id = "run_${UUID.randomUUID().toString().take(8)}",
            goal = cleanGoal,
            steps = listOf(
                AgentStep(
                    id = newStepId("ctx"),
                    title = "Understand intent & active context",
                    description = if (enabledMemoryCount > 0) {
                        "Analyzing your goal with Neon AI and $enabledMemoryCount active preference(s)…"
                    } else {
                        "Analyzing your goal with Neon AI…"
                    },
                    toolType = AgentToolType.ANALYZE_CONTEXT,
                    requiresApproval = false,
                    status = AgentStepStatus.RUNNING
                )
            ),
            status = AgentRunStatus.RUNNING,
            memoryCountUsed = enabledMemoryCount,
            startedAtLabel = nowLabel
        )
    }

    fun buildFailedAnalysisRun(
        goal: String,
        errorMessage: String,
        enabledMemoryCount: Int,
        nowLabel: String = SimpleDateFormat("HH:mm", Locale.US).format(Date())
    ): AgentRun = AgentRun(
        id = "run_${UUID.randomUUID().toString().take(8)}",
        goal = goal.trim(),
        steps = listOf(
            AgentStep(
                id = newStepId("ctx"),
                title = "Understand intent & active context",
                description = "Could not classify your goal using Neon AI.",
                toolType = AgentToolType.ANALYZE_CONTEXT,
                requiresApproval = false,
                status = AgentStepStatus.FAILED,
                errorMessage = errorMessage
            )
        ),
        status = AgentRunStatus.PARTIAL_FAILURE,
        memoryCountUsed = enabledMemoryCount,
        startedAtLabel = nowLabel
    )

    fun buildPlanFromIntent(
        goal: String,
        intent: AgentIntentPlan,
        enabledMemoryCount: Int,
        requireActionConfirmation: Boolean,
        defaultDateIso: String,
        nowLabel: String = SimpleDateFormat("HH:mm", Locale.US).format(Date()),
        existingRunId: String? = null,
        intentSourceLabel: String? = null
    ): AgentRun {
        val cleanGoal = goal.trim()
        val steps = mutableListOf<AgentStep>()
        val baseSummary = intent.summary.ifBlank { "Intent understood via Neon AI." }
        val fullSummary = if (!intentSourceLabel.isNullOrBlank()) {
            "$baseSummary ($intentSourceLabel)"
        } else {
            baseSummary
        }

        steps += AgentStep(
            id = newStepId("ctx"),
            title = "Understand intent & active context",
            description = if (enabledMemoryCount > 0) {
                "Read your goal alongside $enabledMemoryCount active local preference(s)."
            } else {
                "Read your goal with no saved memory context."
            },
            toolType = AgentToolType.ANALYZE_CONTEXT,
            requiresApproval = false,
            status = AgentStepStatus.SUCCEEDED,
            resultSummary = fullSummary
        )

        val memoryIntent = intent.memory
        if (memoryIntent != null && memoryIntent.memoryText.isNotBlank()) {
            val memoryText = memoryIntent.memoryText.trim().take(180)
            steps += AgentStep(
                id = newStepId("mem"),
                title = "Save to Neon Memory",
                description = "Store locally on device: \"$memoryText\"",
                toolType = AgentToolType.SAVE_MEMORY,
                requiresApproval = true,
                payload = mapOf("memoryText" to memoryText)
            )
        }

        val flightIntent = intent.flight
        if (flightIntent != null) {
            val origin = normalizeIata(flightIntent.originCode)
            val dest = normalizeIata(flightIntent.destCode)
            val dateIso = flightIntent.departureDateIso?.trim()?.takeIf { ISO_DATE_REGEX.matches(it) } ?: defaultDateIso
            val cabin = flightIntent.cabinClass?.trim()?.takeIf { it.isNotBlank() } ?: "Economy"
            val hasValidRoute = origin != null && dest != null && origin != dest

            if (hasValidRoute) {
                steps += AgentStep(
                    id = newStepId("flt"),
                    title = "Prepare flight comparison ($origin → $dest)",
                    description = "Opens Flight Booking tab and validates route & travel date ($dateIso).",
                    toolType = AgentToolType.SEARCH_FLIGHTS,
                    requiresApproval = false,
                    payload = mapOf(
                        "origin" to origin,
                        "dest" to dest,
                        "dateIso" to dateIso,
                        "cabin" to cabin,
                        "wantsCheckout" to flightIntent.wantsCheckout.toString()
                    )
                )
                if (flightIntent.wantsCheckout) {
                    steps += AgentStep(
                        id = newStepId("pay"),
                        title = "Authorize payment & checkout",
                        description = "Requires your explicit approval before opening hosted HTTPS checkout. No charge is confirmed until the payment provider verifies it.",
                        toolType = AgentToolType.OPEN_FLIGHT_CHECKOUT,
                        requiresApproval = true,
                        payload = mapOf("origin" to origin, "dest" to dest, "dateIso" to dateIso, "cabin" to cabin)
                    )
                }
            } else {
                val missingHint = intent.missingInfoPrompt?.takeIf { it.isNotBlank() }
                    ?: "Enter valid 3-letter departure and arrival airport codes (e.g. AUS → CDG) to search flights."
                steps += AgentStep(
                    id = newStepId("flt"),
                    title = "Airport route required",
                    description = missingHint,
                    toolType = AgentToolType.SEARCH_FLIGHTS,
                    requiresApproval = false,
                    status = AgentStepStatus.NEEDS_INPUT,
                    payload = buildMap {
                        if (origin != null) put("origin", origin)
                        if (dest != null) put("dest", dest)
                        put("dateIso", dateIso)
                        put("cabin", cabin)
                        put("wantsCheckout", flightIntent.wantsCheckout.toString())
                    }
                )
            }
        }

        val plannerIntent = intent.planner
        if (plannerIntent != null && plannerIntent.title.isNotBlank()) {
            val taskTitle = plannerIntent.title.trim().take(90)
            val dateIso = plannerIntent.dateIso?.trim()?.takeIf { ISO_DATE_REGEX.matches(it) } ?: defaultDateIso
            val category = plannerIntent.category.trim().ifBlank { "Daily" }
            steps += AgentStep(
                id = newStepId("pln"),
                title = "Create planner task",
                description = "Adds \"$taskTitle\" ($category • $dateIso) to your local Daily Planner.",
                toolType = AgentToolType.ADD_PLANNER_TASK,
                requiresApproval = false,
                payload = mapOf("title" to taskTitle, "dateIso" to dateIso, "category" to category)
            )
        }

        val footballIntent = intent.football
        if (footballIntent != null) {
            val allowedTabs = setOf("HOME", "CHALLENGES", "SKILLS", "QUIZ", "BADGES", "COACH")
            val targetTab = footballIntent.targetTab.trim().uppercase(Locale.US)
                .takeIf { it in allowedTabs } ?: "HOME"
            steps += AgentStep(
                id = newStepId("fb"),
                title = "Open Neon Football Kingdom",
                description = "Launches your progression dashboard directly at the $targetTab view.",
                toolType = AgentToolType.OPEN_FOOTBALL_KINGDOM,
                requiresApproval = false,
                payload = mapOf("tab" to targetTab)
            )
        }

        val researchIntent = intent.research
        if (researchIntent != null && researchIntent.topic.isNotBlank()) {
            val topic = researchIntent.topic.trim()
            steps += AgentStep(
                id = newStepId("res"),
                title = "Run 5-AI Research Council",
                description = "Sends your topic to the configured multi-AI research backend for side-by-side reports.",
                toolType = AgentToolType.RESEARCH_COUNCIL,
                requiresApproval = requireActionConfirmation,
                payload = mapOf("topic" to topic)
            )
        }

        steps += AgentStep(
            id = newStepId("brf"),
            title = "Generate action brief with Neon AI",
            description = "Synthesizes a concise, keyless Gemini summary with clear next steps.",
            toolType = AgentToolType.AI_BRIEF,
            requiresApproval = false,
            payload = mapOf("goal" to cleanGoal)
        )

        return AgentRun(
            id = existingRunId ?: "run_${UUID.randomUUID().toString().take(8)}",
            goal = cleanGoal,
            steps = steps,
            status = deriveRunStatus(steps),
            memoryCountUsed = enabledMemoryCount,
            startedAtLabel = nowLabel
        )
    }

    /**
     * Applies user-supplied airport IATA codes to a NEEDS_INPUT flight step and queues
     * payment authorization (approval-gated) if checkout was requested.
     */
    fun resolveFlightRoute(
        run: AgentRun,
        stepId: String,
        rawOrigin: String,
        rawDest: String,
        rawDateIso: String
    ): Pair<AgentRun, String?> {
        val origin = normalizeIata(rawOrigin)
        val dest = normalizeIata(rawDest)
        val dateIso = rawDateIso.trim()
        if (origin == null || dest == null) {
            return run to "Use valid 3-letter airport IATA codes (for example, AUS and CDG)."
        }
        if (origin == dest) {
            return run to "Origin and destination airports must be different."
        }
        if (!ISO_DATE_REGEX.matches(dateIso)) {
            return run to "Enter departure date in YYYY-MM-DD format."
        }

        var wantsCheckout = false
        var cabin = "Economy"
        val updatedSteps = mutableListOf<AgentStep>()
        for (step in run.steps) {
            if (step.id == stepId) {
                wantsCheckout = step.payload["wantsCheckout"].toBoolean()
                cabin = step.payload["cabin"]?.takeIf { it.isNotBlank() } ?: "Economy"
                updatedSteps += step.copy(
                    title = "Prepare flight comparison ($origin → $dest)",
                    description = "Opens Flight Booking tab and validates route & travel date ($dateIso).",
                    status = AgentStepStatus.PENDING,
                    errorMessage = null,
                    resultSummary = null,
                    payload = step.payload + mapOf(
                        "origin" to origin,
                        "dest" to dest,
                        "dateIso" to dateIso,
                        "cabin" to cabin
                    )
                )
                if (wantsCheckout && run.steps.none { it.toolType == AgentToolType.OPEN_FLIGHT_CHECKOUT }) {
                    updatedSteps += AgentStep(
                        id = newStepId("pay"),
                        title = "Authorize payment & checkout",
                        description = "Requires your explicit approval before opening hosted HTTPS checkout. No charge is confirmed until the payment provider verifies it.",
                        toolType = AgentToolType.OPEN_FLIGHT_CHECKOUT,
                        requiresApproval = true,
                        payload = mapOf("origin" to origin, "dest" to dest, "dateIso" to dateIso, "cabin" to cabin)
                    )
                }
            } else {
                updatedSteps += step
            }
        }
        return run.copy(steps = updatedSteps, status = deriveRunStatus(updatedSteps)) to null
    }

    fun normalizeIata(raw: String?): String? {
        val clean = raw?.trim()?.uppercase(Locale.US).orEmpty()
        return clean.takeIf { IATA_REGEX.matches(it) }
    }

    fun updateStep(
        run: AgentRun,
        stepId: String,
        transform: (AgentStep) -> AgentStep
    ): AgentRun {
        val updatedSteps = run.steps.map { step ->
            if (step.id == stepId) transform(step) else step
        }
        return run.copy(
            steps = updatedSteps,
            status = deriveRunStatus(updatedSteps)
        )
    }

    fun deriveRunStatus(steps: List<AgentStep>): AgentRunStatus {
        if (steps.isEmpty()) return AgentRunStatus.IDLE
        return when {
            steps.any { it.status == AgentStepStatus.RUNNING } -> AgentRunStatus.RUNNING
            steps.any { it.status == AgentStepStatus.NEEDS_INPUT } -> AgentRunStatus.NEEDS_INPUT
            steps.any { it.status == AgentStepStatus.WAITING_APPROVAL } -> AgentRunStatus.PAUSED_FOR_APPROVAL
            steps.any { it.status == AgentStepStatus.PENDING } -> AgentRunStatus.RUNNING
            steps.any { it.status == AgentStepStatus.FAILED } -> AgentRunStatus.PARTIAL_FAILURE
            else -> AgentRunStatus.COMPLETED
        }
    }

    private fun newStepId(prefix: String): String =
        "${prefix}_${UUID.randomUUID().toString().take(6)}"
}
