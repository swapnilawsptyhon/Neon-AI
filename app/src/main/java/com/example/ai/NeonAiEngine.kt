package com.example.ai

import android.graphics.Bitmap
import android.util.Log
import com.example.model.EngineUsed
import com.example.model.NeonMembershipTier
import com.example.model.NeonPersona
import com.example.model.NeonProduct
import com.example.model.PipelineTrace
import com.example.model.RoutingMode
import com.example.model.StructuredBlueprint
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import org.json.JSONObject

import java.io.IOException

private const val TAG = "NeonAiEngine"
internal const val PRIMARY_MODEL_NAME = "gemini-4-neon"
internal const val FALLBACK_MODEL_NAME = "gemini-4-hydrogen"
internal const val PRIMARY_TIMEOUT_MS = 55_000L
private const val PRIMARY_RETRY_DELAY_MS = 3_000L
private const val MAX_PRIMARY_RETRY_DELAY_MS = 10_000L
internal const val FALLBACK_TIMEOUT_MS = 60_000L

private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|500|502|503|504)\\b")
private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
private val TRANSIENT_SERVER_ERROR_PHRASES = listOf(
    "unavailable",
    "overloaded",
    "high demand",
    "resource exhausted",
    "resource_exhausted",
    "quota",
    "rate limit",
    "too many requests",
    "deadline exceeded",
    "internal error",
    "bad gateway",
    "service error",
    "timed out",
    "timeout",
    "try again"
)

data class EngineExecutionResult<T>(
    val value: T,
    val engineUsed: EngineUsed,
    val fallbackTriggered: Boolean,
    val fallbackReason: String?,
    val latencyMs: Long
)

