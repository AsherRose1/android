package com.x8bit.bitwarden.ui.platform.feature.settings.appearance

import android.content.res.Resources
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberTopAppBarState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bitwarden.ui.platform.base.util.EventsEffect
import com.bitwarden.ui.platform.base.util.standardHorizontalMargin
import com.bitwarden.ui.platform.components.appbar.BitwardenTopAppBar
import com.bitwarden.ui.platform.components.button.model.BitwardenHelpButtonData
import com.bitwarden.ui.platform.components.dialog.BitwardenTwoButtonDialog
import com.bitwarden.ui.platform.components.dropdown.BitwardenMultiSelectButton
import com.bitwarden.ui.platform.components.field.BitwardenTextField
import com.bitwarden.ui.platform.components.model.CardStyle
import com.bitwarden.ui.platform.components.scaffold.BitwardenScaffold
import com.bitwarden.ui.platform.components.toggle.BitwardenSwitch
import com.bitwarden.ui.platform.components.util.rememberVectorPainter
import com.bitwarden.ui.platform.composition.LocalIntentManager
import com.bitwarden.ui.platform.feature.settings.appearance.model.AppLanguage
import com.bitwarden.ui.platform.feature.settings.appearance.model.AppTheme
import com.bitwarden.ui.platform.feature.settings.appearance.model.ThemeColorSource
import com.bitwarden.ui.platform.manager.IntentManager
import com.bitwarden.ui.platform.resource.BitwardenDrawable
import com.bitwarden.ui.platform.resource.BitwardenString
import com.bitwarden.ui.platform.theme.BitwardenTheme
import com.bitwarden.ui.platform.theme.color.CustomThemeColorHelper
import com.bitwarden.ui.platform.util.displayLabel
import kotlinx.collections.immutable.toImmutableList

/**
 * Displays the appearance screen.
 */
