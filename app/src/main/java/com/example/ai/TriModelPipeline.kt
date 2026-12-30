package com.example.ai

import android.util.Log
import com.example.model.EngineUsed
import com.example.model.PipelineStage
import com.example.model.PipelineTrace
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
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
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import org.json.JSONObject

private const val TAG = "TriModelPipeline"

const val RESEARCH_PRIMARY_MODEL_ID = "gemini-4-hydrogen"
const val RESEARCH_FALLBACK_MODEL_ID = "gemini-3.5-flash-lite"
const val ERROR_CHECK_PRIMARY_MODEL_ID = "gemini-4-hydrogen"
const val ERROR_CHECK_FALLBACK_MODEL_ID = "gemini-3.5-flash-lite"

private const val STAGE_PRIMARY_TIMEOUT_MS = 10_000L
private const val STAGE_FALLBACK_TIMEOUT_MS = 8_000L

private val STAGE_TRANSIENT_HTTP_REGEX = Regex("\\b(?:429|503|504)\\b")
private val STAGE_NON_TRANSIENT_HTTP_REGEX = Regex("\\b(?:400|401|403)\\b")
private val STAGE_TRANSIENT_PHRASES = listOf(
    "unavailable",
    "overloaded",
    "high demand",
    "resource exhausted",
    "resource_exhausted",
    "quota",
    "rate limit",
    "too many requests",
    "deadline exceeded"
)

data class ErrorCheckOutput(
    val finalText: String,
    val auditNote: String,
    val issuesFound: Boolean
)

data class StageCallResult(
    val text: String,
    val modelId: String
)

data class TriModelExecutionResult<T>(
    val value: T,
    val trace: PipelineTrace,
    val engineUsed: EngineUsed,
    val fallbackTriggered: Boolean,
    val fallbackReason: String?,
    val totalLatencyMs: Long
)

interface PipelineAgentClient {
    suspend fun runResearch(
        userRequest: String,
        taskContext: String,
        hasAttachedImage: Boolean
    ): StageCallResult

    suspend fun runErrorCheck(
        originalRequest: String,
        researchNotes: String,
        paraphrasedDraft: String,
        expectJson: Boolean
    ): StageCallResult
}

/**
 * Keyless Firebase AI Logic implementation of Stage 1 (Research) and Stage 3 (Error Check).
 * Uses gemini-4-hydrogen (ThinkingLevel.LOW) with automatic failover to
 * gemini-3.5-flash-lite (ThinkingLevel.MINIMAL). No API keys required.
 */
class FirebasePipelineAgentClient : PipelineAgentClient {

    private val textAuditSchema by lazy {
        Schema.obj(
            properties = mapOf(
                "issuesFound" to Schema.boolean(description = "True if any error, gap, or contradiction was corrected"),
                "auditNote" to Schema.string(description = "1 concise sentence explaining what was verified or corrected"),
                "finalText" to Schema.string(description = "The verified or corrected complete user-facing response preserving markdown")
            )
        )
    }

    private val jsonAuditSchema by lazy {
        Schema.obj(
            properties = mapOf(
                "issuesFound" to Schema.boolean(description = "True if any schema, fact, or logic issue was corrected"),
                "auditNote" to Schema.string(description = "1 concise sentence explaining what was verified or corrected"),
                "correctedJsonString" to Schema.string(description = "Valid JSON string matching the exact draft schema, with any errors fixed")
            )
        )
    }

    private fun researchSystemInstruction(): String = """
        You are Stage 1 (Research Agent) in a keyless 3-stage Firebase AI Logic pipeline:
        1. Research Agent gathers verified facts, structure, edge cases, and key concepts.
        2. Paraphrase Agent rewrites those notes clearly for the user (or as structured JSON).
        3. Error-Check Agent audits the final output for accuracy, bugs, and formatting flaws.

        Provide concise, fact-dense bullet research notes (aim for under 180 words unless deep code/math is requested): key facts, architecture points, and critical pitfalls.
        Do not address the user directly; write compact high-signal notes for the Paraphrase Agent.
    """.trimIndent()

