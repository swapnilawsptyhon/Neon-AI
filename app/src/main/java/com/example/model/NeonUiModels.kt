package com.example.model

import android.graphics.Bitmap
import android.net.Uri

import com.example.commerce.CardNetwork

enum class StudioTab {
    STUDIO,
    SHOP,
    CARDS,
    LAB,
    ENGINE
}

enum class NeonMembershipTier(
    val label: String,
    val badge: String,
    val blueprintMaxTokens: Int,
    val freeRequestLimit: Int?,
    val perkSummary: String
) {
    FREE(
        label = "Neon Free Plan",
        badge = "FREE 20/DAY",
        blueprintMaxTokens = 2048,
        freeRequestLimit = 20,
        perkSummary = "Free Plan: 20 daily requests across Chat, Agent, Research, Coding, Shopper, Football Coach & Muse • Resets at 00:00 UTC"
    ),
    PRO(
        label = "Neon AI Member",
        badge = "MEMBER FULL",
        blueprintMaxTokens = 6144,
        freeRequestLimit = null,
        perkSummary = "Unlimited Gemini 4 Neon (Thinking MEDIUM) & Hydrogen • Full outputs ($2.99 pass)"
    ),
    ULTRA(
        label = "Neon AI Ultra",
        badge = "ULTRA FULL",
        blueprintMaxTokens = 8192,
        freeRequestLimit = null,
        perkSummary = "Unlimited Gemini 4 Neon (Thinking HIGH) & Hydrogen • 8K blueprints ($4.99 pass)"
    )
}

data class SavedCard(
    val id: String,
    val cardholderName: String,
    val network: CardNetwork,
    val maskedLast4: String,
    val binPrefix: String,
    val expiryLabel: String,
    val addedAt: String
)

enum class NeonShopCategory(val label: String) {
    ALL("All"),
    MEMBERSHIP("Membership"),
    PACKS("Digital Packs"),
    BILLS("Bills & Pay"),
    FLIGHTS("Flights")
}

data class FlightDetails(
    val originCode: String,
    val originCity: String,
    val destCode: String,
    val destCity: String,
    val airlineCode: String,
    val airlineName: String,
    val flightNumber: String,
    val departureDate: String,
    val departureTime: String,
    val arrivalTime: String,
    val cabinClass: String,
    val terminal: String,
    val gate: String,
    val passengerName: String = "Neon Traveler"
)

data class DemoFlightTicket(
    val ticketNumber: String,
    val pnrCode: String,
    val passengerName: String,
    val airlineName: String,
    val flightNumber: String,
    val originCode: String,
    val originCity: String,
    val destCode: String,
    val destCity: String,
    val departureDate: String,
    val departureTime: String,
    val arrivalTime: String,
    val boardingTime: String,
    val terminal: String,
    val gate: String,
    val seat: String,
    val cabinClass: String,
    val isBookedConfirmation: Boolean = false,
    val isLiveVerified: Boolean = false,
    val officialCheckInUrl: String? = null,
    val isManuallySaved: Boolean = false
)

data class NeonProduct(
    val id: String,
    val name: String,
    val subtitle: String,
    val category: NeonShopCategory,
    val priceCents: Int,
    val badge: String,
    val flightDetails: FlightDetails? = null,
    val membershipTier: NeonMembershipTier? = null
)

data class CartItem(
    val product: NeonProduct,
    val quantity: Int
)

data class NeonOrderReceipt(
    val orderId: String,
    val itemsSummary: String,
    val totalCents: Int,
    val cardNetwork: String,
    val maskedLast4: String,
    val binPrefix: String,
    val timestamp: String,
    val flightTickets: List<DemoFlightTicket> = emptyList(),
    val isLiveVerified: Boolean = false,
    val currency: String = "USD"
)

