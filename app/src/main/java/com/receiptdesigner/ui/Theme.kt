package com.receiptdesigner.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val Light = lightColorScheme(
    primary = Color(0xFF0F766E), onPrimary = Color.White,
    primaryContainer = Color(0xFFCCEFEA), onPrimaryContainer = Color(0xFF08403B),
    secondary = Color(0xFF47605D), onSecondary = Color.White,
    secondaryContainer = Color(0xFFDCE9E7), onSecondaryContainer = Color(0xFF1C3532),
    tertiary = Color(0xFFB4430A), onTertiary = Color.White,
    tertiaryContainer = Color(0xFFFFE2D3), onTertiaryContainer = Color(0xFF5A2104),
    background = Color(0xFFF7F9F9), onBackground = Color(0xFF16201F),
    surface = Color(0xFFF7F9F9), onSurface = Color(0xFF16201F),
    surfaceVariant = Color(0xFFE3EAE9), onSurfaceVariant = Color(0xFF43514F),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFF1F5F4),
    surfaceContainer = Color(0xFFEBF0EF), surfaceContainerHigh = Color(0xFFE5EBEA),
    surfaceContainerHighest = Color(0xFFDFE6E5),
    outline = Color(0xFF6D7C7A), outlineVariant = Color(0xFFC3CDCB),
    error = Color(0xFFB3261E), onError = Color.White,
    errorContainer = Color(0xFFF9DEDC), onErrorContainer = Color(0xFF5F1412),
)

private val Dark = darkColorScheme(
    primary = Color(0xFF5FD4C7), onPrimary = Color(0xFF003732),
    primaryContainer = Color(0xFF0B524B), onPrimaryContainer = Color(0xFFCCEFEA),
    secondary = Color(0xFFB1CCC8), onSecondary = Color(0xFF1C3532),
    secondaryContainer = Color(0xFF334B48), onSecondaryContainer = Color(0xFFDCE9E7),
    tertiary = Color(0xFFFFB690), onTertiary = Color(0xFF5A2104),
    tertiaryContainer = Color(0xFF7D300A), onTertiaryContainer = Color(0xFFFFE2D3),
    background = Color(0xFF101514), onBackground = Color(0xFFDFE5E3),
    surface = Color(0xFF101514), onSurface = Color(0xFFDFE5E3),
    surfaceVariant = Color(0xFF3B4846), onSurfaceVariant = Color(0xFFBCC8C6),
    surfaceContainerLowest = Color(0xFF0B0F0F), surfaceContainerLow = Color(0xFF181D1C),
    surfaceContainer = Color(0xFF1C2221), surfaceContainerHigh = Color(0xFF262C2B),
    surfaceContainerHighest = Color(0xFF313736),
    outline = Color(0xFF879391), outlineVariant = Color(0xFF3B4846),
)

@Composable
fun AppTheme(content: @Composable () -> Unit) =
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Dark else Light, content = content)
