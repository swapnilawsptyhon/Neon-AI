package com.example.commerce

import com.example.model.NeonMembershipTier
import com.example.net.BackendConnectionManager
import com.example.travel.FlightBookingValidator
import com.example.travel.FlightHttpTransport
import com.example.travel.HttpsFlightTransport
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.UUID

data class SubscriptionCheckoutSession(
    val sessionId: String,
    val checkoutUrl: String,
    val tier: NeonMembershipTier,
    val expiresAtIso: String = ""
)

sealed interface SubscriptionCheckoutOutcome {
    data class Success(val session: SubscriptionCheckoutSession) : SubscriptionCheckoutOutcome
    data class Error(val message: String, val statusCode: Int? = null) : SubscriptionCheckoutOutcome
}

/**
 * Calls `POST /v1/billing/subscription/checkout` on the connected HTTPS backend so paid
 * membership upgrades (`PRO` / `ULTRA`) run strictly through Stripe Hosted Checkout using
 * server-side Price IDs and verified per-user auth tokens.
 */
class SubscriptionBillingClient(
    private val baseUrlProvider: () -> String?,
    private val authTokenProvider: () -> String?,
    private val transport: FlightHttpTransport = HttpsFlightTransport,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) {
    private val activeBaseUrl: String?
        get() = baseUrlProvider()?.let { FlightBookingValidator.normalizeBaseUrl(it) }

    val isConfigured: Boolean
        get() = activeBaseUrl != null

    suspend fun createCheckoutSession(
        tier: NeonMembershipTier,
        idempotencyKey: String = "sub_${tier.name.lowercase()}_${UUID.randomUUID().toString().take(12)}"
    ): SubscriptionCheckoutOutcome {
        if (tier != NeonMembershipTier.PRO && tier != NeonMembershipTier.ULTRA) {
            return SubscriptionCheckoutOutcome.Error("Only PRO and ULTRA subscriptions can be purchased.")
        }
        val base = activeBaseUrl
            ?: return SubscriptionCheckoutOutcome.Error("Connect your HTTPS backend before starting a subscription.")
        val token = authTokenProvider()?.trim().orEmpty()
        if (token.isEmpty()) {
            return SubscriptionCheckoutOutcome.Error("Sign in with Google first to link your subscription to your account.", 401)
        }
        val body = JSONObject().apply {
            put("tier", tier.name)
        }.toString()
        val headers = LinkedHashMap<String, String>().apply {
            putAll(BackendConnectionManager.authHeadersFor(token))
            val cleanKey = idempotencyKey.trim().take(128)
            if (cleanKey.isNotEmpty() && !cleanKey.contains('\n') && !cleanKey.contains('\r')) {
                put("Idempotency-Key", cleanKey)
            }
        }
        return withContext(ioDispatcher) {
            runCatching {
                val response = transport.execute(
                    method = "POST",
                    url = "$base/v1/billing/subscription/checkout",
                    headers = headers,
                    jsonBody = body
                )
                val root = runCatching { JSONObject(response.body) }.getOrNull()
                if (response.statusCode !in 200..299 || root == null) {
                    val err = root?.optString("error")?.takeIf { it.isNotBlank() }
                        ?: "Subscription checkout failed (HTTP ${response.statusCode})."
                    return@withContext SubscriptionCheckoutOutcome.Error(err, response.statusCode)
                }
                val sessionId = root.optString("sessionId", "").trim()
                val rawCheckoutUrl = root.optString("checkoutUrl", "").trim()
                val safeCheckoutUrl = FlightBookingValidator.validateTrustedCheckoutUrl(rawCheckoutUrl)
                if (sessionId.isEmpty() || safeCheckoutUrl == null) {
                    return@withContext SubscriptionCheckoutOutcome.Error(
                        "Server returned an invalid or untrusted checkout URL.",
                        response.statusCode
                    )
                }
                SubscriptionCheckoutOutcome.Success(
                    SubscriptionCheckoutSession(
                        sessionId = sessionId,
                        checkoutUrl = safeCheckoutUrl,
                        tier = tier,
                        expiresAtIso = root.optString("expiresAtIso", "").trim()
                    )
                )
            }.getOrElse { ex ->
                if (ex is CancellationException) throw ex
                SubscriptionCheckoutOutcome.Error(ex.localizedMessage ?: "Unable to reach subscription billing server.")
            }
        }
    }
}
