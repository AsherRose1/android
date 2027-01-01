package com.x8bit.bitwarden.data.autofill.customfield

import com.bitwarden.policies.PolicyType
import com.bitwarden.vault.CipherListView
import com.bitwarden.vault.CipherListViewType
import com.bitwarden.vault.CipherRepromptType
import com.bitwarden.vault.CipherView
import com.x8bit.bitwarden.data.autofill.provider.AutofillCipherProvider
import com.x8bit.bitwarden.data.platform.manager.PolicyManager
import com.x8bit.bitwarden.data.platform.manager.ciphermatching.CipherMatchingManager
import com.x8bit.bitwarden.data.platform.repository.SettingsRepository
import com.x8bit.bitwarden.data.vault.repository.VaultRepository
import com.x8bit.bitwarden.data.vault.manager.model.GetCipherResult
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject

/**
 * Production [CustomFieldVaultGateway] backed by [VaultRepository], [AutofillCipherProvider],
 * and [CipherMatchingManager].
 *
 * [ASSUMPTION-GATEWAY-1]: `vaultRepository.ciphersStateFlow` emits `DataState.Loaded` carrying a
 * `DecryptCipherListResult` (or `List<CipherListView>`), and `vaultRepository.getCipher(id)`
 * returns `GetCipherResult.Success(cipherView)`. See Section 0 `[V5]`.
 */
