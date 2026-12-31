package com.x8bit.bitwarden.ui.platform.feature.settings.accountsecurity

import android.os.Build
import android.os.Parcelable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.bitwarden.core.data.manager.model.FlagKey
import com.bitwarden.core.util.isBuildVersionAtLeast
import com.bitwarden.data.repository.util.baseWebVaultUrlOrDefault
import com.bitwarden.policies.PolicyType
import com.bitwarden.ui.platform.base.BaseViewModel
import com.bitwarden.ui.platform.resource.BitwardenPlurals
import com.bitwarden.ui.platform.resource.BitwardenString
import com.bitwarden.ui.util.Text
import com.bitwarden.ui.util.asPluralsText
import com.bitwarden.ui.util.asText
import com.x8bit.bitwarden.data.auth.repository.AuthRepository
import com.x8bit.bitwarden.data.auth.repository.model.LogoutReason
import com.x8bit.bitwarden.data.auth.repository.model.PolicyInformation
import com.x8bit.bitwarden.data.auth.repository.model.UserFingerprintResult
import com.x8bit.bitwarden.data.auth.repository.model.ValidatePinResult
import com.x8bit.bitwarden.data.auth.repository.util.policyInformation
import com.x8bit.bitwarden.data.platform.manager.FeatureFlagManager
import com.x8bit.bitwarden.data.platform.manager.FirstTimeActionManager
import com.x8bit.bitwarden.data.platform.manager.PolicyManager
import com.x8bit.bitwarden.data.platform.repository.EnvironmentRepository
import com.x8bit.bitwarden.data.platform.repository.SettingsRepository
import com.x8bit.bitwarden.data.platform.repository.model.BiometricsKeyResult
import com.x8bit.bitwarden.data.platform.repository.model.VaultTimeout
import com.x8bit.bitwarden.data.platform.repository.model.VaultTimeoutAction
import com.x8bit.bitwarden.data.vault.repository.VaultRepository
import com.x8bit.bitwarden.ui.platform.components.toggle.UnlockWithPinState
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.parcelize.Parcelize
import javax.crypto.Cipher
import javax.inject.Inject

private const val KEY_STATE = "state"
private const val MINUTES_PER_HOUR = 60
private const val MIN_DURESS_PIN_LENGTH = 4

/**
 * View model for the account security screen.
 */
