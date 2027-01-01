package com.x8bit.bitwarden.ui.platform.feature.settings.accountsecurity.pinsettings

import android.os.Parcelable
import androidx.lifecycle.viewModelScope
import com.bitwarden.ui.platform.base.BaseViewModel
import com.bitwarden.ui.platform.resource.BitwardenString
import com.bitwarden.ui.util.Text
import com.bitwarden.ui.util.asText
import com.x8bit.bitwarden.data.auth.repository.AuthRepository
import com.x8bit.bitwarden.data.auth.repository.model.ValidatePasswordResult
import com.x8bit.bitwarden.data.auth.repository.model.ValidatePinResult
import com.x8bit.bitwarden.data.platform.repository.SettingsRepository
import com.x8bit.bitwarden.data.vault.repository.VaultRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.parcelize.Parcelize
import javax.inject.Inject

private const val MAX_GATE_ATTEMPTS = 5
private const val MIN_PIN_LENGTH = 4

/**
 * ViewModel for the gated Secure PIN and Duress PIN settings screen (U4).
 */
@HiltViewModel
class PinSettingsViewModel @Inject constructor(
    private val authRepository: AuthRepository,
    private val settingsRepository: SettingsRepository,
    private val vaultRepository: VaultRepository,
) : BaseViewModel<PinSettingsState, PinSettingsEvent, PinSettingsAction>(
    initialState = run {
        val activeAccount = authRepository.userStateFlow.value?.activeAccount
        PinSettingsState(
            userId = activeAccount?.userId.orEmpty(),
            failedGateAttempts = settingsRepository.pinSettingsGateAttempts,
            isUnlockWithPasswordEnabled = activeAccount?.hasMasterPassword ?: true,
            isDuressPinEnabled = settingsRepository.isDuressPinEnabled,
            isPasswordOnRestartRequiredWithPin =
                settingsRepository.isPasswordOnRestartRequiredWithPin,
            isUnlockWithBiometricsEnabled = settingsRepository.isUnlockWithBiometricsEnabled,
            isUnlockWithDeviceCredentialEnabled =
                settingsRepository.isUnlockWithDeviceCredentialEnabled,
        )
    },
) {

    private var gateValidationJob: Job? = null
    private var gateValidationGeneration: Long = 0L

    override fun handleAction(action: PinSettingsAction) {
        when (action) {
            PinSettingsAction.AppBackgrounded -> handleAppBackgrounded()
            PinSettingsAction.BackClick -> handleBackClick()
            PinSettingsAction.DismissDialog -> mutableStateFlow.update { it.copy(dialog = null) }
            is PinSettingsAction.GateInputChange -> {
                mutableStateFlow.update { it.copy(gateInput = action.input, gateError = null) }
            }

            PinSettingsAction.GateSubmitClick -> handleGateSubmit()
            PinSettingsAction.ToggleGateMethodClick -> {
                mutableStateFlow.update {
                    it.copy(
                        useMasterPasswordGate = !it.useMasterPasswordGate,
                        gateInput = "",
                        gateError = null,
                    )
                }
            }

            is PinSettingsAction.ChangePinSubmit -> handleChangePinSubmit(action)
            PinSettingsAction.TurnOffPinClick -> handleTurnOffPinClick()
            PinSettingsAction.OpenDuressSetupClick -> {
                mutableStateFlow.update {
                    it.copy(
                        isDuressSetupVisible = true,
                        isRecoveryCodeChecked = false,
                    )
                }
            }

            is PinSettingsAction.RecoveryCodeCheckedChange -> {
                mutableStateFlow.update { it.copy(isRecoveryCodeChecked = action.checked) }
            }

            is PinSettingsAction.DuressPinSubmit -> handleDuressPinSubmit(action)
            PinSettingsAction.RemoveDuressPinClick -> handleRemoveDuressPinClick()
        }
    }

    private fun handleAppBackgrounded() {
        // Invalidate any in-flight gate validation so a delayed success cannot
        // re-open the gate after the background reset.
        gateValidationGeneration++
        gateValidationJob?.cancel()
        gateValidationJob = null
        mutableStateFlow.update {
            it.copy(
                isUnlocked = false,
                gateInput = "",
                gateError = null,
                isDuressSetupVisible = false,
                isRecoveryCodeChecked = false,
                dialog = null,
            )
        }
    }

    private fun handleBackClick() {
        if (state.isDuressSetupVisible) {
            mutableStateFlow.update {
                it.copy(isDuressSetupVisible = false, isRecoveryCodeChecked = false)
            }
        } else {
            sendEvent(PinSettingsEvent.NavigateBack)
        }
    }

    private fun handleGateSubmit() {
        val input = state.gateInput
        if (input.isEmpty()) return
        mutableStateFlow.update {
            it.copy(dialog = PinSettingsState.Dialog.Loading(BitwardenString.loading.asText()))
        }
        val generation = ++gateValidationGeneration
        gateValidationJob = viewModelScope.launch {
            val isValid = if (state.useMasterPasswordGate) {
                when (val res = authRepository.validatePassword(password = input)) {
                    is ValidatePasswordResult.Success -> res.isValid
                    is ValidatePasswordResult.Error -> false
                }
            } else {
                // Uses validatePinUserKey directly so a duress PIN is treated as an ordinary wrong
                // PIN and NEVER triggers a wipe.
                when (val res = authRepository.validatePinUserKey(pin = input)) {
                    is ValidatePinResult.Success -> res.isValid
                    is ValidatePinResult.Error -> false
                }
            }

            if (generation != gateValidationGeneration) return@launch
            if (isValid) {
                settingsRepository.pinSettingsGateAttempts = 0
                mutableStateFlow.update {
                    it.copy(
                        isUnlocked = true,
                        failedGateAttempts = 0,
                        gateInput = "",
                        gateError = null,
                        dialog = null,
                    )
                }
            } else {
                val attempts = state.failedGateAttempts + 1
                settingsRepository.pinSettingsGateAttempts = attempts
                if (attempts >= MAX_GATE_ATTEMPTS) {
                    mutableStateFlow.update {
                        it.copy(
                            failedGateAttempts = attempts,
                            gateInput = "",
                            dialog = null,
                        )
                    }
                    vaultRepository.lockVaultForCurrentUser(isUserInitiated = true)
                } else {
                    mutableStateFlow.update {
                        it.copy(
                            failedGateAttempts = attempts,
                            gateInput = "",
                            gateError = BitwardenString.invalid_pin.asText(),
                            dialog = null,
                        )
                    }
                }
            }
        }
    }

    private fun handleChangePinSubmit(action: PinSettingsAction.ChangePinSubmit) {
        viewModelScope.launch {
            if (settingsRepository.isDuressPin(pin = action.pin)) {
                mutableStateFlow.update {
                    it.copy(
                        dialog = PinSettingsState.Dialog.Error(
                            title = BitwardenString.an_error_has_occurred.asText(),
                            message = BitwardenString.choose_a_different_pin.asText(),
                        ),
                    )
                }
                return@launch
            }
            // SettingsRepository.storeUnlockPin disables biometric and system-PIN device logins
            // atomically on enrollment success and preserves the duress PIN when not calling
            // clearUnlockPin().
            settingsRepository.storeUnlockPin(
                pin = action.pin,
                shouldRequireMasterPasswordOnRestart = action.shouldRequireMasterPasswordOnRestart,
            )
            mutableStateFlow.update {
                it.copy(
                    isUnlockWithBiometricsEnabled = false,
                    isUnlockWithDeviceCredentialEnabled = false,
                    isPasswordOnRestartRequiredWithPin =
                        action.shouldRequireMasterPasswordOnRestart,
                    dialog = null,
                )
            }
        }
    }

    private fun handleTurnOffPinClick() {
        settingsRepository.clearUnlockPin()
        mutableStateFlow.update {
            it.copy(
                isDuressPinEnabled = false,
                isPasswordOnRestartRequiredWithPin = false,
            )
        }
        sendEvent(PinSettingsEvent.NavigateBack)
    }

    private fun handleDuressPinSubmit(action: PinSettingsAction.DuressPinSubmit) {
        if (!state.isRecoveryCodeChecked || action.pin.length < MIN_PIN_LENGTH) {
            return
        }
        mutableStateFlow.update {
            it.copy(dialog = PinSettingsState.Dialog.Loading(BitwardenString.saving.asText()))
        }
        viewModelScope.launch {
            when (val validation = authRepository.validatePinUserKey(pin = action.pin)) {
                is ValidatePinResult.Success -> {
                    if (validation.isValid) {
                        mutableStateFlow.update {
                            it.copy(
                                dialog = PinSettingsState.Dialog.Error(
                                    title = BitwardenString.an_error_has_occurred.asText(),
                                    message = BitwardenString.duress_pin_same_as_secure_pin.asText(),
                                ),
                            )
                        }
                    } else {
                        settingsRepository.storeDuressPin(pin = action.pin)
                        mutableStateFlow.update {
                            it.copy(
                                dialog = null,
                                isDuressPinEnabled = true,
                                isDuressSetupVisible = false,
                                isRecoveryCodeChecked = false,
                            )
                        }
                    }
                }

                is ValidatePinResult.Error -> {
                    mutableStateFlow.update {
                        it.copy(
                            dialog = PinSettingsState.Dialog.Error(
                                title = BitwardenString.an_error_has_occurred.asText(),
                                message = BitwardenString.generic_error_message.asText(),
                            ),
                        )
                    }
                }
            }
        }
    }

    private fun handleRemoveDuressPinClick() {
        settingsRepository.clearDuressPin()
        mutableStateFlow.update { it.copy(isDuressPinEnabled = false) }
    }
}

