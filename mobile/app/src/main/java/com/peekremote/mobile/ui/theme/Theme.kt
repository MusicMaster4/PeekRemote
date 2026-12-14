package com.peekremote.mobile.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * Peek Remote — "Chapa Noir"
 * A 1950s silver-gelatin darkroom plate aesthetic: true obsidian blacks,
 * warm ivory ink, engraved hairline borders, and tactile spring physics.
 */
object PeekColors {
    val Bg = Color(0xFF08080A)
    val BgSoft = Color(0xFF0D0D11)
    val Mount = Color(0xFF040406)
    val PanelSolid = Color(0xFF121216)
    val PanelRaised = Color(0xFF18181D)
    val PanelGlass = Color(0xE60B0B0E)
    val Line = Color(0x1CF7F8FA)
    val LineStrong = Color(0x3DF7F8FA)
    val Ink = Color(0xFFF7F8FA)
    val OnInk = Color(0xFF08080A)
    val Text = Color(0xFFD7DADE)
    val Silver = Color(0xFFAEB2B8)
    val Muted = Color(0xFF83878E)
    val Faint = Color(0xFF565A61)
    val Ok = Color(0xFF8FB89A)
    val Danger = Color(0xFFCF7A6B)
}

private val DarkScheme = darkColorScheme(
    primary = PeekColors.Ink,
    onPrimary = PeekColors.OnInk,
    secondary = PeekColors.Silver,
    onSecondary = PeekColors.OnInk,
    background = PeekColors.Bg,
    onBackground = PeekColors.Text,
    surface = PeekColors.PanelSolid,
    onSurface = PeekColors.Text,
    surfaceVariant = PeekColors.BgSoft,
    onSurfaceVariant = PeekColors.Muted,
    outline = PeekColors.Line,
    outlineVariant = PeekColors.LineStrong,
    error = PeekColors.Danger,
    onError = PeekColors.OnInk,
)

private val PeekTypography = Typography(
    displaySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Black,
        fontSize = 30.sp,
        lineHeight = 32.sp,
        letterSpacing = (-0.5).sp,
        color = PeekColors.Ink,
    ),
    headlineSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 20.sp,
        lineHeight = 24.sp,
        letterSpacing = (-0.2).sp,
        color = PeekColors.Ink,
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp,
        lineHeight = 20.sp,
        color = PeekColors.Ink,
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        color = PeekColors.Silver,
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 14.sp,
        letterSpacing = 1.6.sp,
        color = PeekColors.Silver,
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Medium,
        fontSize = 10.sp,
        lineHeight = 12.sp,
        letterSpacing = 1.4.sp,
        color = PeekColors.Muted,
    ),
)

@Composable
fun PeekRemoteTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = DarkScheme,
        typography = PeekTypography,
        content = content,
    )
}
