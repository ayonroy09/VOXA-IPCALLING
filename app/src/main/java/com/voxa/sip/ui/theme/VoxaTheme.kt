package com.voxa.sip.ui.theme

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isUnspecified
import com.voxa.sip.data.model.ThemeMode

enum class GlassMode { None, Obsidian, Quartz }
val LocalGlassMode = staticCompositionLocalOf { GlassMode.None }
val LocalGlassAlpha = staticCompositionLocalOf { 0.65f }

// ── Voxa Palette (Material 3 Expressive — Google Dialer blue) ───────────────
val VoxaEmerald       = Color(0xFF10B981) // Encrypted / Connected
val VoxaBlue          = Color(0xFF0B57D0) // Primary action (Google blue)
val VoxaBlueDark      = Color(0xFFA8C7FA) // Primary action (dark theme)
val VoxaTeal          = VoxaBlue          // Legacy alias — do not use in new code
val VoxaAmber         = Color(0xFFF59E0B) // Hold / Unencrypted warning
val EndRed            = Color(0xFFEF4444) // Hangup / Error
val ForestGreen       = VoxaEmerald       // Alias for existing components
val SageBackground    = Color(0xFFF7F9FD)
val MintSurface       = Color(0xFFFFFFFF)
val DarkForest        = Color(0xFF064E3B)
val GrayText          = Color(0xFF5A6B7B)
val OutlineGreen      = Color(0xFFCBD5E1)
val OnSageText        = Color(0xFF0F172A)

private val LightColors = lightColorScheme(
    primary            = VoxaBlue,
    onPrimary          = Color.White,
    primaryContainer   = Color(0xFFD3E3FD),
    onPrimaryContainer = Color(0xFF041E49),
    secondary          = VoxaEmerald,
    onSecondary        = Color.White,
    secondaryContainer = Color(0xFFD1FAE5),
    onSecondaryContainer = Color(0xFF064E3B),
    background         = SageBackground,
    onBackground       = OnSageText,
    surface            = MintSurface,
    onSurface          = OnSageText,
    surfaceVariant     = Color(0xFFE8EEF5),
    onSurfaceVariant   = GrayText,
    surfaceContainerLowest  = Color(0xFFFFFFFF),
    surfaceContainerLow     = Color(0xFFF8FAFC),
    surfaceContainer        = Color(0xFFF1F5F9),
    surfaceContainerHigh    = Color(0xFFE8EEF5),
    surfaceContainerHighest = Color(0xFFE2E8F0),
    outline            = OutlineGreen,
    outlineVariant     = Color(0xFFCBD5E1),
    error              = EndRed,
    onError            = Color.White,
)

val DarkColors = darkColorScheme(
    primary            = VoxaBlueDark,
    onPrimary          = Color(0xFF062E6F),
    primaryContainer   = Color(0xFF0842A0),
    onPrimaryContainer = Color(0xFFD3E3FD),
    secondary          = VoxaEmerald,
    onSecondary        = Color(0xFF00291B),
    secondaryContainer = Color(0xFF0A3A2B),
    onSecondaryContainer = Color(0xFFA7F3D0),
    background         = Color(0xFF090C10),
    onBackground       = Color(0xFFF3F6FA),
    surface            = Color(0xFF11161D),
    onSurface          = Color(0xFFF3F6FA),
    surfaceVariant     = Color(0xFF18202B),
    onSurfaceVariant   = Color(0xFF94A3B8),
    surfaceContainerLowest  = Color(0xFF090C10),
    surfaceContainerLow     = Color(0xFF0F141B),
    surfaceContainer        = Color(0xFF141B24),
    surfaceContainerHigh    = Color(0xFF1A2330),
    surfaceContainerHighest = Color(0xFF222D3D),
    outline            = Color(0xFF2B3A4D),
    outlineVariant     = Color(0xFF1F2B3A),
    error              = EndRed,
    onError            = Color.White,
)

// Quartz: Light Glass
private val QuartzColors = lightColorScheme(
    primary            = VoxaBlue,
    onPrimary          = Color.White,
    primaryContainer   = Color(0xFFD3E3FD),
    onPrimaryContainer = Color(0xFF041E49),
    secondary          = VoxaEmerald,
    background         = Color.Transparent,
    onBackground       = Color.Black,
    surface            = Color(0xCCFFFFFF),
    onSurface          = Color.Black,
    surfaceVariant     = Color(0xFFE5EAF0),
    onSurfaceVariant   = Color(0xFF3C4652),
    surfaceContainerLow     = Color(0xCCFFFFFF),
    surfaceContainer        = Color(0xD9F4F7FA),
    surfaceContainerHigh    = Color(0xE6E8EEF5),
    outline            = Color(0x33000000),
    outlineVariant     = Color(0x22000000),
    error              = EndRed,
)

