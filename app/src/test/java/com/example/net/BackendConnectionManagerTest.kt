package com.example.net

import com.example.travel.FlightBookingClient
import com.example.travel.FlightHttpResponse
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class BackendConnectionManagerTest {

    @Test
    fun blocksUnsafeUrlsAndNormalizesValidHttps() {
        val manager = BackendConnectionManager(initialBaseUrl = "")
        assertNotNull(manager.setBaseUrl("http://api.neonai.example"))
        assertNotNull(manager.setBaseUrl("https://localhost:8080"))
        assertNotNull(manager.setBaseUrl("https://192.168.1.5"))
        assertNull(manager.setBaseUrl("https://api.neonai.example/"))
        assertEquals("https://api.neonai.example", manager.currentBaseUrl())
    }

    @Test
    fun dynamicUrlAndSessionTokenPropagateToClients() = runTest {
        var lastUrl = ""
        var lastAuth = ""
        val manager = BackendConnectionManager(
            initialBaseUrl = "",
            transport = { _, url, headers, _ ->
                lastUrl = url
                lastAuth = headers["Authorization"].orEmpty()
                FlightHttpResponse(
                    statusCode = 200,
                    body = """
                        {
                          "ok": true,
                          "service": "neon-ai-backend",
                          "version": "1.0.0",
                          "uptimeSeconds": 42,
                          "vaultState": "unlocked",
                          "flights": { "duffelConfigured": true, "neonPayConfigured": true, "defaultPaymentProvider": "neon_pay", "publicBaseUrlConfigured": true },
                          "aiCouncil": { "grok": true, "claude": false, "chatgpt": true, "meta_ai": false, "gemini": true },
                          "aiIntent": { "configured": true, "model": "gemini-2.5-flash" },
                          "footballData": { "configured": true, "provider": "football-data.org", "competitions": ["PL", "CL"] },
                          "auth": { "clientAuthRequired": true, "perUserSessionsReady": true, "adminAuthConfigured": true },
                          "readiness": { "flightBookingReady": true, "aiCouncilReadyCount": 3, "aiIntentReady": true, "footballDataReady": true }
                        }
                    """.trimIndent()
                )
            },
            ioDispatcher = StandardTestDispatcher(testScheduler)
        )
        val flightsClient = FlightBookingClient(
            baseUrlProvider = { manager.currentBaseUrl() },
            authTokenProvider = { manager.currentAuthToken() }
        )

        assertFalse(flightsClient.isConfigured)
        assertNull(manager.setBaseUrl("https://neon.example.com"))
        manager.setSessionClientToken("tok_123")
        assertTrue(flightsClient.isConfigured)
        assertTrue(manager.hasSessionToken.value)

        val state = manager.checkStatus()
        assertTrue(state is BackendStatusUiState.Connected)
        val snapshot = (state as BackendStatusUiState.Connected).snapshot
        assertEquals("https://neon.example.com/v1/status", lastUrl)
        assertEquals("Bearer tok_123", lastAuth)
        assertTrue(snapshot.flights.neonPayConfigured)
        assertEquals("neon_pay", snapshot.flights.defaultPaymentProvider)
        assertTrue(snapshot.readiness.flightBookingReady)
        assertTrue(snapshot.readiness.footballDataReady)
        assertEquals(3, snapshot.readiness.aiCouncilReadyCount)
        assertEquals(listOf("PL", "CL"), snapshot.football.competitions)
        assertTrue(snapshot.auth.clientAuthRequired)
        assertTrue(snapshot.auth.perUserSessionsReady)
        assertTrue(snapshot.auth.adminAuthConfigured)

        manager.clearConnection()
        assertFalse(flightsClient.isConfigured)
        assertFalse(manager.hasSessionToken.value)
        assertTrue(manager.statusState.value is BackendStatusUiState.NotConfigured)
    }

    @Test
    fun quotaHeadersFor_stripsControlCharactersAndCrlf() {
        val headers = BackendConnectionManager.quotaHeadersFor(
            token = "tok_abc\r\nX-Injected: evil",
            accountId = "acct_123\n\u0000foo",
            requestId = "req_456\rbar"
        )
        assertEquals("Bearer tok_abcX-Injected: evil", headers["Authorization"])
        assertEquals("acct_123foo", headers["X-Neon-Account-Id"])
        assertEquals("req_456bar", headers["X-Neon-Request-Id"])
    }

    @Test
    fun parsesSixProviderAiRouterAndTracksPinnedSelection() = runTest {
        val manager = BackendConnectionManager(
            initialBaseUrl = "https://neon.example.com",
            transport = { _, _, _, _ ->
                FlightHttpResponse(
                    statusCode = 200,
                    body = """
                        {
                          "ok": true,
                          "service": "neon-ai-backend",
                          "version": "1.0.0",
                          "uptimeSeconds": 10,
                          "vaultState": "unlocked",
                          "aiCouncil": { "grok": false, "claude": false, "chatgpt": false, "meta_ai": true, "groq": true, "gemini": true },
                          "aiProviders": {
                            "configuredCount": 3,
                            "totalProviders": 6,
                            "fallbackEnabled": true,
                            "priorityOrder": ["gemini", "openai", "grok", "meta_ai", "groq", "claude"],
                            "providers": [
                              { "id": "gemini", "name": "Gemini", "developer": "Google", "configured": true, "enabled": true, "defaultModel": "gemini-3.5-flash-lite", "circuitState": "closed" },
                              { "id": "openai", "name": "ChatGPT (OpenAI)", "developer": "OpenAI", "configured": false, "enabled": true, "defaultModel": "gpt-4o-mini", "circuitState": "closed" },
                              { "id": "grok", "name": "Grok", "developer": "xAI", "configured": false, "enabled": true, "defaultModel": "grok-3-mini", "circuitState": "closed" },
                              { "id": "meta_ai", "name": "Meta Model API (Muse)", "developer": "Meta", "configured": true, "enabled": true, "defaultModel": "muse-spark-1.3", "circuitState": "closed" },
                              { "id": "groq", "name": "Groq", "developer": "Groq", "configured": true, "enabled": true, "defaultModel": "llama-3.3-70b-versatile", "circuitState": "open" },
                              { "id": "claude", "name": "Claude", "developer": "Anthropic", "configured": false, "enabled": true, "defaultModel": "claude-sonnet-4-20250514", "circuitState": "closed" }
                            ]
                          }
                        }
                    """.trimIndent()
                )
            },
            ioDispatcher = StandardTestDispatcher(testScheduler)
        )

        val state = manager.checkStatus()
        assertTrue(state is BackendStatusUiState.Connected)
        val snap = (state as BackendStatusUiState.Connected).snapshot
        assertEquals(true, snap.aiCouncil["groq"])
        assertEquals(3, snap.aiRouter.configuredCount)
        assertEquals(6, snap.aiRouter.totalProviders)
        assertEquals(6, snap.aiRouter.providers.size)
        assertEquals("muse-spark-1.3", snap.aiRouter.providers.first { it.id == "meta_ai" }.defaultModel)
        assertEquals("open", snap.aiRouter.providers.first { it.id == "groq" }.circuitState)

        manager.setSelectedAiProvider("meta_ai", "muse-spark-1.3")
        assertEquals("meta_ai", manager.currentAiProvider())
        assertEquals("muse-spark-1.3", manager.currentAiModel())

        manager.setSelectedAiProvider("auto")
        assertNull(manager.currentAiProvider())
        assertNull(manager.currentAiModel())
    }
}
