package com.x8bit.bitwarden.ui.platform.feature.settings.accountsecurity.pinsettings

import com.bitwarden.ui.platform.base.BaseViewModelTest
import com.bitwarden.ui.platform.resource.BitwardenString
import com.bitwarden.ui.util.asText
import com.x8bit.bitwarden.data.auth.repository.AuthRepository
import com.x8bit.bitwarden.data.auth.repository.model.UserState
import com.x8bit.bitwarden.data.auth.repository.model.ValidatePinResult
import com.x8bit.bitwarden.data.platform.repository.SettingsRepository
import com.x8bit.bitwarden.data.vault.repository.VaultRepository
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.runs
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PinSettingsViewModelTest : BaseViewModelTest() {

    private val authRepository: AuthRepository = mockk(relaxed = true) {
        every { userStateFlow } returns MutableStateFlow<UserState?>(null)
    }
    private var persistedGateAttempts: Int = 0
    private val settingsRepository: SettingsRepository = mockk(relaxed = true) {
        every { isDuressPinEnabled } returns false
        every { isPasswordOnRestartRequiredWithPin } returns false
        every { isUnlockWithBiometricsEnabled } returns false
        every { isUnlockWithDeviceCredentialEnabled } returns false
        every { pinSettingsGateAttempts } answers { persistedGateAttempts }
        every { pinSettingsGateAttempts = any() } answers {
            persistedGateAttempts = firstArg()
        }
        coEvery { isDuressPin(pin = any()) } returns false
    }
    private val vaultRepository: VaultRepository = mockk(relaxed = true)

    private fun createViewModel(): PinSettingsViewModel = PinSettingsViewModel(
        authRepository = authRepository,
        settingsRepository = settingsRepository,
        vaultRepository = vaultRepository,
    )

    @Test
    fun `duress PIN at the gate should be rejected without wiping`() = runTest {
        coEvery { authRepository.validatePinUserKey(pin = "9999") } returns
            ValidatePinResult.Success(isValid = false)
        val viewModel = createViewModel()

        viewModel.trySendAction(PinSettingsAction.GateInputChange("9999"))
        viewModel.trySendAction(PinSettingsAction.GateSubmitClick)

        assertFalse(viewModel.stateFlow.value.isUnlocked)
        assertEquals(1, viewModel.stateFlow.value.failedGateAttempts)
        verify(exactly = 0) {
            authRepository.logout(userId = any(), reason = any())
            vaultRepository.lockVaultForCurrentUser(isUserInitiated = any())
        }
    }

    @Test
    fun `five failed gate attempts should lock the vault`() = runTest {
        coEvery { authRepository.validatePinUserKey(pin = any()) } returns
            ValidatePinResult.Success(isValid = false)
        val viewModel = createViewModel()

        repeat(5) {
            viewModel.trySendAction(PinSettingsAction.GateInputChange("0000"))
            viewModel.trySendAction(PinSettingsAction.GateSubmitClick)
        }

        verify(exactly = 1) {
            vaultRepository.lockVaultForCurrentUser(isUserInitiated = true)
        }
        verify(exactly = 0) {
            authRepository.logout(userId = any(), reason = any())
        }
    }

    @Test
    fun `change PIN should keep the duress PIN`() = runTest {
        every { settingsRepository.isDuressPinEnabled } returns true
        coEvery { settingsRepository.isDuressPin(pin = "5678") } returns false
        val viewModel = createViewModel()

        viewModel.trySendAction(
            PinSettingsAction.ChangePinSubmit(
                pin = "5678",
                shouldRequireMasterPasswordOnRestart = false,
            ),
        )

        verify(exactly = 1) {
            settingsRepository.storeUnlockPin(
                pin = "5678",
                shouldRequireMasterPasswordOnRestart = false,
            )
        }
        verify(exactly = 0) {
            settingsRepository.clearUnlockPin()
            settingsRepository.clearDuressPin()
        }
    }

    @Test
    fun `turning off PIN should clear the duress PIN`() {
        every { settingsRepository.isDuressPinEnabled } returns true
        val viewModel = createViewModel()

        viewModel.trySendAction(PinSettingsAction.TurnOffPinClick)

        verify(exactly = 1) {
            settingsRepository.clearUnlockPin()
        }
        assertFalse(viewModel.stateFlow.value.isDuressPinEnabled)
    }

    @Test
    fun `duress setup should require the recovery checkbox`() = runTest {
        val viewModel = createViewModel()
        viewModel.trySendAction(PinSettingsAction.OpenDuressSetupClick)
        viewModel.trySendAction(PinSettingsAction.DuressPinSubmit(pin = "9999"))

        coVerify(exactly = 0) {
            settingsRepository.storeDuressPin(pin = any())
        }

        coEvery { authRepository.validatePinUserKey(pin = "9999") } returns
            ValidatePinResult.Success(isValid = false)
        coEvery { settingsRepository.storeDuressPin(pin = "9999") } just runs
        viewModel.trySendAction(PinSettingsAction.RecoveryCodeCheckedChange(true))
        viewModel.trySendAction(PinSettingsAction.DuressPinSubmit(pin = "9999"))

        coVerify(exactly = 1) {
            settingsRepository.storeDuressPin(pin = "9999")
        }
        assertTrue(viewModel.stateFlow.value.isDuressPinEnabled)
    }

    @Test
    fun `on DuressPinSubmit with matching Secure PIN should reject`() = runTest {
        coEvery { authRepository.validatePinUserKey(pin = "1234") } returns
            ValidatePinResult.Success(isValid = true)
        val viewModel = createViewModel()

        viewModel.trySendAction(PinSettingsAction.OpenDuressSetupClick)
        viewModel.trySendAction(PinSettingsAction.RecoveryCodeCheckedChange(true))
        viewModel.trySendAction(PinSettingsAction.DuressPinSubmit(pin = "1234"))

        assertEquals(
            PinSettingsState.Dialog.Error(
                title = BitwardenString.an_error_has_occurred.asText(),
                message = BitwardenString.duress_pin_same_as_secure_pin.asText(),
            ),
            viewModel.stateFlow.value.dialog,
        )
        coVerify(exactly = 0) {
            settingsRepository.storeDuressPin(pin = any())
        }
    }

    @Test
    fun `failed gate attempts should persist across re-entry and lock on fifth cumulative failure`() =
        runTest {
            coEvery { authRepository.validatePinUserKey(pin = any()) } returns
                ValidatePinResult.Success(isValid = false)

            val firstSession = createViewModel()
            repeat(3) {
                firstSession.trySendAction(PinSettingsAction.GateInputChange("0000"))
                firstSession.trySendAction(PinSettingsAction.GateSubmitClick)
            }
            assertEquals(3, persistedGateAttempts)

            // Backing out and re-entering creates a fresh ViewModel; failure count must persist.
            val secondSession = createViewModel()
            assertEquals(3, secondSession.stateFlow.value.failedGateAttempts)

            repeat(2) {
                secondSession.trySendAction(PinSettingsAction.GateInputChange("0000"))
                secondSession.trySendAction(PinSettingsAction.GateSubmitClick)
            }
            assertEquals(5, persistedGateAttempts)
            verify(exactly = 1) {
                vaultRepository.lockVaultForCurrentUser(isUserInitiated = true)
            }
        }

    @Test
    fun `successful gate unlock should reset persisted failed attempts`() = runTest {
        persistedGateAttempts = 3
        coEvery { authRepository.validatePinUserKey(pin = "1234") } returns
            ValidatePinResult.Success(isValid = true)
        val viewModel = createViewModel()

        viewModel.trySendAction(PinSettingsAction.GateInputChange("1234"))
        viewModel.trySendAction(PinSettingsAction.GateSubmitClick)

        assertTrue(viewModel.stateFlow.value.isUnlocked)
        assertEquals(0, viewModel.stateFlow.value.failedGateAttempts)
        assertEquals(0, persistedGateAttempts)
    }

    @Test
    fun `delayed gate success after AppBackgrounded should not unlock gate`() = runTest {
        val validation = CompletableDeferred<ValidatePinResult>()
        coEvery { authRepository.validatePinUserKey(pin = "1234") } coAnswers {
            validation.await()
        }
        val viewModel = createViewModel()

        viewModel.trySendAction(PinSettingsAction.GateInputChange("1234"))
        viewModel.trySendAction(PinSettingsAction.GateSubmitClick)
        viewModel.trySendAction(PinSettingsAction.AppBackgrounded)
        validation.complete(ValidatePinResult.Success(isValid = true))
        advanceUntilIdle()

        assertFalse(viewModel.stateFlow.value.isUnlocked)
        assertEquals("", viewModel.stateFlow.value.gateInput)
    }

    @Test
    fun `on AppBackgrounded should re-lock gate without resetting failed attempts`() = runTest {
        coEvery { authRepository.validatePinUserKey(pin = "0000") } returns
            ValidatePinResult.Success(isValid = false)
        coEvery { authRepository.validatePinUserKey(pin = "1234") } returns
            ValidatePinResult.Success(isValid = true)
        val viewModel = createViewModel()

        viewModel.trySendAction(PinSettingsAction.GateInputChange("1234"))
        viewModel.trySendAction(PinSettingsAction.GateSubmitClick)
        assertTrue(viewModel.stateFlow.value.isUnlocked)

        persistedGateAttempts = 2
        viewModel.trySendAction(PinSettingsAction.OpenDuressSetupClick)
        viewModel.trySendAction(PinSettingsAction.AppBackgrounded)

        assertFalse(viewModel.stateFlow.value.isUnlocked)
        assertFalse(viewModel.stateFlow.value.isDuressSetupVisible)
        assertEquals("", viewModel.stateFlow.value.gateInput)
        assertEquals(2, persistedGateAttempts)
    }
}