// Obsidian: Dark Glass
private val ObsidianColors = darkColorScheme(
    primary            = VoxaBlueDark,
    onPrimary          = Color(0xFF062E6F),
    primaryContainer   = Color(0xFF0842A0),
    onPrimaryContainer = Color(0xFFD3E3FD),
    secondary          = VoxaEmerald,
    background         = Color.Transparent,
    onBackground       = Color.White,
    surface            = Color(0xCC11161D),
    onSurface          = Color.White,
    surfaceVariant     = Color(0xFF1D2632),
    onSurfaceVariant   = Color(0xFFCBD5E1),
    surfaceContainerLow     = Color(0xCC11161D),
    surfaceContainer        = Color(0xD9161E29),
    surfaceContainerHigh    = Color(0xE61E293B),
    outline            = Color(0x33FFFFFF),
    outlineVariant     = Color(0x22FFFFFF),
    error              = EndRed,
)

data class ThemeSchemePreview(
    val label: String,
    val background: Color,
    val surface: Color,
    val primary: Color,
    val onSurface: Color,
    val onPrimary: Color,
    val secondary: Color,
    val accent: Color
)

fun themePreviewForMode(mode: ThemeMode): ThemeSchemePreview = when (mode) {
    ThemeMode.System -> ThemeSchemePreview(
        label = "System",
        background = DarkColors.background,
        surface = DarkColors.surface,
        primary = DarkColors.primary,
        onSurface = DarkColors.onSurface,
        onPrimary = DarkColors.onPrimary,
        secondary = DarkColors.primaryContainer,
        accent = DarkColors.surfaceVariant
    )
    ThemeMode.Light -> ThemeSchemePreview(
        label = "Light",
        background = LightColors.background,
        surface = LightColors.surface,
        primary = LightColors.primary,
        onSurface = LightColors.onSurface,
        onPrimary = LightColors.onPrimary,
        secondary = LightColors.primaryContainer,
        accent = LightColors.surfaceVariant
    )
    ThemeMode.Dark -> ThemeSchemePreview(
        label = "Dark",
        background = DarkColors.background,
        surface = DarkColors.surface,
        primary = DarkColors.primary,
        onSurface = DarkColors.onSurface,
        onPrimary = DarkColors.onPrimary,
        secondary = DarkColors.primaryContainer,
        accent = DarkColors.surfaceVariant
    )
    ThemeMode.Dynamic -> ThemeSchemePreview(
        label = "Dynamic",
        background = Color(0xFFDCE8F8),
        surface = Color(0xFFEEF4FF),
        primary = Color(0xFF3366CC),
        onSurface = Color(0xFF1A2240),
        onPrimary = Color.White,
        secondary = Color(0xFFB8D4F0),
        accent = Color(0xFFC8D8F0)
    )
    ThemeMode.Obsidian -> ThemeSchemePreview(
        label = "Obsidian",
        background = Color(0xFF070B10),
        surface = Color(0xFF11161D),
        primary = ObsidianColors.primary,
        onSurface = Color.White,
        onPrimary = Color(0xFF002028),
        secondary = Color(0xFF0E3A47),
        accent = Color(0xFF1D2632)
    )
    ThemeMode.Quartz -> ThemeSchemePreview(
        label = "Quartz",
        background = Color(0xFFF2F5F9),
        surface = Color(0xFFFFFFFF),
        primary = QuartzColors.primary,
        onSurface = Color.Black,
        onPrimary = Color.White,
        secondary = Color(0xFFCFFAFE),
        accent = Color(0xFFE5EAF0)
    )
}

@Composable
fun GlassBackground(mode: GlassMode) {
    if (mode == GlassMode.None) return
    val obsidian = mode == GlassMode.Obsidian

    val baseBrush = if (obsidian) {
        Brush.linearGradient(
            0f to Color(0xFF070B10), 0.5f to Color(0xFF0B131B), 1f to Color(0xFF070B10)
        )
    } else {
        Brush.linearGradient(
            0f to Color(0xFFF2F5F9), 0.5f to Color(0xFFE5ECF4), 1f to Color(0xFFF2F5F9)
        )
    }
    Box(modifier = Modifier.fillMaxSize().background(baseBrush))

    Box(modifier = Modifier.fillMaxSize().background(
        Brush.radialGradient(
            colors = if (obsidian) listOf(VoxaTeal.copy(alpha = 0.12f), Color.Transparent)
            else listOf(VoxaTeal.copy(alpha = 0.1f), Color.Transparent),
            center = androidx.compose.ui.geometry.Offset(0f, 0f), radius = 1000f
        )
    ))

    Box(modifier = Modifier.fillMaxSize().background(
        Brush.radialGradient(
            colors = if (obsidian) listOf(VoxaEmerald.copy(alpha = 0.10f), Color.Transparent)
            else listOf(VoxaEmerald.copy(alpha = 0.08f), Color.Transparent),
            center = androidx.compose.ui.geometry.Offset(1000f, 2000f), radius = 1200f
        )
    ))
}

