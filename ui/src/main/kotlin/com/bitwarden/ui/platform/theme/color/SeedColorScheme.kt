package com.bitwarden.ui.platform.theme.color

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Pure-Kotlin helper for manual seed/accent color parsing, WCAG-AA-aware Material 3 [ColorScheme]
 * generation (fed into the existing `dynamicBitwardenColorScheme` pipeline), and OLED true-black
 * surface mapping for dark theme.
 */
object CustomThemeColorHelper {
    /**
     * Default Steward teal seed used when the user selects Manual Seed without picking a swatch yet.
     */
    const val DEFAULT_SEED_ARGB: Int = 0xFF14B8A6.toInt()

    /**
     * Curated accessible preset seed colors (Steward Teal first).
     */
    val PRESET_SEEDS: List<PresetSeed> = listOf(
        PresetSeed(name = "Teal", argb = 0xFF14B8A6.toInt()),
        PresetSeed(name = "Blue", argb = 0xFF175DDC.toInt()),
        PresetSeed(name = "Indigo", argb = 0xFF4F46E5.toInt()),
        PresetSeed(name = "Emerald", argb = 0xFF10B981.toInt()),
        PresetSeed(name = "Amber", argb = 0xFFD97706.toInt()),
        PresetSeed(name = "Crimson", argb = 0xFFDC2626.toInt()),
        PresetSeed(name = "Rose", argb = 0xFFE11D48.toInt()),
        PresetSeed(name = "Violet", argb = 0xFF7C3AED.toInt()),
    )

    private const val MIN_AA_CONTRAST: Double = 4.5
    private const val TARGET_AA_CONTRAST: Double = 4.6
    private const val ACHROMATIC_SATURATION_THRESHOLD: Float = 0.08f
    private const val MAX_ADJUST_STEPS: Int = 80

    /**
     * A named preset seed swatch.
     */
    data class PresetSeed(
        val name: String,
        val argb: Int,
    )

    /**
     * Parses a user-entered hex color string (`#RRGGBB`, `RRGGBB`, `#RGB`, or `RGB`) into an
     * opaque ARGB [Int], or returns `null` for any invalid input (never throws).
     */
    fun parseHexColorOrNull(raw: String): Int? {
        val trimmed = raw.trim().removePrefix("#")
        val expanded = when (trimmed.length) {
            3 -> buildString(6) {
                for (ch in trimmed) {
                    append(ch)
                    append(ch)
                }
            }
            6 -> trimmed
            else -> return null
        }
        if (!expanded.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) return null
        val rgb = expanded.toIntOrNull(radix = 16) ?: return null
        if (rgb < 0 || rgb > 0xFFFFFF) return null
        return (0xFF shl 24) or rgb
    }

    /**
     * Formats an ARGB [Int] as an uppercase `#RRGGBB` string.
     */
    fun formatHexColor(argb: Int): String =
        String.format(Locale.US, "#%06X", argb and 0xFFFFFF)

    /**
     * Computes W3C WCAG 2.1 relative luminance for an opaque ARGB color in `[0.0, 1.0]`.
     */
    fun relativeLuminance(argb: Int): Double {
        fun linearize(channel: Int): Double {
            val s = channel / 255.0
            return if (s <= 0.03928) s / 12.92 else ((s + 0.055) / 1.055).pow(2.4)
        }
        val r = linearize((argb ushr 16) and 0xFF)
        val g = linearize((argb ushr 8) and 0xFF)
        val b = linearize(argb and 0xFF)
        return 0.2126 * r + 0.7152 * g + 0.0722 * b
    }

    /**
     * Computes W3C WCAG 2.1 contrast ratio in `[1.0, 21.0]`.
     */
    fun contrastRatio(foregroundArgb: Int, backgroundArgb: Int): Double {
        val l1 = relativeLuminance(foregroundArgb)
        val l2 = relativeLuminance(backgroundArgb)
        val lighter = max(l1, l2)
        val darker = min(l1, l2)
        return (lighter + 0.05) / (darker + 0.05)
    }

