package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ReceiptLong
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AirplanemodeActive
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.CreditCard
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material.icons.outlined.ShoppingBag
import androidx.compose.material.icons.outlined.Verified
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.ai.ExternalAiHandoff
import com.example.model.CartItem
import com.example.model.NeonMembershipTier
import com.example.model.NeonOrderReceipt
import com.example.model.NeonProduct
import com.example.model.NeonShopCategory
import com.example.model.NeonShopperState
import com.example.model.SavedCard
import com.example.travel.AirlineDirectory
import com.example.travel.FlightSearchRequest
import com.example.travel.HostedCheckoutSession
import com.example.travel.LiveFlightCheckoutUiState
import com.example.travel.LiveFlightOffer
import com.example.travel.LiveFlightSearchUiState
import com.example.travel.TravelerDetails
import com.example.ui.components.LiveFlightBookingCard
import com.example.ui.components.NeonCheckoutPane
import com.example.ui.components.NeonEngineBadge
import com.example.ui.components.NeonErrorBanner
import com.example.ui.components.NeonFlightBuilderCard
import com.example.ui.components.NeonPayAnythingComposerCard
import com.example.ui.components.NeonReceiptCard
import com.example.ui.components.formatNeonPrice
import com.example.ui.theme.CyberSurface
import com.example.ui.theme.CyberSurfaceElevated
import com.example.ui.theme.CyberSurfaceHigh
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.MistSlate
import com.example.ui.theme.NeonCoral
import com.example.ui.theme.NeonCyan
import com.example.ui.theme.NeonMagenta
import com.example.ui.theme.NeonMint
import com.example.ui.theme.ObsidianVoid
import com.example.ui.theme.StarlightWhite
import com.example.ui.theme.SubtleOutline
import com.example.ui.theme.Ultraviolet

private val neonQuickQueries = listOf(
    "Neon AI Ultra membership",
    "Flight to Tokyo + pass",
    "Pay fiber & electric bills"
)

private enum class QuickComposerMode {
    NONE,
    CUSTOM_BILL,
    CUSTOM_FLIGHT
}

