package com.example.ai

import com.example.BuildConfig
import com.example.model.EngineUsed
import com.example.model.PipelineStage
import com.example.model.PipelineTrace
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets

const val META_AI_ENDPOINT = "https://api.meta.ai/v1/chat/completions"
const val META_AI_MODEL_ID = "muse-spark-1.3"
const val META_AI_DISPLAY_NAME = "Meta AI"

const val OPENAI_ENDPOINT = "https://api.openai.com/v1/chat/completions"
// OpenAI has no official "gpt-astra-2.3" model ID; gpt-6.3-astra is the current official Astra model.
const val GPT_ASTRA_MODEL_ID = "gpt-6.3-astra"
const val GPT_ASTRA_DISPLAY_NAME = "GPT Astra"

private const val META_TIMEOUT_MS = 45_000L
private const val ASTRA_TIMEOUT_MS = 45_000L
private const val CONNECT_TIMEOUT_MS = 15_000
private const val READ_TIMEOUT_MS = 40_000

private val PLACEHOLDER_VALUES = setOf(
    "your_meta_ai_api_key_here",
    "your_openai_api_key_here",
    "your_api_key_here",
    "changeme"
)

data class ErrorCheckOutput(
    val finalText: String,
    val auditNote: String,
    val issuesFound: Boolean
)

data class TriModelExecutionResult<T>(
    val value: T,
    val trace: PipelineTrace,
    val engineUsed: EngineUsed,
    val fallbackTriggered: Boolean,
    val fallbackReason: String?,
    val totalLatencyMs: Long
)

interface ChatCompletionsTransport {
    suspend fun postChatCompletion(
        endpoint: String,
        apiKey: String,
        modelId: String,
        systemPrompt: String,
        userPrompt: String,
        reasoningEffort: String? = null,
        maxCompletionTokens: Int? = null,
        jsonMode: Boolean = false
    ): String
}

object HttpChatCompletionsTransport : ChatCompletionsTransport {
    override suspend fun postChatCompletion(
        endpoint: String,
        apiKey: String,
        modelId: String,
        systemPrompt: String,
        userPrompt: String,
        reasoningEffort: String?,
        maxCompletionTokens: Int?,
        jsonMode: Boolean
    ): String = withContext(Dispatchers.IO) {
        val connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            setRequestProperty("Authorization", "Bearer $apiKey")
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            setRequestProperty("Accept", "application/json")
        }

        try {
            val messages = JSONArray().apply {
                put(
                    JSONObject().apply {
                        put("role", "system")
                        put("content", systemPrompt)
                    }
                )
                put(
                    JSONObject().apply {
                        put("role", "user")
                        put("content", userPrompt)
                    }
                )
            }
            val payload = JSONObject().apply {
                put("model", modelId)
                put("messages", messages)
                if (!reasoningEffort.isNullOrBlank()) {
                    put("reasoning_effort", reasoningEffort)
                }
                if (maxCompletionTokens != null) {
                    put("max_completion_tokens", maxCompletionTokens)
                }
                if (jsonMode) {
                    put(
                        "response_format",
                        JSONObject().put("type", "json_object")
                    )
                }
            }

            OutputStreamWriter(connection.outputStream, StandardCharsets.UTF_8).use { writer ->
                writer.write(payload.toString())
                writer.flush()
            }

            currentCoroutineContext().ensureActive()

            val statusCode = connection.responseCode
            val stream = if (statusCode in 200..299) connection.inputStream else connection.errorStream
            val body = stream?.let { input ->
                BufferedReader(InputStreamReader(input, StandardCharsets.UTF_8)).use { it.readText() }
            }.orEmpty()

            if (statusCode !in 200..299) {
                val extractedError = extractApiErrorMessage(body)
                throw IOException("HTTP $statusCode from $modelId: $extractedError")
            }

            val responseJson = JSONObject(body)
            val choices = responseJson.optJSONArray("choices")
                ?: throw IllegalStateException("Malformed response from $modelId: missing choices array.")
            if (choices.length() == 0) {
                throw IllegalStateException("Empty response choices from $modelId.")
            }
            val message = choices.getJSONObject(0).optJSONObject("message")
                ?: throw IllegalStateException("Malformed response from $modelId: missing message object.")
            val content = message.optString("content", "").trim()
            if (content.isEmpty()) {
                throw IllegalStateException("$modelId returned empty content.")
            }
            content
        } finally {
            connection.disconnect()
        }
    }

    private fun extractApiErrorMessage(rawBody: String): String {
        if (rawBody.isBlank()) return "Empty error response"
        return runCatching {
            val json = JSONObject(rawBody)
            json.optJSONObject("error")?.optString("message")
                ?.takeIf { it.isNotBlank() }
                ?: rawBody.take(240)
        }.getOrDefault(rawBody.take(240))
    }
}

