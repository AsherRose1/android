package com.x8bit.bitwarden.ui.platform.feature.settings.appearance

import android.os.Build
import android.os.Parcelable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.bitwarden.core.util.isBuildVersionAtLeast
import com.bitwarden.ui.platform.base.BaseViewModel
import com.bitwarden.ui.platform.feature.settings.appearance.model.AppLanguage
import com.bitwarden.ui.platform.feature.settings.appearance.model.AppTheme
import com.bitwarden.ui.platform.feature.settings.appearance.model.ThemeColorSource
import com.bitwarden.ui.platform.theme.color.CustomThemeColorHelper
import com.x8bit.bitwarden.data.platform.repository.SettingsRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.parcelize.Parcelize
import javax.inject.Inject

private const val KEY_STATE = "state"

/**
 * View model for the appearance screen.
 */
@Suppress("TooManyFunctions")
@HiltViewModel
class AppearanceViewModel @Inject constructor(
    private val settingsRepository: SettingsRepository,
    savedStateHandle: SavedStateHandle,
) : BaseViewModel<AppearanceState, AppearanceEvent, AppearanceAction>(
    initialState = savedStateHandle[KEY_STATE]
        ?: run {
            val isDynamicColorsSupported = isBuildVersionAtLeast(Build.VERSION_CODES.S)
            val storedSource = settingsRepository.themeColorSource
            val effectiveSource = if (
                storedSource == ThemeColorSource.WALLPAPER && !isDynamicColorsSupported
            ) {
                ThemeColorSource.DEFAULT
            } else {
                storedSource
            }
            val seedColor = settingsRepository.customThemeSeedColor
            AppearanceState(
                language = settingsRepository.appLanguage,
                showWebsiteIcons = !settingsRepository.isIconLoadingDisabled,
                theme = settingsRepository.appTheme,
                isDynamicColorsEnabled = settingsRepository.isDynamicColorsEnabled,
                isDynamicColorsSupported = isDynamicColorsSupported,
                themeColorSource = effectiveSource,
                customThemeSeedColor = seedColor,
                customSeedHexInput = CustomThemeColorHelper.formatHexColor(seedColor),
                isCustomSeedHexInvalid = false,
                isOledBlackEnabled = settingsRepository.isOledBlackEnabled,
                dialogState = null,
            )
        },
) {

    init {
        settingsRepository
            .appLanguageStateFlow
            .map { AppearanceAction.Internal.AppLanguageStateUpdateReceive(it) }
            .onEach(::sendAction)
            .launchIn(viewModelScope)

        if (state.isDynamicColorsSupported) {
            settingsRepository
                .isDynamicColorsEnabledFlow
                .map { AppearanceAction.Internal.DynamicColorsStateUpdateReceive(it) }
                .onEach(::sendAction)
                .launchIn(viewModelScope)
        }

        settingsRepository
            .themeColorSourceFlow
            .map { AppearanceAction.Internal.ThemeColorSourceStateUpdateReceive(it) }
            .onEach(::sendAction)
            .launchIn(viewModelScope)

        settingsRepository
            .customThemeSeedColorFlow
            .map { AppearanceAction.Internal.CustomThemeSeedColorStateUpdateReceive(it) }
            .onEach(::sendAction)
            .launchIn(viewModelScope)

        settingsRepository
            .isOledBlackEnabledFlow
            .map { AppearanceAction.Internal.OledBlackStateUpdateReceive(it) }
            .onEach(::sendAction)
            .launchIn(viewModelScope)
    }

    override fun handleAction(action: AppearanceAction): Unit = when (action) {
        AppearanceAction.BackClick -> handleBackClicked()
        is AppearanceAction.LanguageChange -> handleLanguageChanged(action)
        is AppearanceAction.ShowWebsiteIconsToggle -> handleShowWebsiteIconsToggled(action)
        AppearanceAction.ShowWebsiteIconsTooltipClick -> handleShowWebsiteIconsTooltipClick()
        is AppearanceAction.ThemeChange -> handleThemeChanged(action)
        is AppearanceAction.ThemeColorSourceChange -> handleThemeColorSourceChanged(action)
        is AppearanceAction.CustomThemeSeedPresetClick -> handleCustomThemeSeedPresetClicked(action)
        is AppearanceAction.CustomSeedHexInputChange -> handleCustomSeedHexInputChanged(action)
        is AppearanceAction.OledBlackToggle -> handleOledBlackToggled(action)
        is AppearanceAction.DynamicColorsToggle -> handleDynamicColorsToggled(action)
        AppearanceAction.DismissDialog -> handleDismissDialog()
        AppearanceAction.ConfirmEnableDynamicColorsClick -> {
            handleConfirmEnableDynamicColorsClicked()
        }

        is AppearanceAction.Internal.AppLanguageStateUpdateReceive -> {
            handleLanguageStateChange(action)
        }

        is AppearanceAction.Internal.DynamicColorsStateUpdateReceive -> {
            handleDynamicColorsStateChange(action)
        }

        is AppearanceAction.Internal.ThemeColorSourceStateUpdateReceive -> {
            handleThemeColorSourceStateChange(action)
        }

        is AppearanceAction.Internal.CustomThemeSeedColorStateUpdateReceive -> {
            handleCustomThemeSeedColorStateChange(action)
        }

        is AppearanceAction.Internal.OledBlackStateUpdateReceive -> {
            handleOledBlackStateChange(action)
        }
    }

    private fun handleLanguageStateChange(
        action: AppearanceAction.Internal.AppLanguageStateUpdateReceive,
    ) {
        mutableStateFlow.update {
            it.copy(language = action.language)
        }
    }

    private fun handleDynamicColorsStateChange(
        action: AppearanceAction.Internal.DynamicColorsStateUpdateReceive,
    ) {
        mutableStateFlow.update {
            it.copy(isDynamicColorsEnabled = action.isDynamicColorsEnabled)
        }
    }

    private fun handleThemeColorSourceStateChange(
        action: AppearanceAction.Internal.ThemeColorSourceStateUpdateReceive,
    ) {
        val effectiveSource = if (
            action.themeColorSource == ThemeColorSource.WALLPAPER &&
            !state.isDynamicColorsSupported
        ) {
            ThemeColorSource.DEFAULT
        } else {
            action.themeColorSource
        }
        mutableStateFlow.update {
            it.copy(
                themeColorSource = effectiveSource,
                isDynamicColorsEnabled = effectiveSource == ThemeColorSource.WALLPAPER,
            )
        }
    }

    private fun handleCustomThemeSeedColorStateChange(
        action: AppearanceAction.Internal.CustomThemeSeedColorStateUpdateReceive,
    ) {
        mutableStateFlow.update { current ->
            val currentParsed = CustomThemeColorHelper.parseHexColorOrNull(current.customSeedHexInput)
            val updatedHexInput = if (currentParsed == action.seedColor) {
                current.customSeedHexInput
            } else {
                CustomThemeColorHelper.formatHexColor(action.seedColor)
            }
            current.copy(
                customThemeSeedColor = action.seedColor,
                customSeedHexInput = updatedHexInput,
                isCustomSeedHexInvalid = false,
            )
        }
    }

    private fun handleOledBlackStateChange(
        action: AppearanceAction.Internal.OledBlackStateUpdateReceive,
    ) {
        mutableStateFlow.update {
            it.copy(isOledBlackEnabled = action.isOledBlackEnabled)
        }
    }

    private fun handleBackClicked() {
        sendEvent(AppearanceEvent.NavigateBack)
    }

    private fun handleLanguageChanged(action: AppearanceAction.LanguageChange) {
        settingsRepository.appLanguage = action.language
    }

    private fun handleShowWebsiteIconsToggled(action: AppearanceAction.ShowWebsiteIconsToggle) {
        mutableStateFlow.update {
            it.copy(showWebsiteIcons = action.showWebsiteIcons)
        }

        // Negate the boolean to properly update the settings repository
        settingsRepository.isIconLoadingDisabled = !action.showWebsiteIcons
    }

    private fun handleShowWebsiteIconsTooltipClick() {
        sendEvent(AppearanceEvent.NavigateToWebsiteIconsHelp)
    }

    private fun handleThemeChanged(action: AppearanceAction.ThemeChange) {
        mutableStateFlow.update { it.copy(theme = action.theme) }
        settingsRepository.appTheme = action.theme
    }

    private fun handleThemeColorSourceChanged(action: AppearanceAction.ThemeColorSourceChange) {
        when (action.themeColorSource) {
            ThemeColorSource.WALLPAPER -> {
                if (!state.isDynamicColorsSupported) {
                    mutableStateFlow.update {
                        it.copy(
                            themeColorSource = ThemeColorSource.DEFAULT,
                            isDynamicColorsEnabled = false,
                        )
                    }
                    settingsRepository.themeColorSource = ThemeColorSource.DEFAULT
                } else if (state.themeColorSource != ThemeColorSource.WALLPAPER) {
                    mutableStateFlow.update {
                        it.copy(dialogState = AppearanceState.DialogState.EnableDynamicColors)
                    }
                }
            }

            ThemeColorSource.DEFAULT,
            ThemeColorSource.MANUAL_SEED,
                -> {
                mutableStateFlow.update {
                    it.copy(
                        themeColorSource = action.themeColorSource,
                        isDynamicColorsEnabled = false,
                    )
                }
                settingsRepository.themeColorSource = action.themeColorSource
            }
        }
    }

    private fun handleCustomThemeSeedPresetClicked(
        action: AppearanceAction.CustomThemeSeedPresetClick,
    ) {
        val formatted = CustomThemeColorHelper.formatHexColor(action.seedColor)
        mutableStateFlow.update {
            it.copy(
                themeColorSource = ThemeColorSource.MANUAL_SEED,
                isDynamicColorsEnabled = false,
                customThemeSeedColor = action.seedColor,
                customSeedHexInput = formatted,
                isCustomSeedHexInvalid = false,
            )
        }
        settingsRepository.customThemeSeedColor = action.seedColor
        if (settingsRepository.themeColorSource != ThemeColorSource.MANUAL_SEED) {
            settingsRepository.themeColorSource = ThemeColorSource.MANUAL_SEED
        }
    }

    private fun handleCustomSeedHexInputChanged(
        action: AppearanceAction.CustomSeedHexInputChange,
    ) {
        val sanitizedInput = action.hexInput.take(MAX_HEX_INPUT_LENGTH)
        val parsed = CustomThemeColorHelper.parseHexColorOrNull(sanitizedInput)
        if (parsed != null) {
            mutableStateFlow.update {
                it.copy(
                    themeColorSource = ThemeColorSource.MANUAL_SEED,
                    isDynamicColorsEnabled = false,
                    customThemeSeedColor = parsed,
                    customSeedHexInput = sanitizedInput,
                    isCustomSeedHexInvalid = false,
                )
            }
            settingsRepository.customThemeSeedColor = parsed
            if (settingsRepository.themeColorSource != ThemeColorSource.MANUAL_SEED) {
                settingsRepository.themeColorSource = ThemeColorSource.MANUAL_SEED
            }
        } else {
            mutableStateFlow.update {
                it.copy(
                    themeColorSource = ThemeColorSource.MANUAL_SEED,
                    customSeedHexInput = sanitizedInput,
                    isCustomSeedHexInvalid = true,
                )
            }
        }
    }

    private fun handleOledBlackToggled(action: AppearanceAction.OledBlackToggle) {
        mutableStateFlow.update { it.copy(isOledBlackEnabled = action.isEnabled) }
        settingsRepository.isOledBlackEnabled = action.isEnabled
    }

    private fun handleDynamicColorsToggled(action: AppearanceAction.DynamicColorsToggle) {
        if (action.isEnabled) {
            mutableStateFlow.update {
                it.copy(dialogState = AppearanceState.DialogState.EnableDynamicColors)
            }
        } else {
            settingsRepository.themeColorSource = ThemeColorSource.DEFAULT
            mutableStateFlow.update {
                it.copy(
                    themeColorSource = ThemeColorSource.DEFAULT,
                    isDynamicColorsEnabled = false,
                )
            }
        }
    }

    private fun handleConfirmEnableDynamicColorsClicked() {
        settingsRepository.themeColorSource = ThemeColorSource.WALLPAPER
        mutableStateFlow.update {
            it.copy(
                themeColorSource = ThemeColorSource.WALLPAPER,
                isDynamicColorsEnabled = true,
                dialogState = null,
            )
        }
    }

    private fun handleDismissDialog() {
        mutableStateFlow.update { it.copy(dialogState = null) }
    }

    private companion object {
        private const val MAX_HEX_INPUT_LENGTH: Int = 9
    }
}

