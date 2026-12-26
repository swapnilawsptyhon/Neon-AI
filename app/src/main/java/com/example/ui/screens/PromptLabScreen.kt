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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.LabUiState
import com.example.model.NeonMembershipTier
import com.example.model.StructuredBlueprint
import com.example.quota.NeonQuotaState
import com.example.ui.components.NeonAccessQuotaBanner
import com.example.ui.components.NeonEngineBadge
import com.example.ui.components.NeonErrorBanner
import com.example.ui.theme.CyberSurface
import com.example.ui.theme.CyberSurfaceElevated
import com.example.ui.theme.CyberSurfaceHigh
import com.example.ui.theme.MistSlate
import com.example.ui.theme.NeonCyan
import com.example.ui.theme.NeonMagenta
import com.example.ui.theme.NeonMint
import com.example.ui.theme.ObsidianVoid
import com.example.ui.theme.StarlightWhite
import com.example.ui.theme.SubtleOutline
import com.example.ui.theme.Ultraviolet

private val labQuickTopics = listOf(
    "Neon AI Web Dashboard",
    "Real-Time Voice Translator App",
    "Cyberpunk Indie Game Loop",
    "Zero-Trust API Gateway"
)

@Composable
fun PromptLabScreen(
    prompt: String,
    uiState: LabUiState,
    membershipTier: NeonMembershipTier,
    freePromptsUsed: Int,
    onPromptChange: (String) -> Unit,
    onGenerate: (String?) -> Unit,
    onSendToChat: (String) -> Unit,
    onUpgradeClick: () -> Unit,
    modifier: Modifier = Modifier,
    backgroundExecutionEnabled: Boolean = true,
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
                            imageVector = Icons.Outlined.Hub,
                            contentDescription = null,
                            tint = NeonCyan,
                            modifier = Modifier.size(22.dp)
                        )
                        Text(
                            text = "Structured Prompt Lab",
                            style = MaterialTheme.typography.headlineMedium,
                            color = StarlightWhite
                        )
                    }
                    Text(
                        text = "3 keyless Firebase AI Logic stages: Research, Paraphrase strict JSON, and Error Check every blueprint.",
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
            }

            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(labQuickTopics, key = { it }) { topic ->
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = CyberSurfaceElevated,
                            border = BorderStroke(1.dp, NeonCyan.copy(alpha = 0.35f)),
                            modifier = Modifier
                                .clickable(enabled = uiState !is LabUiState.Loading) {
                                    onGenerate(topic)
                                }
                                .testTag("lab_quick_topic_${topic.lowercase().replace(" ", "_")}")
                        ) {
                            Text(
                                text = topic,
                                style = MaterialTheme.typography.labelLarge,
                                color = NeonCyan,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp)
                            )
                        }
                    }
                }
            }

            item {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = CyberSurfaceElevated.copy(alpha = 0.9f),
                    border = BorderStroke(
                        1.dp,
                        Brush.horizontalGradient(
                            listOf(NeonCyan.copy(alpha = 0.5f), NeonMagenta.copy(alpha = 0.5f))
                        )
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        OutlinedTextField(
                            value = prompt,
                            onValueChange = onPromptChange,
                            placeholder = {
                                Text(
                                    text = stringResource(R.string.lab_prompt_hint),
                                    color = MistSlate.copy(alpha = 0.7f)
                                )
                            },
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = NeonCyan,
                                unfocusedBorderColor = SubtleOutline,
                                focusedTextColor = StarlightWhite,
                                unfocusedTextColor = StarlightWhite,
                                cursorColor = NeonCyan
                            ),
                            minLines = 2,
                            maxLines = 4,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("lab_prompt_input")
                        )

                        val isLoading = uiState is LabUiState.Loading
                        Button(
                            onClick = { onGenerate(null) },
                            enabled = !isLoading && prompt.isNotBlank(),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = NeonCyan,
                                contentColor = ObsidianVoid,
                                disabledContainerColor = CyberSurfaceHigh,
                                disabledContentColor = MistSlate
                            ),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(50.dp)
                                .testTag("generate_blueprint_button")
                        ) {
                            if (isLoading) {
                                CircularProgressIndicator(
                                    color = NeonCyan,
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Text("Synthesizing Blueprint...")
                            } else {
                                Icon(
                                    imageVector = Icons.Outlined.AutoAwesome,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(stringResource(R.string.generate_blueprint))
                            }
                        }
                    }
                }
            }

            when (uiState) {
                LabUiState.Idle -> {
                    item {
                        Surface(
                            shape = RoundedCornerShape(20.dp),
                            color = CyberSurface.copy(alpha = 0.8f),
                            border = BorderStroke(1.dp, SubtleOutline),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Hub,
                                    contentDescription = null,
                                    tint = Ultraviolet,
                                    modifier = Modifier.size(36.dp)
                                )
                                Text(
                                    text = "Schema-Locked JSON Output",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = StarlightWhite
                                )
                                Text(
                                    text = "Pick a quick topic above or enter any idea to generate a structured blueprint.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MistSlate
                                )
                            }
                        }
                    }
                }

                LabUiState.Loading -> {
                    item {
                        Surface(
                            shape = RoundedCornerShape(20.dp),
                            color = CyberSurfaceElevated.copy(alpha = 0.85f),
                            border = BorderStroke(1.dp, NeonCyan.copy(alpha = 0.45f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(20.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(14.dp)
                            ) {
                                CircularProgressIndicator(
                                    color = NeonCyan,
                                    strokeWidth = 2.5.dp,
                                    modifier = Modifier.size(24.dp)
                                )
                                Column {
                                    Text(
                                        text = "Running Research → Paraphrase → Check…",
                                        style = MaterialTheme.typography.titleSmall,
                                        color = StarlightWhite
                                    )
                                    Text(
                                        text = if (backgroundExecutionEnabled) {
                                            "3-stage keyless pipeline continues safely in the background."
                                        } else {
                                            "Stage 1 researches, Stage 2 paraphrases JSON with failover, and Stage 3 checks for errors."
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MistSlate
                                    )
                                }
                            }
                        }
                    }
                }

                is LabUiState.Error -> {
                    item {
                        NeonErrorBanner(
                            message = uiState.message,
                            canRetry = prompt.isNotBlank(),
                            onRetry = { onGenerate(null) }
                        )
                    }
                }

                is LabUiState.Success -> {
                    item {
                        BlueprintResultCard(
                            blueprint = uiState.blueprint,
                            onSendToChat = {
                                val summaryText = buildString {
                                    appendLine(uiState.blueprint.title)
                                    appendLine(uiState.blueprint.summary)
                                    appendLine("Action Steps:")
                                    uiState.blueprint.actionSteps.forEachIndexed { idx, step ->
                                        appendLine("${idx + 1}. $step")
                                    }
                                }
                                onSendToChat(summaryText)
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun BlueprintResultCard(
    blueprint: StructuredBlueprint,
    onSendToChat: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = CyberSurfaceElevated.copy(alpha = 0.94f),
        border = BorderStroke(
            1.dp,
            Brush.linearGradient(listOf(NeonCyan.copy(alpha = 0.7f), NeonMagenta.copy(alpha = 0.6f)))
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            NeonEngineBadge(
                engineUsed = blueprint.engineUsed,
                fallbackTriggered = blueprint.fallbackTriggered,
                latencyMs = blueprint.latencyMs,
                fallbackReason = blueprint.fallbackReason,
                pipelineTrace = blueprint.pipelineTrace
            )

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TagChip(text = blueprint.category, accent = NeonCyan)
                TagChip(text = blueprint.complexity, accent = NeonMagenta)
            }

            Text(
                text = blueprint.title,
                style = MaterialTheme.typography.headlineSmall,
                color = StarlightWhite
            )

            Text(
                text = blueprint.summary,
                style = MaterialTheme.typography.bodyLarge,
                color = MistSlate
            )

            if (blueprint.highlights.isNotEmpty()) {
                Text(
                    text = "KEY HIGHLIGHTS",
                    style = MaterialTheme.typography.labelMedium,
                    color = NeonCyan
                )
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    blueprint.highlights.forEach { item ->
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.Top
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.CheckCircle,
                                contentDescription = null,
                                tint = NeonMint,
                                modifier = Modifier
                                    .padding(top = 2.dp)
                                    .size(16.dp)
                            )
                            Text(
                                text = item,
                                style = MaterialTheme.typography.bodyMedium,
                                color = StarlightWhite
                            )
                        }
                    }
                }
            }

            if (blueprint.actionSteps.isNotEmpty()) {
                Text(
                    text = "EXECUTION ROADMAP",
                    style = MaterialTheme.typography.labelMedium,
                    color = NeonMagenta
                )
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    blueprint.actionSteps.forEachIndexed { index, step ->
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.Top
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(22.dp)
                                    .clip(CircleShape)
                                    .background(Ultraviolet.copy(alpha = 0.3f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "${index + 1}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = StarlightWhite,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            Text(
                                text = step,
                                style = MaterialTheme.typography.bodyMedium,
                                color = StarlightWhite,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }

            Button(
                onClick = onSendToChat,
                colors = ButtonDefaults.buttonColors(
                    containerColor = Ultraviolet,
                    contentColor = StarlightWhite
                ),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("send_blueprint_to_chat_button")
            ) {
                Text("Continue in Neon Chat")
                Spacer(modifier = Modifier.width(8.dp))
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

@Composable
private fun TagChip(
    text: String,
    accent: androidx.compose.ui.graphics.Color
) {
    Surface(
        shape = RoundedCornerShape(50),
        color = accent.copy(alpha = 0.14f),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.45f))
    ) {
        Text(
            text = text.uppercase(),
            style = MaterialTheme.typography.labelSmall,
            color = accent,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
        )
    }
}
