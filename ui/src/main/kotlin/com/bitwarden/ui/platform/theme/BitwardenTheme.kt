package com.bitwarden.ui.platform.theme

import android.content.Context
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.LocalRippleConfiguration
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.platform.LocalContext
import com.bitwarden.core.util.isBuildVersionAtLeast
import com.bitwarden.ui.platform.components.field.interceptor.IncognitoInput
import com.bitwarden.ui.platform.feature.settings.appearance.model.AppTheme
import com.bitwarden.ui.platform.feature.settings.appearance.model.ThemeColorSource
import com.bitwarden.ui.platform.theme.color.BitwardenColorScheme
import com.bitwarden.ui.platform.theme.color.CustomThemeColorHelper
import com.bitwarden.ui.platform.theme.color.darkBitwardenColorScheme
import com.bitwarden.ui.platform.theme.color.dynamicBitwardenColorScheme
import com.bitwarden.ui.platform.theme.color.lightBitwardenColorScheme
import com.bitwarden.ui.platform.theme.color.toMaterialColorScheme
import com.bitwarden.ui.platform.theme.ripple.toRippleConfig
import com.bitwarden.ui.platform.theme.shape.BitwardenShapes
import com.bitwarden.ui.platform.theme.shape.bitwardenShapes
import com.bitwarden.ui.platform.theme.type.BitwardenTypography
import com.bitwarden.ui.platform.theme.type.bitwardenTypography
import com.bitwarden.ui.platform.theme.type.toMaterialTypography
import com.bitwarden.ui.platform.util.isDarkMode

/**
 * Static wrapper to make accessing the theme components easier.
 */
object BitwardenTheme {
    /**
     * Retrieves the current [BitwardenColorScheme].
     */
    val colorScheme: BitwardenColorScheme
        @Composable
        @ReadOnlyComposable
        get() = LocalBitwardenColorScheme.current

    /**
     * Retrieves the current [BitwardenShapes].
     */
    val shapes: BitwardenShapes
        @Composable
        @ReadOnlyComposable
        get() = LocalBitwardenShapes.current

    /**
     * Retrieves the current [BitwardenTypography].
     */
    val typography: BitwardenTypography
        @Composable
        @ReadOnlyComposable
        get() = LocalBitwardenTypography.current
}

/**
 * The overall application theme. This can be configured to support a [theme] and [dynamicColor].
 */
