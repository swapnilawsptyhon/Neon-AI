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
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

data class NeonPayTransaction(
    val txId: String,
    val type: String,
    val amountCents: Int,
    val balanceAfterCents: Int,
    val description: String,
    val receipt: String,
    val createdAtIso: String
)

data class NeonPayFundingRequest(
    val requestId: String,
    val accountKey: String,
    val amountCents: Int,
    val referenceCode: String,
    val note: String,
    val status: String,
    val createdAtIso: String,
    val resolvedAtIso: String
)

data class NeonPayWalletSnapshot(
    val accountKey: String,
    val balanceCents: Int,
    val currency: String = "USD",
    val planPricesCents: Map<NeonMembershipTier, Int> = mapOf(
        NeonMembershipTier.PRO to 1999,
        NeonMembershipTier.ULTRA to 4999
    ),
    val creditPacksCents: Map<String, Int> = DEFAULT_CREDIT_PACKS,
    val transactions: List<NeonPayTransaction> = emptyList(),
    val fundingRequests: List<NeonPayFundingRequest> = emptyList()
) {
    companion object {
        val DEFAULT_CREDIT_PACKS: Map<String, Int> = linkedMapOf(
            "neon_credits_10" to 1000,
            "neon_credits_25" to 2500,
            "neon_credits_50" to 5000
        )
    }
}

sealed interface NeonPayWalletUiState {
    data object SignedOut : NeonPayWalletUiState
    data object Loading : NeonPayWalletUiState
    data class Ready(val snapshot: NeonPayWalletSnapshot) : NeonPayWalletUiState
    data class Error(val message: String, val statusCode: Int? = null) : NeonPayWalletUiState
}

sealed interface NeonPayWalletOutcome {
    data class Success(val snapshot: NeonPayWalletSnapshot) : NeonPayWalletOutcome
    data class Error(val message: String, val statusCode: Int? = null) : NeonPayWalletOutcome
}

sealed interface NeonPayRedeemOutcome {
    data class Success(
        val amountCents: Int,
        val balanceCents: Int,
        val currency: String,
        val transaction: NeonPayTransaction
    ) : NeonPayRedeemOutcome

    data class Error(
        val message: String,
        val statusCode: Int? = null,
        val code: String? = null
    ) : NeonPayRedeemOutcome
}

sealed interface NeonPayChargeOutcome {
    data class Success(
        val balanceCents: Int,
        val currency: String,
        val receipt: String,
        val transaction: NeonPayTransaction,
        val grantedTier: NeonMembershipTier? = null,
        val replayed: Boolean = false
    ) : NeonPayChargeOutcome

    data class InsufficientFunds(
        val balanceCents: Int,
        val requiredCents: Int,
        val message: String
    ) : NeonPayChargeOutcome

    data class Error(
        val message: String,
        val statusCode: Int? = null,
        val code: String? = null
    ) : NeonPayChargeOutcome
}

sealed interface NeonPayRequestTopUpOutcome {
    data class Success(val request: NeonPayFundingRequest) : NeonPayRequestTopUpOutcome
    data class Error(
        val message: String,
        val statusCode: Int? = null,
        val code: String? = null
    ) : NeonPayRequestTopUpOutcome
}

sealed interface NeonPayTransferOutcome {
    data class Success(
        val balanceCents: Int,
        val currency: String,
        val recipientAccountKey: String,
        val transaction: NeonPayTransaction,
        val replayed: Boolean = false
    ) : NeonPayTransferOutcome

    data class InsufficientFunds(
        val balanceCents: Int,
        val requiredCents: Int,
        val message: String
    ) : NeonPayTransferOutcome

    data class Error(
        val message: String,
        val statusCode: Int? = null,
        val code: String? = null
    ) : NeonPayTransferOutcome
}

/**
 * First-party Neon Pay client calling our HTTPS backend's ACID SQLite wallet ledger:
 * - `GET /v1/wallet`
 * - `POST /v1/wallet/redeem`
 * - `POST /v1/wallet/topup/google-play`
 * - `POST /v1/wallet/charge`
 *
 * Zero third-party payment processors and zero raw card collection.
 */
