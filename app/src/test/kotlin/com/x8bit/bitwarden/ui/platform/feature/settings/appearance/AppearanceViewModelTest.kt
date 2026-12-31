package com.x8bit.bitwarden.ui.platform.feature.settings.appearance

import android.os.Build
import androidx.lifecycle.SavedStateHandle
import app.cash.turbine.test
import com.bitwarden.core.util.isBuildVersionAtLeast
import com.bitwarden.ui.platform.base.BaseViewModelTest
import com.bitwarden.ui.platform.feature.settings.appearance.model.AppLanguage
import com.bitwarden.ui.platform.feature.settings.appearance.model.AppTheme
import com.bitwarden.ui.platform.feature.settings.appearance.model.ThemeColorSource
import com.bitwarden.ui.platform.theme.color.CustomThemeColorHelper
import com.x8bit.bitwarden.data.platform.repository.SettingsRepository
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.runs
import io.mockk.unmockkStatic
import io.mockk.verify
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

class AppearanceViewModelTest : BaseViewModelTest() {
    private val mutableAppLanguageStateFlow = MutableStateFlow(AppLanguage.DEFAULT)
    private val mutableIsDynamicColorsEnabledFlow = MutableStateFlow(false)
    private val mutableThemeColorSourceFlow = MutableStateFlow(ThemeColorSource.DEFAULT)
    private val mutableCustomThemeSeedColorFlow = MutableStateFlow(
        CustomThemeColorHelper.DEFAULT_SEED_ARGB,
    )
    private val mutableIsOledBlackEnabledFlow = MutableStateFlow(false)
    private val mockSettingsRepository = mockk<SettingsRepository> {
        every { appLanguage } returns AppLanguage.DEFAULT
        every { appTheme } returns AppTheme.DEFAULT
        every { appLanguage = AppLanguage.ENGLISH } just runs
        every { isIconLoadingDisabled } returns false
        every { isIconLoadingDisabled = true } just runs
        every { appTheme = any() } just runs
        every { appLanguageStateFlow } returns mutableAppLanguageStateFlow
        every { isDynamicColorsEnabled } returns false
        every { isDynamicColorsEnabled = any() } just runs
        every { isDynamicColorsEnabledFlow } returns mutableIsDynamicColorsEnabledFlow
        every { themeColorSource } returns ThemeColorSource.DEFAULT
        every { themeColorSource = any() } just runs
        every { themeColorSourceFlow } returns mutableThemeColorSourceFlow
        every { customThemeSeedColor } returns CustomThemeColorHelper.DEFAULT_SEED_ARGB
        every { customThemeSeedColor = any() } just runs
        every { customThemeSeedColorFlow } returns mutableCustomThemeSeedColorFlow
        every { isOledBlackEnabled } returns false
        every { isOledBlackEnabled = any() } just runs
        every { isOledBlackEnabledFlow } returns mutableIsOledBlackEnabledFlow
    }

    @BeforeEach
    fun setUp() {
        mockkStatic(::isBuildVersionAtLeast)
        every { isBuildVersionAtLeast(any()) } returns true
    }

    @AfterEach
    fun tearDown() {
        unmockkStatic(::isBuildVersionAtLeast)
    }

    @Test
    fun `initial state should be correct when not set`() {
        val viewModel = createViewModel(state = null)
        assertEquals(DEFAULT_STATE, viewModel.stateFlow.value)
    }

    @Test
    fun `initial state should be correct when set`() {
        val state = DEFAULT_STATE.copy(theme = AppTheme.DARK)
        val viewModel = createViewModel(state = state)
        assertEquals(state, viewModel.stateFlow.value)
    }

    @Test
    fun `initial state should be correct when build version is below 31`() {
        every { isBuildVersionAtLeast(Build.VERSION_CODES.S) } returns false
        val viewModel = createViewModel(state = null)
        assertEquals(
            DEFAULT_STATE.copy(isDynamicColorsSupported = false),
            viewModel.stateFlow.value,
        )

        verify(exactly = 0) {
            mockSettingsRepository.isDynamicColorsEnabledFlow
        }
    }

