package com.bitwarden.ui.platform.feature.settings.appearance.model

import com.bitwarden.ui.platform.resource.BitwardenString
import com.bitwarden.ui.util.Text
import com.bitwarden.ui.util.asText

/**
 * Represents the source used to generate Steward's color scheme.
 *
 * The [value] is used for local persistence in preferences.
 */
enum class ThemeColorSource(val value: String) {
    /**
     * Built-in Steward default color scheme.
     */
    DEFAULT(value = "default"),

    /**
     * Android 12+ Material You dynamic colors extracted from the device wallpaper.
     */
    WALLPAPER(value = "wallpaper"),

    /**
     * Color scheme generated from a user-selected seed / accent color.
     */
    MANUAL_SEED(value = "manual_seed"),
    ;

    /**
     * Human-readable display label for this theme color source.
     */
    val displayLabel: Text
        get() = when (this) {
            DEFAULT -> BitwardenString.theme_color_source_default.asText()
            WALLPAPER -> BitwardenString.theme_color_source_wallpaper.asText()
            MANUAL_SEED -> BitwardenString.theme_color_source_manual.asText()
        }

    companion object {
        /**
         * Parses a persisted [value] back into a [ThemeColorSource], returning `null` if unknown.
         */
        fun fromValue(value: String?): ThemeColorSource? =
            entries.firstOrNull { it.value == value }
    }
}
