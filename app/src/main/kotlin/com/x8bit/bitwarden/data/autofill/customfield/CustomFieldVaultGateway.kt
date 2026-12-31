package com.x8bit.bitwarden.data.autofill.customfield

/**
 * Abstraction over Bitwarden's [com.x8bit.bitwarden.data.vault.repository.VaultRepository] and
 * URI matcher so [CustomFieldFillHandler] and [CustomFieldFillResponseBuilder] are fully
 * unit-testable with JUnit 5 + MockK.
 */
interface CustomFieldVaultGateway {
    suspend fun isVaultLocked(): Boolean

    /**
     * Waits for vault cipher-list decryption to complete on cold trampoline wakeups.
     * Returns `true` when decrypted data is ready, `false` on locked/timeout.
     */
    suspend fun awaitDecryptedVaultReady(): Boolean

    /**
     * Returns URI-matched active Login items (reprompt == NONE) that have at least one fillable
     * `Text` or `Linked` custom field, bounded by [maxItems] and [timeoutMs].
     */
    suspend fun loadUriMatchedLoginCustomFields(
        liveUri: String,
        maxItems: Int = DEFAULT_MAX_LOGIN_ITEMS,
        timeoutMs: Long = DEFAULT_LOGIN_DECRYPT_TIMEOUT_MS,
    ): List<VaultFillItemGroup>

    /**
     * Returns deterministically ordered active Identity items (favorite desc → revisionDate desc →
     * name asc, reprompt == NONE) with their non-sensitive Identity fields, bounded by [maxItems]
     * and [timeoutMs].
     */
    suspend fun loadOrderedIdentityFields(
        maxItems: Int = DEFAULT_MAX_IDENTITY_ITEMS,
        timeoutMs: Long = DEFAULT_IDENTITY_DECRYPT_TIMEOUT_MS,
    ): List<VaultFillItemGroup>

    /**
     * Returns deterministically ordered active Card items (favorite desc -> revisionDate desc ->
     * name asc, reprompt == NONE) with ONLY their expiry rendered in [format], bounded by
     * [maxItems] and [timeoutMs]. Card number/code are never loaded into fill fields.
     */
    suspend fun loadOrderedCardExpiryFields(
        format: CardExpiryFormat,
        maxItems: Int = DEFAULT_MAX_CARD_ITEMS,
        timeoutMs: Long = DEFAULT_CARD_DECRYPT_TIMEOUT_MS,
    ): List<VaultFillItemGroup>

    /**
     * Resolves one specific [key] at fill time. When [key] is a [FillFieldKey.LoginCustomField],
     * re-verifies that the cipher STILL matches [liveUri] before returning the resolved value.
     */
    suspend fun resolveFieldAtFillTime(
        key: FillFieldKey,
        liveUri: String,
    ): ResolvedFillField?

    companion object {
        const val DEFAULT_MAX_LOGIN_ITEMS = 8
        const val DEFAULT_MAX_IDENTITY_ITEMS = 5
        const val DEFAULT_MAX_CARD_ITEMS = 5
        // B11: match upstream AutofillCipherProviderImpl GET_CIPHERS_TIMEOUT_MS (2s).
        const val DEFAULT_CARD_DECRYPT_TIMEOUT_MS = 2_000L
        const val DEFAULT_LOGIN_DECRYPT_TIMEOUT_MS = 2_000L
        const val DEFAULT_IDENTITY_DECRYPT_TIMEOUT_MS = 2_000L
    }
}