@Composable
fun NeonShopScreen(
    catalog: List<NeonProduct>,
    selectedCategory: NeonShopCategory,
    membershipTier: NeonMembershipTier,
    cartItems: List<CartItem>,
    savedCards: List<SavedCard>,
    selectedCardId: String?,
    isCheckoutOpen: Boolean,
    orderReceipts: List<NeonOrderReceipt>,
    shopQuery: String,
    shopperState: NeonShopperState,
    onSelectCategory: (NeonShopCategory) -> Unit,
    onQueryChange: (String) -> Unit,
    onAskShopper: (String?) -> Unit,
    onAddRecommended: (List<String>) -> Unit,
    onAddToCart: (NeonProduct) -> Unit,
    onAddCustomPayment: (String, String, Int) -> Unit,
    onAddCustomFlight: (String, String, String, String, String, Int, String) -> Unit,
    onSaveBookedTicket: (String, String, String, String, String, String, String, String, String) -> Unit,
    onUpdateCartQuantity: (String, Int) -> Unit,
    onSelectSavedCard: (String) -> Unit,
    onOpenCardsTab: () -> Unit,
    onOpenCheckout: (Boolean) -> Unit,
    onCompleteCheckout: () -> Boolean,
    onPurchaseCompleted: (String) -> Unit,
    isLiveFlightBackendConfigured: Boolean = false,
    liveFlightSearchState: LiveFlightSearchUiState = LiveFlightSearchUiState.Idle,
    selectedLiveOffer: LiveFlightOffer? = null,
    liveFlightCheckoutState: LiveFlightCheckoutUiState = LiveFlightCheckoutUiState.Idle,
    onSearchLiveFlights: (FlightSearchRequest) -> Unit = {},
    onSelectLiveOffer: (LiveFlightOffer?) -> Unit = {},
    onStartLiveCheckout: (LiveFlightOffer, TravelerDetails, (HostedCheckoutSession) -> Unit) -> Unit = { _, _, _ -> },
    onVerifyLiveOrder: () -> Unit = {},
    onDismissLiveCheckoutState: () -> Unit = {},
    hasBackendSession: Boolean = false,
    isStartingSubscription: Boolean = false,
    neonPayWalletState: com.example.commerce.NeonPayWalletUiState = com.example.commerce.NeonPayWalletUiState.SignedOut,
    onPayWithNeonPaySubscription: (NeonMembershipTier) -> Unit = {},
    onCompleteNeonPayCheckout: () -> Unit = {},
    playBillingState: com.example.commerce.PlayBillingUiState = com.example.commerce.PlayBillingUiState.Idle,
    onLaunchGooglePlaySubscription: (NeonMembershipTier) -> Unit = {},
    onRestoreGooglePlayPurchases: () -> Unit = {},
    onOpenAccountSettings: () -> Unit = {},
    onOpenTravelHub: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    BackHandler(enabled = isCheckoutOpen) {
        onOpenCheckout(false)
    }

    var quickComposer by remember { mutableStateOf(QuickComposerMode.NONE) }

    val totalCount = remember(cartItems) { cartItems.sumOf { it.quantity } }
    val totalCents = remember(cartItems) { cartItems.sumOf { it.product.priceCents * it.quantity } }
    val cartQtyById = remember(cartItems) { cartItems.associate { it.product.id to it.quantity } }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        if (isCheckoutOpen && cartItems.isNotEmpty()) {
            NeonCheckoutPane(
                cartItems = cartItems,
                totalCents = totalCents,
                savedCards = savedCards,
                selectedCardId = selectedCardId,
                hasBackendSession = hasBackendSession,
                isProcessingPayment = isStartingSubscription,
                neonPayWalletState = neonPayWalletState,
                onPayWithNeonPay = onCompleteNeonPayCheckout,
                onBack = { onOpenCheckout(false) },
                onSelectCard = onSelectSavedCard,
                onOpenCardsTab = onOpenCardsTab,
                onUpdateQuantity = onUpdateCartQuantity,
                onCompleteCheckout = onCompleteCheckout,
                onPurchaseCompleted = onPurchaseCompleted,
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 840.dp)
            )
        } else {
            val filteredCatalog = remember(catalog, selectedCategory) {
                if (selectedCategory == NeonShopCategory.ALL) catalog
                else catalog.filter { it.category == selectedCategory }
            }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 840.dp)
            ) {
                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.ShoppingBag,
                                    contentDescription = null,
                                    tint = NeonCyan,
                                    modifier = Modifier.size(22.dp)
                                )
                                Text(
                                    text = stringResource(R.string.neon_shop_title),
                                    style = MaterialTheme.typography.headlineMedium,
                                    color = StarlightWhite
                                )
                            }
                            Text(
                                text = stringResource(R.string.neon_shop_subtitle),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MistSlate
                            )
                        }
                    }

                    item {
                        Gemini4NeonShopHeroCard(
                            membershipTier = membershipTier,
                            onOpenCardsTab = onOpenCardsTab
                        )
                    }

                    item(key = "subscription_checkout_card") {
                        val readyOffers = (playBillingState as? com.example.commerce.PlayBillingUiState.Ready)?.offers.orEmpty()
                        val proPlayPrice = readyOffers[NeonMembershipTier.PRO]?.formattedPrice.orEmpty()
                        val ultraPlayPrice = readyOffers[NeonMembershipTier.ULTRA]?.formattedPrice.orEmpty()
                        val readyWallet = (neonPayWalletState as? com.example.commerce.NeonPayWalletUiState.Ready)?.snapshot
                        val walletBalanceLabel = readyWallet?.let { formatNeonPrice(it.balanceCents) } ?: "$0.00"
                        val neonPayProCents = readyWallet?.planPricesCents?.get(NeonMembershipTier.PRO) ?: 1999
                        val neonPayUltraCents = readyWallet?.planPricesCents?.get(NeonMembershipTier.ULTRA) ?: 4999

                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = CyberSurfaceElevated.copy(alpha = 0.94f),
                            border = BorderStroke(1.dp, NeonMint.copy(alpha = 0.55f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("neon_pay_subscription_card")
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = if (readyOffers.isNotEmpty()) "MEMBERSHIP • NEON PAY & PLAY" else "MEMBERSHIP • NEON PAY",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = NeonMint
                                    )
                                    Surface(
                                        shape = RoundedCornerShape(50),
                                        color = NeonCyan.copy(alpha = 0.14f),
                                        border = BorderStroke(1.dp, NeonCyan.copy(alpha = 0.45f)),
                                        modifier = Modifier
                                            .minimumInteractiveComponentSize()
                                            .clickable(onClick = onOpenCardsTab)
                                            .testTag("shop_neon_pay_balance_chip")
                                    ) {
                                        Text(
                                            text = if (hasBackendSession) "Neon Pay $walletBalanceLabel" else "Zero Credentials",
                                            style = MaterialTheme.typography.labelSmall.copy(
                                                fontFamily = JetBrainsMonoFontFamily
                                            ),
                                            color = NeonCyan,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                        )
                                    }
                                }
                                Text(
                                    text = when {
                                        !hasBackendSession ->
                                            "First-party Neon Pay works with zero external credentials and zero third-party payment processors. Sign in with Google to access your Neon Pay wallet and plans."
                                        !isLiveFlightBackendConfigured ->
                                            "Connect your HTTPS backend in Controls → Backend to charge your Neon Pay wallet."
                                        else ->
                                            "Pay instantly from your Neon Pay wallet using vouchers, in-app top-up requests, or P2P transfers in the Wallet tab — no external payment processor keys required."
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MistSlate
                                )
                                if (hasBackendSession) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Button(
                                            onClick = { onPayWithNeonPaySubscription(NeonMembershipTier.PRO) },
                                            enabled = !isStartingSubscription && membershipTier == NeonMembershipTier.FREE,
                                            colors = ButtonDefaults.buttonColors(
                                                containerColor = NeonMint,
                                                contentColor = ObsidianVoid
                                            ),
                                            modifier = Modifier
                                                .weight(1f)
                                                .height(48.dp)
                                                .testTag("neon_pay_subscribe_pro_button")
                                        ) {
                                            Text(
                                                when (membershipTier) {
                                                    NeonMembershipTier.PRO -> "PRO Active"
                                                    NeonMembershipTier.ULTRA -> "Included"
                                                    NeonMembershipTier.FREE -> "Neon Pay PRO • ${formatNeonPrice(neonPayProCents)}"
                                                }
                                            )
                                        }
                                        OutlinedButton(
                                            onClick = { onPayWithNeonPaySubscription(NeonMembershipTier.ULTRA) },
                                            enabled = !isStartingSubscription && membershipTier != NeonMembershipTier.ULTRA,
                                            border = BorderStroke(1.dp, NeonCyan),
                                            modifier = Modifier
                                                .weight(1f)
                                                .height(48.dp)
                                                .testTag("neon_pay_subscribe_ultra_button")
                                        ) {
                                            Text(
                                                if (membershipTier == NeonMembershipTier.ULTRA) {
                                                    "ULTRA Active"
                                                } else {
                                                    "Neon Pay ULTRA • ${formatNeonPrice(neonPayUltraCents)}"
                                                },
                                                color = NeonCyan
                                            )
                                        }
                                    }
                                    if (readyOffers.isNotEmpty()) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            OutlinedButton(
                                                onClick = { onLaunchGooglePlaySubscription(NeonMembershipTier.PRO) },
                                                enabled = !isStartingSubscription &&
                                                    membershipTier == NeonMembershipTier.FREE &&
                                                    readyOffers.containsKey(NeonMembershipTier.PRO),
                                                border = BorderStroke(1.dp, SubtleOutline),
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .height(48.dp)
                                                    .testTag("google_play_subscribe_pro_button")
                                            ) {
                                                Text(
                                                    if (proPlayPrice.isNotEmpty()) "Play PRO • $proPlayPrice" else "Google Play PRO",
                                                    color = StarlightWhite
                                                )
                                            }
                                            OutlinedButton(
                                                onClick = { onLaunchGooglePlaySubscription(NeonMembershipTier.ULTRA) },
                                                enabled = !isStartingSubscription &&
                                                    membershipTier != NeonMembershipTier.ULTRA &&
                                                    readyOffers.containsKey(NeonMembershipTier.ULTRA),
                                                border = BorderStroke(1.dp, SubtleOutline),
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .height(48.dp)
                                                    .testTag("google_play_subscribe_ultra_button")
                                            ) {
                                                Text(
                                                    if (ultraPlayPrice.isNotEmpty()) "Play ULTRA • $ultraPlayPrice" else "Google Play ULTRA",
                                                    color = StarlightWhite
                                                )
                                            }
                                        }
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            OutlinedButton(
                                                onClick = onOpenCardsTab,
                                                border = BorderStroke(1.dp, NeonCyan.copy(alpha = 0.55f)),
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .height(48.dp)
                                                    .testTag("shop_open_neon_pay_wallet_button")
                                            ) {
                                                Text("Top Up / Voucher", color = NeonCyan)
                                            }
                                            OutlinedButton(
                                                onClick = onRestoreGooglePlayPurchases,
                                                enabled = !isStartingSubscription,
                                                border = BorderStroke(1.dp, SubtleOutline),
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .height(48.dp)
                                                    .testTag("google_play_restore_button")
                                            ) {
                                                Text("Restore Play", color = StarlightWhite)
                                            }
                                        }
                                    } else {
                                        OutlinedButton(
                                            onClick = onOpenCardsTab,
                                            border = BorderStroke(1.dp, NeonCyan.copy(alpha = 0.55f)),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(48.dp)
                                                .testTag("shop_open_neon_pay_wallet_button")
                                        ) {
                                            Text("Open Neon Pay Wallet (Top Up / Vouchers)", color = NeonCyan)
                                        }
                                    }
                                } else {
                                    OutlinedButton(
                                        onClick = onOpenAccountSettings,
                                        border = BorderStroke(1.dp, NeonCyan),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(48.dp)
                                            .testTag("shop_open_account_settings_button")
                                    ) {
                                        Text("Sign in with Google", color = NeonCyan)
                                    }
                                }
                            }
                        }
                    }

                    item {
                        NeonShopperCard(
                            query = shopQuery,
                            state = shopperState,
                            catalog = catalog,
                            onQueryChange = onQueryChange,
                            onAsk = onAskShopper,
                            onAddRecommended = onAddRecommended
                        )
                    }

                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(
                                text = "DIGITAL CATALOG • MEMBERSHIP, BILLS & FLIGHTS",
                                style = MaterialTheme.typography.labelMedium,
                                color = NeonCyan
                            )
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(NeonShopCategory.entries) { category ->
                                    val isSelected = category == selectedCategory
                                    FilterChip(
                                        selected = isSelected,
                                        onClick = { onSelectCategory(category) },
                                        label = {
                                            Text(
                                                text = category.label,
                                                style = MaterialTheme.typography.labelLarge
                                            )
                                        },
                                        colors = FilterChipDefaults.filterChipColors(
                                            containerColor = CyberSurfaceElevated.copy(alpha = 0.85f),
                                            labelColor = MistSlate,
                                            selectedContainerColor = NeonCyan.copy(alpha = 0.16f),
                                            selectedLabelColor = NeonCyan
                                        ),
                                        border = FilterChipDefaults.filterChipBorder(
                                            enabled = true,
                                            selected = isSelected,
                                            borderColor = SubtleOutline,
                                            selectedBorderColor = NeonCyan.copy(alpha = 0.7f)
                                        ),
                                        modifier = Modifier.testTag("shop_category_${category.name.lowercase()}")
                                    )
                                }
                            }

                            if (selectedCategory == NeonShopCategory.ALL) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    OutlinedButton(
                                        onClick = {
                                            quickComposer = if (quickComposer == QuickComposerMode.CUSTOM_BILL) {
                                                QuickComposerMode.NONE
                                            } else {
                                                QuickComposerMode.CUSTOM_BILL
                                            }
                                        },
                                        border = BorderStroke(
                                            1.dp,
                                            if (quickComposer == QuickComposerMode.CUSTOM_BILL) NeonMint else SubtleOutline
                                        ),
                                        colors = ButtonDefaults.outlinedButtonColors(
                                            contentColor = if (quickComposer == QuickComposerMode.CUSTOM_BILL) NeonMint else MistSlate
                                        ),
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(48.dp)
                                            .testTag("toggle_custom_bill_button")
                                    ) {
                                        Text("Pay Any Bill")
                                    }

                                    OutlinedButton(
                                        onClick = {
                                            quickComposer = if (quickComposer == QuickComposerMode.CUSTOM_FLIGHT) {
                                                QuickComposerMode.NONE
                                            } else {
                                                QuickComposerMode.CUSTOM_FLIGHT
                                            }
                                        },
                                        border = BorderStroke(
                                            1.dp,
                                            if (quickComposer == QuickComposerMode.CUSTOM_FLIGHT) NeonCyan else SubtleOutline
                                        ),
                                        colors = ButtonDefaults.outlinedButtonColors(
                                            contentColor = if (quickComposer == QuickComposerMode.CUSTOM_FLIGHT) NeonCyan else MistSlate
                                        ),
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(48.dp)
                                            .testTag("toggle_custom_flight_button")
                                    ) {
                                        Text("Book Flight Pass")
                                    }
                                }
                            }
                        }
                    }

                    if (selectedCategory == NeonShopCategory.BILLS ||
                        (selectedCategory == NeonShopCategory.ALL && quickComposer == QuickComposerMode.CUSTOM_BILL)
                    ) {
                        item(key = "custom_bill_composer") {
                            NeonPayAnythingComposerCard(onAddCustomPayment = onAddCustomPayment)
                        }
                    }

                    if (selectedCategory == NeonShopCategory.FLIGHTS ||
                        (selectedCategory == NeonShopCategory.ALL && quickComposer == QuickComposerMode.CUSTOM_FLIGHT)
                    ) {
                        item(key = "open_neon_travel_hub_cta") {
                            Button(
                                onClick = onOpenTravelHub,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = NeonCyan,
                                    contentColor = ObsidianVoid
                                ),
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("shop_open_neon_travel_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.AirplanemodeActive,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = stringResource(R.string.open_neon_travel),
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                        item(key = "live_flight_booking_card") {
                            LiveFlightBookingCard(
                                isBackendConfigured = isLiveFlightBackendConfigured,
                                searchState = liveFlightSearchState,
                                selectedOffer = selectedLiveOffer,
                                checkoutState = liveFlightCheckoutState,
                                onSearchOffers = onSearchLiveFlights,
                                onSelectOffer = onSelectLiveOffer,
                                onStartCheckout = onStartLiveCheckout,
                                onVerifyOrder = onVerifyLiveOrder,
                                onDismissCheckoutState = onDismissLiveCheckoutState,
                                onFeedback = onPurchaseCompleted
                            )
                        }
                        item(key = "custom_flight_composer") {
                            NeonFlightBuilderCard(
                                onAddCustomFlight = onAddCustomFlight,
                                onSaveBookedTicket = onSaveBookedTicket
                            )
                        }
                    }

                    items(filteredCatalog, key = { it.id }) { product ->
                        val unlockedAlready = product.membershipTier != null &&
                            membershipTier.ordinal >= product.membershipTier.ordinal
                        NeonProductCard(
                            product = product,
                            quantityInCart = cartQtyById[product.id] ?: 0,
                            isActiveMembership = unlockedAlready,
                            onAdd = { onAddToCart(product) },
                            onDelta = { delta -> onUpdateCartQuantity(product.id, delta) }
                        )
                    }

                    if (orderReceipts.isNotEmpty()) {
                        item {
                            Text(
                                text = "RECEIPTS & FLIGHT TICKETS",
                                style = MaterialTheme.typography.labelMedium,
                                color = NeonMint,
                                modifier = Modifier.padding(top = 4.dp)
                            )
                        }
                        items(orderReceipts, key = { it.orderId }) { receipt ->
                            NeonReceiptCard(receipt = receipt)
                        }
                    }

                    item { Spacer(modifier = Modifier.height(8.dp)) }
                }

                if (totalCount > 0) {
                    Surface(
                        color = CyberSurfaceElevated.copy(alpha = 0.96f),
                        border = BorderStroke(
                            1.dp,
                            Brush.horizontalGradient(listOf(NeonCyan.copy(alpha = 0.65f), NeonMagenta.copy(alpha = 0.65f)))
                        ),
                        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column {
                                Text(
                                    text = "$totalCount item${if (totalCount == 1) "" else "s"} in Neon Bag",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = StarlightWhite
                                )
                                Text(
                                    text = formatNeonPrice(totalCents),
                                    style = MaterialTheme.typography.titleMedium.copy(
                                        fontFamily = JetBrainsMonoFontFamily
                                    ),
                                    color = NeonCyan
                                )
                            }
                            Button(
                                onClick = { onOpenCheckout(true) },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = NeonCyan,
                                    contentColor = ObsidianVoid
                                ),
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .height(48.dp)
                                    .testTag("open_neon_checkout_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.CreditCard,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(stringResource(R.string.neon_checkout))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Gemini4NeonShopHeroCard(
    membershipTier: NeonMembershipTier,
    onOpenCardsTab: () -> Unit
) {
    val tierAccent = when (membershipTier) {
        NeonMembershipTier.FREE -> MistSlate
        NeonMembershipTier.PRO -> NeonCyan
        NeonMembershipTier.ULTRA -> NeonMagenta
    }
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = CyberSurfaceElevated.copy(alpha = 0.92f),
        border = BorderStroke(
            1.dp,
            Brush.linearGradient(
                listOf(NeonCyan.copy(alpha = 0.7f), Ultraviolet.copy(alpha = 0.55f), NeonMagenta.copy(alpha = 0.65f))
            )
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            Image(
                painter = painterResource(id = R.drawable.img_neon_hero_1797298814272),
                contentDescription = stringResource(R.string.cd_hero_banner),
                contentScale = ContentScale.Crop,
                modifier = Modifier.matchParentSize()
            )
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                ObsidianVoid.copy(alpha = 0.52f),
                                ObsidianVoid.copy(alpha = 0.92f)
                            )
                        )
                    )
            )
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = ObsidianVoid.copy(alpha = 0.78f),
                        border = BorderStroke(1.dp, NeonCyan.copy(alpha = 0.65f))
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.AutoAwesome,
                                contentDescription = null,
                                tint = NeonCyan,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = "GEMINI 4 NEON STOREFRONT",
                                style = MaterialTheme.typography.labelSmall,
                                color = NeonCyan
                            )
                        }
                    }

                    Surface(
                        shape = RoundedCornerShape(50),
                        color = tierAccent.copy(alpha = 0.14f),
                        border = BorderStroke(1.dp, tierAccent.copy(alpha = 0.55f))
                    ) {
                        Text(
                            text = membershipTier.badge,
                            style = MaterialTheme.typography.labelSmall,
                            color = tierAccent,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "Neon Membership, Bills & Flights",
                        style = MaterialTheme.typography.headlineSmall,
                        color = StarlightWhite
                    )
                    Text(
                        text = membershipTier.perkSummary,
                        style = MaterialTheme.typography.bodySmall,
                        color = MistSlate
                    )
                }

                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = CyberSurface.copy(alpha = 0.88f),
                    border = BorderStroke(1.dp, NeonCyan.copy(alpha = 0.35f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(onClick = onOpenCardsTab)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.CreditCard,
                                contentDescription = null,
                                tint = NeonMint,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = "Manage & validate payment cards in the Cards section",
                                style = MaterialTheme.typography.labelSmall,
                                color = NeonMint
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NeonShopperCard(
    query: String,
    state: NeonShopperState,
    catalog: List<NeonProduct>,
    onQueryChange: (String) -> Unit,
    onAsk: (String?) -> Unit,
    onAddRecommended: (List<String>) -> Unit
) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = CyberSurfaceElevated.copy(alpha = 0.92f),
        border = BorderStroke(
            1.dp,
            Brush.linearGradient(listOf(NeonCyan.copy(alpha = 0.55f), NeonMagenta.copy(alpha = 0.45f)))
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "GEMINI 4 NEON PERSONAL SHOPPER",
                style = MaterialTheme.typography.labelMedium,
                color = NeonCyan
            )

            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(neonQuickQueries) { suggestion ->
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = CyberSurface,
                        border = BorderStroke(1.dp, NeonCyan.copy(alpha = 0.38f)),
                        modifier = Modifier.clickable(enabled = state !is NeonShopperState.Loading) {
                            onAsk(suggestion)
                        }
                    ) {
                        Text(
                            text = suggestion,
                            style = MaterialTheme.typography.labelMedium,
                            color = NeonCyan,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                        )
                    }
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    placeholder = {
                        Text(
                            text = stringResource(R.string.neon_shopper_hint),
                            color = MistSlate.copy(alpha = 0.7f),
                            style = MaterialTheme.typography.bodySmall
                        )
                    },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = NeonCyan,
                        unfocusedBorderColor = SubtleOutline,
                        focusedTextColor = StarlightWhite,
                        unfocusedTextColor = StarlightWhite,
                        cursorColor = NeonCyan
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("neon_shopper_input")
                )

                val isLoading = state is NeonShopperState.Loading
                Button(
                    onClick = { onAsk(null) },
                    enabled = !isLoading && query.isNotBlank(),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = NeonCyan,
                        contentColor = ObsidianVoid,
                        disabledContainerColor = CyberSurfaceHigh,
                        disabledContentColor = MistSlate
                    ),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .height(52.dp)
                        .testTag("neon_ask_shopper_button")
                ) {
                    if (isLoading) {
                        CircularProgressIndicator(
                            color = ObsidianVoid,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(18.dp)
                        )
                    } else {
                        Text(stringResource(R.string.neon_ask_shopper))
                    }
                }
            }

            when (state) {
                NeonShopperState.Idle -> Unit
                NeonShopperState.Loading -> {
                    Text(
                        text = "Curating picks on Gemini 4 Neon (18s) with Gemini 4 Hydrogen (12s) backup…",
                        style = MaterialTheme.typography.bodySmall,
                        color = MistSlate
                    )
                }
                is NeonShopperState.Error -> {
                    NeonErrorBanner(
                        message = state.message,
                        canRetry = query.isNotBlank(),
                        onRetry = { onAsk(null) }
                    )
                }
                is NeonShopperState.Success -> {
                    val catalogLookup = catalog.associateBy { it.id }
                    val matchedNames = state.recommendedIds.mapNotNull { catalogLookup[it]?.name }
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = CyberSurface,
                        border = BorderStroke(1.dp, NeonCyan.copy(alpha = 0.45f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            NeonEngineBadge(
                                engineUsed = state.engineUsed,
                                fallbackTriggered = state.fallbackTriggered,
                                latencyMs = state.latencyMs
                            )
                            Text(
                                text = state.summary,
                                style = MaterialTheme.typography.bodyMedium,
                                color = StarlightWhite
                            )
                            if (matchedNames.isNotEmpty()) {
                                Text(
                                    text = "Picks: ${matchedNames.joinToString(" • ")}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = NeonCyan
                                )
                                OutlinedButton(
                                    onClick = { onAddRecommended(state.recommendedIds) },
                                    border = BorderStroke(1.dp, NeonMint),
                                    colors = ButtonDefaults.outlinedButtonColors(contentColor = NeonMint),
                                    modifier = Modifier
                                        .height(48.dp)
                                        .testTag("neon_add_recommended_button")
                                ) {
                                    Text("Add Recommended to Bag")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NeonProductCard(
    product: NeonProduct,
    quantityInCart: Int,
    isActiveMembership: Boolean,
    onAdd: () -> Unit,
    onDelta: (Int) -> Unit
) {
    val itemIcon = when (product.category) {
        NeonShopCategory.MEMBERSHIP -> Icons.Outlined.Verified
        NeonShopCategory.BILLS -> Icons.AutoMirrored.Outlined.ReceiptLong
        NeonShopCategory.FLIGHTS -> Icons.Outlined.AirplanemodeActive
        else -> Icons.Outlined.Bolt
    }

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = CyberSurfaceElevated.copy(alpha = 0.92f),
        border = BorderStroke(
            1.dp,
            when {
                isActiveMembership -> NeonMint.copy(alpha = 0.7f)
                quantityInCart > 0 -> NeonCyan.copy(alpha = 0.65f)
                else -> SubtleOutline
            }
        ),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("neon_product_${product.id}")
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(NeonCyan.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = itemIcon,
                    contentDescription = null,
                    tint = if (isActiveMembership) NeonMint else NeonCyan,
                    modifier = Modifier.size(20.dp)
                )
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = Ultraviolet.copy(alpha = 0.22f),
                        border = BorderStroke(1.dp, Ultraviolet.copy(alpha = 0.5f))
                    ) {
                        Text(
                            text = if (isActiveMembership) "ACTIVE" else product.badge,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isActiveMembership) NeonMint else NeonCyan,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                    Text(
                        text = formatNeonPrice(product.priceCents),
                        style = MaterialTheme.typography.titleSmall.copy(
                            fontFamily = JetBrainsMonoFontFamily
                        ),
                        color = NeonMint,
                        fontWeight = FontWeight.Bold
                    )
                }
                Text(
                    text = product.name,
                    style = MaterialTheme.typography.titleMedium,
                    color = StarlightWhite
                )
                Text(
                    text = product.subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MistSlate
                )
                val flight = product.flightDetails
                if (flight != null) {
                    val context = LocalContext.current
                    val carrier = AirlineDirectory.findByCode(flight.airlineCode)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                val url = AirlineDirectory.buildGoogleFlightsUrl(
                                    originCode = flight.originCode,
                                    destCode = flight.destCode,
                                    departureDate = flight.departureDate,
                                    cabinClass = flight.cabinClass,
                                    carrierCode = flight.airlineCode
                                )
                                ExternalAiHandoff.launchCustomTabOrBrowser(context, url)
                            },
                            border = BorderStroke(1.dp, NeonCyan.copy(alpha = 0.5f)),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = NeonCyan),
                            modifier = Modifier.height(48.dp)
                        ) {
                            Text("Live Search")
                        }
                        OutlinedButton(
                            onClick = { ExternalAiHandoff.launchCustomTabOrBrowser(context, carrier.bookingUrl) },
                            border = BorderStroke(1.dp, NeonMint.copy(alpha = 0.5f)),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = NeonMint),
                            modifier = Modifier.height(48.dp)
                        ) {
                            Text("Open ${carrier.code}")
                        }
                    }
                }
            }

            if (isActiveMembership) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = NeonMint.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, NeonMint.copy(alpha = 0.55f))
                ) {
                    Text(
                        text = "Unlocked",
                        style = MaterialTheme.typography.labelMedium,
                        color = NeonMint,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                    )
                }
            } else if (quantityInCart == 0) {
                Button(
                    onClick = onAdd,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = NeonCyan.copy(alpha = 0.16f),
                        contentColor = NeonCyan
                    ),
                    border = BorderStroke(1.dp, NeonCyan.copy(alpha = 0.65f)),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("add_product_${product.id}")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Add,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(stringResource(R.string.neon_add_to_bag))
                }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = { onDelta(-1) },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("dec_product_${product.id}")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Remove,
                            contentDescription = "Decrease quantity",
                            tint = NeonCoral
                        )
                    }
                    Text(
                        text = "$quantityInCart",
                        style = MaterialTheme.typography.titleSmall.copy(
                            fontFamily = JetBrainsMonoFontFamily
                        ),
                        color = StarlightWhite
                    )
                    IconButton(
                        onClick = { onDelta(1) },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("inc_product_${product.id}")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Add,
                            contentDescription = "Increase quantity",
                            tint = NeonCyan
                        )
                    }
                }
            }
        }
    }
}