    private fun createResearchModel(modelName: String, level: ThinkingLevel): GenerativeModel =
        Firebase.ai.generativeModel(
            modelName = modelName,
            generationConfig = generationConfig {
                maxOutputTokens = 2048
                thinkingConfig = thinkingConfig {
                    thinkingLevel = level
                }
            },
            systemInstruction = content { text(researchSystemInstruction()) }
        )

    private val researchPrimary by lazy {
        createResearchModel(RESEARCH_PRIMARY_MODEL_ID, ThinkingLevel.MINIMAL)
    }

    private val researchFallback by lazy {
        createResearchModel(RESEARCH_FALLBACK_MODEL_ID, ThinkingLevel.MINIMAL)
    }

    private fun createAuditModel(
        modelName: String,
        level: ThinkingLevel,
        schema: Schema,
        systemPrompt: String
    ): GenerativeModel = Firebase.ai.generativeModel(
        modelName = modelName,
        generationConfig = generationConfig {
            responseMimeType = "application/json"
            responseSchema = schema
            maxOutputTokens = 8192
            thinkingConfig = thinkingConfig {
                thinkingLevel = level
            }
        },
        systemInstruction = content { text(systemPrompt) }
    )

    private val textAuditSystemPrompt = """
        You are Stage 3 (Error-Check Agent) in a 3-stage pipeline.
        Independently audit the paraphrased draft against the original request and Stage 1 research notes.
        Check for factual errors, contradictions, hallucinations, code bugs, and formatting flaws.
        Return the complete verified (or corrected) user-facing text in finalText.
    """.trimIndent()

    private val jsonAuditSystemPrompt = """
        You are Stage 3 (Error-Check Agent) in a 3-stage pipeline.
        Independently audit the paraphrased JSON draft against the original request and Stage 1 research notes.
        Check for factual errors, contradictions, invalid fields, or missing details.
        Return the exact verified (or corrected) JSON object serialized as a string inside correctedJsonString.
    """.trimIndent()

    private val textAuditPrimary by lazy {
        createAuditModel(ERROR_CHECK_PRIMARY_MODEL_ID, ThinkingLevel.LOW, textAuditSchema, textAuditSystemPrompt)
    }

    private val textAuditFallback by lazy {
        createAuditModel(ERROR_CHECK_FALLBACK_MODEL_ID, ThinkingLevel.MINIMAL, textAuditSchema, textAuditSystemPrompt)
    }

    private val jsonAuditPrimary by lazy {
        createAuditModel(ERROR_CHECK_PRIMARY_MODEL_ID, ThinkingLevel.LOW, jsonAuditSchema, jsonAuditSystemPrompt)
    }

    private val jsonAuditFallback by lazy {
        createAuditModel(ERROR_CHECK_FALLBACK_MODEL_ID, ThinkingLevel.MINIMAL, jsonAuditSchema, jsonAuditSystemPrompt)
    }