@Suppress("LongParameterList", "TooManyFunctions")
@HiltViewModel
class AccountSecurityViewModel @Inject constructor(
    private val authRepository: AuthRepository,
    private val vaultRepository: VaultRepository,
    private val settingsRepository: SettingsRepository,
    private val environmentRepository: EnvironmentRepository,
    private val firstTimeActionManager: FirstTimeActionManager,
    featureFlagManager: FeatureFlagManager,
    policyManager: PolicyManager,
    savedStateHandle: SavedStateHandle,
) : BaseViewModel<AccountSecurityState, AccountSecurityEvent, AccountSecurityAction>(
    initialState = savedStateHandle[KEY_STATE] ?: run {
        val userState = requireNotNull(authRepository.userStateFlow.value)
        val userId = userState.activeUserId
        AccountSecurityState(
            dialog = null,
            fingerprintPhrase = "".asText(), // This will be filled in dynamically
            isAuthenticatorSyncChecked = settingsRepository.isAuthenticatorSyncEnabled,
            isUnlockWithBiometricsEnabled = settingsRepository.isUnlockWithBiometricsEnabled &&
                authRepository.isBiometricIntegrityValid(userId = userId),
            isUnlockWithDeviceCredentialEnabled =
                settingsRepository.isUnlockWithDeviceCredentialEnabled &&
                    authRepository.isBiometricIntegrityValid(userId = userId),
            isUnlockWithPasswordEnabled = userState.activeAccount.hasMasterPassword,
            isUnlockWithPinEnabled = settingsRepository.isUnlockWithPinEnabled,
            isDuressPinEnabled = settingsRepository.isDuressPinEnabled,
            isPasswordOnRestartRequiredWithPin =
                settingsRepository.isPasswordOnRestartRequiredWithPin,
            isManageDevicesEnabled = featureFlagManager.getFeatureFlag(FlagKey.ManageDevices),
            shouldShowEnableAuthenticatorSync = isBuildVersionAtLeast(Build.VERSION_CODES.S),
            userId = userId,
            vaultTimeout = settingsRepository.vaultTimeout,
            vaultTimeoutAction = settingsRepository.vaultTimeoutAction,
            vaultTimeoutPolicy = null,
            shouldShowUnlockActionCard = false,
            removeUnlockWithPinPolicyEnabled = false,
        )
    },
) {
    private val webSettingsUrl: String
        get() {
            val baseUrl = environmentRepository.environment.baseWebVaultUrlOrDefault
            return "$baseUrl/#/settings"
        }

    init {
        stateFlow
            .onEach { savedStateHandle[KEY_STATE] = it }
            .launchIn(viewModelScope)

        policyManager
            .getActivePoliciesFlow(type = PolicyType.MAXIMUM_VAULT_TIMEOUT)
            .map { policies ->
                AccountSecurityAction.Internal.PolicyUpdateReceive(
                    vaultTimeoutPolicies = policies.mapNotNull {
                        it.policyInformation as? PolicyInformation.VaultTimeout
                    },
                )
            }
            .onEach(::sendAction)
            .launchIn(viewModelScope)

        policyManager
            .getActivePoliciesFlow(type = PolicyType.REMOVE_UNLOCK_WITH_PIN)
            .map { policies ->
                AccountSecurityAction.Internal.RemovePinPolicyUpdateReceive(
                    removeUnlockWithPinPolicyEnabled = policies.isNotEmpty(),
                )
            }
            .onEach(::sendAction)
            .launchIn(viewModelScope)

        firstTimeActionManager
            .firstTimeStateFlow
            .map {
                AccountSecurityAction.Internal.ShowUnlockBadgeUpdated(it.showSetupUnlockCard)
            }
            .onEach(::sendAction)
            .launchIn(viewModelScope)

        settingsRepository
            .isUnlockWithBiometricsEnabledFlow
            .map {
                AccountSecurityAction.Internal.BiometricLockUpdate(
                    isBiometricEnabled = it,
                )
            }
            .onEach(::sendAction)
            .launchIn(viewModelScope)

        settingsRepository
            .isUnlockWithDeviceCredentialEnabledFlow
            .map {
                AccountSecurityAction.Internal.DeviceCredentialLockUpdate(
                    isDeviceCredentialEnabled = it,
                )
            }
            .onEach(::sendAction)
            .launchIn(viewModelScope)

        settingsRepository
            .isUnlockWithPinEnabledFlow
            .map {
                AccountSecurityAction.Internal.PinProtectedLockUpdate(
                    isPinProtected = it,
                )
            }
            .onEach(::sendAction)
            .launchIn(viewModelScope)

        settingsRepository
            .isDuressPinEnabledFlow
            .map {
                AccountSecurityAction.Internal.DuressPinLockUpdate(
                    isDuressPinEnabled = it,
                )
            }
            .onEach(::sendAction)
            .launchIn(viewModelScope)

        featureFlagManager
            .getFeatureFlagFlow(FlagKey.ManageDevices)
            .map { AccountSecurityAction.Internal.ManageDevicesFlagUpdateReceive(it) }
            .onEach(::sendAction)
            .launchIn(viewModelScope)

        viewModelScope.launch {
            trySendAction(
                AccountSecurityAction.Internal.FingerprintResultReceive(
                    fingerprintResult = settingsRepository.getUserFingerprint(),
                ),
            )
        }
    }

    override fun handleAction(action: AccountSecurityAction): Unit = when (action) {
        AccountSecurityAction.AccountFingerprintPhraseClick -> handleAccountFingerprintPhraseClick()
        is AccountSecurityAction.AuthenticatorSyncToggle -> handleAuthenticatorSyncToggle(action)
        AccountSecurityAction.BackClick -> handleBackClick()
        AccountSecurityAction.ChangeMasterPasswordClick -> handleChangeMasterPasswordClick()
        AccountSecurityAction.ConfirmLogoutClick -> handleConfirmLogoutClick()
        AccountSecurityAction.DeleteAccountClick -> handleDeleteAccountClick()
        AccountSecurityAction.DismissDialog -> handleDismissDialog()
        AccountSecurityAction.EnableBiometricsClick -> handleEnableBiometricsClick()
        AccountSecurityAction.EnableDeviceCredentialClick -> handleEnableDeviceCredentialClick()
        AccountSecurityAction.FingerPrintLearnMoreClick -> handleFingerPrintLearnMoreClick()
        AccountSecurityAction.LockNowClick -> handleLockNowClick()
        AccountSecurityAction.LogoutClick -> handleLogoutClick()
        AccountSecurityAction.ManageDevicesClick -> handleManageDevicesClick()
        AccountSecurityAction.PendingLoginRequestsClick -> handlePendingLoginRequestsClick()
        is AccountSecurityAction.VaultTimeoutTypeSelect -> handleVaultTimeoutTypeSelect(action)
        is AccountSecurityAction.CustomVaultTimeoutSelect -> handleCustomVaultTimeoutSelect(action)
        is AccountSecurityAction.VaultTimeoutActionSelect -> handleVaultTimeoutActionSelect(action)
        AccountSecurityAction.TwoStepLoginClick -> handleTwoStepLoginClick()
        AccountSecurityAction.UnlockWithBiometricToggleDisabled -> {
            handleUnlockWithBiometricToggleDisabled()
        }

        is AccountSecurityAction.UnlockWithBiometricToggleEnabled -> {
            handleUnlockWithBiometricToggleEnabled(action)
        }

        AccountSecurityAction.UnlockWithDeviceCredentialToggleDisabled -> {
            handleUnlockWithDeviceCredentialToggleDisabled()
        }

        is AccountSecurityAction.UnlockWithDeviceCredentialToggleEnabled -> {
            handleUnlockWithDeviceCredentialToggleEnabled(action)
        }

        is AccountSecurityAction.UnlockWithPinToggle -> handleUnlockWithPinToggle(action)
        AccountSecurityAction.DuressPinToggleDisabled -> handleDuressPinToggleDisabled()
        is AccountSecurityAction.DuressPinSubmit -> handleDuressPinSubmit(action)
        is AccountSecurityAction.PushNotificationConfirm -> handlePushNotificationConfirm()
        is AccountSecurityAction.Internal -> handleInternalAction(action)
        AccountSecurityAction.UnlockActionCardCtaClick -> handleUnlockCardCtaClick()
        AccountSecurityAction.UnlockActionCardDismiss -> handleUnlockCardDismiss()
    }

    private fun handleUnlockCardDismiss() {
        dismissUnlockNotificationBadge()
    }

    private fun handleUnlockCardCtaClick() {
        sendEvent(AccountSecurityEvent.NavigateToSetupUnlockScreen)
    }

    private fun handleAccountFingerprintPhraseClick() {
        mutableStateFlow.update { it.copy(dialog = AccountSecurityDialog.FingerprintPhrase) }
    }

    private fun handleAuthenticatorSyncToggle(
        action: AccountSecurityAction.AuthenticatorSyncToggle,
    ) {
        settingsRepository.isAuthenticatorSyncEnabled = action.enabled
        mutableStateFlow.update { it.copy(isAuthenticatorSyncChecked = action.enabled) }
    }

    private fun handleBackClick() = sendEvent(AccountSecurityEvent.NavigateBack)

    private fun handleChangeMasterPasswordClick() {
        sendEvent(AccountSecurityEvent.NavigateToChangeMasterPassword(webSettingsUrl))
    }

    private fun handleConfirmLogoutClick() {
        mutableStateFlow.update { it.copy(dialog = null) }
        authRepository.logout(
            reason = LogoutReason.Click(source = "AccountSecurityViewModel"),
        )
    }

    private fun handleDeleteAccountClick() {
        sendEvent(AccountSecurityEvent.NavigateToDeleteAccount)
    }

    private fun handleDismissDialog() {
        mutableStateFlow.update { it.copy(dialog = null) }
    }

    private fun handleEnableBiometricsClick() {
        authRepository
            .createCipherOrNull(userId = state.userId)
            ?.let {
                sendEvent(
                    AccountSecurityEvent.ShowBiometricsPrompt(
                        // Generate a new key in case the previous one was invalidated
                        cipher = it,
                    ),
                )
            }
            ?: run {
                mutableStateFlow.update {
                    it.copy(
                        dialog = AccountSecurityDialog.Error(
                            title = BitwardenString.an_error_has_occurred.asText(),
                            message = BitwardenString.generic_error_message.asText(),
                        ),
                    )
                }
            }
        dismissUnlockNotificationBadge()
    }

    private fun handleEnableDeviceCredentialClick() {
        authRepository
            .createDeviceCredentialCipherOrNull(userId = state.userId)
            ?.let {
                sendEvent(
                    AccountSecurityEvent.ShowDeviceCredentialPrompt(
                        cipher = it,
                    ),
                )
            }
            ?: run {
                mutableStateFlow.update {
                    it.copy(
                        dialog = AccountSecurityDialog.Error(
                            title = BitwardenString.an_error_has_occurred.asText(),
                            message = BitwardenString.generic_error_message.asText(),
                        ),
                    )
                }
            }
        dismissUnlockNotificationBadge()
    }

    private fun handleFingerPrintLearnMoreClick() {
        sendEvent(AccountSecurityEvent.NavigateToFingerprintPhrase)
    }

    private fun handleLockNowClick() {
        vaultRepository.lockVaultForCurrentUser(isUserInitiated = true)
    }

    private fun handlePushNotificationConfirm() {
        sendEvent(AccountSecurityEvent.NavigateToApplicationDataSettings)
    }

    private fun handleLogoutClick() {
        mutableStateFlow.update { it.copy(dialog = AccountSecurityDialog.ConfirmLogout) }
    }

    private fun handlePendingLoginRequestsClick() {
        sendEvent(AccountSecurityEvent.NavigateToPendingRequests)
    }

    private fun handleVaultTimeoutTypeSelect(action: AccountSecurityAction.VaultTimeoutTypeSelect) {
        val previousTimeout = state.vaultTimeout
        val vaultTimeout = when (action.vaultTimeoutType) {
            VaultTimeout.Type.IMMEDIATELY -> VaultTimeout.Immediately
            VaultTimeout.Type.ONE_MINUTE -> VaultTimeout.OneMinute
            VaultTimeout.Type.FIVE_MINUTES -> VaultTimeout.FiveMinutes
            VaultTimeout.Type.FIFTEEN_MINUTES -> VaultTimeout.FifteenMinutes
            VaultTimeout.Type.THIRTY_MINUTES -> VaultTimeout.ThirtyMinutes
            VaultTimeout.Type.ONE_HOUR -> VaultTimeout.OneHour
            VaultTimeout.Type.FOUR_HOURS -> VaultTimeout.FourHours
            VaultTimeout.Type.ON_APP_RESTART -> VaultTimeout.OnAppRestart
            VaultTimeout.Type.NEVER -> VaultTimeout.Never
            VaultTimeout.Type.CUSTOM -> {
                previousTimeout as? VaultTimeout.Custom
                    ?: VaultTimeout.Custom(vaultTimeoutInMinutes = 0)
            }
        }
        handleVaultTimeoutSelect(vaultTimeout = vaultTimeout)
    }

    private fun handleCustomVaultTimeoutSelect(
        action: AccountSecurityAction.CustomVaultTimeoutSelect,
    ) {
        handleVaultTimeoutSelect(vaultTimeout = action.customVaultTimeout)
    }

    private fun handleVaultTimeoutSelect(vaultTimeout: VaultTimeout) {
        mutableStateFlow.update {
            it.copy(
                vaultTimeout = vaultTimeout,
            )
        }
        settingsRepository.vaultTimeout = vaultTimeout
    }

    private fun handleVaultTimeoutActionSelect(
        action: AccountSecurityAction.VaultTimeoutActionSelect,
    ) {
        setVaultTimeoutAction(action.vaultTimeoutAction)
    }

    private fun handleTwoStepLoginClick() {
        sendEvent(AccountSecurityEvent.NavigateToTwoStepLogin(webSettingsUrl))
    }

    private fun handleUnlockWithBiometricToggleDisabled() {
        authRepository.clearBiometrics(userId = state.userId)
        mutableStateFlow.update { it.copy(isUnlockWithBiometricsEnabled = false) }
        validateVaultTimeoutAction()
    }

    private fun handleUnlockWithBiometricToggleEnabled(
        action: AccountSecurityAction.UnlockWithBiometricToggleEnabled,
    ) {
        mutableStateFlow.update {
            it.copy(
                dialog = AccountSecurityDialog.Loading(BitwardenString.saving.asText()),
                isUnlockWithBiometricsEnabled = true,
            )
        }
        viewModelScope.launch {
            val result = settingsRepository.setupBiometricsKey(cipher = action.cipher)
            sendAction(AccountSecurityAction.Internal.BiometricsKeyResultReceive(result = result))
        }
    }

    private fun handleUnlockWithDeviceCredentialToggleDisabled() {
        authRepository.clearBiometrics(userId = state.userId)
        mutableStateFlow.update {
            it.copy(
                isUnlockWithBiometricsEnabled = false,
                isUnlockWithDeviceCredentialEnabled = false,
            )
        }
        validateVaultTimeoutAction()
    }

    private fun handleUnlockWithDeviceCredentialToggleEnabled(
        action: AccountSecurityAction.UnlockWithDeviceCredentialToggleEnabled,
    ) {
        mutableStateFlow.update {
            it.copy(
                dialog = AccountSecurityDialog.Loading(BitwardenString.saving.asText()),
                isUnlockWithDeviceCredentialEnabled = true,
            )
        }
        viewModelScope.launch {
            val result = settingsRepository.setupDeviceCredentialKey(cipher = action.cipher)
            sendAction(
                AccountSecurityAction.Internal.DeviceCredentialKeyResultReceive(result = result),
            )
        }
    }

    private fun handleUnlockWithPinToggle(action: AccountSecurityAction.UnlockWithPinToggle) {
        when (val pinState = action.unlockWithPinState) {
            UnlockWithPinState.PendingEnabled -> {
                mutableStateFlow.update {
                    it.copy(isUnlockWithPinEnabled = true)
                }
            }

            UnlockWithPinState.Disabled -> {
                mutableStateFlow.update {
                    it.copy(
                        isUnlockWithPinEnabled = false,
                        isDuressPinEnabled = false,
                        isPasswordOnRestartRequiredWithPin = false,
                    )
                }
                settingsRepository.clearUnlockPin()
                validateVaultTimeoutAction()
                dismissUnlockNotificationBadge()
            }

            is UnlockWithPinState.Enabled -> {
                viewModelScope.launch {
                    if (settingsRepository.isDuressPin(pin = pinState.pin)) {
                        mutableStateFlow.update {
                            it.copy(
                                isUnlockWithPinEnabled = settingsRepository.isUnlockWithPinEnabled,
                                dialog = AccountSecurityDialog.Error(
                                    title = BitwardenString.an_error_has_occurred.asText(),
                                    message = BitwardenString.choose_a_different_pin.asText(),
                                ),
                            )
                        }
                        return@launch
                    }
                    // Enabling Secure PIN disables biometric and system-PIN device logins.
                    authRepository.clearBiometrics(userId = state.userId)
                    settingsRepository.storeUnlockPin(
                        pin = pinState.pin,
                        shouldRequireMasterPasswordOnRestart =
                            pinState.shouldRequireMasterPasswordOnRestart,
                    )
                    mutableStateFlow.update {
                        it.copy(
                            isUnlockWithPinEnabled = true,
                            isUnlockWithBiometricsEnabled = false,
                            isUnlockWithDeviceCredentialEnabled = false,
                            isPasswordOnRestartRequiredWithPin =
                                pinState.shouldRequireMasterPasswordOnRestart,
                        )
                    }
                    dismissUnlockNotificationBadge()
                }
            }
        }
    }

    private fun handleDuressPinToggleDisabled() {
        settingsRepository.clearDuressPin()
        mutableStateFlow.update { it.copy(isDuressPinEnabled = false) }
    }

    private fun handleDuressPinSubmit(action: AccountSecurityAction.DuressPinSubmit) {
        if (action.pin.length < MIN_DURESS_PIN_LENGTH) {
            mutableStateFlow.update {
                it.copy(
                    dialog = AccountSecurityDialog.Error(
                        title = BitwardenString.an_error_has_occurred.asText(),
                        message = BitwardenString.generic_error_message.asText(),
                    ),
                )
            }
            return
        }
        mutableStateFlow.update {
            it.copy(dialog = AccountSecurityDialog.Loading(BitwardenString.saving.asText()))
        }
        viewModelScope.launch {
            val result = when (val validation = authRepository.validatePinUserKey(action.pin)) {
                is ValidatePinResult.Success -> {
                    if (validation.isValid) {
                        DuressPinSaveResult.SameAsSecurePin
                    } else {
                        settingsRepository.storeDuressPin(pin = action.pin)
                        DuressPinSaveResult.Success
                    }
                }

                is ValidatePinResult.Error -> DuressPinSaveResult.Error
            }
            sendAction(AccountSecurityAction.Internal.DuressPinSaveResultReceive(result = result))
        }
    }

    private fun handleManageDevicesClick() {
        sendEvent(AccountSecurityEvent.NavigateToManageDevices)
    }

    private fun handleInternalAction(action: AccountSecurityAction.Internal) {
        when (action) {
            is AccountSecurityAction.Internal.BiometricsKeyResultReceive -> {
                handleBiometricsKeyResultReceive(action)
            }

            is AccountSecurityAction.Internal.DeviceCredentialKeyResultReceive -> {
                handleDeviceCredentialKeyResultReceive(action)
            }

            is AccountSecurityAction.Internal.FingerprintResultReceive -> {
                handleFingerprintResultReceived(action)
            }

            is AccountSecurityAction.Internal.PolicyUpdateReceive -> {
                handlePolicyUpdateReceive(action)
            }

            is AccountSecurityAction.Internal.ShowUnlockBadgeUpdated -> {
                handleShowUnlockBadgeUpdated(action)
            }

            is AccountSecurityAction.Internal.BiometricLockUpdate -> {
                hanleBiometricUnlockUpdate(action)
            }

            is AccountSecurityAction.Internal.DeviceCredentialLockUpdate -> {
                handleDeviceCredentialUnlockUpdate(action)
            }

            is AccountSecurityAction.Internal.PinProtectedLockUpdate -> {
                handlePinProtectedLockUpdate(action)
            }

            is AccountSecurityAction.Internal.DuressPinLockUpdate -> {
                handleDuressPinLockUpdate(action)
            }

            is AccountSecurityAction.Internal.DuressPinSaveResultReceive -> {
                handleDuressPinSaveResultReceive(action)
            }

            is AccountSecurityAction.Internal.RemovePinPolicyUpdateReceive -> {
                handleRemovePinPolicyUpdate(action)
            }

            is AccountSecurityAction.Internal.ManageDevicesFlagUpdateReceive -> {
                handleManageDevicesFlagUpdateReceive(action)
            }
        }
    }

    private fun handleRemovePinPolicyUpdate(
        action: AccountSecurityAction.Internal.RemovePinPolicyUpdateReceive,
    ) {
        mutableStateFlow.update {
            it.copy(
                removeUnlockWithPinPolicyEnabled = action.removeUnlockWithPinPolicyEnabled,
            )
        }
    }

    private fun handlePinProtectedLockUpdate(
        action: AccountSecurityAction.Internal.PinProtectedLockUpdate,
    ) {
        mutableStateFlow.update {
            it.copy(
                isUnlockWithPinEnabled = action.isPinProtected,
            )
        }
    }

    private fun handleDuressPinLockUpdate(
        action: AccountSecurityAction.Internal.DuressPinLockUpdate,
    ) {
        mutableStateFlow.update {
            it.copy(
                isDuressPinEnabled = action.isDuressPinEnabled,
            )
        }
    }

    private fun handleDuressPinSaveResultReceive(
        action: AccountSecurityAction.Internal.DuressPinSaveResultReceive,
    ) {
        when (action.result) {
            DuressPinSaveResult.Success -> {
                mutableStateFlow.update {
                    it.copy(
                        dialog = null,
                        isDuressPinEnabled = true,
                    )
                }
            }

            DuressPinSaveResult.SameAsSecurePin -> {
                mutableStateFlow.update {
                    it.copy(
                        dialog = AccountSecurityDialog.Error(
                            title = BitwardenString.an_error_has_occurred.asText(),
                            message = BitwardenString.duress_pin_same_as_secure_pin.asText(),
                        ),
                    )
                }
            }

            DuressPinSaveResult.Error -> {
                mutableStateFlow.update {
                    it.copy(
                        dialog = AccountSecurityDialog.Error(
                            title = BitwardenString.an_error_has_occurred.asText(),
                            message = BitwardenString.generic_error_message.asText(),
                        ),
                    )
                }
            }
        }
    }

    private fun hanleBiometricUnlockUpdate(
        action: AccountSecurityAction.Internal.BiometricLockUpdate,
    ) {
        mutableStateFlow.update {
            it.copy(
                isUnlockWithBiometricsEnabled = action.isBiometricEnabled,
            )
        }
    }

    private fun handleDeviceCredentialUnlockUpdate(
        action: AccountSecurityAction.Internal.DeviceCredentialLockUpdate,
    ) {
        mutableStateFlow.update {
            it.copy(
                isUnlockWithDeviceCredentialEnabled = action.isDeviceCredentialEnabled,
            )
        }
    }

    private fun handleShowUnlockBadgeUpdated(
        action: AccountSecurityAction.Internal.ShowUnlockBadgeUpdated,
    ) {
        mutableStateFlow.update {
            it.copy(
                shouldShowUnlockActionCard = action.showUnlockBadge,
            )
        }
    }

    private fun handleBiometricsKeyResultReceive(
        action: AccountSecurityAction.Internal.BiometricsKeyResultReceive,
    ) {
        when (action.result) {
            is BiometricsKeyResult.Error -> {
                mutableStateFlow.update {
                    it.copy(
                        dialog = null,
                        isUnlockWithBiometricsEnabled = false,
                    )
                }
            }

            BiometricsKeyResult.Success -> {
                mutableStateFlow.update {
                    it.copy(
                        dialog = null,
                        isUnlockWithBiometricsEnabled = true,
                        isUnlockWithDeviceCredentialEnabled = false,
                        isUnlockWithPinEnabled = false,
                        isDuressPinEnabled = false,
                        isPasswordOnRestartRequiredWithPin = false,
                    )
                }
            }
        }
    }

    private fun handleDeviceCredentialKeyResultReceive(
        action: AccountSecurityAction.Internal.DeviceCredentialKeyResultReceive,
    ) {
        when (action.result) {
            is BiometricsKeyResult.Error -> {
                mutableStateFlow.update {
                    it.copy(
                        dialog = null,
                        isUnlockWithDeviceCredentialEnabled = false,
                    )
                }
            }

            BiometricsKeyResult.Success -> {
                mutableStateFlow.update {
                    it.copy(
                        dialog = null,
                        isUnlockWithBiometricsEnabled = false,
                        isUnlockWithDeviceCredentialEnabled = true,
                        isUnlockWithPinEnabled = false,
                        isDuressPinEnabled = false,
                        isPasswordOnRestartRequiredWithPin = false,
                    )
                }
            }
        }
    }

    private fun handleFingerprintResultReceived(
        action: AccountSecurityAction.Internal.FingerprintResultReceive,
    ) {
        mutableStateFlow.update {
            it.copy(
                fingerprintPhrase = when (val result = action.fingerprintResult) {
                    is UserFingerprintResult.Success -> result.fingerprint.asText()
                    // This should never fail for an unlocked account.
                    is UserFingerprintResult.Error -> "".asText()
                },
            )
        }
    }

    private fun handlePolicyUpdateReceive(
        action: AccountSecurityAction.Internal.PolicyUpdateReceive,
    ) {
        // The vault timeout policy can only be implemented in organizations that have
        // the single organization policy, meaning that if this is enabled, the user is
        // only in one organization and hence there is only one result in the list.
        val vaultTimeoutPolicy = action.vaultTimeoutPolicies?.firstOrNull()
        mutableStateFlow.update {
            it.copy(
                vaultTimeoutPolicy = vaultTimeoutPolicy?.let { policy ->
                    VaultTimeoutPolicy(
                        minutes = policy.minutes,
                        action = policy.action,
                        type = policy.type,
                    )
                },
            )
        }
    }

    private fun validateVaultTimeoutAction() {
        if (!state.hasUnlockMechanism) {
            setVaultTimeoutAction(VaultTimeoutAction.LOGOUT)
        }
    }

    private fun setVaultTimeoutAction(vaultTimeoutAction: VaultTimeoutAction) {
        mutableStateFlow.update { it.copy(vaultTimeoutAction = vaultTimeoutAction) }
        settingsRepository.vaultTimeoutAction = vaultTimeoutAction
    }

    private fun handleManageDevicesFlagUpdateReceive(
        action: AccountSecurityAction.Internal.ManageDevicesFlagUpdateReceive,
    ) {
        mutableStateFlow.update { it.copy(isManageDevicesEnabled = action.isEnabled) }
    }

    private fun dismissUnlockNotificationBadge() {
        if (!state.shouldShowUnlockActionCard) return
        firstTimeActionManager.storeShowUnlockSettingBadge(
            showBadge = false,
        )
    }
}