    /**
     * Generates a Material 3 [ColorScheme] from [seedArgb] tuned for WCAG AA contrast on both
     * buttons (`onPrimary` on `primary`) and interactive text (`primary` on `background`/`surface`).
     */
    @Suppress("LongMethod")
    fun seedMaterialColorScheme(
        seedArgb: Int,
        isDarkTheme: Boolean,
    ): ColorScheme {
        val (hue, rawSat, _) = rgbToHsl(seedArgb)
        val isAchromatic = rawSat < ACHROMATIC_SATURATION_THRESHOLD
        val accentSat = if (isAchromatic) 0f else rawSat.coerceIn(0.45f, 0.85f)
        val neutralSat = if (isAchromatic) 0f else rawSat.coerceIn(0.06f, 0.14f)

        return if (isDarkTheme) {
            val backgroundArgb = hslToArgb(hue, neutralSat, 0.08f)
            val surfaceContainerArgb = hslToArgb(hue, neutralSat, 0.13f)
            val surfaceContainerHighestArgb = hslToArgb(hue, neutralSat, 0.19f)
            val primaryArgb = ensureDarkPrimaryContrast(
                hue = hue,
                saturation = accentSat,
                surfaceArgb = surfaceContainerArgb,
            )
            val onPrimaryArgb = bestOnColor(
                backgroundArgb = primaryArgb,
                darkPole = hslToArgb(hue, if (isAchromatic) 0f else 0.35f, 0.09f),
                lightPole = 0xFFFFFFFF.toInt(),
            )
            val secondaryContainerArgb = hslToArgb(hue, if (isAchromatic) 0f else 0.25f, 0.22f)
            val tertiaryContainerArgb = hslToArgb((hue + 30f) % 360f, accentSat * 0.6f, 0.26f)
            val inversePrimaryArgb = ensureLightPrimaryContrast(
                hue = hue,
                saturation = accentSat,
                surfaceArgb = 0xFFFFFFFF.toInt(),
            )

            darkColorScheme(
                primary = Color(primaryArgb),
                onPrimary = Color(onPrimaryArgb),
                inversePrimary = Color(inversePrimaryArgb),
                secondaryContainer = Color(secondaryContainerArgb),
                tertiaryContainer = Color(tertiaryContainerArgb),
                background = Color(backgroundArgb),
                onBackground = Color(0xFFF2F4F8),
                surface = Color(backgroundArgb),
                onSurface = Color(0xFFE6E9EF),
                onSurfaceVariant = Color(0xFFB0B8C5),
                surfaceContainer = Color(surfaceContainerArgb),
                surfaceContainerLow = Color(hslToArgb(hue, neutralSat, 0.10f)),
                surfaceContainerHigh = Color(hslToArgb(hue, neutralSat, 0.16f)),
                surfaceContainerHighest = Color(surfaceContainerHighestArgb),
                inverseSurface = Color(0xFFE6E9EF),
                outline = Color(0xFF7B8494),
                outlineVariant = Color(0xFF39414F),
                error = Color(0xFFFF6B7A),
                onError = Color(0xFF2B060A),
                scrim = Color(0xFF000000),
            )
        } else {
            val backgroundArgb = hslToArgb(hue, neutralSat * 0.5f, 0.96f)
            val surfaceArgb = 0xFFFFFFFF.toInt()
            val surfaceContainerHighestArgb = hslToArgb(hue, neutralSat, 0.90f)
            val primaryArgb = ensureLightPrimaryContrast(
                hue = hue,
                saturation = accentSat,
                surfaceArgb = surfaceArgb,
            )
            val onPrimaryArgb = bestOnColor(
                backgroundArgb = primaryArgb,
                darkPole = 0xFF101318.toInt(),
                lightPole = 0xFFFFFFFF.toInt(),
            )
            val secondaryContainerArgb = hslToArgb(hue, if (isAchromatic) 0f else 0.35f, 0.88f)
            val tertiaryContainerArgb = hslToArgb((hue + 30f) % 360f, accentSat * 0.5f, 0.86f)
            val inversePrimaryArgb = ensureDarkPrimaryContrast(
                hue = hue,
                saturation = accentSat,
                surfaceArgb = 0xFF1C1F26.toInt(),
            )

            lightColorScheme(
                primary = Color(primaryArgb),
                onPrimary = Color(onPrimaryArgb),
                inversePrimary = Color(inversePrimaryArgb),
                secondaryContainer = Color(secondaryContainerArgb),
                tertiaryContainer = Color(tertiaryContainerArgb),
                background = Color(backgroundArgb),
                onBackground = Color(0xFF161A22),
                surface = Color(surfaceArgb),
                onSurface = Color(0xFF252B37),
                onSurfaceVariant = Color(0xFF535D6E),
                surfaceContainer = Color(surfaceArgb),
                surfaceContainerLow = Color(0xFFFAFBFD),
                surfaceContainerHigh = Color(hslToArgb(hue, neutralSat * 0.7f, 0.93f)),
                surfaceContainerHighest = Color(surfaceContainerHighestArgb),
                inverseSurface = Color(0xFF252B37),
                outline = Color(0xFF747E90),
                outlineVariant = Color(0xFFCFD6E2),
                error = Color(0xFFCB263A),
                onError = Color(0xFFFFFFFF),
                scrim = Color(0xFF000000),
            )
        }
    }