/**
 * Models state of the Appearance screen.
 */
@Parcelize
data class AppearanceState(
    val language: AppLanguage,
    val showWebsiteIcons: Boolean,
    val theme: AppTheme,
    val isDynamicColorsSupported: Boolean,
    val isDynamicColorsEnabled: Boolean,
    val dialogState: DialogState?,
    val themeColorSource: ThemeColorSource = ThemeColorSource.DEFAULT,
    val customThemeSeedColor: Int = CustomThemeColorHelper.DEFAULT_SEED_ARGB,
    val customSeedHexInput: String = CustomThemeColorHelper.formatHexColor(
        CustomThemeColorHelper.DEFAULT_SEED_ARGB,
    ),
    val isCustomSeedHexInvalid: Boolean = false,
    val isOledBlackEnabled: Boolean = false,
) : Parcelable {

    /**
     * Available theme color source options for this device's Android version.
     */
    val availableThemeColorSources: List<ThemeColorSource>
        get() = if (isDynamicColorsSupported) {
            ThemeColorSource.entries
        } else {
            listOf(ThemeColorSource.DEFAULT, ThemeColorSource.MANUAL_SEED)
        }

    /**
     * Models dialogs that can be shown on the Appearance screen.
     */
    sealed class DialogState : Parcelable {

        /**
         * Dialog to confirm enabling Dynamic Colors.
         */
        @Parcelize
        data object EnableDynamicColors : DialogState()
    }
}