/**
 * Models state for the Account Security screen.
 */
@Parcelize
data class AccountSecurityState(
    val dialog: AccountSecurityDialog?,
    val fingerprintPhrase: Text,
    val isAuthenticatorSyncChecked: Boolean,
    val isUnlockWithBiometricsEnabled: Boolean,
    val isUnlockWithDeviceCredentialEnabled: Boolean = false,
    val isUnlockWithPasswordEnabled: Boolean,
    val isUnlockWithPinEnabled: Boolean,
    val isDuressPinEnabled: Boolean = false,
    val isPasswordOnRestartRequiredWithPin: Boolean = false,
    val isManageDevicesEnabled: Boolean,
    val shouldShowEnableAuthenticatorSync: Boolean,
    val userId: String,
    val vaultTimeout: VaultTimeout,
    val vaultTimeoutAction: VaultTimeoutAction,
    val vaultTimeoutPolicy: VaultTimeoutPolicy?,
    val shouldShowUnlockActionCard: Boolean,
    val removeUnlockWithPinPolicyEnabled: Boolean,
) : Parcelable {
    /**
     * Indicates that there is a mechanism for unlocking your vault in place.
     */
    val hasUnlockMechanism: Boolean
        get() = isUnlockWithPasswordEnabled ||
            isUnlockWithPinEnabled ||
            isUnlockWithBiometricsEnabled ||
            isUnlockWithDeviceCredentialEnabled

    /**
     * Indicates that the vault timeout action is enabled.
     */
    val isSessionTimeoutActionEnabled: Boolean
        get() = hasUnlockMechanism && vaultTimeoutPolicy?.action == null

    /**
     * The text to display for the session timeout.
     */
    val sessionTimeoutSupportText: Text?
        get() = vaultTimeoutPolicy?.let { policy ->
            when (policy.type) {
                PolicyInformation.VaultTimeout.Type.NEVER -> {
                    BitwardenString
                        .your_organization_has_set_the_default_session_timeout_to_never
                        .asText()
                }

                PolicyInformation.VaultTimeout.Type.ON_APP_RESTART,
                PolicyInformation.VaultTimeout.Type.ON_SYSTEM_LOCK,
                    -> {
                    BitwardenString
                        .your_organization_has_set_the_default_session_timeout_to_on_app_restart
                        .asText()
                }

                PolicyInformation.VaultTimeout.Type.IMMEDIATELY -> {
                    BitwardenString.this_setting_is_managed_by_your_organization.asText()
                }

                PolicyInformation.VaultTimeout.Type.CUSTOM,
                null,
                    -> {
                    // Calculate the hours and minutes to show in the policy label.
                    val hours = policy.minutes?.floorDiv(MINUTES_PER_HOUR).takeUnless { it == 0 }
                    val minutes = policy.minutes?.mod(MINUTES_PER_HOUR).takeUnless { it == 0 }
                    if (hours != null && minutes != null) {
                        BitwardenString.vault_timeout_policy_in_effect_hours_minutes_format.asText(
                            BitwardenPlurals.hours_format.asPluralsText(hours, hours),
                            BitwardenPlurals.minutes_format.asPluralsText(minutes, minutes),
                        )
                    } else if (hours != null) {
                        BitwardenString.vault_timeout_policy_in_effect_format.asText(
                            BitwardenPlurals.hours_format.asPluralsText(hours, hours),
                        )
                    } else if (minutes != null) {
                        BitwardenString.vault_timeout_policy_in_effect_format.asText(
                            BitwardenPlurals.minutes_format.asPluralsText(minutes, minutes),
                        )
                    } else {
                        null
                    }
                }
            }
        }

    /**
     * The text to display for the session timeout action.
     */
    val sessionTimeoutActionSupportingText: Text?
        get() = if (vaultTimeoutPolicy?.action != null) {
            BitwardenString.this_setting_is_managed_by_your_organization.asText()
        } else if (!hasUnlockMechanism) {
            BitwardenString.set_up_an_unlock_option_to_change_your_vault_timeout_action.asText()
        } else {
            null
        }
}

