package com.example.ai

import com.example.quota.NeonQuotaDelegate
import com.example.quota.QuotaBackendClient
import com.example.quota.QuotaRemoteOutcome
import com.example.quota.RemoteQuotaSnapshot
import com.example.travel.FlightHttpResponse
import com.example.travel.FlightHttpTransport
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class NeonBackendAiClientTest {

    private val testDispatcher = StandardTestDispatcher()

    @Test
    fun `generateReply sends bearer token and parses reply and quota`() = runTest(testDispatcher) {
        var capturedUrl = ""
        var capturedAuth = ""
        var capturedReqId = ""
        val transport = object : FlightHttpTransport {
            override fun execute(
                method: String,
                url: String,
                headers: Map<String, String>,
                jsonBody: String?
            ): FlightHttpResponse {
                capturedUrl = url
                capturedAuth = headers["Authorization"].orEmpty()
                capturedReqId = headers["X-Neon-Request-Id"].orEmpty()
                return FlightHttpResponse(
                    statusCode = 200,
                    body = """
                        {
                          "ok": true,
                          "model": "gemini-2.5-flash",
                          "text": "Server verified response",
                          "quota": {
                            "tier": "FREE",
                            "dailyLimit": 20,
                            "used": 3,
                            "remaining": 17,
                            "dayKeyUtc": "2026-12-28",
                            "resetAtIso": "2026-12-29T00:00:00.000Z"
                          }
                        }
                    """.trimIndent()
                )
            }
        }
        val client = NeonBackendAiClient(
            baseUrlProvider = { "https://api.neonai.example" },
            authTokenProvider = { "nt1.test.token" },
            transport = transport,
            ioDispatcher = testDispatcher
        )

        val res = client.generateReply(
            prompt = "Hello",
            systemInstruction = "Be concise",
            history = listOf(BackendChatHistoryTurn("user", "Prior")),
            module = "chat",
            requestId = "req_proxy_1"
        )
        assertTrue(res is BackendChatResult.Success)
        val ok = res as BackendChatResult.Success
        assertEquals("https://api.neonai.example/v1/ai/chat", capturedUrl)
        assertEquals("Bearer nt1.test.token", capturedAuth)
        assertEquals("req_proxy_1", capturedReqId)
        assertEquals("Server verified response", ok.text)
        assertEquals(3, ok.quota?.usedToday)
        assertEquals(17, ok.quota?.remainingToday)
    }

    @Test
    fun `generateReply maps 429 401 and unconfigured 503 strictly without bypass`() = runTest(testDispatcher) {
        var nextStatus = 429
        var nextBody = """{"error":"Daily limit reached"}"""
        val transport = object : FlightHttpTransport {
            override fun execute(
                method: String,
                url: String,
                headers: Map<String, String>,
                jsonBody: String?
            ) = FlightHttpResponse(nextStatus, nextBody)
        }
        val client = NeonBackendAiClient(
            baseUrlProvider = { "https://api.neonai.example" },
            authTokenProvider = { "nt1.test.token" },
            transport = transport,
            ioDispatcher = testDispatcher
        )

        assertTrue(client.generateReply("Hi", "", emptyList(), "chat", "r1") is BackendChatResult.QuotaExceeded)

        nextStatus = 429
        nextBody = """{"code":"UPSTREAM_RATE_LIMIT","error":"AI rate limit reached.","quota":{"tier":"FREE","dailyLimit":20,"used":4,"remaining":16,"dayKeyUtc":"2026-12-28","resetAtIso":"2026-12-29T00:00:00.000Z"}}"""
        val upstreamRateLimit = client.generateReply("Hi", "", emptyList(), "chat", "r1b")
        assertTrue(upstreamRateLimit is BackendChatResult.Failure)

        nextStatus = 429
        nextBody = """{"code":"RATE_LIMITED","error":"Too many requests.","quota":{"tier":"FREE","dailyLimit":20,"used":4,"remaining":16,"dayKeyUtc":"2026-12-28","resetAtIso":"2026-12-29T00:00:00.000Z"}}"""
        val serverRateLimit = client.generateReply("Hi", "", emptyList(), "chat", "r1c")
        assertTrue(serverRateLimit is BackendChatResult.Failure)

        nextStatus = 401
        nextBody = """{"error":"Token revoked"}"""
        assertTrue(client.generateReply("Hi", "", emptyList(), "chat", "r2") is BackendChatResult.AuthRejected)

        nextStatus = 503
        nextBody = """{"error":"GEMINI_API_KEY is not configured on the backend server."}"""
        assertTrue(client.generateReply("Hi", "", emptyList(), "chat", "r3") is BackendChatResult.NotConfigured)
    }

    @Test
    fun `releaseRequest does not locally decrement when remote release fails`() = runTest {
        val snap = RemoteQuotaSnapshot(
            tier = com.example.model.NeonMembershipTier.FREE,
            dailyLimit = 20,
            usedToday = 5,
            remainingToday = 15,
            dayKeyUtc = "2026-12-28",
            resetAtIso = "2026-12-29T00:00:00.000Z"
        )
        val fakeBackend = object : QuotaBackendClient {
            override val isConfigured: Boolean = true
            override suspend fun fetchStatus(accountId: String) = QuotaRemoteOutcome.Success(snap)
            override suspend fun consume(accountId: String, module: String, requestId: String) =
                QuotaRemoteOutcome.Success(snap)
            override suspend fun release(accountId: String, requestId: String) =
                QuotaRemoteOutcome.TransientError("Completed requests cannot be refunded.")
        }
        val fixedUtcClockMs = 1_798_416_000_000L // 2026-12-28T00:00:00Z
        val delegate = NeonQuotaDelegate(
            backendClient = fakeBackend,
            clockMsProvider = { fixedUtcClockMs }
        )
        val auth = delegate.authorizeRequest("chat", "req_committed")
        assertTrue(auth.allowed)
        assertEquals(5, auth.state.usedToday)

        val afterFailedRelease = delegate.releaseRequest("req_committed")
        assertEquals(5, afterFailedRelease.usedToday)
        assertTrue(afterFailedRelease.enforcedByServer)
    }

    @Test
    fun `generateReply serializes attachment and responseMimeType`() = runTest(testDispatcher) {
        var capturedBody = ""
        val transport = object : FlightHttpTransport {
            override fun execute(
                method: String,
                url: String,
                headers: Map<String, String>,
                jsonBody: String?
            ): FlightHttpResponse {
                capturedBody = jsonBody.orEmpty()
                return FlightHttpResponse(
                    statusCode = 200,
                    body = """{"ok":true,"model":"gemini-2.5-flash","text":"{\"ok\":true}"}"""
                )
            }
        }
        val client = NeonBackendAiClient(
            baseUrlProvider = { "https://api.neonai.example" },
            authTokenProvider = { "nt1.test.token" },
            transport = transport,
            ioDispatcher = testDispatcher
        )

        val res = client.generateReply(
            prompt = "Analyze image",
            systemInstruction = "Return JSON",
            history = emptyList(),
            module = "chat",
            requestId = "req_att_1",
            attachment = BackendChatAttachment(mimeType = "image/png", dataBase64 = "iVBORw0KGgo="),
            responseMimeType = "application/json"
        )
        assertTrue(res is BackendChatResult.Success)
        val parsed = org.json.JSONObject(capturedBody)
        val att = parsed.getJSONObject("attachment")
        assertEquals("image/png", att.getString("mimeType"))
        assertEquals("iVBORw0KGgo=", att.getString("dataBase64"))
        assertEquals("application/json", parsed.getString("responseMimeType"))
    }

    @Test
    fun `generateReply sends manual provider pin and parses fallback metadata`() = runTest(testDispatcher) {
        var capturedBody = ""
        val transport = object : FlightHttpTransport {
            override fun execute(
                method: String,
                url: String,
                headers: Map<String, String>,
                jsonBody: String?
            ): FlightHttpResponse {
                capturedBody = jsonBody.orEmpty()
                return FlightHttpResponse(
                    statusCode = 200,
                    body = """
                        {
                          "ok": true,
                          "provider": "claude",
                          "providerName": "Claude",
                          "model": "claude-sonnet-4-20250514",
                          "fallbackUsed": true,
                          "fallbackReason": "Meta Model API (Muse): PROVIDER_TIMEOUT",
                          "text": "Recovered via Claude"
                        }
                    """.trimIndent()
                )
            }
        }
        val client = NeonBackendAiClient(
            baseUrlProvider = { "https://api.neonai.example" },
            authTokenProvider = { "nt1.test.token" },
            transport = transport,
            ioDispatcher = testDispatcher
        )

        val res = client.generateReply(
            prompt = "Test pin",
            systemInstruction = "Sys",
            history = emptyList(),
            module = "chat",
            requestId = "req_pin_1",
            provider = "meta_ai",
            model = "muse-spark-1.3"
        )
        assertTrue(res is BackendChatResult.Success)
        val ok = res as BackendChatResult.Success
        assertEquals("claude", ok.provider)
        assertEquals("Claude", ok.providerName)
        assertEquals("claude-sonnet-4-20250514", ok.model)
        assertTrue(ok.fallbackUsed)
        assertEquals("Meta Model API (Muse): PROVIDER_TIMEOUT", ok.fallbackReason)

        val parsed = org.json.JSONObject(capturedBody)
        assertEquals("meta_ai", parsed.getString("provider"))
        assertEquals("manual", parsed.getString("routingMode"))
        assertEquals("muse-spark-1.3", parsed.getString("model"))
    }
}