/**
 * Models events for the appearance screen.
 */
sealed class AppearanceEvent {
    /**
     * Navigate back.
     */
    data object NavigateBack : AppearanceEvent()

    /**
     * Navigate to the website icons help URL.
     */
    data object NavigateToWebsiteIconsHelp : AppearanceEvent()
}

/**
 * Models actions for the appearance screen.
 */
sealed class AppearanceAction {
    /**
     * User clicked back button.
     */
    data object BackClick : AppearanceAction()

    /**
     * Indicates that the user changed the Language.
     */
    data class LanguageChange(
        val language: AppLanguage,
    ) : AppearanceAction()

    /**
     * Indicates that the user toggled the Show Website Icons switch to [showWebsiteIcons].
     */
    data class ShowWebsiteIconsToggle(
        val showWebsiteIcons: Boolean,
    ) : AppearanceAction()

    /**
     * User clicked the website icons tooltip.
     */
    data object ShowWebsiteIconsTooltipClick : AppearanceAction()

    /**
     * Indicates that the user selected a new theme.
     */
    data class ThemeChange(
        val theme: AppTheme,
    ) : AppearanceAction()

    /**
     * Indicates that the user selected a new [ThemeColorSource].
     */
    data class ThemeColorSourceChange(
        val themeColorSource: ThemeColorSource,
    ) : AppearanceAction()

