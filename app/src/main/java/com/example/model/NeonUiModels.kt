package com.example.model

import android.graphics.Bitmap
import android.net.Uri

enum class StudioTab {
    STUDIO,
    SHOP,
    LAB,
    ENGINE
}

enum class NeonShopCategory(val label: String) {
    ALL("All"),
    DROPS("Neon Drops"),
    GEAR("Core Gear"),
    PACKS("Neural Packs")
}

data class NeonProduct(
    val id: String,
    val name: String,
    val subtitle: String,
    val category: NeonShopCategory,
    val priceCents: Int,
    val badge: String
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
    val timestamp: String
)

sealed interface NeonShopperState {
    data object Idle : NeonShopperState
    data object Loading : NeonShopperState
    data class Success(
        val summary: String,
        val recommendedIds: List<String>,
        val engineUsed: EngineUsed,
        val fallbackTriggered: Boolean,
        val latencyMs: Long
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
    )
}

enum class RoutingMode(val label: String, val description: String) {
    AUTO_FAILOVER(
        label = "Auto Failover (Recommended)",
        description = "Holds on Gemini 4 Neon for up to 55s (retrying transient errors) before switching to Gemini 4 Hydrogen backup."
    ),
    TURBO_BACKUP(
        label = "Gemini 4 Hydrogen Direct",
        description = "Routes directly through Gemini 4 Hydrogen (gemini-4-hydrogen, 60s timeout) for backup or fast interactive responses."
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
    val timestampLabel: String = ""
)

sealed interface ChatStreamState {
    data object Idle : ChatStreamState
    data class Connecting(val targetEngine: EngineUsed) : ChatStreamState
    data class Streaming(
        val partialText: String,
        val activeEngine: EngineUsed,
        val fallbackTriggered: Boolean,
        val fallbackReason: String?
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
    val latencyMs: Long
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
    val latencyMs: Long
)

data class StarterPrompt(
    val title: String,
    val subtitle: String,
    val prompt: String,
    val persona: NeonPersona
)
