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
    OPEN_FOOTBALL_KINGDOM("Football Kingdom", false)
}

enum class AgentStepStatus {
    PENDING,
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
    val payload: Map<String, String> = emptyMap()
)

enum class AgentRunStatus {
    IDLE,
    RUNNING,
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
            it.status == AgentStepStatus.WAITING_APPROVAL ||
                it.status == AgentStepStatus.RUNNING ||
                it.status == AgentStepStatus.PENDING
        }.coerceAtLeast(0)
}
