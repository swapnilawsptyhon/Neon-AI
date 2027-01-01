package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ReceiptLong
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.commerce.NeonPaymentClient
import com.example.commerce.PaymentCheckoutUiState
import com.example.commerce.PaymentSubmissionOutcome
import com.example.ui.theme.CyberSurface
import com.example.ui.theme.CyberSurfaceElevated
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.MistSlate
import com.example.ui.theme.NeonAmber
import com.example.ui.theme.NeonCoral
import com.example.ui.theme.NeonCyan
import com.example.ui.theme.NeonMint
import com.example.ui.theme.ObsidianVoid
import com.example.ui.theme.StarlightWhite
import com.example.ui.theme.SubtleOutline
import kotlinx.coroutines.launch
import java.util.UUID

@Composable
fun MerchantCheckoutCard(
    paymentClient: NeonPaymentClient,
    hasBackendSession: Boolean,
    onPaymentCompleted: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()
    var merchantId by remember { mutableStateOf("neon_store_sandbox") }
    var amountInput by remember { mutableStateOf("25.00") }
    var showConfirmDialog by remember { mutableStateOf(false) }
    var uiState by remember { mutableStateOf(PaymentCheckoutUiState()) }

    val parsedCents = remember(amountInput) { NeonPaymentClient.parseDollarsToCents(amountInput) }

    fun executePayment(idempotencyKey: String, cents: Int) {
        uiState = uiState.copy(
            isProcessing = true,
            pendingIdempotencyKey = idempotencyKey,
            lastError = null
        )
        scope.launch {
            when (val outcome = paymentClient.submitInternalWalletPayment(
                merchantId = merchantId,
                amountCents = cents,
                currency = "USD",
                idempotencyKey = idempotencyKey
            )) {
                is PaymentSubmissionOutcome.Approved -> {
                    uiState = PaymentCheckoutUiState(
                        isProcessing = false,
                        pendingIdempotencyKey = null,
                        lastApproved = outcome.receipt
                    )
                    onPaymentCompleted(
                        "Approved ${NeonPaymentClient.formatCents(outcome.receipt.amountCents)} • ${outcome.receipt.receiptId}"
                    )
                }
                is PaymentSubmissionOutcome.Declined -> {
                    uiState = PaymentCheckoutUiState(
                        isProcessing = false,
                        pendingIdempotencyKey = null,
                        lastDeclined = outcome
                    )
                }
                is PaymentSubmissionOutcome.Error -> {
                    uiState = uiState.copy(
                        isProcessing = false,
                        pendingIdempotencyKey = if (outcome.retryWithSameKey) idempotencyKey else null,
                        lastError = outcome
                    )
                }
            }
        }
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = CyberSurface,
        border = BorderStroke(1.dp, SubtleOutline)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(Icons.AutoMirrored.Outlined.ReceiptLong, contentDescription = null, tint = NeonCyan, modifier = Modifier.size(20.dp))
                Text(
                    text = "Merchant Checkout (Sandbox Ledger)",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = StarlightWhite
                )
            }
            Text(
                text = "Atomic double-entry internal wallet payment with idempotency protection and HMAC-signed receipts. No real cards or bank payouts.",
                style = MaterialTheme.typography.bodySmall,
                color = MistSlate
            )

            OutlinedTextField(
                value = merchantId,
                onValueChange = { merchantId = it.trim().lowercase() },
                label = { Text("Merchant ID") },
                singleLine = true,
                enabled = !uiState.isProcessing,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("checkout_merchant_input")
            )
            OutlinedTextField(
                value = amountInput,
                onValueChange = { amountInput = it },
                label = { Text("Amount (USD)") },
                placeholder = { Text("25.00") },
                singleLine = true,
                enabled = !uiState.isProcessing,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                isError = amountInput.isNotBlank() && parsedCents == null,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("checkout_amount_input")
            )

            Button(
                onClick = { showConfirmDialog = true },
                enabled = hasBackendSession && !uiState.isProcessing && parsedCents != null && merchantId.length >= 3,
                colors = ButtonDefaults.buttonColors(
                    containerColor = NeonCyan,
                    contentColor = ObsidianVoid
                ),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("checkout_pay_button")
            ) {
                if (uiState.isProcessing) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), color = ObsidianVoid, strokeWidth = 2.dp)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("PROCESSING…", fontWeight = FontWeight.Bold)
                } else {
                    Icon(Icons.Outlined.Lock, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = parsedCents?.let { "Review & Pay ${NeonPaymentClient.formatCents(it)}" } ?: "Enter Valid Amount",
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            uiState.lastError?.let { err ->
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = NeonCoral.copy(alpha = 0.12f),
                    border = BorderStroke(1.dp, NeonCoral.copy(alpha = 0.45f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(err.message, style = MaterialTheme.typography.bodySmall, color = NeonCoral)
                        if (err.retryWithSameKey && uiState.pendingIdempotencyKey != null && parsedCents != null) {
                            OutlinedButton(
                                onClick = { executePayment(uiState.pendingIdempotencyKey!!, parsedCents) },
                                enabled = !uiState.isProcessing,
                                modifier = Modifier
                                    .height(48.dp)
                                    .testTag("checkout_safe_retry_button")
                            ) {
                                Text("Safe Retry (Same Key)", color = NeonAmber)
                            }
                        }
                    }
                }
            }

            uiState.lastDeclined?.let { dec ->
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = NeonAmber.copy(alpha = 0.12f),
                    border = BorderStroke(1.dp, NeonAmber.copy(alpha = 0.45f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Icon(Icons.Outlined.ErrorOutline, contentDescription = null, tint = NeonAmber, modifier = Modifier.size(16.dp))
                            Text(
                                text = "DECLINED (Code ${dec.declineCode})",
                                style = MaterialTheme.typography.labelMedium,
                                color = NeonAmber,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Text(dec.message, style = MaterialTheme.typography.bodySmall, color = StarlightWhite)
                        Text(
                            text = "Ref: ${dec.transactionId}",
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                            color = MistSlate
                        )
                    }
                }
            }

            uiState.lastApproved?.let { rcp ->
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = CyberSurfaceElevated,
                    border = BorderStroke(1.dp, NeonMint.copy(alpha = 0.55f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("checkout_approved_receipt")
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Icon(Icons.Outlined.CheckCircle, contentDescription = null, tint = NeonMint, modifier = Modifier.size(16.dp))
                            Text(
                                text = if (rcp.replayed) "APPROVED (Replayed Receipt)" else "APPROVED • Code ${rcp.responseCode}",
                                style = MaterialTheme.typography.labelMedium,
                                color = NeonMint,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Text(
                            text = "${NeonPaymentClient.formatCents(rcp.amountCents)} ${rcp.currency} → ${rcp.merchantId}",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                            color = StarlightWhite
                        )
                        Text(
                            text = "Txn: ${rcp.transactionId}\nReceipt: ${rcp.receiptId}",
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                            color = MistSlate
                        )
                    }
                }
            }
        }
    }

    if (showConfirmDialog && parsedCents != null) {
        val freshKey = remember(merchantId, parsedCents) {
            uiState.pendingIdempotencyKey ?: "pay_${UUID.randomUUID().toString().replace("-", "")}"
        }
        AlertDialog(
            onDismissRequest = { showConfirmDialog = false },
            title = { Text("Confirm Sandbox Payment") },
            text = {
                Text(
                    "Pay ${NeonPaymentClient.formatCents(parsedCents)} USD from your internal Neon-AI wallet to merchant \"$merchantId\"?\n\n" +
                        "This uses the atomic sandbox double-entry ledger (no real money moved)."
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showConfirmDialog = false
                        executePayment(freshKey, parsedCents)
                    },
                    modifier = Modifier.testTag("checkout_confirm_button")
                ) {
                    Text("Confirm Payment")
                }
            },
            dismissButton = {
                TextButton(onClick = { showConfirmDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}
