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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.model.NeonPersona
import com.example.model.RoutingMode
import com.example.model.TelemetryEvent
import com.example.ui.components.NeonEngineBadge
import com.example.ui.theme.CyberSurface
import com.example.ui.theme.CyberSurfaceElevated
import com.example.ui.theme.MistSlate
import com.example.ui.theme.NeonAmber
import com.example.ui.theme.NeonCyan
import com.example.ui.theme.NeonMagenta
import com.example.ui.theme.NeonMint
import com.example.ui.theme.StarlightWhite
import com.example.ui.theme.SubtleOutline
import com.example.ui.theme.Ultraviolet

@Composable
fun EngineMonitorScreen(
    routingMode: RoutingMode,
    selectedPersona: NeonPersona,
    telemetryEvents: List<TelemetryEvent>,
    onSelectRoutingMode: (RoutingMode) -> Unit,
    onSelectPersona: (NeonPersona) -> Unit,
    modifier: Modifier = Modifier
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
                        text = "Dual-core Firebase AI Logic routing with App Check attestation and automatic Gemini 4 Hydrogen backup.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MistSlate
                    )
                }
            }

            // Dual-core Failover Pipeline Card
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
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            text = "FAILOVER PIPELINE",
                            style = MaterialTheme.typography.labelMedium,
                            color = NeonCyan
                        )

                        EnginePipelineNode(
                            title = "Primary: Gemini 4 Neon",
                            modelId = "gemini-4-neon",
                            spec = "ThinkingLevel.LOW • 25s Timeout Window",
                            accent = NeonMint,
                            isBackup = false,
                            isActive = routingMode == RoutingMode.AUTO_FAILOVER
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.ArrowDownward,
                                contentDescription = null,
                                tint = NeonAmber,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = "  Auto-switch on Error / Timeout / 429 / 503",
                                style = MaterialTheme.typography.labelSmall,
                                color = NeonAmber
                            )
                        }

                        EnginePipelineNode(
                            title = "Backup: Gemini 4 Hydrogen",
                            modelId = "gemini-4-hydrogen",
                            spec = "ThinkingLevel.LOW • 35s Recovery Window",
                            accent = NeonMagenta,
                            isBackup = true,
                            isActive = true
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
                                fallbackReason = if (event.fallbackTriggered) event.detail else null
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
private fun EnginePipelineNode(
    title: String,
    modelId: String,
    spec: String,
    accent: Color,
    isBackup: Boolean,
    isActive: Boolean
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = CyberSurface.copy(alpha = 0.9f),
        border = BorderStroke(1.dp, accent.copy(alpha = if (isActive) 0.65f else 0.25f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(accent.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (isBackup) Icons.Outlined.Bolt else Icons.Outlined.AutoAwesome,
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(20.dp)
                )
            }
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
