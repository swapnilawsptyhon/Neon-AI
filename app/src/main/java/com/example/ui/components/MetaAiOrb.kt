package com.example.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.ui.theme.MetaBlueBright
import com.example.ui.theme.MetaBlueDeep
import com.example.ui.theme.MetaCyanEdge
import com.example.ui.theme.MetaVioletGlow

/**
 * Luminous animated gradient ring inspired by the calm, modern Meta AI visual identity.
 * Rotation runs purely on the GPU layer with zero per-frame allocations.
 */
@Composable
fun MetaAiOrb(
    size: Dp,
    modifier: Modifier = Modifier,
    strokeWidth: Dp = (size * 0.14f).coerceAtLeast(2.5.dp),
    animate: Boolean = true,
    showGlow: Boolean = size >= 40.dp
) {
    val rotation = if (animate) {
        val transition = rememberInfiniteTransition(label = "meta_orb")
        val value by transition.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 7200, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "meta_orb_rotation"
        )
        value
    } else {
        0f
    }

    Box(
        modifier = modifier.size(size),
        contentAlignment = Alignment.Center
    ) {
        if (showGlow) {
            Canvas(modifier = Modifier.size(size * 1.45f)) {
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            MetaBlueBright.copy(alpha = 0.24f),
                            MetaVioletGlow.copy(alpha = 0.12f),
                            Color.Transparent
                        )
                    )
                )
            }
        }
        Canvas(
            modifier = Modifier
                .size(size)
                .graphicsLayer { rotationZ = rotation }
        ) {
            val strokePx = strokeWidth.toPx()
            val inset = strokePx / 2f
            val sweepBrush = Brush.sweepGradient(
                colors = listOf(
                    MetaBlueDeep,
                    MetaBlueBright,
                    MetaCyanEdge,
                    MetaVioletGlow,
                    MetaBlueDeep
                )
            )
            drawCircle(
                brush = sweepBrush,
                radius = (this.size.minDimension - strokePx) / 2f,
                style = Stroke(width = strokePx, cap = StrokeCap.Round)
            )
            // Delicate inner specular arc for liquid-glass depth
            drawCircle(
                brush = Brush.sweepGradient(
                    colors = listOf(
                        Color.White.copy(alpha = 0.48f),
                        Color.Transparent,
                        Color.Transparent,
                        MetaCyanEdge.copy(alpha = 0.35f),
                        Color.White.copy(alpha = 0.48f)
                    )
                ),
                radius = ((this.size.minDimension - strokePx) / 2f) - inset * 0.12f,
                style = Stroke(width = (strokePx * 0.22f).coerceAtLeast(1f))
            )
        }
    }
}
