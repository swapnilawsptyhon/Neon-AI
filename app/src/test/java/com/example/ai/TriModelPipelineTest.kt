package com.example.ai

import com.example.model.EngineUsed
import com.example.model.PipelineStage
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class TriModelPipelineTest {

    @Test
    fun `executes Meta AI research then Gemini paraphrase then GPT Astra error check in order`() = runTest {
        val stageOrder = mutableListOf<PipelineStage>()
        val capturedCalls = mutableListOf<Pair<String, String>>()

        val fakeTransport = object : ChatCompletionsTransport {
            override suspend fun postChatCompletion(
                endpoint: String,
                apiKey: String,
                modelId: String,
                systemPrompt: String,
                userPrompt: String,
                reasoningEffort: String?,
                maxCompletionTokens: Int?,
                jsonMode: Boolean
            ): String {
                capturedCalls.add(endpoint to modelId)
                return when (endpoint) {
                    META_AI_ENDPOINT -> "FACT: Kotlin coroutines use structured concurrency."
                    OPENAI_ENDPOINT -> {
                        assertTrue(userPrompt.contains("FACT: Kotlin coroutines use structured concurrency."))
                        assertTrue(userPrompt.contains("Paraphrased cleanly by Gemini."))
                        """{"issuesFound":true,"auditNote":"Clarified cancellation behavior.","finalText":"Verified by GPT Astra: structured concurrency keeps coroutines scoped."}"""
                    }
                    else -> error("Unexpected endpoint: $endpoint")
                }
            }
        }

        val pipeline = TriModelPipeline(
            transport = fakeTransport,
            metaApiKeyProvider = { "meta-test-key" },
            openAiApiKeyProvider = { "openai-test-key" }
        )

        var researchReceivedByGemini = ""
        val result = pipeline.executeFullPipeline(
            userRequest = "Explain Kotlin coroutines",
            taskContext = "Studio Chat",
            onStageChanged = { stageOrder.add(it) },
            runGeminiParaphrase = { researchNotes ->
                researchReceivedByGemini = researchNotes
                EngineExecutionResult(
                    value = "Paraphrased cleanly by Gemini.",
                    engineUsed = EngineUsed.GEMINI_4_NEON,
                    fallbackTriggered = false,
                    fallbackReason = null,
                    latencyMs = 120L
                )
            },
            decodeFinal = { finalText, _, _ -> finalText }
        )

        assertEquals(
            listOf(
                PipelineStage.RESEARCHING,
                PipelineStage.PARAPHRASING,
                PipelineStage.ERROR_CHECKING
            ),
            stageOrder
        )
        assertEquals(
            listOf(
                META_AI_ENDPOINT to META_AI_MODEL_ID,
                OPENAI_ENDPOINT to GPT_ASTRA_MODEL_ID
            ),
            capturedCalls
        )
        assertEquals("FACT: Kotlin coroutines use structured concurrency.", researchReceivedByGemini)
        assertEquals("Verified by GPT Astra: structured concurrency keeps coroutines scoped.", result.value)
        assertTrue(result.trace.issuesFound)
        assertEquals("Clarified cancellation behavior.", result.trace.auditNote)
        assertEquals(META_AI_MODEL_ID, result.trace.researchModelId)
        assertEquals(GPT_ASTRA_MODEL_ID, result.trace.errorCheckModelId)
    }

    @Test
    fun `json mode extracts correctedJson from GPT Astra audit response`() = runTest {
        val fakeTransport = object : ChatCompletionsTransport {
            override suspend fun postChatCompletion(
                endpoint: String,
                apiKey: String,
                modelId: String,
                systemPrompt: String,
                userPrompt: String,
                reasoningEffort: String?,
                maxCompletionTokens: Int?,
                jsonMode: Boolean
            ): String = when (endpoint) {
                META_AI_ENDPOINT -> "Research notes on edge AI"
                OPENAI_ENDPOINT -> {
                    assertTrue(jsonMode)
                    """{"issuesFound":false,"auditNote":"Schema valid and grounded.","correctedJson":{"title":"Verified Blueprint"}}"""
                }
                else -> error("Unexpected endpoint: $endpoint")
            }
        }

        val pipeline = TriModelPipeline(
            transport = fakeTransport,
            metaApiKeyProvider = { "meta-real" },
            openAiApiKeyProvider = { "openai-real" }
        )

        val result = pipeline.executeFullPipeline(
            userRequest = "Edge AI blueprint",
            taskContext = "Structured JSON Blueprint",
            expectJson = true,
            runGeminiParaphrase = {
                EngineExecutionResult(
                    value = """{"title":"Draft Blueprint"}""",
                    engineUsed = EngineUsed.GEMINI_4_HYDROGEN,
                    fallbackTriggered = true,
                    fallbackReason = "Timeout",
                    latencyMs = 200L
                )
            },
            decodeFinal = { finalJson, _, _ -> finalJson }
        )

        assertEquals("""{"title":"Verified Blueprint"}""", result.value)
        assertFalse(result.trace.issuesFound)
        assertEquals("Schema valid and grounded.", result.trace.auditNote)
        assertTrue(result.fallbackTriggered)
    }

    @Test
    fun `missing or placeholder API keys throw clear errors without faking results`() = runTest {
        val noopTransport = object : ChatCompletionsTransport {
            override suspend fun postChatCompletion(
                endpoint: String,
                apiKey: String,
                modelId: String,
                systemPrompt: String,
                userPrompt: String,
                reasoningEffort: String?,
                maxCompletionTokens: Int?,
                jsonMode: Boolean
            ): String = error("Should never be called when key is missing")
        }

        val missingMeta = TriModelPipeline(
            transport = noopTransport,
            metaApiKeyProvider = { "your_meta_ai_api_key_here" },
            openAiApiKeyProvider = { "openai-real" }
        )
        val metaErr = runCatching { missingMeta.runResearch("Hello") }.exceptionOrNull()
        assertTrue(metaErr?.message.orEmpty().contains("META_AI_API_KEY"))

        val missingOpenAi = TriModelPipeline(
            transport = noopTransport,
            metaApiKeyProvider = { "meta-real" },
            openAiApiKeyProvider = { "" }
        )
        val openAiErr = runCatching {
            missingOpenAi.runErrorCheck("Hello", "Research", "Draft")
        }.exceptionOrNull()
        assertTrue(openAiErr?.message.orEmpty().contains("OPENAI_API_KEY"))
    }
}
