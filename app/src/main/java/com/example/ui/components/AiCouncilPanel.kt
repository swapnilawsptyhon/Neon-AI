package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.ai.AiCouncilEntry
import com.example.ai.AiCouncilEntryStatus
import com.example.ai.AiCouncilUiState
import com.example.ai.ExternalAiHandoff
import com.example.ai.ExternalAiPlatform
import com.example.ui.screens.LocalOpenInAppWeb
import com.example.ui.theme.CyberSurface
import com.example.ui.theme.CyberSurfaceElevated
import com.example.ui.theme.MistSlate
import com.example.ui.theme.NeonAmber
import com.example.ui.theme.NeonCoral
import com.example.ui.theme.NeonCyan
import com.example.ui.theme.NeonMint
import com.example.ui.theme.StarlightWhite
import com.example.ui.theme.SubtleOutline

private fun researchAngleFor(platform: ExternalAiPlatform): String = when (platform) {
    ExternalAiPlatform.GROK -> "Live Web, X Posts & Breaking Updates"
    ExternalAiPlatform.CLAUDE -> "Deep Analysis, Code & Edge Cases"
    ExternalAiPlatform.CHATGPT -> "Practical Plan, Writing & Alternatives"
    ExternalAiPlatform.META_AI -> "Quick Takeaways & Visual/Media Ideas"
    ExternalAiPlatform.GEMINI -> "Structured Research & Action Checklist"
}

private fun researchingHintFor(platform: ExternalAiPlatform): String = when (platform) {
    ExternalAiPlatform.GROK -> "Checking real-time context & recent updates…"
    ExternalAiPlatform.CLAUDE -> "Analyzing structure, trade-offs & edge cases…"
    ExternalAiPlatform.CHATGPT -> "Drafting practical steps & alternatives…"
    ExternalAiPlatform.META_AI -> "Summarizing takeaways & visual ideas…"
    ExternalAiPlatform.GEMINI -> "Compiling structured research & checklist…"
}

