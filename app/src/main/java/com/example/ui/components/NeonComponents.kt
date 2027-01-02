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
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.FlightTakeoff
import androidx.compose.material.icons.outlined.LightMode
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.StopCircle
import androidx.compose.material.icons.outlined.TravelExplore
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.rounded.AddComment
import androidx.compose.material.icons.rounded.WorkspacePremium
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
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
import com.example.quota.NeonQuotaState
import com.example.ui.theme.CyberSurface
import com.example.ui.theme.CyberSurfaceElevated
import com.example.ui.theme.CyberSurfaceHigh
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.LocalNeonPalette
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
        initialValue = 0.72f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 5200, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "aurora_pulse"
    )

    val palette = LocalNeonPalette.current
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(palette.background)
    ) {
        // Serene neon blue & purple ambient halo adapting cleanly to dark/light mode
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = pulse }
                .drawWithCache {
                    val topCenter = Offset(size.width * 0.5f, size.height * 0.04f)
                    val topRadius = size.maxDimension * 0.58f
                    val topBrush = Brush.radialGradient(
                        colors = listOf(
                            palette.accentPurple.copy(alpha = if (palette.isDark) 0.16f else 0.08f),
                            palette.accentBlue.copy(alpha = if (palette.isDark) 0.10f else 0.06f),
                            Color.Transparent
                        ),
                        center = topCenter,
                        radius = topRadius
                    )
                    val sideCenter = Offset(size.width * 0.85f, size.height * 0.82f)
                    val sideRadius = size.maxDimension * 0.42f
                    val sideBrush = Brush.radialGradient(
                        colors = listOf(
                            palette.accentPurple.copy(alpha = if (palette.isDark) 0.08f else 0.04f),
                            Color.Transparent
                        ),
                        center = sideCenter,
                        radius = sideRadius
                    )
                    onDrawBehind {
                        drawCircle(brush = topBrush, center = topCenter, radius = topRadius)
                        drawCircle(brush = sideBrush, center = sideCenter, radius = sideRadius)
                    }
                }
        )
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
    modifier: Modifier = Modifier,
    isDarkTheme: Boolean = true,
    onToggleTheme: () -> Unit = {},
    onOpenControlsHub: () -> Unit = {},
    onOpenFootballKingdom: () -> Unit = {},
    onOpenResearch: () -> Unit = {},
    onOpenHealthTracker: () -> Unit = {},
    onOpenTravel: () -> Unit = {}
) {
    val palette = LocalNeonPalette.current
    val tierColor = when (membershipTier) {
        NeonMembershipTier.FREE -> NeonAmber
        NeonMembershipTier.PRO -> NeonMint
        NeonMembershipTier.ULTRA -> palette.accentPurple
    }
    val tierPillText = when (val limit = membershipTier.freeRequestLimit) {
        null -> membershipTier.badge
        else -> "FREE ${(limit - freePromptsUsed).coerceAtLeast(0)}/$limit"
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        color = palette.background.copy(alpha = 0.9f)
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    MetaAiOrb(size = 28.dp, showGlow = false)
                    Text(
                        text = stringResource(R.string.brand_title),
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = palette.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = palette.surfaceElevated,
                        border = BorderStroke(1.dp, palette.outline),
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .clickable(onClick = onOpenEngine)
                            .testTag("header_engine_pill")
                    ) {
                        Text(
                            text = if (routingMode == RoutingMode.AUTO_FAILOVER) "G4" else "G4H",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.accentBlue,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.width(6.dp))

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(0.dp, Alignment.End),
                    modifier = Modifier
                        .weight(1f)
                        .horizontalScroll(rememberScrollState())
                ) {
                    IconButton(
                        onClick = onOpenFootballKingdom,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("header_football_kingdom_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.WorkspacePremium,
                            contentDescription = "Open Neon Football Kingdom",
                            tint = Color(0xFFF2C14E),
                            modifier = Modifier.size(21.dp)
                        )
                    }
                    IconButton(
                        onClick = onOpenControlsHub,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("header_controls_button")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Tune,
                            contentDescription = "Controls, planner, memory and privacy",
                            tint = palette.accentBlue,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    IconButton(
                        onClick = onToggleTheme,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("header_theme_toggle")
                    ) {
                        Icon(
                            imageVector = if (isDarkTheme) Icons.Outlined.LightMode else Icons.Outlined.DarkMode,
                            contentDescription = if (isDarkTheme) "Switch to light mode" else "Switch to dark mode",
                            tint = palette.accentPurple,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = tierColor.copy(alpha = 0.14f),
                        border = BorderStroke(1.dp, tierColor.copy(alpha = 0.45f)),
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .clickable(onClick = onOpenMembership)
                            .testTag("header_membership_pill")
                    ) {
                        Text(
                            text = tierPillText,
                            style = MaterialTheme.typography.labelSmall,
                            color = tierColor,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp)
                        )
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
                                tint = palette.textPrimary,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 12.dp, bottom = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = RoundedCornerShape(50),
                    color = palette.accentBlue.copy(alpha = 0.12f),
                    border = BorderStroke(1.dp, palette.accentBlue.copy(alpha = 0.38f)),
                    modifier = Modifier
                        .weight(1f)
                        .minimumInteractiveComponentSize()
                        .clickable(onClick = onOpenResearch)
                        .testTag("header_research_button")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.TravelExplore,
                            contentDescription = "Open Intelligence 2.0 Research Studio",
                            tint = palette.accentBlue,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Research 2.0",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = palette.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Surface(
                    shape = RoundedCornerShape(50),
                    color = NeonMint.copy(alpha = 0.12f),
                    border = BorderStroke(1.dp, NeonMint.copy(alpha = 0.38f)),
                    modifier = Modifier
                        .weight(1f)
                        .minimumInteractiveComponentSize()
                        .clickable(onClick = onOpenHealthTracker)
                        .testTag("header_health_button")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.FavoriteBorder,
                            contentDescription = "Open on-device Health Tracker",
                            tint = NeonMint,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Health",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = palette.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Surface(
                    shape = RoundedCornerShape(50),
                    color = NeonCyan.copy(alpha = 0.12f),
                    border = BorderStroke(1.dp, NeonCyan.copy(alpha = 0.4f)),
                    modifier = Modifier
                        .weight(1f)
                        .minimumInteractiveComponentSize()
                        .clickable(onClick = onOpenTravel)
                        .testTag("header_travel_button")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.FlightTakeoff,
                            contentDescription = "Open Neon Travel Flights and Hotels",
                            tint = NeonCyan,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Travel",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = palette.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(0.5.dp)
                    .background(palette.outline.copy(alpha = 0.7f))
            )
        }
    }
}

@Composable
fun NeonAccessQuotaBanner(
    membershipTier: NeonMembershipTier,
    freePromptsUsed: Int,
    onUpgradeClick: () -> Unit,
    modifier: Modifier = Modifier,
    quotaState: NeonQuotaState? = null
) {
    val limit = quotaState?.dailyLimit ?: membershipTier.freeRequestLimit ?: return
    val used = (quotaState?.usedToday ?: freePromptsUsed).coerceIn(0, limit)
    val remaining = (limit - used).coerceAtLeast(0)
    val exhausted = remaining == 0
    val accent = if (exhausted) NeonCoral else NeonAmber
    val progress = (used.toFloat() / limit.toFloat()).coerceIn(0f, 1f)
    val syncLabel = if (quotaState?.enforcedByServer == true) {
        "Synced with backend • Resets 00:00 UTC"
    } else {
        "Resets daily at 00:00 UTC • All AI modules"
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = CyberSurfaceElevated.copy(alpha = 0.92f),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.55f)),
        modifier = modifier
            .fillMaxWidth()
            .testTag("free_plan_quota_banner")
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "NEON-AI FREE PLAN • $limit DAILY REQUESTS",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                            color = accent,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = accent.copy(alpha = 0.16f),
                            border = BorderStroke(1.dp, accent.copy(alpha = 0.45f))
                        ) {
                            Text(
                                text = "$remaining/$limit LEFT",
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                color = accent,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                            )
                        }
                    }
                    Text(
                        text = if (exhausted) {
                            "Daily Free Plan limit reached ($limit/$limit). Your chats & history stay saved until 00:00 UTC reset."
                        } else {
                            syncLabel
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (exhausted) StarlightWhite else MistSlate
                    )
                }
                Button(
                    onClick = onUpgradeClick,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = accent,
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
            LinearProgressIndicator(
                progress = { progress },
                color = accent,
                trackColor = accent.copy(alpha = 0.18f),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(5.dp)
                    .clip(RoundedCornerShape(50))
            )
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
    providerLabel: String? = null,
    modifier: Modifier = Modifier
) {
    val cleanProvider = providerLabel?.trim()?.takeIf { it.isNotEmpty() }
    val accent = when {
        fallbackTriggered -> NeonAmber
        cleanProvider != null -> modelAccentFor(cleanProvider)
        engineUsed.isBackup -> NeonMagenta
        else -> NeonMint
    }
    val label = buildString {
        if (pipelineTrace != null) {
            append("RESEARCH → ")
        }
        if (cleanProvider != null) {
            append(cleanProvider.uppercase())
            if (fallbackTriggered) {
                append(" • FAILOVER")
            }
        } else if (engineUsed == EngineUsed.NANO_BANANA_3) {
            append("NANO BANANA 3")
        } else if (engineUsed == EngineUsed.NANO_BANANA_2) {
            append("NANO BANANA 2")
            if (fallbackTriggered) {
                append(" BACKUP")
            }
        } else if (fallbackTriggered) {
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
                    val logoUrl = if (cleanProvider != null) {
                        modelLogoUrlFor(cleanProvider)
                    } else {
                        modelLogoUrlFor(engineUsed)
                    }
                    ModelLogoAvatar(
                        logoUrl = logoUrl,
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
    modifier: Modifier = Modifier,
    onResearchWithAll: ((String) -> Unit)? = null,
    isSpeaking: Boolean = false,
    onToggleSpeak: (() -> Unit)? = null
) {
    val palette = LocalNeonPalette.current
    val clipboardManager = LocalClipboardManager.current

    if (message.isUser) {
        Row(
            modifier = modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End
        ) {
            Surface(
                modifier = Modifier.widthIn(max = 310.dp),
                shape = RoundedCornerShape(22.dp, 22.dp, 6.dp, 22.dp),
                color = NeonCyan.copy(alpha = 0.22f),
                border = BorderStroke(1.dp, NeonCyan.copy(alpha = 0.35f))
            ) {
                Column(modifier = Modifier.padding(horizontal = 15.dp, vertical = 12.dp)) {
                    if (message.imageBitmap != null) {
                        Image(
                            bitmap = message.imageBitmap.asImageBitmap(),
                            contentDescription = stringResource(R.string.cd_attached_image),
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(160.dp)
                                .clip(RoundedCornerShape(14.dp))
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
                                .clip(RoundedCornerShape(14.dp))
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
        Column(
            modifier = modifier
                .fillMaxWidth()
                .padding(vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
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
                    MetaAiOrb(size = 22.dp, animate = false, showGlow = false)
                    if (message.engineUsed != null) {
                        NeonEngineBadge(
                            engineUsed = message.engineUsed,
                            fallbackTriggered = message.fallbackTriggered,
                            latencyMs = message.latencyMs,
                            fallbackReason = message.fallbackReason,
                            pipelineTrace = message.pipelineTrace,
                            providerLabel = message.providerLabel
                        )
                    } else {
                        Text(
                            text = stringResource(R.string.brand_title),
                            style = MaterialTheme.typography.labelLarge,
                            color = StarlightWhite
                        )
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (onToggleSpeak != null) {
                        IconButton(
                            onClick = onToggleSpeak,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("speak_response_button")
                        ) {
                            Icon(
                                imageVector = if (isSpeaking) Icons.Outlined.StopCircle else Icons.AutoMirrored.Outlined.VolumeUp,
                                contentDescription = if (isSpeaking) "Stop speaking" else "Read response aloud",
                                tint = if (isSpeaking) palette.accentBlue else palette.textSecondary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                    IconButton(
                        onClick = {
                            clipboardManager.setText(AnnotatedString(message.text))
                            onCopied()
                        },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("copy_response_button")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.ContentCopy,
                            contentDescription = stringResource(R.string.copy_response),
                            tint = palette.textSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                color = CyberSurfaceElevated.copy(alpha = 0.72f),
                border = BorderStroke(0.75.dp, SubtleOutline.copy(alpha = 0.7f))
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (message.imageBitmap != null) {
                        Image(
                            bitmap = message.imageBitmap.asImageBitmap(),
                            contentDescription = message.text.ifBlank { "Generated image" },
                            contentScale = ContentScale.FillWidth,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .testTag("generated_image_preview")
                        )
                    }
                    FormattedNeonResponse(text = message.text, onCopied = onCopied)
                    if (onResearchWithAll != null) {
                        OutlinedButton(
                            onClick = { onResearchWithAll(message.text) },
                            border = BorderStroke(1.dp, NeonCyan.copy(alpha = 0.55f)),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("research_all_5_message_button")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.AutoAwesome,
                                contentDescription = null,
                                tint = NeonCyan,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Query Configured AI Council",
                                style = MaterialTheme.typography.labelLarge,
                                color = NeonCyan
                            )
                        }
                    }
                    ExternalAiHandoffRow(
                        text = message.text,
                        labelPrefix = "Open on an official AI platform (★ recommended):"
                    )
                }
            }
        }
    }
}

@Composable
fun FormattedNeonResponse(
    text: String,
    modifier: Modifier = Modifier,
    onCopied: (() -> Unit)? = null
) {
    val clipboardManager = LocalClipboardManager.current
    val segments = remember(text) { splitCodeBlocks(text) }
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
                    Column(modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 12.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = segment.language.ifBlank { "code" }.uppercase(),
                                style = MaterialTheme.typography.labelSmall,
                                color = NeonCyan
                            )
                            IconButton(
                                onClick = {
                                    clipboardManager.setText(AnnotatedString(segment.content))
                                    onCopied?.invoke()
                                },
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("copy_code_block_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.ContentCopy,
                                    contentDescription = stringResource(R.string.copy_response),
                                    tint = MistSlate,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                        Text(
                            text = segment.content,
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontFamily = JetBrainsMonoFontFamily
                            ),
                            color = StarlightWhite,
                            modifier = Modifier.padding(end = 8.dp)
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

private val CODE_BLOCK_REGEX = Regex("```([a-zA-Z0-9_-]*)\\n([\\s\\S]*?)```")

private fun splitCodeBlocks(input: String): List<TextSegment> {
    val matches = CODE_BLOCK_REGEX.findAll(input).toList()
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
    statusMessage: String? = null,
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
    val isImageGen = targetEngine == EngineUsed.NANO_BANANA_3 || targetEngine == EngineUsed.NANO_BANANA_2
    val accent = when {
        targetEngine == EngineUsed.NANO_BANANA_3 -> NeonAmber
        targetEngine == EngineUsed.NANO_BANANA_2 -> NeonMint
        pipelineStage == PipelineStage.RESEARCHING -> NeonCyan
        pipelineStage == PipelineStage.PARAPHRASING -> if (targetEngine.isBackup) NeonAmber else NeonMagenta
        else -> NeonMint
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
            if (isImageGen) {
                var secondsRemaining by remember { mutableIntStateOf(45) }
                LaunchedEffect(Unit) {
                    val startedAt = System.currentTimeMillis()
                    while (secondsRemaining > 0) {
                        delay(1_000L)
                        val elapsed = ((System.currentTimeMillis() - startedAt) / 1_000L).toInt()
                        secondsRemaining = (45 - elapsed).coerceAtLeast(0)
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    ModelLogoAvatar(
                        logoUrl = modelLogoUrlFor(targetEngine),
                        contentDescription = targetEngine.displayName,
                        accent = accent.copy(alpha = alpha),
                        width = 34.dp,
                        height = 24.dp,
                        shape = RoundedCornerShape(8.dp),
                        borderWidth = 1.dp,
                        contentScale = ContentScale.Crop
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (targetEngine == EngineUsed.NANO_BANANA_2) {
                                "Nano Banana 2 Backup…"
                            } else {
                                "Nano Banana 3 Image…"
                            },
                            style = MaterialTheme.typography.titleSmall,
                            color = StarlightWhite,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = statusMessage ?: "Fast 1K mode • 45s max deadline",
                            style = MaterialTheme.typography.labelSmall,
                            color = accent
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = accent.copy(alpha = 0.14f),
                        border = BorderStroke(1.dp, accent.copy(alpha = 0.5f))
                    ) {
                        Text(
                            text = "${secondsRemaining}s left",
                            style = MaterialTheme.typography.labelSmall,
                            color = accent,
                            modifier = Modifier
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                                .testTag("image_gen_countdown")
                        )
                    }
                }
                LinearProgressIndicator(
                    color = accent,
                    trackColor = accent.copy(alpha = 0.16f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .clip(RoundedCornerShape(50))
                )
            } else {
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
                            text = statusMessage ?: pipelineStage.detail,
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
