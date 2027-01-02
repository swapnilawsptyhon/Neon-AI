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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.ai.ERROR_CHECK_FALLBACK_MODEL_ID
import com.example.ai.ERROR_CHECK_PRIMARY_MODEL_ID
import com.example.ai.FALLBACK_MODEL_NAME
import com.example.ai.IMAGE_FALLBACK_MODEL_NAME
import com.example.ai.IMAGE_PRIMARY_MODEL_NAME
import com.example.ai.IMAGE_PRIMARY_TIMEOUT_MS
import com.example.ai.IMAGE_TOTAL_TIMEOUT_MS
import com.example.ai.PRIMARY_MODEL_NAME
import com.example.ai.RESEARCH_FALLBACK_MODEL_ID
import com.example.ai.RESEARCH_PRIMARY_MODEL_ID
import com.example.model.NeonMembershipTier
import com.example.model.NeonPersona
import com.example.model.RoutingMode
import com.example.model.TelemetryEvent
import com.example.quota.NeonQuotaState
import com.example.ui.components.ModelLogoPairBadge
import com.example.ui.components.NeonAccessQuotaBanner
import com.example.ui.components.NeonEngineBadge
import com.example.ui.components.StudioModelLineupCard
import com.example.ui.theme.CyberSurface
import com.example.ui.theme.CyberSurfaceElevated
import com.example.ui.theme.MistSlate
import com.example.ui.theme.NeonAmber
import com.example.ui.theme.NeonCyan
import com.example.ui.theme.NeonMagenta
import com.example.ui.theme.NeonMint
import com.example.ui.theme.ObsidianVoid
import com.example.ui.theme.StarlightWhite
import com.example.ui.theme.SubtleOutline
import com.example.ui.theme.Ultraviolet
import com.example.work.BackgroundTaskRecord
import com.example.work.BackgroundTaskStatus

