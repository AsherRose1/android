package com.x8bit.bitwarden.ui.auth.feature.vaultunlock

import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberTopAppBarState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bitwarden.ui.platform.base.util.EventsEffect
import com.bitwarden.ui.platform.base.util.standardHorizontalMargin
import com.bitwarden.ui.platform.components.account.BitwardenAccountActionItem
import com.bitwarden.ui.platform.components.account.BitwardenAccountSwitcher
import com.bitwarden.ui.platform.components.account.dialog.BitwardenLogoutConfirmationDialog
import com.bitwarden.ui.platform.components.appbar.BitwardenTopAppBar
import com.bitwarden.ui.platform.components.appbar.action.BitwardenOverflowActionItem
import com.bitwarden.ui.platform.components.appbar.model.OverflowMenuItemData
import com.bitwarden.ui.platform.components.button.BitwardenFilledButton
import com.bitwarden.ui.platform.components.button.BitwardenOutlinedButton
import com.bitwarden.ui.platform.components.dialog.BitwardenBasicDialog
import com.bitwarden.ui.platform.components.dialog.BitwardenLoadingDialog
import com.bitwarden.ui.platform.components.field.BitwardenPasswordField
import com.bitwarden.ui.platform.components.model.CardStyle
import com.bitwarden.ui.platform.components.scaffold.BitwardenScaffold
import com.bitwarden.ui.platform.components.support.BitwardenSupportingContent
import com.bitwarden.ui.platform.composition.LocalBiometricsManager
import com.bitwarden.ui.platform.manager.biometrics.BiometricsManager
import com.bitwarden.ui.platform.resource.BitwardenString
import com.bitwarden.ui.platform.theme.BitwardenTheme
import com.x8bit.bitwarden.MainViewModel
import com.x8bit.bitwarden.data.auth.repository.model.VaultUnlockType
import com.x8bit.bitwarden.ui.auth.feature.vaultunlock.util.inputFieldVisibilityToggleTestTag
import com.x8bit.bitwarden.ui.auth.feature.vaultunlock.util.unlockScreenInputLabel
import com.x8bit.bitwarden.ui.auth.feature.vaultunlock.util.unlockScreenInputTestTag
import com.x8bit.bitwarden.ui.auth.feature.vaultunlock.util.unlockScreenKeyboardType
import com.x8bit.bitwarden.ui.auth.feature.vaultunlock.util.unlockScreenMessage
import com.x8bit.bitwarden.ui.auth.feature.vaultunlock.util.unlockScreenTitle
import com.x8bit.bitwarden.ui.credentials.manager.CredentialProviderCompletionManager
import com.x8bit.bitwarden.ui.credentials.manager.model.AssertFido2CredentialResult
import com.x8bit.bitwarden.ui.credentials.manager.model.GetCredentialsResult
import com.x8bit.bitwarden.ui.platform.composition.LocalCredentialProviderCompletionManager
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.delay
import javax.crypto.Cipher
import kotlin.time.Duration.Companion.milliseconds

/**
 * Time slice to delay auto-focusing on the password/pin field. Because of the refresh that
 * takes place when switching accounts or changing the lock status we want to delay this
 * longer than the delay in place for sending those actions in [MainViewModel]
 * defined by `ANIMATION_REFRESH_DELAY`. We need to  ensure this value is
 * always greater.
 */
private const val AUTO_FOCUS_DELAY = 575L

/**
 * The top level composable for the Vault Unlock screen.
 */
