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
    fun `matches identity custom field possessive names in both directions without false matches`() {
        val fatherCustom = listOf(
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
        val motherCustom = listOf(
            ResolvedFillField(
                key = FillFieldKey.IdentityCustomField("id-1", 1, "Mother’s maiden name"),
                cipherId = "id-1",
                itemName = "Personal",
                label = "Mother’s maiden name",
                typeLabel = "Identity custom text",
                value = "Sarah",
                sensitivity = FillFieldSensitivity.PLAIN_TEXT,
                requiresUriMatch = false,
            ),
        )
        val exact = matcher.match(node(htmlAttributes = mapOf("aria-label" to "father's name")), fatherCustom)
        assertEquals(1, exact.size)
        assertEquals(CustomFieldMatchTier.TIER_A_EXACT, exact.first().tier)

        listOf("father_name", "fathers_name", "fatherName", "fathersName", "father's_name").forEach { attr ->
            val match = matcher.match(node(htmlAttributes = mapOf("name" to attr)), fatherCustom)
            assertEquals(1, match.size, "Expected Father's name to match $attr")
            assertEquals(CustomFieldMatchTier.TIER_B_NORMALIZED, match.first().tier)
        }

        listOf("mother_maiden_name", "mothers_maiden_name", "mothersMaidenName").forEach { attr ->
            val match = matcher.match(node(htmlAttributes = mapOf("name" to attr)), motherCustom)
            assertEquals(1, match.size, "Expected Mother's maiden name to match $attr")
            assertEquals(CustomFieldMatchTier.TIER_B_NORMALIZED, match.first().tier)
        }

        // Reverse direction: non-apostrophe vault field matching apostrophe target.
        assertEquals(
            1,
            matcher.match(
                node(htmlAttributes = mapOf("aria-label" to "Father's name")),
                listOf(field("fathers_name")),
            ).size,
        )
        assertEquals(
            1,
            matcher.match(
                node(htmlAttributes = mapOf("aria-label" to "Father's name")),
                listOf(field("father_name")),
            ).size,
        )

        // Must NOT create false matches for unrelated non-possessive trailing-s words.
        assertTrue(matcher.match(node(htmlAttributes = mapOf("name" to "address")), listOf(field("addres"))).isEmpty())
        assertTrue(matcher.match(node(htmlAttributes = mapOf("name" to "status")), listOf(field("statu"))).isEmpty())
        assertTrue(matcher.match(node(htmlAttributes = mapOf("name" to "class")), listOf(field("clas"))).isEmpty())
        assertTrue(matcher.match(node(htmlAttributes = mapOf("name" to "items")), listOf(field("item"))).isEmpty())
        assertTrue(matcher.match(node(htmlAttributes = mapOf("name" to "mother's_name")), motherCustom).isEmpty())
        assertTrue(matcher.match(node(htmlAttributes = mapOf("name" to "id")), listOf(field("id's"))).isEmpty())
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

    @Test
    fun `matches Chrome htmlInfo label for text custom fields but never for LINKED_PASSWORD`() {
        val labelOnlyNode = node(
            htmlAttributes = mapOf("type" to "text", "label" to "Father's name"),
        )
        val textMatch = matcher.match(labelOnlyNode, listOf(field("Father's name")))
        assertEquals(1, textMatch.size)
        assertEquals(CustomFieldMatchTier.TIER_A_EXACT, textMatch.first().tier)

        val passwordLabelNode = node(
            htmlAttributes = mapOf("type" to "password", "label" to "Admin Passcode"),
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
        )
        val linkedPassword = field(
            label = "Admin Passcode",
            sensitivity = FillFieldSensitivity.LINKED_PASSWORD,
        )
        assertTrue(matcher.match(passwordLabelNode, listOf(linkedPassword)).isEmpty())
    }
}
