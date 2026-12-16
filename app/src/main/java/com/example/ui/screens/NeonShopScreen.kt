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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ReceiptLong
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.CreditCard
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material.icons.outlined.ShoppingBag
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.commerce.CardNetwork
import com.example.commerce.CardValidator
import com.example.model.CartItem
import com.example.model.NeonOrderReceipt
import com.example.model.NeonProduct
import com.example.model.NeonShopCategory
import com.example.model.NeonShopperState
import com.example.ui.components.NeonEngineBadge
import com.example.ui.components.NeonErrorBanner
import com.example.ui.theme.CyberSurface
import com.example.ui.theme.CyberSurfaceElevated
import com.example.ui.theme.CyberSurfaceHigh
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.MistSlate
import com.example.ui.theme.NeonAmber
import com.example.ui.theme.NeonCoral
import com.example.ui.theme.NeonCyan
import com.example.ui.theme.NeonMagenta
import com.example.ui.theme.NeonMint
import com.example.ui.theme.ObsidianVoid
import com.example.ui.theme.StarlightWhite
import com.example.ui.theme.SubtleOutline
import com.example.ui.theme.Ultraviolet
import java.util.Locale

private val neonQuickQueries = listOf(
    "Late-night coding desk setup",
    "Gemini 4 Neon shaders & prompts",
    "Neon hardware & collectibles"
)

