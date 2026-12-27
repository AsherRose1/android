package com.x8bit.bitwarden.data.autofill.totp

import java.time.Instant

/**
 * Lightweight item summary for multi-match post-unlock selection (contains NO secrets or digits).
 */
data class TotpCipherChoice(
    val cipherId: String,
    val name: String,
    val subtitle: String,
)

interface TotpVaultGateway {
    suspend fun isVaultLocked(): Boolean

    /**
     * Waits for vault cipher-list decryption to settle, preventing `IllegalArgumentException`
     * inside `VaultRepository.generateTotp`.
     * Returns `true` if decrypted ciphers are ready, `false` on timeout/locked/error.
     */
    suspend fun awaitDecryptedVaultReady(): Boolean

    /**
     * Returns all active, non-reprompt Login items with TOTP enabled whose URIs match [liveUri].
     */
    suspend fun findMatchingTotpCiphers(liveUri: String): List<TotpCipherChoice>

    /**
     * Generates the live TOTP code for [cipherId] at [now] via `VaultRepository.generateTotp`.
     */
    suspend fun generateTotpCode(cipherId: String, now: Instant): String?
}
