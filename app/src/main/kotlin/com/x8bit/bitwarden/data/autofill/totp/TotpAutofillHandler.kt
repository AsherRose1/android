package com.x8bit.bitwarden.data.autofill.totp

import android.os.Build
import android.service.autofill.Dataset
import android.service.autofill.Field
import android.view.autofill.AutofillId
import android.view.autofill.AutofillValue
import java.time.Clock
import javax.inject.Inject

sealed class TotpFillOutcome {
    data class FillReady(
        val autofillId: AutofillId,
        val totpCode: String,
    ) : TotpFillOutcome()

    data class NeedsUnlock(val token: String) : TotpFillOutcome()

    data class NeedsCipherSelection(
        val token: String,
        val choices: List<TotpCipherChoice>,
    ) : TotpFillOutcome()

    data object Rejected : TotpFillOutcome()
}

/**
 * Pure fill-time TOTP resolution coordinator.
 *
 * Security invariants:
 * - Never logs TOTP codes, secrets, or item values.
 * - Compares the `EXTRA_ASSIST_STRUCTURE` snapshot URI (from the original `onFillRequest()`,
 *   NOT a freshly captured post-tap structure — S5) against
 *   [PendingTotpFillRequest.expectedUri], and re-verifies the vault cipher still matches
 *   [liveUri] before generating a code.
 * - Generates TOTP at [Clock.instant] at the exact moment of fill (or user choice).
 * - Never touches clipboard.
 */
class TotpAutofillHandler @Inject constructor(
    private val pendingFillStore: TotpPendingFillStore,
    private val vaultGateway: TotpVaultGateway,
    private val clock: Clock,
) {

    suspend fun resolveAtFillTime(
        token: String?,
        liveUri: String?,
        explicitCipherId: String? = null,
    ): TotpFillOutcome {
        if (token.isNullOrBlank() || liveUri.isNullOrBlank()) {
            return TotpFillOutcome.Rejected
        }
        val pending = pendingFillStore.peek(token) ?: return TotpFillOutcome.Rejected

        // Compare snapshot AssistStructure URI against the URI that originated this nonce (S5).
        if (!pending.expectedUri.equals(liveUri, ignoreCase = true)) {
            pendingFillStore.consume(token)
            return TotpFillOutcome.Rejected
        }

        if (vaultGateway.isVaultLocked()) {
            return TotpFillOutcome.NeedsUnlock(token = token)
        }

        if (!vaultGateway.awaitDecryptedVaultReady()) {
            pendingFillStore.consume(token)
            return TotpFillOutcome.Rejected
        }

        val matchedCiphers = vaultGateway.findMatchingTotpCiphers(liveUri)
        if (matchedCiphers.isEmpty()) {
            pendingFillStore.consume(token)
            return TotpFillOutcome.Rejected
        }

        val requestedCipherId = explicitCipherId ?: pending.cipherId
        val targetCipherId = if (requestedCipherId != null) {
            // Re-verify the requested cipher is STILL a valid TOTP match for liveUri.
            val stillValid = matchedCiphers.any { it.cipherId == requestedCipherId }
            if (!stillValid) {
                pendingFillStore.consume(token)
                return TotpFillOutcome.Rejected
            }
            requestedCipherId
        } else {
            // S9: post-unlock from locked-vault Tier 1 prompt always names the item before
            // filling (even when there is only 1 match).
            return TotpFillOutcome.NeedsCipherSelection(
                token = token,
                choices = matchedCiphers,
            )
        }

        // Consume atomically before suspending on TOTP generation so concurrent
        // double-taps cannot resolve the same single-use nonce twice.
        val consumed = pendingFillStore.consume(token) ?: return TotpFillOutcome.Rejected
        val freshCode = vaultGateway.generateTotpCode(
            cipherId = targetCipherId,
            now = clock.instant(),
        )

        if (freshCode.isNullOrBlank()) {
            return TotpFillOutcome.Rejected
        }
        return TotpFillOutcome.FillReady(
            autofillId = consumed.autofillId,
            totpCode = freshCode,
        )
    }

    @Suppress("DEPRECATION")
    fun buildResultDataset(outcome: TotpFillOutcome.FillReady): Dataset {
        val value = AutofillValue.forText(outcome.totpCode)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Dataset.Builder()
                .setField(
                    outcome.autofillId,
                    Field.Builder().setValue(value).build(),
                )
                .build()
        } else {
            Dataset.Builder()
                .setValue(outcome.autofillId, value)
                .build()
        }
    }
}