    @Test
    fun `initial state should fall back from WALLPAPER to DEFAULT when build version is below 31`() {
        every { isBuildVersionAtLeast(Build.VERSION_CODES.S) } returns false
        every { mockSettingsRepository.themeColorSource } returns ThemeColorSource.WALLPAPER
        mutableThemeColorSourceFlow.value = ThemeColorSource.WALLPAPER
        val viewModel = createViewModel(state = null)
        assertEquals(
            DEFAULT_STATE.copy(
                isDynamicColorsSupported = false,
                themeColorSource = ThemeColorSource.DEFAULT,
            ),
            viewModel.stateFlow.value,
        )
    }

    @Test
    fun `on BackClick should emit NavigateBack`() = runTest {
        val viewModel = createViewModel()
        viewModel.eventFlow.test {
            viewModel.trySendAction(AppearanceAction.BackClick)
            assertEquals(AppearanceEvent.NavigateBack, awaitItem())
        }
    }

    @Test
    fun `on LanguageChange should store updated language in repository`() {
        val viewModel = createViewModel()
        viewModel.trySendAction(AppearanceAction.LanguageChange(AppLanguage.ENGLISH))

        verify { mockSettingsRepository.appLanguage = AppLanguage.ENGLISH }
    }

    @Test
    fun `on AppLanguageStateFlow value updated, view model language state should change`() =
        runTest {
            val viewModel = createViewModel()
            viewModel.stateFlow.test {
                assertEquals(
                    DEFAULT_STATE,
                    awaitItem(),
                )
                mutableAppLanguageStateFlow.update { AppLanguage.AFRIKAANS }
                assertEquals(
                    DEFAULT_STATE.copy(
                        language = AppLanguage.AFRIKAANS,
                    ),
                    awaitItem(),
                )
            }
        }

    @Test
    fun `on ShowWebsiteIconsToggle should update state and store the value`() = runTest {
        val viewModel = createViewModel()

        viewModel.stateFlow.test {
            assertEquals(
                DEFAULT_STATE,
                awaitItem(),
            )

            viewModel.trySendAction(AppearanceAction.ShowWebsiteIconsToggle(false))
            assertEquals(
                DEFAULT_STATE.copy(showWebsiteIcons = false),
                awaitItem(),
            )

            // Since we negate the boolean in the ViewModel it should be true
            verify {
                mockSettingsRepository.isIconLoadingDisabled = true
            }
        }
    }

    @Test
    fun `on ShowWebsiteIconsTooltipClick should emit NavigateToWebsiteIconsHelp`() = runTest {
        val viewModel = createViewModel()
        viewModel.eventFlow.test {
            viewModel.trySendAction(AppearanceAction.ShowWebsiteIconsTooltipClick)
            assertEquals(AppearanceEvent.NavigateToWebsiteIconsHelp, awaitItem())
        }
    }

    @Test
    fun `on ThemeChange should update state and set theme in SettingsRepository`() = runTest {
        val viewModel = createViewModel()
        viewModel.stateFlow.test {
            assertEquals(
                DEFAULT_STATE,
                awaitItem(),
            )

            viewModel.trySendAction(AppearanceAction.ThemeChange(AppTheme.DARK))
            assertEquals(
                DEFAULT_STATE.copy(theme = AppTheme.DARK),
                awaitItem(),
            )
        }

        verify(exactly = 1) {
            mockSettingsRepository.appTheme
            mockSettingsRepository.appTheme = AppTheme.DARK
        }
    }

    @Test
    fun `hidden black background setting should be retained in light theme`() = runTest {
        val viewModel = createViewModel(
            DEFAULT_STATE.copy(theme = AppTheme.DARK, isOledBlackEnabled = true),
        )
        viewModel.trySendAction(AppearanceAction.ThemeChange(AppTheme.LIGHT))
        assertEquals(AppTheme.LIGHT, viewModel.stateFlow.value.theme)
        assertFalse(viewModel.stateFlow.value.isBlackBackgroundVisible)
        assertTrue(viewModel.stateFlow.value.isOledBlackEnabled)
        verify(exactly = 0) { mockSettingsRepository.isOledBlackEnabled = false }

        viewModel.trySendAction(AppearanceAction.ThemeChange(AppTheme.DEFAULT))
        assertTrue(viewModel.stateFlow.value.isBlackBackgroundVisible)
        assertTrue(viewModel.stateFlow.value.isOledBlackEnabled)
    }

