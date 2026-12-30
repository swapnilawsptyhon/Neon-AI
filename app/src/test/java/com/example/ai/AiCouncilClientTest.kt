package com.example.ai

import com.example.travel.FlightHttpResponse
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AiCouncilClientTest {

    @Test
    fun unconfiguredBackendReturnsHonestNotConfiguredState() = runTest {
        val client = AiCouncilClient(rawBaseUrl = "", ioDispatcher = StandardTestDispatcher(testScheduler))
        val result = client.askAllPlatforms("Best nonstop flights SFO to Tokyo")
        assertTrue(result is AiCouncilUiState.NotConfigured)
    }

    @Test
    fun parsesAllFiveDedicatedSectionsAndConsensusSynthesis() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        var capturedUrl = ""
        var capturedBody = ""
        val client = AiCouncilClient(
            rawBaseUrl = "https://api.neonai.example",
            transport = { _, url, _, body ->
                capturedUrl = url
                capturedBody = body.orEmpty()
                FlightHttpResponse(
                    statusCode = 200,
                    body = """
                        {
                          "prompt": "Compare EV batteries",
                          "completedCount": 4,
                          "totalRequested": 5,
                          "synthesis": {
                            "status": "ok",
                            "provider": "gemini",
                            "providerName": "Gemini",
                            "model": "gemini-2.5-flash",
                            "summary": "All 4 AIs agree LFP lasts longer while NMC has higher density.",
                            "sourcesCount": 4
                          },
                          "responses": [
                            {"platform":"grok","name":"Grok","developer":"xAI","officialUrl":"https://grok.com/","strengths":"Live X","status":"ok","latencyMs":410,"reply":"Latest trend: LFP dominates."},
                            {"platform":"claude","name":"Claude","developer":"Anthropic","officialUrl":"https://claude.ai/","strengths":"Analysis","status":"ok","latencyMs":520,"reply":"NMC has higher cold-weather performance."},
                            {"platform":"chatgpt","name":"ChatGPT","developer":"OpenAI","officialUrl":"https://chatgpt.com/","strengths":"Tasks","status":"ok","latencyMs":480,"reply":"Pick LFP for daily commuting."},
                            {"platform":"meta_ai","name":"Meta AI","developer":"Meta","officialUrl":"https://www.meta.ai/","strengths":"Multimodal","status":"not_configured","error":"Key needed"},
                            {"platform":"gemini","name":"Gemini","developer":"Google","officialUrl":"https://gemini.google.com/","strengths":"Research","status":"ok","latencyMs":390,"reply":"Check warranty cycles and charging curve."}
                          ]
                        }
                    """.trimIndent()
                )
            },
            ioDispatcher = dispatcher
        )

        val state = client.askAllPlatforms("Compare EV batteries")
        assertTrue(state is AiCouncilUiState.Completed)
        val result = (state as AiCouncilUiState.Completed).result
        assertEquals("https://api.neonai.example/v1/ai/council", capturedUrl)
        assertTrue(capturedBody.contains("\"synthesize\":true"))
        assertEquals(5, result.responses.size)
        assertEquals(4, result.completedCount)
        assertEquals(AiCouncilEntryStatus.NOT_CONFIGURED, result.responses[3].status)
        assertNotNull(result.synthesis)
        assertEquals(4, result.synthesis?.sourcesCount)
        assertTrue(result.synthesis?.summary?.contains("LFP") == true)
    }

    @Test
    fun httpErrorReturnsErrorStateWithoutFakingReplies() = runTest {
        val client = AiCouncilClient(
            rawBaseUrl = "https://api.neonai.example",
            transport = { _, _, _, _ -> FlightHttpResponse(503, """{"error":"Council overloaded"}""") },
            ioDispatcher = StandardTestDispatcher(testScheduler)
        )
        val state = client.askAllPlatforms("Quantum computing basics")
        assertTrue(state is AiCouncilUiState.Error)
        assertEquals("Council overloaded", (state as AiCouncilUiState.Error).message)
    }

    @Test
    fun distinguishesFreePlanExhaustionFromUpstreamRateLimitOn429() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        var body = """
            {
              "code": "FREE_QUOTA_EXCEEDED",
              "error": "Free Plan daily limit of 20 tasks reached.",
              "quota": {"tier":"FREE","dailyLimit":20,"used":20,"remaining":0,"dayKeyUtc":"2026-12-30","resetAtIso":"2026-12-31T00:00:00.000Z"}
            }
        """.trimIndent()
        val client = AiCouncilClient(
            rawBaseUrl = "https://api.neonai.example",
            transport = { _, _, _, _ -> FlightHttpResponse(429, body) },
            ioDispatcher = dispatcher
        )

        val exhaustedState = client.askAllPlatforms("Test quota") as AiCouncilUiState.Error
        assertTrue(exhaustedState.isQuotaExceeded)
        assertEquals(20, exhaustedState.quota?.usedToday)
        assertEquals(0, exhaustedState.quota?.remainingToday)

        body = """
            {
              "code": "UPSTREAM_RATE_LIMIT",
              "error": "Upstream provider throttled requests.",
              "quota": {"tier":"FREE","dailyLimit":20,"used":4,"remaining":16,"dayKeyUtc":"2026-12-30","resetAtIso":"2026-12-31T00:00:00.000Z"}
            }
        """.trimIndent()
        val rateLimitedState = client.askAllPlatforms("Test rate limit") as AiCouncilUiState.Error
        assertEquals(false, rateLimitedState.isQuotaExceeded)
        assertEquals(4, rateLimitedState.quota?.usedToday)
        assertEquals(16, rateLimitedState.quota?.remainingToday)
    }
}
