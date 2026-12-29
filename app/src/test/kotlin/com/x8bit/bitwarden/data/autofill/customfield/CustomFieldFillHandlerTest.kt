package com.x8bit.bitwarden.data.autofill.customfield

import android.view.autofill.AutofillId
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

class CustomFieldFillHandlerTest {

    private val autofillId: AutofillId = mockk()
    private val vaultGateway: CustomFieldVaultGateway = mockk()
    private val clock: Clock = Clock.fixed(Instant.parse("2026-12-28T12:00:00Z"), ZoneOffset.UTC)

    private fun resolvedField(
        key: FillFieldKey,
        value: String = "ACME-99",
    ) = ResolvedFillField(
        key = key,
        cipherId = "cipher-1",
        itemName = "Corp Portal",
        label = "Company ID",
        typeLabel = "Custom text",
        value = value,
        sensitivity = FillFieldSensitivity.PLAIN_TEXT,
        requiresUriMatch = key is FillFieldKey.LoginCustomField,
    )

    @Test
    fun `auto-matched custom field fills immediately at tap time and consumes single-use nonce`() = runTest {
        val store = CustomFieldPendingFillStore(clock)
        val handler = CustomFieldFillHandler(store, vaultGateway)
        val key = FillFieldKey.LoginCustomField("cipher-1", 0, "Company ID")

        coEvery { vaultGateway.isVaultLocked() } returns false
        coEvery { vaultGateway.awaitDecryptedVaultReady() } returns true
        coEvery { vaultGateway.resolveFieldAtFillTime(key, "https://portal.example.com") } returns
            resolvedField(key, "ACME-99")

        val token = store.put(
            mode = PendingFieldFillMode.AUTO_MATCHED_FIELD,
            preselectedKey = key,
            autofillId = autofillId,
            expectedUri = "https://portal.example.com",
        )

        val outcome = handler.resolveInitial(token, "https://portal.example.com")
        assertEquals(CustomFieldFillOutcome.FillReady(autofillId, "ACME-99"), outcome)
        assertNull(store.peek(token))

        // Replaying the same nonce must fail closed.
        val replay = handler.resolveInitial(token, "https://portal.example.com")
        assertEquals(CustomFieldFillOutcome.Rejected, replay)
    }

    @Test
    fun `rejects auto-matched custom field on live URI mismatch and consumes token`() = runTest {
        val store = CustomFieldPendingFillStore(clock)
        val handler = CustomFieldFillHandler(store, vaultGateway)
        val key = FillFieldKey.LoginCustomField("cipher-1", 0, "Company ID")

        val token = store.put(
            mode = PendingFieldFillMode.AUTO_MATCHED_FIELD,
            preselectedKey = key,
            autofillId = autofillId,
            expectedUri = "https://legit.example.com",
        )

        val outcome = handler.resolveInitial(token, "https://evil.example.com")

        assertEquals(CustomFieldFillOutcome.Rejected, outcome)
        assertNull(store.peek(token))
        coVerify(exactly = 0) { vaultGateway.resolveFieldAtFillTime(any(), any()) }
    }

    @Test
    fun `returns NeedsUnlock when vault is locked without consuming nonce`() = runTest {
        val store = CustomFieldPendingFillStore(clock)
        val handler = CustomFieldFillHandler(store, vaultGateway)

        coEvery { vaultGateway.isVaultLocked() } returns true
        val token = store.put(
            mode = PendingFieldFillMode.MANUAL_PICKER,
            preselectedKey = null,
            autofillId = autofillId,
            expectedUri = "https://portal.example.com",
        )

        val outcome = handler.resolveInitial(token, "https://portal.example.com")

        assertEquals(CustomFieldFillOutcome.NeedsUnlock(token), outcome)
        assertNotNull(store.peek(token))
    }

    @Test
    fun `manual picker loads login and identity groups then fills selected identity field`() = runTest {
        val store = CustomFieldPendingFillStore(clock)
        val handler = CustomFieldFillHandler(store, vaultGateway)
        val idKey = FillFieldKey.IdentityField("id-1", IdentityFieldKind.POSTAL_CODE)
        val idField = resolvedField(idKey, "08701")
        val idGroup = VaultFillItemGroup("id-1", "Personal", "Asher Rose", true, listOf(idField))

        coEvery { vaultGateway.isVaultLocked() } returns false
        coEvery { vaultGateway.awaitDecryptedVaultReady() } returns true
        coEvery { vaultGateway.loadUriMatchedLoginCustomFields("https://shop.example.com", any(), any()) } returns emptyList()
        coEvery { vaultGateway.loadOrderedIdentityFields(any(), any()) } returns listOf(idGroup)
        coEvery { vaultGateway.resolveFieldAtFillTime(idKey, "https://shop.example.com") } returns idField

        val token = store.put(
            mode = PendingFieldFillMode.MANUAL_PICKER,
            preselectedKey = null,
            autofillId = autofillId,
            expectedUri = "https://shop.example.com",
        )

        val initial = handler.resolveInitial(token, "https://shop.example.com")
        assertEquals(
            CustomFieldFillOutcome.ShowPicker(token, emptyList(), listOf(idGroup)),
            initial,
        )
        assertNotNull(store.peek(token))

        val filled = handler.resolveManualSelection(token, "https://shop.example.com", idKey)
        assertEquals(CustomFieldFillOutcome.FillReady(autofillId, "08701"), filled)
        assertNull(store.peek(token))
    }

    @Test
    fun `browser package fallback blocks Login custom fields but allows Identity fields in manual picker`() = runTest {
        val store = CustomFieldPendingFillStore(clock)
        val handler = CustomFieldFillHandler(store, vaultGateway)
        val loginKey = FillFieldKey.LoginCustomField("cipher-1", 0, "Company ID")
        val idKey = FillFieldKey.IdentityField("id-1", IdentityFieldKind.CITY)
        val idField = resolvedField(idKey, "Lakewood")
        val idGroup = VaultFillItemGroup("id-1", "Personal", "Asher Rose", true, listOf(idField))

        coEvery { vaultGateway.isVaultLocked() } returns false
        coEvery { vaultGateway.awaitDecryptedVaultReady() } returns true
        coEvery { vaultGateway.loadOrderedIdentityFields(any(), any()) } returns listOf(idGroup)
        coEvery { vaultGateway.resolveFieldAtFillTime(idKey, "androidapp://org.cromite.cromite") } returns idField

        val token = store.put(
            mode = PendingFieldFillMode.MANUAL_PICKER,
            preselectedKey = null,
            autofillId = autofillId,
            expectedUri = "androidapp://org.cromite.cromite",
        )

        val initial = handler.resolveInitial(
            token = token,
            liveUri = "androidapp://org.cromite.cromite",
            isBrowserPackageFallback = true,
        )
        assertEquals(
            CustomFieldFillOutcome.ShowPicker(token, emptyList(), listOf(idGroup)),
            initial,
        )
        coVerify(exactly = 0) { vaultGateway.loadUriMatchedLoginCustomFields(any(), any(), any()) }

        // Attempting to force-fill a Login custom field under browser fallback fails closed.
        val blockedLogin = handler.resolveManualSelection(
            token = token,
            liveUri = "androidapp://org.cromite.cromite",
            selectedKey = loginKey,
            isBrowserPackageFallback = true,
        )
        assertEquals(CustomFieldFillOutcome.Rejected, blockedLogin)
    }
}