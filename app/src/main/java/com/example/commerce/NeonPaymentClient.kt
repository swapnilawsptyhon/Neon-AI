package com.example.commerce

import com.example.net.BackendConnectionManager
import com.example.travel.FlightBookingValidator
import com.example.travel.FlightHttpTransport
import com.example.travel.HttpsFlightTransport
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

data class SandboxMerchant(
    val merchantId: String,
    val displayName: String,
    val currency: String,
    val maxSinglePaymentCents: Int
)

data class PaymentReceipt(
    val status: String,
    val responseCode: String,
    val transactionId: String,
    val receiptId: String,
    val buyerId: String,
    val merchantId: String,
    val amountCents: Int,
    val currency: String,
    val message: String,
    val receiptSignature: String,
    val timestampIso: String,
    val replayed: Boolean = false,
    val mode: String = "SANDBOX_INTERNAL"
)

sealed interface PaymentSubmissionOutcome {
    data class Approved(val receipt: PaymentReceipt) : PaymentSubmissionOutcome
    data class Declined(
        val declineCode: String,
        val transactionId: String,
        val receiptId: String,
        val message: String,
        val retryable: Boolean
    ) : PaymentSubmissionOutcome

    data class Error(
        val message: String,
        val statusCode: Int? = null,
        val code: String? = null,
        val retryWithSameKey: Boolean = false
    ) : PaymentSubmissionOutcome
}

data class PaymentCheckoutUiState(
    val isProcessing: Boolean = false,
    val pendingIdempotencyKey: String? = null,
    val lastApproved: PaymentReceipt? = null,
    val lastDeclined: PaymentSubmissionOutcome.Declined? = null,
    val lastError: PaymentSubmissionOutcome.Error? = null
)

/**
 * Client for the Neon-AI Double-Entry Digital Wallet & Payment Processing API (`/api/v1/payments`).
 *
 * Security invariants:
 * - Never performs floating-point money math; converts dollar strings strictly into integer cents.
 * - Never accepts or transmits raw card numbers (PAN) or CVV values.
 * - Always requires the caller to supply & retain a checkout `idempotencyKey` for safe retries.
 * - Never treats local client state as approval authority — displays only verified server receipts.
 */