    @Test
    fun `on ThemeColorSourceChange to WALLPAPER should show confirmation dialog`() = runTest {
        val viewModel = createViewModel(
            DEFAULT_STATE.copy(dialogState = AppearanceState.DialogState.AccentColorPicker),
        )
        viewModel.trySendAction(
            AppearanceAction.ThemeColorSourceChange(ThemeColorSource.WALLPAPER),
        )
        assertEquals(
            DEFAULT_STATE.copy(dialogState = AppearanceState.DialogState.EnableDynamicColors),
            viewModel.stateFlow.value,
        )
        verify(exactly = 0) { mockSettingsRepository.themeColorSource = any() }
    }

    @Test
    fun `choosing a swatch should set manual source and seed color together`() = runTest {
        val viewModel = createViewModel(
            DEFAULT_STATE.copy(dialogState = AppearanceState.DialogState.AccentColorPicker),
        )
        val crimson = 0xFFDC2626.toInt()
        viewModel.trySendAction(AppearanceAction.CustomThemeSeedPresetClick(crimson))
        assertEquals(
            DEFAULT_STATE.copy(
                themeColorSource = ThemeColorSource.MANUAL_SEED,
                customThemeSeedColor = crimson,
                customSeedHexInput = "#DC2626",
                isCustomSeedHexInvalid = false,
                dialogState = null,
            ),
            viewModel.stateFlow.value,
        )
        verify {
            mockSettingsRepository.customThemeSeedColor = crimson
            mockSettingsRepository.themeColorSource = ThemeColorSource.MANUAL_SEED
        }
    }

    @Test
    fun `saving a valid hex should set manual source and seed color together`() = runTest {
        val viewModel = createViewModel(
            DEFAULT_STATE.copy(dialogState = AppearanceState.DialogState.CustomHexInput),
        )
        viewModel.trySendAction(AppearanceAction.CustomSeedHexSave("#FF5500"))
        assertEquals(
            DEFAULT_STATE.copy(
                themeColorSource = ThemeColorSource.MANUAL_SEED,
                customThemeSeedColor = 0xFFFF5500.toInt(),
                customSeedHexInput = "#FF5500",
                isCustomSeedHexInvalid = false,
                dialogState = null,
            ),
            viewModel.stateFlow.value,
        )
        verify {
            mockSettingsRepository.customThemeSeedColor = 0xFFFF5500.toInt()
            mockSettingsRepository.themeColorSource = ThemeColorSource.MANUAL_SEED
        }
    }

    @Test
    fun `saving an invalid hex should keep the previous color`() = runTest {
        val viewModel = createViewModel(
            DEFAULT_STATE.copy(
                themeColorSource = ThemeColorSource.MANUAL_SEED,
                dialogState = AppearanceState.DialogState.CustomHexInput,
            ),
        )
        viewModel.trySendAction(AppearanceAction.CustomSeedHexSave("#ZZZZZZ"))
        assertEquals(
            DEFAULT_STATE.copy(
                themeColorSource = ThemeColorSource.MANUAL_SEED,
                customThemeSeedColor = CustomThemeColorHelper.DEFAULT_SEED_ARGB,
                isCustomSeedHexInvalid = true,
                dialogState = AppearanceState.DialogState.CustomHexInput,
            ),
            viewModel.stateFlow.value,
        )
        verify(exactly = 0) { mockSettingsRepository.customThemeSeedColor = any() }
        verify(exactly = 0) { mockSettingsRepository.themeColorSource = any() }
    }

    @Test
    fun `on OledBlackToggle should update state and persist in SettingsRepository`() = runTest {
        val viewModel = createViewModel()
        viewModel.trySendAction(AppearanceAction.OledBlackToggle(true))
        assertEquals(
            DEFAULT_STATE.copy(isOledBlackEnabled = true),
            viewModel.stateFlow.value,
        )
        verify { mockSettingsRepository.isOledBlackEnabled = true }
    }

