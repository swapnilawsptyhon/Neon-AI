package com.example.preferences

import com.example.model.NeonMemoryItem
import java.util.Locale

/** Selects a small amount of relevant, user-enabled context before calling a provider. */
object NeonMemoryContext {
    private val word = Regex("[\\p{L}\\p{N}]+")
    private val ignored = setOf("about", "also", "from", "have", "like", "love", "more", "need",
        "please", "prefer", "remember", "some", "that", "their", "them", "this", "want", "what",
        "when", "where", "which", "with", "would", "your")
    private val travel = setOf("airline", "airlines", "airport", "airports", "flight", "flights", "flying",
        "cabin", "layover", "aisle", "travel", "trip", "roundtrip", "hotel", "baggage")
    private val football = setOf("football", "soccer", "drill", "drills", "dribbling", "shooting",
        "passing", "goalkeeper", "winger", "defender", "midfielder", "striker", "pitch", "match", "formation")
    private val coding = setOf("code", "coding", "kotlin", "compose", "android", "backend", "node",
        "javascript", "typescript", "python", "api", "bug", "debug", "refactor", "test", "tests",
        "architecture", "gradle", "server", "database", "coroutine", "coroutines")
    private val document = setOf("document", "documents", "pdf", "report", "summary", "summarize",
        "notes", "brief", "outline", "write", "draft", "essay", "memo", "email")
    private val planning = setOf("goal", "goals", "habit", "habits", "routine", "routines",
        "subscription", "subscriptions", "storyboard", "budget", "calendar", "schedule", "reminder", "space")
    private val sensitiveLabel = Regex(
        """\b(password|passphrase|api[ _-]?key|access[ _-]?token|secret[ _-]?key|cvc|cvv|card number|passport number|social security|date of birth|ssn)\b""",
        RegexOption.IGNORE_CASE
    )
    private val longNumber = Regex("""\b(?:\d[ -]?){9,}\b""")
    private val email = Regex("""\S+@\S+\.\S+""")

    fun validationError(text: String): String? = when {
        text.isBlank() -> "Enter a preference to save."
        text.length > 240 -> "Use 240 characters or fewer for a preference."
        sensitiveLabel.containsMatchIn(text) || longNumber.containsMatchIn(text) || email.containsMatchIn(text) ->
            "Save preferences only. Keep credentials, payment details, and personal identifiers out of Memory."
        else -> null
    }

    fun normalizeForDedup(text: String): String =
        text.trim().lowercase(Locale.ROOT).replace(Regex("""\s+"""), " ")

    fun isDuplicate(candidate: String, existing: List<NeonMemoryItem>, excludeId: String? = null): Boolean {
        val target = normalizeForDedup(candidate)
        if (target.isEmpty()) return false
        return existing.any { item ->
            item.id != excludeId && normalizeForDedup(item.text) == target
        }
    }

    fun select(query: String, memories: List<NeonMemoryItem>): List<String> {
        val rawTerms = keywords(query)
        val terms = expandStems(rawTerms)
        if (terms.isEmpty()) return emptyList()
        val flightContext = terms.any { it in travel }
        return memories.asSequence()
            .withIndex()
            .filter { (_, item) -> item.enabled && validationError(item.text) == null }
            .mapNotNull { (index, item) ->
                val rawMemoryTerms = keywords(item.text)
                val memoryTerms = expandStems(rawMemoryTerms)
                val domainMatch = (flightContext && (memoryTerms.any { it in travel } ||
                    ("window" in rawMemoryTerms && "seat" in rawMemoryTerms) ||
                    ("business" in rawMemoryTerms && "class" in rawMemoryTerms))) ||
                    sharesDomain(terms, memoryTerms, football) ||
                    sharesDomain(terms, memoryTerms, coding) ||
                    sharesDomain(terms, memoryTerms, document) ||
                    sharesDomain(terms, memoryTerms, planning)
                val directOverlap = rawTerms.intersect(rawMemoryTerms).size
                val stemOverlap = (terms.intersect(memoryTerms).size - directOverlap).coerceAtLeast(0)
                val score = directOverlap * 3 + stemOverlap * 2 + if (domainMatch) 1 else 0
                if (score > 0) Triple(item.text, score, index) else null
            }
            .sortedWith(compareByDescending<Triple<String, Int, Int>> { it.second }.thenBy { it.third })
            .map { it.first }
            .distinct()
            .take(5)
            .toList()
    }

    private fun keywords(text: String): Set<String> = word.findAll(text.lowercase(Locale.ROOT))
        .map { it.value }
        .filter { it.length >= 3 && it !in ignored }
        .toSet()

    private fun expandStems(tokens: Set<String>): Set<String> = buildSet {
        for (token in tokens) {
            add(token)
            val stemmed = stemToken(token)
            if (stemmed.length >= 3) add(stemmed)
        }
    }

    private fun stemToken(token: String): String = when {
        token.length > 5 && token.endsWith("ing") -> token.dropLast(3)
        token.length > 4 && token.endsWith("ies") -> token.dropLast(3) + "y"
        token.length > 4 && token.endsWith("es") -> token.dropLast(2)
        token.length > 4 && token.endsWith("s") && !token.endsWith("ss") -> token.dropLast(1)
        token.length > 4 && token.endsWith("ed") -> token.dropLast(2)
        else -> token
    }

    private fun sharesDomain(query: Set<String>, memory: Set<String>, domain: Set<String>): Boolean =
        query.any { it in domain } && memory.any { it in domain }
}
