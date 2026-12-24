package com.example.agent

import com.example.BuildConfig
import com.example.ai.NeonAiEngine
import com.example.travel.FlightBookingValidator
import com.example.travel.FlightHttpTransport
import com.example.travel.HttpsFlightTransport
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

sealed interface BackendIntentResult {
    data class Success(
        val plan: AgentIntentPlan,
        val model: String,
        val source: String
    ) : BackendIntentResult

    data object NotConfigured : BackendIntentResult

    data class Failure(val message: String) : BackendIntentResult
}

/**
 * Calls the HTTPS backend `POST /v1/ai/intent` endpoint to classify agent goals using
 * server-side Gemini structured JSON output (keeping `GEMINI_API_KEY` strictly on the backend).
 *
 * Reuses the exact same hardened HTTPS-only transport (no redirects, 1 MB cap,
 * public-host validation) as FlightBookingClient and AiCouncilClient.
 * Never fabricates plans or defaults missing flight airports.
 */
class AgentIntentClient(
    rawBaseUrl: String = BuildConfig.FLIGHT_BACKEND_BASE_URL,
    private val transport: FlightHttpTransport = HttpsFlightTransport,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) {
    val baseUrl: String? = FlightBookingValidator.normalizeBaseUrl(rawBaseUrl)
    val isConfigured: Boolean get() = baseUrl != null

    suspend fun classifyIntent(
        goal: String,
        enabledMemories: List<String>,
        todayIso: String
    ): BackendIntentResult {
        val cleanGoal = goal.trim()
        if (cleanGoal.isEmpty()) {
            return BackendIntentResult.Failure("Goal cannot be empty.")
        }
        val activeBase = baseUrl ?: return BackendIntentResult.NotConfigured

        val payload = JSONObject().apply {
            put("goal", cleanGoal.take(4000))
            put("todayIso", todayIso.trim())
            put("enabledMemories", JSONArray(enabledMemories.take(25).map { it.trim().take(240) }))
        }.toString()

        return withContext(ioDispatcher) {
            runCatching {
                val response = transport.execute(
                    method = "POST",
                    url = "$activeBase/v1/ai/intent",
                    headers = emptyMap(),
                    jsonBody = payload
                )
                if (response.statusCode == 503) {
                    return@withContext BackendIntentResult.NotConfigured
                }
                if (response.statusCode !in 200..299) {
                    val errorMsg = runCatching {
                        JSONObject(response.body).optString("error")
                    }.getOrNull()?.takeIf { it.isNotBlank() }
                        ?: "Backend intent request failed (HTTP ${response.statusCode})."
                    return@withContext BackendIntentResult.Failure(errorMsg)
                }
                val root = JSONObject(response.body)
                val intentObj = root.optJSONObject("intent")
                    ?: return@withContext BackendIntentResult.Failure("Backend intent response missing structured intent object.")
                val plan = NeonAiEngine.parseAgentIntentJson(intentObj.toString())
                BackendIntentResult.Success(
                    plan = plan,
                    model = root.optString("model", "gemini").trim().ifBlank { "gemini" },
                    source = root.optString("source", "backend_gemini").trim().ifBlank { "backend_gemini" }
                )
            }.getOrElse { ex ->
                BackendIntentResult.Failure(
                    ex.localizedMessage ?: "Unable to reach backend intent service."
                )
            }
        }
    }
}
