package com.example.ai

import com.example.BuildConfig
import com.example.quota.RemoteQuotaSnapshot
import com.example.quota.parseQuotaSnapshotJson
import com.example.travel.FlightBookingValidator
import com.example.travel.FlightHttpTransport
import com.example.travel.HttpsFlightTransport
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

enum class AiCouncilEntryStatus {
    OK,
    NOT_CONFIGURED,
    ERROR;

    companion object {
        fun fromWire(raw: String): AiCouncilEntryStatus = when (raw.trim().lowercase()) {
            "ok" -> OK
            "not_configured" -> NOT_CONFIGURED
            else -> ERROR
        }
    }
}

data class AiCouncilEntry(
    val platformId: String,
    val name: String,
    val developer: String,
    val officialUrl: String,
    val strengths: String,
    val status: AiCouncilEntryStatus,
    val model: String = "",
    val latencyMs: Long = 0L,
    val reply: String = "",
    val error: String = ""
) {
    val platformEnum: ExternalAiPlatform?
        get() = when (platformId.trim().lowercase()) {
            "grok" -> ExternalAiPlatform.GROK
            "claude" -> ExternalAiPlatform.CLAUDE
            "chatgpt" -> ExternalAiPlatform.CHATGPT
            "meta_ai" -> ExternalAiPlatform.META_AI
            "gemini" -> ExternalAiPlatform.GEMINI
            else -> null
        }
}

data class AiCouncilSynthesis(
    val status: AiCouncilEntryStatus,
    val providerName: String,
    val model: String = "",
    val summary: String = "",
    val sourcesCount: Int = 0,
    val error: String = ""
)

data class AiCouncilResult(
    val prompt: String,
    val completedCount: Int,
    val totalRequested: Int,
    val responses: List<AiCouncilEntry>,
    val synthesis: AiCouncilSynthesis? = null
)

sealed interface AiCouncilUiState {
    data object Idle : AiCouncilUiState
    data class Researching(val prompt: String) : AiCouncilUiState
    data class Completed(val result: AiCouncilResult) : AiCouncilUiState
    data class NotConfigured(val prompt: String, val message: String) : AiCouncilUiState
    data class Error(
        val prompt: String,
        val message: String,
        val quota: RemoteQuotaSnapshot? = null,
        val isQuotaExceeded: Boolean = false
    ) : AiCouncilUiState
}

/**
 * Calls the HTTPS backend `/v1/ai/council` endpoint so Grok, Claude, ChatGPT,
 * Meta AI, and Gemini each research and answer in parallel, plus return a
 * grounded consensus summary when at least one provider responds.
 *
 * Uses the exact same hardened HTTPS-only transport (no redirects, 1 MB cap,
 * public-host validation) as FlightBookingClient. Never fabricates replies.
 */
