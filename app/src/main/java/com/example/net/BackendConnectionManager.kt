package com.example.net

import com.example.BuildConfig
import com.example.travel.FlightBookingValidator
import com.example.travel.FlightHttpTransport
import com.example.travel.HttpsFlightTransport
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject

data class BackendFlightsStatus(
    val duffelConfigured: Boolean = false,
    val defaultPaymentProvider: String = "neon_pay",
    val thirdPartyPaymentsEnabled: Boolean = false,
    val neonPayConfigured: Boolean = true,
    val googlePlayConfigured: Boolean = false,
    val googlePlayRtdnConfigured: Boolean = false,
    val googlePlayProductPro: String = "neon_pro_monthly",
    val googlePlayProductUltra: String = "neon_ultra_monthly",
    val paypalConfigured: Boolean = false,
    val paypalWebhookConfigured: Boolean = false,
    val duffelWebhookConfigured: Boolean = false,
    val publicBaseUrlConfigured: Boolean = false,
    val persistentStoreEnabled: Boolean = false,
    val clientAuthEnabled: Boolean = false
)

data class BackendFootballStatus(
    val configured: Boolean = false,
    val provider: String = "football-data.org",
    val competitions: List<String> = emptyList()
)

data class BackendReadiness(
    val flightBookingReady: Boolean = false,
    val aiCouncilReadyCount: Int = 0,
    val aiIntentReady: Boolean = false,
    val footballDataReady: Boolean = false,
    val freePlanQuotaReady: Boolean = true
)

data class BackendAuthStatus(
    val clientAuthRequired: Boolean = false,
    val perUserSessionsReady: Boolean = false,
    val adminAuthConfigured: Boolean = false
)

data class BackendAiProviderInfo(
    val id: String,
    val name: String,
    val developer: String,
    val configured: Boolean,
    val enabled: Boolean = true,
    val defaultModel: String = "",
    val circuitState: String = "closed"
)

data class BackendAiRouterStatus(
    val configuredCount: Int = 0,
    val totalProviders: Int = 6,
    val fallbackEnabled: Boolean = true,
    val priorityOrder: List<String> = emptyList(),
    val providers: List<BackendAiProviderInfo> = emptyList()
)

data class BackendStatusSnapshot(
    val ok: Boolean,
    val service: String,
    val version: String,
    val uptimeSeconds: Long,
    val vaultState: String,
    val latencyMs: Long,
    val baseUrl: String,
    val flights: BackendFlightsStatus,
    val aiCouncil: Map<String, Boolean>,
    val aiIntentConfigured: Boolean,
    val aiIntentModel: String,
    val football: BackendFootballStatus,
    val readiness: BackendReadiness,
    val auth: BackendAuthStatus = BackendAuthStatus(),
    val aiRouter: BackendAiRouterStatus = BackendAiRouterStatus()
)

sealed interface BackendStatusUiState {
    data object NotConfigured : BackendStatusUiState
    data class Checking(val baseUrl: String) : BackendStatusUiState
    data class Connected(val snapshot: BackendStatusSnapshot) : BackendStatusUiState
    data class Error(val baseUrl: String, val message: String, val statusCode: Int? = null) : BackendStatusUiState
}

/**
 * Runtime HTTPS backend connection hub shared by Flights, AI Council, Backend Intent,
 * and Live Football Data clients.
 *
 * Security boundary:
 * - Only validated public `https://` base URLs are accepted (blocks `http://`, localhost,
 *   private IPs, and embedded credentials).
 * - Optional client Bearer tokens live strictly in process memory and are NEVER persisted
 *   to SharedPreferences or disk.
 */
