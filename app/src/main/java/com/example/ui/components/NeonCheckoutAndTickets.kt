package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ReceiptLong
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AddCard
import androidx.compose.material.icons.outlined.AirplanemodeActive
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.QrCode2
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.example.R
import com.example.ai.ExternalAiHandoff
import com.example.model.CartItem
import com.example.model.DemoFlightTicket
import com.example.model.NeonOrderReceipt
import com.example.model.SavedCard
import com.example.travel.AirlineDirectory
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
import kotlin.math.abs

@Composable
fun NeonCheckoutPane(
    cartItems: List<CartItem>,
    totalCents: Int,
    savedCards: List<SavedCard>,
    selectedCardId: String?,
    hasBackendSession: Boolean = false,
    isProcessingPayment: Boolean = false,
    neonPayWalletState: com.example.commerce.NeonPayWalletUiState = com.example.commerce.NeonPayWalletUiState.SignedOut,
    onPayWithNeonPay: () -> Unit = {},
    onBack: () -> Unit,
    onSelectCard: (String) -> Unit,
    onOpenCardsTab: () -> Unit,
    onUpdateQuantity: (String, Int) -> Unit,
    onCompleteCheckout: () -> Boolean,
    onPurchaseCompleted: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val activeCard = savedCards.firstOrNull { it.id == selectedCardId } ?: savedCards.firstOrNull()
    val walletSnapshot = (neonPayWalletState as? com.example.commerce.NeonPayWalletUiState.Ready)?.snapshot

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
                        text = "Neon Pay & Checkout",
                        style = MaterialTheme.typography.headlineSmall,
                        color = StarlightWhite
                    )
                    Text(
                        text = "Pay with your first-party Neon Pay balance or preview with a saved card",
                        style = MaterialTheme.typography.bodySmall,
                        color = MistSlate
                    )
                }
            }
        }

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
                                    text = "${item.quantity} × ${formatNeonPrice(item.product.priceCents)}",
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
                            text = formatNeonPrice(totalCents),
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

        // First-party Neon Pay Wallet payment option
        item {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = CyberSurfaceElevated.copy(alpha = 0.96f),
                border = BorderStroke(1.dp, NeonMint.copy(alpha = 0.65f)),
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
                        Text(
                            text = "NEON PAY • FIRST-PARTY",
                            style = MaterialTheme.typography.labelMedium,
                            color = NeonMint
                        )
                        Text(
                            text = walletSnapshot?.let { "Balance ${formatNeonPrice(it.balanceCents)}" }
                                ?: if (hasBackendSession) "Syncing..." else "Sign in required",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = JetBrainsMonoFontFamily
                            ),
                            color = NeonCyan
                        )
                    }
                    Button(
                        onClick = onPayWithNeonPay,
                        enabled = hasBackendSession && !isProcessingPayment,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = NeonMint,
                            contentColor = ObsidianVoid,
                            disabledContainerColor = CyberSurfaceHigh,
                            disabledContentColor = MistSlate
                        ),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp)
                            .testTag("neon_pay_checkout_button")
                    ) {
                        Text(
                            text = if (hasBackendSession) {
                                "Pay with Neon Pay • ${formatNeonPrice(totalCents)}"
                            } else {
                                "Sign in with Google to Use Neon Pay"
                            },
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }

        // Wallet Card Selector (optional demo cards)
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
                            text = "PAYMENT CARD",
                            style = MaterialTheme.typography.labelMedium,
                            color = NeonCyan
                        )
                        OutlinedButton(
                            onClick = onOpenCardsTab,
                            border = BorderStroke(1.dp, NeonCyan.copy(alpha = 0.65f)),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = NeonCyan),
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("checkout_open_cards_button")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.AddCard,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(if (savedCards.isEmpty()) "Add Card" else "Manage Cards")
                        }
                    }

                    if (savedCards.isEmpty()) {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = CyberSurface,
                            border = BorderStroke(1.dp, SubtleOutline),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "No validated card added yet. Open the Cards section to validate and add a card.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MistSlate,
                                modifier = Modifier.padding(14.dp)
                            )
                        }
                    } else {
                        savedCards.forEach { card ->
                            val isSelected = card.id == activeCard?.id
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = if (isSelected) NeonMint.copy(alpha = 0.1f) else CyberSurface,
                                border = BorderStroke(
                                    1.dp,
                                    if (isSelected) NeonMint else SubtleOutline
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onSelectCard(card.id) }
                                    .testTag("checkout_select_card_${card.id}")
                            ) {
                                Row(
                                    modifier = Modifier.padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Icon(
                                        imageVector = if (isSelected) {
                                            Icons.Outlined.CheckCircle
                                        } else {
                                            Icons.Outlined.RadioButtonUnchecked
                                        },
                                        contentDescription = null,
                                        tint = if (isSelected) NeonMint else MistSlate
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "${card.network.displayName} ${card.maskedLast4}",
                                            style = MaterialTheme.typography.titleSmall.copy(
                                                fontFamily = JetBrainsMonoFontFamily
                                            ),
                                            color = StarlightWhite
                                        )
                                        Text(
                                            text = "${card.cardholderName} • Exp ${card.expiryLabel}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MistSlate
                                        )
                                    }
                                }
                            }
                        }
                    }

                    Button(
                        onClick = {
                            val ok = onCompleteCheckout()
                            if (ok && activeCard != null) {
                                onPurchaseCompleted(
                                    "Demo checkout completed via ${activeCard.network.displayName} ${activeCard.maskedLast4}"
                                )
                            }
                        },
                        enabled = activeCard != null,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = NeonMint,
                            contentColor = ObsidianVoid,
                            disabledContainerColor = CyberSurfaceHigh,
                            disabledContentColor = MistSlate
                        ),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp)
                            .testTag("complete_purchase_button")
                    ) {
                        Text(
                            text = if (activeCard != null) {
                                "${stringResource(R.string.neon_complete_purchase)} • ${formatNeonPrice(totalCents)}"
                            } else {
                                "Add a Card in Cards Section First"
                            },
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun NeonReceiptCard(receipt: NeonOrderReceipt) {
    var activePass by remember { mutableStateOf<DemoFlightTicket?>(null) }

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = CyberSurfaceElevated.copy(alpha = 0.9f),
        border = BorderStroke(1.dp, NeonMint.copy(alpha = 0.48f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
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
                            text = formatCurrencyAmount(receipt.totalCents, receipt.currency),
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
                        text = when {
                            receipt.isLiveVerified -> "LIVE VERIFIED RECEIPT • ${receipt.cardNetwork} • ${receipt.maskedLast4} • ${receipt.timestamp}"
                            receipt.orderId.startsWith("AIR-") -> "SAVED AIRLINE RECORD • ${receipt.cardNetwork} • ${receipt.maskedLast4} • ${receipt.timestamp}"
                            else -> "DEMO RECEIPT • ${receipt.cardNetwork} ${receipt.maskedLast4} (BIN ${receipt.binPrefix}) • ${receipt.timestamp}"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (receipt.isLiveVerified) NeonMint else MistSlate
                    )
                }
            }

            if (receipt.flightTickets.isNotEmpty()) {
                HorizontalDivider(color = SubtleOutline)
                receipt.flightTickets.forEach { ticket ->
                    DemoBoardingPassCard(
                        ticket = ticket,
                        onOpenFullPass = { activePass = ticket }
                    )
                }
            }
        }
    }

    activePass?.let { ticket ->
        Dialog(onDismissRequest = { activePass = null }) {
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = CyberSurface,
                border = BorderStroke(
                    1.dp,
                    Brush.linearGradient(listOf(NeonCyan, Ultraviolet, NeonMagenta))
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    DemoBoardingPassCard(
                        ticket = ticket,
                        showInspectButton = false,
                        onOpenFullPass = {}
                    )
                    Button(
                        onClick = { activePass = null },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = NeonCyan,
                            contentColor = ObsidianVoid
                        ),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                    ) {
                        Text("Close Boarding Pass")
                    }
                }
            }
        }
    }
}

