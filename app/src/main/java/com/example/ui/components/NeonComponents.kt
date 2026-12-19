package com.example.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.rounded.AddComment
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.R
import com.example.ai.ERROR_CHECK_PRIMARY_MODEL_ID
import com.example.ai.RESEARCH_PRIMARY_MODEL_ID
import com.example.model.ChatMessage
import com.example.model.EngineUsed
import com.example.model.NeonMembershipTier
import com.example.model.PipelineStage
import com.example.model.PipelineTrace
import com.example.model.RoutingMode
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

@Composable
fun NeonAuroraBackground(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val transition = rememberInfiniteTransition(label = "aurora")
    val pulse by transition.animateFloat(
        initialValue = 0.7f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 4800, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "aurora_pulse"
    )

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(ObsidianVoid)
            .drawBehind {
                // Top-left electric cyan aura
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            NeonCyan.copy(alpha = 0.14f * pulse),
                            Color.Transparent
                        ),
                        center = Offset(size.width * 0.15f, size.height * 0.08f),
                        radius = size.maxDimension * 0.55f
                    ),
                    center = Offset(size.width * 0.15f, size.height * 0.08f),
                    radius = size.maxDimension * 0.55f
                )
                // Right-center ultraviolet aura
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            Ultraviolet.copy(alpha = 0.14f),
                            Color.Transparent
                        ),
                        center = Offset(size.width * 0.9f, size.height * 0.42f),
                        radius = size.maxDimension * 0.5f
                    ),
                    center = Offset(size.width * 0.9f, size.height * 0.42f),
                    radius = size.maxDimension * 0.5f
                )
                // Bottom-left neon magenta aura
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            NeonMagenta.copy(alpha = 0.11f * pulse),
                            Color.Transparent
                        ),
                        center = Offset(size.width * 0.15f, size.height * 0.88f),
                        radius = size.maxDimension * 0.45f
                    ),
                    center = Offset(size.width * 0.15f, size.height * 0.88f),
                    radius = size.maxDimension * 0.45f
                )

                // Subtle cyber grid lines
                val step = 48.dp.toPx()
                val gridColor = NeonCyan.copy(alpha = 0.035f)
                var x = 0f
                while (x < size.width) {
                    drawLine(
                        color = gridColor,
                        start = Offset(x, 0f),
                        end = Offset(x, size.height),
                        strokeWidth = 1f
                    )
                    x += step
                }
                var y = 0f
                while (y < size.height) {
                    drawLine(
                        color = gridColor,
                        start = Offset(0f, y),
                        end = Offset(size.width, y),
                        strokeWidth = 1f
                    )
                    y += step
                }
            }
    ) {
        content()
    }
}