class CustomFieldVaultGatewayImpl @Inject constructor(
    private val autofillCipherProvider: AutofillCipherProvider,
    private val vaultRepository: VaultRepository,
    private val cipherMatchingManager: CipherMatchingManager,
    private val policyManager: PolicyManager,
    private val settingsRepository: SettingsRepository,
    private val customFieldResolver: CustomFieldResolver,
    private val identityFieldResolver: IdentityFieldResolver,
    private val cardExpiryFieldResolver: CardExpiryFieldResolver,
) : CustomFieldVaultGateway {

    override suspend fun isVaultLocked(): Boolean = autofillCipherProvider.isVaultLocked()

    override suspend fun awaitDecryptedVaultReady(): Boolean {
        if (autofillCipherProvider.isVaultLocked()) return false
        val loaded = withTimeoutOrNull(DECRYPT_WAIT_TIMEOUT_MS) {
            vaultRepository.decryptCipherListResultStateFlow.first { state ->
                state.data != null
            }
        }
        return loaded != null
    }

    override suspend fun loadUriMatchedLoginCustomFields(
        liveUri: String,
        maxItems: Int,
        timeoutMs: Long,
    ): List<VaultFillItemGroup> {
        if (autofillCipherProvider.isVaultLocked()) return emptyList()
        val allListViews = currentActiveCipherListViews() ?: return emptyList()
        val activeLoginListViews = allListViews.filter { listView ->
            listView.type is CipherListViewType.Login &&
                listView.deletedDate == null && listView.archivedDate == null &&
                listView.reprompt == CipherRepromptType.NONE
        }
        if (activeLoginListViews.isEmpty()) return emptyList()

        val matchedListViews = cipherMatchingManager
            .filterCiphersForMatches(
                cipherListViews = activeLoginListViews,
                matchUri = liveUri,
            )
            .take(maxItems)

        if (matchedListViews.isEmpty()) return emptyList()

        return withTimeoutOrNull(timeoutMs) {
            matchedListViews.mapNotNull { listView ->
                val id = listView.id ?: return@mapNotNull null
                val cipherView = fetchCipherView(id) ?: return@mapNotNull null
                val fields = customFieldResolver.resolveLoginCustomFields(cipherView)
                if (fields.isEmpty()) return@mapNotNull null
                VaultFillItemGroup(
                    cipherId = id,
                    itemName = cipherView.name,
                    itemSubtitle = cipherView.login?.username.orEmpty(),
                    isIdentity = false,
                    fields = fields,
                )
            }
        }.orEmpty()
    }

    override suspend fun loadOrderedIdentityFields(
        maxItems: Int,
        timeoutMs: Long,
    ): List<VaultFillItemGroup> {
        if (autofillCipherProvider.isVaultLocked()) return emptyList()
        val allListViews = currentActiveCipherListViews() ?: return emptyList()
        val eligibleIdentityIds = allListViews
            .filter { listView ->
                listView.type is CipherListViewType.Identity &&
                    listView.deletedDate == null && listView.archivedDate == null &&
                    listView.reprompt == CipherRepromptType.NONE &&
                    listView.id != null
            }
            .sortedWith(
                compareByDescending<CipherListView> { it.favorite }
                    .thenByDescending { it.revisionDate }
                    .thenBy { it.name.lowercase() },
            )
            .take(maxItems)
            .mapNotNull { it.id }

        if (eligibleIdentityIds.isEmpty()) return emptyList()

        return withTimeoutOrNull(timeoutMs) {
            val decrypted = eligibleIdentityIds.mapNotNull { id -> fetchCipherView(id) }
            identityFieldResolver
                .sortIdentityCiphers(decrypted)
                .mapNotNull { cipherView ->
                    val id = cipherView.id ?: return@mapNotNull null
                    val fields = identityFieldResolver.resolveAllIdentityFields(cipherView) +
                        customFieldResolver.resolveIdentityCustomFields(cipherView)
                    if (fields.isEmpty()) return@mapNotNull null
                    VaultFillItemGroup(
                        cipherId = id,
                        itemName = cipherView.name,
                        itemSubtitle = identityFieldResolver.buildItemSubtitle(cipherView),
                        isIdentity = true,
                        fields = fields,
                    )
                }
        }.orEmpty()
    }

    override suspend fun loadOrderedCardExpiryFields(
        format: CardExpiryFormat,
        maxItems: Int,
        timeoutMs: Long,
    ): List<VaultFillItemGroup> {
        if (autofillCipherProvider.isVaultLocked()) return emptyList()
        val allListViews = currentActiveCipherListViews() ?: return emptyList()
        val restrictingOrgIds = restrictingCardOrgIds()
        val eligibleCardIds = allListViews
            .filter { listView ->
                listView.type is CipherListViewType.Card &&
                    listView.deletedDate == null && listView.archivedDate == null &&
                    listView.reprompt == CipherRepromptType.NONE &&
                    listView.id != null &&
                    !listView.isExcludedByOrgCardRestrictions(restrictingOrgIds)
            }
            .sortedWith(
                compareByDescending<CipherListView> { it.favorite }
                    .thenByDescending { it.revisionDate }
                    .thenBy { it.name.lowercase() },
            )
            .take(maxItems)
            .mapNotNull { it.id }

        if (eligibleCardIds.isEmpty()) return emptyList()

        return withTimeoutOrNull(timeoutMs) {
            val decrypted = eligibleCardIds.mapNotNull { id -> fetchCipherView(id) }
            cardExpiryFieldResolver
                .sortCardCiphers(decrypted)
                .mapNotNull { cipherView ->
                    val id = cipherView.id ?: return@mapNotNull null
                    val field = cardExpiryFieldResolver.resolveCardExpiry(cipherView, format)
                        ?: return@mapNotNull null
                    VaultFillItemGroup(
                        cipherId = id,
                        itemName = cipherView.name,
                        itemSubtitle = "",
                        isIdentity = false,
                        fields = listOf(field),
                    )
                }
        }.orEmpty()
    }

    override suspend fun resolveFieldAtFillTime(
        key: FillFieldKey,
        liveUri: String,
    ): ResolvedFillField? {
        if (autofillCipherProvider.isVaultLocked()) return null
        val targetCipherId = when (key) {
            is FillFieldKey.LoginCustomField -> key.cipherId
            is FillFieldKey.IdentityField -> key.cipherId
            is FillFieldKey.IdentityCustomField -> key.cipherId
            is FillFieldKey.CardExpiry -> key.cipherId
        }
        if (settingsRepository.isCipherExcludedFromAutofill(cipherId = targetCipherId)) return null
        return when (key) {
            is FillFieldKey.LoginCustomField -> {
                // Re-verify that this Login cipher STILL matches liveUri at tap time.
                val allListViews = currentActiveCipherListViews() ?: return null
                val targetListView = allListViews.firstOrNull { listView ->
                    listView.id == key.cipherId &&
                        listView.type is CipherListViewType.Login &&
                        listView.deletedDate == null && listView.archivedDate == null &&
                        listView.reprompt == CipherRepromptType.NONE
                } ?: return null

                val stillMatches = cipherMatchingManager
                    .filterCiphersForMatches(
                        cipherListViews = listOf(targetListView),
                        matchUri = liveUri,
                    )
                    .isNotEmpty()
                if (!stillMatches) return null

                val cipherView = fetchCipherView(key.cipherId) ?: return null
                customFieldResolver.resolveSpecificField(cipherView, key)
            }

            is FillFieldKey.IdentityField -> {
                val cipherView = fetchCipherView(key.cipherId) ?: return null
                identityFieldResolver.resolveIdentityField(cipherView, key.kind)
            }

            is FillFieldKey.IdentityCustomField -> {
                val cipherView = fetchCipherView(key.cipherId) ?: return null
                customFieldResolver.resolveSpecificIdentityCustomField(cipherView, key)
            }

            is FillFieldKey.CardExpiry -> {
                val restrictingOrgIds = restrictingCardOrgIds()
                val cipherView = fetchCipherView(key.cipherId) ?: return null
                if (isExcludedByOrgCardRestrictions(cipherView.organizationId, restrictingOrgIds)) {
                    return null
                }
                cardExpiryFieldResolver.resolveCardExpiry(cipherView, key.format)
            }
        }
    }

    private fun restrictingCardOrgIds(): List<String> = policyManager
        .getActivePolicies(PolicyType.RESTRICTED_ITEM_TYPES)
        .map { it.organizationId }

    private fun CipherListView.isExcludedByOrgCardRestrictions(
        restrictingOrgIds: List<String>,
    ): Boolean = isExcludedByOrgCardRestrictions(organizationId, restrictingOrgIds)

    private fun isExcludedByOrgCardRestrictions(
        organizationId: String?,
        restrictingOrgIds: List<String>,
    ): Boolean {
        if (restrictingOrgIds.isEmpty()) return false
        return organizationId == null || organizationId in restrictingOrgIds
    }

    private fun currentActiveCipherListViews(): List<CipherListView>? {
        val successes = vaultRepository.decryptCipherListResultStateFlow.value.data?.successes
            ?: return null
        val excludedIds = settingsRepository.excludedAutofillCipherIds
        return if (excludedIds.isEmpty()) {
            successes
        } else {
            successes.filterNot { cipher -> cipher.id != null && cipher.id in excludedIds }
        }
    }

    private suspend fun fetchCipherView(cipherId: String): CipherView? =
        when (val result = vaultRepository.getCipher(cipherId)) {
            is GetCipherResult.Success -> result.cipherView
            else -> null
        }

    private companion object {
        private const val DECRYPT_WAIT_TIMEOUT_MS = 3_000L
    }
}
