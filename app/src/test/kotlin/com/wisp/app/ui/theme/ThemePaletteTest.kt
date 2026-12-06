package com.wisp.app.ui.theme

import com.wisp.app.repo.InterfacePreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemePaletteTest {

    @Test
    fun `resolveThemeDarkPolarity respects SYSTEM, OLED_BLACK, EMBER_DARK, and EMBER_LIGHT`() {
        assertTrue(resolveThemeDarkPolarity(InterfacePreferences.ThemeMode.SYSTEM, systemDark = true))
        assertFalse(resolveThemeDarkPolarity(InterfacePreferences.ThemeMode.SYSTEM, systemDark = false))
        assertTrue(resolveThemeDarkPolarity(InterfacePreferences.ThemeMode.OLED_BLACK, systemDark = false))
        assertTrue(resolveThemeDarkPolarity(InterfacePreferences.ThemeMode.EMBER_DARK, systemDark = false))
        assertFalse(resolveThemeDarkPolarity(InterfacePreferences.ThemeMode.EMBER_LIGHT, systemDark = true))
    }

    @Test
    fun `scaledTypography adjusts font sizes for Compact, Default, and Large`() {
        val compact = scaledTypography(InterfacePreferences.TextSizeOption.COMPACT.scale)
        val def = scaledTypography(InterfacePreferences.TextSizeOption.DEFAULT.scale)
        val large = scaledTypography(InterfacePreferences.TextSizeOption.LARGE.scale)

        assertTrue(compact.bodyLarge.fontSize < def.bodyLarge.fontSize)
        assertTrue(large.bodyLarge.fontSize > def.bodyLarge.fontSize)
        assertEquals(6, InterfacePreferences.AccentOption.entries.size)
    }
}
