package com.cooler.overclock.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.darkColorScheme
import top.yukonga.miuix.kmp.theme.lightColorScheme

/**
 * Color tokens for the liquid-glass layer. Text/icons on glass use [onGlass]
 * while the ambient background supplies the glow palette.
 */
data class GlassPalette(
    val dark: Boolean,
    val onGlass: Color,
    val onGlassSecondary: Color,
    val glassTintTop: Color,
    val glassTintBottom: Color,
    val frostFallbackTop: Color,
    val frostFallbackBottom: Color,
    val accent: Color,
    val accentSecondary: Color,
    val subtleFill: Color,
    val subtleBorder: Color,
    val danger: Color,
    val warning: Color,
    val success: Color,
)

val LightGlassPalette = GlassPalette(
    dark = false,
    onGlass = Color(0xFF0A1A33),
    onGlassSecondary = Color(0xB30A1A33),
    glassTintTop = Color(0x66FFFFFF),
    glassTintBottom = Color(0x26FFFFFF),
    frostFallbackTop = Color(0xD9F4FBFF),
    frostFallbackBottom = Color(0xB8E3F3FF),
    accent = Color(0xFF1E7BFF),
    accentSecondary = Color(0xFF00B8D4),
    // Clean translucent snow-white ice crystal fill (same family as the
    // top-bar icon buttons) instead of a murky navy-tinted grey.
    subtleFill = Color(0x99FFFFFF),
    subtleBorder = Color(0xCCFFFFFF),
    danger = Color(0xFFE23D2E),
    warning = Color(0xFFF08A1C),
    success = Color(0xFF12A66A),
)

val DarkGlassPalette = GlassPalette(
    dark = true,
    onGlass = Color(0xFFF2F8FF),
    onGlassSecondary = Color(0xB8DCEBFF),
    glassTintTop = Color(0x2EFFFFFF),
    glassTintBottom = Color(0x0FFFFFFF),
    frostFallbackTop = Color(0xE0121E36),
    frostFallbackBottom = Color(0xC40A1428),
    accent = Color(0xFF5AB0FF),
    accentSecondary = Color(0xFF6CE5FF),
    subtleFill = Color(0x14FFFFFF),
    subtleBorder = Color(0x24FFFFFF),
    danger = Color(0xFFFF6B5A),
    warning = Color(0xFFFFB454),
    success = Color(0xFF4AE3A8),
)

val LocalGlassPalette = staticCompositionLocalOf { LightGlassPalette }

@Composable
fun glassPalette(): GlassPalette = LocalGlassPalette.current

@Composable
fun B9xTheme(dark: Boolean, content: @Composable () -> Unit) {
    val palette = if (dark) DarkGlassPalette else LightGlassPalette
    val colors = if (dark) {
        darkColorScheme(
            primary = Color(0xFF4FA6FF),
            onPrimary = Color.White,
            primaryVariant = Color(0xFF1B3B6B),
            onPrimaryVariant = Color(0xFFB9DBFF),
            background = Color(0xFF070D1A),
            surface = Color(0xFF0B1528),
            onBackground = Color(0xFFF2F8FF),
            onSurface = Color(0xFFF2F8FF),
            onSurfaceSecondary = Color(0xFFB8CCE6),
        )
    } else {
        lightColorScheme(
            primary = Color(0xFF1E7BFF),
            onPrimary = Color.White,
            primaryVariant = Color(0xFFD6E9FF),
            onPrimaryVariant = Color(0xFF0A3E8C),
            background = Color(0xFFEAF6FF),
            surface = Color(0xFFF7FBFF),
            onBackground = Color(0xFF0A1A33),
            onSurface = Color(0xFF0A1A33),
            onSurfaceSecondary = Color(0xFF3D567A),
        )
    }
    MiuixTheme(colors = colors) {
        CompositionLocalProvider(LocalGlassPalette provides palette) {
            content()
        }
    }
}