@Composable
fun AiCouncilPanel(
    state: AiCouncilUiState,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (state is AiCouncilUiState.Idle) return

    val context = LocalContext.current
    val openInAppWeb = LocalOpenInAppWeb.current

    Surface(
        shape = RoundedCornerShape(22.dp),
        color = CyberSurfaceElevated,
        border = BorderStroke(1.dp, NeonCyan.copy(alpha = 0.4f)),
        modifier = modifier
            .fillMaxWidth()
            .testTag("ai_council_panel")
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    MetaAiOrb(
                        size = 24.dp,
                        animate = state is AiCouncilUiState.Researching,
                        showGlow = false
                    )
                    Column {
                        Text(
                            text = "Multi-AI Research Report",
                            style = MaterialTheme.typography.titleSmall,
                            color = StarlightWhite,
                            fontWeight = FontWeight.SemiBold
                        )
                        val subtitle = when (state) {
                            is AiCouncilUiState.Researching -> "Querying configured providers on your backend…"
                            is AiCouncilUiState.Completed -> "${state.result.completedCount}/${state.result.totalRequested} configured providers answered inline"
                            is AiCouncilUiState.NotConfigured -> "Backend offline — 5 official web handoffs ready"
                            is AiCouncilUiState.Error -> "Live backend unavailable — open each AI section below"
                            AiCouncilUiState.Idle -> ""
                        }
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.labelSmall,
                            color = MistSlate
                        )
                    }
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("dismiss_ai_council_button")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = "Close AI Council panel",
                        tint = MistSlate,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
            Text(
                text = "Your research prompt is sent to the selected external AI providers through the connected backend. Avoid submitting passwords, card numbers, or private secrets.",
                style = MaterialTheme.typography.labelSmall,
                color = MistSlate.copy(alpha = 0.85f)
            )

            when (state) {
                AiCouncilUiState.Idle -> Unit

                is AiCouncilUiState.Researching -> {
                    Text(
                        text = "Topic: ${state.prompt}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MistSlate
                    )
                    ExternalAiPlatform.allPlatforms.forEachIndexed { index, platform ->
                        DedicatedResearchingSection(
                            sectionNumber = index + 1,
                            platform = platform
                        )
                    }
                }

                is AiCouncilUiState.NotConfigured -> {
                    Text(
                        text = state.message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MistSlate
                    )
                    ExternalAiPlatform.allPlatforms.forEachIndexed { index, platform ->
                        DedicatedHandoffSection(
                            sectionNumber = index + 1,
                            platform = platform,
                            statusLabel = "Official Site",
                            statusColor = NeonAmber,
                            note = "Connect your HTTPS backend in Controls → Backend for inline answers, or tap below to research this topic directly on ${platform.displayHost} (tailored prompt auto-copied).",
                            onOpenPlatform = {
                                ExternalAiHandoff.openPlatformInApp(
                                    context = context,
                                    platform = platform,
                                    promptText = state.prompt,
                                    webViewFallback = openInAppWeb
                                )
                            }
                        )
                    }
                }

                is AiCouncilUiState.Error -> {
                    Text(
                        text = state.message,
                        style = MaterialTheme.typography.bodySmall,
                        color = NeonCoral
                    )
                    ExternalAiPlatform.allPlatforms.forEachIndexed { index, platform ->
                        DedicatedHandoffSection(
                            sectionNumber = index + 1,
                            platform = platform,
                            statusLabel = "Open Direct",
                            statusColor = NeonCoral,
                            note = "Could not fetch inline report from server. Open ${platform.displayName} directly with your tailored research prompt.",
                            onOpenPlatform = {
                                ExternalAiHandoff.openPlatformInApp(
                                    context = context,
                                    platform = platform,
                                    promptText = state.prompt,
                                    webViewFallback = openInAppWeb
                                )
                            }
                        )
                    }
                }

                is AiCouncilUiState.Completed -> {
                    val synth = state.result.synthesis
                    if (synth != null && synth.status == AiCouncilEntryStatus.OK && synth.summary.isNotBlank()) {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = NeonCyan.copy(alpha = 0.1f),
                            border = BorderStroke(1.dp, NeonCyan.copy(alpha = 0.45f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("council_synthesis_card")
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.AutoAwesome,
                                        contentDescription = null,
                                        tint = NeonCyan,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = "COMBINED CONSENSUS (${synth.sourcesCount} AI${if (synth.sourcesCount == 1) "" else "s"} • via ${synth.providerName})",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = NeonCyan
                                    )
                                }
                                FormattedNeonResponse(text = synth.summary)
                            }
                        }
                    }

                    state.result.responses.forEachIndexed { index, entry ->
                        CouncilPlatformSection(
                            sectionNumber = index + 1,
                            entry = entry,
                            onOpenPlatform = { platform ->
                                ExternalAiHandoff.openPlatformInApp(
                                    context = context,
                                    platform = platform,
                                    promptText = state.result.prompt,
                                    webViewFallback = openInAppWeb
                                )
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DedicatedResearchingSection(
    sectionNumber: Int,
    platform: ExternalAiPlatform
) {
    val accent = platformAccent(platform)
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = CyberSurface,
        border = BorderStroke(1.dp, accent.copy(alpha = 0.4f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("council_section_${platform.id}")
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            SectionHeaderRow(
                sectionNumber = sectionNumber,
                title = "${platform.displayName} • ${platform.developer}",
                subtitle = researchAngleFor(platform),
                accent = accent,
                trailingContent = {
                    CircularProgressIndicator(
                        color = accent,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(16.dp)
                    )
                }
            )
            Text(
                text = researchingHintFor(platform),
                style = MaterialTheme.typography.bodySmall,
                color = MistSlate
            )
        }
    }
}

@Composable
private fun DedicatedHandoffSection(
    sectionNumber: Int,
    platform: ExternalAiPlatform,
    statusLabel: String,
    statusColor: Color,
    note: String,
    onOpenPlatform: () -> Unit
) {
    val accent = platformAccent(platform)
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = CyberSurface,
        border = BorderStroke(1.dp, accent.copy(alpha = 0.35f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("council_section_${platform.id}")
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            SectionHeaderRow(
                sectionNumber = sectionNumber,
                title = "${platform.displayName} • ${platform.developer}",
                subtitle = researchAngleFor(platform),
                accent = accent,
                trailingContent = {
                    Text(
                        text = statusLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = statusColor
                    )
                }
            )
            Text(
                text = note,
                style = MaterialTheme.typography.bodySmall,
                color = MistSlate
            )
            OutlinedButton(
                onClick = onOpenPlatform,
                border = BorderStroke(1.dp, accent.copy(alpha = 0.65f)),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("council_handoff_${platform.id}")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.OpenInNew,
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "Research on ${platform.displayName} (${platform.displayHost})",
                    color = accent
                )
            }
        }
    }
}

@Composable
private fun CouncilPlatformSection(
    sectionNumber: Int,
    entry: AiCouncilEntry,
    onOpenPlatform: (ExternalAiPlatform) -> Unit
) {
    val platform = ExternalAiPlatform.fromId(entry.platformId) ?: entry.platformEnum
    val sectionAccent = platform?.let { platformAccent(it) } ?: NeonCyan
    val statusColor = when (entry.status) {
        AiCouncilEntryStatus.OK -> NeonMint
        AiCouncilEntryStatus.NOT_CONFIGURED -> NeonAmber
        AiCouncilEntryStatus.ERROR -> NeonCoral
    }
    val statusText = when (entry.status) {
        AiCouncilEntryStatus.OK -> if (entry.latencyMs > 0) "Done • ${entry.latencyMs}ms" else "Done"
        AiCouncilEntryStatus.NOT_CONFIGURED -> "Key Needed"
        AiCouncilEntryStatus.ERROR -> "Error"
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = CyberSurface,
        border = BorderStroke(1.dp, sectionAccent.copy(alpha = 0.45f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("council_section_${entry.platformId}")
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            SectionHeaderRow(
                sectionNumber = sectionNumber,
                title = "${entry.name} • ${entry.developer}",
                subtitle = platform?.let { researchAngleFor(it) } ?: entry.strengths,
                accent = sectionAccent,
                trailingContent = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = when (entry.status) {
                                AiCouncilEntryStatus.OK -> Icons.Outlined.CheckCircle
                                AiCouncilEntryStatus.NOT_CONFIGURED -> Icons.Outlined.Key
                                AiCouncilEntryStatus.ERROR -> Icons.Outlined.ErrorOutline
                            },
                            contentDescription = null,
                            tint = statusColor,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = statusText,
                            style = MaterialTheme.typography.labelSmall,
                            color = statusColor
                        )
                    }
                }
            )

            when (entry.status) {
                AiCouncilEntryStatus.OK -> {
                    FormattedNeonResponse(text = entry.reply)
                }
                AiCouncilEntryStatus.NOT_CONFIGURED, AiCouncilEntryStatus.ERROR -> {
                    if (entry.error.isNotBlank()) {
                        Text(
                            text = entry.error,
                            style = MaterialTheme.typography.bodySmall,
                            color = MistSlate
                        )
                    }
                    if (platform != null) {
                        OutlinedButton(
                            onClick = { onOpenPlatform(platform) },
                            border = BorderStroke(1.dp, sectionAccent.copy(alpha = 0.65f)),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("council_handoff_${entry.platformId}")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Outlined.OpenInNew,
                                contentDescription = null,
                                tint = sectionAccent,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Research on ${entry.name} (${platform.displayHost})",
                                color = sectionAccent
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionHeaderRow(
    sectionNumber: Int,
    title: String,
    subtitle: String,
    accent: Color,
    trailingContent: @Composable () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.weight(1f)
        ) {
            Box(
                modifier = Modifier
                    .size(26.dp)
                    .clip(CircleShape)
                    .background(accent.copy(alpha = 0.18f)),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = sectionNumber.toString(),
                    style = MaterialTheme.typography.labelMedium,
                    color = accent,
                    fontWeight = FontWeight.Bold
                )
            }
            Column {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelLarge,
                    color = StarlightWhite
                )
                if (subtitle.isNotBlank()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = accent
                    )
                }
            }
        }
        Spacer(modifier = Modifier.width(8.dp))
        trailingContent()
    }
}
