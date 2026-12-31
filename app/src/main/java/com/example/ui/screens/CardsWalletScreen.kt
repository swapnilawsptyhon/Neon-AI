package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccountBalanceWallet
import androidx.compose.material.icons.outlined.AddCard
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.CreditCard
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.BuildConfig
import com.example.R
import com.example.commerce.CardNetwork
import com.example.commerce.CardValidator
import com.example.model.SavedCard
import com.example.ui.theme.CyberSurface
import com.example.ui.theme.CyberSurfaceElevated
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

@Composable
fun CardsWalletScreen(
    savedCards: List<SavedCard>,
    selectedCardId: String?,
    onValidateAndAddCard: (String, String, String, String) -> Boolean,
    onSelectCard: (String) -> Unit,
    onRemoveCard: (String) -> Unit,
    onCardAddedFeedback: (String) -> Unit,
    neonPayWalletState: com.example.commerce.NeonPayWalletUiState = com.example.commerce.NeonPayWalletUiState.SignedOut,
    hasBackendSession: Boolean = false,
    isBusy: Boolean = false,
    playCreditPacks: Map<String, com.example.commerce.PlayCreditPackOffer> = emptyMap(),
    onRefreshNeonPayWallet: () -> Unit = {},
    onRedeemNeonPayVoucher: (String) -> Unit = {},
    onRequestNeonPayTopUp: (Int, String) -> Unit = { _, _ -> },
    onTransferNeonPayCredits: (String, Int, String) -> Unit = { _, _, _ -> },
    onLaunchGooglePlayCreditPack: (String) -> Unit = {},
    onOpenAccountSettings: () -> Unit = {},
    paymentClient: com.example.commerce.NeonPaymentClient? = null,
    modifier: Modifier = Modifier
) {
    var cardholderName by remember { mutableStateOf("") }
    var cardNumber by remember { mutableStateOf("") }
    var expiry by remember { mutableStateOf("") }
    var cvc by remember { mutableStateOf("") }
    var submitError by remember { mutableStateOf<String?>(null) }
    var voucherCode by remember { mutableStateOf("") }
    var transferRecipient by remember { mutableStateOf("") }
    var transferAmountDollars by remember { mutableStateOf("") }

    val validation = remember(cardholderName, cardNumber, expiry, cvc) {
        CardValidator.validate(
            cardholderName = cardholderName,
            cardNumberInput = cardNumber,
            expiryInput = expiry,
            cvcInput = cvc
        )
    }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 840.dp)
                .testTag("cards_wallet_list"),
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
                            imageVector = Icons.Outlined.CreditCard,
                            contentDescription = null,
                            tint = NeonCyan,
                            modifier = Modifier.size(22.dp)
                        )
                        Text(
                            text = stringResource(R.string.cards_wallet_title),
                            style = MaterialTheme.typography.headlineMedium,
                            color = StarlightWhite
                        )
                    }
                    Text(
                        text = stringResource(R.string.cards_wallet_subtitle),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MistSlate
                    )
                }
            }

            // First-Party Neon Pay Closed-Loop Wallet & Signed Receipt Ledger
            item(key = "neon_pay_wallet_card") {
                val walletSnapshot = (neonPayWalletState as? com.example.commerce.NeonPayWalletUiState.Ready)?.snapshot
                val balanceFormatted = walletSnapshot?.let {
                    com.example.ui.components.formatCurrencyAmount(it.balanceCents, it.currency)
                } ?: "$0.00"
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = CyberSurfaceElevated.copy(alpha = 0.96f),
                    border = BorderStroke(
                        1.dp,
                        Brush.horizontalGradient(listOf(NeonMint.copy(alpha = 0.7f), NeonCyan.copy(alpha = 0.65f)))
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("neon_pay_wallet_card")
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
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.AccountBalanceWallet,
                                    contentDescription = null,
                                    tint = NeonMint,
                                    modifier = Modifier.size(20.dp)
                                )
                                Text(
                                    text = "NEON PAY • FIRST-PARTY WALLET",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = NeonMint
                                )
                            }
                            if (hasBackendSession) {
                                IconButton(
                                    onClick = onRefreshNeonPayWallet,
                                    enabled = !isBusy,
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("neon_pay_refresh_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Refresh,
                                        contentDescription = "Refresh Neon Pay balance",
                                        tint = NeonCyan
                                    )
                                }
                            }
                        }

                        if (!hasBackendSession) {
                            Text(
                                text = "Sign in with Google and connect your HTTPS backend to view your Neon Pay balance, redeem vouchers, and pay with server-signed receipts.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MistSlate
                            )
                            OutlinedButton(
                                onClick = onOpenAccountSettings,
                                border = BorderStroke(1.dp, NeonCyan),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("neon_pay_sign_in_button")
                            ) {
                                Text("Sign in & Connect Backend", color = NeonCyan)
                            }
                        } else {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.Bottom
                            ) {
                                Column {
                                    Text(
                                        text = "AVAILABLE BALANCE",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MistSlate
                                    )
                                    Text(
                                        text = balanceFormatted,
                                        style = MaterialTheme.typography.headlineMedium.copy(
                                            fontFamily = JetBrainsMonoFontFamily
                                        ),
                                        color = StarlightWhite,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                                Surface(
                                    shape = RoundedCornerShape(50),
                                    color = NeonMint.copy(alpha = 0.14f),
                                    border = BorderStroke(1.dp, NeonMint.copy(alpha = 0.55f))
                                ) {
                                    Text(
                                        text = "ZERO CREDENTIALS • 1ST PARTY",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = NeonMint,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                    )
                                }
                            }

                            val acctKey = walletSnapshot?.accountKey
                            if (!acctKey.isNullOrBlank()) {
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = CyberSurface.copy(alpha = 0.85f),
                                    border = BorderStroke(1.dp, SubtleOutline),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("neon_pay_wallet_id_card")
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = "WALLET ID",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MistSlate
                                        )
                                        Text(
                                            text = acctKey,
                                            style = MaterialTheme.typography.labelSmall.copy(
                                                fontFamily = JetBrainsMonoFontFamily
                                            ),
                                            color = NeonCyan
                                        )
                                    }
                                }
                            }

                            if (neonPayWalletState is com.example.commerce.NeonPayWalletUiState.Error) {
                                Text(
                                    text = neonPayWalletState.message,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = NeonCoral
                                )
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                OutlinedTextField(
                                    value = voucherCode,
                                    onValueChange = { voucherCode = it.uppercase() },
                                    label = { Text("Neon Pay Voucher Code") },
                                    singleLine = true,
                                    colors = walletFieldColors(),
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("neon_pay_voucher_input")
                                )
                                Button(
                                    onClick = {
                                        val code = voucherCode.trim()
                                        if (code.isNotEmpty()) {
                                            onRedeemNeonPayVoucher(code)
                                            voucherCode = ""
                                        }
                                    },
                                    enabled = !isBusy && voucherCode.trim().length >= 8,
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = NeonMint,
                                        contentColor = ObsidianVoid
                                    ),
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier
                                        .height(52.dp)
                                        .testTag("neon_pay_redeem_button")
                                ) {
                                    Text("Redeem", fontWeight = FontWeight.Bold)
                                }
                            }

                            Text(
                                text = "REQUEST TOP-UP (NO CREDENTIALS NEEDED)",
                                style = MaterialTheme.typography.labelSmall,
                                color = NeonMint
                            )
                            Text(
                                text = "Submit an instant top-up request and approve it with 1 tap inside your backend /setup Web Console — zero external API keys required.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MistSlate
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                listOf(
                                    1000 to "+$10",
                                    2500 to "+$25",
                                    5000 to "+$50"
                                ).forEach { (cents, label) ->
                                    OutlinedButton(
                                        onClick = { onRequestNeonPayTopUp(cents, "In-app Neon Pay top-up") },
                                        enabled = !isBusy,
                                        border = BorderStroke(1.dp, NeonMint.copy(alpha = 0.65f)),
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(48.dp)
                                            .testTag("neon_pay_request_$cents")
                                    ) {
                                        Text(text = label, color = NeonMint, fontWeight = FontWeight.SemiBold)
                                    }
                                }
                            }

                            val fundingRequests = walletSnapshot?.fundingRequests.orEmpty()
                            if (fundingRequests.isNotEmpty()) {
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    fundingRequests.take(3).forEach { reqItem ->
                                        val statusColor = when (reqItem.status) {
                                            "APPROVED" -> NeonMint
                                            "DECLINED" -> NeonCoral
                                            else -> NeonAmber
                                        }
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .testTag("neon_pay_funding_req_${reqItem.referenceCode}"),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = "${reqItem.referenceCode} • ${com.example.ui.components.formatNeonPrice(reqItem.amountCents)}",
                                                style = MaterialTheme.typography.labelSmall.copy(
                                                    fontFamily = JetBrainsMonoFontFamily
                                                ),
                                                color = StarlightWhite
                                            )
                                            Surface(
                                                shape = RoundedCornerShape(50),
                                                color = statusColor.copy(alpha = 0.14f),
                                                border = BorderStroke(1.dp, statusColor.copy(alpha = 0.5f))
                                            ) {
                                                Text(
                                                    text = reqItem.status,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = statusColor,
                                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            HorizontalDivider(color = SubtleOutline)
                            Text(
                                text = "SEND CREDITS (P2P TRANSFER)",
                                style = MaterialTheme.typography.labelSmall,
                                color = NeonCyan
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                OutlinedTextField(
                                    value = transferRecipient,
                                    onValueChange = { transferRecipient = it },
                                    label = { Text("Recipient Wallet ID") },
                                    placeholder = { Text("acct_...") },
                                    singleLine = true,
                                    colors = walletFieldColors(),
                                    modifier = Modifier
                                        .weight(1.4f)
                                        .testTag("neon_pay_transfer_recipient_input")
                                )
                                OutlinedTextField(
                                    value = transferAmountDollars,
                                    onValueChange = { raw ->
                                        transferAmountDollars = raw.filter { it.isDigit() || it == '.' }.take(8)
                                    },
                                    label = { Text("USD") },
                                    placeholder = { Text("5.00") },
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                    colors = walletFieldColors(),
                                    modifier = Modifier
                                        .weight(0.75f)
                                        .testTag("neon_pay_transfer_amount_input")
                                )
                            }
                            val parsedTransferCents = remember(transferAmountDollars) {
                                val parsed = transferAmountDollars.toDoubleOrNull()
                                if (parsed != null && parsed > 0.0) kotlin.math.round(parsed * 100.0).toInt() else 0
                            }
                            OutlinedButton(
                                onClick = {
                                    val cleanRec = transferRecipient.trim()
                                    if (cleanRec.isNotEmpty() && parsedTransferCents in 1..500_000) {
                                        onTransferNeonPayCredits(cleanRec, parsedTransferCents, "P2P Neon Pay transfer")
                                        transferRecipient = ""
                                        transferAmountDollars = ""
                                    }
                                },
                                enabled = !isBusy && transferRecipient.trim().length >= 4 && parsedTransferCents in 1..500_000,
                                border = BorderStroke(1.dp, NeonCyan.copy(alpha = 0.65f)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("neon_pay_transfer_send_button")
                            ) {
                                Text("Send Neon Pay Credits", color = NeonCyan, fontWeight = FontWeight.SemiBold)
                            }

                            if (playCreditPacks.isNotEmpty()) {
                                Text(
                                    text = "ADD FUNDS VIA GOOGLE PLAY",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = NeonCyan
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    playCreditPacks.values.forEach { pack ->
                                        OutlinedButton(
                                            onClick = { onLaunchGooglePlayCreditPack(pack.productId) },
                                            enabled = !isBusy,
                                            border = BorderStroke(1.dp, NeonCyan.copy(alpha = 0.6f)),
                                            modifier = Modifier
                                                .weight(1f)
                                                .height(48.dp)
                                                .testTag("neon_pay_topup_${pack.productId}")
                                        ) {
                                            Text(
                                                text = pack.formattedPrice.ifBlank { pack.productId },
                                                color = NeonCyan
                                            )
                                        }
                                    }
                                }
                            }

                            val txs = walletSnapshot?.transactions.orEmpty()
                            if (txs.isNotEmpty()) {
                                HorizontalDivider(color = SubtleOutline)
                                Text(
                                    text = "SIGNED LEDGER RECEIPTS (${txs.size})",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MistSlate
                                )
                                txs.take(5).forEach { tx ->
                                    val isCredit = tx.type == "CREDIT"
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = tx.description,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = StarlightWhite
                                            )
                                            Text(
                                                text = "${tx.txId} • ${tx.receipt.take(18)}…",
                                                style = MaterialTheme.typography.labelSmall.copy(
                                                    fontFamily = JetBrainsMonoFontFamily
                                                ),
                                                color = MistSlate
                                            )
                                        }
                                        Text(
                                            text = (if (isCredit) "+" else "-") +
                                                com.example.ui.components.formatNeonPrice(tx.amountCents),
                                            style = MaterialTheme.typography.labelLarge.copy(
                                                fontFamily = JetBrainsMonoFontFamily
                                            ),
                                            color = if (isCredit) NeonMint else NeonAmber
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (paymentClient != null) {
                item(key = "sandbox_merchant_checkout") {
                    MerchantCheckoutCard(
                        paymentClient = paymentClient,
                        hasBackendSession = hasBackendSession,
                        onPaymentCompleted = { msg ->
                            onRefreshNeonPayWallet()
                            onCardAddedFeedback(msg)
                        }
                    )
                }
            }

            // Add Card Form (debug-only offline validator; production uses Neon Pay & Google Play)
            item {
                if (!BuildConfig.DEBUG) {
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = CyberSurfaceElevated.copy(alpha = 0.94f),
                        border = BorderStroke(1.dp, NeonMint.copy(alpha = 0.55f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("wallet_release_hosted_checkout_notice")
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.VerifiedUser,
                                    contentDescription = null,
                                    tint = NeonMint,
                                    modifier = Modifier.size(20.dp)
                                )
                                Text(
                                    text = "SECURE HOSTED CHECKOUT",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = NeonMint
                                )
                            }
                            Text(
                                text = "For your security, production builds do not collect raw card numbers or CVCs and use no third-party payment processors. Purchases use first-party Neon Pay (vouchers, top-up requests, and P2P transfers), and real flights check out directly on the airline's official HTTPS site.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = StarlightWhite
                            )
                        }
                    }
                } else {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = CyberSurfaceElevated.copy(alpha = 0.94f),
                    border = BorderStroke(
                        1.dp,
                        Brush.horizontalGradient(
                            listOf(NeonCyan.copy(alpha = 0.6f), NeonMagenta.copy(alpha = 0.55f))
                        )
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
                                text = "ADD PAYMENT CARD",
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
                                submitError = null
                            },
                            label = { Text("Cardholder Name") },
                            singleLine = true,
                            colors = walletFieldColors(),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("wallet_cardholder_input")
                        )

                        OutlinedTextField(
                            value = cardNumber,
                            onValueChange = { raw ->
                                cardNumber = CardValidator.formatCardNumber(raw)
                                submitError = null
                            },
                            label = { Text("Card Number") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            colors = walletFieldColors(),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("wallet_card_number_input")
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
                                    submitError = null
                                },
                                label = { Text("Expiry (MM/YY)") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                colors = walletFieldColors(),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("wallet_expiry_input")
                            )

                            OutlinedTextField(
                                value = cvc,
                                onValueChange = { raw ->
                                    cvc = raw.filter { it.isDigit() }.take(validation.network.cvcLength)
                                    submitError = null
                                },
                                label = { Text("CVC") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                colors = walletFieldColors(),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("wallet_cvc_input")
                            )
                        }

                        if (!submitError.isNullOrBlank()) {
                            Text(
                                text = submitError!!,
                                style = MaterialTheme.typography.bodySmall,
                                color = NeonCoral
                            )
                        }

                        Button(
                            onClick = {
                                val added = onValidateAndAddCard(cardholderName, cardNumber, expiry, cvc)
                                if (added) {
                                    val networkName = validation.network.displayName
                                    val last4 = validation.last4
                                    cardholderName = ""
                                    cardNumber = ""
                                    expiry = ""
                                    cvc = ""
                                    submitError = null
                                    onCardAddedFeedback("Added $networkName •••• $last4 to wallet")
                                } else {
                                    submitError = validation.summaryError ?: "Complete all card checks below."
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
                                .testTag("wallet_add_card_button")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.AddCard,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "Validate & Add Card",
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Text(
                            text = "Debug format validator only — does not charge cards or unlock paid memberships. Live upgrades use Neon Pay or Google Play Billing.",
                            style = MaterialTheme.typography.labelSmall,
                            color = NeonAmber
                        )
                    }
                }
                }
            }

            // Live Non-Luhn Card Validator inside Cards section (debug-only demo)
            if (BuildConfig.DEBUG) item {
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
                                    text = "CARD VALIDATOR • ${CardValidator.supportedNetworkCount} NETWORKS",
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

                        Text(
                            text = "Industry (MII): ${validation.miiCategory}. Checks ISO/IEC 7812 prefixes on-device and saves only the masked last 4 digits; confirming live account funds requires a bank processor.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MistSlate
                        )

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
                    }
                }
            }

            // Saved Cards Header
            item {
                Text(
                    text = "ADDED CARDS (${savedCards.size})",
                    style = MaterialTheme.typography.labelMedium,
                    color = NeonCyan
                )
            }

            if (savedCards.isEmpty()) {
                item {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = CyberSurface.copy(alpha = 0.8f),
                        border = BorderStroke(1.dp, SubtleOutline),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "No cards added yet. Enter your card details above to validate and add one.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MistSlate,
                            modifier = Modifier.padding(16.dp)
                        )
                    }
                }
            } else {
                items(savedCards, key = { it.id }) { card ->
                    val isSelected = card.id == selectedCardId
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = if (isSelected) {
                            NeonMint.copy(alpha = 0.1f)
                        } else {
                            CyberSurfaceElevated.copy(alpha = 0.88f)
                        },
                        border = BorderStroke(
                            1.dp,
                            if (isSelected) NeonMint else SubtleOutline
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onSelectCard(card.id) }
                            .testTag("saved_card_${card.id}")
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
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
                                    color = StarlightWhite,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "${card.cardholderName} • Exp ${card.expiryLabel} • BIN ${card.binPrefix}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MistSlate
                                )
                            }
                            IconButton(
                                onClick = { onRemoveCard(card.id) },
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("remove_card_${card.id}")
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.DeleteOutline,
                                    contentDescription = "Remove card",
                                    tint = NeonCoral
                                )
                            }
                        }
                    }
                }
            }

            item { Spacer(modifier = Modifier.height(12.dp)) }
        }
    }
}

@Composable
private fun walletFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = NeonCyan,
    unfocusedBorderColor = SubtleOutline,
    focusedTextColor = StarlightWhite,
    unfocusedTextColor = StarlightWhite,
    focusedLabelColor = NeonCyan,
    unfocusedLabelColor = MistSlate,
    cursorColor = NeonCyan
)
