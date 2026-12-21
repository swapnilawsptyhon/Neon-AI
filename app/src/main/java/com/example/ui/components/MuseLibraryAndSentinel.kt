package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.ai.ExternalAiHandoff
import com.example.model.MuseAuditEntry
import com.example.model.MuseGoal
import com.example.model.MuseRiskLevel
import com.example.model.MuseSentinelPolicy
import com.example.model.MuseSideThread
import com.example.model.MuseSpace
import com.example.model.MuseStoryboard
import com.example.muse.MuseConnectors
import com.example.ui.theme.CyberSurface
import com.example.ui.theme.CyberSurfaceElevated
import com.example.ui.theme.MistSlate
import com.example.ui.theme.NeonAmber
import com.example.ui.theme.NeonCoral
import com.example.ui.theme.NeonCyan
import com.example.ui.theme.NeonMagenta
import com.example.ui.theme.NeonMint
import com.example.ui.theme.StarlightWhite
import com.example.ui.theme.SubtleOutline

private data class LibraryArtifact(
    val id: String,
    val type: String,
    val title: String,
    val subtitle: String,
    val exportText: String
)

@Composable
fun MuseLibrarySection(
    goals: List<MuseGoal>,
    spaces: List<MuseSpace>,
    storyboards: List<MuseStoryboard>,
    threads: List<MuseSideThread>,
    onRecordAudit: (String, String, MuseRiskLevel, String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf("All") }
    val filters = listOf("All", "Goals", "Spaces", "Storyboards", "Side Chats")

    val artifacts = remember(goals, spaces, storyboards, threads) {
        buildList {
            goals.forEach { g ->
                add(
                    LibraryArtifact(
                        id = "goal_${g.id}",
                        type = "Goals",
                        title = g.title,
                        subtitle = "${g.category} • ${g.completedCount}/${g.steps.size} steps • ${g.createdAt}",
                        exportText = buildString {
                            appendLine(g.title)
                            appendLine(g.summary)
                            g.steps.forEachIndexed { idx, s ->
                                appendLine("${idx + 1}. [${if (s.isDone) "x" else " "}] ${s.title}")
                            }
                        }
                    )
                )
            }
            spaces.forEach { sp ->
                add(
                    LibraryArtifact(
                        id = "space_${sp.id}",
                        type = "Spaces",
                        title = sp.title,
                        subtitle = "${sp.items.size} items • ${if (sp.isCounterMode) "Counter" else "Checklist"}",
                        exportText = buildString {
                            appendLine(sp.title)
                            if (sp.subtitle.isNotBlank()) appendLine(sp.subtitle)
                            sp.items.forEach { item ->
                                if (sp.isCounterMode) {
                                    appendLine("- ${item.label}: ${item.count}/${item.target} ${sp.unit}")
                                } else {
                                    appendLine("- [${if (item.isDone) "x" else " "}] ${item.label}")
                                }
                            }
                        }
                    )
                )
            }
            storyboards.forEach { sb ->
                add(
                    LibraryArtifact(
                        id = "sb_${sb.id}",
                        type = "Storyboards",
                        title = sb.title,
                        subtitle = "${sb.style} • ${sb.totalDurationSec}s • ${sb.scenes.size} scenes",
                        exportText = buildString {
                            appendLine("${sb.title} (${sb.totalDurationSec}s • ${sb.style})")
                            appendLine(sb.summary)
                            sb.scenes.forEach { sc ->
                                appendLine("Scene ${sc.sceneNumber} (${sc.durationSec}s): ${sc.visualPrompt} [Camera: ${sc.cameraMotion}] [Audio: ${sc.audioCue}]")
                            }
                        }
                    )
                )
            }
            threads.forEach { th ->
                add(
                    LibraryArtifact(
                        id = "th_${th.id}",
                        type = "Side Chats",
                        title = th.title,
                        subtitle = "${th.messages.size} messages • ${th.updatedAt}",
                        exportText = buildString {
                            appendLine("Side Chat: ${th.title}")
                            th.messages.forEach { m ->
                                appendLine("${if (m.isUser) "You" else "Muse"}: ${m.text}")
                            }
                        }
                    )
                )
            }
        }
    }

    val filtered = remember(artifacts, query, filter) {
        val q = query.trim().lowercase()
        artifacts.filter { item ->
            val matchesFilter = filter == "All" || item.type == filter
            val matchesQuery = q.isEmpty() ||
                item.title.lowercase().contains(q) ||
                item.subtitle.lowercase().contains(q) ||
                item.exportText.lowercase().contains(q)
            matchesFilter && matchesQuery
        }
    }

    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(Icons.Outlined.FolderOpen, contentDescription = null, tint = NeonCyan, modifier = Modifier.size(18.dp))
                Text(
                    text = "ARTIFACT LIBRARY (${artifacts.size})",
                    style = MaterialTheme.typography.labelMedium,
                    color = NeonCyan
                )
            }
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("Search goals, Spaces, storyboards, chats…", color = MistSlate) },
                singleLine = true,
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
                    .fillMaxWidth()
                    .padding(top = 8.dp)
                    .testTag("muse_library_search_input")
            )
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(top = 8.dp)
            ) {
                items(filters) { chip ->
                    FilterChip(
                        selected = filter == chip,
                        onClick = { filter = chip },
                        label = { Text(chip, style = MaterialTheme.typography.labelSmall) },
                        colors = FilterChipDefaults.filterChipColors(
                            containerColor = CyberSurface,
                            labelColor = MistSlate,
                            selectedContainerColor = NeonCyan.copy(alpha = 0.22f),
                            selectedLabelColor = NeonCyan
                        )
                    )
                }
            }
        }

        if (filtered.isEmpty()) {
            item {
                ExtrasEmptyCard(
                    title = if (artifacts.isEmpty()) "Library is empty" else "No matching artifacts",
                    body = "Everything Muse creates across Goals, Spaces, Storyboards, and Side Chats is automatically indexed here for quick search and sharing."
                )
            }
        } else {
            items(filtered, key = { it.id }) { item ->
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = CyberSurfaceElevated.copy(alpha = 0.9f),
                    border = BorderStroke(1.dp, SubtleOutline),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(
                                text = item.type.uppercase(),
                                style = MaterialTheme.typography.labelSmall,
                                color = when (item.type) {
                                    "Goals" -> NeonCyan
                                    "Spaces" -> NeonMint
                                    "Storyboards" -> NeonMagenta
                                    else -> NeonAmber
                                }
                            )
                            Text(
                                text = item.title,
                                style = MaterialTheme.typography.titleSmall,
                                color = StarlightWhite,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = item.subtitle,
                                style = MaterialTheme.typography.labelSmall,
                                color = MistSlate,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        IconButton(
                            onClick = {
                                ExternalAiHandoff.copyPromptWithToast(context, item.title, item.exportText)
                            },
                            modifier = Modifier.minimumInteractiveComponentSize()
                        ) {
                            Icon(Icons.Outlined.ContentCopy, contentDescription = "Copy artifact", tint = NeonCyan)
                        }
                        IconButton(
                            onClick = {
                                MuseConnectors.shareText(context, item.title, item.exportText)
                                onRecordAudit("Artifact Shared", item.title, MuseRiskLevel.LOW, "Shared")
                            },
                            modifier = Modifier.minimumInteractiveComponentSize()
                        ) {
                            Icon(Icons.Outlined.Share, contentDescription = "Share artifact", tint = NeonMint)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun MuseSentinelSection(
    policy: MuseSentinelPolicy,
    auditLog: List<MuseAuditEntry>,
    onUpdatePolicy: (MuseSentinelPolicy) -> Unit,
    onClearAuditLog: () -> Unit,
    modifier: Modifier = Modifier
) {
    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = CyberSurfaceElevated.copy(alpha = 0.94f),
                border = BorderStroke(1.dp, NeonMint.copy(alpha = 0.55f)),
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
                        Icon(Icons.Outlined.Security, contentDescription = null, tint = NeonMint, modifier = Modifier.size(20.dp))
                        Text(
                            text = "SENTINEL SAFETY LAYER",
                            style = MaterialTheme.typography.labelMedium,
                            color = NeonMint
                        )
                    }
                    Text(
                        text = "Sentinel guards prompts and external actions on-device before anything leaves Neon AI—no plaintext credentials stored, no paid cloud VM needed.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MistSlate
                    )

                    SentinelToggleRow(
                        title = "Require Approval Gate",
                        subtitle = "Hold emails, bookings, and external actions until you approve.",
                        checked = policy.requireApprovalForSensitive,
                        onCheckedChange = { onUpdatePolicy(policy.copy(requireApprovalForSensitive = it)) }
                    )
                    SentinelToggleRow(
                        title = "Mask Sensitive Data (PII)",
                        subtitle = "Auto-redact emails, phone numbers, and card-like numbers before AI prompts.",
                        checked = policy.maskSensitiveData,
                        onCheckedChange = { onUpdatePolicy(policy.copy(maskSensitiveData = it)) }
                    )
                    SentinelToggleRow(
                        title = "Strict Host Allowlist",
                        subtitle = "Keep in-app fallback WebView locked to approved HTTPS AI hosts.",
                        checked = policy.strictHostGuard,
                        onCheckedChange = { onUpdatePolicy(policy.copy(strictHostGuard = it)) }
                    )
                    SentinelToggleRow(
                        title = "Record Audit Trail",
                        subtitle = "Log every plan, approval decision, redaction, and connector launch.",
                        checked = policy.auditAllEvents,
                        onCheckedChange = { onUpdatePolicy(policy.copy(auditAllEvents = it)) }
                    )
                }
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(Icons.Outlined.Shield, contentDescription = null, tint = NeonCyan, modifier = Modifier.size(16.dp))
                    Text(
                        text = "AUDIT TRAIL (${auditLog.size})",
                        style = MaterialTheme.typography.labelMedium,
                        color = NeonCyan
                    )
                }
                if (auditLog.isNotEmpty()) {
                    TextButton(
                        onClick = onClearAuditLog,
                        modifier = Modifier.minimumInteractiveComponentSize()
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.DeleteOutline,
                            contentDescription = "Clear audit log",
                            tint = MistSlate,
                            modifier = Modifier.size(16.dp).padding(end = 4.dp)
                        )
                        Text("Clear", color = MistSlate, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }

        if (auditLog.isEmpty()) {
            item {
                ExtrasEmptyCard(
                    title = "No Sentinel events recorded yet",
                    body = "Plans, approval decisions, PII redactions, heartbeat runs, and external app handoffs will appear here chronologically."
                )
            }
        } else {
            items(auditLog, key = { it.id }) { entry ->
                val accent = when (entry.risk) {
                    MuseRiskLevel.HIGH -> NeonCoral
                    MuseRiskLevel.MEDIUM -> NeonAmber
                    MuseRiskLevel.LOW -> NeonMint
                }
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = CyberSurface,
                    border = BorderStroke(1.dp, accent.copy(alpha = 0.4f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = entry.action,
                                style = MaterialTheme.typography.labelLarge,
                                color = StarlightWhite,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = "${entry.outcome.uppercase()} • ${entry.risk.label}",
                                style = MaterialTheme.typography.labelSmall,
                                color = accent
                            )
                        }
                        if (entry.detail.isNotBlank()) {
                            Text(
                                text = entry.detail,
                                style = MaterialTheme.typography.bodySmall,
                                color = MistSlate
                            )
                        }
                        Text(
                            text = entry.timestamp,
                            style = MaterialTheme.typography.labelSmall,
                            color = MistSlate.copy(alpha = 0.7f)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SentinelToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = StarlightWhite)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MistSlate)
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(checkedTrackColor = NeonMint)
        )
    }
}