    private fun ensureDarkPrimaryContrast(
        hue: Float,
        saturation: Float,
        surfaceArgb: Int,
    ): Int {
        var lightness = 0.70f
        var candidate = hslToArgb(hue, saturation, lightness)
        var step = 0
        while (
            contrastRatio(candidate, surfaceArgb) < TARGET_AA_CONTRAST &&
            lightness < 0.92f &&
            step < MAX_ADJUST_STEPS
        ) {
            lightness = (lightness + 0.015f).coerceAtMost(0.92f)
            candidate = hslToArgb(hue, saturation, lightness)
            step++
        }
        return candidate
    }

    private fun ensureLightPrimaryContrast(
        hue: Float,
        saturation: Float,
        surfaceArgb: Int,
    ): Int {
        var lightness = 0.40f
        var candidate = hslToArgb(hue, saturation, lightness)
        var step = 0
        while (
            contrastRatio(candidate, surfaceArgb) < TARGET_AA_CONTRAST &&
            lightness > 0.18f &&
            step < MAX_ADJUST_STEPS
        ) {
            lightness = (lightness - 0.015f).coerceAtLeast(0.18f)
            candidate = hslToArgb(hue, saturation, lightness)
            step++
        }
        return candidate
    }

    private fun bestOnColor(
        backgroundArgb: Int,
        darkPole: Int,
        lightPole: Int,
    ): Int {
        val darkContrast = contrastRatio(darkPole, backgroundArgb)
        val lightContrast = contrastRatio(lightPole, backgroundArgb)
        val chosen = if (darkContrast >= lightContrast) darkPole else lightPole
        return if (contrastRatio(chosen, backgroundArgb) >= MIN_AA_CONTRAST) {
            chosen
        } else {
            val blackContrast = contrastRatio(0xFF000000.toInt(), backgroundArgb)
            val whiteContrast = contrastRatio(0xFFFFFFFF.toInt(), backgroundArgb)
            if (blackContrast >= whiteContrast) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
        }
    }

    internal fun rgbToHsl(argb: Int): Triple<Float, Float, Float> {
        val r = ((argb ushr 16) and 0xFF) / 255f
        val g = ((argb ushr 8) and 0xFF) / 255f
        val b = (argb and 0xFF) / 255f
        val maxC = max(r, max(g, b))
        val minC = min(r, min(g, b))
        val delta = maxC - minC
        val l = (maxC + minC) / 2f
        val s = if (delta == 0f) {
            0f
        } else {
            delta / (1f - abs(2f * l - 1f))
        }
        val h = when {
            delta == 0f -> 0f
            maxC == r -> 60f * (((g - b) / delta) % 6f)
            maxC == g -> 60f * (((b - r) / delta) + 2f)
            else -> 60f * (((r - g) / delta) + 4f)
        }.let { if (it < 0f) it + 360f else it }
        return Triple(h, s.coerceIn(0f, 1f), l.coerceIn(0f, 1f))
    }

