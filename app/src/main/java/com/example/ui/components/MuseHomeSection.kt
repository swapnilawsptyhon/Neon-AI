package com.example.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.CreditCard
import androidx.compose.material.icons.outlined.Email
import androidx.compose.material.icons.outlined.FlightTakeoff
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.Psychology
import androidx.compose.material.icons.automirrored.outlined.ReceiptLong
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.TrackChanges
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.ai.ExternalAiHandoff
import com.example.model.MuseApprovalItem
import com.example.model.MuseApprovalStatus
import com.example.model.MuseGoal
import com.example.model.MuseRiskLevel
import com.example.model.MuseSection
import com.example.model.MuseSubscriptionItem
import com.example.model.MuseSubscriptionStatus
import com.example.ui.screens.LocalOpenInAppWeb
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

private data class MuseBentoTile(
    val section: MuseSection,
    val title: String,
    val subtitle: String,
    val icon: ImageVector,
    val accent: Color
)

@Composable
fun MuseHomeSection(
    goals: List<MuseGoal>,
    approvals: List<MuseApprovalItem>,
    subscriptions: List<MuseSubscriptionItem>,
    memoriesCount: Int,
    sentinelActive: Boolean,
    isBusy: Boolean,
    onSelectSection: (MuseSection) -> Unit,
    onDispatchCommand: (String) -> Unit,
    onUpdateApprovalStatus: (String, MuseApprovalStatus) -> Unit,
    onVoiceInput: ((String) -> Unit) -> Unit,
    onOpenCardsWallet: () -> Unit,
    onRecordAudit: (String, String, MuseRiskLevel, String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val openInAppWeb = LocalOpenInAppWeb.current
    var command by rememberSaveable { mutableStateOf("") }

    val pendingApprovals = remember(approvals) {
        approvals.filter { it.status == MuseApprovalStatus.PENDING }
    }
    val topPending = pendingApprovals.firstOrNull()
    val topGoal = goals.firstOrNull()
    val monthlySubs = remember(subscriptions) {
        subscriptions.filter { it.status != MuseSubscriptionStatus.CANCELLED }.sumOf { it.monthlyCost }
    }

    val pulseTransition = rememberInfiniteTransition(label = "muse_orb_pulse")
    val orbScale by pulseTransition.animateFloat(
        initialValue = 0.94f,
        targetValue = 1.12f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2600, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "orb_scale"
    )
    val glowAlpha by pulseTransition.animateFloat(
        initialValue = 0.22f,
        targetValue = 0.48f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2600, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "orb_glow"
    )

    val quickSuggestions = listOf(
        "Plan a 5-day Tokyo trip",
        "Audit my subscriptions",
        "Check an email",
        "Build a workout Space",
        "Make a 30s storyboard"
    )

    val bentoTiles = remember {
        listOf(
            MuseBentoTile(MuseSection.EMAILS, "Inbox Triage", "Summarize & draft replies", Icons.Outlined.Email, NeonAmber),
            MuseBentoTile(MuseSection.SUBS, "Subscriptions", "Cut extra recurring spend", Icons.AutoMirrored.Outlined.ReceiptLong, NeonMagenta),
            MuseBentoTile(MuseSection.FLIGHTS, "Flight Desk", "Cards & live airline fares", Icons.Outlined.FlightTakeoff, NeonCyan),
            MuseBentoTile(MuseSection.IDEAS, "Proactive Ideas", "Smart AI next moves", Icons.Outlined.AutoAwesome, NeonMint),
            MuseBentoTile(MuseSection.THREADS, "Side Chats", "Isolated focused threads", Icons.Outlined.Forum, Ultraviolet),
            MuseBentoTile(MuseSection.ROUTINES, "Heartbeats", "Scheduled check-ins", Icons.Outlined.Schedule, NeonMint),
            MuseBentoTile(MuseSection.SPACES, "Spaces", "Custom tracker mini-apps", Icons.Outlined.GridView, NeonCyan),
            MuseBentoTile(MuseSection.CREATE, "30s Studio", "Multi-scene storyboards", Icons.Outlined.Movie, NeonMagenta),
            MuseBentoTile(MuseSection.MEMORY, "Memory", "Persistent preferences", Icons.Outlined.Psychology, Ultraviolet),
            MuseBentoTile(MuseSection.LIBRARY, "Library", "Search & share artifacts", Icons.Outlined.FolderOpen, NeonAmber),
            MuseBentoTile(MuseSection.SENTINEL, "Sentinel", "Guardrails & audit log", Icons.Outlined.Security, NeonMint),
            MuseBentoTile(MuseSection.CONNECT, "Connect", "muse.ai • Meta • WhatsApp", Icons.Outlined.TrackChanges, NeonCyan)
        )
    }

    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Ambient Hero Orb & Universal Command Bar
        item {
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = CyberSurfaceElevated.copy(alpha = 0.94f),
                border = BorderStroke(
                    1.dp,
                    Brush.linearGradient(
                        listOf(NeonCyan.copy(alpha = 0.6f), Ultraviolet.copy(alpha = 0.45f), NeonMagenta.copy(alpha = 0.6f))
                    )
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(contentAlignment = Alignment.Center, modifier = Modifier.size(94.dp)) {
                        Box(
                            modifier = Modifier
                                .size(92.dp)
                                .scale(orbScale)
                                .background(
                                    brush = Brush.radialGradient(
                                        listOf(
                                            NeonMagenta.copy(alpha = glowAlpha),
                                            NeonCyan.copy(alpha = glowAlpha * 0.7f),
                                            Color.Transparent
                                        )
                                    ),
                                    shape = CircleShape
                                )
                        )
                        MuseAiLogoBadge(size = 64.dp)
                    }

                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(
                            text = "What should Muse handle?",
                            style = MaterialTheme.typography.titleLarge,
                            color = StarlightWhite,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "${if (sentinelActive) "Sentinel Armed" else "Sentinel Paused"} • $memoriesCount memories active",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (sentinelActive) NeonMint else NeonAmber
                        )
                    }

                    // Smart Command Input
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        OutlinedTextField(
                            value = command,
                            onValueChange = { command = it },
                            placeholder = { Text("Ask Muse to plan, triage, or build…", color = MistSlate) },
                            singleLine = true,
                            shape = RoundedCornerShape(16.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = NeonCyan,
                                unfocusedBorderColor = SubtleOutline,
                                focusedTextColor = StarlightWhite,
                                unfocusedTextColor = StarlightWhite,
                                focusedContainerColor = CyberSurface,
                                unfocusedContainerColor = CyberSurface,
                                cursorColor = NeonCyan
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("muse_home_command_input")
                        )
                        IconButton(
                            onClick = {
                                onVoiceInput { spoken ->
                                    onDispatchCommand(spoken)
                                }
                            },
                            enabled = !isBusy,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .background(NeonMagenta.copy(alpha = 0.16f), CircleShape)
                                .testTag("muse_home_voice_button")
                        ) {
                            Icon(Icons.Outlined.Mic, contentDescription = "Speak command to Muse", tint = NeonMagenta)
                        }
                        IconButton(
                            onClick = {
                                val text = command.trim()
                                if (text.isNotEmpty()) {
                                    command = ""
                                    onDispatchCommand(text)
                                }
                            },
                            enabled = !isBusy && command.isNotBlank(),
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .background(NeonCyan.copy(alpha = 0.18f), CircleShape)
                                .testTag("muse_home_send_button")
                        ) {
                            Icon(Icons.AutoMirrored.Rounded.Send, contentDescription = "Send command", tint = NeonCyan)
                        }
                    }

                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(quickSuggestions) { chip ->
                            Surface(
                                shape = RoundedCornerShape(50),
                                color = CyberSurface,
                                border = BorderStroke(1.dp, SubtleOutline),
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .clickable(enabled = !isBusy) { onDispatchCommand(chip) }
                            ) {
                                Text(
                                    text = chip,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = StarlightWhite,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                                )
                            }
                        }
                    }
                }
            }
        }

        // 4-Up Live Telemetry Strip
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                MetricPill(
                    label = "Goals",
                    value = "${goals.size}",
                    accent = NeonCyan,
                    onClick = { onSelectSection(MuseSection.GOALS) },
                    modifier = Modifier.weight(1f)
                )
                MetricPill(
                    label = "Pending",
                    value = "${pendingApprovals.size}",
                    accent = if (pendingApprovals.isNotEmpty()) NeonAmber else MistSlate,
                    onClick = { onSelectSection(MuseSection.APPROVALS) },
                    modifier = Modifier.weight(1f)
                )
                MetricPill(
                    label = "Subs/mo",
                    value = "$${String.format(Locale.US, "%.0f", monthlySubs)}",
                    accent = NeonMagenta,
                    onClick = { onSelectSection(MuseSection.SUBS) },
                    modifier = Modifier.weight(1f)
                )
                MetricPill(
                    label = "Cards",
                    value = "Wallet",
                    accent = NeonMint,
                    onClick = onOpenCardsWallet,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        // Proactive Priority Card (Top pending approval or top goal)
        if (topPending != null) {
            item {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = NeonAmber.copy(alpha = 0.1f),
                    border = BorderStroke(1.dp, NeonAmber.copy(alpha = 0.6f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "APPROVAL NEEDED • ${topPending.kind.label.uppercase()}",
                            style = MaterialTheme.typography.labelSmall,
                            color = NeonAmber
                        )
                        Text(
                            text = topPending.title,
                            style = MaterialTheme.typography.titleSmall,
                            color = StarlightWhite,
                            fontWeight = FontWeight.SemiBold
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { onUpdateApprovalStatus(topPending.id, MuseApprovalStatus.APPROVED) },
                                colors = ButtonDefaults.buttonColors(containerColor = NeonMint, contentColor = ObsidianVoid),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.weight(1f).height(48.dp)
                            ) {
                                Text("Approve", fontWeight = FontWeight.SemiBold)
                            }
                            OutlinedButton(
                                onClick = { onSelectSection(MuseSection.APPROVALS) },
                                border = BorderStroke(1.dp, NeonAmber.copy(alpha = 0.7f)),
                                modifier = Modifier.weight(1f).height(48.dp)
                            ) {
                                Text("Review Queue", color = NeonAmber)
                            }
                        }
                    }
                }
            }
        } else if (topGoal != null) {
            item {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = CyberSurfaceElevated.copy(alpha = 0.9f),
                    border = BorderStroke(1.dp, NeonCyan.copy(alpha = 0.45f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onSelectSection(MuseSection.GOALS) }
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("ACTIVE GOAL", style = MaterialTheme.typography.labelSmall, color = NeonCyan)
                            Text(
                                "${topGoal.completedCount}/${topGoal.steps.size} done",
                                style = MaterialTheme.typography.labelSmall,
                                color = NeonMint
                            )
                        }
                        Text(
                            text = topGoal.title,
                            style = MaterialTheme.typography.titleSmall,
                            color = StarlightWhite,
                            fontWeight = FontWeight.SemiBold
                        )
                        LinearProgressIndicator(
                            progress = { topGoal.progress },
                            color = NeonMint,
                            trackColor = CyberSurface,
                            modifier = Modifier.fillMaxWidth().height(5.dp)
                        )
                    }
                }
            }
        }

        // 2-Column Bento Workspace Grid
        item {
            Text(
                text = "MUSE WORKSPACE",
                style = MaterialTheme.typography.labelMedium,
                color = NeonCyan
            )
        }
        items(bentoTiles.chunked(2)) { pair ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                pair.forEach { tile ->
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = CyberSurfaceElevated.copy(alpha = 0.9f),
                        border = BorderStroke(1.dp, tile.accent.copy(alpha = 0.35f)),
                        modifier = Modifier
                            .weight(1f)
                            .clickable { onSelectSection(tile.section) }
                            .testTag("muse_bento_${tile.section.name.lowercase()}")
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = tile.icon,
                                contentDescription = tile.title,
                                tint = tile.accent,
                                modifier = Modifier.size(22.dp)
                            )
                            Text(
                                text = tile.title,
                                style = MaterialTheme.typography.titleSmall,
                                color = StarlightWhite,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = tile.subtitle,
                                style = MaterialTheme.typography.labelSmall,
                                color = MistSlate,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }

        // Direct muse.ai Chrome Tab & In-App Web bar
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = {
                        ExternalAiHandoff.openMuseAiInApp(context, webViewFallback = openInAppWeb)
                        onRecordAudit("Connector Opened", "muse.ai (Chrome Tab)", MuseRiskLevel.LOW, "Allowed")
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = NeonMagenta, contentColor = ObsidianVoid),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.weight(1f).height(48.dp)
                ) {
                    Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.padding(end = 6.dp).size(16.dp))
                    Text("muse.ai Tab", fontWeight = FontWeight.SemiBold, maxLines = 1)
                }
                OutlinedButton(
                    onClick = {
                        ExternalAiHandoff.openMuseAiInWebView(context, webViewLauncher = openInAppWeb)
                        onRecordAudit("Connector Opened", "muse.ai (In-App View)", MuseRiskLevel.LOW, "Allowed")
                    },
                    border = BorderStroke(1.dp, NeonCyan.copy(alpha = 0.65f)),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.weight(1f).height(48.dp)
                ) {
                    Text("View In-App", color = NeonCyan, maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun MetricPill(
    label: String,
    value: String,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = CyberSurface,
        border = BorderStroke(1.dp, accent.copy(alpha = 0.4f)),
        modifier = modifier
            .minimumInteractiveComponentSize()
            .clickable(onClick = onClick)
    ) {
        Column(
            modifier = Modifier.padding(vertical = 10.dp, horizontal = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(value, style = MaterialTheme.typography.titleSmall, color = accent, fontWeight = FontWeight.Bold, maxLines = 1)
            Text(label, style = MaterialTheme.typography.labelSmall, color = MistSlate, maxLines = 1)
        }
    }
}