/**
 * Models the vault timeout policy.
 */
@Parcelize
data class VaultTimeoutPolicy(
    val minutes: Int?,
    val action: PolicyInformation.VaultTimeout.Action?,
    val type: PolicyInformation.VaultTimeout.Type?,
) : Parcelable

/**
 * Representation of the dialogs that can be displayed on account security screen.
 */
sealed class AccountSecurityDialog : Parcelable {
    /**
     * Allows the user to confirm that they want to logout.
     */
    @Parcelize
    data object ConfirmLogout : AccountSecurityDialog()

    /**
     * Allows the user to view their fingerprint phrase.
     */
    @Parcelize
    data object FingerprintPhrase : AccountSecurityDialog()

    /**
     * Displays a loading dialog.
     */
    @Parcelize
    data class Loading(
        val message: Text,
    ) : AccountSecurityDialog()

    /**
     * Displays an error dialog with a title and message.
     */
    @Parcelize
    data class Error(
        val title: Text,
        val message: Text,
    ) : AccountSecurityDialog()
}

/**
 * Models events for the account security screen.
 */
sealed class AccountSecurityEvent {
    /**
     * Navigate back.
     */
    data object NavigateBack : AccountSecurityEvent()

    /**
     * Navigate to the application's settings screen.
     */
    data object NavigateToApplicationDataSettings : AccountSecurityEvent()

