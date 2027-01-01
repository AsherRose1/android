package com.x8bit.bitwarden.data.autofill.customfield

import android.os.Build
import android.service.autofill.Dataset
import android.service.autofill.Field
import android.view.autofill.AutofillId
import android.view.autofill.AutofillValue
import javax.inject.Inject

/**
 * Outcome of handling a tapped custom-field or identity-field autofill dataset.
 */
sealed class CustomFieldFillOutcome {
    /** Ready to return via `AutofillManager.EXTRA_AUTHENTICATION_RESULT`. */
    data class FillReady(
        val autofillId: AutofillId,
        val value: String,
        val extraValues: List<Pair<AutofillId, String>> = emptyList(),
    ) : CustomFieldFillOutcome()

    /** Vault is locked: launch `MainActivity` unlock flow and retry on `RESULT_OK`. */
    data class NeedsUnlock(
        val token: String,
    ) : CustomFieldFillOutcome()

    /** Manual picker mode ready with URI-matched Login custom fields and ordered Identity items. */
    data class ShowPicker(
        val token: String,
        val loginGroups: List<VaultFillItemGroup>,
        val identityGroups: List<VaultFillItemGroup>,
    ) : CustomFieldFillOutcome()

    /** Invalid/expired token, URI mismatch, missing cipher, or decryption failure. Fail closed. */
    data object Rejected : CustomFieldFillOutcome()
}

/**
 * Fill-time coordinator for both auto-offered fields and the manual picker sheet.
 *
 * Security invariants:
 * - Compares the `EXTRA_ASSIST_STRUCTURE` snapshot URI (from the original `onFillRequest()`,
 *   NOT a freshly captured post-tap structure — S5) against
 *   [PendingCustomFieldFillRequest.expectedUri] on every entry and again on every manual tap,
 *   and re-verifies vault item eligibility/URI match before resolving values.
 * - Never logs resolved field values or secrets.
 * - Consumes single-use nonce on completion, rejection, or cancellation.
 * - Never touches clipboard.
 */
