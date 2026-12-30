package com.antigravity.control.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.sp
import com.antigravity.control.data.model.AppThemeMode

// Official Antigravity Desktop-exact Obsidian Dark & Crisp Light Palettes
object AgyColors {
    val DarkBg = Color(0xFF0D0E12)
    val DarkSurface = Color(0xFF15171D)
    val DarkSurfaceElevated = Color(0xFF1D2028)
    val DarkBorder = Color(0xFF2A2E38)
    val DarkTextPrimary = Color(0xFFD8DCE3)
    val DarkTextBright = Color(0xFFF3F5F8)
    val DarkTextSecondary = Color(0xFF959BA8)

    val LightBg = Color(0xFFF5F6F8)
    val LightSurface = Color(0xFFFFFFFF)
    val LightSurfaceElevated = Color(0xFFECEEF2)
    val LightBorder = Color(0xFFDDE1E9)
    val LightTextPrimary = Color(0xFF111318)
    val LightTextSecondary = Color(0xFF5F6673)

    val AccentBlue = Color(0xFF3B82F6)
    val LinkBlue = Color(0xFF78B0FF)
    val InlineCodeAmber = Color(0xFFE8A87C)
    val InlineCodeBgDark = Color.Transparent
    val FileBadgeBgDark = Color.Transparent
    val ConnectedGreen = Color(0xFF22C55E)
    val NeedsYouOrange = Color(0xFFF97316)
    val DangerRed = Color(0xFFEF4444)
    val DiffAddBgDark = Color(0xFF142A1E)
    val DiffDelBgDark = Color(0xFF2E1518)
    val DiffAddText = Color(0xFF4ADE80)
    val DiffDelText = Color(0xFFF87171)
}

private val DarkColors = darkColorScheme(
    primary = AgyColors.AccentBlue,
    onPrimary = Color.White,
    secondary = Color(0xFF60A5FA),
    background = AgyColors.DarkBg,
    onBackground = AgyColors.DarkTextPrimary,
    surface = AgyColors.DarkSurface,
    onSurface = AgyColors.DarkTextPrimary,
    surfaceVariant = AgyColors.DarkSurfaceElevated,
    onSurfaceVariant = AgyColors.DarkTextSecondary,
    outline = AgyColors.DarkBorder,
    error = AgyColors.DangerRed
)

private val LightColors = lightColorScheme(
    primary = Color(0xFF2563EB),
    onPrimary = Color.White,
    secondary = Color(0xFF3B82F6),
    background = AgyColors.LightBg,
    onBackground = AgyColors.LightTextPrimary,
    surface = AgyColors.LightSurface,
    onSurface = AgyColors.LightTextPrimary,
    surfaceVariant = AgyColors.LightSurfaceElevated,
    onSurfaceVariant = AgyColors.LightTextSecondary,
    outline = AgyColors.LightBorder,
    error = Color(0xFFDC2626)
)

private val AgyTypography = Typography(
    titleLarge = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 20.sp, lineHeight = 26.sp),
    titleMedium = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 16.sp, lineHeight = 22.sp),
    bodyLarge = TextStyle(fontWeight = FontWeight.Normal, fontSize = 15.sp, lineHeight = 22.sp),
    bodyMedium = TextStyle(fontWeight = FontWeight.Normal, fontSize = 14.sp, lineHeight = 20.sp),
    bodySmall = TextStyle(fontWeight = FontWeight.Normal, fontSize = 12.sp, lineHeight = 16.sp),
    labelMedium = TextStyle(fontWeight = FontWeight.Medium, fontSize = 12.sp, lineHeight = 16.sp),
    labelSmall = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 11.sp, lineHeight = 15.sp)
)

@Composable
fun AntigravityTheme(
    mode: AppThemeMode,
    fontScale: Float = 0.88f,
    content: @Composable () -> Unit
) {
    val isDark = when (mode) {
        AppThemeMode.DARK -> true
        AppThemeMode.LIGHT -> false
        AppThemeMode.SYSTEM -> isSystemInDarkTheme()
    }
    val baseDensity = LocalDensity.current
    val effectiveScale = fontScale.coerceIn(0.75f, 1.30f)
    CompositionLocalProvider(
        LocalDensity provides Density(
            density = baseDensity.density,
            fontScale = baseDensity.fontScale * effectiveScale
        )
    ) {
        MaterialTheme(
            colorScheme = if (isDark) DarkColors else LightColors,
            typography = AgyTypography,
            content = content
        )
    }
}
