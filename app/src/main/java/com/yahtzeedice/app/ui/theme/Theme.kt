package com.yahtzeedice.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

private val EmeraldLightColors =
  lightColorScheme(
    primary = Color(0xFF1B5E4A),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFBDEBD7),
    onPrimaryContainer = Color(0xFF002117),
    secondary = Color(0xFF4C6358),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFCFE9DA),
    onSecondaryContainer = Color(0xFF092017),
    tertiary = Color(0xFFB33A2E),
    onTertiary = Color(0xFFFFFFFF),
    background = Color(0xFFF7FAF7),
    onBackground = Color(0xFF191C1A),
    surface = Color(0xFFF7FAF7),
    onSurface = Color(0xFF191C1A),
    surfaceVariant = Color(0xFFDCE5DF),
    onSurfaceVariant = Color(0xFF404944),
  )

private val EmeraldDarkColors =
  darkColorScheme(
    primary = Color(0xFF8CD6B6),
    onPrimary = Color(0xFF003829),
    primaryContainer = Color(0xFF00513D),
    onPrimaryContainer = Color(0xFFA8F2D1),
    secondary = Color(0xFFB3CCBF),
    onSecondary = Color(0xFF1E352B),
    secondaryContainer = Color(0xFF344B41),
    onSecondaryContainer = Color(0xFFCFE9DA),
    tertiary = Color(0xFFFFB4AA),
    onTertiary = Color(0xFF690005),
    background = Color(0xFF111412),
    onBackground = Color(0xFFE1E3DF),
    surface = Color(0xFF111412),
    onSurface = Color(0xFFE1E3DF),
    surfaceVariant = Color(0xFF404944),
    onSurfaceVariant = Color(0xFFBFC9C3),
  )

val LocalIsDarkTheme = staticCompositionLocalOf { false }

enum class ThemeMode {
  LIGHT,
  DARK,
  SYSTEM,
}

enum class DieFinish {
  GLOSSY,
  MATTE,
}

@Composable
fun ThemeMode.isDarkTheme(): Boolean =
  when (this) {
    ThemeMode.LIGHT -> false
    ThemeMode.DARK -> true
    ThemeMode.SYSTEM -> isSystemInDarkTheme()
  }

@Composable
fun YahtzeeTheme(
  darkTheme: Boolean = isSystemInDarkTheme(),
  dynamicColor: Boolean = true,
  content: @Composable () -> Unit,
) {
  val context = LocalContext.current
  val colorScheme =
    when {
      dynamicColor ->
        if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
      darkTheme -> EmeraldDarkColors
      else -> EmeraldLightColors
    }

  CompositionLocalProvider(LocalIsDarkTheme provides darkTheme) {
    MaterialTheme(
      colorScheme = colorScheme,
      content = content,
    )
  }
}
