package com.example.research

enum class ResearchMode(val apiValue: String, val label: String) {
    QUICK("quick", "Quick"),
    LIVE("live", "Live Search"),
    DEEP("deep", "Deep Research")
}

enum class ResearchVertical(val apiValue: String, val label: String) {
    GENERAL("general", "General"),
    ENGINEERING("engineering", "Engineering"),
    DOCS("docs", "Docs"),
    ACADEMIC("academic", "Academic"),
    PRODUCT("product", "Products"),
    TRAVEL("travel", "Travel"),
    SPORTS("sports", "Sports"),
    LOCAL("local", "Local")
}

data class ResearchSource(
    val id: Int,
    val title: String,
    val url: String,
    val domain: String,
    val snippet: String,
    val publishedAt: String = "",
    val provider: String = "",
    val reliabilityTier: String = "standard",
    val reliabilityLabel: String = "Web"
)

data class ResearchCitationCheck(
    val totalSources: Int = 0,
    val referencedCount: Int = 0,
    val validCitations: List<Int> = emptyList(),
    val invalidCitations: List<Int> = emptyList(),
    val allValid: Boolean = true,
    val unsupportedClaimWarning: String? = null
)

data class ResearchConsensus(
    val enabled: Boolean = false,
    val comparedProvider: String = "",
    val comparedModel: String = "",
    val summary: String = "",
    val disclaimer: String = "",
    val error: String? = null,
    val note: String? = null
)

data class ResearchStageEvent(
    val stage: String,
    val detail: String,
    val atMs: Long = 0L
)

data class ResearchTurn(
    val id: String,
    val question: String,
    val mode: ResearchMode,
    val vertical: ResearchVertical,
    val answer: String = "",
    val sources: List<ResearchSource> = emptyList(),
    val plannedQueries: List<String> = emptyList(),
    val stageHistory: List<ResearchStageEvent> = emptyList(),
    val currentStage: String = "",
    val currentDetail: String = "",
    val citations: ResearchCitationCheck? = null,
    val consensus: ResearchConsensus? = null,
    val providerName: String = "",
    val model: String = "",
    val isStreaming: Boolean = false,
    val errorMessage: String? = null,
    val latencyMs: Long = 0L,
    val zeroCostNotice: String = "$0 default configuration"
)

sealed interface ResearchStreamEvent {
    data class Stage(val event: ResearchStageEvent) : ResearchStreamEvent
    data class Sources(val sources: List<ResearchSource>, val plannedQueries: List<String>) : ResearchStreamEvent
    data class Delta(val text: String) : ResearchStreamEvent
    data class Consensus(val consensus: ResearchConsensus) : ResearchStreamEvent
    data class Completed(
        val answer: String,
        val sources: List<ResearchSource>,
        val plannedQueries: List<String>,
        val citations: ResearchCitationCheck,
        val consensus: ResearchConsensus?,
        val providerName: String,
        val model: String,
        val latencyMs: Long,
        val zeroCostNotice: String
    ) : ResearchStreamEvent
    data class Failed(val message: String, val code: String = "") : ResearchStreamEvent
}