@Composable
fun NeonTopHeader(
    routingMode: RoutingMode,
    membershipTier: NeonMembershipTier,
    freePromptsUsed: Int,
    showNewChatAction: Boolean,
    onNewChat: () -> Unit,
    onOpenEngine: () -> Unit,
    onOpenMembership: () -> Unit,
    modifier: Modifier = Modifier
) {
    val tierColor = when (membershipTier) {
        NeonMembershipTier.FREE -> NeonAmber
        NeonMembershipTier.PRO -> NeonMint
        NeonMembershipTier.ULTRA -> NeonMagenta
    }
    val tierPillText = when (val limit = membershipTier.freeRequestLimit) {
        null -> membershipTier.badge
        else -> "FREE ${(limit - freePromptsUsed).coerceAtLeast(0)}/$limit"
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        color = CyberSurface.copy(alpha = 0.86f),
        border = BorderStroke(
            width = 1.dp,
            brush = Brush.horizontalGradient(
                listOf(
                    NeonCyan.copy(alpha = 0.35f),
                    Ultraviolet.copy(alpha = 0.25f),
                    NeonMagenta.copy(alpha = 0.3f)
                )
            )
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f)
            ) {
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .clip(CircleShape)
                        .border(
                            width = 1.5.dp,
                            brush = Brush.linearGradient(listOf(NeonCyan, NeonMagenta)),
                            shape = CircleShape
                        )
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.img_neon_avatar_1797298814382),
                        contentDescription = stringResource(R.string.cd_neon_avatar),
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                }

                Spacer(modifier = Modifier.width(12.dp))

                Column {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.brand_title),
                            style = MaterialTheme.typography.titleLarge,
                            color = StarlightWhite
                        )
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = NeonCyan.copy(alpha = 0.14f),
                            border = BorderStroke(1.dp, NeonCyan.copy(alpha = 0.5f)),
                            modifier = Modifier
                                .clickable(onClick = onOpenEngine)
                                .testTag("header_engine_pill")
                        ) {
                            Text(
                                text = if (routingMode == RoutingMode.AUTO_FAILOVER) {
                                    "3-STAGE • G4"
                                } else {
                                    "3-STAGE • G4H"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = NeonCyan,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = tierColor.copy(alpha = 0.14f),
                            border = BorderStroke(1.dp, tierColor.copy(alpha = 0.55f)),
                            modifier = Modifier
                                .clickable(onClick = onOpenMembership)
                                .testTag("header_membership_pill")
                        ) {
                            Text(
                                text = tierPillText,
                                style = MaterialTheme.typography.labelSmall,
                                color = tierColor,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                    }
                    Text(
                        text = stringResource(R.string.brand_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = MistSlate,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            if (showNewChatAction) {
                IconButton(
                    onClick = onNewChat,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("new_chat_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AddComment,
                        contentDescription = stringResource(R.string.new_session),
                        tint = NeonCyan
                    )
                }
            }
        }
    }
}

@Composable
fun NeonAccessQuotaBanner(
    membershipTier: NeonMembershipTier,
    freePromptsUsed: Int,
    onUpgradeClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val limit = membershipTier.freeRequestLimit ?: return
    val remaining = (limit - freePromptsUsed).coerceAtLeast(0)
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = CyberSurfaceElevated.copy(alpha = 0.9f),
        border = BorderStroke(1.dp, NeonAmber.copy(alpha = 0.5f)),
        modifier = modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Limited Non-Member Access ($remaining/$limit left)",
                    style = MaterialTheme.typography.labelLarge,
                    color = NeonAmber
                )
                Text(
                    text = "Pay $2.99 in Membership for full Gemini 4 Neon & Hydrogen access.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MistSlate
                )
            }
            Button(
                onClick = onUpgradeClick,
                colors = ButtonDefaults.buttonColors(
                    containerColor = NeonAmber,
                    contentColor = ObsidianVoid
                ),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .height(48.dp)
                    .testTag("banner_upgrade_button")
            ) {
                Text("Unlock")
            }
        }
    }
}

@Composable
fun NeonEngineBadge(
    engineUsed: EngineUsed,
    fallbackTriggered: Boolean,
    latencyMs: Long?,
    fallbackReason: String? = null,
    pipelineTrace: PipelineTrace? = null,
    modifier: Modifier = Modifier
) {
    val accent = when {
        fallbackTriggered -> NeonAmber
        engineUsed.isBackup -> NeonMagenta
        else -> NeonMint
    }
    val label = buildString {
        if (pipelineTrace != null) {
            append("RESEARCH → ")
        }
        if (fallbackTriggered) {
            append("G4 HYDROGEN")
        } else if (engineUsed.isBackup) {
            append("GEMINI 4H")
        } else {
            append("GEMINI 4")
        }
        if (pipelineTrace != null) {
            append(" → CHECKED")
        }
        if (latencyMs != null) {
            append(" • ${latencyMs}ms")
        }
    }

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Surface(
            shape = RoundedCornerShape(50),
            color = accent.copy(alpha = 0.12f),
            border = BorderStroke(1.dp, accent.copy(alpha = 0.45f))
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (pipelineTrace != null) {
                    ModelLogoTrioOverlap(
                        modelUrls = listOf(
                            modelLogoUrlFor(pipelineTrace.researchModelId),
                            modelLogoUrlFor(pipelineTrace.paraphraseEngine),
                            modelLogoUrlFor(pipelineTrace.errorCheckModelId)
                        ),
                        avatarSize = 18.dp,
                        borderWidth = 1.dp
                    )
                } else {
                    ModelLogoAvatar(
                        logoUrl = modelLogoUrlFor(engineUsed),
                        contentDescription = null,
                        accent = accent,
                        width = 18.dp,
                        height = 18.dp,
                        shape = CircleShape,
                        borderWidth = 1.dp,
                        contentScale = ContentScale.Crop
                    )
                }
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = accent
                )
            }
        }
        if (pipelineTrace != null && pipelineTrace.auditNote.isNotBlank()) {
            val auditColor = if (pipelineTrace.issuesFound) NeonAmber else NeonMint
            Text(
                text = "Error check (${pipelineTrace.errorCheckModelId}): ${pipelineTrace.auditNote}",
                style = MaterialTheme.typography.labelSmall,
                color = auditColor.copy(alpha = 0.92f)
            )
        }
        if (fallbackTriggered && !fallbackReason.isNullOrBlank()) {
            Text(
                text = "Auto-failover: $fallbackReason",
                style = MaterialTheme.typography.labelSmall,
                color = NeonAmber.copy(alpha = 0.9f)
            )
        }
    }
}