class BackendConnectionManager(
    initialBaseUrl: String = BuildConfig.FLIGHT_BACKEND_BASE_URL,
    private val transport: FlightHttpTransport = HttpsFlightTransport,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) {
    private val _baseUrl = MutableStateFlow(FlightBookingValidator.normalizeBaseUrl(initialBaseUrl))
    val baseUrl: StateFlow<String?> = _baseUrl.asStateFlow()

    @Volatile
    private var sessionClientToken: String? = null

    private val _hasSessionToken = MutableStateFlow(false)
    val hasSessionToken: StateFlow<Boolean> = _hasSessionToken.asStateFlow()

    private val _selectedAiProvider = MutableStateFlow<String?>(null)
    val selectedAiProvider: StateFlow<String?> = _selectedAiProvider.asStateFlow()

    private val _selectedAiModel = MutableStateFlow<String?>(null)
    val selectedAiModel: StateFlow<String?> = _selectedAiModel.asStateFlow()

    private val _statusState = MutableStateFlow<BackendStatusUiState>(
        if (_baseUrl.value == null) BackendStatusUiState.NotConfigured
        else BackendStatusUiState.Checking(_baseUrl.value.orEmpty())
    )
    val statusState: StateFlow<BackendStatusUiState> = _statusState.asStateFlow()

    val isConfigured: Boolean get() = _baseUrl.value != null

    fun currentBaseUrl(): String? = _baseUrl.value

    fun currentAuthToken(): String? = sessionClientToken

    fun currentAiProvider(): String? = _selectedAiProvider.value

    fun currentAiModel(): String? = _selectedAiModel.value

    fun setSelectedAiProvider(providerId: String?, modelId: String? = null) {
        val cleanProvider = providerId?.trim()?.lowercase()?.takeIf { it.isNotEmpty() && it != "auto" }
        _selectedAiProvider.value = cleanProvider
        _selectedAiModel.value = modelId?.trim()?.takeIf { it.isNotEmpty() && cleanProvider != null }
    }

    fun setBaseUrl(rawUrl: String): String? {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) {
            _baseUrl.value = null
            _statusState.value = BackendStatusUiState.NotConfigured
            return null
        }
        val normalized = FlightBookingValidator.normalizeBaseUrl(trimmed)
            ?: return "Enter a valid public https:// backend URL (localhost, private IPs, and http:// are blocked)."
        _baseUrl.value = normalized
        return null
    }

    fun setSessionClientToken(rawToken: String?) {
        val clean = rawToken?.trim()?.takeIf { it.isNotEmpty() && !it.contains('\n') && !it.contains('\r') }
        sessionClientToken = clean
        _hasSessionToken.value = clean != null
    }

    fun clearConnection() {
        _baseUrl.value = null
        sessionClientToken = null
        _hasSessionToken.value = false
        _statusState.value = BackendStatusUiState.NotConfigured
    }

    suspend fun checkStatus(): BackendStatusUiState {
        val activeBase = _baseUrl.value
        if (activeBase == null) {
            return BackendStatusUiState.NotConfigured.also { _statusState.value = it }
        }
        _statusState.value = BackendStatusUiState.Checking(activeBase)
        val headers = authHeadersFor(sessionClientToken)
        val startNs = System.nanoTime()

        val result = withContext(ioDispatcher) {
            runCatching {
                val response = transport.execute(
                    method = "GET",
                    url = "$activeBase/v1/status",
                    headers = headers,
                    jsonBody = null
                )
                val latencyMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(0L)
                if (response.statusCode !in 200..299) {
                    val errMsg = runCatching {
                        JSONObject(response.body).optString("error")
                    }.getOrNull()?.takeIf { it.isNotBlank() }
                        ?: "Health check failed (HTTP ${response.statusCode})."
                    return@withContext BackendStatusUiState.Error(
                        baseUrl = activeBase,
                        message = errMsg,
                        statusCode = response.statusCode
                    )
                }
                val snapshot = parseStatusSnapshot(activeBase, response.body, latencyMs)
                    ?: return@withContext BackendStatusUiState.Error(
                        baseUrl = activeBase,
                        message = "Server did not return a valid Neon AI status payload."
                    )
                BackendStatusUiState.Connected(snapshot)
            }.getOrElse { ex ->
                BackendStatusUiState.Error(
                    baseUrl = activeBase,
                    message = ex.localizedMessage ?: "Unable to reach backend server."
                )
            }
        }
        _statusState.value = result
        return result
    }

    companion object {
        private fun sanitizeHeaderValue(raw: String?, maxLen: Int): String {
            if (raw.isNullOrEmpty()) return ""
            return buildString(raw.length.coerceAtMost(maxLen)) {
                for (ch in raw.trim()) {
                    if (ch >= ' ' && ch != '\u007F') {
                        append(ch)
                        if (length >= maxLen) break
                    }
                }
            }
        }

        fun authHeadersFor(token: String?): Map<String, String> {
            val clean = sanitizeHeaderValue(token, 4096)
            return if (clean.isNotEmpty()) mapOf("Authorization" to "Bearer $clean") else emptyMap()
        }

        fun quotaHeadersFor(
            token: String?,
            accountId: String?,
            requestId: String? = null
        ): Map<String, String> {
            val headers = linkedMapOf<String, String>()
            val cleanToken = sanitizeHeaderValue(token, 4096)
            if (cleanToken.isNotEmpty()) {
                headers["Authorization"] = "Bearer $cleanToken"
            }
            val cleanAccount = sanitizeHeaderValue(accountId, 128)
            if (cleanAccount.isNotEmpty()) {
                headers["X-Neon-Account-Id"] = cleanAccount
            }
            val cleanRequest = sanitizeHeaderValue(requestId, 128)
            if (cleanRequest.isNotEmpty()) {
                headers["X-Neon-Request-Id"] = cleanRequest
            }
            return headers
        }

        internal fun parseStatusSnapshot(
            baseUrl: String,
            rawJson: String,
            latencyMs: Long
        ): BackendStatusSnapshot? = runCatching {
            val root = JSONObject(rawJson)
            if (!root.has("ok")) return null
            val flightsObj = root.optJSONObject("flights") ?: JSONObject()
            val councilObj = root.optJSONObject("aiCouncil") ?: JSONObject()
            val intentObj = root.optJSONObject("aiIntent") ?: JSONObject()
            val footballObj = root.optJSONObject("footballData") ?: JSONObject()
            val readinessObj = root.optJSONObject("readiness") ?: JSONObject()

            val councilMap = linkedMapOf<String, Boolean>()
            for (key in listOf("grok", "claude", "chatgpt", "meta_ai", "groq", "gemini")) {
                councilMap[key] = councilObj.optBoolean(key, false)
            }

            val aiProvidersObj = root.optJSONObject("aiProviders")
            val providerInfos = buildList {
                val arr = aiProvidersObj?.optJSONArray("providers")
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val p = arr.optJSONObject(i) ?: continue
                        val id = p.optString("id").trim()
                        if (id.isEmpty()) continue
                        add(
                            BackendAiProviderInfo(
                                id = id,
                                name = p.optString("name", id).trim(),
                                developer = p.optString("developer", "").trim(),
                                configured = p.optBoolean("configured", false),
                                enabled = p.optBoolean("enabled", true),
                                defaultModel = p.optString("defaultModel", "").trim(),
                                circuitState = p.optString("circuitState", "closed").trim()
                            )
                        )
                    }
                }
            }
            val priorityList = buildList {
                val pArr = aiProvidersObj?.optJSONArray("priorityOrder")
                if (pArr != null) {
                    for (i in 0 until pArr.length()) {
                        val id = pArr.optString(i).trim()
                        if (id.isNotEmpty()) add(id)
                    }
                }
            }
            val configuredRouterCount = aiProvidersObj?.optInt(
                "configuredCount",
                providerInfos.count { it.configured }
            ) ?: councilMap.values.count { it }
            val aiRouterStatus = BackendAiRouterStatus(
                configuredCount = configuredRouterCount,
                totalProviders = aiProvidersObj?.optInt("totalProviders", 6)?.coerceAtLeast(1) ?: 6,
                fallbackEnabled = aiProvidersObj?.optBoolean("fallbackEnabled", true) ?: true,
                priorityOrder = priorityList,
                providers = providerInfos
            )

            val compArray = footballObj.optJSONArray("competitions")
            val competitions = buildList {
                if (compArray != null) {
                    for (i in 0 until compArray.length()) {
                        val code = compArray.optString(i).trim().uppercase()
                        if (code.isNotEmpty()) add(code)
                    }
                }
            }

            val flights = BackendFlightsStatus(
                duffelConfigured = flightsObj.optBoolean("duffelConfigured", false),
                defaultPaymentProvider = flightsObj.optString("defaultPaymentProvider", "neon_pay").ifBlank { "neon_pay" },
                thirdPartyPaymentsEnabled = flightsObj.optBoolean("thirdPartyPaymentsEnabled", false),
                neonPayConfigured = flightsObj.optBoolean("neonPayConfigured", true),
                googlePlayConfigured = flightsObj.optBoolean("googlePlayConfigured", false),
                googlePlayRtdnConfigured = flightsObj.optBoolean("googlePlayRtdnConfigured", false),
                googlePlayProductPro = flightsObj.optString("googlePlayProductPro", "neon_pro_monthly").ifBlank { "neon_pro_monthly" },
                googlePlayProductUltra = flightsObj.optString("googlePlayProductUltra", "neon_ultra_monthly").ifBlank { "neon_ultra_monthly" },
                paypalConfigured = flightsObj.optBoolean("paypalConfigured", false),
                paypalWebhookConfigured = flightsObj.optBoolean("paypalWebhookConfigured", false),
                duffelWebhookConfigured = flightsObj.optBoolean("duffelWebhookConfigured", false),
                publicBaseUrlConfigured = flightsObj.optBoolean("publicBaseUrlConfigured", false),
                persistentStoreEnabled = flightsObj.optBoolean("persistentStoreEnabled", false),
                clientAuthEnabled = flightsObj.optBoolean("clientAuthEnabled", false)
            )
            val aiIntentConfigured = intentObj.optBoolean("configured", false)
            val footballConfigured = footballObj.optBoolean("configured", false)

            val readiness = BackendReadiness(
                flightBookingReady = readinessObj.optBoolean(
                    "flightBookingReady",
                    flights.thirdPartyPaymentsEnabled &&
                        flights.duffelConfigured &&
                        flights.paypalConfigured &&
                        flights.publicBaseUrlConfigured
                ),
                aiCouncilReadyCount = readinessObj.optInt(
                    "aiCouncilReadyCount",
                    councilMap.values.count { it }
                ),
                aiIntentReady = readinessObj.optBoolean("aiIntentReady", aiIntentConfigured),
                footballDataReady = readinessObj.optBoolean("footballDataReady", footballConfigured),
                freePlanQuotaReady = readinessObj.optBoolean("freePlanQuotaReady", true)
            )

            val authObj = root.optJSONObject("auth") ?: JSONObject()
            val authStatus = BackendAuthStatus(
                clientAuthRequired = authObj.optBoolean("clientAuthRequired", flights.clientAuthEnabled),
                perUserSessionsReady = authObj.optBoolean("perUserSessionsReady", false),
                adminAuthConfigured = authObj.optBoolean("adminAuthConfigured", false)
            )

            BackendStatusSnapshot(
                ok = root.optBoolean("ok", false),
                service = root.optString("service", "neon-ai-backend").trim(),
                version = root.optString("version", "1.0.0").trim(),
                uptimeSeconds = root.optLong("uptimeSeconds", 0L).coerceAtLeast(0L),
                vaultState = root.optString("vaultState", "disabled").trim(),
                latencyMs = latencyMs,
                baseUrl = baseUrl,
                flights = flights,
                aiCouncil = councilMap,
                aiIntentConfigured = aiIntentConfigured,
                aiIntentModel = intentObj.optString("model", "").trim(),
                football = BackendFootballStatus(
                    configured = footballConfigured,
                    provider = footballObj.optString("provider", "football-data.org").trim(),
                    competitions = competitions
                ),
                readiness = readiness,
                auth = authStatus,
                aiRouter = aiRouterStatus
            )
        }.getOrNull()
    }
}
