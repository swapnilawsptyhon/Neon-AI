package com.example.commerce

import android.app.Activity
import android.content.Context
import com.android.billingclient.api.AcknowledgePurchaseParams
import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.BillingClientStateListener
import com.android.billingclient.api.BillingFlowParams
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.ConsumeParams
import com.android.billingclient.api.PendingPurchasesParams
import com.android.billingclient.api.ProductDetails
import com.android.billingclient.api.Purchase
import com.android.billingclient.api.PurchasesUpdatedListener
import com.android.billingclient.api.QueryProductDetailsParams
import com.android.billingclient.api.QueryPurchasesParams
import com.example.model.NeonMembershipTier
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.security.MessageDigest

data class PlaySubscriptionOffer(
    val tier: NeonMembershipTier,
    val productId: String,
    val title: String,
    val formattedPrice: String,
    val offerToken: String,
    val productDetails: ProductDetails
)

data class PlayCreditPackOffer(
    val productId: String,
    val title: String,
    val formattedPrice: String,
    val productDetails: ProductDetails
)

sealed interface PlayBillingUiState {
    data object Idle : PlayBillingUiState
    data object Connecting : PlayBillingUiState
    data class Ready(
        val offers: Map<NeonMembershipTier, PlaySubscriptionOffer>,
        val creditPacks: Map<String, PlayCreditPackOffer> = emptyMap()
    ) : PlayBillingUiState
    data class Unavailable(val reason: String) : PlayBillingUiState
}

/**
 * First-party Google Play Billing Library 9.x client for `PRO`/`ULTRA` subscriptions
 * and Neon Pay consumable credit-pack top-ups.
 *
 * Security & trust boundary:
 * - Zero third-party payment processors and zero raw card collection.
 * - Never unlocks `PRO`/`ULTRA` or credits Neon Pay locally from Play callbacks alone;
 *   tokens are forwarded to `/v1/billing/google-play/verify` or `/v1/wallet/topup/google-play`.
 * - Calls `acknowledgePurchase` / `consumeAsync` only after the backend confirms verification.
 * - Sets `obfuscatedAccountId` to SHA-256(accountId) so the backend can reject token hijacking.
 */