@Suppress("LongMethod", "CyclomaticComplexMethod")
@Composable
fun VaultUnlockScreen(
    viewModel: VaultUnlockViewModel,
    biometricsManager: BiometricsManager = LocalBiometricsManager.current,
    focusManager: FocusManager = LocalFocusManager.current,
    credentialProviderCompletionManager: CredentialProviderCompletionManager =
        LocalCredentialProviderCompletionManager.current,
) {
    val state by viewModel.stateFlow.collectAsStateWithLifecycle()
    val isUnlockSupported = if (state.isDeviceCredentialEnabled) {
        biometricsManager.isDeviceCredentialSupported
    } else {
        biometricsManager.isBiometricsSupported
    }
    LaunchedEffect(state.requiresBiometricsLogin, isUnlockSupported) {
        if (state.requiresBiometricsLogin && !isUnlockSupported) {
            viewModel.trySendAction(VaultUnlockAction.BiometricsNoLongerSupported)
        }
    }

    val onBiometricsUnlockSuccess: (cipher: Cipher) -> Unit = {
        viewModel.trySendAction(VaultUnlockAction.BiometricsUnlockSuccess(it))
    }
    val onBiometricsLockOut: () -> Unit = {
        viewModel.trySendAction(VaultUnlockAction.BiometricsLockOut)
    }

    EventsEffect(viewModel = viewModel) { event ->
        when (event) {
            is VaultUnlockEvent.PromptForBiometrics -> {
                biometricsManager.promptBiometrics(
                    onSuccess = onBiometricsUnlockSuccess,
                    onCancel = {
                        // no-op
                    },
                    onError = {
                        // no-op
                    },
                    onLockOut = onBiometricsLockOut,
                    cipher = event.cipher,
                )
            }

            is VaultUnlockEvent.PromptForDeviceCredential -> {
                biometricsManager.promptDeviceCredential(
                    onSuccess = onBiometricsUnlockSuccess,
                    onCancel = {
                        // no-op
                    },
                    onError = {
                        // no-op
                    },
                    onLockOut = onBiometricsLockOut,
                    cipher = event.cipher,
                )
            }

            is VaultUnlockEvent.Fido2CredentialAssertionError -> {
                credentialProviderCompletionManager.completeFido2Assertion(
                    result = AssertFido2CredentialResult.Error(message = event.message),
                )
            }

            is VaultUnlockEvent.GetCredentialsError -> {
                credentialProviderCompletionManager.completeProviderGetCredentialsRequest(
                    result = GetCredentialsResult.Error(message = event.message),
                )
            }
        }
    }

    var accountMenuVisible by rememberSaveable { mutableStateOf(false) }
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior(
        state = rememberTopAppBarState(),
        canScroll = { !accountMenuVisible },
    )

    // Dynamic dialogs
    when (val dialog = state.dialog) {
        is VaultUnlockState.VaultUnlockDialog.Error -> BitwardenBasicDialog(
            title = dialog.title(),
            message = dialog.message(),
            onDismissRequest = { viewModel.trySendAction(VaultUnlockAction.DismissDialog) },
            throwable = dialog.throwable,
        )

        VaultUnlockState.VaultUnlockDialog.Loading -> BitwardenLoadingDialog(
            text = stringResource(id = BitwardenString.loading),
        )

        VaultUnlockState.VaultUnlockDialog.BiometricsNoLongerSupported -> {
            BitwardenBasicDialog(
                title = stringResource(id = BitwardenString.biometrics_no_longer_supported_title),
                message = stringResource(id = BitwardenString.biometrics_no_longer_supported),
                onDismissRequest = remember {
                    {
                        viewModel.trySendAction(
                            VaultUnlockAction.DismissBiometricsNoLongerSupportedDialog,
                        )
                    }
                },
            )
        }

        null -> Unit
    }

    // Static dialogs
    var showLogoutConfirmationDialog by remember { mutableStateOf(false) }
    if (showLogoutConfirmationDialog) {
        BitwardenLogoutConfirmationDialog(
            onDismissRequest = { showLogoutConfirmationDialog = false },
            onConfirmClick = {
                showLogoutConfirmationDialog = false
                viewModel.trySendAction(VaultUnlockAction.ConfirmLogoutClick)
            },
        )
    }

    val rootFocusRequester = remember { FocusRequester() }
    LaunchedEffect(state.vaultUnlockType) {
        if (state.vaultUnlockType == VaultUnlockType.PIN) {
            rootFocusRequester.requestFocus()
        }
    }
    var isPinFieldFocused by remember { mutableStateOf(false) }
    var focusedOtherControls by remember { mutableStateOf<Set<String>>(emptySet()) }
    val otherControlFocusModifier: (String) -> Modifier = { control ->
        Modifier.onFocusChanged { focusState ->
            focusedOtherControls = if (focusState.hasFocus) {
                focusedOtherControls + control
            } else {
                focusedOtherControls - control
            }
        }
    }

    // Content
    BitwardenScaffold(
        modifier = Modifier
            .fillMaxSize()
            .testTag("VaultUnlockRoot")
            .focusRequester(rootFocusRequester)
            .focusable()
            .onPreviewKeyEvent { keyEvent ->
                handlePinHardwareKeyEvent(
                    keyEvent = keyEvent,
                    state = state,
                    context = PinHardwareKeyContext(
                        accountMenuVisible = accountMenuVisible,
                        isPinFieldFocused = isPinFieldFocused,
                        isOtherControlFocused = focusedOtherControls.isNotEmpty(),
                    ),
                    onInputChanged = {
                        viewModel.trySendAction(VaultUnlockAction.InputChanged(it))
                    },
                    onUnlockClick = { viewModel.trySendAction(VaultUnlockAction.UnlockClick) },
                )
            }
            .nestedScroll(scrollBehavior.nestedScrollConnection)
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { focusManager.clearFocus(force = true) },
                )
            },
        topBar = {
            BitwardenTopAppBar(
                title = state.vaultUnlockType.unlockScreenTitle(),
                scrollBehavior = scrollBehavior,
                navigationIcon = null,
                actions = {
                    if (state.showAccountMenu) {
                        BitwardenAccountActionItem(
                            initials = state.initials,
                            color = state.avatarColor,
                            onClick = {
                                focusManager.clearFocus()
                                accountMenuVisible = !accountMenuVisible
                            },
                            modifier = otherControlFocusModifier("account"),
                        )
                    }
                    BitwardenOverflowActionItem(
                        modifier = otherControlFocusModifier("overflow")
                            .testTag("VaultUnlockOverflow"),
                        menuItemDataList = persistentListOf(
                            OverflowMenuItemData(
                                text = stringResource(id = BitwardenString.log_out),
                                onClick = { showLogoutConfirmationDialog = true },
                            ),
                        ),
                    )
                },
            )
        },
        overlay = {
            BitwardenAccountSwitcher(
                isVisible = accountMenuVisible,
                accountSummaries = state.accountSummaries,
                onSwitchAccountClick = {
                    viewModel.trySendAction(VaultUnlockAction.SwitchAccountClick(it))
                },
                onLockAccountClick = {
                    viewModel.trySendAction(VaultUnlockAction.LockAccountClick(it))
                },
                onLogoutAccountClick = {
                    viewModel.trySendAction(VaultUnlockAction.LogoutAccountClick(it))
                },
                onAddAccountClick = { viewModel.trySendAction(VaultUnlockAction.AddAccountClick) },
                onDismissRequest = { accountMenuVisible = false },
                topAppBarScrollBehavior = scrollBehavior,
                modifier = Modifier.fillMaxSize(),
            )
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState()),
        ) {
            Spacer(modifier = Modifier.height(12.dp))
            if (!state.hideInput) {
                // When switching from an unlocked account to a locked account, the
                // current activity is recreated and therefore the composition takes place
                // twice. Adding this delay prevents the MP or Pin field
                // from auto focusing on the first composition which creates a visual jank where
                // the keyboard shows, disappears, and then shows again.
                var autoFocusDelayCompleted by rememberSaveable {
                    mutableStateOf(false)
                }
                LaunchedEffect(Unit) {
                    delay(AUTO_FOCUS_DELAY.milliseconds)
                    autoFocusDelayCompleted = true
                }
                BitwardenPasswordField(
                    label = state.vaultUnlockType.unlockScreenInputLabel(),
                    value = state.input,
                    onValueChange = { viewModel.trySendAction(VaultUnlockAction.InputChanged(it)) },
                    keyboardType = state.vaultUnlockType.unlockScreenKeyboardType,
                    showPasswordTestTag = state
                        .vaultUnlockType
                        .inputFieldVisibilityToggleTestTag,
                    autoFocus = (state.showKeyboard ||
                        (state.vaultUnlockType == VaultUnlockType.PIN &&
                            !state.showBiometricLogin)) && autoFocusDelayCompleted,
                    imeAction = ImeAction.Done,
                    keyboardActions = KeyboardActions(
                        onDone = { viewModel.trySendAction(VaultUnlockAction.UnlockClick) },
                    ),
                    passwordFieldTestTag = state.vaultUnlockType.unlockScreenInputTestTag,
                    cardStyle = CardStyle.Top(),
                    modifier = Modifier
                        .onFocusChanged { isPinFieldFocused = it.hasFocus }
                        .standardHorizontalMargin()
                        .fillMaxWidth(),
                )
            }
            BitwardenSupportingContent(
                cardStyle = if (state.hideInput) CardStyle.Full else CardStyle.Bottom,
                modifier = Modifier
                    .standardHorizontalMargin()
                    .fillMaxWidth(),
            ) {
                if (!state.hideInput) {
                    Text(
                        text = state.vaultUnlockType.unlockScreenMessage(),
                        style = BitwardenTheme.typography.bodySmall,
                        color = BitwardenTheme.colorScheme.text.secondary,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(modifier = Modifier.height(height = 16.dp))
                }
                Text(
                    text = stringResource(
                        id = BitwardenString.logged_in_as_on,
                        formatArgs = arrayOf(state.email, state.environmentUrl),
                    ),
                    style = BitwardenTheme.typography.bodySmall,
                    color = BitwardenTheme.colorScheme.text.secondary,
                    modifier = Modifier
                        .testTag(tag = "UserAndEnvironmentDataLabel")
                        .fillMaxWidth(),
                )
            }
            Spacer(modifier = Modifier.height(24.dp))
            if (state.showBiometricLogin && isUnlockSupported) {
                BitwardenOutlinedButton(
                    label = stringResource(
                        id = if (state.isDeviceCredentialEnabled) {
                            BitwardenString.use_device_pin_to_unlock
                        } else {
                            BitwardenString.use_biometrics_to_unlock
                        },
                    ),
                    onClick = { viewModel.trySendAction(VaultUnlockAction.BiometricsUnlockClick) },
                    modifier = otherControlFocusModifier("biometrics")
                        .standardHorizontalMargin()
                        .fillMaxWidth(),
                )
                Spacer(modifier = Modifier.height(12.dp))
            } else if (state.showBiometricInvalidatedMessage) {
                Text(
                    text = stringResource(BitwardenString.account_biometric_invalidated),
                    textAlign = TextAlign.Start,
                    style = BitwardenTheme.typography.bodyMedium,
                    color = BitwardenTheme.colorScheme.status.error,
                    modifier = Modifier.standardHorizontalMargin(),
                )
                Spacer(modifier = Modifier.height(12.dp))
            }
            if (!state.hideInput) {
                BitwardenFilledButton(
                    label = stringResource(id = BitwardenString.unlock),
                    onClick = { viewModel.trySendAction(VaultUnlockAction.UnlockClick) },
                    isEnabled = state.input.isNotEmpty(),
                    modifier = otherControlFocusModifier("unlock")
                        .testTag("UnlockVaultButton")
                        .standardHorizontalMargin()
                        .fillMaxWidth(),
                )
            }
            Spacer(modifier = Modifier.navigationBarsPadding())
        }
    }
}

