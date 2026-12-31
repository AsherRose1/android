package com.x8bit.bitwarden.data.autofill.totp

import com.x8bit.bitwarden.data.autofill.provider.AutofillCipherProvider
import com.x8bit.bitwarden.data.platform.repository.SettingsRepository
import com.x8bit.bitwarden.data.vault.repository.VaultRepository
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.time.Instant

class TotpVaultGatewayImplTest {

    private val autofillCipherProvider: AutofillCipherProvider = mockk()
    private val vaultRepository: VaultRepository = mockk()
    private val settingsRepository: SettingsRepository = mockk()

    private val gateway = TotpVaultGatewayImpl(
        autofillCipherProvider = autofillCipherProvider,
        vaultRepository = vaultRepository,
        settingsRepository = settingsRepository,
    )

    @Test
    fun `generateTotpCode should return null for an excluded cipher`() = runTest {
        every {
            settingsRepository.isCipherExcludedFromAutofill(cipherId = "cipher-excluded")
        } returns true

        val result = gateway.generateTotpCode(
            cipherId = "cipher-excluded",
            now = Instant.EPOCH,
        )

        assertNull(result)
        coVerify(exactly = 0) {
            vaultRepository.generateTotp(cipherId = any(), time = any())
        }
    }
}