class NeonAiEngine(
    private val logWarn: (String, Throwable?) -> Unit = { msg, err -> Log.w(TAG, msg, err) }
) {

    private val chatModelsByPersonaAndTier =
        mutableMapOf<Pair<NeonPersona, NeonMembershipTier>, Pair<GenerativeModel, GenerativeModel>>()
    private val blueprintModelsByTier =
        mutableMapOf<NeonMembershipTier, Pair<GenerativeModel, GenerativeModel>>()

    private val blueprintSchema by lazy {
        Schema.obj(
            properties = mapOf(
                "title" to Schema.string(description = "Punchy futuristic title for the blueprint"),
                "category" to Schema.string(description = "Short domain tag such as Architecture, AI System, Launch Plan, or Code Design"),
                "complexity" to Schema.enumeration(
                    values = listOf("Rapid", "Balanced", "Deep Stack"),
                    description = "Estimated implementation complexity"
                ),
                "summary" to Schema.string(description = "Concise 2-3 sentence executive summary"),
                "highlights" to Schema.array(
                    items = Schema.string(),
                    description = "3 to 5 key breakthroughs, components, or insights"
                ),
                "actionSteps" to Schema.array(
                    items = Schema.string(),
                    description = "3 to 5 concrete sequential execution steps"
                )
            )
        )
    }

    private fun primaryThinkingLevel(tier: NeonMembershipTier): ThinkingLevel = when (tier) {
        NeonMembershipTier.FREE -> ThinkingLevel.LOW
        NeonMembershipTier.PRO -> ThinkingLevel.MEDIUM
        NeonMembershipTier.ULTRA -> ThinkingLevel.HIGH
    }

    private fun getOrCreateBlueprintModels(
        tier: NeonMembershipTier
    ): Pair<GenerativeModel, GenerativeModel> = blueprintModelsByTier.getOrPut(tier) {
        val primary = createBlueprintModel(
            modelName = PRIMARY_MODEL_NAME,
            level = primaryThinkingLevel(tier),
            maxTokens = tier.blueprintMaxTokens
        )
        val fallback = createBlueprintModel(
            modelName = FALLBACK_MODEL_NAME,
            level = ThinkingLevel.LOW,
            maxTokens = tier.blueprintMaxTokens
        )
        primary to fallback
    }

    private val shopConciergeSchema by lazy {
        Schema.obj(
            properties = mapOf(
                "summary" to Schema.string(description = "Crisp Gemini 4 Neon Shopper pitch explaining why these items fit"),
                "recommendedIds" to Schema.array(
                    items = Schema.string(),
                    description = "1 to 3 exact product IDs from the provided Neon Shop catalog"
                )
            )
        )
    }

    private val primaryShopModel by lazy {
        createShopModel(modelName = PRIMARY_MODEL_NAME, level = ThinkingLevel.LOW)
    }

    private val fallbackShopModel by lazy {
        createShopModel(modelName = FALLBACK_MODEL_NAME, level = ThinkingLevel.LOW)
    }

    private fun createShopModel(
        modelName: String,
        level: ThinkingLevel
    ): GenerativeModel = Firebase.ai.generativeModel(
        modelName = modelName,
        generationConfig = generationConfig {
            responseMimeType = "application/json"
            responseSchema = shopConciergeSchema
            maxOutputTokens = 2048
            thinkingConfig = thinkingConfig {
                thinkingLevel = level
            }
        },
        systemInstruction = content {
            text("You are the Gemini 4 Neon Personal Shopper for Neon Shop. Recommend only IDs present in the catalog.")
        }
    )

    private fun createChatModel(
        modelName: String,
        level: ThinkingLevel,
        systemPrompt: String,
        maxTokens: Int?
    ): GenerativeModel = Firebase.ai.generativeModel(
        modelName = modelName,
        generationConfig = generationConfig {
            if (maxTokens != null) {
                maxOutputTokens = maxTokens
            }
            thinkingConfig = thinkingConfig {
                thinkingLevel = level
            }
        },
        systemInstruction = content {
            text(systemPrompt)
        }
    )

    private fun createBlueprintModel(
        modelName: String,
        level: ThinkingLevel,
        maxTokens: Int
    ): GenerativeModel = Firebase.ai.generativeModel(
        modelName = modelName,
        generationConfig = generationConfig {
            responseMimeType = "application/json"
            responseSchema = blueprintSchema
            maxOutputTokens = maxTokens
            thinkingConfig = thinkingConfig {
                thinkingLevel = level
            }
        },
        systemInstruction = content {
            text(
                "You are Neon AI Blueprint Synthesizer. Return crisp, practical, high-signal structured blueprints."
            )
        }
    )

    private fun getOrCreatePersonaModels(
        persona: NeonPersona,
        tier: NeonMembershipTier
    ): Pair<GenerativeModel, GenerativeModel> {
        return chatModelsByPersonaAndTier.getOrPut(persona to tier) {
            val tierInstruction = when (tier) {
                NeonMembershipTier.FREE -> "${persona.systemInstruction}\n[Limited Preview Tier: keep answers brief and concise.]"
                NeonMembershipTier.PRO -> "${persona.systemInstruction}\n[Neon Member Full Access: provide complete, detailed architectural depth and unthrottled output.]"
                NeonMembershipTier.ULTRA -> "${persona.systemInstruction}\n[Neon Ultra Full Access: deliver maximum frontier reasoning, exhaustive trade-offs, and full production-ready detail.]"
            }
            val chatTokenCap = if (tier == NeonMembershipTier.FREE) 768 else null
            val primary = createChatModel(
                modelName = PRIMARY_MODEL_NAME,
                level = primaryThinkingLevel(tier),
                systemPrompt = tierInstruction,
                maxTokens = chatTokenCap
            )
            val fallback = createChatModel(
                modelName = FALLBACK_MODEL_NAME,
                level = ThinkingLevel.LOW,
                systemPrompt = tierInstruction,
                maxTokens = chatTokenCap
            )
            primary to fallback
        }
    }

    internal fun isTransientAiFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException || e is IOException) {
            return true
        }
        val message = e.message.orEmpty().lowercase()
        if ("app check" in message || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)) {
            return false
        }
        if (e is ServerException) {
            return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
                TRANSIENT_SERVER_ERROR_PHRASES.any { phrase -> phrase in message }
        }
        return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
            TRANSIENT_SERVER_ERROR_PHRASES.any { phrase -> phrase in message }
    }

    internal fun describeFailoverReason(e: Exception): String = when (e) {
        is TimeoutCancellationException -> "Primary timeout after ${PRIMARY_TIMEOUT_MS / 1000}s"
        is RequestTimeoutException -> "Primary request timeout"
        is QuotaExceededException -> "Primary rate limit (429)"
        is IOException -> "Primary network interruption"
        else -> {
            val msg = e.message.orEmpty()
            val lower = msg.lowercase()
            when {
                "429" in msg || "quota" in lower || "rate limit" in lower -> "Primary rate limit (429)"
                "503" in msg || "overload" in lower || "high demand" in lower || "unavailable" in lower ->
                    "Primary service overloaded (503)"
                "504" in msg || "deadline" in lower || "timeout" in lower -> "Primary gateway timeout (504)"
                "500" in msg || "502" in msg || "internal" in lower -> "Primary server error (5xx)"
                else -> "Primary transient availability error"
            }
        }
    }

    internal suspend fun <T> executeWithFailover(
        routingMode: RoutingMode,
        primaryTimeoutMs: Long = PRIMARY_TIMEOUT_MS,
        fallbackTimeoutMs: Long = FALLBACK_TIMEOUT_MS,
        primaryRetryDelayMs: Long = PRIMARY_RETRY_DELAY_MS,
        perAttemptCapMs: Long = 25_000L,
        onAttemptEngine: (EngineUsed, Boolean, String?) -> Unit = { _, _, _ -> },
        runPrimary: suspend () -> T,
        runFallback: suspend () -> T
    ): EngineExecutionResult<T> {
        val startMs = System.currentTimeMillis()
        if (routingMode == RoutingMode.TURBO_BACKUP) {
            onAttemptEngine(EngineUsed.GEMINI_4_HYDROGEN, false, null)
            val value = executeWindowWithRetry(
                totalTimeoutMs = fallbackTimeoutMs,
                retryDelayMs = primaryRetryDelayMs,
                perAttemptCapMs = perAttemptCapMs,
                modelLabel = FALLBACK_MODEL_NAME,
                block = runFallback
            )
            return EngineExecutionResult(
                value = value,
                engineUsed = EngineUsed.GEMINI_4_HYDROGEN,
                fallbackTriggered = false,
                fallbackReason = null,
                latencyMs = System.currentTimeMillis() - startMs
            )
        }

        var lastTransientFailure: Exception? = null
        try {
            onAttemptEngine(EngineUsed.GEMINI_4_NEON, false, null)
            val value = executeWindowWithRetry(
                totalTimeoutMs = primaryTimeoutMs,
                retryDelayMs = primaryRetryDelayMs,
                perAttemptCapMs = perAttemptCapMs,
                modelLabel = PRIMARY_MODEL_NAME,
                onFailureCaptured = { err -> lastTransientFailure = err },
                block = runPrimary
            )
            return EngineExecutionResult(
                value = value,
                engineUsed = EngineUsed.GEMINI_4_NEON,
                fallbackTriggered = false,
                fallbackReason = null,
                latencyMs = System.currentTimeMillis() - startMs
            )
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            val failoverReason = lastTransientFailure?.let {
                "Primary stayed ${primaryTimeoutMs / 1000}s (${describeFailoverReason(it)})"
            } ?: "Primary timeout after ${primaryTimeoutMs / 1000}s"
            logWarn("Primary model timed out after ${primaryTimeoutMs}ms; switching to Gemini 4 Hydrogen", e)
            onAttemptEngine(EngineUsed.GEMINI_4_HYDROGEN, true, failoverReason)
            val fallbackValue = executeWindowWithRetry(
                totalTimeoutMs = fallbackTimeoutMs,
                retryDelayMs = primaryRetryDelayMs,
                perAttemptCapMs = perAttemptCapMs,
                modelLabel = FALLBACK_MODEL_NAME,
                block = runFallback
            )
            return EngineExecutionResult(
                value = fallbackValue,
                engineUsed = EngineUsed.GEMINI_4_HYDROGEN,
                fallbackTriggered = true,
                fallbackReason = failoverReason,
                latencyMs = System.currentTimeMillis() - startMs
            )
        } catch (e: CancellationException) {
            throw e
        }
    }

    private suspend fun <T> executeWindowWithRetry(
        totalTimeoutMs: Long,
        retryDelayMs: Long,
        perAttemptCapMs: Long,
        modelLabel: String,
        onFailureCaptured: (Exception) -> Unit = {},
        block: suspend () -> T
    ): T {
        val deadlineMs = System.currentTimeMillis() + totalTimeoutMs
        return withTimeout(totalTimeoutMs) {
            var currentDelayMs = retryDelayMs.coerceAtLeast(1L)
            while (true) {
                val remainingMs = (deadlineMs - System.currentTimeMillis()).coerceAtLeast(1L)
                val attemptTimeoutMs = if (perAttemptCapMs in 1L until totalTimeoutMs) {
                    minOf(perAttemptCapMs, remainingMs)
                } else {
                    remainingMs
                }
                try {
                    return@withTimeout withTimeout(attemptTimeoutMs) {
                        block()
                    }
                } catch (e: TimeoutCancellationException) {
                    currentCoroutineContext().ensureActive()
                    onFailureCaptured(e)
                    logWarn(
                        "Model ($modelLabel) attempt stalled after ${attemptTimeoutMs}ms; retrying within ${totalTimeoutMs / 1000}s window",
                        e
                    )
                    delay(currentDelayMs)
                    currentDelayMs = (currentDelayMs * 2).coerceAtMost(MAX_PRIMARY_RETRY_DELAY_MS)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (!isTransientAiFailure(e)) {
                        throw e
                    }
                    onFailureCaptured(e)
                    logWarn(
                        "Model ($modelLabel) hit transient error (${describeFailoverReason(e)}); retrying within ${totalTimeoutMs / 1000}s window",
                        e
                    )
                    delay(currentDelayMs)
                    currentDelayMs = (currentDelayMs * 2).coerceAtMost(MAX_PRIMARY_RETRY_DELAY_MS)
                }
            }
            @Suppress("UNREACHABLE_CODE")
            error("Unreachable")
        }
    }

    private suspend fun <T> runWithNeonFallback(
        primary: GenerativeModel,
        fallback: GenerativeModel,
        routingMode: RoutingMode,
        onAttemptEngine: (EngineUsed, Boolean, String?) -> Unit = { _, _, _ -> },
        block: suspend (GenerativeModel, EngineUsed) -> T
    ): EngineExecutionResult<T> = executeWithFailover(
        routingMode = routingMode,
        onAttemptEngine = onAttemptEngine,
        runPrimary = { block(primary, EngineUsed.GEMINI_4_NEON) },
        runFallback = { block(fallback, EngineUsed.GEMINI_4_HYDROGEN) }
    )

    suspend fun streamChatTurn(
        history: List<Content>,
        userText: String,
        attachedImage: Bitmap?,
        persona: NeonPersona,
        routingMode: RoutingMode,
        membershipTier: NeonMembershipTier = NeonMembershipTier.FREE,
        researchNotes: String? = null,
        onStatusChange: (EngineUsed, Boolean, String?) -> Unit,
        onChunkText: (String, EngineUsed, Boolean, String?) -> Unit
    ): EngineExecutionResult<String> {
        val (primary, fallback) = getOrCreatePersonaModels(persona, membershipTier)
        val composedPrompt = if (!researchNotes.isNullOrBlank()) {
            """
                You are Stage 2 (Paraphrase Agent) in a keyless 3-stage Firebase AI Logic pipeline.
                Paraphrase and clearly present the Stage 1 research notes below to answer the user's request in your active persona voice.
                Do NOT invent facts not supported by the research notes (if an image is attached, incorporate what you directly observe).

                USER REQUEST:
                ${userText.ifBlank { "Analyze this image in detail." }}

                STAGE 1 RESEARCH NOTES:
                $researchNotes
            """.trimIndent()
        } else {
            userText.ifBlank { "Analyze this image in detail." }
        }
        val promptContent = content("user") {
            if (attachedImage != null) {
                image(attachedImage)
            }
            text(composedPrompt)
        }

        return runWithNeonFallback(
            primary = primary,
            fallback = fallback,
            routingMode = routingMode,
            onAttemptEngine = { engine, isFallback, reason ->
                onStatusChange(engine, isFallback, reason)
            }
        ) { model, engine ->
            val chat = model.startChat(history = history)
            val accumulated = StringBuilder()
            val isFallbackAttempt = routingMode == RoutingMode.AUTO_FAILOVER &&
                engine == EngineUsed.GEMINI_4_HYDROGEN
            val activeReason = if (isFallbackAttempt) "Switched automatically to Gemini 4 Hydrogen" else null
            var lastEmitMs = 0L
            var hasEmittedFinal = false

            chat.sendMessageStream(promptContent).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    accumulated.append(delta)
                    val now = System.currentTimeMillis()
                    if (lastEmitMs == 0L || now - lastEmitMs >= 60L) {
                        lastEmitMs = now
                        hasEmittedFinal = true
                        onChunkText(accumulated.toString(), engine, isFallbackAttempt, activeReason)
                    } else {
                        hasEmittedFinal = false
                    }
                }
            }
            val finalText = accumulated.toString()
            if (finalText.isNotEmpty() && !hasEmittedFinal) {
                onChunkText(finalText, engine, isFallbackAttempt, activeReason)
            }
            finalText
        }
    }

    suspend fun generateBlueprintRawJson(
        topic: String,
        routingMode: RoutingMode,
        membershipTier: NeonMembershipTier = NeonMembershipTier.FREE,
        researchNotes: String? = null
    ): EngineExecutionResult<String> {
        val (primaryBlueprint, fallbackBlueprint) = getOrCreateBlueprintModels(membershipTier)
        val prompt = if (!researchNotes.isNullOrBlank()) {
            """
                You are Stage 2 (Paraphrase Agent). Paraphrase these Stage 1 research notes into a crisp, actionable Neon Blueprint JSON for:
                "$topic"

                STAGE 1 RESEARCH NOTES:
                $researchNotes
            """.trimIndent()
        } else {
            """
                Create an actionable, futuristic Neon Blueprint for the following request:
                "$topic"
            """.trimIndent()
        }

        val result = runWithNeonFallback(
            primary = primaryBlueprint,
            fallback = fallbackBlueprint,
            routingMode = routingMode
        ) { model, _ ->
            val buffer = StringBuilder()
            model.generateContentStream(prompt).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    buffer.append(delta)
                }
            }
            buffer.toString()
        }

        if (result.value.isBlank()) {
            throw IllegalStateException("Model returned an empty blueprint response.")
        }
        return result
    }

    fun parseBlueprintJson(
        rawJson: String,
        engineUsed: EngineUsed,
        fallbackTriggered: Boolean,
        fallbackReason: String?,
        latencyMs: Long,
        pipelineTrace: PipelineTrace? = null
    ): StructuredBlueprint {
        val json = JSONObject(rawJson)
        val highlightsArray = json.optJSONArray("highlights")
        val highlights = buildList {
            if (highlightsArray != null) {
                for (i in 0 until highlightsArray.length()) {
                    add(highlightsArray.getString(i))
                }
            }
        }
        val stepsArray = json.optJSONArray("actionSteps")
        val actionSteps = buildList {
            if (stepsArray != null) {
                for (i in 0 until stepsArray.length()) {
                    add(stepsArray.getString(i))
                }
            }
        }

        return StructuredBlueprint(
            title = json.optString("title", "Neon Blueprint"),
            category = json.optString("category", "Architecture"),
            complexity = json.optString("complexity", "Balanced"),
            summary = json.optString("summary", ""),
            highlights = highlights,
            actionSteps = actionSteps,
            engineUsed = engineUsed,
            fallbackTriggered = fallbackTriggered,
            fallbackReason = fallbackReason,
            latencyMs = latencyMs,
            pipelineTrace = pipelineTrace
        )
    }

    suspend fun generateStructuredBlueprint(
        topic: String,
        routingMode: RoutingMode,
        membershipTier: NeonMembershipTier = NeonMembershipTier.FREE
    ): EngineExecutionResult<StructuredBlueprint> {
        val result = generateBlueprintRawJson(topic, routingMode, membershipTier)
        val blueprint = parseBlueprintJson(
            rawJson = result.value,
            engineUsed = result.engineUsed,
            fallbackTriggered = result.fallbackTriggered,
            fallbackReason = result.fallbackReason,
            latencyMs = result.latencyMs
        )
        return EngineExecutionResult(
            value = blueprint,
            engineUsed = result.engineUsed,
            fallbackTriggered = result.fallbackTriggered,
            fallbackReason = result.fallbackReason,
            latencyMs = result.latencyMs
        )
    }

    suspend fun recommendShopRawJson(
        query: String,
        catalog: List<NeonProduct>,
        routingMode: RoutingMode,
        researchNotes: String? = null
    ): EngineExecutionResult<String> {
        val catalogLines = catalog.joinToString("\n") { product ->
            "- id=${product.id} | name=${product.name} | category=${product.category.label} | price=$${product.priceCents / 100.0} | ${product.subtitle}"
        }
        val researchSection = if (!researchNotes.isNullOrBlank()) {
            "\nStage 1 Research Notes (paraphrase concisely into summary):\n$researchNotes"
        } else {
            ""
        }
        val prompt = """
            User request: "$query"
            Available Neon Shop catalog:
            $catalogLines$researchSection
            Pick 1 to 3 matching product IDs and paraphrase your recommendation concisely.
        """.trimIndent()

        val result = runWithNeonFallback(
            primary = primaryShopModel,
            fallback = fallbackShopModel,
            routingMode = routingMode
        ) { model, _ ->
            val buffer = StringBuilder()
            model.generateContentStream(prompt).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    buffer.append(delta)
                }
            }
            buffer.toString()
        }

        if (result.value.isBlank()) {
            throw IllegalStateException("Neon Shopper returned an empty recommendation.")
        }
        return result
    }

    fun parseShopperJson(rawJson: String, catalog: List<NeonProduct>): Pair<String, List<String>> {
        val json = JSONObject(rawJson)
        val summary = json.optString("summary", "Curated picks from the 3-stage pipeline:")
        val idsArray = json.optJSONArray("recommendedIds")
        val validCatalogIds = catalog.map { it.id }.toSet()
        val pickedIds = buildList {
            if (idsArray != null) {
                for (i in 0 until idsArray.length()) {
                    val id = idsArray.optString(i)
                    if (id in validCatalogIds && id !in this) {
                        add(id)
                    }
                }
            }
        }
        return summary to pickedIds
    }

    suspend fun recommendShopItems(
        query: String,
        catalog: List<NeonProduct>,
        routingMode: RoutingMode
    ): EngineExecutionResult<Pair<String, List<String>>> {
        val result = recommendShopRawJson(query, catalog, routingMode)
        val parsed = parseShopperJson(result.value, catalog)
        return EngineExecutionResult(
            value = parsed,
            engineUsed = result.engineUsed,
            fallbackTriggered = result.fallbackTriggered,
            fallbackReason = result.fallbackReason,
            latencyMs = result.latencyMs
        )
    }
}
