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
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.key
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isUnspecified
import com.voxa.sip.data.model.ThemeMode

enum class GlassMode { None, Obsidian, Quartz }
val LocalGlassMode = staticCompositionLocalOf { GlassMode.None }
val LocalGlassAlpha = staticCompositionLocalOf { 0.65f }

// ── Voxa "Soft Dial" palette (4.5) — one forest accent on warm paper ────────
// Role names below are kept for existing call sites; the hues now come from
// VoxaSignal, so a screen never needs a literal colour of its own.
// Status colours are resolved against the surface they sit on: the hue that
// reaches 4.5:1 on warm paper is unreadable on the night surfaces, so each
// status has a light and a dark value in VoxaSignal.
@Composable
@ReadOnlyComposable
private fun onLightSurface(): Boolean = MaterialTheme.colorScheme.surface.luminance() > 0.5f

val VoxaEmerald: Color               // Encrypted / Connected
    @Composable @ReadOnlyComposable get() = if (onLightSurface()) VoxaSignal.emerald else VoxaSignal.emeraldDark
val VoxaTeal: Color                  // Media-only encryption
    @Composable @ReadOnlyComposable get() = if (onLightSurface()) VoxaSignal.teal else VoxaSignal.tealDark
val VoxaBlue          = VoxaSignal.jade   // Primary action (legacy name)
val VoxaBlueDark      = VoxaSignal.jadeDark
val VoxaAmber: Color                 // Hold / Unencrypted warning
    @Composable @ReadOnlyComposable get() = if (onLightSurface()) VoxaSignal.amber else VoxaSignal.amberDark
val VoxaCoral: Color                 // End / failure used as a foreground tint
    @Composable @ReadOnlyComposable get() = if (onLightSurface()) VoxaSignal.coral else VoxaSignal.coralDark
val EndRed            = VoxaSignal.coral  // Hangup fill (always carries white text)
val ForestGreen: Color               // Answer / live, alias of VoxaEmerald
    @Composable @ReadOnlyComposable get() = VoxaEmerald
val SageBackground    = VoxaSignal.paper
val MintSurface       = VoxaSignal.paperSurface
val DarkForest        = VoxaSignal.jadeContainerDark
val GrayText          = VoxaSignal.inkMuted
val OutlineGreen      = VoxaSignal.hairline
val OnSageText        = VoxaSignal.ink

private val LightColors = lightColorScheme(
    primary            = VoxaSignal.jade,
    onPrimary          = Color.White,
    primaryContainer   = VoxaSignal.jadeContainer,
    onPrimaryContainer = VoxaSignal.onJadeContainer,
    secondary          = VoxaSignal.emerald,
    onSecondary        = Color.White,
    secondaryContainer = VoxaSignal.jadeContainer,
    onSecondaryContainer = VoxaSignal.onJadeContainer,
    background         = VoxaSignal.paper,
    onBackground       = VoxaSignal.ink,
    surface            = VoxaSignal.paperSurface,
    onSurface          = VoxaSignal.ink,
    surfaceVariant     = VoxaSignal.paperMid,
    onSurfaceVariant   = VoxaSignal.inkMuted,
    surfaceContainerLowest  = VoxaSignal.paperSurface,
    surfaceContainerLow     = VoxaSignal.paperLow,
    surfaceContainer        = VoxaSignal.paperMid,
    surfaceContainerHigh    = VoxaSignal.paperHigh,
    surfaceContainerHighest = VoxaSignal.paperHighest,
    outline            = VoxaSignal.hairline,
    outlineVariant     = VoxaSignal.paperHighest,
    error              = VoxaSignal.coral,
    onError            = Color.White,
)

val DarkColors = darkColorScheme(
    primary            = VoxaSignal.jadeDark,
    onPrimary          = Color(0xFF04251A),
    primaryContainer   = VoxaSignal.jadeContainerDark,
    onPrimaryContainer = VoxaSignal.onJadeContainerDark,
    secondary          = VoxaSignal.jadeDark,
    onSecondary        = Color(0xFF04251A),
    secondaryContainer = VoxaSignal.jadeContainerDark,
    onSecondaryContainer = VoxaSignal.onJadeContainerDark,
    background         = VoxaSignal.night,
    onBackground       = VoxaSignal.chalk,
    surface            = VoxaSignal.nightSurface,
    onSurface          = VoxaSignal.chalk,
    surfaceVariant     = VoxaSignal.nightMid,
    onSurfaceVariant   = VoxaSignal.chalkMuted,
    surfaceContainerLowest  = VoxaSignal.night,
    surfaceContainerLow     = VoxaSignal.nightLow,
    surfaceContainer        = VoxaSignal.nightMid,
    surfaceContainerHigh    = VoxaSignal.nightHigh,
    surfaceContainerHighest = VoxaSignal.nightHighest,
    outline            = VoxaSignal.nightHairline,
    outlineVariant     = VoxaSignal.nightHigh,
    error              = VoxaSignal.coralDark,
    onError            = Color(0xFF3B0705),
)

// Quartz: Light Glass
private val QuartzColors = lightColorScheme(
    primary            = VoxaSignal.jade,
    onPrimary          = Color.White,
    primaryContainer   = VoxaSignal.jadeContainer,
    onPrimaryContainer = VoxaSignal.onJadeContainer,
    secondary          = VoxaSignal.emerald,
    background         = Color.Transparent,
    onBackground       = VoxaSignal.ink,
    surface            = Color(0xCCFFFFFF),
    onSurface          = VoxaSignal.ink,
    surfaceVariant     = VoxaSignal.paperMid,
    onSurfaceVariant   = VoxaSignal.inkMuted,
    surfaceContainerLow     = Color(0xCCFFFFFF),
    surfaceContainer        = Color(0xD9F9F6EF),
    surfaceContainerHigh    = Color(0xE6EDE8DE),
    outline            = Color(0x33000000),
    outlineVariant     = Color(0x22000000),
    error              = EndRed,
)

// Obsidian: Dark Glass
private val ObsidianColors = darkColorScheme(
    primary            = VoxaSignal.jadeDark,
    onPrimary          = VoxaSignal.onJadeContainer,
    primaryContainer   = VoxaSignal.jadeContainerDark,
    onPrimaryContainer = VoxaSignal.onJadeContainerDark,
    secondary          = VoxaSignal.emeraldDark,
    background         = Color.Transparent,
    onBackground       = VoxaSignal.chalk,
    surface            = Color(0xCC1C1A16),
    onSurface          = VoxaSignal.chalk,
    surfaceVariant     = VoxaSignal.nightMid,
    onSurfaceVariant   = VoxaSignal.chalkMuted,
    surfaceContainerLow     = Color(0xCC1C1A16),
    surfaceContainer        = Color(0xD924221C),
    surfaceContainerHigh    = Color(0xE62C2922),
    outline            = Color(0x33FFFFFF),
    outlineVariant     = Color(0x22FFFFFF),
    error              = VoxaSignal.coralDark,
    onError            = Color(0xFF3B0705),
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
            0f to VoxaSignal.night, 0.5f to VoxaSignal.nightSurface, 1f to VoxaSignal.night
        )
    } else {
        Brush.linearGradient(
            0f to VoxaSignal.paper, 0.5f to VoxaSignal.paperMid, 1f to VoxaSignal.paper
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
        LocalGlassAlpha provides 0.72f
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
