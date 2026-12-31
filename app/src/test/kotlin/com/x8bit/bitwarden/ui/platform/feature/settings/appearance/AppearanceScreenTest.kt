package com.x8bit.bitwarden.ui.platform.feature.settings.appearance

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.filterToOne
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.core.net.toUri
import com.bitwarden.core.data.repository.util.bufferedMutableSharedFlow
import com.bitwarden.core.util.isBuildVersionAtLeast
import com.bitwarden.ui.platform.feature.settings.appearance.model.AppLanguage
import com.bitwarden.ui.platform.feature.settings.appearance.model.AppTheme
import com.bitwarden.ui.platform.feature.settings.appearance.model.ThemeColorSource
import com.bitwarden.ui.platform.manager.IntentManager
import com.bitwarden.ui.platform.theme.color.CustomThemeColorHelper
import com.bitwarden.ui.util.assertNoDialogExists
import com.x8bit.bitwarden.ui.platform.base.BitwardenComposeTest
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.runs
import io.mockk.unmockkStatic
import io.mockk.verify
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class AppearanceScreenTest : BitwardenComposeTest() {

    private var haveCalledNavigateBack = false
    private val mutableEventFlow = bufferedMutableSharedFlow<AppearanceEvent>()
    private val mutableStateFlow = MutableStateFlow(DEFAULT_STATE)
    private val viewModel = mockk<AppearanceViewModel>(relaxed = true) {
        every { eventFlow } returns mutableEventFlow
        every { stateFlow } returns mutableStateFlow
    }
    private val intentManager: IntentManager = mockk {
        every { launchUri(uri = any()) } just runs
    }

    @Before
    fun setup() {
        mockkStatic(::isBuildVersionAtLeast)
        every { isBuildVersionAtLeast(any()) } returns true
        setContent(
            intentManager = intentManager,
        ) {
            AppearanceScreen(
                onNavigateBack = { haveCalledNavigateBack = true },
                viewModel = viewModel,
            )
        }
    }

    @After
    fun tearDown() {
        unmockkStatic(::isBuildVersionAtLeast)
    }

    @Test
    fun `on back click should send BackClick`() {
        composeTestRule.onNodeWithContentDescription("Back").performClick()
        verify { viewModel.trySendAction(AppearanceAction.BackClick) }
    }

    @Test
    fun `on language row click should display language selection dialog`() {
        composeTestRule
            .onNodeWithContentDescription(label = "Default (System). Language")
            .performScrollTo()
            .performClick()
        composeTestRule
            .onAllNodesWithText("Language")
            .filterToOne(hasAnyAncestor(isDialog()))
            .assertIsDisplayed()
    }

    @Test
    fun `on language selection dialog item click should send LanguageChange`() {
        composeTestRule
            .onNodeWithContentDescription(label = "Default (System). Language")
            .performScrollTo()
            .performClick()
        composeTestRule
            .onAllNodesWithText("Afrikaans")
            .filterToOne(hasAnyAncestor(isDialog()))
            .performClick()
        composeTestRule
            .onAllNodesWithText("Afrikaans")
            .filterToOne(hasAnyAncestor(isDialog()))
            .assertIsNotDisplayed()

        verify {
            viewModel.trySendAction(
                AppearanceAction.LanguageChange(
                    language = AppLanguage.AFRIKAANS,
                ),
            )
        }
    }

    @Test
    fun `on language selection dialog cancel click should dismiss dialog`() {
        composeTestRule
            .onNodeWithContentDescription(label = "Default (System). Language")
            .performScrollTo()
            .performClick()
        composeTestRule
            .onAllNodesWithText("Cancel")
            .filterToOne(hasAnyAncestor(isDialog()))
            .performClick()
        composeTestRule.assertNoDialogExists()
    }

    @Test
    fun `on theme row click should display theme selection dialog`() {
        composeTestRule
            .onNodeWithContentDescription(label = "Default (System). Theme")
            .performScrollTo()
            .performClick()
        composeTestRule
            .onAllNodesWithText("Theme")
            .filterToOne(hasAnyAncestor(isDialog()))
            .assertIsDisplayed()
    }

    @Test
    fun `on theme selection dialog item click should send ThemeChange`() {
        composeTestRule
            .onNodeWithContentDescription(label = "Default (System). Theme")
            .performScrollTo()
            .performClick()
        composeTestRule
            .onAllNodesWithText("Dark")
            .filterToOne(hasAnyAncestor(isDialog()))
            .performClick()
        composeTestRule.assertNoDialogExists()

        verify {
            viewModel.trySendAction(
                AppearanceAction.ThemeChange(
                    theme = AppTheme.DARK,
                ),
            )
        }
    }

    @Test
    fun `on theme selection dialog cancel click should dismiss dialog`() {
        composeTestRule
            .onNodeWithContentDescription(label = "Default (System). Theme")
            .performScrollTo()
            .performClick()
        composeTestRule
            .onAllNodesWithText("Cancel")
            .filterToOne(hasAnyAncestor(isDialog()))
            .performClick()
        composeTestRule.assertNoDialogExists()
    }

    @Test
    fun `black background switch should be hidden in light theme`() {
        composeTestRule.onNodeWithTag("OledBlackSwitch").assertIsDisplayed()

        mutableStateFlow.update { it.copy(theme = AppTheme.LIGHT) }
        composeTestRule.onNodeWithTag("OledBlackSwitch").assertDoesNotExist()
    }

    @Test
    fun `wallpaper option should be hidden below API 31`() {
        mutableStateFlow.update {
            it.copy(
                isDynamicColorsSupported = false,
                dialogState = AppearanceState.DialogState.AccentColorPicker,
            )
        }
        composeTestRule.onNodeWithTag("AccentColorDefaultOption").assertIsDisplayed()
        composeTestRule.onNodeWithTag("AccentColorWallpaperOption").assertDoesNotExist()
    }

    @Test
    fun `accent color row click should send AccentColorRowClick`() {
        composeTestRule
            .onNodeWithTag("AccentColorRow")
            .performScrollTo()
            .performClick()
        verify { viewModel.trySendAction(AppearanceAction.AccentColorRowClick) }
    }

    @Test
    fun `accent color picker dialog swatch click should send preset action`() {
        mutableStateFlow.update {
            it.copy(dialogState = AppearanceState.DialogState.AccentColorPicker)
        }
        composeTestRule
            .onNodeWithTag("SeedColorSwatch_Crimson")
            .assertIsDisplayed()
            .performClick()
        verify {
            viewModel.trySendAction(
                AppearanceAction.CustomThemeSeedPresetClick(0xFFDC2626.toInt()),
            )
        }
    }

    @Test
    fun `custom hex dialog save click should send CustomSeedHexSave`() {
        mutableStateFlow.update {
            it.copy(dialogState = AppearanceState.DialogState.CustomHexInput)
        }
        composeTestRule
            .onNodeWithTag("CustomSeedHexInput")
            .performTextReplacement("#4F46E5")
        composeTestRule
            .onNodeWithTag("SaveCustomSeedHexButton")
            .performClick()
        verify {
            viewModel.trySendAction(AppearanceAction.CustomSeedHexSave("#4F46E5"))
        }
    }

    @Test
    fun `on OledBlackSwitch click should send OledBlackToggle`() {
        composeTestRule
            .onNodeWithTag("OledBlackSwitch")
            .performScrollTo()
            .performClick()
        verify { viewModel.trySendAction(AppearanceAction.OledBlackToggle(true)) }
    }

    @Test
    fun `on show website icons row click should send ShowWebsiteIconsToggled`() {
        composeTestRule.onNodeWithText("Show website icons")
            .performScrollTo()
            .performClick()
        verify { viewModel.trySendAction(AppearanceAction.ShowWebsiteIconsToggle(true)) }
    }

    @Test
    fun `on show website icons tooltip click should send ShowWebsiteIconsToggled`() {
        composeTestRule
            .onNodeWithContentDescription(label = "Show website icons help, External link")
            .performScrollTo()
            .performClick()
        verify {
            viewModel.trySendAction(AppearanceAction.ShowWebsiteIconsTooltipClick)
        }
    }

    @Test
    fun `on NavigateBack should call onNavigateBack`() {
        mutableEventFlow.tryEmit(AppearanceEvent.NavigateBack)
        assertTrue(haveCalledNavigateBack)
    }

    @Test
    fun `on NavigateToWebsiteIconsHelp should call launchUri`() {
        mutableEventFlow.tryEmit(AppearanceEvent.NavigateToWebsiteIconsHelp)
        verify {
            intentManager.launchUri("https://bitwarden.com/help/website-icons/".toUri())
        }
    }

    @Test
    fun `on ConfirmEnableDynamicColorsClick should send ConfirmEnableDynamicColorsClick`() {
        mutableStateFlow.update {
            it.copy(dialogState = AppearanceState.DialogState.EnableDynamicColors)
        }
        composeTestRule.onAllNodesWithText(text = "Okay")
            .filterToOne(hasAnyAncestor(isDialog()))
            .performClick()
        verify { viewModel.trySendAction(AppearanceAction.ConfirmEnableDynamicColorsClick) }
    }

    @Test
    fun `on DismissDialog should send DismissDialog`() {
        mutableStateFlow.update {
            it.copy(dialogState = AppearanceState.DialogState.EnableDynamicColors)
        }
        composeTestRule.onAllNodesWithText("Cancel")
            .filterToOne(hasAnyAncestor(isDialog()))
            .performClick()
        verify { viewModel.trySendAction(AppearanceAction.DismissDialog) }
    }
}

private val DEFAULT_STATE = AppearanceState(
    language = AppLanguage.DEFAULT,
    showWebsiteIcons = false,
    theme = AppTheme.DEFAULT,
    isDynamicColorsEnabled = false,
    isDynamicColorsSupported = true,
    themeColorSource = ThemeColorSource.DEFAULT,
    customThemeSeedColor = CustomThemeColorHelper.DEFAULT_SEED_ARGB,
    customSeedHexInput = CustomThemeColorHelper.formatHexColor(
        CustomThemeColorHelper.DEFAULT_SEED_ARGB,
    ),
    isCustomSeedHexInvalid = false,
    isOledBlackEnabled = false,
    dialogState = null,
)