@Composable
fun NeonShopScreen(
    catalog: List<NeonProduct>,
    selectedCategory: NeonShopCategory,
    cartItems: List<CartItem>,
    isCheckoutOpen: Boolean,
    orderReceipts: List<NeonOrderReceipt>,
    shopQuery: String,
    shopperState: NeonShopperState,
    onSelectCategory: (NeonShopCategory) -> Unit,
    onQueryChange: (String) -> Unit,
    onAskShopper: (String?) -> Unit,
    onAddRecommended: (List<String>) -> Unit,
    onAddToCart: (NeonProduct) -> Unit,
    onUpdateCartQuantity: (String, Int) -> Unit,
    onOpenCheckout: (Boolean) -> Unit,
    onCompleteCheckout: (String, String, String, String) -> Boolean,
    onPurchaseCompleted: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    BackHandler(enabled = isCheckoutOpen) {
        onOpenCheckout(false)
    }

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
                onBack = { onOpenCheckout(false) },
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
                    // Page Title matching EngineMonitorScreen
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

                    // Gemini 4 Neon Flagship Hero Card (matching Gemini 4 Neon page aesthetic)
                    item {
                        Gemini4NeonShopHeroCard()
                    }

                    // Gemini 4 Neon AI Personal Shopper Card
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

                    // Section header + Category chips
                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(
                                text = "NEON CATALOG",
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
                        }
                    }

                    items(filteredCatalog, key = { it.id }) { product ->
                        NeonProductCard(
                            product = product,
                            quantityInCart = cartQtyById[product.id] ?: 0,
                            onAdd = { onAddToCart(product) },
                            onDelta = { delta -> onUpdateCartQuantity(product.id, delta) }
                        )
                    }

                    if (orderReceipts.isNotEmpty()) {
                        item {
                            Text(
                                text = "NEON ORDER TELEMETRY",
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
                                    text = formatPrice(totalCents),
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
private fun Gemini4NeonShopHeroCard() {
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
                modifier = Modifier
                    .matchParentSize()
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
                                text = "GEMINI 4 NEON FLAGSHIP",
                                style = MaterialTheme.typography.labelSmall,
                                color = NeonCyan
                            )
                        }
                    }

                    Surface(
                        shape = RoundedCornerShape(50),
                        color = NeonMint.copy(alpha = 0.14f),
                        border = BorderStroke(1.dp, NeonMint.copy(alpha = 0.5f))
                    ) {
                        Text(
                            text = "BIN/IIN • NO LUHN",
                            style = MaterialTheme.typography.labelSmall,
                            color = NeonMint,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "Neon Core Hardware & Neural Packs",
                        style = MaterialTheme.typography.headlineSmall,
                        color = StarlightWhite
                    )
                    Text(
                        text = "Powered by gemini-4-neon (55s) with gemini-4-hydrogen (1m) backup failover.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MistSlate
                    )
                }

                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = CyberSurface.copy(alpha = 0.88f),
                    border = BorderStroke(1.dp, NeonCyan.copy(alpha = 0.35f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Memory,
                            contentDescription = null,
                            tint = NeonMint,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = "gemini-4-neon • ThinkingLevel.LOW • Active Storefront Core",
                            style = MaterialTheme.typography.labelSmall,
                            color = NeonMint
                        )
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
                        text = "Curating picks on Gemini 4 Neon (55s) with Gemini 4 Hydrogen (1m) backup…",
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
    onAdd: () -> Unit,
    onDelta: (Int) -> Unit
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = CyberSurfaceElevated.copy(alpha = 0.92f),
        border = BorderStroke(
            1.dp,
            if (quantityInCart > 0) NeonCyan.copy(alpha = 0.65f) else SubtleOutline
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
                    imageVector = if (product.category == NeonShopCategory.GEAR) {
                        Icons.Outlined.Memory
                    } else {
                        Icons.Outlined.Bolt
                    },
                    contentDescription = null,
                    tint = NeonCyan,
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
                            text = product.badge,
                            style = MaterialTheme.typography.labelSmall,
                            color = NeonCyan,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                    Text(
                        text = formatPrice(product.priceCents),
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
            }

            if (quantityInCart == 0) {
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

@Composable
private fun NeonCheckoutPane(
    cartItems: List<CartItem>,
    totalCents: Int,
    onBack: () -> Unit,
    onUpdateQuantity: (String, Int) -> Unit,
    onCompleteCheckout: (String, String, String, String) -> Boolean,
    onPurchaseCompleted: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    var cardholderName by remember { mutableStateOf("") }
    var cardNumber by remember { mutableStateOf("") }
    var expiry by remember { mutableStateOf("") }
    var cvc by remember { mutableStateOf("") }
    var submittedError by remember { mutableStateOf<String?>(null) }

    val validation = remember(cardholderName, cardNumber, expiry, cvc) {
        CardValidator.validate(
            cardholderName = cardholderName,
            cardNumberInput = cardNumber,
            expiryInput = expiry,
            cvcInput = cvc
        )
    }

    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("checkout_back_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "Back to Neon Shop",
                        tint = NeonCyan
                    )
                }
                Column {
                    Text(
                        text = "Neon Checkout & Card Validator",
                        style = MaterialTheme.typography.headlineSmall,
                        color = StarlightWhite
                    )
                    Text(
                        text = "Demo checkout • BIN/IIN & structure check (No Luhn check)",
                        style = MaterialTheme.typography.bodySmall,
                        color = NeonAmber
                    )
                }
            }
        }

        // Order Bag Summary
        item {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = CyberSurfaceElevated.copy(alpha = 0.92f),
                border = BorderStroke(1.dp, SubtleOutline),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "NEON BAG SUMMARY",
                        style = MaterialTheme.typography.labelMedium,
                        color = NeonCyan
                    )
                    cartItems.forEach { item ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = item.product.name,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = StarlightWhite
                                )
                                Text(
                                    text = "${item.quantity} × ${formatPrice(item.product.priceCents)}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MistSlate
                                )
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconButton(
                                    onClick = { onUpdateQuantity(item.product.id, -1) },
                                    modifier = Modifier.minimumInteractiveComponentSize()
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Remove,
                                        contentDescription = "Remove one",
                                        tint = NeonCoral
                                    )
                                }
                                IconButton(
                                    onClick = { onUpdateQuantity(item.product.id, 1) },
                                    modifier = Modifier.minimumInteractiveComponentSize()
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Add,
                                        contentDescription = "Add one",
                                        tint = NeonCyan
                                    )
                                }
                            }
                        }
                    }
                    HorizontalDivider(color = SubtleOutline)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Total",
                            style = MaterialTheme.typography.titleMedium,
                            color = StarlightWhite
                        )
                        Text(
                            text = formatPrice(totalCents),
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontFamily = JetBrainsMonoFontFamily
                            ),
                            color = NeonMint,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }

        // Card Input Form
        item {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = CyberSurfaceElevated.copy(alpha = 0.94f),
                border = BorderStroke(
                    1.dp,
                    Brush.horizontalGradient(listOf(NeonCyan.copy(alpha = 0.55f), NeonMagenta.copy(alpha = 0.55f)))
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "CARD DETAILS",
                            style = MaterialTheme.typography.labelMedium,
                            color = NeonCyan
                        )
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = if (validation.network == CardNetwork.UNKNOWN) {
                                CyberSurface
                            } else {
                                NeonMint.copy(alpha = 0.14f)
                            },
                            border = BorderStroke(
                                1.dp,
                                if (validation.network == CardNetwork.UNKNOWN) SubtleOutline else NeonMint
                            )
                        ) {
                            Text(
                                text = validation.network.displayName.uppercase(),
                                style = MaterialTheme.typography.labelSmall,
                                color = if (validation.network == CardNetwork.UNKNOWN) MistSlate else NeonMint,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                    }

                    OutlinedTextField(
                        value = cardholderName,
                        onValueChange = {
                            cardholderName = it
                            submittedError = null
                        },
                        label = { Text("Cardholder Name") },
                        singleLine = true,
                        colors = neonFieldColors(),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("cardholder_input")
                    )

                    OutlinedTextField(
                        value = cardNumber,
                        onValueChange = { raw ->
                            cardNumber = CardValidator.formatCardNumber(raw)
                            submittedError = null
                        },
                        label = { Text("Card Number (BIN/IIN validated, no Luhn)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        colors = neonFieldColors(),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("card_number_input")
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        OutlinedTextField(
                            value = expiry,
                            onValueChange = { raw ->
                                val digits = raw.filter { it.isDigit() }.take(4)
                                expiry = if (digits.length > 2) {
                                    "${digits.take(2)}/${digits.drop(2)}"
                                } else {
                                    digits
                                }
                                submittedError = null
                            },
                            label = { Text("MM/YY") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            colors = neonFieldColors(),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("card_expiry_input")
                        )

                        OutlinedTextField(
                            value = cvc,
                            onValueChange = { raw ->
                                cvc = raw.filter { it.isDigit() }.take(validation.network.cvcLength)
                                submittedError = null
                            },
                            label = { Text("CVC (${validation.network.cvcLength} digits)") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            colors = neonFieldColors(),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("card_cvc_input")
                        )
                    }
                }
            }
        }

        // Live Non-Luhn Card Validator Breakdown
        item {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = CyberSurface.copy(alpha = 0.92f),
                border = BorderStroke(
                    1.dp,
                    if (validation.isValid) NeonMint.copy(alpha = 0.65f) else SubtleOutline
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.VerifiedUser,
                                contentDescription = null,
                                tint = if (validation.isValid) NeonMint else NeonCyan,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = "CARD VALIDATOR",
                                style = MaterialTheme.typography.labelMedium,
                                color = if (validation.isValid) NeonMint else NeonCyan
                            )
                        }
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = NeonAmber.copy(alpha = 0.14f),
                            border = BorderStroke(1.dp, NeonAmber.copy(alpha = 0.5f))
                        ) {
                            Text(
                                text = "NO LUHN CHECK",
                                style = MaterialTheme.typography.labelSmall,
                                color = NeonAmber,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                    }

                    validation.checks.forEach { check ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = if (check.passed) {
                                    Icons.Outlined.CheckCircle
                                } else {
                                    Icons.Outlined.ErrorOutline
                                },
                                contentDescription = null,
                                tint = if (check.passed) NeonMint else MistSlate.copy(alpha = 0.7f),
                                modifier = Modifier.size(16.dp)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = check.label,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = if (check.passed) StarlightWhite else MistSlate
                                )
                                Text(
                                    text = check.detail,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (check.passed) NeonMint.copy(alpha = 0.9f) else MistSlate
                                )
                            }
                        }
                    }

                    if (!submittedError.isNullOrBlank()) {
                        Text(
                            text = submittedError!!,
                            style = MaterialTheme.typography.bodySmall,
                            color = NeonCoral
                        )
                    }

                    Button(
                        onClick = {
                            val ok = onCompleteCheckout(cardholderName, cardNumber, expiry, cvc)
                            if (ok) {
                                cardholderName = ""
                                cardNumber = ""
                                expiry = ""
                                cvc = ""
                                submittedError = null
                                onPurchaseCompleted("Neon order confirmed via ${validation.network.displayName}")
                            } else {
                                submittedError = validation.summaryError ?: "Check card fields above."
                            }
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (validation.isValid) NeonMint else NeonCyan,
                            contentColor = ObsidianVoid
                        ),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp)
                            .testTag("complete_purchase_button")
                    ) {
                        Text(
                            text = "${stringResource(R.string.neon_complete_purchase)} • ${formatPrice(totalCents)}",
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun NeonReceiptCard(receipt: NeonOrderReceipt) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = CyberSurfaceElevated.copy(alpha = 0.88f),
        border = BorderStroke(1.dp, NeonMint.copy(alpha = 0.45f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(NeonMint.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.ReceiptLong,
                    contentDescription = null,
                    tint = NeonMint,
                    modifier = Modifier.size(18.dp)
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = receipt.orderId,
                        style = MaterialTheme.typography.titleSmall.copy(
                            fontFamily = JetBrainsMonoFontFamily
                        ),
                        color = NeonMint
                    )
                    Text(
                        text = formatPrice(receipt.totalCents),
                        style = MaterialTheme.typography.titleSmall.copy(
                            fontFamily = JetBrainsMonoFontFamily
                        ),
                        color = StarlightWhite
                    )
                }
                Text(
                    text = receipt.itemsSummary,
                    style = MaterialTheme.typography.bodySmall,
                    color = StarlightWhite
                )
                Text(
                    text = "${receipt.cardNetwork} ${receipt.maskedLast4} (BIN ${receipt.binPrefix}) • ${receipt.timestamp}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MistSlate
                )
            }
        }
    }
}

@Composable
private fun neonFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = NeonCyan,
    unfocusedBorderColor = SubtleOutline,
    focusedTextColor = StarlightWhite,
    unfocusedTextColor = StarlightWhite,
    focusedLabelColor = NeonCyan,
    unfocusedLabelColor = MistSlate,
    cursorColor = NeonCyan
)

private fun formatPrice(cents: Int): String =
    String.format(Locale.US, "$%.2f", cents / 100.0)
