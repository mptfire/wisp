package com.wisp.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SwitchColors
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.core.graphics.ColorUtils
import com.wisp.app.repo.InterfacePreferences

/** True when the active Material 3 color scheme has a light background (e.g. Ember Light). */
val ColorScheme.isLight: Boolean
    get() = background.luminance() > 0.5f

val LocalWispColors = androidx.compose.runtime.staticCompositionLocalOf {
    WispColors(
        backgroundColor = Color.Unspecified,
        zapColor = Color.Unspecified,
        repostColor = Color.Unspecified,
        bookmarkColor = Color.Unspecified,
        paidColor = Color.Unspecified
    )
}

data class WispColors(
    val backgroundColor: Color,
    val zapColor: Color,
    val repostColor: Color,
    val bookmarkColor: Color,
    val paidColor: Color
)

object WispThemeColors {
    val backgroundColor: Color @Composable get() = LocalWispColors.current.backgroundColor
    val zapColor: Color @Composable get() = LocalWispColors.current.zapColor
    val repostColor: Color @Composable get() = LocalWispColors.current.repostColor
    val bookmarkColor: Color @Composable get() = LocalWispColors.current.bookmarkColor
    val paidColor: Color @Composable get() = LocalWispColors.current.paidColor
}

@Composable
fun wispSwitchColors(): SwitchColors = SwitchDefaults.colors(
    uncheckedThumbColor = MaterialTheme.colorScheme.onSurfaceVariant,
    uncheckedTrackColor = MaterialTheme.colorScheme.surfaceVariant,
    uncheckedBorderColor = MaterialTheme.colorScheme.outline
)

internal fun scaledTypography(scale: Float): Typography {
    val s = scale.coerceIn(0.85f, 1.25f)
    return Typography(
        titleLarge = TextStyle(fontSize = (20f * s).sp, fontWeight = FontWeight.Bold),
        titleMedium = TextStyle(fontSize = (16f * s).sp, fontWeight = FontWeight.SemiBold),
        bodyLarge = TextStyle(fontSize = (15f * s).sp, lineHeight = (22f * s).sp),
        bodyMedium = TextStyle(fontSize = (14f * s).sp),
        bodySmall = TextStyle(fontSize = (12f * s).sp),
        labelSmall = TextStyle(fontSize = (11f * s).sp)
    )
}

private fun lightenColor(color: Color, fraction: Float = 0.3f): Color {
    val hsl = FloatArray(3)
    ColorUtils.colorToHSL(color.toArgb(), hsl)
    hsl[1] = (hsl[1] * 0.7f).coerceIn(0f, 1f)
    hsl[2] = (hsl[2] + (1f - hsl[2]) * fraction).coerceIn(0f, 1f)
    return Color(ColorUtils.HSLToColor(hsl))
}

private fun darkenColor(color: Color, fraction: Float = 0.6f): Color {
    val hsl = FloatArray(3)
    ColorUtils.colorToHSL(color.toArgb(), hsl)
    hsl[2] = (hsl[2] * (1f - fraction)).coerceIn(0f, 1f)
    return Color(ColorUtils.HSLToColor(hsl))
}

internal fun resolveThemeDarkPolarity(
    themeMode: InterfacePreferences.ThemeMode,
    systemDark: Boolean
): Boolean = when (themeMode) {
    InterfacePreferences.ThemeMode.SYSTEM -> systemDark
    InterfacePreferences.ThemeMode.EMBER_DARK, InterfacePreferences.ThemeMode.OLED_BLACK -> true
    InterfacePreferences.ThemeMode.EMBER_LIGHT -> false
}