    /**
     * Indicates that the user tapped a preset seed swatch.
     */
    data class CustomThemeSeedPresetClick(
        val seedColor: Int,
    ) : AppearanceAction()

    /**
     * Indicates that the user edited the custom hex color text field.
     */
    data class CustomSeedHexInputChange(
        val hexInput: String,
    ) : AppearanceAction()

    /**
     * Indicates that the user toggled OLED true black.
     */
    data class OledBlackToggle(
        val isEnabled: Boolean,
    ) : AppearanceAction()

    /**
     * Internal actions not sent through the UI.
     */
    sealed class Internal : AppearanceAction() {

        /**
         * The AppLanguageState value has updated.
         */
        data class AppLanguageStateUpdateReceive(val language: AppLanguage) : Internal()

        /**
         * The DynamicColorsState value has updated.
         */
        data class DynamicColorsStateUpdateReceive(val isDynamicColorsEnabled: Boolean) : Internal()

        /**
         * The ThemeColorSource value has updated.
         */
        data class ThemeColorSourceStateUpdateReceive(
            val themeColorSource: ThemeColorSource,
        ) : Internal()

        /**
         * The manual seed color value has updated.
         */
        data class CustomThemeSeedColorStateUpdateReceive(
            val seedColor: Int,
        ) : Internal()

        /**
         * The OLED true-black setting has updated.
         */
        data class OledBlackStateUpdateReceive(
            val isOledBlackEnabled: Boolean,
        ) : Internal()
    }

    /**
     * Indicates that the user toggled the Dynamic Colors switch to [isEnabled].
     */
    data class DynamicColorsToggle(
        val isEnabled: Boolean,
    ) : AppearanceAction()

    /**
     * Indicates that the user confirmed enabling Dynamic Colors.
     */
    data object ConfirmEnableDynamicColorsClick : AppearanceAction()

    /**
     * Indicates the user dismissed the dialog.
     */
    data object DismissDialog : AppearanceAction()
}
