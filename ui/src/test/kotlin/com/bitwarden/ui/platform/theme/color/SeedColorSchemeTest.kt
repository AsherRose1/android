package com.bitwarden.ui.platform.theme.color

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.bitwarden.ui.platform.feature.settings.appearance.model.ThemeColorSource
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SeedColorSchemeTest {

    @Test
    fun `parseHexColorOrNull accepts 6-digit and 3-digit hex with or without hash`() {
        assertEquals(0xFF14B8A6.toInt(), CustomThemeColorHelper.parseHexColorOrNull("#14B8A6"))
        assertEquals(0xFF14B8A6.toInt(), CustomThemeColorHelper.parseHexColorOrNull("14b8a6"))
        assertEquals(0xFF14B8A6.toInt(), CustomThemeColorHelper.parseHexColorOrNull("  #14B8A6  "))
        assertEquals(0xFFFF00AA.toInt(), CustomThemeColorHelper.parseHexColorOrNull("#f0a"))
        assertEquals(0xFF000000.toInt(), CustomThemeColorHelper.parseHexColorOrNull("000"))
    }

    @Test
    fun `parseHexColorOrNull rejects invalid or malformed strings safely`() {
        assertNull(CustomThemeColorHelper.parseHexColorOrNull(""))
        assertNull(CustomThemeColorHelper.parseHexColorOrNull("   "))
        assertNull(CustomThemeColorHelper.parseHexColorOrNull("#"))
        assertNull(CustomThemeColorHelper.parseHexColorOrNull("#12345"))
        assertNull(CustomThemeColorHelper.parseHexColorOrNull("#12345678"))
        assertNull(CustomThemeColorHelper.parseHexColorOrNull("#GGGGGG"))
        assertNull(CustomThemeColorHelper.parseHexColorOrNull("not-a-color"))
        assertNull(CustomThemeColorHelper.parseHexColorOrNull("+12345"))
        assertNull(CustomThemeColorHelper.parseHexColorOrNull("-12345"))
    }

    @Test
    fun `formatHexColor formats opaque ARGB as uppercase hex`() {
        assertEquals("#14B8A6", CustomThemeColorHelper.formatHexColor(0xFF14B8A6.toInt()))
        assertEquals("#000000", CustomThemeColorHelper.formatHexColor(0xFF000000.toInt()))
    }

    @Test
    fun `seedMaterialColorScheme maintains WCAG AA contrast across extreme seeds in dark and light`() {
        val extremeSeeds = listOf(
            0xFF000000.toInt(), // pure black
            0xFFFFFFFF.toInt(), // pure white
            0xFFFFFF00.toInt(), // bright yellow
            0xFF000080.toInt(), // deep navy
            0xFFFF00FF.toInt(), // neon magenta
            0xFF00FF00.toInt(), // neon green
            0xFF14B8A6.toInt(), // Steward teal
            0xFFDC2626.toInt(), // crimson
        )

        for (seed in extremeSeeds) {
            for (isDark in listOf(true, false)) {
                val scheme = CustomThemeColorHelper.seedMaterialColorScheme(
                    seedArgb = seed,
                    isDarkTheme = isDark,
                )
                val primaryOnBg = CustomThemeColorHelper.contrastRatio(
                    foregroundArgb = scheme.primary.toArgb(),
                    backgroundArgb = scheme.surfaceContainer.toArgb(),
                )
                val onPrimaryOnPrimary = CustomThemeColorHelper.contrastRatio(
                    foregroundArgb = scheme.onPrimary.toArgb(),
                    backgroundArgb = scheme.primary.toArgb(),
                )
                val textOnBg = CustomThemeColorHelper.contrastRatio(
                    foregroundArgb = scheme.onBackground.toArgb(),
                    backgroundArgb = scheme.background.toArgb(),
                )
                assertTrue(
                    primaryOnBg >= 4.5,
                    "Expected primary/surfaceContainer >= 4.5 for seed=${CustomThemeColorHelper.formatHexColor(seed)} dark=$isDark, got $primaryOnBg",
                )
                assertTrue(
                    onPrimaryOnPrimary >= 4.5,
                    "Expected onPrimary/primary >= 4.5 for seed=${CustomThemeColorHelper.formatHexColor(seed)} dark=$isDark, got $onPrimaryOnPrimary",
                )
                assertTrue(
                    textOnBg >= 7.0,
                    "Expected onBackground/background >= 7.0 for seed=${CustomThemeColorHelper.formatHexColor(seed)} dark=$isDark, got $textOnBg",
                )
            }
        }
    }

    @Test
    fun `applyOledBlack maps dark surfaces to pure black and is a no-op for light theme`() {
        val darkOled = CustomThemeColorHelper.applyOledBlack(darkBitwardenColorScheme)
        assertEquals(Color(0xFF000000), darkOled.background.primary)
        assertEquals(Color(0xFF0A0A0A), darkOled.background.secondary)
        assertEquals(Color(0xFF141414), darkOled.background.tertiary)
        assertEquals(Color(0xFF262626), darkOled.stroke.divider)

        val lightUnchanged = CustomThemeColorHelper.applyOledBlack(lightBitwardenColorScheme)
        assertEquals(lightBitwardenColorScheme, lightUnchanged)
    }

    @Test
    fun `ThemeColorSource fromValue round-trips all entries and returns null for unknown`() {
        for (source in ThemeColorSource.entries) {
            assertEquals(source, ThemeColorSource.fromValue(source.value))
        }
        assertNull(ThemeColorSource.fromValue("unknown"))
        assertNull(ThemeColorSource.fromValue(null))
    }
}
