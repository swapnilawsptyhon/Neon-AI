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
        "cabin", "layover", "aisle", "travel", "trip", "roundtrip")
    private val football = setOf("football", "soccer", "drill", "drills", "dribbling", "shooting",
        "passing", "goalkeeper", "winger", "defender", "midfielder", "striker", "pitch")
    private val coding = setOf("code", "coding", "kotlin", "compose", "android", "backend", "node",
        "javascript", "typescript", "python", "api", "bug", "debug", "refactor", "test", "tests",
        "architecture", "gradle", "server", "database")
    private val document = setOf("document", "documents", "pdf", "report", "summary", "summarize",
        "notes", "brief", "outline", "write", "draft", "essay", "memo", "email")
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
        val terms = keywords(query)
        if (terms.isEmpty()) return emptyList()
        val flightContext = terms.any { it in travel }
        return memories.asSequence()
            .filter { it.enabled && validationError(it.text) == null }
            .map { item ->
                val memoryTerms = keywords(item.text)
                val domainMatch = (flightContext && (memoryTerms.any { it in travel } ||
                    ("window" in memoryTerms && "seat" in memoryTerms) ||
                    ("business" in memoryTerms && "class" in memoryTerms))) ||
                    sharesDomain(terms, memoryTerms, football) ||
                    sharesDomain(terms, memoryTerms, coding) ||
                    sharesDomain(terms, memoryTerms, document)
                item.text to (terms.intersect(memoryTerms).size * 2 + if (domainMatch) 1 else 0)
            }
            .filter { it.second > 0 }
            .sortedByDescending { it.second }
            .map { it.first }
            .distinct()
            .take(5)
            .toList()
    }

    private fun keywords(text: String): Set<String> = word.findAll(text.lowercase(Locale.ROOT))
        .map { it.value }
        .filter { it.length >= 3 && it !in ignored }
        .toSet()

    private fun sharesDomain(query: Set<String>, memory: Set<String>, domain: Set<String>): Boolean =
        query.any { it in domain } && memory.any { it in domain }
}