@Composable
fun BitwardenTheme(
    context: Context = LocalContext.current,
    theme: AppTheme = AppTheme.DEFAULT,
    dynamicColor: Boolean = false,
    themeColorSource: ThemeColorSource = if (dynamicColor) {
        ThemeColorSource.WALLPAPER
    } else {
        ThemeColorSource.DEFAULT
    },
    customThemeSeedColor: Int? = null,
    isOledBlackEnabled: Boolean = false,
    content: @Composable () -> Unit,
) {
    val isDarkTheme = theme.isDarkMode(isSystemDarkMode = isSystemInDarkTheme())
    val effectiveSource = when (themeColorSource) {
        ThemeColorSource.WALLPAPER -> if (isBuildVersionAtLeast(version = Build.VERSION_CODES.S)) {
            ThemeColorSource.WALLPAPER
        } else {
            ThemeColorSource.DEFAULT
        }
        ThemeColorSource.MANUAL_SEED -> ThemeColorSource.MANUAL_SEED
        ThemeColorSource.DEFAULT -> ThemeColorSource.DEFAULT
    }
    val seedArgb = customThemeSeedColor ?: CustomThemeColorHelper.DEFAULT_SEED_ARGB
    // Reuse the existing dynamic-color Material -> BitwardenColorScheme pipeline for both
    // wallpaper dynamic colors and manual seed colors.
    val darkMaterialColorScheme = when (effectiveSource) {
        ThemeColorSource.WALLPAPER -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            dynamicDarkColorScheme(context = context)
        } else {
            darkColorScheme()
        }
        ThemeColorSource.MANUAL_SEED -> CustomThemeColorHelper.seedMaterialColorScheme(
            seedArgb = seedArgb,
            isDarkTheme = true,
        )
        ThemeColorSource.DEFAULT -> darkColorScheme()
    }
    val lightMaterialColorScheme = when (effectiveSource) {
        ThemeColorSource.WALLPAPER -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            dynamicLightColorScheme(context = context)
        } else {
            lightColorScheme()
        }
        ThemeColorSource.MANUAL_SEED -> CustomThemeColorHelper.seedMaterialColorScheme(
            seedArgb = seedArgb,
            isDarkTheme = false,
        )
        ThemeColorSource.DEFAULT -> lightColorScheme()
    }
    val baseMaterialColorScheme = if (isDarkTheme) {
        darkMaterialColorScheme
    } else {
        lightMaterialColorScheme
    }
    val effectiveMaterialColorScheme = if (isDarkTheme && isOledBlackEnabled) {
        CustomThemeColorHelper.applyOledBlack(
            materialColorScheme = baseMaterialColorScheme,
            isDarkTheme = true,
        )
    } else {
        baseMaterialColorScheme
    }
    // Convert the material color schemes to Bitwarden color schemes.
    val lightDynamicColorScheme = dynamicBitwardenColorScheme(
        materialColorScheme = lightMaterialColorScheme,
        isDarkTheme = false,
    )
    val baseDarkDynamicColorScheme = dynamicBitwardenColorScheme(
        materialColorScheme = darkMaterialColorScheme,
        isDarkTheme = true,
    )
    val darkDynamicColorScheme = if (isOledBlackEnabled) {
        CustomThemeColorHelper.applyOledBlack(baseDarkDynamicColorScheme)
    } else {
        baseDarkDynamicColorScheme
    }
    val baseBitwardenColorScheme = when (effectiveSource) {
        ThemeColorSource.WALLPAPER,
        ThemeColorSource.MANUAL_SEED,
            -> if (isDarkTheme) darkDynamicColorScheme else lightDynamicColorScheme
        ThemeColorSource.DEFAULT -> if (isDarkTheme) {
            darkBitwardenColorScheme
        } else {
            lightBitwardenColorScheme
        }
    }
    val bitwardenColorScheme = if (isDarkTheme && isOledBlackEnabled) {
        CustomThemeColorHelper.applyOledBlack(baseBitwardenColorScheme)
    } else {
        baseBitwardenColorScheme
    }
    // Provide the selected color scheme as well as the dynamic ones for override support.
    CompositionLocalProvider(
        LocalBitwardenColorScheme provides bitwardenColorScheme,
        LocalBitwardenDynamicLightColorScheme provides lightDynamicColorScheme,
        LocalBitwardenDynamicDarkColorScheme provides darkDynamicColorScheme,
        LocalBitwardenShapes provides bitwardenShapes,
        LocalBitwardenTypography provides bitwardenTypography,
        LocalRippleConfiguration provides bitwardenColorScheme.toRippleConfig(),
    ) {
        MaterialTheme(
            colorScheme = bitwardenColorScheme.toMaterialColorScheme(
                defaultColorScheme = effectiveMaterialColorScheme,
            ),
            typography = bitwardenTypography.toMaterialTypography(),
        ) { IncognitoInput(content = content) }
    }
}

/**
 * Provides access to the Bitwarden colors throughout the app.
 */
val LocalBitwardenColorScheme: ProvidableCompositionLocal<BitwardenColorScheme> =
    compositionLocalOf { lightBitwardenColorScheme }

/**
 * Provides access to the Bitwarden dynamic light-mode colors throughout the app.
 * This is only to be used for scenarios that require the UI to have its colors overridden.
 */
val LocalBitwardenDynamicLightColorScheme: ProvidableCompositionLocal<BitwardenColorScheme> =
    compositionLocalOf { lightBitwardenColorScheme }

/**
 * Provides access to the Bitwarden default dark-mode colors throughout the app.
 * This is only to be used for dynamic that require the UI to have its colors overridden.
 */
val LocalBitwardenDynamicDarkColorScheme: ProvidableCompositionLocal<BitwardenColorScheme> =
    compositionLocalOf { darkBitwardenColorScheme }

/**
 * Provides access to the Bitwarden shapes throughout the app.
 */
val LocalBitwardenShapes: ProvidableCompositionLocal<BitwardenShapes> =
    compositionLocalOf { bitwardenShapes }

/**
 * Provides access to the Bitwarden typography throughout the app.
 */
val LocalBitwardenTypography: ProvidableCompositionLocal<BitwardenTypography> =
    compositionLocalOf { bitwardenTypography }