    internal fun hslToArgb(hue: Float, saturation: Float, lightness: Float): Int {
        val h = ((hue % 360f) + 360f) % 360f
        val s = saturation.coerceIn(0f, 1f)
        val l = lightness.coerceIn(0f, 1f)
        val c = (1f - abs(2f * l - 1f)) * s
        val x = c * (1f - abs((h / 60f) % 2f - 1f))
        val m = l - c / 2f
        val (r1, g1, b1) = when {
            h < 60f -> Triple(c, x, 0f)
            h < 120f -> Triple(x, c, 0f)
            h < 180f -> Triple(0f, c, x)
            h < 240f -> Triple(0f, x, c)
            h < 300f -> Triple(x, 0f, c)
            else -> Triple(c, 0f, x)
        }
        val r = ((r1 + m) * 255f).roundToInt().coerceIn(0, 255)
        val g = ((g1 + m) * 255f).roundToInt().coerceIn(0, 255)
        val b = ((b1 + m) * 255f).roundToInt().coerceIn(0, 255)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    /**
     * Applies OLED true-black backgrounds (`#000000`) and near-black elevated surfaces
     * (`#0A0A0A` / `#141414`) with crisp `#262626` dividers to a dark [BitwardenColorScheme].
     *
     * No-op when `isDarkTheme == false` so light theme is never affected.
     */
    fun applyOledBlack(scheme: BitwardenColorScheme): BitwardenColorScheme {
        if (!scheme.isDarkTheme) return scheme
        val oledBlack = Color(0xFF000000)
        val oledNearBlack = Color(0xFF0A0A0A)
        val oledSurfaceElevated = Color(0xFF141414)
        val oledDivider = Color(0xFF262626)
        val oledDisabledBg = Color(0xFF1C1C1C)
        val oledDisabledFg = Color(0xFF8A8F99)

        // Ensure interactive accent remains >= 4.5:1 against pure #000000.
        val interactionArgb = scheme.text.interaction.toArgb()
        val safeInteraction = if (contrastRatio(interactionArgb, 0xFF000000.toInt()) >= MIN_AA_CONTRAST) {
            scheme.text.interaction
        } else {
            val (h, s, _) = rgbToHsl(interactionArgb)
            Color(ensureDarkPrimaryContrast(h, s, 0xFF000000.toInt()))
        }

        return scheme.copy(
            text = scheme.text.copy(
                interaction = safeInteraction,
            ),
            background = scheme.background.copy(
                primary = oledBlack,
                secondary = oledNearBlack,
                tertiary = oledSurfaceElevated,
            ),
            stroke = scheme.stroke.copy(
                divider = oledDivider,
                segmentedNav = oledDivider,
            ),
            filledButton = scheme.filledButton.copy(
                backgroundDisabled = oledDisabledBg,
                foregroundDisabled = oledDisabledFg,
            ),
            outlineButton = scheme.outlineButton.copy(
                borderDisabled = oledDivider,
                foregroundDisabled = oledDisabledFg,
            ),
            toggleButton = scheme.toggleButton.copy(
                backgroundOff = Color(0xFF333333),
            ),
        )
    }

    /**
     * Applies OLED true-black surfaces and clears `surfaceTint` (preventing Material 3 tonal
     * elevation overlays from graying out `#000000` surfaces) on a dark Material [ColorScheme].
     */
    fun applyOledBlack(
        materialColorScheme: ColorScheme,
        isDarkTheme: Boolean,
    ): ColorScheme {
        if (!isDarkTheme) return materialColorScheme
        return materialColorScheme.copy(
            background = Color(0xFF000000),
            surface = Color(0xFF000000),
            surfaceContainerLowest = Color(0xFF000000),
            surfaceContainerLow = Color(0xFF060606),
            surfaceContainer = Color(0xFF0A0A0A),
            surfaceContainerHigh = Color(0xFF121212),
            surfaceContainerHighest = Color(0xFF1A1A1A),
            surfaceTint = Color.Transparent,
            outlineVariant = Color(0xFF262626),
        )
    }
}