object PipelineSecrets {
    fun metaAiApiKey(): String = BuildConfig.META_AI_API_KEY.trim()
    fun openAiApiKey(): String = BuildConfig.OPENAI_API_KEY.trim()

    fun isConfigured(key: String): Boolean =
        key.isNotBlank() && key.lowercase() !in PLACEHOLDER_VALUES

    fun isMetaAiConfigured(): Boolean = isConfigured(metaAiApiKey())
    fun isOpenAiConfigured(): Boolean = isConfigured(openAiApiKey())
}

class TriModelPipeline(
    private val transport: ChatCompletionsTransport = HttpChatCompletionsTransport,
    private val metaApiKeyProvider: () -> String = { PipelineSecrets.metaAiApiKey() },
    private val openAiApiKeyProvider: () -> String = { PipelineSecrets.openAiApiKey() }
) {

    internal fun requireConfiguredKey(rawKey: String, secretName: String, stageLabel: String): String {
        val trimmed = rawKey.trim()
        if (!PipelineSecrets.isConfigured(trimmed)) {
            throw IllegalStateException(
                "$secretName is not configured for $stageLabel. Add it in the AI Studio Secrets panel."
            )
        }
        return trimmed
    }

    suspend fun runResearch(
        userRequest: String,
        taskContext: String = "General inquiry",
        hasAttachedImage: Boolean = false
    ): Pair<String, Long> {
        val apiKey = requireConfiguredKey(
            rawKey = metaApiKeyProvider(),
            secretName = "META_AI_API_KEY",
            stageLabel = "Stage 1 (Meta AI Research)"
        )
        val imageNote = if (hasAttachedImage) {
            "\nNote: The user also attached an image that Gemini will inspect during Stage 2 paraphrasing; focus your research on the text prompt."
        } else {
            ""
        }
        val startMs = System.currentTimeMillis()
        val research = try {
            withTimeout(META_TIMEOUT_MS) {
                transport.postChatCompletion(
                    endpoint = META_AI_ENDPOINT,
                    apiKey = apiKey,
                    modelId = META_AI_MODEL_ID,
                    systemPrompt = """
                        You are Stage 1 (Research Lead) powered by Meta AI in a 3-model pipeline:
                        1. Meta AI researches the facts, structure, edge cases, and technical details.
                        2. Gemini paraphrases your research into a polished user-facing response.
                        3. GPT Astra audits the paraphrased output for errors.

                        Provide concise, fact-dense research notes, key points, verified technical facts, and potential pitfalls.
                        Do not address the user directly; write structured notes for Gemini.
                    """.trimIndent(),
                    userPrompt = "Task type: $taskContext\nRequest: $userRequest$imageNote",
                    maxCompletionTokens = 2048
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw IllegalStateException(
                "Stage 1 (Meta AI • $META_AI_MODEL_ID) research failed: ${e.message}",
                e
            )
        }
        return research to (System.currentTimeMillis() - startMs)
    }

    suspend fun runErrorCheck(
        originalRequest: String,
        metaResearch: String,
        geminiDraft: String,
        expectJson: Boolean = false
    ): Pair<ErrorCheckOutput, Long> {
        val apiKey = requireConfiguredKey(
            rawKey = openAiApiKeyProvider(),
            secretName = "OPENAI_API_KEY",
            stageLabel = "Stage 3 (GPT Astra Error Check)"
        )
        val startMs = System.currentTimeMillis()
        val systemPrompt = if (expectJson) {
            """
                You are Stage 3 (Error Checker) powered by GPT Astra ($GPT_ASTRA_MODEL_ID).
                Audit the Gemini-paraphrased JSON against the original request and Meta AI research notes.
                Check for factual errors, contradictions, broken logic, invalid fields, or missing details.
                Respond with STRICT JSON only using this exact schema:
                {
                  "issuesFound": boolean,
                  "auditNote": "1 short sentence describing what was checked or fixed",
                  "correctedJson": { ... the verified or corrected JSON matching the draft schema ... }
                }
            """.trimIndent()
        } else {
            """
                You are Stage 3 (Error Checker) powered by GPT Astra ($GPT_ASTRA_MODEL_ID).
                Audit the Gemini-paraphrased answer against the original request and Meta AI research notes.
                Check for factual errors, contradictions, hallucinations, code bugs, and formatting flaws.
                Respond with STRICT JSON only using this exact schema:
                {
                  "issuesFound": boolean,
                  "auditNote": "1 short sentence describing what was checked or fixed",
                  "finalText": "the complete verified (or corrected) user-facing response preserving style and markdown"
                }
            """.trimIndent()
        }
        val userPrompt = """
            ORIGINAL REQUEST:
            $originalRequest

            STAGE 1 — META AI RESEARCH NOTES:
            $metaResearch

            STAGE 2 — GEMINI PARAPHRASED DRAFT:
            $geminiDraft
        """.trimIndent()

        val raw = try {
            withTimeout(ASTRA_TIMEOUT_MS) {
                transport.postChatCompletion(
                    endpoint = OPENAI_ENDPOINT,
                    apiKey = apiKey,
                    modelId = GPT_ASTRA_MODEL_ID,
                    systemPrompt = systemPrompt,
                    userPrompt = userPrompt,
                    reasoningEffort = "low",
                    maxCompletionTokens = 4096,
                    jsonMode = true
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw IllegalStateException(
                "Stage 3 (GPT Astra • $GPT_ASTRA_MODEL_ID) error check failed: ${e.message}",
                e
            )
        }

        val parsed = parseErrorCheckJson(raw, geminiDraft, expectJson)
        return parsed to (System.currentTimeMillis() - startMs)
    }

    private fun parseErrorCheckJson(
        raw: String,
        fallbackDraft: String,
        expectJson: Boolean
    ): ErrorCheckOutput {
        val json = JSONObject(raw)
        val issuesFound = json.optBoolean("issuesFound", false)
        val auditNote = json.optString(
            "auditNote",
            if (issuesFound) "GPT Astra corrected issues in the Gemini draft." else "Verified by GPT Astra with no errors found."
        ).ifBlank {
            if (issuesFound) "GPT Astra corrected issues in the Gemini draft." else "Verified by GPT Astra with no errors found."
        }
        val finalText = if (expectJson) {
            val correctedObj = json.optJSONObject("correctedJson")
            correctedObj?.toString()
                ?: json.optString("finalText", "").takeIf { it.isNotBlank() }
                ?: fallbackDraft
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
        runGeminiParaphrase: suspend (metaResearch: String) -> EngineExecutionResult<String>,
        decodeFinal: (finalText: String, trace: PipelineTrace, geminiResult: EngineExecutionResult<String>) -> T
    ): TriModelExecutionResult<T> {
        val totalStartMs = System.currentTimeMillis()

        // Stage 1: Meta AI Research
        onStageChanged(PipelineStage.RESEARCHING)
        val (researchNotes, researchMs) = runResearch(
            userRequest = userRequest,
            taskContext = taskContext,
            hasAttachedImage = hasAttachedImage
        )

        // Stage 2: Gemini Paraphrase (via Firebase AI Logic)
        onStageChanged(PipelineStage.PARAPHRASING)
        val geminiResult = runGeminiParaphrase(researchNotes)
        if (geminiResult.value.isBlank()) {
            throw IllegalStateException("Stage 2 (Gemini) returned an empty paraphrase.")
        }

        // Stage 3: GPT Astra Error Check
        onStageChanged(PipelineStage.ERROR_CHECKING)
        val (checkOutput, errorCheckMs) = runErrorCheck(
            originalRequest = userRequest,
            metaResearch = researchNotes,
            geminiDraft = geminiResult.value,
            expectJson = expectJson
        )

        val trace = PipelineTrace(
            researchModelId = META_AI_MODEL_ID,
            researchLatencyMs = researchMs,
            paraphraseEngine = geminiResult.engineUsed,
            paraphraseLatencyMs = geminiResult.latencyMs,
            paraphraseFallbackTriggered = geminiResult.fallbackTriggered,
            errorCheckModelId = GPT_ASTRA_MODEL_ID,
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