@Composable
fun EngineMonitorScreen(
    routingMode: RoutingMode,
    selectedPersona: NeonPersona,
    membershipTier: NeonMembershipTier,
    freePromptsUsed: Int,
    telemetryEvents: List<TelemetryEvent>,
    onSelectRoutingMode: (RoutingMode) -> Unit,
    onSelectPersona: (NeonPersona) -> Unit,
    onUpgradeClick: () -> Unit,
    modifier: Modifier = Modifier,
    backgroundExecutionEnabled: Boolean = true,
    backgroundTasks: List<BackgroundTaskRecord> = emptyList(),
    onToggleBackgroundExecution: (Boolean) -> Unit = {},
    onClearFinishedBackgroundTasks: () -> Unit = {},
    quotaState: NeonQuotaState? = null
) {
    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 840.dp),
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
                            imageVector = Icons.Outlined.Memory,
                            contentDescription = null,
                            tint = NeonCyan,
                            modifier = Modifier.size(22.dp)
                        )
                        Text(
                            text = "Neon Engine & Failover",
                            style = MaterialTheme.typography.headlineMedium,
                            color = StarlightWhite
                        )
                    }
                    Text(
                        text = "Keyless 3-stage Firebase AI Logic pipeline: Research, Paraphrase with automatic failover, and Error Check — no API keys required.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MistSlate
                    )
                }
            }

            if (membershipTier == NeonMembershipTier.FREE) {
                item {
                    NeonAccessQuotaBanner(
                        membershipTier = membershipTier,
                        freePromptsUsed = freePromptsUsed,
                        onUpgradeClick = onUpgradeClick,
                        quotaState = quotaState
                    )
                }
            } else {
                item {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = NeonMint.copy(alpha = 0.1f),
                        border = BorderStroke(1.dp, NeonMint.copy(alpha = 0.55f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = "${membershipTier.label} Active (${membershipTier.badge})",
                                style = MaterialTheme.typography.labelLarge,
                                color = NeonMint
                            )
                            Text(
                                text = membershipTier.perkSummary,
                                style = MaterialTheme.typography.bodySmall,
                                color = StarlightWhite
                            )
                        }
                    }
                }
            }

            // AI Model Logos Showcase
            item {
                StudioModelLineupCard()
            }

            // Keyless 3-Stage Firebase AI Logic Pipeline Card
            item {
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = CyberSurfaceElevated.copy(alpha = 0.92f),
                    border = BorderStroke(
                        1.dp,
                        Brush.linearGradient(
                            listOf(NeonCyan.copy(alpha = 0.6f), NeonMagenta.copy(alpha = 0.6f))
                        )
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "KEYLESS 3-STAGE PIPELINE (FIREBASE AI LOGIC)",
                            style = MaterialTheme.typography.labelMedium,
                            color = NeonCyan
                        )

                        EnginePipelineNode(
                            title = "1. Research Agent",
                            modelId = "$RESEARCH_PRIMARY_MODEL_ID → $RESEARCH_FALLBACK_MODEL_ID",
                            primaryModelId = RESEARCH_PRIMARY_MODEL_ID,
                            fallbackModelId = RESEARCH_FALLBACK_MODEL_ID,
                            spec = "Gathers facts & edge cases • No API key (App Check)",
                            accent = NeonCyan,
                            isActive = true
                        )

                        PipelineConnector(label = "Passes research notes")

                        val stage2Primary = if (routingMode == RoutingMode.AUTO_FAILOVER) {
                            PRIMARY_MODEL_NAME
                        } else {
                            FALLBACK_MODEL_NAME
                        }
                        val stage2Fallback = if (routingMode == RoutingMode.AUTO_FAILOVER) {
                            FALLBACK_MODEL_NAME
                        } else {
                            null
                        }
                        EnginePipelineNode(
                            title = "2. Paraphrase Agent",
                            modelId = if (routingMode == RoutingMode.AUTO_FAILOVER) {
                                "$PRIMARY_MODEL_NAME → $FALLBACK_MODEL_NAME"
                            } else {
                                FALLBACK_MODEL_NAME
                            },
                            primaryModelId = stage2Primary,
                            fallbackModelId = stage2Fallback,
                            spec = "Rewrites clearly in persona/JSON • Auto failover",
                            accent = NeonMagenta,
                            isActive = true
                        )

                        PipelineConnector(label = "Passes paraphrased draft")

                        EnginePipelineNode(
                            title = "3. Error-Check Agent",
                            modelId = "$ERROR_CHECK_PRIMARY_MODEL_ID → $ERROR_CHECK_FALLBACK_MODEL_ID",
                            primaryModelId = ERROR_CHECK_PRIMARY_MODEL_ID,
                            fallbackModelId = ERROR_CHECK_FALLBACK_MODEL_ID,
                            spec = "Audits accuracy, bugs & JSON • No API key (App Check)",
                            accent = NeonMint,
                            isActive = true
                        )
                    }
                }
            }

            // Background Execution (Outside App / Browser Switch)
            item {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = if (backgroundExecutionEnabled) {
                        NeonMint.copy(alpha = 0.08f)
                    } else {
                        CyberSurfaceElevated.copy(alpha = 0.85f)
                    },
                    border = BorderStroke(
                        1.dp,
                        if (backgroundExecutionEnabled) NeonMint.copy(alpha = 0.6f) else SubtleOutline
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "BACKGROUND EXECUTION (OUTSIDE APP)",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (backgroundExecutionEnabled) NeonMint else MistSlate
                                )
                                Text(
                                    text = if (backgroundExecutionEnabled) {
                                        "Tasks continue via WorkManager & Data Sync notification when you switch to a website or another app."
                                    } else {
                                        "Paused — tasks only run while Neon AI stays on screen."
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = StarlightWhite
                                )
                            }
                            Switch(
                                checked = backgroundExecutionEnabled,
                                onCheckedChange = onToggleBackgroundExecution,
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = ObsidianVoid,
                                    checkedTrackColor = NeonMint,
                                    uncheckedThumbColor = MistSlate,
                                    uncheckedTrackColor = CyberSurface
                                ),
                                modifier = Modifier.testTag("background_execution_switch")
                            )
                        }

                        if (backgroundTasks.isNotEmpty()) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "BACKGROUND TASK QUEUE (${backgroundTasks.size})",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = NeonCyan
                                )
                                val hasFinished = backgroundTasks.any {
                                    it.status == BackgroundTaskStatus.COMPLETED ||
                                        it.status == BackgroundTaskStatus.FAILED
                                }
                                if (hasFinished) {
                                    TextButton(onClick = onClearFinishedBackgroundTasks) {
                                        Text(
                                            text = "Clear Finished",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = NeonMagenta
                                        )
                                    }
                                }
                            }
                            backgroundTasks.take(5).forEach { task ->
                                val statusColor = when (task.status) {
                                    BackgroundTaskStatus.COMPLETED -> NeonMint
                                    BackgroundTaskStatus.RUNNING, BackgroundTaskStatus.QUEUED -> NeonCyan
                                    BackgroundTaskStatus.FAILED -> NeonAmber
                                }
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = CyberSurface.copy(alpha = 0.9f),
                                    border = BorderStroke(1.dp, statusColor.copy(alpha = 0.45f)),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(
                                        modifier = Modifier.padding(10.dp),
                                        verticalArrangement = Arrangement.spacedBy(3.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Text(
                                                text = "${task.type.name} • ${task.status.name}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = statusColor
                                            )
                                            Text(
                                                text = task.activeEngine.displayName,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MistSlate
                                            )
                                        }
                                        Text(
                                            text = task.prompt.take(90),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = StarlightWhite,
                                            maxLines = 1
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Image generation failover summary card
            item {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = CyberSurfaceElevated.copy(alpha = 0.88f),
                    border = BorderStroke(
                        1.dp,
                        Brush.horizontalGradient(
                            listOf(NeonAmber.copy(alpha = 0.65f), NeonMint.copy(alpha = 0.65f))
                        )
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("nano_banana_monitor_card")
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "IMAGE GENERATION • NANO BANANA",
                                style = MaterialTheme.typography.labelMedium,
                                color = NeonAmber
                            )
                            Surface(
                                shape = RoundedCornerShape(50),
                                color = NeonMint.copy(alpha = 0.14f),
                                border = BorderStroke(1.dp, NeonMint.copy(alpha = 0.55f))
                            ) {
                                Text(
                                    text = "${IMAGE_TOTAL_TIMEOUT_MS / 1000}s MAX",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = NeonMint,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                )
                            }
                        }
                        Text(
                            text = "Primary: Nano Banana 3 ($IMAGE_PRIMARY_MODEL_NAME) • MINIMAL thinking • 1K image-only • ${IMAGE_PRIMARY_TIMEOUT_MS / 1000}s window",
                            style = MaterialTheme.typography.bodySmall,
                            color = StarlightWhite
                        )
                        Text(
                            text = "Backup: Nano Banana 2 ($IMAGE_FALLBACK_MODEL_NAME) • Uses remaining budget up to ${IMAGE_TOTAL_TIMEOUT_MS / 1000}s total on timeout, 429/5xx, or empty output.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MistSlate
                        )
                        Text(
                            text = "Trigger in Studio Chat with /image <prompt> or phrases like \"make an image of…\". Prompts are auto-tightened for speed.",
                            style = MaterialTheme.typography.labelSmall,
                            color = NeonCyan
                        )
                    }
                }
            }

            // Routing mode selector
            item {
                Text(
                    text = "ROUTING STRATEGY",
                    style = MaterialTheme.typography.labelMedium,
                    color = NeonCyan
                )
            }

            items(RoutingMode.entries) { mode ->
                val isSelected = mode == routingMode
                val tag = if (mode == RoutingMode.AUTO_FAILOVER) {
                    "routing_mode_auto"
                } else {
                    "routing_mode_backup"
                }
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = if (isSelected) {
                        NeonCyan.copy(alpha = 0.12f)
                    } else {
                        CyberSurfaceElevated.copy(alpha = 0.8f)
                    },
                    border = BorderStroke(
                        1.dp,
                        if (isSelected) NeonCyan else SubtleOutline
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onSelectRoutingMode(mode) }
                        .testTag(tag)
                ) {
                    Row(
                        modifier = Modifier.padding(16.dp),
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
                            tint = if (isSelected) NeonCyan else MistSlate
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = mode.label,
                                style = MaterialTheme.typography.titleSmall,
                                color = StarlightWhite,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = mode.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = MistSlate
                            )
                        }
                    }
                }
            }

            // Persona Matrix
            item {
                Text(
                    text = "ACTIVE NEON PERSONA",
                    style = MaterialTheme.typography.labelMedium,
                    color = NeonMagenta
                )
            }

            items(NeonPersona.entries) { persona ->
                val isSelected = persona == selectedPersona
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = if (isSelected) {
                        Ultraviolet.copy(alpha = 0.22f)
                    } else {
                        CyberSurface.copy(alpha = 0.85f)
                    },
                    border = BorderStroke(
                        1.dp,
                        if (isSelected) Ultraviolet else SubtleOutline
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onSelectPersona(persona) }
                        .testTag("engine_persona_${persona.id}")
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = persona.title,
                                style = MaterialTheme.typography.titleSmall,
                                color = StarlightWhite
                            )
                            Text(
                                text = persona.tagline,
                                style = MaterialTheme.typography.bodySmall,
                                color = MistSlate
                            )
                        }
                        if (isSelected) {
                            Text(
                                text = "ACTIVE",
                                style = MaterialTheme.typography.labelSmall,
                                color = NeonCyan
                            )
                        }
                    }
                }
            }

            // Session Telemetry
            item {
                Text(
                    text = "LIVE SESSION TELEMETRY",
                    style = MaterialTheme.typography.labelMedium,
                    color = NeonCyan
                )
            }

            if (telemetryEvents.isEmpty()) {
                item {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = CyberSurface.copy(alpha = 0.75f),
                        border = BorderStroke(1.dp, SubtleOutline),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "No requests recorded yet. Send a prompt in Studio or Prompt Lab to inspect live Gemini 4 Neon and Gemini 4 Hydrogen telemetry.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MistSlate,
                            modifier = Modifier.padding(16.dp)
                        )
                    }
                }
            } else {
                items(telemetryEvents, key = { it.id }) { event ->
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = CyberSurfaceElevated.copy(alpha = 0.88f),
                        border = BorderStroke(1.dp, SubtleOutline),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = event.feature,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = StarlightWhite
                                )
                                Text(
                                    text = event.timestamp,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MistSlate
                                )
                            }
                            NeonEngineBadge(
                                engineUsed = event.engineUsed,
                                fallbackTriggered = event.fallbackTriggered,
                                latencyMs = event.latencyMs,
                                fallbackReason = if (event.fallbackTriggered) event.detail else null,
                                pipelineTrace = event.pipelineTrace
                            )
                            if (!event.fallbackTriggered) {
                                Text(
                                    text = event.detail,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MistSlate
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
private fun PipelineConnector(label: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = Icons.Outlined.ArrowDownward,
            contentDescription = null,
            tint = NeonAmber,
            modifier = Modifier.size(16.dp)
        )
        Text(
            text = "  $label",
            style = MaterialTheme.typography.labelSmall,
            color = NeonAmber
        )
    }
}

@Composable
private fun EnginePipelineNode(
    title: String,
    modelId: String,
    primaryModelId: String,
    fallbackModelId: String?,
    spec: String,
    accent: Color,
    isActive: Boolean
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = CyberSurface.copy(alpha = 0.9f),
        border = BorderStroke(1.dp, accent.copy(alpha = if (isActive) 0.65f else 0.35f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            ModelLogoPairBadge(
                primaryModelId = primaryModelId,
                fallbackModelId = fallbackModelId,
                accent = accent
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = StarlightWhite,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "$modelId • $spec",
                    style = MaterialTheme.typography.labelSmall,
                    color = accent
                )
            }
        }
    }
}
