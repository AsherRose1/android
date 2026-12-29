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
    fun `restricts Linked Password strictly to Tier A exact match`() {
        val linkedPass = listOf(
            field("admin_pass", value = "s3cr3t", sensitivity = FillFieldSensitivity.LINKED_PASSWORD),
        )

        val exactMatch = matcher.match(
            node(htmlAttributes = mapOf("name" to "ADMIN_PASS")),
            linkedPass,
        )
        assertEquals(1, exactMatch.size)
        assertEquals(CustomFieldMatchTier.TIER_A_EXACT, exactMatch.first().tier)

        val fuzzyRejected = matcher.match(
            node(htmlAttributes = mapOf("name" to "adminPass")),
            linkedPass,
        )
        assertTrue(fuzzyRejected.isEmpty())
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