package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Cancel
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.CreditCard
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Email
import androidx.compose.material.icons.outlined.FlightTakeoff
import androidx.compose.material.icons.automirrored.outlined.ReceiptLong
import androidx.compose.material.icons.outlined.ShoppingBag
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.BuildConfig
import com.example.ai.ExternalAiHandoff
import com.example.commerce.CardValidator
import com.example.model.MuseEmailPriority
import com.example.model.MuseRiskLevel
import com.example.model.MuseSubscriptionAudit
import com.example.model.MuseSubscriptionCycle
import com.example.model.MuseSubscriptionItem
import com.example.model.MuseSubscriptionStatus
import com.example.model.MuseTriagedEmail
import com.example.model.SavedCard
import com.example.muse.MuseConnectors
import com.example.muse.SubscriptionPortals
import com.example.travel.AirlineDirectory
import com.example.ui.theme.CyberSurface
import com.example.ui.theme.CyberSurfaceElevated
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

@Composable
private fun lifeFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = NeonCyan,
    unfocusedBorderColor = SubtleOutline,
    focusedTextColor = StarlightWhite,
    unfocusedTextColor = StarlightWhite,
    focusedContainerColor = CyberSurface,
    unfocusedContainerColor = CyberSurface,
    cursorColor = NeonCyan
)