@Composable
fun WispTheme(
    isDarkTheme: Boolean = true,
    isLargeText: Boolean = false,
    themeMode: InterfacePreferences.ThemeMode = if (isDarkTheme) {
        InterfacePreferences.ThemeMode.EMBER_DARK
    } else {
        InterfacePreferences.ThemeMode.EMBER_LIGHT
    },
    accentOption: InterfacePreferences.AccentOption = InterfacePreferences.AccentOption.BITCOIN_ORANGE,
    textSizeOption: InterfacePreferences.TextSizeOption = if (isLargeText) {
        InterfacePreferences.TextSizeOption.LARGE
    } else {
        InterfacePreferences.TextSizeOption.DEFAULT
    },
    content: @Composable () -> Unit
) {
    val systemDark = isSystemInDarkTheme()
    val effectiveDark = resolveThemeDarkPolarity(themeMode, systemDark)
    val accentColor = remember(accentOption, effectiveDark) {
        Color(if (effectiveDark) accentOption.darkHex else accentOption.lightHex)
    }
    val secondary = remember(accentColor) { lightenColor(accentColor) }
    val primaryContainerDark = remember(accentColor) { darkenColor(accentColor, 0.6f) }
    val primaryContainerLight = remember(accentColor) { lightenColor(accentColor, 0.7f) }
    val isOledBlack = effectiveDark && themeMode == InterfacePreferences.ThemeMode.OLED_BLACK

    // iOS systemRed (#FF3B30) for destructive / error UI. Material 3's
    // default `error` renders pinkish in dark mode (`#F2B8B5`) and a
    // muted brick red in light mode (`#B3261E`); both read "off" next
    // to the iOS counterpart. Setting `error` explicitly propagates to
    // every `MaterialTheme.colorScheme.error` consumer (logout, alerts,
    // destructive labels).
    val iosRed = Color(0xFFFF3B30)
    val colorScheme = if (effectiveDark) {
        val bg = if (isOledBlack) Color(0xFF000000) else Color(0xFF0E0E11)
        val surf = if (isOledBlack) Color(0xFF0D0D10) else Color(0xFF1A1A20)
        val surfVar = if (isOledBlack) Color(0xFF18181D) else Color(0xFF26262E)
        darkColorScheme(
            primary = accentColor,
            onPrimary = Color.White,
            primaryContainer = primaryContainerDark,
            onPrimaryContainer = lightenColor(accentColor, 0.5f),
            secondary = secondary,
            background = bg,
            surface = surf,
            surfaceVariant = surfVar,
            onBackground = Color(0xFFE8E6E1),
            onSurface = Color(0xFFE8E6E1),
            onSurfaceVariant = Color(0xFFA29E96),
            outline = Color(0xFF34343C),
            error = iosRed,
            onError = Color.White
        )
    } else {
        lightColorScheme(
            primary = accentColor,
            onPrimary = Color.White,
            primaryContainer = primaryContainerLight,
            onPrimaryContainer = darkenColor(accentColor, 0.45f),
            secondary = secondary,
            background = Color(0xFFFAF6F0),
            surface = Color(0xFFF3ECE1),
            surfaceVariant = Color(0xFFE9DFD0),
            onBackground = Color(0xFF1F1A17),
            onSurface = Color(0xFF1F1A17),
            onSurfaceVariant = Color(0xFF5F544B),
            outline = Color(0xFFD6C9B8),
            error = iosRed,
            onError = Color.White
        )
    }

    val wispColors = if (effectiveDark) {
        WispColors(
            backgroundColor = if (isOledBlack) Color(0xFF000000) else Color(0xFF0E0E11),
            zapColor = accentColor,
            repostColor = Color(0xFF4CAF50),
            bookmarkColor = accentColor,
            paidColor = Color(0xFFFFD54F)
        )
    } else {
        // Ensure bright yellow/orange accents maintain strong contrast on Ember Light cream surfaces.
        val lightZapColor = if (accentOption == InterfacePreferences.AccentOption.BITCOIN_ORANGE) {
            Color(0xFFC26D00)
        } else {
            darkenColor(accentColor, 0.18f)
        }
        WispColors(
            backgroundColor = Color(0xFFFAF6F0),
            zapColor = lightZapColor,
            repostColor = Color(0xFF2E7D32),
            bookmarkColor = accentColor,
            paidColor = Color(0xFFB58900)
        )
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = scaledTypography(textSizeOption.scale),
        content = {
            CompositionLocalProvider(LocalWispColors provides wispColors) {
                content()
            }
        }
    )
}