@Composable
fun Modifier.glass(
    shape: androidx.compose.ui.graphics.Shape = RoundedCornerShape(16.dp),
    borderWidth: androidx.compose.ui.unit.Dp = 1.dp,
    alpha: Float = LocalGlassAlpha.current
): Modifier {
    val mode = LocalGlassMode.current
    if (mode == GlassMode.None) return this

    val borderColor = if (mode == GlassMode.Quartz) Color.Black.copy(alpha = 0.18f) else Color.White.copy(alpha = 0.22f)
    val bgColor = if (mode == GlassMode.Quartz) Color.White.copy(alpha = alpha) else Color(0xFF11161D).copy(alpha = alpha)

    return this
        .clip(shape)
        .background(bgColor)
        .border(borderWidth, borderColor, shape)
}

@Composable
fun VoxaTheme(
    themeMode: ThemeMode = ThemeMode.Dark,
    fontMultiplier: Float = 1.0f,
    content: @Composable () -> Unit
) {
    val systemDark = isSystemInDarkTheme()
    val context = androidx.compose.ui.platform.LocalContext.current
    val clampedFont = fontMultiplier.coerceAtMost(1.25f)

    val glassMode = when (themeMode) {
        ThemeMode.Obsidian -> GlassMode.Obsidian
        ThemeMode.Quartz -> GlassMode.Quartz
        else -> GlassMode.None
    }

    val colorScheme = when (themeMode) {
        ThemeMode.Obsidian -> ObsidianColors
        ThemeMode.Quartz -> QuartzColors
        ThemeMode.Dark -> DarkColors
        ThemeMode.Light -> LightColors
        ThemeMode.Dynamic -> {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                if (systemDark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            } else {
                if (systemDark) DarkColors else LightColors
            }
        }
        ThemeMode.System -> {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                if (systemDark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            } else {
                if (systemDark) DarkColors else LightColors
            }
        }
    }

    val scaledTypography = scaleTypography(VoxaTypography, clampedFont)

    CompositionLocalProvider(
        LocalGlassMode provides glassMode,
        LocalGlassAlpha provides if (glassMode == GlassMode.Quartz) 0.72f else 0.72f
    ) {
        key(themeMode, clampedFont) {
            MaterialTheme(
                colorScheme = colorScheme,
                typography = scaledTypography,
                shapes = VoxaShapes
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    GlassBackground(mode = glassMode)
                    content()
                }
            }
        }
    }
}

private fun scaleTextStyle(style: TextStyle, multiplier: Float): TextStyle {
    if (multiplier == 1.0f) return style
    val scaledSize: TextUnit = if (style.fontSize.isUnspecified) style.fontSize else style.fontSize * multiplier
    val scaledLine: TextUnit = if (style.lineHeight.isUnspecified) style.lineHeight else style.lineHeight * multiplier
    return style.copy(fontSize = scaledSize, lineHeight = scaledLine)
}

private fun scaleTypography(base: Typography, multiplier: Float): Typography {
    if (multiplier == 1.0f) return base
    return Typography(
        displayLarge   = scaleTextStyle(base.displayLarge, multiplier),
        displayMedium  = scaleTextStyle(base.displayMedium, multiplier),
        displaySmall   = scaleTextStyle(base.displaySmall, multiplier),
        headlineLarge  = scaleTextStyle(base.headlineLarge, multiplier),
        headlineMedium = scaleTextStyle(base.headlineMedium, multiplier),
        headlineSmall  = scaleTextStyle(base.headlineSmall, multiplier),
        titleLarge     = scaleTextStyle(base.titleLarge, multiplier),
        titleMedium    = scaleTextStyle(base.titleMedium, multiplier),
        titleSmall     = scaleTextStyle(base.titleSmall, multiplier),
        bodyLarge      = scaleTextStyle(base.bodyLarge, multiplier),
        bodyMedium     = scaleTextStyle(base.bodyMedium, multiplier),
        bodySmall      = scaleTextStyle(base.bodySmall, multiplier),
        labelLarge     = scaleTextStyle(base.labelLarge, multiplier),
        labelMedium    = scaleTextStyle(base.labelMedium, multiplier),
        labelSmall     = scaleTextStyle(base.labelSmall, multiplier),
    )
}