@Composable
fun NeonMessageBubble(
    message: ChatMessage,
    onCopied: () -> Unit,
    modifier: Modifier = Modifier
) {
    val clipboardManager = LocalClipboardManager.current

    if (message.isUser) {
        Row(
            modifier = modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End
        ) {
            Surface(
                modifier = Modifier.widthIn(max = 320.dp),
                shape = RoundedCornerShape(20.dp, 20.dp, 6.dp, 20.dp),
                color = Ultraviolet.copy(alpha = 0.22f),
                border = BorderStroke(
                    width = 1.dp,
                    brush = Brush.linearGradient(
                        listOf(Ultraviolet.copy(alpha = 0.7f), NeonMagenta.copy(alpha = 0.7f))
                    )
                )
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    if (message.imageBitmap != null) {
                        Image(
                            bitmap = message.imageBitmap.asImageBitmap(),
                            contentDescription = stringResource(R.string.cd_attached_image),
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(160.dp)
                                .clip(RoundedCornerShape(12.dp))
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                    } else if (message.imageUri != null) {
                        AsyncImage(
                            model = message.imageUri,
                            contentDescription = stringResource(R.string.cd_attached_image),
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(160.dp)
                                .clip(RoundedCornerShape(12.dp))
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                    }
                    Text(
                        text = message.text,
                        style = MaterialTheme.typography.bodyLarge,
                        color = StarlightWhite
                    )
                }
            }
        }
    } else {
        Row(
            modifier = modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Start
        ) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp, 20.dp, 20.dp, 6.dp),
                color = CyberSurfaceElevated.copy(alpha = 0.92f),
                border = BorderStroke(
                    width = 1.dp,
                    brush = Brush.linearGradient(
                        listOf(
                            NeonCyan.copy(alpha = 0.45f),
                            SubtleOutline
                        )
                    )
                )
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.Top
                    ) {
                        if (message.engineUsed != null) {
                            NeonEngineBadge(
                                engineUsed = message.engineUsed,
                                fallbackTriggered = message.fallbackTriggered,
                                latencyMs = message.latencyMs,
                                fallbackReason = message.fallbackReason,
                                pipelineTrace = message.pipelineTrace,
                                modifier = Modifier.weight(1f)
                            )
                        } else {
                            Spacer(modifier = Modifier.weight(1f))
                        }

                        IconButton(
                            onClick = {
                                clipboardManager.setText(AnnotatedString(message.text))
                                onCopied()
                            },
                            modifier = Modifier
                                .size(36.dp)
                                .testTag("copy_response_button")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.ContentCopy,
                                contentDescription = stringResource(R.string.copy_response),
                                tint = MistSlate,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    FormattedNeonResponse(text = message.text)

                    Spacer(modifier = Modifier.height(6.dp))

                    ExternalAiHandoffRow(text = message.text)
                }
            }
        }
    }
}

@Composable
fun FormattedNeonResponse(
    text: String,
    modifier: Modifier = Modifier
) {
    val segments = splitCodeBlocks(text)
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        segments.forEach { segment ->
            if (segment.isCode) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = ObsidianVoid,
                    border = BorderStroke(1.dp, NeonCyan.copy(alpha = 0.25f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        if (segment.language.isNotBlank()) {
                            Text(
                                text = segment.language.uppercase(),
                                style = MaterialTheme.typography.labelSmall,
                                color = NeonCyan,
                                modifier = Modifier.padding(bottom = 6.dp)
                            )
                        }
                        Text(
                            text = segment.content,
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontFamily = JetBrainsMonoFontFamily
                            ),
                            color = StarlightWhite
                        )
                    }
                }
            } else if (segment.content.isNotBlank()) {
                Text(
                    text = segment.content,
                    style = MaterialTheme.typography.bodyLarge,
                    color = StarlightWhite
                )
            }
        }
    }
}

private data class TextSegment(
    val content: String,
    val isCode: Boolean,
    val language: String = ""
)

private fun splitCodeBlocks(input: String): List<TextSegment> {
    val regex = Regex("```([a-zA-Z0-9_-]*)\\n([\\s\\S]*?)```")
    val matches = regex.findAll(input).toList()
    if (matches.isEmpty()) {
        return listOf(TextSegment(content = input.trim(), isCode = false))
    }
    val result = mutableListOf<TextSegment>()
    var cursor = 0
    for (match in matches) {
        if (match.range.first > cursor) {
            val plain = input.substring(cursor, match.range.first).trim()
            if (plain.isNotEmpty()) {
                result.add(TextSegment(content = plain, isCode = false))
            }
        }
        val lang = match.groupValues[1]
        val code = match.groupValues[2].trimEnd()
        result.add(TextSegment(content = code, isCode = true, language = lang))
        cursor = match.range.last + 1
    }
    if (cursor < input.length) {
        val tail = input.substring(cursor).trim()
        if (tail.isNotEmpty()) {
            result.add(TextSegment(content = tail, isCode = false))
        }
    }
    return result
}