    /**
     * Navigate to the delete account screen.
     */
    data object NavigateToDeleteAccount : AccountSecurityEvent()

    /**
     * Navigate to fingerprint phrase information.
     */
    data object NavigateToFingerprintPhrase : AccountSecurityEvent()

    /**
     * Navigate to the Pending Login Requests screen.
     */
    data object NavigateToPendingRequests : AccountSecurityEvent()

    /**
     * Navigate to the two step login screen.
     */
    data class NavigateToTwoStepLogin(val url: String) : AccountSecurityEvent()

    /**
     * Navigate to the change master password screen.
     */
    data class NavigateToChangeMasterPassword(val url: String) : AccountSecurityEvent()

    /**
     * Shows the prompt for biometrics using with the given [cipher].
     */
    data class ShowBiometricsPrompt(
        val cipher: Cipher,
    ) : AccountSecurityEvent()

    /**
     * Shows the system device-credential (PIN/pattern/password) prompt using the given [cipher].
     */
    data class ShowDeviceCredentialPrompt(
        val cipher: Cipher,
    ) : AccountSecurityEvent()

    /**
     * Navigate to the setup unlock screen.
     */
    data object NavigateToSetupUnlockScreen : AccountSecurityEvent()

    /**
     * Navigate to the Manage Devices screen.
     */
    data object NavigateToManageDevices : AccountSecurityEvent()
}