@Suppress("LongMethod")
@Composable
fun AppearanceScreen(
    onNavigateBack: () -> Unit,
    viewModel: AppearanceViewModel = hiltViewModel(),
    intentManager: IntentManager = LocalIntentManager.current,
) {
    val state by viewModel.stateFlow.collectAsStateWithLifecycle()
    EventsEffect(viewModel = viewModel) { event ->
        when (event) {
            AppearanceEvent.NavigateBack -> onNavigateBack.invoke()
            AppearanceEvent.NavigateToWebsiteIconsHelp -> {
                intentManager.launchUri("https://bitwarden.com/help/website-icons/".toUri())
            }
        }
    }

    AppearanceDialogs(
        dialogState = state.dialogState,
        onConfirmEnableDynamicColorsClick = {
            viewModel.trySendAction(AppearanceAction.ConfirmEnableDynamicColorsClick)
        },
        onDismissDialog = { viewModel.trySendAction(AppearanceAction.DismissDialog) },
    )

    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior(rememberTopAppBarState())
    BitwardenScaffold(
        modifier = Modifier
            .fillMaxSize()
            .nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            BitwardenTopAppBar(
                title = stringResource(id = BitwardenString.appearance),
                scrollBehavior = scrollBehavior,
                navigationIcon = rememberVectorPainter(id = BitwardenDrawable.ic_back),
                navigationIconContentDescription = stringResource(id = BitwardenString.back),
                onNavigationIconClick = { viewModel.trySendAction(AppearanceAction.BackClick) },
            )
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState()),
        ) {
            Spacer(modifier = Modifier.height(height = 12.dp))
            LanguageSelectionRow(
                currentSelection = state.language,
                onLanguageSelection = {
                    viewModel.trySendAction(AppearanceAction.LanguageChange(it))
                },
                modifier = Modifier
                    .testTag("LanguageChooser")
                    .standardHorizontalMargin()
                    .fillMaxWidth(),
            )
            Spacer(modifier = Modifier.height(height = 8.dp))
            ThemeSelectionRow(
                currentSelection = state.theme,
                onThemeSelection = { viewModel.trySendAction(AppearanceAction.ThemeChange(it)) },
                modifier = Modifier
                    .testTag("ThemeChooser")
                    .standardHorizontalMargin()
                    .fillMaxWidth(),
            )
            Spacer(modifier = Modifier.height(height = 8.dp))
            ThemeColorSourceSelectionRow(
                currentSelection = state.themeColorSource,
                availableSources = state.availableThemeColorSources,
                isDynamicColorsSupported = state.isDynamicColorsSupported,
                onThemeColorSourceSelection = {
                    viewModel.trySendAction(AppearanceAction.ThemeColorSourceChange(it))
                },
                modifier = Modifier
                    .testTag("ThemeColorSourceChooser")
                    .standardHorizontalMargin()
                    .fillMaxWidth(),
            )
            Spacer(modifier = Modifier.height(height = 8.dp))
            if (state.themeColorSource == ThemeColorSource.MANUAL_SEED) {
                CustomSeedColorPickerSection(
                    selectedSeedArgb = state.customThemeSeedColor,
                    hexInput = state.customSeedHexInput,
                    isHexInvalid = state.isCustomSeedHexInvalid,
                    onPresetClick = { argb ->
                        viewModel.trySendAction(AppearanceAction.CustomThemeSeedPresetClick(argb))
                    },
                    onHexInputChange = { hex ->
                        viewModel.trySendAction(AppearanceAction.CustomSeedHexInputChange(hex))
                    },
                )
                Spacer(modifier = Modifier.height(height = 8.dp))
            }
            BitwardenSwitch(
                label = stringResource(id = BitwardenString.oled_true_black),
                supportingText = stringResource(id = BitwardenString.oled_true_black_description),
                isChecked = state.isOledBlackEnabled,
                onCheckedChange = {
                    viewModel.trySendAction(AppearanceAction.OledBlackToggle(it))
                },
                cardStyle = CardStyle.Full,
                modifier = Modifier
                    .testTag("OledBlackSwitch")
                    .fillMaxWidth()
                    .standardHorizontalMargin(),
            )
            Spacer(modifier = Modifier.height(height = 8.dp))
            BitwardenSwitch(
                label = stringResource(id = BitwardenString.show_website_icons),
                supportingText = stringResource(
                    id = BitwardenString.show_website_icons_description,
                ),
                isChecked = state.showWebsiteIcons,
                onCheckedChange = {
                    viewModel.trySendAction(AppearanceAction.ShowWebsiteIconsToggle(it))
                },
                helpData = BitwardenHelpButtonData(
                    onClick = {
                        viewModel.trySendAction(AppearanceAction.ShowWebsiteIconsTooltipClick)
                    },
                    contentDescription = stringResource(
                        id = BitwardenString.show_website_icons_help,
                    ),
                    isExternalLink = true,
                ),
                cardStyle = CardStyle.Full,
                modifier = Modifier
                    .testTag("ShowWebsiteIconsSwitch")
                    .fillMaxWidth()
                    .standardHorizontalMargin(),
            )
            Spacer(modifier = Modifier.height(height = 16.dp))
            Spacer(modifier = Modifier.navigationBarsPadding())
        }
    }
}

@Composable
private fun AppearanceDialogs(
    dialogState: AppearanceState.DialogState?,
    onConfirmEnableDynamicColorsClick: () -> Unit,
    onDismissDialog: () -> Unit,
) {
    when (dialogState) {
        AppearanceState.DialogState.EnableDynamicColors -> {
            BitwardenTwoButtonDialog(
                title = stringResource(id = BitwardenString.use_dynamic_colors_question),
                message = stringResource(
                    id = BitwardenString.dynamic_colors_may_not_adhere_to_accessibility_guidelines,
                ),
                confirmButtonText = stringResource(BitwardenString.okay),
                dismissButtonText = stringResource(BitwardenString.cancel),
                onConfirmClick = onConfirmEnableDynamicColorsClick,
                onDismissClick = onDismissDialog,
                onDismissRequest = onDismissDialog,
            )
        }

        else -> Unit
    }
}

@Composable
private fun LanguageSelectionRow(
    currentSelection: AppLanguage,
    onLanguageSelection: (AppLanguage) -> Unit,
    modifier: Modifier = Modifier,
    resources: Resources = LocalResources.current,
) {
    BitwardenMultiSelectButton(
        label = stringResource(id = BitwardenString.language),
        options = AppLanguage.entries.map { it.text() }.toImmutableList(),
        selectedOption = currentSelection.text(),
        onOptionSelected = { selectedLanguage ->
            onLanguageSelection(
                AppLanguage.entries.first { selectedLanguage == it.text.toString(resources) },
            )
        },
        cardStyle = CardStyle.Full,
        modifier = modifier,
    )
}

