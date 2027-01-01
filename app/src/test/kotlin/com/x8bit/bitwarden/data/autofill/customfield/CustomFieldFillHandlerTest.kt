package com.x8bit.bitwarden.data.autofill.customfield

import android.view.autofill.AutofillId
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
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

    @Test
    fun `drops cross-class cross-cipher and username bindings during fill-time resolution`() = runTest {
        val store = CustomFieldPendingFillStore(clock)
        val handler = CustomFieldFillHandler(store, vaultGateway)
        val primaryKey = FillFieldKey.IdentityField("id-1", IdentityFieldKind.FIRST_NAME)
        val validLastKey = FillFieldKey.IdentityField("id-1", IdentityFieldKind.LAST_NAME)
        val wrongClassEmailKey = FillFieldKey.IdentityField("id-1", IdentityFieldKind.EMAIL)
        val wrongCipherLastKey = FillFieldKey.IdentityField("id-2", IdentityFieldKind.LAST_NAME)
        val usernameKey = FillFieldKey.IdentityField("id-1", IdentityFieldKind.USERNAME)

        val lastId: AutofillId = mockk()
        val emailId: AutofillId = mockk()
        val otherCipherId: AutofillId = mockk()
        val userId: AutofillId = mockk()

        coEvery { vaultGateway.isVaultLocked() } returns false
        coEvery { vaultGateway.awaitDecryptedVaultReady() } returns true
        coEvery { vaultGateway.resolveFieldAtFillTime(primaryKey, "https://shop.example.com") } returns
            resolvedField(primaryKey, "Asher")
        coEvery { vaultGateway.resolveFieldAtFillTime(validLastKey, "https://shop.example.com") } returns
            resolvedField(validLastKey, "Rose")

        val token = store.put(
            mode = PendingFieldFillMode.AUTO_MATCHED_FIELD,
            preselectedKey = primaryKey,
            autofillId = autofillId,
            expectedUri = "https://shop.example.com",
            bindings = listOf(
                FieldFillBinding(lastId, validLastKey, false),
                FieldFillBinding(emailId, wrongClassEmailKey, false),
                FieldFillBinding(otherCipherId, wrongCipherLastKey, false),
                FieldFillBinding(userId, usernameKey, false),
            ),
        )

        val outcome = handler.resolveInitial(token, "https://shop.example.com")
        assertEquals(
            CustomFieldFillOutcome.FillReady(
                autofillId = autofillId,
                value = "Asher",
                extraValues = listOf(lastId to "Rose"),
            ),
            outcome,
        )
        coVerify(exactly = 0) { vaultGateway.resolveFieldAtFillTime(wrongClassEmailKey, any()) }
        coVerify(exactly = 0) { vaultGateway.resolveFieldAtFillTime(wrongCipherLastKey, any()) }
        coVerify(exactly = 0) { vaultGateway.resolveFieldAtFillTime(usernameKey, any()) }
    }

    @Test
    fun `empty-value focused ADDRESS_2 class fill resolves populated address siblings without touching ADDRESS_2`() = runTest {
        val store = CustomFieldPendingFillStore(clock)
        val handler = CustomFieldFillHandler(store, vaultGateway)
        val addr1Id: AutofillId = mockk()
        val cityId: AutofillId = mockk()
        val stateId: AutofillId = mockk()
        val zipId: AutofillId = mockk()

        val addr1Key = FillFieldKey.IdentityField("id-1", IdentityFieldKind.ADDRESS_1)
        val cityKey = FillFieldKey.IdentityField("id-1", IdentityFieldKind.CITY)
        val stateKey = FillFieldKey.IdentityField("id-1", IdentityFieldKind.STATE)
        val zipKey = FillFieldKey.IdentityField("id-1", IdentityFieldKind.POSTAL_CODE)

        coEvery { vaultGateway.isVaultLocked() } returns false
        coEvery { vaultGateway.awaitDecryptedVaultReady() } returns true
        coEvery { vaultGateway.resolveFieldAtFillTime(addr1Key, "https://formfillerapp.com") } returns
            resolvedField(addr1Key, "123 Main St")
        coEvery { vaultGateway.resolveFieldAtFillTime(cityKey, "https://formfillerapp.com") } returns
            resolvedField(cityKey, "Lakewood")
        coEvery { vaultGateway.resolveFieldAtFillTime(stateKey, "https://formfillerapp.com") } returns
            resolvedField(stateKey, "NJ")
        coEvery { vaultGateway.resolveFieldAtFillTime(zipKey, "https://formfillerapp.com") } returns
            resolvedField(zipKey, "08701")

        val token = store.put(
            mode = PendingFieldFillMode.AUTO_MATCHED_FIELD,
            preselectedKey = addr1Key,
            autofillId = addr1Id,
            expectedUri = "https://formfillerapp.com",
            bindings = listOf(
                FieldFillBinding(addr1Id, addr1Key, false),
                FieldFillBinding(cityId, cityKey, false),
                FieldFillBinding(stateId, stateKey, false),
                FieldFillBinding(zipId, zipKey, false),
            ),
        )

        val outcome = handler.resolveInitial(token, "https://formfillerapp.com")
        assertEquals(
            CustomFieldFillOutcome.FillReady(
                autofillId = addr1Id,
                value = "123 Main St",
                extraValues = listOf(
                    cityId to "Lakewood",
                    stateId to "NJ",
                    zipId to "08701",
                ),
            ),
            outcome,
        )
    }

    @Test
    fun `identity custom field resolves under browser package fallback (B7)`() = runTest {
        val store = CustomFieldPendingFillStore(clock)
        val handler = CustomFieldFillHandler(store, vaultGateway)
        val customKey = FillFieldKey.IdentityCustomField("id-1", 0, "Father's name")
        val resolved = resolvedField(customKey, "David")

        coEvery { vaultGateway.isVaultLocked() } returns false
        coEvery { vaultGateway.awaitDecryptedVaultReady() } returns true
        coEvery { vaultGateway.resolveFieldAtFillTime(customKey, "androidapp://org.cromite.cromite") } returns resolved

        val token = store.put(
            mode = PendingFieldFillMode.MANUAL_PICKER,
            preselectedKey = null,
            autofillId = autofillId,
            expectedUri = "androidapp://org.cromite.cromite",
        )
        val outcome = handler.resolveManualSelection(
            token = token,
            liveUri = "androidapp://org.cromite.cromite",
            selectedKey = customKey,
            isBrowserPackageFallback = true,
        )
        assertEquals(CustomFieldFillOutcome.FillReady(autofillId, "David"), outcome)
    }

    @Test
    fun `pending custom field token expires after 2 minutes (S5)`() {
        var now = Instant.parse("2026-12-28T12:00:00Z")
        val mutableClock = object : Clock() {
            override fun getZone() = ZoneOffset.UTC
            override fun withZone(zone: java.time.ZoneId?) = this
            override fun instant(): Instant = now
        }
        val store = CustomFieldPendingFillStore(mutableClock)
        val token = store.put(
            mode = PendingFieldFillMode.MANUAL_PICKER,
            preselectedKey = null,
            autofillId = autofillId,
            expectedUri = "https://portal.example.com",
        )
        now = Instant.parse("2026-12-28T12:01:59Z")
        assertNotNull(store.peek(token))
        now = Instant.parse("2026-12-28T12:02:01Z")
        assertNull(store.peek(token))
    }

    @Test
    fun `consumes nonce atomically before suspending on auto-matched and manual selection double-taps`() = runTest {
        val store = CustomFieldPendingFillStore(clock)
        val handler = CustomFieldFillHandler(store, vaultGateway)
        val key = FillFieldKey.LoginCustomField("cipher-1", 0, "Company ID")

        coEvery { vaultGateway.isVaultLocked() } returns false
        coEvery { vaultGateway.awaitDecryptedVaultReady() } returns true

        // 1. AUTO_MATCHED_FIELD concurrent re-entry
        val autoEntered = CompletableDeferred<Unit>()
        val autoRelease = CompletableDeferred<ResolvedFillField>()
        coEvery { vaultGateway.resolveFieldAtFillTime(key, "https://portal.example.com") } coAnswers {
            autoEntered.complete(Unit)
            autoRelease.await()
        }
        val autoToken = store.put(
            mode = PendingFieldFillMode.AUTO_MATCHED_FIELD,
            preselectedKey = key,
            autofillId = autofillId,
            expectedUri = "https://portal.example.com",
        )
        val autoFirst = async { handler.resolveInitial(autoToken, "https://portal.example.com") }
        autoEntered.await()
        assertEquals(
            CustomFieldFillOutcome.Rejected,
            handler.resolveInitial(autoToken, "https://portal.example.com"),
        )
        autoRelease.complete(resolvedField(key, "ACME-99"))
        assertEquals(CustomFieldFillOutcome.FillReady(autofillId, "ACME-99"), autoFirst.await())

        // 2. MANUAL_PICKER concurrent double-tap
        val manualEntered = CompletableDeferred<Unit>()
        val manualRelease = CompletableDeferred<ResolvedFillField>()
        coEvery { vaultGateway.resolveFieldAtFillTime(key, "https://portal.example.com") } coAnswers {
            manualEntered.complete(Unit)
            manualRelease.await()
        }
        val manualToken = store.put(
            mode = PendingFieldFillMode.MANUAL_PICKER,
            preselectedKey = null,
            autofillId = autofillId,
            expectedUri = "https://portal.example.com",
        )
        val manualFirst = async {
            handler.resolveManualSelection(manualToken, "https://portal.example.com", key)
        }
        manualEntered.await()
        assertEquals(
            CustomFieldFillOutcome.Rejected,
            handler.resolveManualSelection(manualToken, "https://portal.example.com", key),
        )
        manualRelease.complete(resolvedField(key, "ACME-100"))
        assertEquals(CustomFieldFillOutcome.FillReady(autofillId, "ACME-100"), manualFirst.await())
        coVerify(exactly = 2) { vaultGateway.resolveFieldAtFillTime(key, "https://portal.example.com") }
    }
}