/**
 * Models actions for the account security screen.
 */
sealed class AccountSecurityAction {

    /**
     * User clicked account fingerprint phrase.
     */
    data object AccountFingerprintPhraseClick : AccountSecurityAction()

    /**
     * User clicked the authenticator sync toggle.
     */
    data class AuthenticatorSyncToggle(
        val enabled: Boolean,
    ) : AccountSecurityAction()

    /**
     * User clicked back button.
     */
    data object BackClick : AccountSecurityAction()

    /**
     * User clicked change master password.
     */
    data object ChangeMasterPasswordClick : AccountSecurityAction()

    /**
     * User confirmed they want to logout.
     */
    data object ConfirmLogoutClick : AccountSecurityAction()

    /**
     * User clicked delete account.
     */
    data object DeleteAccountClick : AccountSecurityAction()

    /**
     * User dismissed the currently displayed dialog.
     */
    data object DismissDialog : AccountSecurityAction()

    /**
     * The user clicked to enable biometrics.
     */
    data object EnableBiometricsClick : AccountSecurityAction()

    /**
     * The user clicked to enable system device-credential (PIN/pattern/password) unlock.
     */
    data object EnableDeviceCredentialClick : AccountSecurityAction()

    /**
     * User clicked fingerprint phrase.
     */
    data object FingerPrintLearnMoreClick : AccountSecurityAction()