@Composable
fun DemoBoardingPassCard(
    ticket: DemoFlightTicket,
    showInspectButton: Boolean = true,
    onOpenFullPass: () -> Unit
) {
    val context = LocalContext.current
    val badgeColor = when {
        ticket.isLiveVerified -> NeonMint
        ticket.isBookedConfirmation || ticket.isManuallySaved -> NeonCyan
        else -> NeonAmber
    }
    val badgeText = when {
        ticket.isLiveVerified -> "LIVE VERIFIED TICKET"
        ticket.isBookedConfirmation || ticket.isManuallySaved -> "SAVED PNR • NOT VERIFIED"
        else -> "DEMO E-TICKET"
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = CyberSurface.copy(alpha = 0.96f),
        border = BorderStroke(
            1.dp,
            Brush.horizontalGradient(listOf(NeonCyan.copy(alpha = 0.7f), NeonMagenta.copy(alpha = 0.65f)))
        ),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("boarding_pass_${ticket.ticketNumber}")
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
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.AirplanemodeActive,
                        contentDescription = null,
                        tint = NeonCyan,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = "${ticket.airlineName} • ${ticket.flightNumber}",
                        style = MaterialTheme.typography.labelLarge,
                        color = NeonCyan
                    )
                }
                Surface(
                    shape = RoundedCornerShape(50),
                    color = badgeColor.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, badgeColor.copy(alpha = 0.55f))
                ) {
                    Text(
                        text = badgeText,
                        style = MaterialTheme.typography.labelSmall,
                        color = badgeColor,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column {
                    Text(
                        text = ticket.originCode,
                        style = MaterialTheme.typography.headlineSmall.copy(
                            fontFamily = JetBrainsMonoFontFamily
                        ),
                        color = StarlightWhite
                    )
                    Text(
                        text = ticket.originCity,
                        style = MaterialTheme.typography.bodySmall,
                        color = MistSlate
                    )
                    Text(
                        text = ticket.departureTime,
                        style = MaterialTheme.typography.labelMedium,
                        color = NeonMint
                    )
                }

                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = "PNR ${ticket.pnrCode}",
                        style = MaterialTheme.typography.labelMedium,
                        color = NeonMagenta
                    )
                    Text(
                        text = "─── ✈ ───",
                        style = MaterialTheme.typography.labelSmall,
                        color = NeonCyan
                    )
                    Text(
                        text = ticket.departureDate,
                        style = MaterialTheme.typography.labelSmall,
                        color = MistSlate
                    )
                }

                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = ticket.destCode,
                        style = MaterialTheme.typography.headlineSmall.copy(
                            fontFamily = JetBrainsMonoFontFamily
                        ),
                        color = StarlightWhite
                    )
                    Text(
                        text = ticket.destCity,
                        style = MaterialTheme.typography.bodySmall,
                        color = MistSlate
                    )
                    Text(
                        text = ticket.arrivalTime,
                        style = MaterialTheme.typography.labelMedium,
                        color = NeonCyan
                    )
                }
            }

            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp)
            ) {
                drawLine(
                    color = SubtleOutline,
                    start = Offset(0f, size.height / 2f),
                    end = Offset(size.width, size.height / 2f),
                    strokeWidth = 2f,
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(14f, 10f), 0f)
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                PassMetaCell(label = "PASSENGER", value = ticket.passengerName)
                PassMetaCell(label = "SEAT", value = ticket.seat)
                PassMetaCell(label = "GATE", value = "${ticket.terminal} / ${ticket.gate}")
                PassMetaCell(label = "BOARDING", value = ticket.boardingTime)
            }

            if (!ticket.isManuallySaved) BoardingPassBarcode(seed = ticket.ticketNumber)

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = when {
                        ticket.isLiveVerified -> "${ticket.ticketNumber} • Live verified airline ticket"
                        ticket.isBookedConfirmation || ticket.isManuallySaved ->
                            "${ticket.ticketNumber} • Saved reference. Confirm your booking and get your boarding pass from the airline."
                        else -> "${ticket.ticketNumber} • Sample pass (book on airline website for real ticket)"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MistSlate
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (ticket.officialCheckInUrl != null) {
                        OutlinedButton(
                            onClick = { ExternalAiHandoff.launchCustomTabOrBrowser(context, ticket.officialCheckInUrl) },
                            border = BorderStroke(1.dp, NeonMint.copy(alpha = 0.65f)),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = NeonMint),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                        ) {
                            Text("Airline Check-In")
                        }
                    }
                    if (showInspectButton) {
                        OutlinedButton(
                            onClick = onOpenFullPass,
                            border = BorderStroke(1.dp, NeonCyan.copy(alpha = 0.65f)),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = NeonCyan),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.QrCode2,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Boarding Pass")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PassMetaCell(label: String, value: String) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MistSlate
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelMedium,
            color = StarlightWhite
        )
    }
}