@Composable
fun MuseEmailsSection(
    emails: List<MuseTriagedEmail>,
    isBusy: Boolean,
    onTriageEmail: (String) -> Unit,
    onQueueReply: (MuseTriagedEmail) -> Unit,
    onAddDetectedSubscription: (MuseTriagedEmail) -> Unit,
    onDeleteEmail: (String) -> Unit,
    onRecordAudit: (String, String, MuseRiskLevel, String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var emailDraft by rememberSaveable { mutableStateOf("") }

    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = CyberSurfaceElevated.copy(alpha = 0.94f),
                border = BorderStroke(1.dp, NeonAmber.copy(alpha = 0.5f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Outlined.Email, contentDescription = null, tint = NeonAmber, modifier = Modifier.size(20.dp))
                        Text("INBOX ACCESS & AI TRIAGE", style = MaterialTheme.typography.labelMedium, color = NeonAmber)
                    }
                    Text(
                        text = "Open your real mail app or Gmail below. Auto-reading a live inbox needs Google OAuth; paste any email below for instant keyless AI triage, reply drafts, and subscription detection.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MistSlate
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                MuseConnectors.openEmailInboxApp(context)
                                onRecordAudit("Inbox Opened", "Default Mail App", MuseRiskLevel.LOW, "Allowed")
                            },
                            border = BorderStroke(1.dp, NeonAmber.copy(alpha = 0.65f)),
                            modifier = Modifier.weight(1f).height(48.dp)
                        ) {
                            Text("Mail App", color = NeonAmber, maxLines = 1)
                        }
                        OutlinedButton(
                            onClick = {
                                MuseConnectors.openGmailWeb(context, "is:unread")
                                onRecordAudit("Gmail Opened", "Unread search", MuseRiskLevel.LOW, "Allowed")
                            },
                            border = BorderStroke(1.dp, NeonCyan.copy(alpha = 0.65f)),
                            modifier = Modifier.weight(1f).height(48.dp)
                        ) {
                            Text("Unread Gmail", color = NeonCyan, maxLines = 1)
                        }
                    }
                    OutlinedButton(
                        onClick = {
                            MuseConnectors.openGmailWeb(context, "subscription OR receipt OR renewal OR unsubscribe")
                            onRecordAudit("Gmail Opened", "Subscription/receipt search", MuseRiskLevel.LOW, "Allowed")
                        },
                        border = BorderStroke(1.dp, NeonMagenta.copy(alpha = 0.6f)),
                        modifier = Modifier.fillMaxWidth().height(48.dp)
                    ) {
                        Text("Find Subscriptions & Receipts in Gmail", color = NeonMagenta, maxLines = 1)
                    }
                    OutlinedTextField(
                        value = emailDraft,
                        onValueChange = { emailDraft = it },
                        placeholder = { Text("Paste any email text to summarize & draft reply…", color = MistSlate) },
                        colors = lifeFieldColors(),
                        minLines = 3,
                        maxLines = 6,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("muse_email_triage_input")
                    )
                    Button(
                        onClick = {
                            val raw = emailDraft
                            emailDraft = ""
                            onTriageEmail(raw)
                        },
                        enabled = !isBusy && emailDraft.isNotBlank(),
                        colors = ButtonDefaults.buttonColors(containerColor = NeonAmber, contentColor = ObsidianVoid),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("muse_triage_email_button")
                    ) {
                        Text("Summarize, Detect Billing & Draft Reply", fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }

        if (emails.isEmpty()) {
            item {
                ExtrasEmptyCard(
                    title = "No triaged emails yet",
                    body = "Paste any email above. Muse summarizes it, extracts action items, flags recurring charges, and prepares a reply for your approval."
                )
            }
        } else {
            items(emails, key = { it.id }) { item ->
                val accent = when (item.priority) {
                    MuseEmailPriority.URGENT -> NeonCoral
                    MuseEmailPriority.ACTION -> NeonAmber
                    MuseEmailPriority.SUBSCRIPTION -> NeonMagenta
                    MuseEmailPriority.FYI -> NeonCyan
                }
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = CyberSurfaceElevated.copy(alpha = 0.92f),
                    border = BorderStroke(1.dp, accent.copy(alpha = 0.45f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "${item.priority.label.uppercase()} • ${item.sender}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = accent,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = item.subject,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = StarlightWhite,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                            IconButton(
                                onClick = { onDeleteEmail(item.id) },
                                modifier = Modifier.minimumInteractiveComponentSize()
                            ) {
                                Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete triaged email", tint = MistSlate)
                            }
                        }
                        Text(item.summary, style = MaterialTheme.typography.bodySmall, color = MistSlate)
                        item.actionItems.forEach { task ->
                            Text("• $task", style = MaterialTheme.typography.bodySmall, color = StarlightWhite)
                        }
                        if (item.detectedSubscriptionName.isNotBlank()) {
                            OutlinedButton(
                                onClick = { onAddDetectedSubscription(item) },
                                border = BorderStroke(1.dp, NeonMagenta.copy(alpha = 0.65f)),
                                modifier = Modifier.fillMaxWidth().height(48.dp)
                            ) {
                                Text(
                                    text = if (item.detectedAmount > 0.0) {
                                        "Track Sub: ${item.detectedSubscriptionName} ($${String.format(Locale.US, "%.2f", item.detectedAmount)})"
                                    } else {
                                        "Track Sub: ${item.detectedSubscriptionName}"
                                    },
                                    color = NeonMagenta,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        if (item.suggestedReply.isNotBlank()) {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = CyberSurface,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = "Draft Reply: ${item.suggestedReply}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = StarlightWhite,
                                    modifier = Modifier.padding(10.dp)
                                )
                            }
                            Button(
                                onClick = { onQueueReply(item) },
                                colors = ButtonDefaults.buttonColors(containerColor = NeonCyan, contentColor = ObsidianVoid),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.fillMaxWidth().height(48.dp)
                            ) {
                                Text("Queue Reply in Approvals", fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun MuseSubscriptionsSection(
    subscriptions: List<MuseSubscriptionItem>,
    latestAudit: MuseSubscriptionAudit?,
    isBusy: Boolean,
    onAddSubscription: (String, Double, MuseSubscriptionCycle, String) -> Unit,
    onRunAudit: () -> Unit,
    onQueueCancel: (MuseSubscriptionItem) -> Unit,
    onMarkCancelled: (String) -> Unit,
    onDeleteSubscription: (String) -> Unit,
    onOpenCardsWallet: () -> Unit,
    onRecordAudit: (String, String, MuseRiskLevel, String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var name by rememberSaveable { mutableStateOf("") }
    var amountText by rememberSaveable { mutableStateOf("") }
    var cycle by rememberSaveable { mutableStateOf(MuseSubscriptionCycle.MONTHLY) }
    var category by rememberSaveable { mutableStateOf("Streaming") }

    val activeMonthlyTotal = remember(subscriptions) {
        subscriptions
            .filter { it.status != MuseSubscriptionStatus.CANCELLED }
            .sumOf { it.monthlyCost }
    }

    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Spend summary + Cards Wallet shortcut
        item {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = CyberSurfaceElevated.copy(alpha = 0.94f),
                border = BorderStroke(1.dp, NeonMagenta.copy(alpha = 0.5f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text("MONTHLY SUBSCRIPTIONS", style = MaterialTheme.typography.labelMedium, color = NeonMagenta)
                            Text(
                                text = "$${String.format(Locale.US, "%.2f", activeMonthlyTotal)} / mo",
                                style = MaterialTheme.typography.headlineSmall,
                                color = StarlightWhite,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "$${String.format(Locale.US, "%.2f", activeMonthlyTotal * 12.0)} estimated per year",
                                style = MaterialTheme.typography.labelSmall,
                                color = MistSlate
                            )
                        }
                        OutlinedButton(
                            onClick = onOpenCardsWallet,
                            border = BorderStroke(1.dp, NeonCyan.copy(alpha = 0.65f)),
                            modifier = Modifier.height(48.dp)
                        ) {
                            Icon(Icons.Outlined.CreditCard, contentDescription = null, tint = NeonCyan, modifier = Modifier.padding(end = 6.dp).size(18.dp))
                            Text("Cards Wallet", color = NeonCyan, maxLines = 1)
                        }
                    }

                    Button(
                        onClick = onRunAudit,
                        enabled = !isBusy && subscriptions.any { it.status != MuseSubscriptionStatus.CANCELLED },
                        colors = ButtonDefaults.buttonColors(containerColor = NeonMagenta, contentColor = ObsidianVoid),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth().height(48.dp).testTag("muse_audit_subs_button")
                    ) {
                        Icon(Icons.Outlined.AutoAwesome, contentDescription = null, modifier = Modifier.padding(end = 6.dp).size(18.dp))
                        Text("Find Extra Subs to Cancel (AI Audit)", fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }

        // Latest audit results
        if (latestAudit != null) {
            item {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = CyberSurface,
                    border = BorderStroke(1.dp, NeonMint.copy(alpha = 0.55f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "AUDIT • EST. SAVE $${String.format(Locale.US, "%.2f", latestAudit.estimatedMonthlySavings)}/MO",
                            style = MaterialTheme.typography.labelSmall,
                            color = NeonMint
                        )
                        Text(latestAudit.headline, style = MaterialTheme.typography.titleSmall, color = StarlightWhite, fontWeight = FontWeight.SemiBold)
                        latestAudit.recommendations.forEach { rec ->
                            Text("• $rec", style = MaterialTheme.typography.bodySmall, color = MistSlate)
                        }
                    }
                }
            }
        }

        // Add subscription form
        item {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = CyberSurfaceElevated.copy(alpha = 0.9f),
                border = BorderStroke(1.dp, SubtleOutline),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("TRACK A SUBSCRIPTION", style = MaterialTheme.typography.labelSmall, color = NeonCyan)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = name,
                            onValueChange = { name = it },
                            placeholder = { Text("Service (e.g. Netflix)", color = MistSlate) },
                            singleLine = true,
                            colors = lifeFieldColors(),
                            modifier = Modifier.weight(1.4f).testTag("muse_sub_name_input")
                        )
                        OutlinedTextField(
                            value = amountText,
                            onValueChange = { amountText = it },
                            placeholder = { Text("$15.99", color = MistSlate) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            colors = lifeFieldColors(),
                            modifier = Modifier.weight(1f).testTag("muse_sub_amount_input")
                        )
                    }
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(MuseSubscriptionCycle.entries) { opt ->
                            FilterChip(
                                selected = cycle == opt,
                                onClick = { cycle = opt },
                                label = { Text(opt.label) },
                                colors = FilterChipDefaults.filterChipColors(
                                    containerColor = CyberSurface,
                                    labelColor = MistSlate,
                                    selectedContainerColor = NeonCyan.copy(alpha = 0.22f),
                                    selectedLabelColor = NeonCyan
                                )
                            )
                        }
                    }
                    Button(
                        onClick = {
                            val parsed = amountText.filter { it.isDigit() || it == '.' }.toDoubleOrNull() ?: 0.0
                            onAddSubscription(name, parsed, cycle, category)
                            name = ""
                            amountText = ""
                        },
                        enabled = name.isNotBlank(),
                        colors = ButtonDefaults.buttonColors(containerColor = NeonCyan, contentColor = ObsidianVoid),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth().height(48.dp).testTag("muse_add_sub_button")
                    ) {
                        Text("Add Subscription", fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }

        // Tracked list
        if (subscriptions.isEmpty()) {
            item {
                ExtrasEmptyCard(
                    title = "No subscriptions tracked yet",
                    body = "Add services above or detect them automatically from pasted billing emails in the Emails tab, then run an AI audit or jump to official cancel pages below."
                )
            }
        } else {
            items(subscriptions, key = { it.id }) { sub ->
                val badgeColor = when (sub.status) {
                    MuseSubscriptionStatus.ACTIVE -> NeonCyan
                    MuseSubscriptionStatus.REVIEW -> NeonAmber
                    MuseSubscriptionStatus.CANCEL_QUEUED -> NeonMagenta
                    MuseSubscriptionStatus.CANCELLED -> NeonMint
                }
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = CyberSurfaceElevated.copy(alpha = 0.9f),
                    border = BorderStroke(1.dp, badgeColor.copy(alpha = 0.45f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "${sub.status.label.uppercase()} • ${sub.cycle.label}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = badgeColor
                                )
                                Text(
                                    text = "${sub.name} — $${String.format(Locale.US, "%.2f", sub.amount)}",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = StarlightWhite,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                            IconButton(
                                onClick = { onDeleteSubscription(sub.id) },
                                modifier = Modifier.minimumInteractiveComponentSize()
                            ) {
                                Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete subscription", tint = MistSlate)
                            }
                        }
                        if (sub.status != MuseSubscriptionStatus.CANCELLED) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(
                                    onClick = { onQueueCancel(sub) },
                                    border = BorderStroke(1.dp, NeonCoral.copy(alpha = 0.65f)),
                                    modifier = Modifier.weight(1f).height(48.dp)
                                ) {
                                    Icon(Icons.Outlined.Cancel, contentDescription = null, tint = NeonCoral, modifier = Modifier.padding(end = 4.dp).size(16.dp))
                                    Text("Cancel Draft", color = NeonCoral, maxLines = 1)
                                }
                                OutlinedButton(
                                    onClick = {
                                        if (sub.cancelUrl.isNotBlank()) {
                                            ExternalAiHandoff.launchCustomTabOrBrowser(context, sub.cancelUrl)
                                            onRecordAudit("Cancel Portal Opened", sub.name, MuseRiskLevel.HIGH, "Allowed")
                                        } else {
                                            onMarkCancelled(sub.id)
                                        }
                                    },
                                    border = BorderStroke(1.dp, NeonMint.copy(alpha = 0.65f)),
                                    modifier = Modifier.weight(1f).height(48.dp)
                                ) {
                                    Icon(
                                        imageVector = if (sub.cancelUrl.isNotBlank()) Icons.AutoMirrored.Rounded.OpenInNew else Icons.Outlined.CheckCircle,
                                        contentDescription = null,
                                        tint = NeonMint,
                                        modifier = Modifier.padding(end = 4.dp).size(16.dp)
                                    )
                                    Text(if (sub.cancelUrl.isNotBlank()) "Cancel Page" else "Mark Done", color = NeonMint, maxLines = 1)
                                }
                            }
                        }
                    }
                }
            }
        }

        // Official cancellation portal directory
        item {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(Icons.AutoMirrored.Outlined.ReceiptLong, contentDescription = null, tint = NeonCyan, modifier = Modifier.size(18.dp))
                Text("OFFICIAL CANCEL PORTALS", style = MaterialTheme.typography.labelMedium, color = NeonCyan)
            }
        }
        items(SubscriptionPortals.directory, key = { it.name }) { portal ->
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = CyberSurface,
                border = BorderStroke(1.dp, SubtleOutline),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        ExternalAiHandoff.launchCustomTabOrBrowser(context, portal.manageUrl)
                        onRecordAudit("Cancel Portal Opened", portal.name, MuseRiskLevel.MEDIUM, "Allowed")
                    }
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(portal.name, style = MaterialTheme.typography.bodyMedium, color = StarlightWhite, fontWeight = FontWeight.Medium)
                        Text(portal.category, style = MaterialTheme.typography.labelSmall, color = MistSlate)
                    }
                    Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = "Open ${portal.name}", tint = NeonCyan, modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}

@Composable
fun MuseFlightsSection(
    savedCards: List<SavedCard>,
    selectedCardId: String?,
    onSelectCard: (String) -> Unit,
    onAddCard: (String, String, String, String) -> Boolean,
    onOpenCardsWallet: () -> Unit,
    onQueueFlightApproval: (String, String, String, String, String) -> Unit,
    onOpenShopFlights: () -> Unit,
    onRecordAudit: (String, String, MuseRiskLevel, String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var origin by rememberSaveable { mutableStateOf("") }
    var dest by rememberSaveable { mutableStateOf("") }
    var date by rememberSaveable { mutableStateOf(com.example.travel.FlightBookingValidator.defaultDepartureDate(7)) }
    var dateError by rememberSaveable { mutableStateOf<String?>(null) }
    var cabin by rememberSaveable { mutableStateOf("Economy") }
    var selectedCarrierCode by rememberSaveable { mutableStateOf("UA") }
    var showAddCard by rememberSaveable { mutableStateOf(false) }
    var cardholderName by rememberSaveable { mutableStateOf("") }
    var cardNumber by remember { mutableStateOf("") }
    var expiry by rememberSaveable { mutableStateOf("") }
    var cvc by remember { mutableStateOf("") }
    var cardError by rememberSaveable { mutableStateOf<String?>(null) }
    val selectedCarrier = AirlineDirectory.findByCode(selectedCarrierCode)
    val selectedCard = savedCards.firstOrNull { it.id == selectedCardId } ?: savedCards.firstOrNull()
    val cabins = listOf("Economy", "Premium Economy", "Business", "First")

    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Payment Card selector & inline Add Card form (reuses existing CardValidator wallet)
        item {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = CyberSurfaceElevated.copy(alpha = 0.94f),
                border = BorderStroke(1.dp, NeonMagenta.copy(alpha = 0.5f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Outlined.CreditCard, contentDescription = null, tint = NeonMagenta, modifier = Modifier.size(20.dp))
                            Text("PAYMENT CARD FOR FLIGHTS", style = MaterialTheme.typography.labelMedium, color = NeonMagenta)
                        }
                        OutlinedButton(
                            onClick = { showAddCard = !showAddCard },
                            border = BorderStroke(1.dp, NeonCyan.copy(alpha = 0.6f)),
                            modifier = Modifier.height(48.dp).testTag("muse_flights_toggle_add_card")
                        ) {
                            Text(if (showAddCard) "Hide" else "+ Add Card", color = NeonCyan, maxLines = 1)
                        }
                    }

                    if (savedCards.isEmpty()) {
                        Text(
                            text = "No cards saved yet. Add a card below or open the full Cards Wallet (stores masked last 4 digits only—never raw card numbers).",
                            style = MaterialTheme.typography.bodySmall,
                            color = MistSlate
                        )
                    } else {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(savedCards, key = { it.id }) { card ->
                                val isChosen = card.id == selectedCard?.id
                                FilterChip(
                                    selected = isChosen,
                                    onClick = { onSelectCard(card.id) },
                                    label = {
                                        Text("${card.network.displayName} •••• ${card.maskedLast4}")
                                    },
                                    colors = FilterChipDefaults.filterChipColors(
                                        containerColor = CyberSurface,
                                        labelColor = MistSlate,
                                        selectedContainerColor = NeonMint.copy(alpha = 0.22f),
                                        selectedLabelColor = NeonMint
                                    )
                                )
                            }
                        }
                    }

                    if (showAddCard) {
                        if (!BuildConfig.DEBUG) {
                            Text(
                                text = "Production builds do not collect raw card numbers or CVCs and use no third-party payment processors. Memberships use Google Play Billing, and flights check out directly on the airline's official site.",
                                style = MaterialTheme.typography.bodySmall,
                                color = NeonMint,
                                modifier = Modifier.testTag("muse_flight_release_hosted_notice")
                            )
                        } else {
                        val check = CardValidator.validate(cardholderName, cardNumber, expiry, cvc)
                        OutlinedTextField(
                            value = cardholderName,
                            onValueChange = { cardholderName = it; cardError = null },
                            label = { Text("Cardholder Name") },
                            singleLine = true,
                            colors = lifeFieldColors(),
                            modifier = Modifier.fillMaxWidth().testTag("muse_flight_card_name")
                        )
                        OutlinedTextField(
                            value = cardNumber,
                            onValueChange = { cardNumber = CardValidator.formatCardNumber(it); cardError = null },
                            label = { Text("Card Number (${check.network.displayName})") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            colors = lifeFieldColors(),
                            modifier = Modifier.fillMaxWidth().testTag("muse_flight_card_number")
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = expiry,
                                onValueChange = { expiry = it.take(5); cardError = null },
                                label = { Text("MM/YY") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                colors = lifeFieldColors(),
                                modifier = Modifier.weight(1f).testTag("muse_flight_card_expiry")
                            )
                            OutlinedTextField(
                                value = cvc,
                                onValueChange = { cvc = it.filter { ch -> ch.isDigit() }.take(4); cardError = null },
                                label = { Text("CVC") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                colors = lifeFieldColors(),
                                modifier = Modifier.weight(1f).testTag("muse_flight_card_cvc")
                            )
                        }
                        if (cardError != null) {
                            Text(cardError.orEmpty(), style = MaterialTheme.typography.labelSmall, color = NeonCoral)
                        }
                        Button(
                            onClick = {
                                val ok = onAddCard(cardholderName, cardNumber, expiry, cvc)
                                if (ok) {
                                    onRecordAudit("Payment Card Added", "Saved ${check.network.displayName} •••• ${check.last4} to Wallet", MuseRiskLevel.HIGH, "Masked")
                                    cardholderName = ""
                                    cardNumber = ""
                                    expiry = ""
                                    cvc = ""
                                    cardError = null
                                    showAddCard = false
                                } else {
                                    cardError = check.summaryError ?: "Check card number, expiry (MM/YY), and CVC."
                                }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = NeonMint, contentColor = ObsidianVoid),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth().height(48.dp).testTag("muse_flight_save_card_button")
                        ) {
                            Text("Verify & Save Card to Wallet", fontWeight = FontWeight.SemiBold)
                        }
                        }
                    }

                    OutlinedButton(
                        onClick = onOpenCardsWallet,
                        border = BorderStroke(1.dp, SubtleOutline),
                        modifier = Modifier.fillMaxWidth().height(48.dp)
                    ) {
                        Text("Open Full Cards Wallet", color = StarlightWhite)
                    }
                }
            }
        }

        item {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = CyberSurfaceElevated.copy(alpha = 0.94f),
                border = BorderStroke(1.dp, NeonCyan.copy(alpha = 0.5f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Outlined.FlightTakeoff, contentDescription = null, tint = NeonCyan, modifier = Modifier.size(20.dp))
                        Text("FLIGHT SEARCH & BOOKING LAUNCHER", style = MaterialTheme.typography.labelMedium, color = NeonCyan)
                    }
                    Text(
                        text = "Search live fares on Google Flights or open official airline checkout directly in a dark Chrome Custom Tab. Final ticket payment always happens securely on the airline site.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MistSlate
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = origin,
                            onValueChange = { origin = it.filter { ch -> ch.isLetter() }.uppercase().take(3); dateError = null },
                            label = { Text("From") },
                            placeholder = { Text("e.g. AUS") },
                            singleLine = true,
                            colors = lifeFieldColors(),
                            modifier = Modifier.weight(1f).testTag("muse_flight_origin_input")
                        )
                        OutlinedTextField(
                            value = dest,
                            onValueChange = { dest = it.filter { ch -> ch.isLetter() }.uppercase().take(3); dateError = null },
                            label = { Text("To") },
                            placeholder = { Text("e.g. CDG") },
                            singleLine = true,
                            colors = lifeFieldColors(),
                            modifier = Modifier.weight(1f).testTag("muse_flight_dest_input")
                        )
                    }
                    FlightDatePickerField(
                        value = date,
                        label = "Departure Date",
                        onDateSelected = {
                            date = it
                            dateError = null
                        },
                        minDateIso = com.example.travel.FlightBookingValidator.todayIsoDate(),
                        maxDateIso = com.example.travel.FlightBookingValidator.defaultDepartureDate(365),
                        isError = !dateError.isNullOrBlank(),
                        colors = lifeFieldColors(),
                        fieldTestTag = "muse_flight_date_input",
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (!dateError.isNullOrBlank()) {
                        Text(
                            text = dateError!!,
                            style = MaterialTheme.typography.bodySmall,
                            color = NeonCoral
                        )
                    }
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(cabins) { item ->
                            FilterChip(
                                selected = cabin == item,
                                onClick = { cabin = item },
                                label = { Text(item) },
                                colors = FilterChipDefaults.filterChipColors(
                                    containerColor = CyberSurface,
                                    labelColor = MistSlate,
                                    selectedContainerColor = NeonCyan.copy(alpha = 0.22f),
                                    selectedLabelColor = NeonCyan
                                )
                            )
                        }
                    }
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(AirlineDirectory.carriers, key = { it.code }) { carrier ->
                            FilterChip(
                                selected = carrier.code == selectedCarrierCode,
                                onClick = { selectedCarrierCode = carrier.code },
                                label = { Text(carrier.code) },
                                colors = FilterChipDefaults.filterChipColors(
                                    containerColor = CyberSurface,
                                    labelColor = MistSlate,
                                    selectedContainerColor = Ultraviolet.copy(alpha = 0.3f),
                                    selectedLabelColor = StarlightWhite
                                )
                            )
                        }
                    }
                    Text(
                        text = "Selected: ${selectedCarrier.name} (${selectedCarrier.alliance})",
                        style = MaterialTheme.typography.labelSmall,
                        color = NeonMint
                    )
                    Button(
                        onClick = {
                            val err = com.example.travel.FlightBookingValidator.validateSearchRequest(
                                com.example.travel.FlightSearchRequest(origin, dest, date, cabin, 1)
                            )
                            if (err != null) {
                                dateError = err
                                return@Button
                            }
                            dateError = null
                            val url = AirlineDirectory.buildGoogleFlightsUrl(origin, dest, date, cabin, selectedCarrierCode)
                            ExternalAiHandoff.launchCustomTabOrBrowser(context, url)
                            onRecordAudit("Google Flights Opened", "$origin → $dest ($date)", MuseRiskLevel.MEDIUM, "Allowed")
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = NeonCyan, contentColor = ObsidianVoid),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth().height(48.dp).testTag("muse_search_flights_button")
                    ) {
                        Text("Compare Live Fares on Google Flights", fontWeight = FontWeight.SemiBold)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                ExternalAiHandoff.launchTrustedCheckoutUrl(context, selectedCarrier.bookingUrl)
                                onRecordAudit("Airline Booking Opened", selectedCarrier.name, MuseRiskLevel.HIGH, "Allowed")
                            },
                            border = BorderStroke(1.dp, NeonMagenta.copy(alpha = 0.65f)),
                            modifier = Modifier.weight(1f).height(48.dp)
                        ) {
                            Text("Book ${selectedCarrier.code}", color = NeonMagenta, maxLines = 1)
                        }
                        OutlinedButton(
                            onClick = {
                                val err = com.example.travel.FlightBookingValidator.validateSearchRequest(
                                    com.example.travel.FlightSearchRequest(origin, dest, date, cabin, 1)
                                )
                                if (err != null) {
                                    dateError = err
                                    return@OutlinedButton
                                }
                                dateError = null
                                onQueueFlightApproval(origin, dest, date, cabin, selectedCarrier.name)
                            },
                            border = BorderStroke(1.dp, NeonAmber.copy(alpha = 0.65f)),
                            modifier = Modifier.weight(1f).height(48.dp)
                        ) {
                            Text("Queue Approval", color = NeonAmber, maxLines = 1)
                        }
                    }
                    OutlinedButton(
                        onClick = onOpenShopFlights,
                        border = BorderStroke(1.dp, NeonMint.copy(alpha = 0.65f)),
                        modifier = Modifier.fillMaxWidth().height(48.dp)
                    ) {
                        Icon(Icons.Outlined.ShoppingBag, contentDescription = null, tint = NeonMint, modifier = Modifier.padding(end = 6.dp).size(18.dp))
                        Text("Open In-App Shop Flight Builder", color = NeonMint)
                    }
                }
            }
        }
    }
}