    /**
     * User clicked lock now.
     */
    data object LockNowClick : AccountSecurityAction()

    /**
     * User clicked log out.
     */
    data object LogoutClick : AccountSecurityAction()

    /**
     * User clicked manage devices.
     */
    data object ManageDevicesClick : AccountSecurityAction()

    /**
     * User clicked pending login requests.
     */
    data object PendingLoginRequestsClick : AccountSecurityAction()

    /**
     * User selected a [vaultTimeoutType].
     */
    data class VaultTimeoutTypeSelect(
        val vaultTimeoutType: VaultTimeout.Type,
    ) : AccountSecurityAction()

    /**
     * User selected an updated [VaultTimeout.Custom].
     */
    data class CustomVaultTimeoutSelect(
        val customVaultTimeout: VaultTimeout.Custom,
    ) : AccountSecurityAction()

    /**
     * User selected a [VaultTimeoutAction].
     */
    data class VaultTimeoutActionSelect(
        val vaultTimeoutAction: VaultTimeoutAction,
    ) : AccountSecurityAction()

    /**
     * User clicked two-step login.
     */
    data object TwoStepLoginClick : AccountSecurityAction()

    /**
     * User toggled the unlock with biometrics switch to off.
     */
    data object UnlockWithBiometricToggleDisabled : AccountSecurityAction()

