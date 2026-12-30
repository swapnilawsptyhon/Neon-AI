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
    fun `executes Research then Paraphrase then Error Check in strict order with zero API keys`() = runTest {
        val stageOrder = mutableListOf<PipelineStage>()
        var sawResearchInAudit = false
        var sawDraftInAudit = false

        val fakeClient = object : PipelineAgentClient {
            override suspend fun runResearch(
                userRequest: String,
                taskContext: String,
                hasAttachedImage: Boolean
            ): StageCallResult = StageCallResult(
                text = "FACT: Kotlin coroutines use structured concurrency.",
                modelId = RESEARCH_PRIMARY_MODEL_ID
            )

            override suspend fun runErrorCheck(
                originalRequest: String,
                researchNotes: String,
                paraphrasedDraft: String,
                expectJson: Boolean
            ): StageCallResult {
                sawResearchInAudit = researchNotes.contains("structured concurrency")
                sawDraftInAudit = paraphrasedDraft == "Paraphrased cleanly."
                assertFalse(expectJson)
                return StageCallResult(
                    text = """{"issuesFound":true,"auditNote":"Clarified cancellation behavior.","finalText":"Verified output: structured concurrency keeps coroutines scoped."}""",
                    modelId = ERROR_CHECK_PRIMARY_MODEL_ID
                )
            }
        }

        val pipeline = TriModelPipeline(agentClient = fakeClient)

        var researchReceivedByParaphraser = ""
        val result = pipeline.executeFullPipeline(
            userRequest = "Explain Kotlin coroutines",
            taskContext = "Studio Chat",
            onStageChanged = { stageOrder.add(it) },
            runGeminiParaphrase = { researchNotes ->
                researchReceivedByParaphraser = researchNotes
                EngineExecutionResult(
                    value = "Paraphrased cleanly.",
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
        assertTrue(sawResearchInAudit)
        assertTrue(sawDraftInAudit)
        assertEquals("FACT: Kotlin coroutines use structured concurrency.", researchReceivedByParaphraser)
        assertEquals("Verified output: structured concurrency keeps coroutines scoped.", result.value)
        assertTrue(result.trace.issuesFound)
        assertEquals("Clarified cancellation behavior.", result.trace.auditNote)
        assertEquals(RESEARCH_PRIMARY_MODEL_ID, result.trace.researchModelId)
        assertEquals(ERROR_CHECK_PRIMARY_MODEL_ID, result.trace.errorCheckModelId)
    }

    @Test
    fun `json mode extracts correctedJsonString from Error-Check Agent`() = runTest {
        val fakeClient = object : PipelineAgentClient {
            override suspend fun runResearch(
                userRequest: String,
                taskContext: String,
                hasAttachedImage: Boolean
            ): StageCallResult = StageCallResult("Research notes on edge AI", RESEARCH_FALLBACK_MODEL_ID)

            override suspend fun runErrorCheck(
                originalRequest: String,
                researchNotes: String,
                paraphrasedDraft: String,
                expectJson: Boolean
            ): StageCallResult {
                assertTrue(expectJson)
                return StageCallResult(
                    text = """{"issuesFound":false,"auditNote":"Schema valid and grounded.","correctedJsonString":"{\"title\":\"Verified Blueprint\"}"}""",
                    modelId = ERROR_CHECK_FALLBACK_MODEL_ID
                )
            }
        }

        val pipeline = TriModelPipeline(agentClient = fakeClient)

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
        assertEquals(RESEARCH_FALLBACK_MODEL_ID, result.trace.researchModelId)
        assertEquals(ERROR_CHECK_FALLBACK_MODEL_ID, result.trace.errorCheckModelId)
        assertTrue(result.fallbackTriggered)
    }

    @Test
    fun `propagates real Stage 1 error without swallowing or mocking`() = runTest {
        val failingClient = object : PipelineAgentClient {
            override suspend fun runResearch(
                userRequest: String,
                taskContext: String,
                hasAttachedImage: Boolean
            ): StageCallResult {
                throw IllegalStateException("App Check attestation failed (403)")
            }

            override suspend fun runErrorCheck(
                originalRequest: String,
                researchNotes: String,
                paraphrasedDraft: String,
                expectJson: Boolean
            ): StageCallResult = error("Should never run when Stage 1 fails")
        }

        val pipeline = TriModelPipeline(agentClient = failingClient)
        val err = runCatching { pipeline.runResearch("Hello") }.exceptionOrNull()
        assertTrue(err?.message.orEmpty().contains("Stage 1 (Research Agent)"))
        assertTrue(err?.message.orEmpty().contains("403"))
    }

    @Test
    fun `stage 3 error check recovers markdown fenced outer json and correctedJsonString`() = runTest {
        val fencedClient = object : PipelineAgentClient {
            override suspend fun runResearch(
                userRequest: String,
                taskContext: String,
                hasAttachedImage: Boolean
            ): StageCallResult = StageCallResult("Verified note", RESEARCH_PRIMARY_MODEL_ID)

            override suspend fun runErrorCheck(
                originalRequest: String,
                researchNotes: String,
                paraphrasedDraft: String,
                expectJson: Boolean
            ): StageCallResult = StageCallResult(
                text = """
                    Audit output:
                    ```json
                    {
                      "issuesFound": true,
                      "auditNote": "Stripped markdown fences from JSON.",
                      "correctedJsonString": "```json\n{\"title\":\"Clean Recovered\"}\n```"
                    }
                    ```
                """.trimIndent(),
                modelId = ERROR_CHECK_PRIMARY_MODEL_ID
            )
        }

        val pipeline = TriModelPipeline(agentClient = fencedClient)
        val result = pipeline.executeFullPipeline(
            userRequest = "Recover fenced JSON",
            taskContext = "Structured JSON Blueprint",
            expectJson = true,
            runGeminiParaphrase = {
                EngineExecutionResult(
                    value = """{"title":"Draft"}""",
                    engineUsed = EngineUsed.GEMINI_4_NEON,
                    fallbackTriggered = false,
                    fallbackReason = null,
                    latencyMs = 50L
                )
            },
            decodeFinal = { finalText, _, _ -> finalText }
        )

        assertEquals("""{"title":"Clean Recovered"}""", result.value)
        assertTrue(result.trace.issuesFound)
        assertEquals("Stripped markdown fences from JSON.", result.trace.auditNote)
    }
}