@Composable
fun NeonStreamingBubble(
    partialText: String,
    activeEngine: EngineUsed,
    fallbackTriggered: Boolean,
    fallbackReason: String?,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp, 20.dp, 20.dp, 6.dp),
        color = CyberSurfaceElevated.copy(alpha = 0.95f),
        border = BorderStroke(
            width = 1.dp,
            brush = Brush.horizontalGradient(listOf(NeonCyan, NeonMagenta))
        )
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            NeonEngineBadge(
                engineUsed = activeEngine,
                fallbackTriggered = fallbackTriggered,
                latencyMs = null,
                fallbackReason = fallbackReason
            )
            Spacer(modifier = Modifier.height(10.dp))
            FormattedNeonResponse(text = "$partialText▌")
        }
    }
}

@Composable
fun NeonConnectingCard(
    targetEngine: EngineUsed,
    pipelineStage: PipelineStage = PipelineStage.RESEARCHING,
    modifier: Modifier = Modifier
) {
    val transition = rememberInfiniteTransition(label = "connecting")
    val alpha by transition.animateFloat(
        initialValue = 0.45f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(750),
            repeatMode = RepeatMode.Reverse
        ),
        label = "connecting_alpha"
    )
    val accent = when (pipelineStage) {
        PipelineStage.RESEARCHING -> NeonCyan
        PipelineStage.PARAPHRASING -> if (targetEngine.isBackup) NeonAmber else NeonMagenta
        PipelineStage.ERROR_CHECKING -> NeonMint
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = CyberSurfaceHigh.copy(alpha = 0.85f),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.5f * alpha))
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            val stageModelId = when (pipelineStage) {
                PipelineStage.RESEARCHING -> RESEARCH_PRIMARY_MODEL_ID
                PipelineStage.PARAPHRASING -> targetEngine.modelId
                PipelineStage.ERROR_CHECKING -> ERROR_CHECK_PRIMARY_MODEL_ID
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                val stageUrl = modelLogoUrlFor(stageModelId)
                ModelLogoAvatar(
                    logoUrl = stageUrl,
                    contentDescription = pipelineStage.label,
                    accent = accent.copy(alpha = alpha),
                    width = 34.dp,
                    height = 24.dp,
                    shape = RoundedCornerShape(8.dp),
                    borderWidth = 1.dp,
                    contentScale = ContentScale.Crop
                )
                Column {
                    Text(
                        text = pipelineStage.label + "…",
                        style = MaterialTheme.typography.titleSmall,
                        color = StarlightWhite,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = pipelineStage.detail,
                        style = MaterialTheme.typography.labelSmall,
                        color = accent
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                PipelineStage.entries.forEach { stage ->
                    val isDone = stage.stepNumber < pipelineStage.stepNumber
                    val isCurrent = stage == pipelineStage
                    val chipColor = when {
                        isDone -> NeonMint
                        isCurrent -> accent
                        else -> MistSlate.copy(alpha = 0.4f)
                    }
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = chipColor.copy(alpha = if (isCurrent || isDone) 0.16f else 0.06f),
                        border = BorderStroke(1.dp, chipColor.copy(alpha = 0.55f)),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(
                            text = when (stage) {
                                PipelineStage.RESEARCHING -> "1 Research"
                                PipelineStage.PARAPHRASING -> "2 Paraphrase"
                                PipelineStage.ERROR_CHECKING -> "3 Check"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = chipColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun NeonErrorBanner(
    message: String,
    canRetry: Boolean,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = NeonCoral.copy(alpha = 0.12f),
        border = BorderStroke(1.dp, NeonCoral.copy(alpha = 0.6f))
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(
                imageVector = Icons.Outlined.ErrorOutline,
                contentDescription = null,
                tint = NeonCoral,
                modifier = Modifier.size(22.dp)
            )
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = StarlightWhite,
                modifier = Modifier.weight(1f)
            )
            if (canRetry) {
                Button(
                    onClick = onRetry,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = NeonCoral,
                        contentColor = ObsidianVoid
                    ),
                    modifier = Modifier.testTag("retry_button")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Refresh,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(text = stringResource(R.string.retry_action))
                }
            }
        }
    }
}