    /**
     * User toggled the unlock with biometrics switch to on.
     */
    data class UnlockWithBiometricToggleEnabled(
        val cipher: Cipher,
    ) : AccountSecurityAction()

    /**
     * User toggled the unlock with system PIN switch to off.
     */
    data object UnlockWithDeviceCredentialToggleDisabled : AccountSecurityAction()

    /**
     * User toggled the unlock with system PIN switch to on and authenticated [cipher].
     */
    data class UnlockWithDeviceCredentialToggleEnabled(
        val cipher: Cipher,
    ) : AccountSecurityAction()

    /**
     * User confirmed the push notification permission prompt.
     */
    data object PushNotificationConfirm : AccountSecurityAction()

    /**
     * User toggled the unlock with pin switch.
     */
    data class UnlockWithPinToggle(
        val unlockWithPinState: UnlockWithPinState,
    ) : AccountSecurityAction()

    /**
     * User toggled the duress PIN switch to off.
     */
    data object DuressPinToggleDisabled : AccountSecurityAction()

    /**
     * User submitted a new duress PIN to validate and store.
     */
    data class DuressPinSubmit(
        val pin: String,
    ) : AccountSecurityAction()

    /**
     * User has dismissed the unlock action card.
     */
    data object UnlockActionCardDismiss : AccountSecurityAction()

    /**
     * User has clicked the CTA on the unlock action card.
     */
    data object UnlockActionCardCtaClick : AccountSecurityAction()

    /**
     * Models actions that can be sent by the view model itself.
     */
    sealed class Internal : AccountSecurityAction() {

        /**
         * A biometrics key result has been received.
         */
        data class BiometricsKeyResultReceive(
            val result: BiometricsKeyResult,
        ) : Internal()

        /**
         * A system device-credential key setup result has been received.
         */
        data class DeviceCredentialKeyResultReceive(
            val result: BiometricsKeyResult,
        ) : Internal()

        /**
         * A fingerprint has been received.
         */
        data class FingerprintResultReceive(
            val fingerprintResult: UserFingerprintResult,
        ) : Internal()

        /**
         * A policy update has been received.
         */
        data class PolicyUpdateReceive(
            val vaultTimeoutPolicies: List<PolicyInformation.VaultTimeout>?,
        ) : Internal()

        /**
         * A remove pin policy update has been received.
         */
        data class RemovePinPolicyUpdateReceive(
            val removeUnlockWithPinPolicyEnabled: Boolean,
        ) : Internal()

        /**
         * The show unlock badge update has been received.
         */
        data class ShowUnlockBadgeUpdated(val showUnlockBadge: Boolean) : Internal()

        /**
         * The user's biometric unlock status has been updated.
         */
        data class BiometricLockUpdate(
            val isBiometricEnabled: Boolean,
        ) : Internal()

        /**
         * The user's system device-credential unlock status has been updated.
         */
        data class DeviceCredentialLockUpdate(
            val isDeviceCredentialEnabled: Boolean,
        ) : Internal()

        /**
         * The user's pin unlock status has been updated.
         */
        data class PinProtectedLockUpdate(
            val isPinProtected: Boolean,
        ) : Internal()

        /**
         * The user's duress PIN status has been updated.
         */
        data class DuressPinLockUpdate(
            val isDuressPinEnabled: Boolean,
        ) : Internal()

        /**
         * A duress PIN validation and save operation completed.
         */
        data class DuressPinSaveResultReceive(
            val result: DuressPinSaveResult,
        ) : Internal()

        /**
         * The manage devices feature flag has been updated.
         */
        data class ManageDevicesFlagUpdateReceive(
            val isEnabled: Boolean,
        ) : Internal()
    }
}

/**
 * Outcome of validating and saving a duress PIN.
 */
sealed interface DuressPinSaveResult {
    data object Success : DuressPinSaveResult
    data object SameAsSecurePin : DuressPinSaveResult
    data object Error : DuressPinSaveResult
}