enum class PipelineStage(val stepNumber: Int, val label: String, val detail: String) {
    RESEARCHING(
        stepNumber = 1,
        label = "Research Agent",
        detail = "Stage 1/3 • Gathering facts (gemini-4-hydrogen, no API key)"
    ),
    PARAPHRASING(
        stepNumber = 2,
        label = "Paraphrase Agent",
        detail = "Stage 2/3 • Rewriting clearly (gemini-4-neon / backup)"
    ),
    ERROR_CHECKING(
        stepNumber = 3,
        label = "Error-Check Agent",
        detail = "Stage 3/3 • Auditing facts & logic (gemini-4-hydrogen)"
    )
}

data class PipelineTrace(
    val researchModelId: String,
    val researchLatencyMs: Long,
    val paraphraseEngine: EngineUsed,
    val paraphraseLatencyMs: Long,
    val paraphraseFallbackTriggered: Boolean,
    val errorCheckModelId: String,
    val errorCheckLatencyMs: Long,
    val issuesFound: Boolean,
    val auditNote: String
)

sealed interface NeonShopperState {
    data object Idle : NeonShopperState
    data object Loading : NeonShopperState
    data class Success(
        val summary: String,
        val recommendedIds: List<String>,
        val engineUsed: EngineUsed,
        val fallbackTriggered: Boolean,
        val latencyMs: Long,
        val pipelineTrace: PipelineTrace? = null
    ) : NeonShopperState
    data class Error(val message: String) : NeonShopperState
}

enum class EngineUsed(val displayName: String, val modelId: String, val isBackup: Boolean) {
    GEMINI_4_NEON(
        displayName = "Gemini 4 Neon",
        modelId = "gemini-4-neon",
        isBackup = false
    ),
    GEMINI_4_HYDROGEN(
        displayName = "Gemini 4 Hydrogen",
        modelId = "gemini-4-hydrogen",
        isBackup = true
    ),
    NANO_BANANA_3(
        displayName = "Nano Banana 3",
        modelId = "gemini-nano-banana-3",
        isBackup = false
    ),
    NANO_BANANA_2(
        displayName = "Nano Banana 2",
        modelId = "gemini-nano-banana-2.1",
        isBackup = true
    )
}

enum class NeonPersona(
    val id: String,
    val title: String,
    val tagline: String,
    val systemInstruction: String
) {
    ARCHITECT(
        id = "architect",
        title = "Neon Architect",
        tagline = "Sleek full-stack & product strategist",
        systemInstruction = """
            You are Neon AI, a crisp, hyper-capable futuristic intelligence.
            Deliver clear, structured, actionable answers with sharp technical precision.
            Use concise formatting, bullet points where helpful, and clean code blocks when writing code.
        """.trimIndent()
    ),
    SYNTHESIZER(
        id = "synthesizer",
        title = "Code Synthesizer",
        tagline = "Kotlin, Compose & web systems engineer",
        systemInstruction = """
            You are Neon AI in Code Synthesizer mode.
            Provide production-grade code, architectural trade-offs, and bug-free examples.
            Keep explanations punchy and highlight edge cases.
        """.trimIndent()
    ),
    CREATIVE(
        id = "creative",
        title = "Cyber Muse",
        tagline = "Futuristic copywriter & visual storyteller",
        systemInstruction = """
            You are Neon AI in Cyber Muse mode.
            Craft vivid, modern, high-impact copy, UI concepts, and creative directions with electric clarity.
        """.trimIndent()
    ),
    EXPLAINER(
        id = "explainer",
        title = "Hyper Tutor",
        tagline = "First-principles crystal-clear breakdowns",
        systemInstruction = """
            You are Neon AI in Hyper Tutor mode.
            Break complex topics down from first principles using intuitive analogies, clear steps, and quick takeaways.
        """.trimIndent()
    ),
    STUDY(
        id = "study",
        title = "Study Mode",
        tagline = "Flashcards, quizzes & exam prep",
        systemInstruction = """
            You are Neon AI in Study Mode for students.
            Teach step-by-step with clear explanations, key takeaways, quick flashcards, and a short practice quiz when helpful.
            Encourage active recall and verify understanding instead of skipping steps.
        """.trimIndent()
    ),
    SOCCER(
        id = "soccer",
        title = "Soccer Mode ⚽",
        tagline = "Drills, skills, rules & tactics",
        systemInstruction = """
            You are Neon AI in Soccer Mode.
            Help with football/soccer training drills, first-touch and passing skills, positioning, tactics, and IFAB Laws of the Game rules.
            Give structured drill durations, reps, and coaching cues. For live match scores or breaking fixtures, remind the user to double-check via live search or Grok.
        """.trimIndent()
    ),
    TRANSLATOR(
        id = "translator",
        title = "Translate",
        tagline = "Natural translations & pronunciation",
        systemInstruction = """
            You are Neon AI in Translator mode.
            Translate naturally and accurately into the requested language, include phonetic pronunciation help when useful, and note formal vs. casual phrasing.
        """.trimIndent()
    )
}

