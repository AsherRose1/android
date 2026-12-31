package com.x8bit.bitwarden.data.autofill.customfield

import android.view.autofill.AutofillId
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Execution mode for a pending custom/identity autofill request.
 */
enum class PendingFieldFillMode {
    /** User tapped an auto-offered dataset: fill [preselectedKey] immediately without showing UI. */
    AUTO_MATCHED_FIELD,

    /** User tapped a manual-picker dataset: open [CustomFieldPickerActivity] sheet. */
    MANUAL_PICKER,
}

/**
 * Immutable in-process metadata for an authentication-gated custom/identity fill request.
 *
 * Security invariant: stores ONLY opaque identifiers ([preselectedKey], [autofillId], [expectedUri])
 * — NEVER field values or passwords.
 */
data class PendingCustomFieldFillRequest(
    val mode: PendingFieldFillMode,
    val preselectedKey: FillFieldKey?,
    val autofillId: AutofillId,
    val expectedUri: String,
    val createdAt: Instant,
    val bindings: List<FieldFillBinding> = emptyList(),
)

/**
 * Thread-safe, bounded, TTL-expiring nonce store mapping random UUID tokens to
 * [PendingCustomFieldFillRequest] entries inside the app process.
 */
@Singleton
class CustomFieldPendingFillStore @Inject constructor(
    private val clock: Clock,
) {
    private val lock = Any()
    private val entries = LinkedHashMap<String, PendingCustomFieldFillRequest>()

    fun put(
        mode: PendingFieldFillMode,
        preselectedKey: FillFieldKey?,
        autofillId: AutofillId,
        expectedUri: String,
        bindings: List<FieldFillBinding> = emptyList(),
    ): String {
        val now = clock.instant()
        val token = UUID.randomUUID().toString()
        synchronized(lock) {
            pruneExpiredLocked(now)
            while (entries.size >= MAX_ENTRIES) {
                entries.keys.firstOrNull()?.let { entries.remove(it) } ?: break
            }
            entries[token] = PendingCustomFieldFillRequest(
                mode = mode,
                preselectedKey = preselectedKey,
                autofillId = autofillId,
                expectedUri = expectedUri,
                createdAt = now,
                bindings = bindings,
            )
        }
        return token
    }

    fun peek(token: String): PendingCustomFieldFillRequest? {
        val now = clock.instant()
        synchronized(lock) {
            pruneExpiredLocked(now)
            return entries[token]
        }
    }

    fun consume(token: String): PendingCustomFieldFillRequest? {
        val now = clock.instant()
        synchronized(lock) {
            pruneExpiredLocked(now)
            return entries.remove(token)
        }
    }

    private fun pruneExpiredLocked(now: Instant) {
        val cutoff = now.minus(ENTRY_TTL)
        val iterator = entries.entries.iterator()
        while (iterator.hasNext()) {
            if (iterator.next().value.createdAt.isBefore(cutoff)) {
                iterator.remove()
            }
        }
    }

    private companion object {
        private const val MAX_ENTRIES = 64
        // S5: tightened from 5 min to 2 min (still enough for physical-keypad unlock).
        private val ENTRY_TTL: Duration = Duration.ofMinutes(2)
    }
}
