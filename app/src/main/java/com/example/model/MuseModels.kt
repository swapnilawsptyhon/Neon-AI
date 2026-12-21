package com.example.model

enum class MuseSection(val label: String) {
    HOME("Home"),
    GOALS("Goals"),
    EMAILS("Emails"),
    SUBS("Subs"),
    FLIGHTS("Flights"),
    IDEAS("Ideas"),
    APPROVALS("Approvals"),
    THREADS("Side Chats"),
    SPACES("Spaces"),
    ROUTINES("Routines"),
    MEMORY("Memory"),
    CREATE("Studio"),
    LIBRARY("Library"),
    SENTINEL("Sentinel"),
    CONNECT("Connect")
}

enum class MuseRiskLevel(val label: String) {
    LOW("Low Risk"),
    MEDIUM("Medium Risk"),
    HIGH("High Risk")
}

data class MuseStep(
    val id: String,
    val title: String,
    val detail: String = "",
    val isDone: Boolean = false
)

enum class MuseApprovalKind(val label: String) {
    EMAIL("Email Draft"),
    CALENDAR("Calendar Event"),
    TRAVEL("Flight Search"),
    PURCHASE("External Action"),
    GENERAL("Approval Needed")
}

val MuseApprovalKind.riskLevel: MuseRiskLevel
    get() = when (this) {
        MuseApprovalKind.PURCHASE -> MuseRiskLevel.HIGH
        MuseApprovalKind.EMAIL, MuseApprovalKind.TRAVEL -> MuseRiskLevel.MEDIUM
        MuseApprovalKind.CALENDAR, MuseApprovalKind.GENERAL -> MuseRiskLevel.LOW
    }

enum class MuseApprovalStatus(val label: String) {
    PENDING("Pending"),
    APPROVED("Approved"),
    DECLINED("Declined")
}

data class MuseApprovalItem(
    val id: String,
    val goalId: String?,
    val title: String,
    val detail: String,
    val kind: MuseApprovalKind,
    val actionPayload: String = "",
    val status: MuseApprovalStatus = MuseApprovalStatus.PENDING,
    val createdAt: String
)

data class MuseGoal(
    val id: String,
    val title: String,
    val category: String,
    val timeframe: String,
    val summary: String,
    val proactiveTip: String,
    val steps: List<MuseStep>,
    val modelUsed: String,
    val createdAt: String
) {
    val completedCount: Int get() = steps.count { it.isDone }
    val progress: Float get() = if (steps.isEmpty()) 0f else completedCount.toFloat() / steps.size
}

data class MuseMemoryItem(
    val id: String,
    val text: String,
    val category: String = "Preference",
    val isActive: Boolean = true
)

data class MuseSpaceItem(
    val id: String,
    val label: String,
    val isDone: Boolean = false,
    val count: Int = 0,
    val target: Int = 0
)

data class MuseSpace(
    val id: String,
    val title: String,
    val subtitle: String,
    val isCounterMode: Boolean = false,
    val unit: String = "",
    val items: List<MuseSpaceItem>
)

data class MuseScene(
    val sceneNumber: Int,
    val durationSec: Int,
    val visualPrompt: String,
    val cameraMotion: String,
    val audioCue: String
)

data class MuseStoryboard(
    val id: String,
    val title: String,
    val style: String,
    val totalDurationSec: Int,
    val summary: String,
    val scenes: List<MuseScene>,
    val modelUsed: String,
    val createdAt: String
)

data class MuseIdea(
    val id: String,
    val title: String,
    val rationale: String,
    val category: String,
    val suggestedAction: String,
    val modelUsed: String,
    val createdAt: String
)

data class MuseChatMessage(
    val id: String,
    val isUser: Boolean,
    val text: String,
    val modelUsed: String = "",
    val timestamp: String
)

data class MuseSideThread(
    val id: String,
    val title: String,
    val contextGoalTitle: String = "",
    val messages: List<MuseChatMessage> = emptyList(),
    val updatedAt: String
)

data class MuseHeartbeat(
    val id: String,
    val title: String,
    val prompt: String,
    val intervalHours: Int = 24,
    val isEnabled: Boolean = true,
    val lastRunAt: String = "",
    val lastBrief: String = ""
)

data class MuseSentinelPolicy(
    val requireApprovalForSensitive: Boolean = true,
    val maskSensitiveData: Boolean = true,
    val strictHostGuard: Boolean = true,
    val auditAllEvents: Boolean = true
)

data class MuseAuditEntry(
    val id: String,
    val action: String,
    val detail: String,
    val risk: MuseRiskLevel,
    val outcome: String,
    val timestamp: String
)

enum class MuseEmailPriority(val label: String) {
    URGENT("Urgent"),
    ACTION("Action"),
    SUBSCRIPTION("Subscription"),
    FYI("FYI")
}

data class MuseTriagedEmail(
    val id: String,
    val sender: String,
    val subject: String,
    val priority: MuseEmailPriority,
    val summary: String,
    val actionItems: List<String>,
    val suggestedReply: String,
    val detectedSubscriptionName: String = "",
    val detectedAmount: Double = 0.0,
    val modelUsed: String,
    val createdAt: String
)

enum class MuseSubscriptionCycle(val label: String, val monthlyDivisor: Double) {
    MONTHLY("Monthly", 1.0),
    YEARLY("Yearly", 12.0),
    WEEKLY("Weekly", 0.25)
}

enum class MuseSubscriptionStatus(val label: String) {
    ACTIVE("Active"),
    REVIEW("Review"),
    CANCEL_QUEUED("Cancel Queued"),
    CANCELLED("Cancelled")
}

data class MuseSubscriptionItem(
    val id: String,
    val name: String,
    val amount: Double,
    val cycle: MuseSubscriptionCycle = MuseSubscriptionCycle.MONTHLY,
    val category: String = "General",
    val renewalNote: String = "",
    val cancelUrl: String = "",
    val status: MuseSubscriptionStatus = MuseSubscriptionStatus.ACTIVE
) {
    val monthlyCost: Double get() = amount / cycle.monthlyDivisor
}

data class MuseSubscriptionAudit(
    val headline: String,
    val estimatedMonthlySavings: Double,
    val recommendations: List<String>,
    val flaggedNames: List<String>,
    val modelUsed: String,
    val createdAt: String
)

sealed interface MuseActionState {
    data object Idle : MuseActionState
    data class Running(val statusLabel: String) : MuseActionState
    data class Error(val message: String) : MuseActionState
}
