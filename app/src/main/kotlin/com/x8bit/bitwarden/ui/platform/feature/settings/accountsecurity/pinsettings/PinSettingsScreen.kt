package com.x8bit.bitwarden.ui.platform.feature.settings.accountsecurity.pinsettings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberTopAppBarState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bitwarden.ui.platform.base.util.EventsEffect
import com.bitwarden.ui.platform.base.util.LifecycleEventEffect
import com.bitwarden.ui.platform.base.util.standardHorizontalMargin
import com.bitwarden.ui.platform.components.appbar.BitwardenTopAppBar
import com.bitwarden.ui.platform.components.button.BitwardenFilledButton
import com.bitwarden.ui.platform.components.button.BitwardenTextButton
import com.bitwarden.ui.platform.components.dialog.BitwardenBasicDialog
import com.bitwarden.ui.platform.components.dialog.BitwardenLoadingDialog
import com.bitwarden.ui.platform.components.dialog.BitwardenTwoButtonDialog
import com.bitwarden.ui.platform.components.field.BitwardenPasswordField
import com.bitwarden.ui.platform.components.model.CardStyle
import com.bitwarden.ui.platform.components.row.BitwardenTextRow
import com.bitwarden.ui.platform.components.scaffold.BitwardenScaffold
import com.bitwarden.ui.platform.components.util.rememberVectorPainter
import com.bitwarden.ui.platform.resource.BitwardenDrawable
import com.bitwarden.ui.platform.resource.BitwardenString
import com.bitwarden.ui.platform.theme.BitwardenTheme
import com.x8bit.bitwarden.ui.platform.feature.settings.accountsecurity.PinInputDialog

private const val MIN_DURESS_PIN_LENGTH = 4