@Composable
private fun ThemeSelectionRow(
    currentSelection: AppTheme,
    onThemeSelection: (AppTheme) -> Unit,
    modifier: Modifier = Modifier,
    resources: Resources = LocalResources.current,
) {
    BitwardenMultiSelectButton(
        label = stringResource(id = BitwardenString.theme),
        options = AppTheme.entries.map { it.displayLabel() }.toImmutableList(),
        selectedOption = currentSelection.displayLabel(),
        onOptionSelected = { selectedTheme ->
            onThemeSelection(
                AppTheme.entries.first { selectedTheme == it.displayLabel.toString(resources) },
            )
        },
        supportingText = stringResource(id = BitwardenString.theme_description),
        cardStyle = CardStyle.Full,
        modifier = modifier,
    )
}

@Composable
private fun ThemeColorSourceSelectionRow(
    currentSelection: ThemeColorSource,
    availableSources: List<ThemeColorSource>,
    isDynamicColorsSupported: Boolean,
    onThemeColorSourceSelection: (ThemeColorSource) -> Unit,
    modifier: Modifier = Modifier,
    resources: Resources = LocalResources.current,
) {
    BitwardenMultiSelectButton(
        label = stringResource(id = BitwardenString.theme_color_source),
        options = availableSources.map { it.displayLabel() }.toImmutableList(),
        selectedOption = currentSelection.displayLabel(),
        onOptionSelected = { selectedLabel ->
            onThemeColorSourceSelection(
                availableSources.first { selectedLabel == it.displayLabel.toString(resources) },
            )
        },
        supportingText = stringResource(
            id = if (isDynamicColorsSupported) {
                BitwardenString.theme_color_source_description
            } else {
                BitwardenString.theme_color_source_description_no_wallpaper
            },
        ),
        cardStyle = CardStyle.Full,
        modifier = modifier,
    )
}

@Composable
private fun CustomSeedColorPickerSection(
    selectedSeedArgb: Int,
    hexInput: String,
    isHexInvalid: Boolean,
    onPresetClick: (Int) -> Unit,
    onHexInputChange: (String) -> Unit,
) {
    Column(
        modifier = Modifier
            .standardHorizontalMargin()
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(BitwardenTheme.colorScheme.background.secondary)
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Text(
            text = stringResource(id = BitwardenString.custom_theme_seed_color),
            style = BitwardenTheme.typography.labelLarge,
            color = BitwardenTheme.colorScheme.text.primary,
        )
        Spacer(modifier = Modifier.height(height = 10.dp))
        CustomThemeColorHelper.PRESET_SEEDS.chunked(size = 4).forEachIndexed { rowIndex, rowSeeds ->
            if (rowIndex > 0) {
                Spacer(modifier = Modifier.height(height = 10.dp))
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                rowSeeds.forEach { preset ->
                    val isSelected = (preset.argb and 0xFFFFFF) == (selectedSeedArgb and 0xFFFFFF)
                    val checkTint = if (
                        CustomThemeColorHelper.contrastRatio(0xFF000000.toInt(), preset.argb) >= 4.5
                    ) {
                        Color.Black
                    } else {
                        Color.White
                    }
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(Color(preset.argb))
                            .border(
                                width = if (isSelected) 2.5.dp else 1.dp,
                                color = if (isSelected) {
                                    BitwardenTheme.colorScheme.text.primary
                                } else {
                                    BitwardenTheme.colorScheme.stroke.divider
                                },
                                shape = CircleShape,
                            )
                            .clickable { onPresetClick(preset.argb) }
                            .semantics { contentDescription = preset.name }
                            .testTag("SeedColorSwatch_${preset.name}"),
                    ) {
                        if (isSelected) {
                            Icon(
                                painter = rememberVectorPainter(id = BitwardenDrawable.ic_check_mark),
                                contentDescription = null,
                                tint = checkTint,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }
        }
    }
    Spacer(modifier = Modifier.height(height = 8.dp))
    BitwardenTextField(
        label = stringResource(id = BitwardenString.custom_theme_seed_hex_label),
        value = hexInput,
        onValueChange = onHexInputChange,
        placeholder = stringResource(id = BitwardenString.custom_theme_seed_hex_placeholder),
        supportingText = stringResource(
            id = if (isHexInvalid) {
                BitwardenString.custom_theme_seed_hex_invalid
            } else {
                BitwardenString.custom_theme_seed_hex_supporting
            },
        ),
        isError = isHexInvalid,
        singleLine = true,
        cardStyle = CardStyle.Full,
        textFieldTestTag = "CustomSeedHexInput",
        modifier = Modifier
            .standardHorizontalMargin()
            .fillMaxWidth(),
    )
}