class NeonPaymentClient(
    private val baseUrlProvider: () -> String?,
    private val authTokenProvider: () -> String?,
    private val transport: FlightHttpTransport = HttpsFlightTransport,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) {
    private val activeBaseUrl: String?
        get() = baseUrlProvider()?.let { FlightBookingValidator.normalizeBaseUrl(it) }

    val isConfigured: Boolean
        get() = activeBaseUrl != null

    suspend fun listMerchants(): List<SandboxMerchant> {
        val base = activeBaseUrl ?: return emptyList()
        val token = authTokenProvider()?.trim().orEmpty()
        if (token.isEmpty()) return emptyList()
        return withContext(ioDispatcher) {
            runCatching {
                val res = transport.execute(
                    method = "GET",
                    url = "$base/api/v1/merchants",
                    headers = BackendConnectionManager.authHeadersFor(token),
                    jsonBody = null
                )
                if (res.statusCode !in 200..299) return@withContext emptyList()
                val arr = JSONObject(res.body).optJSONArray("merchants") ?: JSONArray()
                buildList {
                    for (i in 0 until arr.length()) {
                        val m = arr.optJSONObject(i) ?: continue
                        add(
                            SandboxMerchant(
                                merchantId = m.optString("merchantId"),
                                displayName = m.optString("displayName"),
                                currency = m.optString("currency", "USD"),
                                maxSinglePaymentCents = m.optInt("maxSinglePaymentCents", 100_000)
                            )
                        )
                    }
                }
            }.getOrDefault(emptyList())
        }
    }

    suspend fun submitInternalWalletPayment(
        merchantId: String,
        amountCents: Int,
        currency: String = "USD",
        idempotencyKey: String
    ): PaymentSubmissionOutcome {
        val cleanMerchant = merchantId.trim().lowercase()
        val cleanIdem = idempotencyKey.trim()
        if (cleanMerchant.length < 3) {
            return PaymentSubmissionOutcome.Error("Enter a valid merchant ID.", 400, "INVALID_MERCHANT_ID")
        }
        if (amountCents <= 0) {
            return PaymentSubmissionOutcome.Error("Amount must be greater than $0.00.", 400, "INVALID_AMOUNT")
        }
        if (cleanIdem.length < 8) {
            return PaymentSubmissionOutcome.Error("Checkout idempotency key is invalid.", 400, "INVALID_IDEMPOTENCY_KEY")
        }
        val base = activeBaseUrl
            ?: return PaymentSubmissionOutcome.Error("Connect your HTTPS backend to submit sandbox payments.")
        val token = authTokenProvider()?.trim().orEmpty()
        if (token.isEmpty()) {
            return PaymentSubmissionOutcome.Error("Sign in with Google before paying.", 401, "UNAUTHORIZED")
        }

        val payload = JSONObject().apply {
            put("merchant_id", cleanMerchant)
            put("amount_cents", amountCents)
            put("currency", currency.trim().uppercase())
            put("payment_method", "INTERNAL_WALLET")
            put("idempotency_key", cleanIdem)
        }.toString()

        val headers = BackendConnectionManager.authHeadersFor(token).toMutableMap().apply {
            put("Idempotency-Key", cleanIdem)
        }

        return withContext(ioDispatcher) {
            try {
                val res = transport.execute(
                    method = "POST",
                    url = "$base/api/v1/payments",
                    headers = headers,
                    jsonBody = payload
                )
                val root = runCatching { JSONObject(res.body) }.getOrNull()
                    ?: return@withContext PaymentSubmissionOutcome.Error(
                        message = "Received unreadable response from server. Retry safely with the same checkout key.",
                        statusCode = res.statusCode,
                        retryWithSameKey = true
                    )

                val status = root.optString("status").uppercase()
                when {
                    res.statusCode in 200..299 && status == "APPROVED" -> {
                        PaymentSubmissionOutcome.Approved(
                            PaymentReceipt(
                                status = status,
                                responseCode = root.optString("approval_code", "00"),
                                transactionId = root.optString("transaction_id"),
                                receiptId = root.optString("receipt_id"),
                                buyerId = root.optString("buyer_id"),
                                merchantId = root.optString("merchant_id"),
                                amountCents = root.optInt("amount_cents", amountCents),
                                currency = root.optString("currency", currency),
                                message = root.optString("message"),
                                receiptSignature = root.optString("receipt_signature"),
                                timestampIso = root.optString("timestamp"),
                                replayed = root.optBoolean("replayed", false),
                                mode = root.optString("mode", "SANDBOX_INTERNAL")
                            )
                        )
                    }
                    status == "DECLINED" -> {
                        PaymentSubmissionOutcome.Declined(
                            declineCode = root.optString("decline_code", "05"),
                            transactionId = root.optString("transaction_id"),
                            receiptId = root.optString("receipt_id"),
                            message = root.optString("message", "Payment declined."),
                            retryable = root.optBoolean("retryable", false)
                        )
                    }
                    else -> {
                        val msg = root.optString("error").ifBlank {
                            root.optString("message", "Payment failed (HTTP ${res.statusCode}).")
                        }
                        PaymentSubmissionOutcome.Error(
                            message = msg,
                            statusCode = res.statusCode,
                            code = root.optString("code").takeIf { it.isNotBlank() },
                            retryWithSameKey = res.statusCode >= 500 || res.statusCode == 409
                        )
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (ex: Exception) {
                PaymentSubmissionOutcome.Error(
                    message = ex.localizedMessage ?: "Network error. Retry safely with the same idempotency key.",
                    retryWithSameKey = true
                )
            }
        }
    }

    suspend fun fetchReceipt(transactionId: String): PaymentReceipt? {
        val base = activeBaseUrl ?: return null
        val token = authTokenProvider()?.trim().orEmpty()
        if (token.isEmpty() || transactionId.isBlank()) return null
        return withContext(ioDispatcher) {
            runCatching {
                val res = transport.execute(
                    method = "GET",
                    url = "$base/api/v1/payments/${transactionId.trim()}/receipt",
                    headers = BackendConnectionManager.authHeadersFor(token),
                    jsonBody = null
                )
                if (res.statusCode !in 200..299) return@withContext null
                val r = JSONObject(res.body).optJSONObject("receipt") ?: return@withContext null
                PaymentReceipt(
                    status = r.optString("status"),
                    responseCode = r.optString("approval_code").ifBlank { r.optString("decline_code") },
                    transactionId = r.optString("transaction_id"),
                    receiptId = r.optString("receipt_id"),
                    buyerId = r.optString("buyer_id"),
                    merchantId = r.optString("merchant_id"),
                    amountCents = r.optInt("amount_cents", 0),
                    currency = r.optString("currency", "USD"),
                    message = r.optString("message"),
                    receiptSignature = r.optString("receipt_signature"),
                    timestampIso = r.optString("timestamp"),
                    mode = r.optString("mode", "SANDBOX_INTERNAL")
                )
            }.getOrNull()
        }
    }

    companion object {
        /**
         * Parses a decimal dollar input string strictly into integer cents without floating-point arithmetic.
         */
        fun parseDollarsToCents(raw: String): Int? {
            val clean = raw.trim().removePrefix("$").trim()
            if (!Regex("^\\d+(?:\\.\\d{1,2})?$").matches(clean)) return null
            val parts = clean.split('.')
            val whole = parts[0].toLongOrNull() ?: return null
            val frac = if (parts.size == 2) parts[1].padEnd(2, '0').toLongOrNull() ?: return null else 0L
            val total = whole * 100L + frac
            if (total <= 0L || total > Int.MAX_VALUE.toLong()) return null
            return total.toInt()
        }

        fun formatCents(cents: Int): String {
            val abs = kotlin.math.abs(cents.toLong())
            val whole = abs / 100L
            val frac = (abs % 100L).toString().padStart(2, '0')
            return if (cents < 0) "-$$whole.$frac" else "$$whole.$frac"
        }
    }
}
