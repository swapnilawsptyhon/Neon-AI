package com.example.football.ui

import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import com.example.football.ProgressionPath

/**
 * Dedicated Neon Football Kingdom palette: obsidian black, royal gold, electric purple, and pitch mint.
 */
object KingdomColors {
    val Obsidian = Color(0xFF09080D)
    val Surface = Color(0xFF13111B)
    val SurfaceElevated = Color(0xFF1B1726)
    val SurfaceHigh = Color(0xFF251F35)
    val RoyalGold = Color(0xFFF2C14E)
    val GoldBright = Color(0xFFFFDE7D)
    val GoldContainer = Color(0xFF332811)
    val ElectricPurple = Color(0xFF9B5CFF)
    val PurpleDeep = Color(0xFF5D2FD9)
    val PitchMint = Color(0xFF2ED59B)
    val AlertCoral = Color(0xFFFF6478)
    val TextPrimary = Color(0xFFF8F5FF)
    val TextSecondary = Color(0xFFA8A0BC)
    val Outline = Color(0xFF2F2843)

    val HeroGradient = Brush.linearGradient(
        listOf(RoyalGold, ElectricPurple)
    )

    val BackgroundBrush = Brush.verticalGradient(
        listOf(
            Color(0xFF110D1D),
            Obsidian,
            Color(0xFF0B0911)
        )
    )

    fun accentForPath(path: ProgressionPath): Color = when (path) {
        ProgressionPath.BALL_MASTERY -> PitchMint
        ProgressionPath.DRIBBLE_KING -> ElectricPurple
        ProgressionPath.GOAL_MACHINE -> Color(0xFFFF9B42)
        ProgressionPath.FOOTBALL_GENIUS -> Color(0xFF49B6FF)
        ProgressionPath.FOOTBALL_KING -> RoyalGold
    }
}