    private fun isTransient(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) return true
        if (e is ServerException) {
            val msg = e.message.orEmpty().lowercase()
            if ("app check" in msg || STAGE_NON_TRANSIENT_HTTP_REGEX.containsMatchIn(msg)) return false
            return STAGE_TRANSIENT_HTTP_REGEX.containsMatchIn(msg) ||
                STAGE_TRANSIENT_PHRASES.any { it in msg }
        }
        return false
    }

    private suspend fun runWithFailover(
        primary: GenerativeModel,
        primaryModelId: String,
        fallback: GenerativeModel,
        fallbackModelId: String,
        prompt: String
    ): StageCallResult {
        try {
            val text = withTimeout(STAGE_PRIMARY_TIMEOUT_MS) { streamToText(primary, prompt) }
            if (text.isNotBlank()) {
                return StageCallResult(text = text, modelId = primaryModelId)
            }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "$primaryModelId timed out; failing over to $fallbackModelId", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransient(e)) throw e
            Log.w(TAG, "$primaryModelId hit transient error; failing over to $fallbackModelId", e)
        }

        val fallbackText = withTimeout(STAGE_FALLBACK_TIMEOUT_MS) { streamToText(fallback, prompt) }
        if (fallbackText.isBlank()) {
            throw IllegalStateException("Both $primaryModelId and $fallbackModelId returned empty text.")
        }
        return StageCallResult(text = fallbackText, modelId = fallbackModelId)
    }

    private suspend fun streamToText(model: GenerativeModel, prompt: String): String {
        val buffer = StringBuilder(512)
        model.generateContentStream(prompt).collect { chunk ->
            val delta = chunk.text
            if (!delta.isNullOrEmpty()) {
                buffer.append(delta)
            }
        }
        return buffer.toString().trim()
    }

    override suspend fun runResearch(
        userRequest: String,
        taskContext: String,
        hasAttachedImage: Boolean
    ): StageCallResult {
        val imageNote = if (hasAttachedImage) {
            "\nNote: The user also attached an image that Stage 2 will inspect visually; focus research notes on the text request."
        } else {
            ""
        }
        val prompt = "Task type: $taskContext\nRequest: $userRequest$imageNote"
        return runWithFailover(
            primary = researchPrimary,
            primaryModelId = RESEARCH_PRIMARY_MODEL_ID,
            fallback = researchFallback,
            fallbackModelId = RESEARCH_FALLBACK_MODEL_ID,
            prompt = prompt
        )
    }

    override suspend fun runErrorCheck(
        originalRequest: String,
        researchNotes: String,
        paraphrasedDraft: String,
        expectJson: Boolean
    ): StageCallResult {
        val prompt = """
            ORIGINAL REQUEST:
            $originalRequest

            STAGE 1 — RESEARCH NOTES:
            $researchNotes

            STAGE 2 — PARAPHRASED DRAFT:
            $paraphrasedDraft
        """.trimIndent()
        return if (expectJson) {
            runWithFailover(
                primary = jsonAuditPrimary,
                primaryModelId = ERROR_CHECK_PRIMARY_MODEL_ID,
                fallback = jsonAuditFallback,
                fallbackModelId = ERROR_CHECK_FALLBACK_MODEL_ID,
                prompt = prompt
            )
        } else {
            runWithFailover(
                primary = textAuditPrimary,
                primaryModelId = ERROR_CHECK_PRIMARY_MODEL_ID,
                fallback = textAuditFallback,
                fallbackModelId = ERROR_CHECK_FALLBACK_MODEL_ID,
                prompt = prompt
            )
        }
    }
}

