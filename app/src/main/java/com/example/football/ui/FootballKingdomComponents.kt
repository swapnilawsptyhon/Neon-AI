package com.example.football.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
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
import androidx.compose.material.icons.outlined.EmojiEvents
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.rounded.WorkspacePremium
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.football.FootballKingdomEngine
import com.example.football.FootballRank
import com.example.football.ProgressionPath

@Composable
fun KingdomGlowCard(
    accent: Color = KingdomColors.RoyalGold,
    secondaryAccent: Color = KingdomColors.ElectricPurple,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = KingdomColors.SurfaceElevated,
        border = BorderStroke(
            width = 1.dp,
            brush = Brush.linearGradient(
                listOf(accent.copy(alpha = 0.7f), secondaryAccent.copy(alpha = 0.55f))
            )
        ),
        modifier = modifier.fillMaxWidth()
    ) {
        content()
    }
}

@Composable
fun AnimatedXpRing(
    progress: Float,
    level: Int,
    rankIcon: String,
    ringSize: Dp = 104.dp,
    modifier: Modifier = Modifier
) {
    val animatedSweep by animateFloatAsState(
        targetValue = (progress.coerceIn(0f, 1f)) * 360f,
        animationSpec = tween(durationMillis = 650),
        label = "xp_ring_sweep"
    )
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(ringSize)
            .semantics { contentDescription = "Level $level, ${(progress * 100).toInt()} percent XP progress" }
    ) {
        Canvas(modifier = Modifier.size(ringSize)) {
            val strokeWidth = 9.dp.toPx()
            val inset = strokeWidth / 2f
            val arcSize = Size(size.width - strokeWidth, size.height - strokeWidth)
            val topLeft = Offset(inset, inset)
            drawArc(
                color = KingdomColors.SurfaceHigh,
                startAngle = -90f,
                sweepAngle = 360f,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(width = strokeWidth, cap = StrokeCap.Round)
            )
            drawArc(
                brush = Brush.sweepGradient(
                    listOf(
                        KingdomColors.RoyalGold,
                        KingdomColors.ElectricPurple,
                        KingdomColors.GoldBright,
                        KingdomColors.RoyalGold
                    )
                ),
                startAngle = -90f,
                sweepAngle = animatedSweep.coerceAtLeast(6f),
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(width = strokeWidth, cap = StrokeCap.Round)
            )
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(text = rankIcon, style = MaterialTheme.typography.titleLarge)
            Text(
                text = "LVL $level",
                style = MaterialTheme.typography.labelMedium,
                color = KingdomColors.GoldBright,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

@Composable
fun KingdomRankLadder(
    currentRank: FootballRank,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        FootballRank.ordered.forEach { rank ->
            val reached = rank.ordinal <= currentRank.ordinal
            val isCurrent = rank == currentRank
            Column(
                modifier = Modifier.weight(1f),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(50))
                        .background(
                            when {
                                isCurrent -> KingdomColors.RoyalGold
                                reached -> KingdomColors.ElectricPurple
                                else -> KingdomColors.SurfaceHigh
                            }
                        )
                )
                Text(
                    text = rank.title.substringBefore(" "),
                    style = MaterialTheme.typography.labelSmall,
                    color = when {
                        isCurrent -> KingdomColors.GoldBright
                        reached -> KingdomColors.TextPrimary
                        else -> KingdomColors.TextSecondary.copy(alpha = 0.6f)
                    },
                    fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Normal,
                    maxLines = 1,
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}

@Composable
fun ProgressionPathCard(
    path: ProgressionPath,
    pathXp: Int,
    onOpenPath: () -> Unit,
    modifier: Modifier = Modifier
) {
    val accent = KingdomColors.accentForPath(path)
    val level = FootballKingdomEngine.pathLevelForXp(pathXp)
    val fraction = FootballKingdomEngine.pathProgressFraction(pathXp)
    val animatedFraction by animateFloatAsState(
        targetValue = fraction,
        animationSpec = tween(550),
        label = "path_bar_${path.id}"
    )

    KingdomGlowCard(
        accent = accent,
        secondaryAccent = KingdomColors.Outline,
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(accent.copy(alpha = 0.16f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (path == ProgressionPath.FOOTBALL_KING) {
                                Icons.Rounded.WorkspacePremium
                            } else {
                                Icons.Outlined.EmojiEvents
                            },
                            contentDescription = path.title,
                            tint = accent,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Column {
                        Text(
                            text = path.title,
                            style = MaterialTheme.typography.titleMedium,
                            color = KingdomColors.TextPrimary,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = path.roleHint,
                            style = MaterialTheme.typography.labelSmall,
                            color = accent
                        )
                    }
                }
                Surface(
                    shape = RoundedCornerShape(50),
                    color = accent.copy(alpha = 0.16f),
                    border = BorderStroke(1.dp, accent.copy(alpha = 0.5f))
                ) {
                    Text(
                        text = "LVL $level • $pathXp XP",
                        style = MaterialTheme.typography.labelSmall,
                        color = accent,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                    )
                }
            }
            Text(
                text = path.description,
                style = MaterialTheme.typography.bodySmall,
                color = KingdomColors.TextSecondary
            )
            LinearProgressIndicator(
                progress = { animatedFraction },
                color = accent,
                trackColor = KingdomColors.SurfaceHigh,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp)
                    .clip(RoundedCornerShape(50))
            )
            Button(
                onClick = onOpenPath,
                colors = ButtonDefaults.buttonColors(
                    containerColor = accent,
                    contentColor = KingdomColors.Obsidian
                ),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("open_path_${path.id}")
            ) {
                Text(text = "Train ${path.shortTitle}", fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
fun KingdomStatTile(
    label: String,
    value: String,
    accent: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = KingdomColors.Surface,
        border = BorderStroke(1.dp, accent.copy(alpha = 0.45f)),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = value,
                style = MaterialTheme.typography.titleLarge,
                color = accent,
                fontWeight = FontWeight.ExtraBold
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = KingdomColors.TextSecondary
            )
        }
    }
}

@Composable
fun KingdomLoadingState(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(48.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            CircularProgressIndicator(color = KingdomColors.RoyalGold)
            Text(
                text = "Entering Neon Football Kingdom…",
                style = MaterialTheme.typography.bodyMedium,
                color = KingdomColors.TextSecondary
            )
        }
    }
}

@Composable
fun KingdomEmptyState(
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = KingdomColors.Surface,
        border = BorderStroke(1.dp, KingdomColors.Outline),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(
                imageVector = Icons.Outlined.EmojiEvents,
                contentDescription = null,
                tint = KingdomColors.RoyalGold,
                modifier = Modifier.size(30.dp)
            )
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = KingdomColors.TextPrimary,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = KingdomColors.TextSecondary,
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
fun KingdomErrorState(
    message: String,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = KingdomColors.AlertCoral.copy(alpha = 0.12f),
        border = BorderStroke(1.dp, KingdomColors.AlertCoral.copy(alpha = 0.65f)),
        modifier = modifier
            .fillMaxWidth()
            .padding(16.dp)
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(
                imageVector = Icons.Outlined.ErrorOutline,
                contentDescription = "Error",
                tint = KingdomColors.AlertCoral,
                modifier = Modifier.size(30.dp)
            )
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = KingdomColors.TextPrimary,
                textAlign = TextAlign.Center
            )
            Button(
                onClick = onRetry,
                colors = ButtonDefaults.buttonColors(
                    containerColor = KingdomColors.RoyalGold,
                    contentColor = KingdomColors.Obsidian
                ),
                modifier = Modifier
                    .height(48.dp)
                    .testTag("kingdom_retry_button")
            ) {
                Icon(
                    imageVector = Icons.Outlined.Refresh,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text("Retry", fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Preview(showBackground = true, backgroundColor = 0xFF09080D)
@Composable
private fun PreviewXpRingAndLadder() {
    Column(
        modifier = Modifier
            .background(KingdomColors.Obsidian)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        AnimatedXpRing(progress = 0.68f, level = 5, rankIcon = FootballRank.PRO.badgeIcon)
        KingdomRankLadder(currentRank = FootballRank.PRO)
    }
}
