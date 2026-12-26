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

data class BackendIntentRouting(
    val status: String,
    val missingFields: List<String> = emptyList(),
    val requiresApproval: Boolean = false,
    val nextAction: String = "AI_BRIEF"
)

sealed interface BackendIntentResult {
    data class Success(
        val plan: AgentIntentPlan,
        val model: String,
        val source: String,
        val routing: BackendIntentRouting? = null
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
 * Never fabricates plans or defaults missing flight airports or departure dates.
 */
class AgentIntentClient(
    private val baseUrlProvider: () -> String?,
    private val authTokenProvider: () -> String? = { null },
    private val accountIdProvider: () -> String? = { null },
    private val transport: FlightHttpTransport = HttpsFlightTransport,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) {
    constructor(
        rawBaseUrl: String = BuildConfig.FLIGHT_BACKEND_BASE_URL,
        transport: FlightHttpTransport = HttpsFlightTransport,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO
    ) : this(
        baseUrlProvider = { FlightBookingValidator.normalizeBaseUrl(rawBaseUrl) },
        authTokenProvider = { null },
        accountIdProvider = { null },
        transport = transport,
        ioDispatcher = ioDispatcher
    )

    val baseUrl: String? get() = baseUrlProvider()?.let { FlightBookingValidator.normalizeBaseUrl(it) }
    val isConfigured: Boolean get() = baseUrl != null

    suspend fun classifyIntent(
        goal: String,
        enabledMemories: List<String>,
        todayIso: String,
        requestId: String? = null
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
                    headers = com.example.net.BackendConnectionManager.quotaHeadersFor(
                        token = authTokenProvider(),
                        accountId = accountIdProvider(),
                        requestId = requestId
                    ),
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
                val routingObj = root.optJSONObject("routing")
                val routing = routingObj?.let { r ->
                    val fieldsArray = r.optJSONArray("missingFields")
                    val missingFields = buildList {
                        if (fieldsArray != null) {
                            for (i in 0 until fieldsArray.length()) {
                                val f = fieldsArray.optString(i).trim()
                                if (f.isNotEmpty()) add(f)
                            }
                        }
                    }
                    BackendIntentRouting(
                        status = r.optString("status", "READY").trim().ifBlank { "READY" },
                        missingFields = missingFields,
                        requiresApproval = r.optBoolean("requiresApproval", false),
                        nextAction = r.optString("nextAction", "AI_BRIEF").trim().ifBlank { "AI_BRIEF" }
                    )
                }
                BackendIntentResult.Success(
                    plan = plan,
                    model = root.optString("model", "gemini").trim().ifBlank { "gemini" },
                    source = root.optString("source", "backend_gemini").trim().ifBlank { "backend_gemini" },
                    routing = routing
                )
            }.getOrElse { ex ->
                BackendIntentResult.Failure(
                    ex.localizedMessage ?: "Unable to reach backend intent service."
                )
            }
        }
    }
}