/**
 * Displays the gated Secure PIN and Duress PIN settings screen.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Suppress("LongMethod")
@Composable
fun PinSettingsScreen(
    onNavigateBack: () -> Unit,
    viewModel: PinSettingsViewModel = hiltViewModel(),
) {
    val state by viewModel.stateFlow.collectAsStateWithLifecycle()
    EventsEffect(viewModel = viewModel) { event ->
        when (event) {
            PinSettingsEvent.NavigateBack -> onNavigateBack()
        }
    }

    when (val dialog = state.dialog) {
        is PinSettingsState.Dialog.Loading -> BitwardenLoadingDialog(text = dialog.message())
        is PinSettingsState.Dialog.Error -> BitwardenBasicDialog(
            title = dialog.title(),
            message = dialog.message(),
            onDismissRequest = { viewModel.trySendAction(PinSettingsAction.DismissDialog) },
        )

        null -> Unit
    }

    var showChangePinDialog by rememberSaveable { mutableStateOf(false) }
    var pendingNewPin by remember { mutableStateOf<String?>(null) }

    LifecycleEventEffect { _, event ->
        if (event == Lifecycle.Event.ON_STOP) {
            showChangePinDialog = false
            pendingNewPin = null
            viewModel.trySendAction(PinSettingsAction.AppBackgrounded)
        }
    }

    if (showChangePinDialog) {
        PinInputDialog(
            onCancelClick = { showChangePinDialog = false },
            onDismissRequest = { showChangePinDialog = false },
            isPinCreation = true,
            onSubmitClick = { submittedPin ->
                showChangePinDialog = false
                if (state.isUnlockWithPasswordEnabled) {
                    pendingNewPin = submittedPin
                } else {
                    viewModel.trySendAction(
                        PinSettingsAction.ChangePinSubmit(
                            pin = submittedPin,
                            shouldRequireMasterPasswordOnRestart = false,
                        ),
                    )
                }
            },
        )
    }

    pendingNewPin?.let { pin ->
        BitwardenTwoButtonDialog(
            title = stringResource(id = BitwardenString.require_master_password_on_app_restart),
            message = stringResource(id = BitwardenString.pin_require_master_password_restart),
            confirmButtonText = stringResource(id = BitwardenString.yes),
            dismissButtonText = stringResource(id = BitwardenString.no),
            onConfirmClick = {
                pendingNewPin = null
                viewModel.trySendAction(
                    PinSettingsAction.ChangePinSubmit(
                        pin = pin,
                        shouldRequireMasterPasswordOnRestart = true,
                    ),
                )
            },
            onDismissClick = {
                pendingNewPin = null
                viewModel.trySendAction(
                    PinSettingsAction.ChangePinSubmit(
                        pin = pin,
                        shouldRequireMasterPasswordOnRestart = false,
                    ),
                )
            },
            onDismissRequest = { pendingNewPin = null },
        )
    }

    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior(rememberTopAppBarState())
    BitwardenScaffold(
        modifier = Modifier.fillMaxSize(),
        topBar = {
            BitwardenTopAppBar(
                title = stringResource(
                    id = if (state.isDuressSetupVisible) {
                        BitwardenString.duress_pin
                    } else {
                        BitwardenString.unlock_with_pin
                    },
                ),
                scrollBehavior = scrollBehavior,
                navigationIcon = rememberVectorPainter(id = BitwardenDrawable.ic_back),
                navigationIconContentDescription = stringResource(id = BitwardenString.back),
                onNavigationIconClick = { viewModel.trySendAction(PinSettingsAction.BackClick) },
            )
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .standardHorizontalMargin(),
        ) {
            Spacer(modifier = Modifier.height(12.dp))
            when {
                !state.isUnlocked -> PinGateContent(
                    state = state,
                    onInputChange = {
                        viewModel.trySendAction(PinSettingsAction.GateInputChange(it))
                    },
                    onSubmitClick = { viewModel.trySendAction(PinSettingsAction.GateSubmitClick) },
                    onToggleMethodClick = {
                        viewModel.trySendAction(PinSettingsAction.ToggleGateMethodClick)
                    },
                )

                state.isDuressSetupVisible -> DuressSetupContent(
                    state = state,
                    onRecoveryCheckedChange = {
                        viewModel.trySendAction(PinSettingsAction.RecoveryCodeCheckedChange(it))
                    },
                    onSubmit = { pin ->
                        viewModel.trySendAction(PinSettingsAction.DuressPinSubmit(pin = pin))
                    },
                )

                else -> {
                    BitwardenTextRow(
                        text = stringResource(id = BitwardenString.change_pin),
                        onClick = { showChangePinDialog = true },
                        cardStyle = CardStyle.Top(),
                        modifier = Modifier
                            .testTag(tag = "ChangePinRow")
                            .fillMaxWidth(),
                    )
                    BitwardenTextRow(
                        text = stringResource(id = BitwardenString.turn_off_pin),
                        onClick = { viewModel.trySendAction(PinSettingsAction.TurnOffPinClick) },
                        cardStyle = CardStyle.Bottom,
                        modifier = Modifier
                            .testTag(tag = "TurnOffPinRow")
                            .fillMaxWidth(),
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    if (state.isDuressPinEnabled) {
                        BitwardenTextRow(
                            text = stringResource(id = BitwardenString.change_duress_pin),
                            onClick = {
                                viewModel.trySendAction(PinSettingsAction.OpenDuressSetupClick)
                            },
                            cardStyle = CardStyle.Top(),
                            modifier = Modifier
                                .testTag(tag = "ChangeDuressPinRow")
                                .fillMaxWidth(),
                        )
                        BitwardenTextRow(
                            text = stringResource(id = BitwardenString.remove_duress_pin),
                            onClick = {
                                viewModel.trySendAction(PinSettingsAction.RemoveDuressPinClick)
                            },
                            cardStyle = CardStyle.Bottom,
                            modifier = Modifier
                                .testTag(tag = "RemoveDuressPinRow")
                                .fillMaxWidth(),
                        )
                    } else {
                        BitwardenTextRow(
                            text = stringResource(id = BitwardenString.set_up_duress_pin),
                            onClick = {
                                viewModel.trySendAction(PinSettingsAction.OpenDuressSetupClick)
                            },
                            cardStyle = CardStyle.Full,
                            modifier = Modifier
                                .testTag(tag = "SetUpDuressPinRow")
                                .fillMaxWidth(),
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.navigationBarsPadding())
        }
    }
}

@Composable
private fun PinGateContent(
    state: PinSettingsState,
    onInputChange: (String) -> Unit,
    onSubmitClick: () -> Unit,
    onToggleMethodClick: () -> Unit,
) {
    Text(
        text = stringResource(
            id = if (state.useMasterPasswordGate) {
                BitwardenString.pin_settings_gate_password_title
            } else {
                BitwardenString.pin_settings_gate_title
            },
        ),
        style = BitwardenTheme.typography.titleMedium,
        color = BitwardenTheme.colorScheme.text.primary,
    )
    Spacer(modifier = Modifier.height(12.dp))
    BitwardenPasswordField(
        label = stringResource(
            id = if (state.useMasterPasswordGate) {
                BitwardenString.master_password
            } else {
                BitwardenString.pin
            },
        ),
        value = state.gateInput,
        onValueChange = onInputChange,
        keyboardType = if (state.useMasterPasswordGate) {
            KeyboardType.Password
        } else {
            KeyboardType.NumberPassword
        },
        autoFocus = true,
        cardStyle = CardStyle.Full,
        passwordFieldTestTag = "PinSettingsGateInput",
        modifier = Modifier.fillMaxWidth(),
    )
    state.gateError?.let { errorText ->
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = errorText(),
            style = BitwardenTheme.typography.bodySmall,
            color = BitwardenTheme.colorScheme.status.error,
        )
    }
    Spacer(modifier = Modifier.height(16.dp))
    BitwardenFilledButton(
        label = stringResource(id = BitwardenString.submit),
        onClick = onSubmitClick,
        isEnabled = state.gateInput.isNotEmpty(),
        modifier = Modifier
            .testTag(tag = "PinSettingsGateSubmitButton")
            .fillMaxWidth(),
    )
    if (state.isUnlockWithPasswordEnabled) {
        Spacer(modifier = Modifier.height(8.dp))
        BitwardenTextButton(
            label = stringResource(
                id = if (state.useMasterPasswordGate) {
                    BitwardenString.pin_settings_use_pin
                } else {
                    BitwardenString.pin_settings_use_master_password
                },
            ),
            onClick = onToggleMethodClick,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun DuressSetupContent(
    state: PinSettingsState,
    onRecoveryCheckedChange: (Boolean) -> Unit,
    onSubmit: (String) -> Unit,
) {
    var pin by remember { mutableStateOf("") }
    var confirmPin by remember { mutableStateOf("") }
    val isReady = state.isRecoveryCodeChecked &&
        pin.length >= MIN_DURESS_PIN_LENGTH &&
        pin == confirmPin

    Text(
        text = stringResource(id = BitwardenString.duress_setup_line_wipe),
        style = BitwardenTheme.typography.bodyMedium,
        color = BitwardenTheme.colorScheme.text.primary,
    )
    Spacer(modifier = Modifier.height(8.dp))
    Text(
        text = stringResource(id = BitwardenString.duress_setup_line_server),
        style = BitwardenTheme.typography.bodyMedium,
        color = BitwardenTheme.colorScheme.text.primary,
    )
    Spacer(modifier = Modifier.height(8.dp))
    Text(
        text = stringResource(id = BitwardenString.duress_setup_line_recovery),
        style = BitwardenTheme.typography.bodyMedium,
        color = BitwardenTheme.colorScheme.text.primary,
    )
    Spacer(modifier = Modifier.height(12.dp))
    Text(
        text = stringResource(id = BitwardenString.duress_pin_warning_pin_screen_only),
        style = BitwardenTheme.typography.bodySmall,
        color = BitwardenTheme.colorScheme.text.secondary,
    )
    if (state.isPasswordOnRestartRequiredWithPin) {
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = stringResource(
                id = BitwardenString.duress_pin_warning_restart_master_password,
            ),
            style = BitwardenTheme.typography.bodySmall,
            color = BitwardenTheme.colorScheme.text.secondary,
        )
    }
    if (state.isUnlockWithBiometricsEnabled || state.isUnlockWithDeviceCredentialEnabled) {
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = stringResource(id = BitwardenString.duress_pin_warning_biometrics),
            style = BitwardenTheme.typography.bodySmall,
            color = BitwardenTheme.colorScheme.text.secondary,
        )
    }
    Spacer(modifier = Modifier.height(12.dp))
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Checkbox(
            checked = state.isRecoveryCodeChecked,
            onCheckedChange = onRecoveryCheckedChange,
            modifier = Modifier.testTag(tag = "DuressRecoveryCheckbox"),
        )
        Text(
            text = stringResource(id = BitwardenString.duress_setup_recovery_checkbox),
            style = BitwardenTheme.typography.bodyMedium,
            color = BitwardenTheme.colorScheme.text.primary,
            modifier = Modifier.padding(start = 8.dp),
        )
    }
    Spacer(modifier = Modifier.height(12.dp))
    BitwardenPasswordField(
        label = stringResource(id = BitwardenString.duress_pin),
        value = pin,
        onValueChange = { pin = it.filter { ch -> ch.isDigit() } },
        keyboardType = KeyboardType.NumberPassword,
        cardStyle = CardStyle.Top(),
        passwordFieldTestTag = "DuressSetupPinField",
        modifier = Modifier.fillMaxWidth(),
    )
    BitwardenPasswordField(
        label = stringResource(id = BitwardenString.confirm_duress_pin),
        value = confirmPin,
        onValueChange = { confirmPin = it.filter { ch -> ch.isDigit() } },
        keyboardType = KeyboardType.NumberPassword,
        cardStyle = CardStyle.Bottom,
        passwordFieldTestTag = "DuressSetupConfirmPinField",
        modifier = Modifier.fillMaxWidth(),
    )
    Spacer(modifier = Modifier.height(16.dp))
    BitwardenFilledButton(
        label = stringResource(id = BitwardenString.save),
        onClick = { onSubmit(pin) },
        isEnabled = isReady,
        modifier = Modifier
            .testTag(tag = "DuressSetupSaveButton")
            .fillMaxWidth(),
    )
}