    @Suppress("MaxLineLength")
    @Test
    fun `on DynamicColorsStateFlow value updated, view model isDynamicColorsEnabled state should change`() =
        runTest {
            val viewModel = createViewModel(settingsRepository = mockSettingsRepository)
            viewModel.stateFlow.test {
                assertEquals(
                    DEFAULT_STATE,
                    awaitItem(),
                )
                mutableIsDynamicColorsEnabledFlow.update { true }
                assertEquals(
                    DEFAULT_STATE.copy(isDynamicColorsEnabled = true),
                    awaitItem(),
                )
            }
        }

    @Suppress("MaxLineLength")
    @Test
    fun `DynamicColorsToggle should update state and set themeColorSource to DEFAULT when disabled`() =
        runTest {
            val viewModel = createViewModel()
                .also { it.trySendAction(AppearanceAction.DynamicColorsToggle(false)) }
            assertEquals(
                DEFAULT_STATE.copy(
                    isDynamicColorsEnabled = false,
                    themeColorSource = ThemeColorSource.DEFAULT,
                ),
                viewModel.stateFlow.value,
            )
            verify { mockSettingsRepository.themeColorSource = ThemeColorSource.DEFAULT }
        }

    @Test
    fun `DynamicColorsToggle should update state to show dialog when enabled`() = runTest {
        val viewModel = createViewModel()
            .also { it.trySendAction(AppearanceAction.DynamicColorsToggle(true)) }
        assertEquals(
            DEFAULT_STATE.copy(dialogState = AppearanceState.DialogState.EnableDynamicColors),
            viewModel.stateFlow.value,
        )
        verify(exactly = 0) { mockSettingsRepository.themeColorSource = any() }
    }

    @Suppress("MaxLineLength")
    @Test
    fun `ConfirmEnableDynamicColorsClick should update state and set themeColorSource to WALLPAPER`() =
        runTest {
            val viewModel = createViewModel(
                DEFAULT_STATE.copy(dialogState = AppearanceState.DialogState.EnableDynamicColors),
            )
                .also { it.trySendAction(AppearanceAction.ConfirmEnableDynamicColorsClick) }
            assertEquals(
                DEFAULT_STATE.copy(
                    isDynamicColorsEnabled = true,
                    themeColorSource = ThemeColorSource.WALLPAPER,
                ),
                viewModel.stateFlow.value,
            )
            verify { mockSettingsRepository.themeColorSource = ThemeColorSource.WALLPAPER }
        }

    @Test
    fun `DismissDialog should update state to hide dialog`() = runTest {
        val viewModel = createViewModel(
            DEFAULT_STATE.copy(dialogState = AppearanceState.DialogState.EnableDynamicColors),
        )
            .also { it.trySendAction(AppearanceAction.DismissDialog) }
        assertEquals(DEFAULT_STATE, viewModel.stateFlow.value)
        // Verify that themeColorSource was not changed
        verify(exactly = 0) { mockSettingsRepository.themeColorSource = any() }
    }

    private fun createViewModel(
        state: AppearanceState? = null,
        settingsRepository: SettingsRepository = mockSettingsRepository,
    ) = AppearanceViewModel(
        savedStateHandle = SavedStateHandle().apply {
            set("state", state)
        },
        settingsRepository = settingsRepository,
    )

    companion object {
        private val DEFAULT_STATE = AppearanceState(
            language = AppLanguage.DEFAULT,
            showWebsiteIcons = true,
            theme = AppTheme.DEFAULT,
            isDynamicColorsSupported = true,
            isDynamicColorsEnabled = false,
            themeColorSource = ThemeColorSource.DEFAULT,
            customThemeSeedColor = CustomThemeColorHelper.DEFAULT_SEED_ARGB,
            customSeedHexInput = CustomThemeColorHelper.formatHexColor(
                CustomThemeColorHelper.DEFAULT_SEED_ARGB,
            ),
            isCustomSeedHexInvalid = false,
            isOledBlackEnabled = false,
            dialogState = null,
        )
    }
}