/**
 * Focus and menu state that decides how hardware keys are handled on the PIN unlock screen.
 */
private data class PinHardwareKeyContext(
    val accountMenuVisible: Boolean,
    val isPinFieldFocused: Boolean,
    val isOtherControlFocused: Boolean,
)

private fun handlePinHardwareKeyEvent(
    keyEvent: KeyEvent,
    state: VaultUnlockState,
    context: PinHardwareKeyContext,
    onInputChanged: (String) -> Unit,
    onUnlockClick: () -> Unit,
): Boolean {
    if (!state.canHandlePinHardwareKeys(context.accountMenuVisible)) {
        return false
    }
    val key = keyEvent.key
    val digit = key.toDigitCharOrNull()
    val isDelete = key == Key.Backspace || key == Key.Delete
    val isSubmit = key.isPinSubmitKey(state = state, context = context)

    if (digit == null && !isDelete && !isSubmit) {
        return false
    }

    // Consume both KeyUp and repeated KeyDown for handled keys so the TextField does not
    // duplicate digits or fire submit twice; dispatch the action once on initial KeyDown.
    if (keyEvent.type != KeyEventType.KeyDown || keyEvent.nativeKeyEvent.repeatCount > 0) {
        return true
    }

    applyPinHardwareKeyAction(
        action = PinHardwareKeyAction(
            digit = digit,
            isDelete = isDelete,
            isSubmit = isSubmit,
        ),
        state = state,
        onInputChanged = onInputChanged,
        onUnlockClick = onUnlockClick,
    )
    return true
}

