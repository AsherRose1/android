package com.x8bit.bitwarden.data.autofill.customfield

import android.text.InputType
import android.view.View
import com.x8bit.bitwarden.data.autofill.parser.AutofillScannedNode
import io.mockk.mockk
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

class CustomFieldMatcherTest {

    private val matcher = CustomFieldMatcher()

    private fun node(
        idEntry: String? = null,
        hint: String? = null,
        htmlAttributes: Map<String, String> = emptyMap(),
        htmlTag: String? = "input",
        inputType: Int = InputType.TYPE_CLASS_TEXT,
    ) = AutofillScannedNode(
        autofillId = mockk(),
        isFocused = true,
        isEditable = true,
        isVisible = true,
        isEnabled = true,
        autofillType = View.AUTOFILL_TYPE_TEXT,
        inputType = inputType,
        maxTextLength = -1,
        className = "android.widget.EditText",
        autofillHints = emptyList(),
        idEntry = idEntry,
        hint = hint,
        contentDescription = null,
        htmlTag = htmlTag,
        htmlAttributes = htmlAttributes,
        inheritedWebDomain = "portal.example.com",
        inheritedWebScheme = "https",
    )

    private fun field(
        label: String,
        value: String = "val",
        sensitivity: FillFieldSensitivity = FillFieldSensitivity.PLAIN_TEXT,
    ) = ResolvedFillField(
        key = FillFieldKey.LoginCustomField("cipher-1", 0, label),
        cipherId = "cipher-1",
        itemName = "Portal",
        label = label,
        typeLabel = "Custom text",
        value = value,
        sensitivity = sensitivity,
        requiresUriMatch = true,
    )

    @Test
    fun `matches Tier A exact case-insensitive and Tier B camelCase or snake_case normalization`() {
        val candidates = listOf(field("Company ID"))

        val tierA = matcher.match(
            node(htmlAttributes = mapOf("aria-label" to "company id")),
            candidates,
        )
        assertEquals(1, tierA.size)
        assertEquals(CustomFieldMatchTier.TIER_A_EXACT, tierA.first().tier)

        val tierB = matcher.match(
            node(idEntry = "et_companyId"),
            candidates,
        )
        assertEquals(1, tierB.size)
        assertEquals(CustomFieldMatchTier.TIER_B_NORMALIZED, tierB.first().tier)
    }

    @Test
    fun `blocks Linked Password on plaintext inputs and non-structural labels while allowing exact password inputs`() {
        val linkedPass = listOf(
            field("admin_pass", value = "s3cr3t", sensitivity = FillFieldSensitivity.LINKED_PASSWORD),
        )

        // Plaintext text input MUST be rejected even on exact name match.
        val plaintextMatch = matcher.match(
            node(htmlAttributes = mapOf("name" to "ADMIN_PASS", "type" to "text")),
            linkedPass,
        )
        assertTrue(plaintextMatch.isEmpty())

        // Password input matched only via placeholder/aria-label MUST be rejected.
        val labelOnlyMatch = matcher.match(
            node(htmlAttributes = mapOf("type" to "password", "aria-label" to "admin_pass")),
            linkedPass,
        )
        assertTrue(labelOnlyMatch.isEmpty())

        // Password input with exact structural name match IS allowed (Tier A).
        val exactPasswordMatch = matcher.match(
            node(htmlAttributes = mapOf("name" to "ADMIN_PASS", "type" to "password")),
            linkedPass,
        )
        assertEquals(1, exactPasswordMatch.size)
        assertEquals(CustomFieldMatchTier.TIER_A_EXACT, exactPasswordMatch.first().tier)

        // Fuzzy Tier B on password input MUST still be rejected.
        val fuzzyRejected = matcher.match(
            node(htmlAttributes = mapOf("name" to "adminPass", "type" to "password")),
            linkedPass,
        )
        assertTrue(fuzzyRejected.isEmpty())
    }

    @Test
    fun `matches identity custom field possessive name like father's name (B7)`() {
        val identityCustom = listOf(
            ResolvedFillField(
                key = FillFieldKey.IdentityCustomField("id-1", 0, "Father's name"),
                cipherId = "id-1",
                itemName = "Personal",
                label = "Father's name",
                typeLabel = "Identity custom text",
                value = "David",
                sensitivity = FillFieldSensitivity.PLAIN_TEXT,
                requiresUriMatch = false,
            ),
        )
        val exact = matcher.match(node(htmlAttributes = mapOf("aria-label" to "father's name")), identityCustom)
        assertEquals(1, exact.size)
        assertEquals(CustomFieldMatchTier.TIER_A_EXACT, exact.first().tier)

        val normalized = matcher.match(node(htmlAttributes = mapOf("name" to "father_name")), identityCustom)
        assertEquals(1, normalized.size)
        assertEquals(CustomFieldMatchTier.TIER_B_NORMALIZED, normalized.first().tier)
    }

    @ParameterizedTest
    @ValueSource(strings = ["id", "key", "pin", "code", "note", "notes", "name", "text", "value", "ab"])
    fun `blocks generic or short custom field names from automatic matching`(genericName: String) {
        val result = matcher.match(
            node(htmlAttributes = mapOf("id" to genericName)),
            listOf(field(genericName)),
        )
        assertTrue(result.isEmpty())
    }

    @ParameterizedTest
    @ValueSource(strings = ["search", "query", "q", "captcha", "comment", "omnibox", "url_bar"])
    fun `blocks noisy target views even when custom field shares the name`(noisyTarget: String) {
        val result = matcher.match(
            node(htmlAttributes = mapOf("id" to noisyTarget)),
            listOf(field(noisyTarget)),
        )
        assertTrue(result.isEmpty())
    }
}