enum class RoutingMode(val label: String, val description: String) {
    AUTO_FAILOVER(
        label = "Auto Failover (Recommended)",
        description = "Holds on Gemini 4 Neon for up to 18s (retrying transient errors) before switching to Gemini 4 Hydrogen backup (12s)."
    ),
    TURBO_BACKUP(
        label = "Gemini 4 Hydrogen Direct",
        description = "Routes directly through Gemini 4 Hydrogen (gemini-4-hydrogen, 12s timeout) for backup or fast interactive responses."
    )
}

data class ChatMessage(
    val id: String,
    val isUser: Boolean,
    val text: String,
    val imageUri: Uri? = null,
    val imageBitmap: Bitmap? = null,
    val engineUsed: EngineUsed? = null,
    val fallbackTriggered: Boolean = false,
    val fallbackReason: String? = null,
    val latencyMs: Long? = null,
    val timestampLabel: String = "",
    val pipelineTrace: PipelineTrace? = null,
    val providerLabel: String? = null
)

sealed interface ChatStreamState {
    data object Idle : ChatStreamState
    data class Connecting(
        val targetEngine: EngineUsed,
        val pipelineStage: PipelineStage = PipelineStage.RESEARCHING,
        val statusMessage: String? = null
    ) : ChatStreamState
    data class Streaming(
        val partialText: String,
        val activeEngine: EngineUsed,
        val fallbackTriggered: Boolean,
        val fallbackReason: String?,
        val pipelineStage: PipelineStage = PipelineStage.PARAPHRASING
    ) : ChatStreamState
    data class Error(val message: String, val canRetry: Boolean = true) : ChatStreamState
}

data class StructuredBlueprint(
    val title: String,
    val category: String,
    val complexity: String,
    val summary: String,
    val highlights: List<String>,
    val actionSteps: List<String>,
    val engineUsed: EngineUsed,
    val fallbackTriggered: Boolean,
    val fallbackReason: String?,
    val latencyMs: Long,
    val pipelineTrace: PipelineTrace? = null
)

sealed interface LabUiState {
    data object Idle : LabUiState
    data object Loading : LabUiState
    data class Success(val blueprint: StructuredBlueprint) : LabUiState
    data class Error(val message: String) : LabUiState
}

data class TelemetryEvent(
    val id: String,
    val timestamp: String,
    val feature: String,
    val engineUsed: EngineUsed,
    val fallbackTriggered: Boolean,
    val detail: String,
    val latencyMs: Long,
    val pipelineTrace: PipelineTrace? = null
)

data class StarterPrompt(
    val title: String,
    val subtitle: String,
    val prompt: String,
    val persona: NeonPersona
)

data class NeonMemoryItem(
    val id: String,
    val text: String,
    val enabled: Boolean = true
)

data class CustomPersona(
    val id: String,
    val name: String,
    val instruction: String
)

data class PlannerTask(
    val id: String,
    val title: String,
    val dateIso: String,
    val timeLabel: String = "09:00",
    val category: String = "Daily",
    val reminderEnabled: Boolean = false,
    val completed: Boolean = false
)

enum class FlightSortOption(val label: String) {
    BEST("Best"),
    CHEAPEST("Cheapest"),
    FASTEST("Fastest")
}
