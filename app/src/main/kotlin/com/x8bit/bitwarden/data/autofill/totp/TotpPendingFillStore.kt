package com.x8bit.bitwarden.data.autofill.totp

import android.view.autofill.AutofillId
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * In-process metadata for an authentication-gated TOTP fill request.
 * No TOTP secrets or codes are ever stored here.
 */
data class PendingTotpFillRequest(
    val cipherId: String?,
    val autofillId: AutofillId,
    val expectedUri: String,
    val createdAt: Instant,
)

/**
 * Thread-safe, bounded, TTL-expiring nonce store shared inside the single app process
 * (no `android:process` isolation) between `BitwardenAutofillService` and
 * `TotpAutofillTrampolineActivity`.
 */
@Singleton
class TotpPendingFillStore @Inject constructor(
    private val clock: Clock,
) {
    private val lock = Any()
    private val entries = LinkedHashMap<String, PendingTotpFillRequest>()

    fun put(
        cipherId: String?,
        autofillId: AutofillId,
        expectedUri: String,
    ): String {
        val now = clock.instant()
        val token = UUID.randomUUID().toString()
        synchronized(lock) {
            pruneExpiredLocked(now)
            while (entries.size >= MAX_ENTRIES) {
                entries.keys.firstOrNull()?.let { entries.remove(it) } ?: break
            }
            entries[token] = PendingTotpFillRequest(
                cipherId = cipherId,
                autofillId = autofillId,
                expectedUri = expectedUri,
                createdAt = now,
            )
        }
        return token
    }

    fun peek(token: String): PendingTotpFillRequest? {
        val now = clock.instant()
        synchronized(lock) {
            pruneExpiredLocked(now)
            return entries[token]
        }
    }

    fun consume(token: String): PendingTotpFillRequest? {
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
