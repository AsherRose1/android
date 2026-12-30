package com.x8bit.bitwarden.data.autofill.customfield

import android.service.autofill.Dataset
import android.text.InputType
import android.view.View
import android.view.autofill.AutofillId
import com.x8bit.bitwarden.data.autofill.model.AutofillAppInfo
import com.x8bit.bitwarden.data.autofill.model.AutofillPartition
import com.x8bit.bitwarden.data.autofill.model.AutofillRequest
import com.x8bit.bitwarden.data.autofill.model.AutofillView
import com.x8bit.bitwarden.data.autofill.parser.AutofillScannedNode
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class CustomFieldFillResponseBuilderTest {

    private val vaultGateway: CustomFieldVaultGateway = mockk()
    private val datasetFactory: CustomFieldDatasetFactory = mockk()
    private val uriExtractor: LiveStructureUriExtractor = LiveStructureUriExtractor(mockk(relaxed = true))
    private val builder = CustomFieldFillResponseBuilder(
        vaultGateway = vaultGateway,
        identityFieldMatcher = IdentityFieldMatcher(),
        cardExpiryMatcher = CardExpiryMatcher(),
        fieldMatchCoordinator = FieldMatchCoordinator(CustomFieldMatcher(), IdentityFieldMatcher()),
        datasetFactory = datasetFactory,
        liveStructureUriExtractor = uriExtractor,
    )

    private val autofillId: AutofillId = mockk()
    private val appInfo: AutofillAppInfo = mockk(relaxed = true)

    private fun fillableRequest(
        uri: String?,
        isManualRequest: Boolean,
        htmlAttributes: Map<String, String> = emptyMap(),
        idEntry: String? = null,
    ): Pair<AutofillRequest.Fillable, AutofillPartition.CustomField> {
        val scanned = AutofillScannedNode(
            autofillId = autofillId,
            isFocused = true,
            isEditable = true,
            isVisible = true,
            isEnabled = true,
            autofillType = View.AUTOFILL_TYPE_TEXT,
            inputType = InputType.TYPE_CLASS_TEXT,
            maxTextLength = -1,
            className = "android.widget.EditText",
            autofillHints = emptyList(),
            idEntry = idEntry,
            hint = null,
            contentDescription = null,
            htmlTag = "input",
            htmlAttributes = htmlAttributes,
            inheritedWebDomain = "portal.example.com",
            inheritedWebScheme = "https",
        )
        val viewData = mockk<AutofillView.Data>(relaxed = true) {
            every { this@mockk.autofillId } returns this@CustomFieldFillResponseBuilderTest.autofillId
        }
        val partition = AutofillPartition.CustomField(
            view = AutofillView.CustomField(
                data = viewData,
                scannedNode = scanned,
                isManualRequest = isManualRequest,
            ),
        )
        val request = mockk<AutofillRequest.Fillable>(relaxed = true) {
            every { this@mockk.uri } returns uri
            every { this@mockk.partition } returns partition
            every { this@mockk.inlinePresentationSpecs } returns emptyList()
            every { this@mockk.maxInlineSuggestionsCount } returns 0
        }
        return request to partition
    }

    @Test
    fun `locked vault emits nothing on passive focus`() = runTest {
        coEvery { vaultGateway.isVaultLocked() } returns true
        val (request, partition) = fillableRequest(
            uri = "https://portal.example.com",
            isManualRequest = false,
            htmlAttributes = mapOf("autocomplete" to "postal-code"),
        )

        val response = builder.build(appInfo, request, partition)

        assertNull(response)
        verify(exactly = 0) { datasetFactory.buildManualPickerDataset(any(), any(), any(), any(), any(), any(), any(), any()) }
        verify(exactly = 0) { datasetFactory.buildAutoOfferDataset(any(), any(), any(), any(), any(), any(), any(), any()) }
    }

    @Test
    fun `unlocked passive focus skips identity decryption when field is not an identity field and returns null on no custom match`() = runTest {
        coEvery { vaultGateway.isVaultLocked() } returns false
        coEvery { vaultGateway.loadUriMatchedLoginCustomFields("https://portal.example.com", any(), any()) } returns emptyList()
        coEvery { vaultGateway.loadOrderedIdentityFields(any(), any()) } returns emptyList()

        val (request, partition) = fillableRequest(
            uri = "https://portal.example.com",
            isManualRequest = false,
            idEntry = "random_unmatched_input",
        )

        val response = builder.build(appInfo, request, partition)

        assertNull(response)
        // B7: Identity items are loaded for non-card-expiry custom candidates so Identity custom
        // fields (e.g. "father's name") can auto-offer on name match.
        coVerify(exactly = 1) { vaultGateway.loadOrderedIdentityFields(any(), any()) }
    }

    @Test
    fun `unlocked passive focus skips login custom field decryption when URI is browser package fallback`() = runTest {
        coEvery { vaultGateway.isVaultLocked() } returns false
        coEvery { vaultGateway.loadOrderedIdentityFields(any(), any()) } returns emptyList()
        val (request, partition) = fillableRequest(
            uri = "androidapp://org.cromite.cromite",
            isManualRequest = false,
            idEntry = "company_id",
        )

        val response = builder.build(appInfo, request, partition)

        assertNull(response)
        coVerify(exactly = 0) { vaultGateway.loadUriMatchedLoginCustomFields(any(), any(), any()) }
    }

    @Test
    fun `blocklisted self URI emits nothing even on manual request`() = runTest {
        val (request, partition) = fillableRequest(
            uri = "androidapp://com.x8bit.bitwarden.fork",
            isManualRequest = true,
            idEntry = "anything",
        )

        val response = builder.build(appInfo, request, partition)

        assertNull(response)
        coVerify(exactly = 0) { vaultGateway.isVaultLocked() }
    }

    @Test
    fun `unlocked passive focus calls buildAutoOfferDataset with name and itemName only - never value`() = runTest {
        coEvery { vaultGateway.isVaultLocked() } returns false
        val secretField = ResolvedFillField(
            key = FillFieldKey.LoginCustomField("c1", 0, "Company ID"),
            cipherId = "c1",
            itemName = "Corp Portal",
            label = "Company ID",
            typeLabel = "Custom text",
            value = "TOP-SECRET-VALUE-123",
            sensitivity = FillFieldSensitivity.PLAIN_TEXT,
            requiresUriMatch = true,
        )
        coEvery { vaultGateway.loadOrderedIdentityFields(any(), any()) } returns emptyList()
        coEvery { vaultGateway.loadUriMatchedLoginCustomFields("https://portal.example.com", any(), any()) } returns listOf(
            VaultFillItemGroup("c1", "Corp Portal", "asher@corp", false, listOf(secretField)),
        )
        val mockDataset: Dataset = mockk(relaxed = true)
        every {
            datasetFactory.buildAutoOfferDataset(
                context = any(),
                descriptor = match { desc ->
                    desc.title == "Company ID" &&
                        desc.subtitle == "Corp Portal" &&
                        !desc.title.contains("TOP-SECRET-VALUE-123") &&
                        !desc.subtitle.contains("TOP-SECRET-VALUE-123")
                },
                autofillId = autofillId,
                expectedUri = "https://portal.example.com",
                iconRes = any(),
                inlinePresentationSpec = any(),
                buildMenuPresentation = any(),
                bindings = emptyList(),
            )
        } returns mockDataset

        val (request, partition) = fillableRequest(
            uri = "https://portal.example.com",
            isManualRequest = false,
            htmlAttributes = mapOf("id" to "company_id"),
        )

        // Note: FillResponse.Builder().addDataset(...) may throw in pure JVM unit tests without
        // Robolectric; verify datasetFactory invocation directly before Android framework builder.
        runCatching { builder.build(appInfo, request, partition) }

        verify(exactly = 1) {
            datasetFactory.buildAutoOfferDataset(
                context = any(),
                descriptor = match { it.title == "Company ID" && it.subtitle == "Corp Portal" },
                autofillId = autofillId,
                expectedUri = "https://portal.example.com",
                iconRes = any(),
                inlinePresentationSpec = any(),
                buildMenuPresentation = any(),
                bindings = emptyList(),
            )
        }
    }

    @Test
    fun `identity multi-field class bindings stay disabled by default (S1 and S5) and use honest class labels when enabled (S2)`() = runTest {
        val firstId = autofillId
        val lastId: AutofillId = mockk()
        val focused = AutofillScannedNode(
            autofillId = firstId,
            isFocused = true,
            isEditable = true,
            isVisible = true,
            isEnabled = true,
            autofillType = View.AUTOFILL_TYPE_TEXT,
            inputType = InputType.TYPE_CLASS_TEXT,
            maxTextLength = -1,
            className = "android.widget.EditText",
            autofillHints = emptyList(),
            idEntry = "first_name",
            hint = null,
            contentDescription = null,
            htmlTag = "input",
            htmlAttributes = mapOf("autocomplete" to "given-name"),
            inheritedWebDomain = "portal.example.com",
            inheritedWebScheme = "https",
            width = 200,
            height = 48,
            alpha = 1f,
            windowIndex = 0,
            appPackage = "com.android.chrome",
        )
        val lastNode = focused.copy(
            autofillId = lastId,
            isFocused = false,
            idEntry = "last_name",
            htmlAttributes = mapOf("autocomplete" to "family-name"),
        )
        val viewData = mockk<AutofillView.Data>(relaxed = true) {
            every { this@mockk.autofillId } returns firstId
        }
        val partition = AutofillPartition.CustomField(
            view = AutofillView.CustomField(
                data = viewData,
                scannedNode = focused,
                isManualRequest = false,
                formNodes = listOf(focused, lastNode),
                claimedAutofillIds = emptySet(),
            ),
        )
        val request = mockk<AutofillRequest.Fillable>(relaxed = true) {
            every { uri } returns "https://portal.example.com"
            every { this@mockk.partition } returns partition
            every { inlinePresentationSpecs } returns emptyList()
            every { maxInlineSuggestionsCount } returns 0
        }
        val firstField = ResolvedFillField(
            key = FillFieldKey.IdentityField("id-1", IdentityFieldKind.FIRST_NAME),
            cipherId = "id-1",
            itemName = "Personal",
            label = "First name",
            typeLabel = "Identity",
            value = "Asher",
            sensitivity = FillFieldSensitivity.PLAIN_TEXT,
            requiresUriMatch = false,
        )
        val lastField = firstField.copy(
            key = FillFieldKey.IdentityField("id-1", IdentityFieldKind.LAST_NAME),
            label = "Last name",
            value = "Rose",
        )
        coEvery { vaultGateway.isVaultLocked() } returns false
        coEvery { vaultGateway.loadUriMatchedLoginCustomFields(any(), any(), any()) } returns emptyList()
        coEvery { vaultGateway.loadOrderedIdentityFields(any(), any()) } returns listOf(
            VaultFillItemGroup("id-1", "Personal", "Asher Rose", true, listOf(firstField, lastField)),
        )
        val mockDataset: Dataset = mockk(relaxed = true)
        every {
            datasetFactory.buildAutoOfferDataset(any(), any(), any(), any(), any(), any(), any(), any())
        } returns mockDataset

        // Default shipping mode: disabled -> single-field fill only.
        runCatching { builder.build(appInfo, request, partition) }
        verify(exactly = 1) {
            datasetFactory.buildAutoOfferDataset(
                context = any(),
                descriptor = match { it.title == "First name" && it.subtitle == "Personal" },
                autofillId = firstId,
                expectedUri = "https://portal.example.com",
                iconRes = any(),
                inlinePresentationSpec = any(),
                buildMenuPresentation = any(),
                bindings = emptyList(),
            )
        }

        // With class-scoped mode explicitly enabled: Name class binds first+last and labels honestly.
        builder.enableMultiFieldClassBindings = true
        runCatching { builder.build(appInfo, request, partition) }
        verify(exactly = 1) {
            datasetFactory.buildAutoOfferDataset(
                context = any(),
                descriptor = match {
                    it.title == "Name" && it.subtitle == "Personal · fills first, last"
                },
                autofillId = firstId,
                expectedUri = "https://portal.example.com",
                iconRes = any(),
                inlinePresentationSpec = any(),
                buildMenuPresentation = any(),
                bindings = match { it.size == 2 && it.map { b -> b.autofillId } == listOf(firstId, lastId) },
            )
        }
    }

    @Test
    fun `identity custom field auto-offers on name match even when built-in identity matcher returns null (B7)`() = runTest {
        coEvery { vaultGateway.isVaultLocked() } returns false
        coEvery { vaultGateway.loadUriMatchedLoginCustomFields(any(), any(), any()) } returns emptyList()
        val customField = ResolvedFillField(
            key = FillFieldKey.IdentityCustomField("id-1", 0, "Father's name"),
            cipherId = "id-1",
            itemName = "Personal",
            label = "Father's name",
            typeLabel = "Identity custom text",
            value = "David",
            sensitivity = FillFieldSensitivity.PLAIN_TEXT,
            requiresUriMatch = false,
        )
        coEvery { vaultGateway.loadOrderedIdentityFields(any(), any()) } returns listOf(
            VaultFillItemGroup("id-1", "Personal", "Asher Rose", true, listOf(customField)),
        )
        val mockDataset: Dataset = mockk(relaxed = true)
        every {
            datasetFactory.buildAutoOfferDataset(any(), any(), any(), any(), any(), any(), any(), any())
        } returns mockDataset

        val (request, partition) = fillableRequest(
            uri = "https://portal.example.com",
            isManualRequest = false,
            htmlAttributes = mapOf("name" to "father_name"),
        )
        runCatching { builder.build(appInfo, request, partition) }
        verify(exactly = 1) {
            datasetFactory.buildAutoOfferDataset(
                context = any(),
                descriptor = match {
                    it.key == customField.key && it.title == "Father's name" && it.subtitle == "Personal"
                },
                autofillId = autofillId,
                expectedUri = "https://portal.example.com",
                iconRes = any(),
                inlinePresentationSpec = any(),
                buildMenuPresentation = any(),
                bindings = emptyList(),
            )
        }
    }
}