@Composable
private fun BoardingPassBarcode(seed: String) {
    val weights = remember(seed) {
        val hash = seed.ifEmpty { "NEON" }
        List(44) { idx ->
            val ch = hash[idx % hash.length].code
            ((abs(ch * (idx + 7) * 31) % 3) + 1)
        }
    }
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = StarlightWhite,
        modifier = Modifier
            .fillMaxWidth()
            .height(46.dp)
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 6.dp)
        ) {
            val totalUnits = weights.sum().toFloat() + weights.size
            val unitW = size.width / totalUnits.coerceAtLeast(1f)
            var cursorX = 0f
            weights.forEachIndexed { idx, w ->
                val barW = w * unitW
                if (idx % 2 == 0) {
                    drawRect(
                        color = ObsidianVoid,
                        topLeft = Offset(cursorX, 0f),
                        size = Size(barW, size.height)
                    )
                }
                cursorX += barW + unitW
            }
        }
    }
}

fun formatNeonPrice(cents: Int): String =
    formatCurrencyAmount(cents, "USD")

fun formatCurrencyAmount(cents: Int, currencyCode: String): String {
    val cleanCode = currencyCode.trim().uppercase(Locale.US).ifEmpty { "USD" }
    val amount = cents / 100.0
    val formatted = runCatching {
        val fmt = java.text.NumberFormat.getCurrencyInstance(Locale.US)
        fmt.currency = java.util.Currency.getInstance(cleanCode)
        fmt.format(amount)
    }.getOrNull()
    return formatted ?: String.format(Locale.US, "%s %.2f", cleanCode, amount)
}
