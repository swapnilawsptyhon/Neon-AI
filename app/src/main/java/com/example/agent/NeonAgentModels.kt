package com.example.agent

/**
 * Real, permission-gated tool types executed by Neon's multi-step agent runner.
 */
enum class AgentToolType(val label: String, val isSensitiveDefault: Boolean) {
    ANALYZE_CONTEXT("Context", false),
    RESEARCH_COUNCIL("5-AI Research", true),
    AI_BRIEF("Neon Synthesis", false),
    ADD_PLANNER_TASK("Planner Task", false),
    SAVE_MEMORY("Save Memory", true),
    SEARCH_FLIGHTS("Flight Search", false),
    OPEN_FLIGHT_CHECKOUT("Payment Auth", true),
    OPEN_FOOTBALL_KINGDOM("Football Kingdom", false),
    CODE_ARCHITECT("Code Architect", false),
    DOCUMENT_SYNTHESIS("Document Brief", false)
}

enum class AgentStepStatus {
    PENDING,
    NEEDS_INPUT,
    WAITING_APPROVAL,
    RUNNING,
    SUCCEEDED,
    SKIPPED,
    FAILED
}

data class AgentStep(
    val id: String,
    val title: String,
    val description: String,
    val toolType: AgentToolType,
    val requiresApproval: Boolean,
    val status: AgentStepStatus = AgentStepStatus.PENDING,
    val resultSummary: String? = null,
    val errorMessage: String? = null,
    val payload: Map<String, String> = emptyMap(),
    val durationMs: Long = 0L,
    val attempts: Int = 0,
    val verified: Boolean = false,
    val recoveredFromRetry: Boolean = false
)

enum class AgentRunStatus {
    IDLE,
    RUNNING,
    NEEDS_INPUT,
    PAUSED_FOR_APPROVAL,
    COMPLETED,
    PARTIAL_FAILURE
}

data class AgentRun(
    val id: String,
    val goal: String,
    val steps: List<AgentStep>,
    val status: AgentRunStatus,
    val memoryCountUsed: Int = 0,
    val startedAtLabel: String = ""
) {
    val completedStepCount: Int
        get() = steps.count {
            it.status == AgentStepStatus.SUCCEEDED || it.status == AgentStepStatus.SKIPPED
        }

    val progressFraction: Float
        get() = if (steps.isEmpty()) 0f else (completedStepCount.toFloat() / steps.size.toFloat()).coerceIn(0f, 1f)

    val activeStepIndex: Int
        get() = steps.indexOfFirst {
            it.status == AgentStepStatus.NEEDS_INPUT ||
                it.status == AgentStepStatus.WAITING_APPROVAL ||
                it.status == AgentStepStatus.RUNNING ||
                it.status == AgentStepStatus.PENDING
        }.coerceAtLeast(0)
}

/**
 * Structured intent output produced by Neon AI (Firebase AI Logic) to replace
 * brittle keyword-only routing. Nullable route fields must never be fabricated.
 */
data class AgentFlightIntent(
    val originCode: String? = null,
    val destCode: String? = null,
    val departureDateIso: String? = null,
    val cabinClass: String? = null,
    val wantsCheckout: Boolean = false,
    val returnDateIso: String? = null,
    val wantsRoundTrip: Boolean = false,
    val adults: Int? = null
)

data class AgentPlannerIntent(
    val title: String,
    val dateIso: String? = null,
    val category: String = "Daily"
)

data class AgentFootballIntent(
    val targetTab: String = "HOME"
)

data class AgentMemoryIntent(
    val memoryText: String
)

data class AgentResearchIntent(
    val topic: String
)

data class AgentCodingIntent(
    val task: String
)

data class AgentDocumentIntent(
    val topic: String
)

data class AgentIntentPlan(
    val summary: String,
    val flight: AgentFlightIntent? = null,
    val planner: AgentPlannerIntent? = null,
    val football: AgentFootballIntent? = null,
    val memory: AgentMemoryIntent? = null,
    val research: AgentResearchIntent? = null,
    val coding: AgentCodingIntent? = null,
    val document: AgentDocumentIntent? = null,
    val missingInfoPrompt: String? = null
)