class NeonPayClient(
    private val baseUrlProvider: () -> String?,
    private val authTokenProvider: () -> String?,
    private val transport: FlightHttpTransport = HttpsFlightTransport,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) {
    private val activeBaseUrl: String?
        get() = baseUrlProvider()?.let { FlightBookingValidator.normalizeBaseUrl(it) }

    val isConfigured: Boolean
        get() = activeBaseUrl != null

    suspend fun getWallet(): NeonPayWalletOutcome {
        val base = activeBaseUrl
            ?: return NeonPayWalletOutcome.Error("Connect your HTTPS backend to load Neon Pay.")
        val token = authTokenProvider()?.trim().orEmpty()
        if (token.isEmpty()) {
            return NeonPayWalletOutcome.Error("Sign in with Google to access your Neon Pay wallet.", 401)
        }
        val headers = BackendConnectionManager.authHeadersFor(token)
        return withContext(ioDispatcher) {
            runCatching {
                val response = transport.execute(
                    method = "GET",
                    url = "$base/v1/wallet",
                    headers = headers,
                    jsonBody = null
                )
                val root = runCatching { JSONObject(response.body) }.getOrNull()
                if (response.statusCode !in 200..299 || root == null) {
                    val err = root?.optString("error")?.takeIf { it.isNotBlank() }
                        ?: "Failed to load Neon Pay wallet (HTTP ${response.statusCode})."
                    return@withContext NeonPayWalletOutcome.Error(err, response.statusCode)
                }
                NeonPayWalletOutcome.Success(parseWalletSnapshot(root))
            }.getOrElse { ex ->
                if (ex is CancellationException) throw ex
                NeonPayWalletOutcome.Error(ex.localizedMessage ?: "Unable to reach Neon Pay wallet.")
            }
        }
    }

    suspend fun redeemVoucher(code: String): NeonPayRedeemOutcome {
        val cleanCode = code.trim()
        if (cleanCode.length < 8) {
            return NeonPayRedeemOutcome.Error("Enter a valid Neon Pay voucher code (at least 8 characters).", 400, "INVALID_VOUCHER")
        }
        val base = activeBaseUrl
            ?: return NeonPayRedeemOutcome.Error("Connect your HTTPS backend before redeeming a voucher.")
        val token = authTokenProvider()?.trim().orEmpty()
        if (token.isEmpty()) {
            return NeonPayRedeemOutcome.Error("Sign in with Google first to redeem a voucher.", 401)
        }
        val body = JSONObject().apply { put("code", cleanCode) }.toString()
        val headers = BackendConnectionManager.authHeadersFor(token)
        return withContext(ioDispatcher) {
            runCatching {
                val response = transport.execute(
                    method = "POST",
                    url = "$base/v1/wallet/redeem",
                    headers = headers,
                    jsonBody = body
                )
                val root = runCatching { JSONObject(response.body) }.getOrNull()
                if (response.statusCode !in 200..299 || root == null) {
                    val err = root?.optString("error")?.takeIf { it.isNotBlank() }
                        ?: "Voucher redemption failed (HTTP ${response.statusCode})."
                    val errCode = root?.optString("code")?.takeIf { it.isNotBlank() }
                    return@withContext NeonPayRedeemOutcome.Error(err, response.statusCode, errCode)
                }
                val txObj = root.optJSONObject("transaction") ?: JSONObject()
                NeonPayRedeemOutcome.Success(
                    amountCents = root.optInt("amountCents", txObj.optInt("amountCents", 0)),
                    balanceCents = root.optInt("balanceCents", 0),
                    currency = root.optString("currency", "USD").ifBlank { "USD" },
                    transaction = parseTransaction(txObj)
                )
            }.getOrElse { ex ->
                if (ex is CancellationException) throw ex
                NeonPayRedeemOutcome.Error(ex.localizedMessage ?: "Unable to redeem voucher.")
            }
        }
    }

    suspend fun verifyGooglePlayTopUp(
        purchaseToken: String,
        productId: String,
        packageName: String
    ): NeonPayRedeemOutcome {
        val cleanToken = purchaseToken.trim()
        val cleanProductId = productId.trim()
        if (cleanToken.length < 10 || cleanProductId.isEmpty()) {
            return NeonPayRedeemOutcome.Error("Invalid Google Play credit pack purchase.", 400)
        }
        val base = activeBaseUrl
            ?: return NeonPayRedeemOutcome.Error("Connect your HTTPS backend to credit your Google Play top-up.")
        val token = authTokenProvider()?.trim().orEmpty()
        if (token.isEmpty()) {
            return NeonPayRedeemOutcome.Error("Sign in with Google first to credit your top-up.", 401)
        }
        val body = JSONObject().apply {
            put("purchaseToken", cleanToken)
            put("productId", cleanProductId)
            put("packageName", packageName.trim())
        }.toString()
        val headers = BackendConnectionManager.authHeadersFor(token)
        return withContext(ioDispatcher) {
            runCatching {
                val response = transport.execute(
                    method = "POST",
                    url = "$base/v1/wallet/topup/google-play",
                    headers = headers,
                    jsonBody = body
                )
                val root = runCatching { JSONObject(response.body) }.getOrNull()
                if (response.statusCode !in 200..299 || root == null) {
                    val err = root?.optString("error")?.takeIf { it.isNotBlank() }
                        ?: "Top-up verification failed (HTTP ${response.statusCode})."
                    val errCode = root?.optString("code")?.takeIf { it.isNotBlank() }
                    return@withContext NeonPayRedeemOutcome.Error(err, response.statusCode, errCode)
                }
                val txObj = root.optJSONObject("transaction") ?: JSONObject()
                NeonPayRedeemOutcome.Success(
                    amountCents = root.optInt("amountCents", txObj.optInt("amountCents", 0)),
                    balanceCents = root.optInt("balanceCents", 0),
                    currency = root.optString("currency", "USD").ifBlank { "USD" },
                    transaction = parseTransaction(txObj)
                )
            }.getOrElse { ex ->
                if (ex is CancellationException) throw ex
                NeonPayRedeemOutcome.Error(ex.localizedMessage ?: "Unable to verify Google Play top-up.")
            }
        }
    }

    suspend fun chargeSubscription(
        tier: NeonMembershipTier,
        idempotencyKey: String = "np_sub_${tier.name.lowercase()}_${UUID.randomUUID().toString().take(12)}"
    ): NeonPayChargeOutcome {
        if (tier != NeonMembershipTier.PRO && tier != NeonMembershipTier.ULTRA) {
            return NeonPayChargeOutcome.Error("Only PRO and ULTRA plans can be purchased.", 400)
        }
        val payload = JSONObject().apply {
            put("kind", "subscription")
            put("tier", tier.name)
        }
        return executeCharge(payload, idempotencyKey)
    }

    suspend fun chargeOrder(
        amountCents: Int,
        description: String,
        idempotencyKey: String = "np_ord_${UUID.randomUUID().toString().take(12)}"
    ): NeonPayChargeOutcome {
        if (amountCents !in 1..500_000) {
            return NeonPayChargeOutcome.Error("Order total must be between $0.01 and $5,000.00.", 400)
        }
        val cleanDesc = description.trim().take(160)
        if (cleanDesc.isEmpty()) {
            return NeonPayChargeOutcome.Error("Order description is required.", 400)
        }
        val payload = JSONObject().apply {
            put("kind", "order")
            put("amountCents", amountCents)
            put("description", cleanDesc)
        }
        return executeCharge(payload, idempotencyKey)
    }

    suspend fun requestTopUp(
        amountCents: Int,
        note: String = ""
    ): NeonPayRequestTopUpOutcome {
        if (amountCents !in 100..500_000) {
            return NeonPayRequestTopUpOutcome.Error("Top-up request must be between $1.00 and $5,000.00.", 400, "INVALID_AMOUNT")
        }
        val base = activeBaseUrl
            ?: return NeonPayRequestTopUpOutcome.Error("Connect your HTTPS backend before requesting a Neon Pay top-up.")
        val token = authTokenProvider()?.trim().orEmpty()
        if (token.isEmpty()) {
            return NeonPayRequestTopUpOutcome.Error("Sign in with Google first to request a Neon Pay top-up.", 401)
        }
        val payload = JSONObject().apply {
            put("amountCents", amountCents)
            put("note", note.trim().take(140))
        }.toString()
        val headers = BackendConnectionManager.authHeadersFor(token)
        return withContext(ioDispatcher) {
            runCatching {
                val response = transport.execute(
                    method = "POST",
                    url = "$base/v1/wallet/requests",
                    headers = headers,
                    jsonBody = payload
                )
                val root = runCatching { JSONObject(response.body) }.getOrNull()
                if (response.statusCode !in 200..299 || root == null) {
                    val err = root?.optString("error")?.takeIf { it.isNotBlank() }
                        ?: "Top-up request failed (HTTP ${response.statusCode})."
                    val errCode = root?.optString("code")?.takeIf { it.isNotBlank() }
                    return@withContext NeonPayRequestTopUpOutcome.Error(err, response.statusCode, errCode)
                }
                val reqObj = root.optJSONObject("request") ?: JSONObject()
                NeonPayRequestTopUpOutcome.Success(parseFundingRequest(reqObj))
            }.getOrElse { ex ->
                if (ex is CancellationException) throw ex
                NeonPayRequestTopUpOutcome.Error(ex.localizedMessage ?: "Unable to submit top-up request.")
            }
        }
    }

    suspend fun transferCredits(
        recipientAccountId: String,
        amountCents: Int,
        note: String = "",
        idempotencyKey: String = "np_xfer_${UUID.randomUUID().toString().take(12)}"
    ): NeonPayTransferOutcome {
        val cleanRecipient = recipientAccountId.trim()
        if (cleanRecipient.length < 4) {
            return NeonPayTransferOutcome.Error("Enter a valid recipient Wallet ID (e.g., acct_...).", 400, "INVALID_RECIPIENT")
        }
        if (amountCents !in 1..500_000) {
            return NeonPayTransferOutcome.Error("Transfer amount must be between $0.01 and $5,000.00.", 400, "INVALID_AMOUNT")
        }
        val base = activeBaseUrl
            ?: return NeonPayTransferOutcome.Error("Connect your HTTPS backend to transfer Neon Pay credits.")
        val token = authTokenProvider()?.trim().orEmpty()
        if (token.isEmpty()) {
            return NeonPayTransferOutcome.Error("Sign in with Google first to send Neon Pay credits.", 401)
        }
        val payload = JSONObject().apply {
            put("recipientAccountId", cleanRecipient)
            put("amountCents", amountCents)
            put("note", note.trim().take(120))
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
                    url = "$base/v1/wallet/transfer",
                    headers = headers,
                    jsonBody = payload
                )
                val root = runCatching { JSONObject(response.body) }.getOrNull()
                if (response.statusCode == 402 && root != null) {
                    return@withContext NeonPayTransferOutcome.InsufficientFunds(
                        balanceCents = root.optInt("balanceCents", 0),
                        requiredCents = root.optInt("requiredCents", 0),
                        message = root.optString("error").ifBlank {
                            "Insufficient Neon Pay balance for this transfer."
                        }
                    )
                }
                if (response.statusCode !in 200..299 || root == null) {
                    val err = root?.optString("error")?.takeIf { it.isNotBlank() }
                        ?: "Neon Pay transfer failed (HTTP ${response.statusCode})."
                    val errCode = root?.optString("code")?.takeIf { it.isNotBlank() }
                    return@withContext NeonPayTransferOutcome.Error(err, response.statusCode, errCode)
                }
                val txObj = root.optJSONObject("transaction") ?: JSONObject()
                NeonPayTransferOutcome.Success(
                    balanceCents = root.optInt("balanceCents", 0),
                    currency = root.optString("currency", "USD").ifBlank { "USD" },
                    recipientAccountKey = root.optString("recipientAccountKey", cleanRecipient).trim(),
                    transaction = parseTransaction(txObj),
                    replayed = root.optBoolean("replayed", false)
                )
            }.getOrElse { ex ->
                if (ex is CancellationException) throw ex
                NeonPayTransferOutcome.Error(ex.localizedMessage ?: "Unable to reach Neon Pay.")
            }
        }
    }

    private suspend fun executeCharge(payload: JSONObject, idempotencyKey: String): NeonPayChargeOutcome {
        val base = activeBaseUrl
            ?: return NeonPayChargeOutcome.Error("Connect your HTTPS backend to pay with Neon Pay.")
        val token = authTokenProvider()?.trim().orEmpty()
        if (token.isEmpty()) {
            return NeonPayChargeOutcome.Error("Sign in with Google first to pay with Neon Pay.", 401)
        }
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
                    url = "$base/v1/wallet/charge",
                    headers = headers,
                    jsonBody = payload.toString()
                )
                val root = runCatching { JSONObject(response.body) }.getOrNull()
                if (response.statusCode == 402 && root != null) {
                    return@withContext NeonPayChargeOutcome.InsufficientFunds(
                        balanceCents = root.optInt("balanceCents", 0),
                        requiredCents = root.optInt("requiredCents", 0),
                        message = root.optString("error").ifBlank {
                            "Insufficient Neon Pay balance. Redeem a voucher or top up via Google Play."
                        }
                    )
                }
                if (response.statusCode !in 200..299 || root == null) {
                    val err = root?.optString("error")?.takeIf { it.isNotBlank() }
                        ?: "Neon Pay payment failed (HTTP ${response.statusCode})."
                    val errCode = root?.optString("code")?.takeIf { it.isNotBlank() }
                    return@withContext NeonPayChargeOutcome.Error(err, response.statusCode, errCode)
                }
                val txObj = root.optJSONObject("transaction") ?: JSONObject()
                val tx = parseTransaction(txObj)
                val grantedTier = root.optString("tier", "").trim().uppercase()
                    .takeIf { it == "PRO" || it == "ULTRA" }
                    ?.let { runCatching { NeonMembershipTier.valueOf(it) }.getOrNull() }
                NeonPayChargeOutcome.Success(
                    balanceCents = root.optInt("balanceCents", 0),
                    currency = root.optString("currency", "USD").ifBlank { "USD" },
                    receipt = root.optString("receipt", tx.receipt),
                    transaction = tx,
                    grantedTier = grantedTier,
                    replayed = root.optBoolean("replayed", false)
                )
            }.getOrElse { ex ->
                if (ex is CancellationException) throw ex
                NeonPayChargeOutcome.Error(ex.localizedMessage ?: "Unable to reach Neon Pay.")
            }
        }
    }

    private fun parseWalletSnapshot(root: JSONObject): NeonPayWalletSnapshot {
        val pricesObj = root.optJSONObject("planPricesCents")
        val planPrices = linkedMapOf(
            NeonMembershipTier.PRO to (pricesObj?.optInt("PRO", 1999) ?: 1999),
            NeonMembershipTier.ULTRA to (pricesObj?.optInt("ULTRA", 4999) ?: 4999)
        )
        val packsObj = root.optJSONObject("creditPacks")
        val creditPacks = if (packsObj != null) {
            linkedMapOf<String, Int>().apply {
                val keys = packsObj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val v = packsObj.optInt(k, 0)
                    if (v > 0) put(k, v)
                }
            }.ifEmpty { NeonPayWalletSnapshot.DEFAULT_CREDIT_PACKS }
        } else {
            NeonPayWalletSnapshot.DEFAULT_CREDIT_PACKS
        }
        val txArray = root.optJSONArray("transactions") ?: JSONArray()
        val transactions = buildList {
            for (i in 0 until txArray.length()) {
                val item = txArray.optJSONObject(i) ?: continue
                add(parseTransaction(item))
            }
        }
        val reqArray = root.optJSONArray("fundingRequests") ?: JSONArray()
        val fundingRequests = buildList {
            for (i in 0 until reqArray.length()) {
                val item = reqArray.optJSONObject(i) ?: continue
                add(parseFundingRequest(item))
            }
        }
        return NeonPayWalletSnapshot(
            accountKey = root.optString("accountKey", "").trim(),
            balanceCents = root.optInt("balanceCents", 0).coerceAtLeast(0),
            currency = root.optString("currency", "USD").trim().ifEmpty { "USD" },
            planPricesCents = planPrices,
            creditPacksCents = creditPacks,
            transactions = transactions,
            fundingRequests = fundingRequests
        )
    }

    private fun parseFundingRequest(obj: JSONObject): NeonPayFundingRequest = NeonPayFundingRequest(
        requestId = obj.optString("requestId", "").trim(),
        accountKey = obj.optString("accountKey", "").trim(),
        amountCents = obj.optInt("amountCents", 0).coerceAtLeast(0),
        referenceCode = obj.optString("referenceCode", "").trim(),
        note = obj.optString("note", "").trim(),
        status = obj.optString("status", "PENDING").trim().uppercase(),
        createdAtIso = obj.optString("createdAtIso", "").trim(),
        resolvedAtIso = obj.optString("resolvedAtIso", "").trim()
    )

    private fun parseTransaction(obj: JSONObject): NeonPayTransaction = NeonPayTransaction(
        txId = obj.optString("txId", "").trim(),
        type = obj.optString("type", "DEBIT").trim().uppercase(),
        amountCents = obj.optInt("amountCents", 0).coerceAtLeast(0),
        balanceAfterCents = obj.optInt("balanceAfterCents", 0).coerceAtLeast(0),
        description = obj.optString("description", "").trim(),
        receipt = obj.optString("receipt", "").trim(),
        createdAtIso = obj.optString("createdAtIso", "").trim()
    )
}
