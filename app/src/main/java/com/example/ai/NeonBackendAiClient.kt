package com.example.ai

import com.example.net.BackendConnectionManager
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

data class BackendChatHistoryTurn(
    val role: String,
    val text: String
)

data class BackendChatAttachment(
    val mimeType: String,
    val dataBase64: String
)

sealed interface BackendChatResult {
    data class Success(
        val text: String,
        val model: String,
        val quota: RemoteQuotaSnapshot? = null,
        val provider: String = "gemini",
        val providerName: String = "Gemini",
        val fallbackUsed: Boolean = false,
        val fallbackReason: String? = null
    ) : BackendChatResult

    /** Returned when no backend URL/token is set or the server reports zero configured AI providers (503). */
    data object NotConfigured : BackendChatResult

    /** Returned when the daily Free Plan quota is exhausted — client MUST NOT fall back to Firebase AI Logic. */
    data class QuotaExceeded(
        val message: String,
        val quota: RemoteQuotaSnapshot? = null
    ) : BackendChatResult

    /** Returned on HTTP 401/403 — client MUST NOT fall back to Firebase AI Logic. */
    data class AuthRejected(val message: String) : BackendChatResult

    data class Failure(val message: String) : BackendChatResult
}

/**
 * Calls the authenticated HTTPS backend `POST /v1/ai/chat` multi-provider router so quota
 * reservation, commit, refund, and automatic fallback are enforced strictly on the server.
 */
class NeonBackendAiClient(
    private val baseUrlProvider: () -> String?,
    private val authTokenProvider: () -> String?,
    private val accountIdProvider: () -> String? = { null },
    private val transport: FlightHttpTransport = HttpsFlightTransport,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) {
    val isReady: Boolean
        get() {
            val base = baseUrlProvider()?.let { FlightBookingValidator.normalizeBaseUrl(it) }
            val token = authTokenProvider()?.trim()
            return base != null && !token.isNullOrEmpty()
        }

    suspend fun generateReply(
        prompt: String,
        systemInstruction: String,
        history: List<BackendChatHistoryTurn>,
        module: String,
        requestId: String,
        attachment: BackendChatAttachment? = null,
        responseMimeType: String? = null,
        provider: String? = null,
        model: String? = null
    ): BackendChatResult {
        val base = baseUrlProvider()?.let { FlightBookingValidator.normalizeBaseUrl(it) }
            ?: return BackendChatResult.NotConfigured
        val token = authTokenProvider()?.trim()?.takeIf { it.isNotEmpty() }
            ?: return BackendChatResult.NotConfigured
        val cleanPrompt = prompt.trim()
        if (cleanPrompt.isEmpty()) {
            return BackendChatResult.Failure("Prompt cannot be empty.")
        }

        val payload = JSONObject().apply {
            put("prompt", cleanPrompt.take(12_000))
            if (systemInstruction.isNotBlank()) {
                put("systemInstruction", systemInstruction.trim().take(4_000))
            }
            put("module", module.trim().ifEmpty { "chat" })
            put("requestId", requestId.trim())
            val cleanProvider = provider?.trim()?.lowercase()?.takeIf { it.isNotEmpty() && it != "auto" }
            if (cleanProvider != null) {
                put("provider", cleanProvider)
                put("routingMode", "manual")
            }
            val cleanModel = model?.trim()?.takeIf { it.isNotEmpty() }
            if (cleanModel != null) {
                put("model", cleanModel)
            }
            if (attachment != null && attachment.mimeType.isNotBlank() && attachment.dataBase64.isNotBlank()) {
                put("attachment", JSONObject().apply {
                    put("mimeType", attachment.mimeType.trim())
                    put("dataBase64", attachment.dataBase64.trim())
                })
            }
            if (!responseMimeType.isNullOrBlank()) {
                put("responseMimeType", responseMimeType.trim())
            }
            if (history.isNotEmpty()) {
                val arr = JSONArray()
                history.takeLast(16).forEach { turn ->
                    val text = turn.text.trim()
                    if (text.isNotEmpty()) {
                        arr.put(JSONObject().apply {
                            put("role", if (turn.role == "model") "model" else "user")
                            put("text", text.take(6_000))
                        })
                    }
                }
                put("history", arr)
            }
        }.toString()

        return withContext(ioDispatcher) {
            runCatching {
                val response = transport.execute(
                    method = "POST",
                    url = "$base/v1/ai/chat",
                    headers = BackendConnectionManager.quotaHeadersFor(
                        token = token,
                        accountId = accountIdProvider(),
                        requestId = requestId
                    ),
                    jsonBody = payload
                )
                val root = runCatching { JSONObject(response.body) }.getOrNull()
                val quota = root?.optJSONObject("quota")?.let(::parseQuotaSnapshotJson)
                    ?: root?.takeIf { it.has("usedToday") || it.has("used") }?.let(::parseQuotaSnapshotJson)
                val serverError = root?.optString("error")?.takeIf { it.isNotBlank() }
                val errorCode = root?.optString("code")?.trim().orEmpty()

                when (response.statusCode) {
                    in 200..299 -> {
                        val reply = root?.optString("text")?.trim().orEmpty()
                        val modelOut = root?.optString("model")?.trim().orEmpty()
                        val providerOut = root?.optString("provider")?.trim().orEmpty().ifEmpty { "gemini" }
                        val providerNameOut = root?.optString("providerName")?.trim().orEmpty().ifEmpty { providerOut }
                        val fallbackUsed = root?.optBoolean("fallbackUsed", false) ?: false
                        val fallbackReason = root?.optString("fallbackReason")?.trim()?.takeIf { it.isNotEmpty() }
                        if (reply.isEmpty()) {
                            BackendChatResult.Failure("Backend AI returned an empty response.")
                        } else {
                            BackendChatResult.Success(
                                text = reply,
                                model = modelOut.ifEmpty { "backend-gemini" },
                                quota = quota,
                                provider = providerOut,
                                providerName = providerNameOut,
                                fallbackUsed = fallbackUsed,
                                fallbackReason = fallbackReason
                            )
                        }
                    }

                    429 -> {
                        val isTransientRateLimit = errorCode == "UPSTREAM_RATE_LIMIT" ||
                            errorCode == "RATE_LIMITED" ||
                            ((quota?.remainingToday ?: 0) > 0 &&
                                errorCode != "FREE_QUOTA_EXCEEDED" && errorCode != "QUOTA_EXCEEDED")
                        if (isTransientRateLimit) {
                            BackendChatResult.Failure(
                                serverError ?: "AI rate limit reached. Please try again shortly."
                            )
                        } else {
                            BackendChatResult.QuotaExceeded(
                                message = serverError
                                    ?: "Daily Free Plan limit reached (20/20). Resets at 00:00 UTC.",
                                quota = quota
                            )
                        }
                    }

                    401, 403 -> BackendChatResult.AuthRejected(
                        message = serverError
                            ?: "Session expired or unauthorized. Please sign in again."
                    )

                    503 -> {
                        if (errorCode == "NOT_CONFIGURED" ||
                            serverError?.contains("GEMINI_API_KEY", ignoreCase = true) == true
                        ) {
                            BackendChatResult.NotConfigured
                        } else {
                            BackendChatResult.Failure(
                                serverError ?: "Backend AI service is temporarily unavailable."
                            )
                        }
                    }

                    else -> BackendChatResult.Failure(
                        serverError ?: "Backend AI request failed (HTTP ${response.statusCode})."
                    )
                }
            }.getOrElse { ex ->
                BackendChatResult.Failure(ex.localizedMessage ?: "Unable to reach backend AI proxy.")
            }
        }
    }
}