class GooglePlayBillingManager(
    context: Context,
    private val proProductIdProvider: () -> String = { DEFAULT_PRO_PRODUCT_ID },
    private val ultraProductIdProvider: () -> String = { DEFAULT_ULTRA_PRODUCT_ID },
    private val onPurchaseReadyForVerification: (purchase: Purchase, onFinished: (shouldAcknowledge: Boolean) -> Unit) -> Unit,
    private val onCreditPackPurchaseReady: (purchase: Purchase, productId: String, onFinished: (shouldConsume: Boolean) -> Unit) -> Unit = { _, _, cb -> cb(false) },
    private val onUserMessage: (String) -> Unit
) : PurchasesUpdatedListener {

    private val appContext = context.applicationContext

    private val _uiState = MutableStateFlow<PlayBillingUiState>(PlayBillingUiState.Idle)
    val uiState: StateFlow<PlayBillingUiState> = _uiState.asStateFlow()

    @Volatile
    private var isDestroyed = false

    @Volatile
    private var latestSubs: Map<NeonMembershipTier, PlaySubscriptionOffer> = emptyMap()

    @Volatile
    private var latestCreditPacks: Map<String, PlayCreditPackOffer> = emptyMap()

    private val billingClient: BillingClient = BillingClient.newBuilder(appContext)
        .setListener(this)
        .enablePendingPurchases(
            PendingPurchasesParams.newBuilder()
                .enableOneTimeProducts()
                .enablePrepaidPlans()
                .build()
        )
        .enableAutoServiceReconnection()
        .build()

    fun startConnection() {
        if (isDestroyed) return
        if (billingClient.isReady) {
            querySubscriptionOffers()
            queryCreditPackOffers()
            restoreActiveSubscriptions()
            return
        }
        _uiState.value = PlayBillingUiState.Connecting
        runCatching {
            billingClient.startConnection(object : BillingClientStateListener {
                override fun onBillingSetupFinished(billingResult: BillingResult) {
                    if (isDestroyed) return
                    if (billingResult.responseCode == BillingClient.BillingResponseCode.OK) {
                        querySubscriptionOffers()
                        queryCreditPackOffers()
                        restoreActiveSubscriptions()
                    } else {
                        _uiState.value = PlayBillingUiState.Unavailable(
                            billingResult.debugMessage.ifBlank {
                                "Google Play Billing is unavailable on this device (code ${billingResult.responseCode})."
                            }
                        )
                    }
                }

                override fun onBillingServiceDisconnected() {
                    if (!isDestroyed) {
                        _uiState.value = PlayBillingUiState.Unavailable(
                            "Google Play Billing disconnected. Reconnecting automatically..."
                        )
                    }
                }
            })
        }.onFailure { ex ->
            _uiState.value = PlayBillingUiState.Unavailable(
                ex.localizedMessage ?: "Google Play Billing could not initialize on this device."
            )
        }
    }

    fun querySubscriptionOffers() {
        if (!billingClient.isReady || isDestroyed) return
        val proId = proProductIdProvider().trim().ifEmpty { DEFAULT_PRO_PRODUCT_ID }
        val ultraId = ultraProductIdProvider().trim().ifEmpty { DEFAULT_ULTRA_PRODUCT_ID }
        val productList = listOf(proId, ultraId).distinct().map { id ->
            QueryProductDetailsParams.Product.newBuilder()
                .setProductId(id)
                .setProductType(BillingClient.ProductType.SUBS)
                .build()
        }
        val params = QueryProductDetailsParams.newBuilder()
            .setProductList(productList)
            .build()
        billingClient.queryProductDetailsAsync(params) { billingResult, productDetailsResult ->
            if (isDestroyed) return@queryProductDetailsAsync
            if (billingResult.responseCode != BillingClient.BillingResponseCode.OK) {
                if (latestCreditPacks.isEmpty()) {
                    _uiState.value = PlayBillingUiState.Unavailable(
                        billingResult.debugMessage.ifBlank {
                            "Could not load Google Play subscription plans (code ${billingResult.responseCode})."
                        }
                    )
                }
                return@queryProductDetailsAsync
            }
            val map = linkedMapOf<NeonMembershipTier, PlaySubscriptionOffer>()
            val detailsList = productDetailsResult.productDetailsList
            for (details in detailsList) {
                val tier = when (details.productId) {
                    proId -> NeonMembershipTier.PRO
                    ultraId -> NeonMembershipTier.ULTRA
                    else -> continue
                }
                val firstOffer = details.subscriptionOfferDetails?.firstOrNull() ?: continue
                val formattedPrice = firstOffer.pricingPhases.pricingPhaseList
                    .lastOrNull()
                    ?.formattedPrice
                    .orEmpty()
                map[tier] = PlaySubscriptionOffer(
                    tier = tier,
                    productId = details.productId,
                    title = details.name,
                    formattedPrice = formattedPrice,
                    offerToken = firstOffer.offerToken,
                    productDetails = details
                )
            }
            latestSubs = map
            publishReadyOrUnavailable("Subscription products ($proId, $ultraId) are not published in Google Play Console yet.")
        }
    }

    fun queryCreditPackOffers() {
        if (!billingClient.isReady || isDestroyed) return
        val productList = DEFAULT_CREDIT_PACK_IDS.map { id ->
            QueryProductDetailsParams.Product.newBuilder()
                .setProductId(id)
                .setProductType(BillingClient.ProductType.INAPP)
                .build()
        }
        val params = QueryProductDetailsParams.newBuilder()
            .setProductList(productList)
            .build()
        billingClient.queryProductDetailsAsync(params) { billingResult, productDetailsResult ->
            if (isDestroyed || billingResult.responseCode != BillingClient.BillingResponseCode.OK) {
                return@queryProductDetailsAsync
            }
            val map = linkedMapOf<String, PlayCreditPackOffer>()
            for (details in productDetailsResult.productDetailsList) {
                if (details.productId !in DEFAULT_CREDIT_PACK_IDS) continue
                val price = details.oneTimePurchaseOfferDetails?.formattedPrice.orEmpty()
                map[details.productId] = PlayCreditPackOffer(
                    productId = details.productId,
                    title = details.name,
                    formattedPrice = price,
                    productDetails = details
                )
            }
            latestCreditPacks = map
            if (latestSubs.isNotEmpty() || latestCreditPacks.isNotEmpty()) {
                _uiState.value = PlayBillingUiState.Ready(
                    offers = latestSubs,
                    creditPacks = latestCreditPacks
                )
            }
        }
    }

    private fun publishReadyOrUnavailable(emptySubsReason: String) {
        if (latestSubs.isEmpty() && latestCreditPacks.isEmpty()) {
            _uiState.value = PlayBillingUiState.Unavailable(emptySubsReason)
        } else {
            _uiState.value = PlayBillingUiState.Ready(
                offers = latestSubs,
                creditPacks = latestCreditPacks
            )
        }
    }

    fun launchSubscriptionPurchase(
        activity: Activity,
        tier: NeonMembershipTier,
        accountId: String
    ): Boolean {
        val currentState = _uiState.value
        val offer = (currentState as? PlayBillingUiState.Ready)?.offers?.get(tier)
        if (!billingClient.isReady || offer == null) {
            onUserMessage(
                "Google Play plan for ${tier.name} is not available yet. Ensure the app is installed from Google Play with active subscription products."
            )
            return false
        }
        val productDetailsParams = BillingFlowParams.ProductDetailsParams.newBuilder()
            .setProductDetails(offer.productDetails)
            .setOfferToken(offer.offerToken)
            .build()
        val flowParams = BillingFlowParams.newBuilder()
            .setProductDetailsParamsList(listOf(productDetailsParams))
            .setObfuscatedAccountId(obfuscatedAccountIdFor(accountId))
            .build()
        val result = billingClient.launchBillingFlow(activity, flowParams)
        if (result.responseCode != BillingClient.BillingResponseCode.OK) {
            onUserMessage(
                result.debugMessage.ifBlank {
                    "Unable to launch Google Play checkout (code ${result.responseCode})."
                }
            )
            return false
        }
        return true
    }

    fun launchCreditPackPurchase(
        activity: Activity,
        productId: String,
        accountId: String
    ): Boolean {
        val currentState = _uiState.value
        val offer = (currentState as? PlayBillingUiState.Ready)?.creditPacks?.get(productId)
        if (!billingClient.isReady || offer == null) {
            onUserMessage(
                "Google Play Neon Pay top-up pack ($productId) is not published in Google Play Console yet."
            )
            return false
        }
        val productDetailsParams = BillingFlowParams.ProductDetailsParams.newBuilder()
            .setProductDetails(offer.productDetails)
            .build()
        val flowParams = BillingFlowParams.newBuilder()
            .setProductDetailsParamsList(listOf(productDetailsParams))
            .setObfuscatedAccountId(obfuscatedAccountIdFor(accountId))
            .build()
        val result = billingClient.launchBillingFlow(activity, flowParams)
        if (result.responseCode != BillingClient.BillingResponseCode.OK) {
            onUserMessage(
                result.debugMessage.ifBlank {
                    "Unable to launch Google Play top-up (code ${result.responseCode})."
                }
            )
            return false
        }
        return true
    }

    fun restoreActiveSubscriptions() {
        if (!billingClient.isReady || isDestroyed) return
        val subsParams = QueryPurchasesParams.newBuilder()
            .setProductType(BillingClient.ProductType.SUBS)
            .build()
        billingClient.queryPurchasesAsync(subsParams) { billingResult, purchases ->
            if (isDestroyed || billingResult.responseCode != BillingClient.BillingResponseCode.OK) return@queryPurchasesAsync
            for (purchase in purchases) {
                if (purchase.purchaseState == Purchase.PurchaseState.PURCHASED) {
                    routeVerifiedPurchase(purchase)
                }
            }
        }
        val inAppParams = QueryPurchasesParams.newBuilder()
            .setProductType(BillingClient.ProductType.INAPP)
            .build()
        billingClient.queryPurchasesAsync(inAppParams) { billingResult, purchases ->
            if (isDestroyed || billingResult.responseCode != BillingClient.BillingResponseCode.OK) return@queryPurchasesAsync
            for (purchase in purchases) {
                if (purchase.purchaseState == Purchase.PurchaseState.PURCHASED) {
                    routeVerifiedPurchase(purchase)
                }
            }
        }
    }

    override fun onPurchasesUpdated(billingResult: BillingResult, purchases: List<Purchase>?) {
        when (billingResult.responseCode) {
            BillingClient.BillingResponseCode.OK -> {
                if (purchases.isNullOrEmpty()) return
                for (purchase in purchases) {
                    when (purchase.purchaseState) {
                        Purchase.PurchaseState.PURCHASED -> routeVerifiedPurchase(purchase)
                        Purchase.PurchaseState.PENDING -> {
                            onUserMessage("Purchase is pending confirmation from Google Play.")
                        }
                        else -> Unit
                    }
                }
            }
            BillingClient.BillingResponseCode.USER_CANCELED -> {
                onUserMessage("Google Play purchase cancelled.")
            }
            BillingClient.BillingResponseCode.ITEM_ALREADY_OWNED -> {
                onUserMessage("Purchase already owned — syncing with Google Play...")
                restoreActiveSubscriptions()
            }
            else -> {
                onUserMessage(
                    billingResult.debugMessage.ifBlank {
                        "Google Play purchase could not complete (code ${billingResult.responseCode})."
                    }
                )
            }
        }
    }

    private fun routeVerifiedPurchase(purchase: Purchase) {
        val creditPackProductId = purchase.products.firstOrNull { it in DEFAULT_CREDIT_PACK_IDS }
        if (creditPackProductId != null) {
            onCreditPackPurchaseReady(purchase, creditPackProductId) { shouldConsume ->
                if (shouldConsume && billingClient.isReady && !isDestroyed) {
                    val consumeParams = ConsumeParams.newBuilder()
                        .setPurchaseToken(purchase.purchaseToken)
                        .build()
                    billingClient.consumeAsync(consumeParams) { consumeResult, _ ->
                        if (consumeResult.responseCode != BillingClient.BillingResponseCode.OK) {
                            onUserMessage("Top-up credited; Google Play consumption will sync automatically.")
                        }
                    }
                }
            }
            return
        }
        onPurchaseReadyForVerification(purchase) { shouldAcknowledge ->
            if (shouldAcknowledge && !purchase.isAcknowledged && billingClient.isReady && !isDestroyed) {
                val ackParams = AcknowledgePurchaseParams.newBuilder()
                    .setPurchaseToken(purchase.purchaseToken)
                    .build()
                billingClient.acknowledgePurchase(ackParams) { ackResult ->
                    if (ackResult.responseCode != BillingClient.BillingResponseCode.OK) {
                        onUserMessage("Subscription verified, acknowledgement will retry automatically.")
                    }
                }
            }
        }
    }

    fun endConnection() {
        isDestroyed = true
        runCatching { billingClient.endConnection() }
    }

    companion object {
        const val DEFAULT_PRO_PRODUCT_ID = "neon_pro_monthly"
        const val DEFAULT_ULTRA_PRODUCT_ID = "neon_ultra_monthly"
        val DEFAULT_CREDIT_PACK_IDS = listOf("neon_credits_10", "neon_credits_25", "neon_credits_50")

        /**
         * Matches `computeObfuscatedAccountId(accountId)` on the backend (`SHA-256` lowercase hex).
         */
        fun obfuscatedAccountIdFor(accountId: String): String {
            val digest = MessageDigest.getInstance("SHA-256")
                .digest(accountId.trim().toByteArray(Charsets.UTF_8))
            return digest.joinToString("") { "%02x".format(it) }
        }
    }
}
