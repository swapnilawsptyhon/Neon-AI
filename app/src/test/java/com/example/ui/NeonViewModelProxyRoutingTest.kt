package com.example.ui

import android.os.Looper
import com.example.ai.NeonAiEngine
import com.example.ai.NeonBackendAiClient
import com.example.model.LabUiState
import com.example.model.NeonShopperState
import com.example.net.BackendConnectionManager
import com.example.travel.FlightHttpResponse
import com.example.travel.FlightHttpTransport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class NeonViewModelProxyRoutingTest {

    @Test
    fun `generateBlueprint and askNeonShopper route through backendAiClient and fail closed without bypassing`() {
        var nextStatus = 200
        var nextBody = """
            {
              "ok": true,
              "model": "gemini-2.5-flash",
              "text": "{\"title\":\"Proxy Blueprint\",\"category\":\"Architecture\",\"complexity\":\"Balanced\",\"summary\":\"Served via backend proxy.\",\"highlights\":[\"Zero bypass\"],\"actionSteps\":[\"Verify\"]}",
              "quota": {
                "tier": "FREE",
                "dailyLimit": 20,
                "used": 1,
                "remaining": 19,
                "dayKeyUtc": "2026-12-30",
                "resetAtIso": "2026-12-31T00:00:00.000Z"
              }
            }
        """.trimIndent()
        val capturedModules = mutableListOf<String>()
        val transport = object : FlightHttpTransport {
            override fun execute(
                method: String,
                url: String,
                headers: Map<String, String>,
                jsonBody: String?
            ): FlightHttpResponse {
                val parsed = runCatching { org.json.JSONObject(jsonBody.orEmpty()) }.getOrNull()
                capturedModules += parsed?.optString("module").orEmpty()
                return FlightHttpResponse(nextStatus, nextBody)
            }
        }
        val manager = BackendConnectionManager(initialBaseUrl = "https://api.neonai.example").apply {
            setSessionClientToken("nt1.proxy.test.token")
        }
        val backendClient = NeonBackendAiClient(
            baseUrlProvider = { manager.currentBaseUrl() },
            authTokenProvider = { manager.currentAuthToken() },
            transport = transport
        )
        val vm = NeonViewModel(
            engine = NeonAiEngine(logWarn = { _, _ -> }),
            backendConnectionManager = manager,
            backendAiClient = backendClient
        )

        // 1. generateBlueprint routes through backend module="coding" and parses Success
        vm.generateBlueprint("Edge cache design")
        shadowOf(Looper.getMainLooper()).idle()
        val deadlineMs = System.currentTimeMillis() + 3_000L
        while (vm.labUiState.value is LabUiState.Loading && System.currentTimeMillis() < deadlineMs) {
            Thread.sleep(20L)
            shadowOf(Looper.getMainLooper()).idle()
        }
        assertTrue(vm.labUiState.value is LabUiState.Success)
        val bp = (vm.labUiState.value as LabUiState.Success).blueprint
        assertEquals("Proxy Blueprint", bp.title)
        assertEquals(1, vm.quotaState.value.usedToday)

        // 2. askNeonShopper routes through backend module="shopper" and fails closed on 401 AuthRejected
        nextStatus = 401
        nextBody = """{"error":"Session expired"}"""
        vm.askNeonShopper("Best plan for coding")
        shadowOf(Looper.getMainLooper()).idle()
        val errDeadline = System.currentTimeMillis() + 3_000L
        while (vm.shopperState.value is NeonShopperState.Loading && System.currentTimeMillis() < errDeadline) {
            Thread.sleep(20L)
            shadowOf(Looper.getMainLooper()).idle()
        }
        assertTrue(vm.shopperState.value is NeonShopperState.Error)
        assertTrue((vm.shopperState.value as NeonShopperState.Error).message.contains("Session expired"))
        assertTrue(capturedModules.containsAll(listOf("coding", "shopper")))
    }
}
