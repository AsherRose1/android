package com.x8bit.bitwarden.data.autofill.totp

import android.view.autofill.AutofillId
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

class TotpAutofillHandlerTest {

    private val autofillId: AutofillId = mockk()
    private val vaultGateway: TotpVaultGateway = mockk()

    private fun mutableClock(initial: Instant): Pair<Clock, (Instant) -> Unit> {
        var now = initial
        val clock = object : Clock() {
            override fun getZone(): ZoneId = ZoneOffset.UTC
            override fun withZone(zone: ZoneId): Clock = this
            override fun instant(): Instant = now
        }
        return clock to { next -> now = next }
    }

    @Test
    fun `generates TOTP at tap time and reflects 30s clock rollover`() = runTest {
        val (clock, setNow) = mutableClock(Instant.parse("2026-12-27T12:00:05Z"))
        val store = TotpPendingFillStore(clock)
        val handler = TotpAutofillHandler(store, vaultGateway, clock)

        coEvery { vaultGateway.isVaultLocked() } returns false
        coEvery { vaultGateway.awaitDecryptedVaultReady() } returns true
        coEvery { vaultGateway.findMatchingTotpCiphers("https://example.com") } returns listOf(
            TotpCipherChoice("cipher-1", "Example", "alice@example.com"),
        )
        coEvery { vaultGateway.generateTotpCode("cipher-1", any()) } answers {
            val instant = secondArg<Instant>()
            if (instant.epochSecond < Instant.parse("2026-12-27T12:00:30Z").epochSecond) {
                "111111"
            } else {
                "222222"
            }
        }

        val token1 = store.put("cipher-1", autofillId, "https://example.com")
        val first = handler.resolveAtFillTime(token1, "https://example.com")
        assertEquals(TotpFillOutcome.FillReady(autofillId, "111111"), first)

        // Token created at t=05s, tapped 31s later -> fresh rolled-over code 222222.
        val token2 = store.put("cipher-1", autofillId, "https://example.com")
        setNow(Instant.parse("2026-12-27T12:00:36Z"))
        val second = handler.resolveAtFillTime(token2, "https://example.com")
        assertEquals(TotpFillOutcome.FillReady(autofillId, "222222"), second)
        assertNotEquals(
            (first as TotpFillOutcome.FillReady).totpCode,
            (second as TotpFillOutcome.FillReady).totpCode,
        )
    }

    @Test
    fun `returns NeedsUnlock when locked without generating TOTP or consuming token`() = runTest {
        val clock = Clock.fixed(Instant.parse("2026-12-27T12:00:00Z"), ZoneOffset.UTC)
        val store = TotpPendingFillStore(clock)
        val handler = TotpAutofillHandler(store, vaultGateway, clock)

        coEvery { vaultGateway.isVaultLocked() } returns true
        val token = store.put(cipherId = null, autofillId = autofillId, expectedUri = "https://example.com")

        val outcome = handler.resolveAtFillTime(token, "https://example.com")

        assertEquals(TotpFillOutcome.NeedsUnlock(token), outcome)
        assertNotEquals(null, store.peek(token))
        coVerify(exactly = 0) { vaultGateway.generateTotpCode(any(), any()) }
    }

    @Test
    fun `returns NeedsCipherSelection when post-unlock matches multiple TOTP items`() = runTest {
        val clock = Clock.fixed(Instant.parse("2026-12-27T12:00:00Z"), ZoneOffset.UTC)
        val store = TotpPendingFillStore(clock)
        val handler = TotpAutofillHandler(store, vaultGateway, clock)

        val choices = listOf(
            TotpCipherChoice("c1", "GitHub Personal", "me@home"),
            TotpCipherChoice("c2", "GitHub Work", "me@work"),
        )
        coEvery { vaultGateway.isVaultLocked() } returns false
        coEvery { vaultGateway.awaitDecryptedVaultReady() } returns true
        coEvery { vaultGateway.findMatchingTotpCiphers("https://github.com") } returns choices
        coEvery { vaultGateway.generateTotpCode("c2", any()) } returns "987654"

        val token = store.put(cipherId = null, autofillId = autofillId, expectedUri = "https://github.com")

        val first = handler.resolveAtFillTime(token, "https://github.com")
        assertEquals(TotpFillOutcome.NeedsCipherSelection(token, choices), first)
        coVerify(exactly = 0) { vaultGateway.generateTotpCode(any(), any()) }

        val second = handler.resolveAtFillTime(token, "https://github.com", explicitCipherId = "c2")
        assertEquals(TotpFillOutcome.FillReady(autofillId, "987654"), second)
        assertEquals(null, store.peek(token))
    }

    @Test
    fun `rejects and consumes token on live AssistStructure URI mismatch`() = runTest {
        val clock = Clock.fixed(Instant.parse("2026-12-27T12:00:00Z"), ZoneOffset.UTC)
        val store = TotpPendingFillStore(clock)
        val handler = TotpAutofillHandler(store, vaultGateway, clock)

        val token = store.put("cipher-1", autofillId, "https://legit.example.com")
        val outcome = handler.resolveAtFillTime(token, "https://phishing.example.com")

        assertEquals(TotpFillOutcome.Rejected, outcome)
        assertEquals(null, store.peek(token))
        coVerify(exactly = 0) { vaultGateway.generateTotpCode(any(), any()) }
    }

