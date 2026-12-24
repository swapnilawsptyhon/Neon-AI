package com.example.ai

import java.util.Locale

enum class ExternalAiPlatform(
    val id: String,
    val displayName: String,
    val developer: String,
    val officialUrl: String,
    val displayHost: String,
    val shortStrength: String,
    val primaryStrengths: String,
    val promptPrefix: String,
    val supportsQueryPrefill: Boolean,
    val testTag: String
) {
    GROK(
        id = "grok",
        displayName = "Grok",
        developer = "xAI",
        officialUrl = "https://grok.com/",
        displayHost = "grok.com",
        shortStrength = "Live X & Web",
        primaryStrengths = "Real-time X data, live web search, Grok Bot agents",
        promptPrefix = "Use real-time X posts and live web search to verify, update, and add breaking context to this:",
        supportsQueryPrefill = true,
        testTag = "handoff_grok_chip"
    ),
    CLAUDE(
        id = "claude",
        displayName = "Claude",
        developer = "Anthropic",
        officialUrl = "https://claude.ai/",
        displayHost = "claude.ai",
        shortStrength = "Coding & Docs",
        primaryStrengths = "Coding, long-document analysis, organized Projects",
        promptPrefix = "Analyze this carefully for coding accuracy, architecture, edge cases, and long-document clarity:",
        supportsQueryPrefill = false,
        testTag = "handoff_claude_chip"
    ),
    CHATGPT(
        id = "chatgpt",
        displayName = "ChatGPT",
        developer = "OpenAI",
        officialUrl = "https://chatgpt.com/",
        displayHost = "chatgpt.com",
        shortStrength = "Tasks & Creative",
        primaryStrengths = "General-purpose tasks, creative writing, image tools",
        promptPrefix = "Review this for general-purpose clarity, creative writing quality, and suggest improvements or image concepts:",
        supportsQueryPrefill = true,
        testTag = "handoff_chatgpt_chip"
    ),
    META_AI(
        id = "meta_ai",
        displayName = "Meta AI",
        developer = "Meta",
        officialUrl = "https://www.meta.ai/",
        displayHost = "meta.ai",
        shortStrength = "Multimodal & Media",
        primaryStrengths = "Free multimodal chat, image/video generation",
        promptPrefix = "Research this thoroughly and suggest helpful multimodal, image, or video ideas:",
        supportsQueryPrefill = false,
        testTag = "handoff_meta_ai_chip"
    ),
    GEMINI(
        id = "gemini",
        displayName = "Gemini",
        developer = "Google",
        officialUrl = "https://gemini.google.com/",
        displayHost = "gemini.google.com",
        shortStrength = "Workspace & Research",
        primaryStrengths = "Google Workspace integration, Deep Research, media generation",
        promptPrefix = "Use Deep Research and Google Workspace thinking to expand, verify, and suggest media or action steps for this:",
        supportsQueryPrefill = false,
        testTag = "handoff_gemini_chip"
    );

    companion object {
        val allPlatforms: List<ExternalAiPlatform> = entries

        fun fromId(id: String): ExternalAiPlatform? =
            entries.firstOrNull { it.id.equals(id.trim(), ignoreCase = true) }
    }
}

object ExternalAiRouter {
    private const val MAX_PROMPT_SOURCE_CHARS = 2400

    private val grokKeywords = listOf(
        "latest", "today", "news", "breaking", "live", "trending", "x post",
        "twitter", "stock", "price", "score", "realtime", "real-time", "current", "search"
    )
    private val claudeKeywords = listOf(
        "code", "kotlin", "python", "java", "bug", "refactor", "architecture",
        "function", "api", "contract", "pdf", "document", "analyze", "essay", "project"
    )
    private val chatGptKeywords = listOf(
        "story", "write", "rewrite", "poem", "caption", "tagline", "copy",
        "creative", "brainstorm", "blog", "script", "draft", "email", "summary"
    )
    private val metaKeywords = listOf(
        "video", "reel", "meme", "animation", "social", "instagram", "facebook",
        "whatsapp", "visual", "multimodal", "generate image", "photo idea"
    )
    private val geminiKeywords = listOf(
        "workspace", "gmail", "google docs", "sheets", "slides", "calendar",
        "drive", "deep research", "research report", "sources", "citations", "youtube"
    )

    fun buildPlatformPrompt(platform: ExternalAiPlatform, rawText: String): String {
        val trimmed = rawText.trim().take(MAX_PROMPT_SOURCE_CHARS)
        if (trimmed.isEmpty()) return ""
        return "${platform.promptPrefix}\n\n$trimmed"
    }

    /**
     * Picks the single best external AI assistant to ask for help based on the
     * topic of the user prompt or Neon AI response.
     */
    fun suggestBestPlatform(text: String): ExternalAiPlatform {
        val normalized = text.lowercase(Locale.US)
        if (normalized.isBlank()) return ExternalAiPlatform.GROK

        val scores = mapOf(
            ExternalAiPlatform.GROK to countMatches(normalized, grokKeywords),
            ExternalAiPlatform.CLAUDE to countMatches(normalized, claudeKeywords),
            ExternalAiPlatform.CHATGPT to countMatches(normalized, chatGptKeywords),
            ExternalAiPlatform.META_AI to countMatches(normalized, metaKeywords),
            ExternalAiPlatform.GEMINI to countMatches(normalized, geminiKeywords)
        )
        val best = scores.maxByOrNull { it.value }
        return if (best != null && best.value > 0) best.key else ExternalAiPlatform.GEMINI
    }

    /**
     * Returns all 5 platforms ordered with the best match first while keeping
     * the canonical order for ties.
     */
    fun orderedForHelp(text: String): List<ExternalAiPlatform> {
        val best = suggestBestPlatform(text)
        return listOf(best) + ExternalAiPlatform.entries.filterNot { it == best }
    }

    private fun countMatches(text: String, keywords: List<String>): Int =
        keywords.count { keyword -> text.contains(keyword) }
}
