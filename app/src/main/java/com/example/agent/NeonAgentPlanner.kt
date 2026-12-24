package com.example.agent

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/**
 * Pure planner & state-machine reducer for Neon AI's multi-step agent runs.
 * Separated from Android/Compose so tool routing and approval gates are fully unit-tested.
 */
object NeonAgentPlanner {

    private val FLIGHT_ROUTE_REGEX = Regex("\\b([A-Z]{3})\\s*(?:to|->|→|-|–)\\s*([A-Z]{3})\\b", RegexOption.IGNORE_CASE)
    private val ISO_DATE_REGEX = Regex("\\b(\\d{4}-\\d{2}-\\d{2})\\b")

    fun buildPlan(
        goal: String,
        enabledMemoryCount: Int,
        requireActionConfirmation: Boolean,
        defaultDateIso: String,
        nowLabel: String = SimpleDateFormat("HH:mm", Locale.US).format(Date())
    ): AgentRun {
        val cleanGoal = goal.trim()
        val lower = cleanGoal.lowercase(Locale.US)
        val steps = mutableListOf<AgentStep>()

        steps += AgentStep(
            id = newStepId("ctx"),
            title = "Analyze goal & active context",
            description = if (enabledMemoryCount > 0) {
                "Reads your request alongside $enabledMemoryCount enabled local preference(s)."
            } else {
                "Reads your request without saved memory context."
            },
            toolType = AgentToolType.ANALYZE_CONTEXT,
            requiresApproval = false
        )

        val isFlight = listOf("flight", "fly ", "book ", "ticket", "airline", "trip").any { it in lower } ||
            FLIGHT_ROUTE_REGEX.containsMatchIn(cleanGoal)
        val isFootball = listOf("soccer", "football", "dribble", "drill", "kingdom", "quiz", "passing", "finishing").any { it in lower }
        val isMemory = listOf("remember ", "save preference", "don't forget that i", "always keep my").any { it in lower }
        val isPlanner = listOf("remind", "schedule", "planner", "task", "todo", "to-do", "study plan", "tomorrow").any { it in lower }
        val isResearch = listOf("research", "compare", "latest", "news", "current", "sources", "5 ai", "verify").any { it in lower }

        if (isMemory) {
            val memoryText = cleanGoal
                .replace(Regex("(?i)^(please\\s+)?(remember|save preference)[:\\s]*(that\\s+)?"), "")
                .trim()
                .ifBlank { cleanGoal }
                .take(180)
            steps += AgentStep(
                id = newStepId("mem"),
                title = "Save to Neon Memory",
                description = "Store locally on device: \"$memoryText\"",
                toolType = AgentToolType.SAVE_MEMORY,
                requiresApproval = true,
                payload = mapOf("memoryText" to memoryText)
            )
        }

        if (isFlight) {
            val route = FLIGHT_ROUTE_REGEX.find(cleanGoal)
            val origin = route?.groupValues?.getOrNull(1)?.uppercase(Locale.US) ?: "SFO"
            val dest = route?.groupValues?.getOrNull(2)?.uppercase(Locale.US) ?: "HND"
            val dateIso = ISO_DATE_REGEX.find(cleanGoal)?.groupValues?.getOrNull(1) ?: defaultDateIso
            steps += AgentStep(
                id = newStepId("flt"),
                title = "Prepare flight comparison ($origin → $dest)",
                description = "Opens Flight Booking tab and validates route & travel date ($dateIso).",
                toolType = AgentToolType.SEARCH_FLIGHTS,
                requiresApproval = false,
                payload = mapOf("origin" to origin, "dest" to dest, "dateIso" to dateIso)
            )
            steps += AgentStep(
                id = newStepId("pay"),
                title = "Authorize payment & checkout",
                description = "Requires your explicit approval before opening any external HTTPS checkout. No card details are stored.",
                toolType = AgentToolType.OPEN_FLIGHT_CHECKOUT,
                requiresApproval = true,
                payload = mapOf("origin" to origin, "dest" to dest, "dateIso" to dateIso)
            )
        }

        if (isPlanner) {
            val taskTitle = cleanGoal
                .replace(Regex("(?i)^(please\\s+)?(remind me to|add task|schedule)[:\\s]*"), "")
                .trim()
                .take(90)
                .ifBlank { cleanGoal.take(90) }
            val dateIso = ISO_DATE_REGEX.find(cleanGoal)?.groupValues?.getOrNull(1) ?: defaultDateIso
            val category = when {
                isFootball -> "Soccer"
                isFlight -> "Travel"
                "study" in lower || "exam" in lower || "homework" in lower -> "Study"
                else -> "Daily"
            }
            steps += AgentStep(
                id = newStepId("pln"),
                title = "Create planner task",
                description = "Adds \"$taskTitle\" ($category • $dateIso) to your local Daily Planner.",
                toolType = AgentToolType.ADD_PLANNER_TASK,
                requiresApproval = false,
                payload = mapOf("title" to taskTitle, "dateIso" to dateIso, "category" to category)
            )
        }

        if (isFootball) {
            val targetTab = when {
                "quiz" in lower -> "QUIZ"
                "daily" in lower || "challenge" in lower -> "CHALLENGES"
                "coach" in lower -> "COACH"
                "badge" in lower || "title" in lower -> "BADGES"
                "drill" in lower || "skill" in lower -> "SKILLS"
                else -> "HOME"
            }
            steps += AgentStep(
                id = newStepId("fb"),
                title = "Open Neon Football Kingdom",
                description = "Launches your progression dashboard directly at the $targetTab view.",
                toolType = AgentToolType.OPEN_FOOTBALL_KINGDOM,
                requiresApproval = false,
                payload = mapOf("tab" to targetTab)
            )
        }

        if (isResearch) {
            steps += AgentStep(
                id = newStepId("res"),
                title = "Run 5-AI Research Council",
                description = "Sends your topic to the configured multi-AI research backend for side-by-side reports.",
                toolType = AgentToolType.RESEARCH_COUNCIL,
                requiresApproval = requireActionConfirmation,
                payload = mapOf("topic" to cleanGoal)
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
            id = "run_${UUID.randomUUID().toString().take(8)}",
            goal = cleanGoal,
            steps = steps,
            status = AgentRunStatus.RUNNING,
            memoryCountUsed = enabledMemoryCount,
            startedAtLabel = nowLabel
        )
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
            steps.any { it.status == AgentStepStatus.WAITING_APPROVAL } -> AgentRunStatus.PAUSED_FOR_APPROVAL
            steps.any { it.status == AgentStepStatus.RUNNING } -> AgentRunStatus.RUNNING
            steps.any { it.status == AgentStepStatus.PENDING } -> AgentRunStatus.RUNNING
            steps.any { it.status == AgentStepStatus.FAILED } -> AgentRunStatus.PARTIAL_FAILURE
            else -> AgentRunStatus.COMPLETED
        }
    }

    private fun newStepId(prefix: String): String =
        "${prefix}_${UUID.randomUUID().toString().take(6)}"
}