    @Test
    fun `rejects and consumes token when requested cipher no longer matches live URI`() = runTest {
        val clock = Clock.fixed(Instant.parse("2026-12-27T12:00:00Z"), ZoneOffset.UTC)
        val store = TotpPendingFillStore(clock)
        val handler = TotpAutofillHandler(store, vaultGateway, clock)

        coEvery { vaultGateway.isVaultLocked() } returns false
        coEvery { vaultGateway.awaitDecryptedVaultReady() } returns true
        coEvery { vaultGateway.findMatchingTotpCiphers("https://example.com") } returns listOf(
            TotpCipherChoice("other-cipher", "Other", "other@example.com"),
        )

        val token = store.put("cipher-1", autofillId, "https://example.com")
        val outcome = handler.resolveAtFillTime(token, "https://example.com")

        assertEquals(TotpFillOutcome.Rejected, outcome)
        assertEquals(null, store.peek(token))
        coVerify(exactly = 0) { vaultGateway.generateTotpCode(any(), any()) }
    }

    @Test
    fun `returns NeedsCipherSelection even for single match after unlock so user sees item name (S9)`() = runTest {
        val clock = Clock.fixed(Instant.parse("2026-12-27T12:00:00Z"), ZoneOffset.UTC)
        val store = TotpPendingFillStore(clock)
        val handler = TotpAutofillHandler(store, vaultGateway, clock)

        val choices = listOf(TotpCipherChoice("c1", "GitHub Personal", "me@home"))
        coEvery { vaultGateway.isVaultLocked() } returns false
        coEvery { vaultGateway.awaitDecryptedVaultReady() } returns true
        coEvery { vaultGateway.findMatchingTotpCiphers("https://github.com") } returns choices
        coEvery { vaultGateway.generateTotpCode("c1", any()) } returns "123456"

        val token = store.put(cipherId = null, autofillId = autofillId, expectedUri = "https://github.com")
        val first = handler.resolveAtFillTime(token, "https://github.com")
        assertEquals(TotpFillOutcome.NeedsCipherSelection(token, choices), first)

        val second = handler.resolveAtFillTime(token, "https://github.com", explicitCipherId = "c1")
        assertEquals(TotpFillOutcome.FillReady(autofillId, "123456"), second)
    }

    @Test
    fun `pending token expires after 2 minutes (S5)`() {
        val (clock, setNow) = mutableClock(Instant.parse("2026-12-27T12:00:00Z"))
        val store = TotpPendingFillStore(clock)
        val token = store.put("cipher-1", autofillId, "https://example.com")
        setNow(Instant.parse("2026-12-27T12:01:59Z"))
        assertNotEquals(null, store.peek(token))
        setNow(Instant.parse("2026-12-27T12:02:01Z"))
        assertEquals(null, store.peek(token))
    }

    @Test
    fun `rejects if decrypted vault fails to become ready`() = runTest {
        val clock = Clock.fixed(Instant.parse("2026-12-27T12:00:00Z"), ZoneOffset.UTC)
        val store = TotpPendingFillStore(clock)
        val handler = TotpAutofillHandler(store, vaultGateway, clock)

        coEvery { vaultGateway.isVaultLocked() } returns false
        coEvery { vaultGateway.awaitDecryptedVaultReady() } returns false
        val token = store.put("cipher-1", autofillId, "https://example.com")

        val outcome = handler.resolveAtFillTime(token, "https://example.com")

        assertEquals(TotpFillOutcome.Rejected, outcome)
        assertEquals(null, store.peek(token))
        coVerify(exactly = 0) { vaultGateway.generateTotpCode(any(), any()) }
    }

    @Test
    fun `consumes nonce atomically before suspending so concurrent double-tap resolves only once`() = runTest {
        val clock = Clock.fixed(Instant.parse("2026-12-27T12:00:00Z"), ZoneOffset.UTC)
        val store = TotpPendingFillStore(clock)
        val handler = TotpAutofillHandler(store, vaultGateway, clock)

        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<String>()
        coEvery { vaultGateway.isVaultLocked() } returns false
        coEvery { vaultGateway.awaitDecryptedVaultReady() } returns true
        coEvery { vaultGateway.findMatchingTotpCiphers("https://example.com") } returns listOf(
            TotpCipherChoice("cipher-1", "Example", "alice@example.com"),
        )
        coEvery { vaultGateway.generateTotpCode("cipher-1", any()) } coAnswers {
            entered.complete(Unit)
            release.await()
        }

        val token = store.put("cipher-1", autofillId, "https://example.com")
        val firstJob = async { handler.resolveAtFillTime(token, "https://example.com") }
        entered.await()

        // While first call is suspended inside generateTotpCode, token is already consumed.
        val second = handler.resolveAtFillTime(token, "https://example.com")
        assertEquals(TotpFillOutcome.Rejected, second)

        release.complete("654321")
        assertEquals(TotpFillOutcome.FillReady(autofillId, "654321"), firstJob.await())
        coVerify(exactly = 1) { vaultGateway.generateTotpCode("cipher-1", any()) }
    }
}
