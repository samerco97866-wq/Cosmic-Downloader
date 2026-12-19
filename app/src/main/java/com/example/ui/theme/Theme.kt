package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color

private val DarkColorScheme =
  darkColorScheme(
    primary = DarkPrimary,
    onPrimary = Color(0xFF140B06),
    primaryContainer = Color(0xFF471C08),
    onPrimaryContainer = Color(0xFFFFD5C2),
    secondary = DarkSecondary,
    onSecondary = Color(0xFF00241E),
    secondaryContainer = Color(0xFF003D33),
    onSecondaryContainer = Color(0xFFA6FFF0),
    tertiary = DarkTertiary,
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFF520829),
    onTertiaryContainer = Color(0xFFFFD6E6),
    background = DarkBg,
    onBackground = DarkInk,
    surface = DarkSurface,
    onSurface = DarkInk,
    surfaceVariant = DarkSurfaceVariant,
    onSurfaceVariant = DarkInkMuted,
    outline = DarkOutline,
    error = DarkError,
    onError = Color(0xFF1A0006),
  )

private val LightColorScheme =
  lightColorScheme(
    primary = LightPrimary,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFFFDFD1),
    onPrimaryContainer = Color(0xFF4A1300),
    secondary = LightSecondary,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFCCF5EF),
    onSecondaryContainer = Color(0xFF00332C),
    tertiary = LightTertiary,
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFFFD8E4),
    onTertiaryContainer = Color(0xFF4D001C),
    background = LightBg,
    onBackground = LightInk,
    surface = LightSurface,
    onSurface = LightInk,
    surfaceVariant = LightSurfaceVariant,
    onSurfaceVariant = LightInkMuted,
    outline = LightOutline,
    error = LightError,
    onError = Color.White,
  )

@Composable
fun MiqassTheme(
  darkTheme: Boolean = isSystemInDarkTheme(),
  content: @Composable () -> Unit,
) {
  val colorScheme: ColorScheme = if (darkTheme) DarkColorScheme else LightColorScheme
  val extendedColors = if (darkTheme) DarkExtendedColors else LightExtendedColors

  CompositionLocalProvider(LocalMiqassColors provides extendedColors) {
    MaterialTheme(
      colorScheme = colorScheme,
      typography = MiqassTypography,
      content = content,
    )
  }
}

object MiqassThemeExtras {
  val colors: MiqassExtendedColors
    @Composable get() = LocalMiqassColors.current
}
