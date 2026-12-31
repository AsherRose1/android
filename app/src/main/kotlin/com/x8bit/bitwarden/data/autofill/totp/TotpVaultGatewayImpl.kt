package com.x8bit.bitwarden.data.autofill.totp

import com.x8bit.bitwarden.data.autofill.provider.AutofillCipherProvider
import com.x8bit.bitwarden.data.platform.repository.SettingsRepository
import com.x8bit.bitwarden.data.vault.repository.VaultRepository
import com.x8bit.bitwarden.data.vault.repository.model.GenerateTotpResult
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Instant
import javax.inject.Inject

/**
 * Production [TotpVaultGateway] backed by upstream's [AutofillCipherProvider] and
 * [VaultRepository].
 *
 * Awaits `decryptCipherListResultStateFlow` (the exact flow read by
 * `VaultRepositoryImpl.generateTotp`) before invoking `generateTotp(cipherId, time)` so cold
 * trampoline launches never hit `IllegalArgumentException`.
 */
class TotpVaultGatewayImpl @Inject constructor(
    private val autofillCipherProvider: AutofillCipherProvider,
    private val vaultRepository: VaultRepository,
    private val settingsRepository: SettingsRepository,
) : TotpVaultGateway {

    override suspend fun isVaultLocked(): Boolean = autofillCipherProvider.isVaultLocked()

    override suspend fun awaitDecryptedVaultReady(): Boolean {
        if (autofillCipherProvider.isVaultLocked()) return false
        val ready = withTimeoutOrNull(DECRYPT_WAIT_TIMEOUT_MS) {
            vaultRepository.decryptCipherListResultStateFlow.first { state ->
                state.data != null
            }
        }
        return ready != null
    }

    override suspend fun findMatchingTotpCiphers(liveUri: String): List<TotpCipherChoice> {
        return autofillCipherProvider
            .getLoginAutofillCiphers(uri = liveUri)
            .mapNotNull { login ->
                val id = login.cipherId?.toString() ?: return@mapNotNull null
                if (!login.isTotpEnabled) return@mapNotNull null
                TotpCipherChoice(
                    cipherId = id,
                    name = login.name,
                    subtitle = login.subtitle,
                )
            }
    }

    override suspend fun generateTotpCode(cipherId: String, now: Instant): String? {
        if (settingsRepository.isCipherExcludedFromAutofill(cipherId = cipherId)) return null
        return when (val result = vaultRepository.generateTotp(cipherId = cipherId, time = now)) {
            is GenerateTotpResult.Success -> result.code
            is GenerateTotpResult.Error -> null
        }
    }

    private companion object {
        private const val DECRYPT_WAIT_TIMEOUT_MS = 3_000L
    }
}
