package com.zpyin.tools.sdk

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// One fixed brand palette (no wallpaper colours) so Tools looks the same on every device:
// cool neutral greys, a single indigo accent, cyan and amber from the logo as supporting tones.
// Cards use surfaceContainerLow: one step above the background in light mode, black in dark mode.

private val Light = lightColorScheme(
    primary = Color(0xFF4F46E5), onPrimary = Color.White,
    primaryContainer = Color(0xFFE6E6FD), onPrimaryContainer = Color(0xFF1E1A6E),
    secondary = Color(0xFF0E7490), onSecondary = Color.White,
    secondaryContainer = Color(0xFFE0F2F7), onSecondaryContainer = Color(0xFF083344),
    tertiary = Color(0xFFB45309), onTertiary = Color.White,
    tertiaryContainer = Color(0xFFFEF3C7), onTertiaryContainer = Color(0xFF451A03),
    background = Color(0xFFF3F4F7), onBackground = Color(0xFF0B0D12),
    surface = Color(0xFFF3F4F7), onSurface = Color(0xFF0B0D12),
    surfaceVariant = Color(0xFFE6E8ED), onSurfaceVariant = Color(0xFF5B616E),
    surfaceTint = Color(0xFF4F46E5),
    outline = Color(0xFFB9BEC9), outlineVariant = Color(0xFFE2E5EB),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color.White,
    surfaceContainer = Color(0xFFF7F8FA), surfaceContainerHigh = Color(0xFFFFFFFF),
    surfaceContainerHighest = Color(0xFFE9EBF0),
    surfaceBright = Color.White, surfaceDim = Color(0xFFE3E5EA),
    inverseSurface = Color(0xFF1A1D24), inverseOnSurface = Color(0xFFF1F2F5),
    inversePrimary = Color(0xFFA5A8FF),
)

private val Dark = darkColorScheme(
    primary = Color(0xFFA5A8FF), onPrimary = Color(0xFF16135C),
    primaryContainer = Color(0xFF2E2A8A), onPrimaryContainer = Color(0xFFE4E3FF),
    secondary = Color(0xFF67D4EA), onSecondary = Color(0xFF00323D),
    secondaryContainer = Color(0xFF124A57), onSecondaryContainer = Color(0xFFCFF4FC),
    tertiary = Color(0xFFFCD34D), onTertiary = Color(0xFF3D2500),
    tertiaryContainer = Color(0xFF5C3B06), onTertiaryContainer = Color(0xFFFEF3C7),
    // OLED: everything at rest is pure black (pixels off); cards are separated by their outline,
    // only menus, dialogs and snackbars are lifted.
    background = Color.Black, onBackground = Color(0xFFECEEF3),
    surface = Color.Black, onSurface = Color(0xFFECEEF3),
    surfaceVariant = Color(0xFF1C1C1E), onSurfaceVariant = Color(0xFF9A9A9E),
    surfaceTint = Color(0xFFA5A8FF),
    outline = Color(0xFF3A3A3C), outlineVariant = Color(0xFF222224),
    surfaceContainerLowest = Color.Black, surfaceContainerLow = Color.Black,
    surfaceContainer = Color(0xFF141416), surfaceContainerHigh = Color(0xFF1A1A1C),
    surfaceContainerHighest = Color(0xFF222224),
    surfaceBright = Color(0xFF2A2A2C), surfaceDim = Color.Black,
    inverseSurface = Color(0xFFECEEF3), inverseOnSurface = Color(0xFF141416),
    inversePrimary = Color(0xFF4F46E5),
)

private val Type = Typography().run {
    copy(
        displaySmall = displaySmall.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.5).sp),
        headlineLarge = headlineLarge.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.5).sp),
        headlineMedium = headlineMedium.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.25).sp),
        headlineSmall = headlineSmall.copy(fontWeight = FontWeight.SemiBold),
        titleLarge = titleLarge.copy(fontWeight = FontWeight.SemiBold),
        titleMedium = titleMedium.copy(fontWeight = FontWeight.SemiBold),
        labelLarge = labelLarge.copy(fontWeight = FontWeight.SemiBold),
    )
}

private val Shape = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(32.dp),
)

/** Theme shared by the host and every plugin. Follows system light/dark mode. */
@Composable
fun ToolsTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) Dark else Light,
        typography = Type,
        shapes = Shape,
        content = content,
    )
}