@Parcelize
data class PinSettingsState(
    val userId: String,
    val isUnlocked: Boolean = false,
    val failedGateAttempts: Int = 0,
    val useMasterPasswordGate: Boolean = false,
    val gateInput: String = "",
    val gateError: Text? = null,
    val isUnlockWithPasswordEnabled: Boolean = true,
    val isDuressPinEnabled: Boolean = false,
    val isPasswordOnRestartRequiredWithPin: Boolean = false,
    val isUnlockWithBiometricsEnabled: Boolean = false,
    val isUnlockWithDeviceCredentialEnabled: Boolean = false,
    val isDuressSetupVisible: Boolean = false,
    val isRecoveryCodeChecked: Boolean = false,
    val dialog: Dialog? = null,
) : Parcelable {
    sealed class Dialog : Parcelable {
        @Parcelize
        data class Loading(val message: Text) : Dialog()

        @Parcelize
        data class Error(val title: Text, val message: Text) : Dialog()
    }
}

sealed class PinSettingsEvent {
    data object NavigateBack : PinSettingsEvent()
}

sealed class PinSettingsAction {
    /**
     * The app moved to the background, so the PIN settings gate must re-lock and any
     * in-flight gate validation must be invalidated.
     */
    data object AppBackgrounded : PinSettingsAction()
    data object BackClick : PinSettingsAction()
    data object DismissDialog : PinSettingsAction()
    data class GateInputChange(val input: String) : PinSettingsAction()
    data object GateSubmitClick : PinSettingsAction()
    data object ToggleGateMethodClick : PinSettingsAction()
    data class ChangePinSubmit(
        val pin: String,
        val shouldRequireMasterPasswordOnRestart: Boolean,
    ) : PinSettingsAction()

    data object TurnOffPinClick : PinSettingsAction()
    data object OpenDuressSetupClick : PinSettingsAction()
    data class RecoveryCodeCheckedChange(val checked: Boolean) : PinSettingsAction()
    data class DuressPinSubmit(val pin: String) : PinSettingsAction()
    data object RemoveDuressPinClick : PinSettingsAction()
}
