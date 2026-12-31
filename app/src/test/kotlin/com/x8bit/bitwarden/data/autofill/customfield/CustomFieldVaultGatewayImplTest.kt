package com.x8bit.bitwarden.data.autofill.customfield

import com.x8bit.bitwarden.data.autofill.provider.AutofillCipherProvider
import com.x8bit.bitwarden.data.platform.manager.PolicyManager
import com.x8bit.bitwarden.data.platform.manager.ciphermatching.CipherMatchingManager
import com.x8bit.bitwarden.data.platform.repository.SettingsRepository
import com.x8bit.bitwarden.data.vault.repository.VaultRepository
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class CustomFieldVaultGatewayImplTest {

    private val autofillCipherProvider: AutofillCipherProvider = mockk {
        coEvery { isVaultLocked() } returns false
    }
    private val vaultRepository: VaultRepository = mockk()
    private val cipherMatchingManager: CipherMatchingManager = mockk()
    private val policyManager: PolicyManager = mockk()
    private val settingsRepository: SettingsRepository = mockk()
    private val customFieldResolver: CustomFieldResolver = mockk()
    private val identityFieldResolver: IdentityFieldResolver = mockk()
    private val cardExpiryFieldResolver: CardExpiryFieldResolver = mockk()

    private val gateway = CustomFieldVaultGatewayImpl(
        autofillCipherProvider = autofillCipherProvider,
        vaultRepository = vaultRepository,
        cipherMatchingManager = cipherMatchingManager,
        policyManager = policyManager,
        settingsRepository = settingsRepository,
        customFieldResolver = customFieldResolver,
        identityFieldResolver = identityFieldResolver,
        cardExpiryFieldResolver = cardExpiryFieldResolver,
    )

    @Test
    fun `resolveFieldAtFillTime should return null for an excluded cipher`() = runTest {
        every {
            settingsRepository.isCipherExcludedFromAutofill(cipherId = "cipher-excluded")
        } returns true

        val keys = listOf(
            FillFieldKey.LoginCustomField(
                cipherId = "cipher-excluded",
                fieldIndex = 0,
                fieldName = "Account ID",
            ),
            FillFieldKey.IdentityField(
                cipherId = "cipher-excluded",
                kind = IdentityFieldKind.EMAIL,
            ),
            FillFieldKey.IdentityCustomField(
                cipherId = "cipher-excluded",
                fieldIndex = 0,
                fieldName = "Membership",
            ),
            FillFieldKey.CardExpiry(
                cipherId = "cipher-excluded",
                format = CardExpiryFormat.COMBINED_MM_YY,
            ),
        )

        keys.forEach { key ->
            assertNull(
                gateway.resolveFieldAtFillTime(
                    key = key,
                    liveUri = "https://example.com",
                ),
            )
        }

        coVerify(exactly = 0) {
            vaultRepository.getCipher(cipherId = any())
        }
    }
}