class CustomFieldFillHandler @Inject constructor(
    private val pendingFillStore: CustomFieldPendingFillStore,
    private val vaultGateway: CustomFieldVaultGateway,
) {

    /**
     * Initial resolution when [CustomFieldPickerActivity] starts (or resumes after vault unlock).
     */
    suspend fun resolveInitial(
        token: String?,
        liveUri: String?,
        isBrowserPackageFallback: Boolean = false,
    ): CustomFieldFillOutcome {
        if (token.isNullOrBlank() || liveUri.isNullOrBlank()) {
            return CustomFieldFillOutcome.Rejected
        }
        val pending = pendingFillStore.peek(token) ?: return CustomFieldFillOutcome.Rejected

        if (!pending.expectedUri.equals(liveUri, ignoreCase = true)) {
            pendingFillStore.consume(token)
            return CustomFieldFillOutcome.Rejected
        }

        if (vaultGateway.isVaultLocked()) {
            return CustomFieldFillOutcome.NeedsUnlock(token = token)
        }

        if (!vaultGateway.awaitDecryptedVaultReady()) {
            pendingFillStore.consume(token)
            return CustomFieldFillOutcome.Rejected
        }

        return when (pending.mode) {
            PendingFieldFillMode.AUTO_MATCHED_FIELD -> {
                val key = pending.preselectedKey ?: run {
                    pendingFillStore.consume(token)
                    return CustomFieldFillOutcome.Rejected
                }
                if (key is FillFieldKey.LoginCustomField && isBrowserPackageFallback) {
                    pendingFillStore.consume(token)
                    return CustomFieldFillOutcome.Rejected
                }
                // Consume atomically before suspending on decryption so concurrent
                // re-entry cannot resolve the same single-use nonce twice.
                val consumed = pendingFillStore.consume(token)
                    ?: return CustomFieldFillOutcome.Rejected
                val resolved = vaultGateway.resolveFieldAtFillTime(key = key, liveUri = liveUri)
                // Defense in depth: only resolve secondary bindings when they belong to the same
                // Identity item and IdentityFillClass as the tapped primary offer (never USERNAME,
                // Login, Card, or cross-item fields).
                val primaryIdentityKey = key as? FillFieldKey.IdentityField
                val primaryClass = primaryIdentityKey?.let { IdentityFillClass.forKind(it.kind) }
                val extras = if (primaryIdentityKey != null && primaryClass != null) {
                    val seenKinds = mutableSetOf(primaryIdentityKey.kind)
                    consumed.bindings
                        .filter { it.autofillId != consumed.autofillId }
                        .mapNotNull { binding ->
                            val bindingKey = binding.key as? FillFieldKey.IdentityField
                                ?: return@mapNotNull null
                            if (bindingKey.cipherId != primaryIdentityKey.cipherId) {
                                return@mapNotNull null
                            }
                            if (bindingKey.kind !in primaryClass.kinds) return@mapNotNull null
                            if (!seenKinds.add(bindingKey.kind)) return@mapNotNull null
                            vaultGateway.resolveFieldAtFillTime(key = bindingKey, liveUri = liveUri)
                                ?.takeIf { it.value.isNotBlank() }
                                ?.let { binding.autofillId to it.value }
                        }
                } else {
                    emptyList()
                }
                if (resolved == null || resolved.value.isBlank()) {
                    CustomFieldFillOutcome.Rejected
                } else {
                    CustomFieldFillOutcome.FillReady(
                        autofillId = consumed.autofillId,
                        value = resolved.value,
                        extraValues = extras,
                    )
                }
            }

            PendingFieldFillMode.MANUAL_PICKER -> {
                val loginGroups = if (isBrowserPackageFallback) {
                    emptyList()
                } else {
                    vaultGateway.loadUriMatchedLoginCustomFields(
                        liveUri = liveUri,
                        maxItems = MANUAL_PICKER_MAX_LOGIN_ITEMS,
                        timeoutMs = MANUAL_PICKER_DECRYPT_TIMEOUT_MS,
                    )
                }
                val identityGroups = vaultGateway.loadOrderedIdentityFields(
                    maxItems = MANUAL_PICKER_MAX_IDENTITY_ITEMS,
                    timeoutMs = MANUAL_PICKER_DECRYPT_TIMEOUT_MS,
                )
                CustomFieldFillOutcome.ShowPicker(
                    token = token,
                    loginGroups = loginGroups,
                    identityGroups = identityGroups,
                )
            }
        }
    }

    /**
     * Resolves a user-selected field from the manual picker sheet at tap time, re-verifying the
     * nonce and [liveUri] before returning [CustomFieldFillOutcome.FillReady].
     */
    suspend fun resolveManualSelection(
        token: String?,
        liveUri: String?,
        selectedKey: FillFieldKey,
        isBrowserPackageFallback: Boolean = false,
    ): CustomFieldFillOutcome {
        if (token.isNullOrBlank() || liveUri.isNullOrBlank()) {
            return CustomFieldFillOutcome.Rejected
        }
        val pending = pendingFillStore.peek(token) ?: return CustomFieldFillOutcome.Rejected

        if (!pending.expectedUri.equals(liveUri, ignoreCase = true)) {
            pendingFillStore.consume(token)
            return CustomFieldFillOutcome.Rejected
        }

        if (selectedKey is FillFieldKey.LoginCustomField && isBrowserPackageFallback) {
            pendingFillStore.consume(token)
            return CustomFieldFillOutcome.Rejected
        }

        if (vaultGateway.isVaultLocked() || !vaultGateway.awaitDecryptedVaultReady()) {
            pendingFillStore.consume(token)
            return CustomFieldFillOutcome.Rejected
        }

        // Consume atomically before suspending on decryption so rapid double-taps
        // cannot resolve the same single-use nonce twice.
        val consumed = pendingFillStore.consume(token) ?: return CustomFieldFillOutcome.Rejected
        val resolved = vaultGateway.resolveFieldAtFillTime(key = selectedKey, liveUri = liveUri)

        if (resolved == null || resolved.value.isBlank()) {
            return CustomFieldFillOutcome.Rejected
        }
        return CustomFieldFillOutcome.FillReady(
            autofillId = consumed.autofillId,
            value = resolved.value,
        )
    }

    /**
     * Invalidates [token] when the user cancels the picker or unlock flow.
     */
    fun cancel(token: String?) {
        if (!token.isNullOrBlank()) {
            pendingFillStore.consume(token)
        }
    }

    /**
     * Wraps resolved field values into an Android [Dataset] targeting [outcome.autofillId]
     * (plus any validated class-scoped [outcome.extraValues]).
     */
    @Suppress("DEPRECATION")
    fun buildResultDataset(outcome: CustomFieldFillOutcome.FillReady): Dataset {
        val all = (listOf(outcome.autofillId to outcome.value) + outcome.extraValues)
            .distinctBy { it.first }
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val builder = Dataset.Builder()
            all.forEach { (id, v) ->
                builder.setField(
                    id,
                    Field.Builder().setValue(AutofillValue.forText(v)).build(),
                )
            }
            builder.build()
        } else {
            val builder = Dataset.Builder()
            all.forEach { (id, v) -> builder.setValue(id, AutofillValue.forText(v)) }
            builder.build()
        }
    }

    private companion object {
        private const val MANUAL_PICKER_MAX_LOGIN_ITEMS = 25
        private const val MANUAL_PICKER_MAX_IDENTITY_ITEMS = 15
        private const val MANUAL_PICKER_DECRYPT_TIMEOUT_MS = 2_000L
    }
}
