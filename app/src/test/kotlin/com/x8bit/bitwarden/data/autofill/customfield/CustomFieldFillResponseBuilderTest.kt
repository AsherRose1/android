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
        verify(exactly = 0) { datasetFactory.buildAutoOfferDataset(any(), any(), any(), any(), any(), any(), any()) }
    }

    @Test
    fun `unlocked passive focus skips identity decryption when field is not an identity field and returns null on no custom match`() = runTest {
        coEvery { vaultGateway.isVaultLocked() } returns false
        coEvery { vaultGateway.loadUriMatchedLoginCustomFields("https://portal.example.com", any(), any()) } returns emptyList()

        val (request, partition) = fillableRequest(
            uri = "https://portal.example.com",
            isManualRequest = false,
            idEntry = "random_unmatched_input",
        )

        val response = builder.build(appInfo, request, partition)

        assertNull(response)
        coVerify(exactly = 0) { vaultGateway.loadOrderedIdentityFields(any(), any()) }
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
            )
        }
    }
}