package com.example.thormobile.sharedui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

object ThorNorsePalette {
    val ObsidianBg = Color(0xFF0A0D14)
    val ForgedIron = Color(0xFF131926)
    val ForgedIronElevated = Color(0xFF1A2233)
    val BorderRunic = Color(0xFF2B364D)
    val GoldChiseled = Color(0xFFEAB308)
    val GoldBright = Color(0xFFFDE047)
    val BifrostCyan = Color(0xFF22D3EE)
    val EmeraldVerified = Color(0xFF34D399)
    val AmberReopened = Color(0xFFF59E0B)
    val CrimsonAlert = Color(0xFFFB7185)
    val FrostText = Color(0xFFF1F5F9)
    val MutedSteel = Color(0xFF94A3B8)
}

private val ThorDarkColors = darkColorScheme(
    primary = ThorNorsePalette.GoldChiseled,
    onPrimary = Color(0xFF0B0E14),
    secondary = ThorNorsePalette.BifrostCyan,
    onSecondary = Color(0xFF06131A),
    tertiary = ThorNorsePalette.EmeraldVerified,
    background = ThorNorsePalette.ObsidianBg,
    onBackground = ThorNorsePalette.FrostText,
    surface = ThorNorsePalette.ForgedIron,
    onSurface = ThorNorsePalette.FrostText,
    surfaceVariant = ThorNorsePalette.ForgedIronElevated,
    onSurfaceVariant = ThorNorsePalette.MutedSteel,
    outline = ThorNorsePalette.BorderRunic,
    error = ThorNorsePalette.CrimsonAlert,
)

private val ThorTypography = Typography(
    titleLarge = TextStyle(
        fontWeight = FontWeight.ExtraBold,
        fontSize = 20.sp,
        letterSpacing = 1.2.sp,
        color = ThorNorsePalette.GoldBright,
    ),
    titleMedium = TextStyle(
        fontWeight = FontWeight.Bold,
        fontSize = 15.sp,
        color = ThorNorsePalette.FrostText,
    ),
    bodyMedium = TextStyle(
        fontSize = 13.sp,
        lineHeight = 19.sp,
        color = ThorNorsePalette.FrostText,
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.SemiBold,
        fontSize = 11.sp,
    ),
)

@Composable
fun ThorNorseTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = ThorDarkColors,
        typography = ThorTypography,
        content = content,
    )
}
