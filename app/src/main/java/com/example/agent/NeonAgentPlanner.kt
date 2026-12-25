package com.example.agent

import com.example.travel.FlightBookingValidator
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
    private val CABINS = listOf("Economy", "Premium Economy", "Business", "First")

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
        intentSourceLabel: String? = null,
        todayIso: String? = null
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
            fun travelDate(raw: String?): String? = raw?.trim()?.takeIf {
                FlightBookingValidator.isValidIsoDate(it) &&
                    (todayIso == null || FlightBookingValidator.validateDepartureDate(it, todayIso) == null)
            }

            val dateIso = travelDate(flightIntent.departureDateIso)
            val returnDate = travelDate(flightIntent.returnDateIso)
            val roundTrip = flightIntent.wantsRoundTrip || flightIntent.returnDateIso != null
            val adults = flightIntent.adults ?: 1
            val cabin = CABINS.firstOrNull { it.equals(flightIntent.cabinClass?.trim(), ignoreCase = true) } ?: "Economy"
            val missing = buildList {
                if (origin == null || dest == null || origin == dest) add("distinct departure and arrival airports")
                if (dateIso == null) add("a departure date")
                if (roundTrip && (returnDate == null || dateIso != null && returnDate < dateIso)) add("a valid return date")
                if (adults !in 1..6) add("an adult count between 1 and 6")
            }
            val payload = buildMap {
                if (origin != null) put("origin", origin)
                if (dest != null) put("dest", dest)
                if (dateIso != null) put("dateIso", dateIso)
                if (returnDate != null) put("returnDateIso", returnDate)
                put("roundTrip", roundTrip.toString())
                put("adults", adults.toString())
                put("cabin", cabin)
                put("wantsCheckout", flightIntent.wantsCheckout.toString())
            }

            if (missing.isEmpty()) {
                steps += flightSearchStep(payload)
                if (flightIntent.wantsCheckout) steps += checkoutHandoffStep()
            } else {
                steps += AgentStep(
                    id = newStepId("flt"),
                    title = "Travel details required",
                    description = "Provide ${missing.joinToString(", ")} to search flights.",
                    toolType = AgentToolType.SEARCH_FLIGHTS,
                    requiresApproval = false,
                    status = AgentStepStatus.NEEDS_INPUT,
                    payload = payload
                )
            }
        }

        val plannerIntent = intent.planner
        if (plannerIntent != null && plannerIntent.title.isNotBlank()) {
            val taskTitle = plannerIntent.title.trim().take(90)
            val dateIso = plannerIntent.dateIso?.trim()?.takeIf { FlightBookingValidator.isValidIsoDate(it) } ?: defaultDateIso
            val category = plannerIntent.category.trim().takeIf { it in setOf("Daily", "Study", "Soccer", "Travel") } ?: "Daily"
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
        rawDateIso: String,
        rawReturnDate: String? = null,
        rawAdults: String? = null
    ): Pair<AgentRun, String?> {
        val step = run.steps.firstOrNull {
            it.id == stepId && it.toolType == AgentToolType.SEARCH_FLIGHTS && it.status == AgentStepStatus.NEEDS_INPUT
        } ?: return run to "This step is no longer waiting for travel details."
        val origin = normalizeIata(rawOrigin)
        val dest = normalizeIata(rawDest)
        val dateIso = rawDateIso.trim()
        val returnDate = (rawReturnDate ?: step.payload["returnDateIso"]).orEmpty().trim()
        val adults = (rawAdults ?: step.payload["adults"] ?: "1").toIntOrNull()
        if (origin == null || dest == null || origin == dest) {
            return run to "Use distinct 3-letter airport codes (for example, AUS and CDG)."
        }
        if (!FlightBookingValidator.isValidIsoDate(dateIso)) {
            return run to "Enter a valid departure date in YYYY-MM-DD format."
        }
        if (step.payload["roundTrip"].toBoolean() || returnDate.isNotEmpty()) {
            if (!FlightBookingValidator.isValidIsoDate(returnDate) || returnDate < dateIso) {
                return run to "Enter a valid return date on or after departure."
            }
        }
        if (adults == null || adults !in 1..6) return run to "Enter an adult count between 1 and 6."
        val payload = step.payload + mapOf(
            "origin" to origin, "dest" to dest, "dateIso" to dateIso,
            "returnDateIso" to returnDate, "adults" to adults.toString()
        )
        val updated = run.steps.flatMap {
            if (it.id != stepId) listOf(it) else buildList {
                add(flightSearchStep(payload).copy(id = stepId))
                if (payload["wantsCheckout"].toBoolean()) add(checkoutHandoffStep())
            }
        }
        return run.copy(steps = updated, status = deriveRunStatus(updated)) to null
    }

    private fun flightSearchStep(payload: Map<String, String>) = AgentStep(
        id = newStepId("flt"),
        title = "Search flights (${payload["origin"]} → ${payload["dest"]})",
        description = buildString {
            append("${payload["dateIso"]} • ${payload["adults"]} adult(s) • ${payload["cabin"]}")
            payload["returnDateIso"]?.takeIf { it.isNotBlank() }?.let { append(" • Return $it") }
        },
        toolType = AgentToolType.SEARCH_FLIGHTS,
        requiresApproval = false,
        payload = payload
    )

    private fun checkoutHandoffStep() = AgentStep(
        id = newStepId("pay"),
        title = "Review flight options",
        description = "Approve opening the flight shop to review a fare and traveler details. Payment requires separate confirmation in Stripe Checkout.",
        toolType = AgentToolType.OPEN_FLIGHT_CHECKOUT,
        requiresApproval = true
    )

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
        return when (steps.firstOrNull { it.status in setOf(
            AgentStepStatus.RUNNING, AgentStepStatus.PENDING,
            AgentStepStatus.NEEDS_INPUT, AgentStepStatus.WAITING_APPROVAL
        ) }?.status) {
            AgentStepStatus.RUNNING, AgentStepStatus.PENDING -> AgentRunStatus.RUNNING
            AgentStepStatus.NEEDS_INPUT -> AgentRunStatus.NEEDS_INPUT
            AgentStepStatus.WAITING_APPROVAL -> AgentRunStatus.PAUSED_FOR_APPROVAL
            else -> if (steps.any { it.status == AgentStepStatus.FAILED }) AgentRunStatus.PARTIAL_FAILURE
                else AgentRunStatus.COMPLETED
        }
    }

    private fun newStepId(prefix: String): String =
        "${prefix}_${UUID.randomUUID().toString().take(6)}"
}
