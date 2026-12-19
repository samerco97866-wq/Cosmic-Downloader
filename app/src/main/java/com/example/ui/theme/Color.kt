package com.example.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

// Light Mode: "Sunlit Papaya & Electric Teal" on Warm Ivory Sand
val LightBg = Color(0xFFF6F2E9)
val LightSurface = Color(0xFFFFFDF8)
val LightSurfaceVariant = Color(0xFFECE2D0)
val LightPrimary = Color(0xFFFF4D00)          // Hot Coral-Vermilion
val LightPrimaryEdge = Color(0xFFA82C00)
val LightSecondary = Color(0xFF009B8A)        // Electric Deep Teal
val LightSecondaryEdge = Color(0xFF006156)
val LightTertiary = Color(0xFFD81159)         // Saturated Hot Magenta
val LightTertiaryEdge = Color(0xFF8C0838)
val LightChartreuse = Color(0xFFB8F200)       // Vivid Chartreuse Accent
val LightChartreuseEdge = Color(0xFF7CA300)
val LightInk = Color(0xFF1A1412)              // Deep Espresso Obsidian
val LightInkMuted = Color(0xFF5A4E48)
val LightOutline = Color(0xFFD4C5AE)
val LightError = Color(0xFFC9184A)

// Dark Mode: "Obsidian Neon-Citrus & Magenta"
val DarkBg = Color(0xFF0E0D12)                // Deep Volcanic Obsidian
val DarkSurface = Color(0xFF191722)           // Elevated Charcoal Slate
val DarkSurfaceVariant = Color(0xFF262333)    // Raised Slate
val DarkPrimary = Color(0xFFFF6B2B)           // Electric Coral-Orange
val DarkPrimaryEdge = Color(0xFF9E2F00)
val DarkSecondary = Color(0xFF00E5C3)         // Neon Electric Teal
val DarkSecondaryEdge = Color(0xFF008571)
val DarkTertiary = Color(0xFFFF2E88)          // Vivid Hot Magenta
val DarkTertiaryEdge = Color(0xFF990D4B)
val DarkChartreuse = Color(0xFFD4FF33)        // Electric Chartreuse
val DarkChartreuseEdge = Color(0xFF85A600)
val DarkInk = Color(0xFFF9F5EC)               // Warm Alabaster
val DarkInkMuted = Color(0xFFB9B0C4)
val DarkOutline = Color(0xFF3E3852)
val DarkError = Color(0xFFFF4D6D)

@Immutable
data class MiqassExtendedColors(
  val isDark: Boolean,
  val primaryEdge: Color,
  val secondaryEdge: Color,
  val tertiaryEdge: Color,
  val surfaceEdge: Color,
  val highlightTop: Color,
  val chartreuse: Color,
  val chartreuseEdge: Color,
  val chartreuseInk: Color,
  val canvasTop: Color,
  val canvasBottom: Color,
  val amberGold: Color,
  val amberEdge: Color,
)

val LightExtendedColors =
  MiqassExtendedColors(
    isDark = false,
    primaryEdge = LightPrimaryEdge,
    secondaryEdge = LightSecondaryEdge,
    tertiaryEdge = LightTertiaryEdge,
    surfaceEdge = Color(0xFFCDBBA0),
    highlightTop = Color(0xB3FFFFFF),
    chartreuse = LightChartreuse,
    chartreuseEdge = LightChartreuseEdge,
    chartreuseInk = LightInk,
    canvasTop = Color(0xFFFBF8F1),
    canvasBottom = Color(0xFFEBE1CF),
    amberGold = Color(0xFFFF9F1C),
    amberEdge = Color(0xFFB86B00),
  )

val DarkExtendedColors =
  MiqassExtendedColors(
    isDark = true,
    primaryEdge = DarkPrimaryEdge,
    secondaryEdge = DarkSecondaryEdge,
    tertiaryEdge = DarkTertiaryEdge,
    surfaceEdge = Color(0xFF060508),
    highlightTop = Color(0x2EFFFFFF),
    chartreuse = DarkChartreuse,
    chartreuseEdge = DarkChartreuseEdge,
    chartreuseInk = Color(0xFF14110A),
    canvasTop = Color(0xFF14121B),
    canvasBottom = Color(0xFF09080C),
    amberGold = Color(0xFFFFB703),
    amberEdge = Color(0xFFA67200),
  )

val LocalMiqassColors = staticCompositionLocalOf { LightExtendedColors }