private fun VaultUnlockState.canHandlePinHardwareKeys(accountMenuVisible: Boolean): Boolean =
    !hideInput &&
        vaultUnlockType == VaultUnlockType.PIN &&
        dialog == null &&
        !accountMenuVisible

private fun Key.isPinSubmitKey(
    state: VaultUnlockState,
    context: PinHardwareKeyContext,
): Boolean =
    ((this == Key.Enter || this == Key.NumPadEnter) &&
        !context.isOtherControlFocused) ||
        (this == Key.DirectionCenter &&
            (context.isPinFieldFocused ||
                (state.input.isNotEmpty() && !context.isOtherControlFocused)))

/**
 * A hardware key press on the PIN unlock screen, classified for dispatch.
 */
private data class PinHardwareKeyAction(
    val digit: Char?,
    val isDelete: Boolean,
    val isSubmit: Boolean,
)

private fun applyPinHardwareKeyAction(
    action: PinHardwareKeyAction,
    state: VaultUnlockState,
    onInputChanged: (String) -> Unit,
    onUnlockClick: () -> Unit,
) {
    when {
        action.digit != null -> onInputChanged(state.input + action.digit)
        action.isDelete -> if (state.input.isNotEmpty()) {
            onInputChanged(state.input.dropLast(1))
        }

        action.isSubmit -> if (state.input.isNotEmpty()) {
            onUnlockClick()
        }
    }
}

private fun Key.toDigitCharOrNull(): Char? = when (this) {
    Key.Zero, Key.NumPad0 -> '0'
    Key.One, Key.NumPad1 -> '1'
    Key.Two, Key.NumPad2 -> '2'
    Key.Three, Key.NumPad3 -> '3'
    Key.Four, Key.NumPad4 -> '4'
    Key.Five, Key.NumPad5 -> '5'
    Key.Six, Key.NumPad6 -> '6'
    Key.Seven, Key.NumPad7 -> '7'
    Key.Eight, Key.NumPad8 -> '8'
    Key.Nine, Key.NumPad9 -> '9'
    else -> null
}
