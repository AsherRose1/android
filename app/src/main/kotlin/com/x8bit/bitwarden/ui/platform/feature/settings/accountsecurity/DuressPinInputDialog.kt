package com.x8bit.bitwarden.ui.platform.feature.settings.accountsecurity

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredHeightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.bitwarden.ui.platform.components.button.BitwardenFilledButton
import com.bitwarden.ui.platform.components.button.BitwardenTextButton
import com.bitwarden.ui.platform.components.dialog.util.maxDialogHeight
import com.bitwarden.ui.platform.components.dialog.util.oledDialogBorder
import com.bitwarden.ui.platform.components.divider.BitwardenHorizontalDivider
import com.bitwarden.ui.platform.components.field.BitwardenPasswordField
import com.bitwarden.ui.platform.components.model.CardStyle
import com.bitwarden.ui.platform.resource.BitwardenString
import com.bitwarden.ui.platform.theme.BitwardenTheme

private const val MINIMUM_DURESS_PIN_LENGTH: Int = 4

/**
 * A dialog for setting and confirming a user's optional Duress PIN.
 */
@Suppress("LongMethod")
@Composable
fun DuressPinInputDialog(
    showRestartWarning: Boolean = false,
    showBiometricsWarning: Boolean = false,
    onCancelClick: () -> Unit,
    onSubmitClick: (String) -> Unit,
    onDismissRequest: () -> Unit,
) {
    var pin by remember { mutableStateOf(value = "") }
    var confirmPin by remember { mutableStateOf(value = "") }
    var showPin by remember { mutableStateOf(value = false) }
    var showConfirmPin by remember { mutableStateOf(value = false) }

    val isLengthValid = pin.length >= MINIMUM_DURESS_PIN_LENGTH
    val isMismatch = confirmPin.isNotEmpty() && pin != confirmPin
    val isDoneEnabled = isLengthValid && pin == confirmPin

    Dialog(
        onDismissRequest = {
            pin = ""
            confirmPin = ""
            onDismissRequest()
        },
    ) {
        val configuration = LocalConfiguration.current
        val scrollState = rememberScrollState()
        Column(
            modifier = Modifier
                .semantics {
                    testTagsAsResourceId = true
                    testTag = "DuressPinAlertPopup"
                }
                .requiredHeightIn(max = configuration.maxDialogHeight)
                .background(
                    color = BitwardenTheme.colorScheme.background.primary,
                    shape = BitwardenTheme.shapes.dialog,
                )
                .oledDialogBorder(),
            horizontalAlignment = Alignment.End,
        ) {
            Spacer(modifier = Modifier.height(height = 24.dp))
            Text(
                modifier = Modifier
                    .testTag(tag = "DuressPinAlertTitleText")
                    .padding(horizontal = 24.dp)
                    .fillMaxWidth(),
                text = stringResource(id = BitwardenString.set_duress_pin),
                color = BitwardenTheme.colorScheme.text.primary,
                style = BitwardenTheme.typography.headlineSmall,
            )
            Spacer(modifier = Modifier.height(height = 16.dp))
            if (scrollState.canScrollBackward) {
                BitwardenHorizontalDivider()
            }
            Column(
                modifier = Modifier
                    .weight(1f, fill = false)
                    .padding(horizontal = 24.dp)
                    .verticalScroll(state = scrollState),
            ) {
                Text(
                    modifier = Modifier
                        .testTag(tag = "DuressPinAlertContentText")
                        .fillMaxWidth(),
                    text = stringResource(id = BitwardenString.set_duress_pin_description),
                    color = BitwardenTheme.colorScheme.text.primary,
                    style = BitwardenTheme.typography.bodyMedium,
                )
                Spacer(modifier = Modifier.height(height = 8.dp))
                Text(
                    modifier = Modifier.fillMaxWidth(),
                    text = stringResource(id = BitwardenString.duress_pin_warning_pin_screen_only),
                    color = BitwardenTheme.colorScheme.text.secondary,
                    style = BitwardenTheme.typography.bodySmall,
                )
                if (showRestartWarning) {
                    Spacer(modifier = Modifier.height(height = 4.dp))
                    Text(
                        modifier = Modifier.fillMaxWidth(),
                        text = stringResource(
                            id = BitwardenString.duress_pin_warning_restart_master_password,
                        ),
                        color = BitwardenTheme.colorScheme.text.secondary,
                        style = BitwardenTheme.typography.bodySmall,
                    )
                }
                if (showBiometricsWarning) {
                    Spacer(modifier = Modifier.height(height = 4.dp))
                    Text(
                        modifier = Modifier.fillMaxWidth(),
                        text = stringResource(id = BitwardenString.duress_pin_warning_biometrics),
                        color = BitwardenTheme.colorScheme.text.secondary,
                        style = BitwardenTheme.typography.bodySmall,
                    )
                }
                Spacer(modifier = Modifier.height(height = 16.dp))
                BitwardenPasswordField(
                    label = stringResource(id = BitwardenString.duress_pin),
                    value = pin,
                    showPassword = showPin,
                    showPasswordChange = { showPin = it },
                    onValueChange = { newValue ->
                        pin = newValue.filter { it.isDigit() }
                    },
                    autoFocus = true,
                    keyboardType = KeyboardType.Number,
                    imeAction = ImeAction.Next,
                    passwordFieldTestTag = "DuressPinInputField",
                    cardStyle = CardStyle.Full,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(modifier = Modifier.height(height = 12.dp))
                BitwardenPasswordField(
                    label = stringResource(id = BitwardenString.confirm_duress_pin),
                    value = confirmPin,
                    showPassword = showConfirmPin,
                    showPasswordChange = { showConfirmPin = it },
                    onValueChange = { newValue ->
                        confirmPin = newValue.filter { it.isDigit() }
                    },
                    keyboardType = KeyboardType.Number,
                    imeAction = ImeAction.Done,
                    keyboardActions = KeyboardActions(
                        onDone = {
                            if (isDoneEnabled) {
                                val submitted = pin
                                pin = ""
                                confirmPin = ""
                                onSubmitClick(submitted)
                            } else {
                                defaultKeyboardAction(ImeAction.Done)
                            }
                        },
                    ),
                    supportingText = if (isMismatch) {
                        stringResource(id = BitwardenString.duress_pin_mismatch)
                    } else {
                        null
                    },
                    passwordFieldTestTag = "DuressPinConfirmInputField",
                    cardStyle = CardStyle.Full,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(modifier = Modifier.height(height = 16.dp))
            }
            if (scrollState.canScrollForward) {
                BitwardenHorizontalDivider()
            }
            Spacer(modifier = Modifier.height(height = 16.dp))
            Row(
                modifier = Modifier.padding(horizontal = 24.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BitwardenTextButton(
                    label = stringResource(id = BitwardenString.cancel),
                    onClick = {
                        pin = ""
                        confirmPin = ""
                        onCancelClick()
                    },
                    modifier = Modifier.testTag(tag = "DismissDuressPinAlertButton"),
                )

                BitwardenFilledButton(
                    label = stringResource(id = BitwardenString.submit),
                    isEnabled = isDoneEnabled,
                    onClick = {
                        val submitted = pin
                        pin = ""
                        confirmPin = ""
                        onSubmitClick(submitted)
                    },
                    modifier = Modifier.testTag(tag = "AcceptDuressPinAlertButton"),
                )
            }
            Spacer(modifier = Modifier.height(height = 24.dp))
        }
    }
}