class AiCouncilClient(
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

    suspend fun askAllPlatforms(
        prompt: String,
        maxTokens: Int = 650,
        synthesize: Boolean = true,
        requestId: String? = null
    ): AiCouncilUiState {
        val cleanPrompt = prompt.trim()
        if (cleanPrompt.isEmpty()) {
            return AiCouncilUiState.Error(prompt = "", message = "Enter a question for the AI council to research.")
        }
        val activeBase = baseUrl ?: return AiCouncilUiState.NotConfigured(
            prompt = cleanPrompt,
            message = "Connect your HTTPS backend in Controls → Backend and configure provider keys at /setup so enabled providers can answer inline. Tap any platform below to open its official site right now."
        )

        val payload = JSONObject().apply {
            put("prompt", cleanPrompt.take(8000))
            put("platforms", JSONArray(listOf("grok", "claude", "chatgpt", "meta_ai", "gemini")))
            put("maxTokens", maxTokens.coerceIn(64, 2048))
            put("synthesize", synthesize)
        }.toString()

        return withContext(ioDispatcher) {
            runCatching {
                val response = transport.execute(
                    method = "POST",
                    url = "$activeBase/v1/ai/council",
                    headers = com.example.net.BackendConnectionManager.quotaHeadersFor(
                        token = authTokenProvider(),
                        accountId = accountIdProvider(),
                        requestId = requestId
                    ),
                    jsonBody = payload
                )
                if (response.statusCode !in 200..299) {
                    val errRoot = runCatching { JSONObject(response.body) }.getOrNull()
                    val errorCode = errRoot?.optString("code")?.trim().orEmpty()
                    val parsedQuota = errRoot?.optJSONObject("quota")?.let(::parseQuotaSnapshotJson)
                        ?: errRoot?.takeIf { it.has("usedToday") || it.has("used") }?.let(::parseQuotaSnapshotJson)
                    val defaultMsg = if (response.statusCode == 429 && errorCode != "RATE_LIMITED") {
                        "Daily Free Plan limit reached (20/20). Resets at 00:00 UTC."
                    } else {
                        "AI Council request failed (HTTP ${response.statusCode})."
                    }
                    val errorMsg = errRoot?.optString("error")?.takeIf { it.isNotBlank() } ?: defaultMsg
                    val quotaExhausted = response.statusCode == 429 &&
                        errorCode != "RATE_LIMITED" &&
                        errorCode != "UPSTREAM_RATE_LIMIT" &&
                        (parsedQuota?.remainingToday?.let { it <= 0 } ?: true)
                    return@withContext AiCouncilUiState.Error(
                        prompt = cleanPrompt,
                        message = errorMsg,
                        quota = parsedQuota,
                        isQuotaExceeded = quotaExhausted
                    )
                }
                val parsed = parseCouncilResponse(cleanPrompt, response.body)
                AiCouncilUiState.Completed(parsed)
            }.getOrElse { ex ->
                AiCouncilUiState.Error(
                    prompt = cleanPrompt,
                    message = ex.localizedMessage ?: "Unable to reach AI Council backend."
                )
            }
        }
    }

    private fun parseCouncilResponse(fallbackPrompt: String, rawJson: String): AiCouncilResult {
        val root = JSONObject(rawJson)
        val array = root.optJSONArray("responses") ?: JSONArray()
        val entries = buildList {
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val platformId = obj.optString("platform").trim()
                if (platformId.isEmpty()) continue
                val safeOfficial = FlightBookingValidator.validatePublicHttpsUrl(obj.optString("officialUrl"))
                    ?: ExternalAiPlatform.entries.firstOrNull {
                        it.name.equals(platformId, ignoreCase = true)
                    }?.officialUrl
                    ?: "https://gemini.google.com/"
                add(
                    AiCouncilEntry(
                        platformId = platformId,
                        name = obj.optString("name", platformId).trim(),
                        developer = obj.optString("developer", "").trim(),
                        officialUrl = safeOfficial,
                        strengths = obj.optString("strengths", "").trim(),
                        status = AiCouncilEntryStatus.fromWire(obj.optString("status", "error")),
                        model = obj.optString("model", "").trim(),
                        latencyMs = obj.optLong("latencyMs", 0L).coerceAtLeast(0L),
                        reply = obj.optString("reply", "").trim(),
                        error = obj.optString("error", "").trim()
                    )
                )
            }
        }
        val synthesisObj = root.optJSONObject("synthesis")
        val synthesis = synthesisObj?.let { s ->
            AiCouncilSynthesis(
                status = AiCouncilEntryStatus.fromWire(s.optString("status", "error")),
                providerName = s.optString("providerName", "Council").trim(),
                model = s.optString("model", "").trim(),
                summary = s.optString("summary", "").trim(),
                sourcesCount = s.optInt("sourcesCount", 0).coerceAtLeast(0),
                error = s.optString("error", "").trim()
            )
        }
        return AiCouncilResult(
            prompt = root.optString("prompt", fallbackPrompt).ifBlank { fallbackPrompt },
            completedCount = root.optInt("completedCount", entries.count { it.status == AiCouncilEntryStatus.OK }),
            totalRequested = root.optInt("totalRequested", entries.size),
            responses = entries,
            synthesis = synthesis
        )
    }
}