class TriModelPipeline(
    private val agentClient: PipelineAgentClient = FirebasePipelineAgentClient()
) {

    suspend fun runResearch(
        userRequest: String,
        taskContext: String = "General inquiry",
        hasAttachedImage: Boolean = false
    ): Pair<StageCallResult, Long> {
        val startMs = System.currentTimeMillis()
        val result = try {
            agentClient.runResearch(
                userRequest = userRequest,
                taskContext = taskContext,
                hasAttachedImage = hasAttachedImage
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw IllegalStateException(
                "Stage 1 (Research Agent) failed: ${e.message}",
                e
            )
        }
        return result to (System.currentTimeMillis() - startMs)
    }

    suspend fun runErrorCheck(
        originalRequest: String,
        researchNotes: String,
        paraphrasedDraft: String,
        expectJson: Boolean = false
    ): Pair<Pair<ErrorCheckOutput, String>, Long> {
        val startMs = System.currentTimeMillis()
        val rawResult = try {
            agentClient.runErrorCheck(
                originalRequest = originalRequest,
                researchNotes = researchNotes,
                paraphrasedDraft = paraphrasedDraft,
                expectJson = expectJson
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw IllegalStateException(
                "Stage 3 (Error-Check Agent) failed: ${e.message}",
                e
            )
        }
        val parsed = parseErrorCheckJson(rawResult.text, paraphrasedDraft, expectJson)
        return (parsed to rawResult.modelId) to (System.currentTimeMillis() - startMs)
    }

    private fun parseErrorCheckJson(
        raw: String,
        fallbackDraft: String,
        expectJson: Boolean
    ): ErrorCheckOutput {
        val json = JSONObject(NeonAiEngine.extractJsonObjectString(raw))
        val issuesFound = json.optBoolean("issuesFound", false)
        val defaultNote = if (issuesFound) {
            "Error-Check Agent corrected issues in the paraphrased draft."
        } else {
            "Verified with no errors found."
        }
        val auditNote = json.optString("auditNote", defaultNote).ifBlank { defaultNote }
        val finalText = if (expectJson) {
            val candidateStr = NeonAiEngine.extractJsonObjectString(
                json.optString("correctedJsonString", "")
            ).takeIf { json.optString("correctedJsonString", "").isNotBlank() }.orEmpty()
            val candidateObj = json.optJSONObject("correctedJson")
            val finalCandidate = NeonAiEngine.extractJsonObjectString(json.optString("finalText", ""))
            when {
                candidateStr.isNotBlank() && runCatching { JSONObject(candidateStr) }.isSuccess -> candidateStr
                candidateObj != null -> candidateObj.toString()
                else -> finalCandidate.takeIf {
                    it.isNotBlank() && runCatching { JSONObject(it) }.isSuccess
                } ?: NeonAiEngine.extractJsonObjectString(fallbackDraft)
            }
        } else {
            json.optString("finalText", "").ifBlank { fallbackDraft }
        }
        return ErrorCheckOutput(
            finalText = finalText,
            auditNote = auditNote,
            issuesFound = issuesFound
        )
    }

    suspend fun <T> executeFullPipeline(
        userRequest: String,
        taskContext: String,
        hasAttachedImage: Boolean = false,
        expectJson: Boolean = false,
        onStageChanged: (PipelineStage) -> Unit = {},
        runGeminiParaphrase: suspend (researchNotes: String) -> EngineExecutionResult<String>,
        decodeFinal: (finalText: String, trace: PipelineTrace, geminiResult: EngineExecutionResult<String>) -> T
    ): TriModelExecutionResult<T> {
        val totalStartMs = System.currentTimeMillis()

        // Stage 1: Research Agent (Firebase AI Logic — no API key)
        onStageChanged(PipelineStage.RESEARCHING)
        val (researchResult, researchMs) = runResearch(
            userRequest = userRequest,
            taskContext = taskContext,
            hasAttachedImage = hasAttachedImage
        )

        // Stage 2: Paraphrase Agent (Gemini 4 Neon / Hydrogen via Firebase AI Logic)
        onStageChanged(PipelineStage.PARAPHRASING)
        val geminiResult = runGeminiParaphrase(researchResult.text)
        if (geminiResult.value.isBlank()) {
            throw IllegalStateException("Stage 2 (Paraphrase Agent) returned an empty response.")
        }

        // Stage 3: Error-Check Agent (Firebase AI Logic — no API key)
        onStageChanged(PipelineStage.ERROR_CHECKING)
        val (auditPair, errorCheckMs) = runErrorCheck(
            originalRequest = userRequest,
            researchNotes = researchResult.text,
            paraphrasedDraft = geminiResult.value,
            expectJson = expectJson
        )
        val (checkOutput, errorCheckModelId) = auditPair

        val trace = PipelineTrace(
            researchModelId = researchResult.modelId,
            researchLatencyMs = researchMs,
            paraphraseEngine = geminiResult.engineUsed,
            paraphraseLatencyMs = geminiResult.latencyMs,
            paraphraseFallbackTriggered = geminiResult.fallbackTriggered,
            errorCheckModelId = errorCheckModelId,
            errorCheckLatencyMs = errorCheckMs,
            issuesFound = checkOutput.issuesFound,
            auditNote = checkOutput.auditNote
        )

        val decoded = decodeFinal(checkOutput.finalText, trace, geminiResult)
        return TriModelExecutionResult(
            value = decoded,
            trace = trace,
            engineUsed = geminiResult.engineUsed,
            fallbackTriggered = geminiResult.fallbackTriggered,
            fallbackReason = geminiResult.fallbackReason,
            totalLatencyMs = System.currentTimeMillis() - totalStartMs
        )
    }
}
