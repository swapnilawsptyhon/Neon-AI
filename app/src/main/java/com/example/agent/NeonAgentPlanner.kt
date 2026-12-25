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
            var origin = normalizeIata(flightIntent.originCode)
            var dest = normalizeIata(flightIntent.destCode)
            if (origin != null && dest != null && origin == dest) {
                origin = null
                dest = null
            }
            val rawDate = flightIntent.departureDateIso?.trim()?.takeIf { ISO_DATE_REGEX.matches(it) }
            val validToday = todayIso?.trim()?.takeIf { ISO_DATE_REGEX.matches(it) }
            val hadPastDate = rawDate != null && validToday != null && rawDate < validToday
            val dateIso = if (hadPastDate) null else rawDate
            val rawReturnDate = flightIntent.returnDateIso?.trim()?.takeIf { ISO_DATE_REGEX.matches(it) }
            val hadInvalidReturn = rawReturnDate != null && dateIso != null && rawReturnDate < dateIso
            val returnDateIso = if (hadInvalidReturn) null else rawReturnDate
            val wantsRoundTrip = flightIntent.wantsRoundTrip || returnDateIso != null
            val adults = (flightIntent.adults ?: 1).coerceIn(1, 6)
            val cabin = flightIntent.cabinClass?.trim()?.takeIf { it.isNotBlank() } ?: "Economy"

            val missingFields = buildList {
                if (origin == null) add("origin")
                if (dest == null) add("destination")
                if (dateIso == null) add("departureDate")
                if (wantsRoundTrip && returnDateIso == null) add("returnDate")
            }

            if (missingFields.isEmpty()) {
                val validOrigin = origin!!
                val validDest = dest!!
                val validDate = dateIso!!
                val flightPayload = buildMap {
                    put("origin", validOrigin)
                    put("dest", validDest)
                    put("dateIso", validDate)
                    put("cabin", cabin)
                    put("adults", adults.toString())
                    put("wantsRoundTrip", wantsRoundTrip.toString())
                    if (returnDateIso != null) put("returnDateIso", returnDateIso)
                    put("wantsCheckout", flightIntent.wantsCheckout.toString())
                }
                steps += AgentStep(
                    id = newStepId("flt"),
                    title = "Prepare flight comparison ($validOrigin → $validDest)",
                    description = "Opens Flight Booking tab and validates route & travel date ($validDate).",
                    toolType = AgentToolType.SEARCH_FLIGHTS,
                    requiresApproval = false,
                    payload = flightPayload
                )
                if (flightIntent.wantsCheckout) {
                    steps += AgentStep(
                        id = newStepId("pay"),
                        title = "Authorize payment & checkout",
                        description = "Requires your explicit approval before opening hosted HTTPS checkout. No charge is confirmed until the payment provider verifies it.",
                        toolType = AgentToolType.OPEN_FLIGHT_CHECKOUT,
                        requiresApproval = true,
                        payload = buildMap {
                            put("origin", validOrigin)
                            put("dest", validDest)
                            put("dateIso", validDate)
                            put("cabin", cabin)
                            put("adults", adults.toString())
                            if (returnDateIso != null) put("returnDateIso", returnDateIso)
                        }
                    )
                }
            } else {
                val missingHint = intent.missingInfoPrompt
                    ?.takeIf {
                        it.isNotBlank() &&
                            !hadPastDate &&
                            !hadInvalidReturn &&
                            !(dateIso == null && it.contains("airport", ignoreCase = true) && !it.contains("date", ignoreCase = true)) &&
                            !(wantsRoundTrip && returnDateIso == null && !it.contains("return", ignoreCase = true))
                    }
                    ?: formatMissingFlightHint(
                        origin = origin,
                        dest = dest,
                        dateIso = dateIso,
                        hadPastDate = hadPastDate,
                        needsReturnDate = wantsRoundTrip && returnDateIso == null,
                        hadInvalidReturn = hadInvalidReturn
                    )
                val stepTitle = when {
                    dest != null && origin == null -> "Details needed for flight to $dest"
                    origin != null && dest == null -> "Destination & date needed"
                    missingFields == listOf("departureDate") -> "Departure date required"
                    missingFields == listOf("returnDate") -> "Return date required"
                    else -> "Flight details required"
                }
                steps += AgentStep(
                    id = newStepId("flt"),
                    title = stepTitle,
                    description = missingHint,
                    toolType = AgentToolType.SEARCH_FLIGHTS,
                    requiresApproval = false,
                    status = AgentStepStatus.NEEDS_INPUT,
                    payload = buildMap {
                        if (origin != null) put("origin", origin)
                        if (dest != null) put("dest", dest)
                        if (dateIso != null) put("dateIso", dateIso)
                        if (returnDateIso != null) put("returnDateIso", returnDateIso)
                        put("cabin", cabin)
                        put("adults", adults.toString())
                        put("wantsRoundTrip", wantsRoundTrip.toString())
                        put("wantsCheckout", flightIntent.wantsCheckout.toString())
                        put("missingFields", missingFields.joinToString(","))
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
            val allowedTabs = setOf("HOME", "MATCHES", "CHALLENGES", "SKILLS", "QUIZ", "BADGES", "COACH")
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

        val codingIntent = intent.coding
        if (codingIntent != null && codingIntent.task.isNotBlank()) {
            val task = codingIntent.task.trim().take(240)
            steps += AgentStep(
                id = newStepId("cod"),
                title = "Draft code architecture & plan",
                description = "Generates a structured implementation breakdown and test checklist for: \"$task\"",
                toolType = AgentToolType.CODE_ARCHITECT,
                requiresApproval = false,
                payload = mapOf("task" to task)
            )
        }

        val documentIntent = intent.document
        if (documentIntent != null && documentIntent.topic.isNotBlank()) {
            val topic = documentIntent.topic.trim().take(240)
            steps += AgentStep(
                id = newStepId("doc"),
                title = "Prepare structured document brief",
                description = "Drafts a clean outline, key takeaways, and action items for: \"$topic\"",
                toolType = AgentToolType.DOCUMENT_SYNTHESIS,
                requiresApproval = false,
                payload = mapOf("topic" to topic)
            )
        }

        steps += AgentStep(
            id = newStepId("brf"),
            title = "Generate action brief with Neon AI",
            description = "Synthesizes a concise, keyless Gemini summary with completed agent handoffs and next steps.",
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
        rawReturnDateIso: String = "",
        rawAdults: String = ""
    ): Pair<AgentRun, String?> {
        val origin = normalizeIata(rawOrigin)
        val dest = normalizeIata(rawDest)
        val dateIso = rawDateIso.trim()
        val existingStep = run.steps.firstOrNull { it.id == stepId }
        val wantsRoundTrip = existingStep?.payload?.get("wantsRoundTrip").toBoolean()
        val existingAdults = existingStep?.payload?.get("adults")?.toIntOrNull()?.takeIf { it in 1..6 } ?: 1
        val returnDateIso = rawReturnDateIso.trim()
        val adultsClean = rawAdults.trim()
        if (origin == null || dest == null) {
            return run to "Use valid 3-letter airport IATA codes (for example, AUS and CDG)."
        }
        if (origin == dest) {
            return run to "Origin and destination airports must be different."
        }
        if (!ISO_DATE_REGEX.matches(dateIso)) {
            return run to "Enter departure date in YYYY-MM-DD format."
        }
        if (wantsRoundTrip && returnDateIso.isEmpty()) {
            return run to "Enter a return date in YYYY-MM-DD format for your round-trip flight."
        }
        if (returnDateIso.isNotEmpty()) {
            if (!ISO_DATE_REGEX.matches(returnDateIso)) {
                return run to "Enter return date in YYYY-MM-DD format."
            }
            if (returnDateIso < dateIso) {
                return run to "Return date must be on or after the departure date."
            }
        }
        val adultsValue = if (adultsClean.isEmpty()) {
            existingAdults
        } else {
            adultsClean.toIntOrNull()?.takeIf { it in 1..6 }
                ?: return run to "Travelers must be between 1 and 6 adults."
        }

        var wantsCheckout = false
        var cabin = "Economy"
        val updatedSteps = mutableListOf<AgentStep>()
        for (step in run.steps) {
            if (step.id == stepId) {
                wantsCheckout = step.payload["wantsCheckout"].toBoolean()
                cabin = step.payload["cabin"]?.takeIf { it.isNotBlank() } ?: "Economy"
                val extraPayload = buildMap {
                    put("origin", origin)
                    put("dest", dest)
                    put("dateIso", dateIso)
                    put("cabin", cabin)
                    put("adults", adultsValue.toString())
                    put("wantsRoundTrip", (wantsRoundTrip || returnDateIso.isNotEmpty()).toString())
                    if (returnDateIso.isNotEmpty()) put("returnDateIso", returnDateIso)
                }
                updatedSteps += step.copy(
                    title = "Prepare flight comparison ($origin → $dest)",
                    description = "Opens Flight Booking tab and validates route & travel date ($dateIso).",
                    status = AgentStepStatus.PENDING,
                    errorMessage = null,
                    resultSummary = null,
                    payload = step.payload + extraPayload
                )
                if (wantsCheckout && run.steps.none { it.toolType == AgentToolType.OPEN_FLIGHT_CHECKOUT }) {
                    updatedSteps += AgentStep(
                        id = newStepId("pay"),
                        title = "Authorize payment & checkout",
                        description = "Requires your explicit approval before opening hosted HTTPS checkout. No charge is confirmed until the payment provider verifies it.",
                        toolType = AgentToolType.OPEN_FLIGHT_CHECKOUT,
                        requiresApproval = true,
                        payload = extraPayload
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

    private fun formatMissingFlightHint(
        origin: String?,
        dest: String?,
        dateIso: String?,
        hadPastDate: Boolean,
        needsReturnDate: Boolean = false,
        hadInvalidReturn: Boolean = false
    ): String {
        val parts = mutableListOf<String>()
        if (origin == null) parts += "departure city/airport"
        if (dest == null) parts += "arrival city/airport"
        if (dateIso == null) parts += if (hadPastDate) "a future departure date" else "departure date"
        if (needsReturnDate) parts += if (hadInvalidReturn) "a return date on or after departure" else "return date"
        val destSuffix = if (dest != null && origin == null) " for your flight to $dest" else ""
        if (parts.isEmpty()) return "Enter your flight route and departure date."
        if (parts.size == 1) return "Please provide your ${parts[0]}$destSuffix."
        val last = parts.removeAt(parts.lastIndex)
        return "Please provide your ${parts.joinToString(", ")} and $last$destSuffix."
    }

    /**
     * Collects completed upstream agent step results so downstream synthesis agents can
     * collaborate using actual validated tool outputs rather than only the initial prompt.
     */
    fun buildSynthesisContext(run: AgentRun, excludeStepId: String): String {
        val completed = run.steps.filter {
            it.id != excludeStepId &&
                it.status == AgentStepStatus.SUCCEEDED &&
                !it.resultSummary.isNullOrBlank()
        }
        if (completed.isEmpty()) return ""
        return completed.joinToString("\n") { step ->
            val safeTitle = NeonToolRegistry.sanitizeForSynthesis(step.title, maxChars = 120)
            val safeSummary = NeonToolRegistry.sanitizeForSynthesis(step.resultSummary.orEmpty(), maxChars = 360)
            "- [${step.toolType.label}] $safeTitle: $safeSummary"
        }
    }

    private val PARALLEL_SAFE_TOOLS = setOf(
        AgentToolType.ADD_PLANNER_TASK,
        AgentToolType.SEARCH_FLIGHTS,
        AgentToolType.RESEARCH_COUNCIL,
        AgentToolType.CODE_ARCHITECT,
        AgentToolType.DOCUMENT_SYNTHESIS,
        AgentToolType.OPEN_FOOTBALL_KINGDOM
    )

    /**
     * Selects the next batch of runnable pending steps that can safely execute concurrently.
     * Approval gates, missing-input steps, and the final AI_BRIEF synthesis act as strict barriers.
     */
    fun parallelBatch(steps: List<AgentStep>): List<AgentStep> {
        if (steps.any { it.status == AgentStepStatus.NEEDS_INPUT }) return emptyList()
        val pending = steps.filter { it.status == AgentStepStatus.PENDING }
        if (pending.isEmpty()) return emptyList()
        val parallelReady = pending.filter { !it.requiresApproval && it.toolType in PARALLEL_SAFE_TOOLS }
        return if (parallelReady.isNotEmpty()) {
            parallelReady
        } else {
            listOf(pending.first())
        }
    }

    private fun newStepId(prefix: String): String =
        "${prefix}_${UUID.randomUUID().toString().take(6)}"
}
