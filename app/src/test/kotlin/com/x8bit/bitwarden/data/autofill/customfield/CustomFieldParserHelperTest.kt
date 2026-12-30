package com.x8bit.bitwarden.data.autofill.customfield

import android.text.InputType
import android.view.View
import android.view.autofill.AutofillId
import com.x8bit.bitwarden.data.autofill.parser.AutofillScannedNode
import io.mockk.mockk
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/**
 * Gate that lets custom/identity preempt an upstream partition claiming sibling fields,
 * without hijacking login/card focus or bare message/search fields.
 */
class CustomFieldParserHelperTest {

    private val helper = CustomFieldParserHelper()

    private fun node(
        htmlAttributes: Map<String, String> = emptyMap(),
        autofillHints: List<String> = emptyList(),
        idEntry: String? = null,
        hint: String? = null,
        htmlTag: String? = "input",
        inputType: Int = InputType.TYPE_CLASS_TEXT,
    ) = AutofillScannedNode(
        autofillId = mockk<AutofillId>(),
        isFocused = true,
        isEditable = true,
        isVisible = true,
        isEnabled = true,
        autofillType = View.AUTOFILL_TYPE_TEXT,
        inputType = inputType,
        maxTextLength = -1,
        className = null,
        autofillHints = autofillHints,
        idEntry = idEntry,
        hint = hint,
        contentDescription = null,
        htmlTag = htmlTag,
        htmlAttributes = htmlAttributes,
        inheritedWebDomain = "formfillerapp.com",
        inheritedWebScheme = "https",
    )

    @Test
    fun `first_name on a form with claimed siblings is an identity match`() {
        // Chrome test form regression: email/password claimed upstream, first_name unclaimed.
        val result = helper.classifyMatchKind(
            node = node(
                htmlAttributes = mapOf(
                    "name" to "first_name",
                    "type" to "text",
                    "id" to "first_name",
                ),
                autofillHints = listOf("given-name"),
            ),
            isManualRequest = false,
        )
        assertEquals("identity:FIRST_NAME", result)
    }

    @Test
    fun `named non-identity field is a custom candidate`() {
        val result = helper.classifyMatchKind(
            node = node(
                htmlAttributes = mapOf(
                    "name" to "account_number",
                    "type" to "text",
                    "id" to "account_number",
                ),
            ),
            isManualRequest = false,
        )
        assertEquals("customCandidate", result)
    }

    @Test
    fun `father name custom field is a custom candidate`() {
        val result = helper.classifyMatchKind(
            node = node(htmlAttributes = mapOf("name" to "father_name", "type" to "text")),
            isManualRequest = false,
        )
        assertEquals("customCandidate", result)
    }

    @Test
    fun `bare message and search fields do not preempt upstream`() {
        assertNull(
            helper.classifyMatchKind(
                node = node(idEntry = "entry", htmlTag = null),
                isManualRequest = false,
            ),
        )
        assertNull(
            helper.classifyMatchKind(
                node = node(
                    htmlAttributes = mapOf("name" to "search", "type" to "search"),
                ),
                isManualRequest = false,
            ),
        )
        assertNull(
            helper.classifyMatchKind(
                node = node(
                    htmlAttributes = mapOf("name" to "message", "type" to "textarea"),
                    htmlTag = "textarea",
                ),
                isManualRequest = false,
            ),
        )
    }

    @Test
    fun `password field never preempts`() {
        assertNull(
            helper.classifyMatchKind(
                node = node(
                    htmlAttributes = mapOf("name" to "password", "type" to "password"),
                    autofillHints = listOf("current-password"),
                ),
                isManualRequest = false,
            ),
        )
    }

    @Test
    fun `manual request always eligible for picker`() {
        assertEquals(
            "manual",
            helper.classifyMatchKind(
                node = node(idEntry = "entry", htmlTag = null),
                isManualRequest = true,
            ),
        )
    }

    @Test
    fun `claimed login email and phone do not preempt upstream in primary parser (B1)`() {
        assertNull(
            helper.classifyMatchKind(
                node = node(
                    htmlAttributes = mapOf("name" to "email", "type" to "email", "id" to "email"),
                    autofillHints = listOf("email"),
                ),
                isManualRequest = false,
                isClaimedByUpstream = true,
                isClaimedIdentityOnly = false,
            ),
        )
        assertNull(
            helper.classifyMatchKind(
                node = node(
                    htmlAttributes = mapOf("name" to "phone", "type" to "tel", "id" to "phone"),
                    autofillHints = listOf("tel"),
                ),
                isManualRequest = false,
                isClaimedByUpstream = true,
                isClaimedIdentityOnly = false,
            ),
        )
        assertNull(
            helper.classifyMatchKind(
                node = node(
                    htmlAttributes = mapOf("name" to "email", "type" to "email"),
                    autofillHints = listOf("email"),
                ),
                isManualRequest = true,
                isClaimedByUpstream = true,
                isClaimedIdentityOnly = false,
            ),
        )
    }

    @Test
    fun `contact email and phone claimed strictly as identity return fork offer and support manual request`() {
        val emailNode = node(
            htmlAttributes = mapOf("name" to "email", "type" to "email", "autocomplete" to "email"),
        )
        val phoneNode = node(
            htmlAttributes = mapOf("name" to "phone", "type" to "tel", "autocomplete" to "tel"),
        )
        assertEquals(
            "identity:EMAIL",
            helper.classifyMatchKind(
                node = emailNode,
                isManualRequest = false,
                isClaimedByUpstream = true,
                isClaimedIdentityOnly = true,
            ),
        )
        assertEquals(
            "identity:PHONE",
            helper.classifyMatchKind(
                node = phoneNode,
                isManualRequest = false,
                isClaimedByUpstream = true,
                isClaimedIdentityOnly = true,
            ),
        )
        assertEquals(
            "manual",
            helper.classifyMatchKind(
                node = emailNode,
                isManualRequest = true,
                isClaimedByUpstream = true,
                isClaimedIdentityOnly = true,
            ),
        )
        assertEquals(
            "manual",
            helper.classifyMatchKind(
                node = phoneNode,
                isManualRequest = true,
                isClaimedByUpstream = true,
                isClaimedIdentityOnly = true,
            ),
        )
        // Non-contact identity claims stay on upstream Identity partition unless manual.
        assertNull(
            helper.classifyMatchKind(
                node = node(htmlAttributes = mapOf("name" to "first_name", "autocomplete" to "given-name")),
                isManualRequest = false,
                isClaimedByUpstream = true,
                isClaimedIdentityOnly = true,
            ),
        )
    }

    @Test
    fun `claimed login username and card cc fields return null even with identityOnly flag false`() {
        assertNull(
            helper.classifyMatchKind(
                node = node(
                    htmlAttributes = mapOf("name" to "username", "type" to "text", "autocomplete" to "username"),
                ),
                isManualRequest = false,
                isClaimedByUpstream = true,
                isClaimedIdentityOnly = false,
            ),
        )
        assertNull(
            helper.classifyMatchKind(
                node = node(
                    htmlAttributes = mapOf("name" to "username", "type" to "text", "autocomplete" to "username"),
                ),
                isManualRequest = false,
                isClaimedByUpstream = true,
                isClaimedIdentityOnly = true,
            ),
        )
        listOf("cc-number", "cc-exp", "cc-csc", "cc-name").forEach { token ->
            assertNull(
                helper.classifyMatchKind(
                    node = node(
                        htmlAttributes = mapOf("name" to token, "type" to "text", "autocomplete" to token),
                        autofillHints = listOf(token),
                    ),
                    isManualRequest = false,
                    isClaimedByUpstream = true,
                    isClaimedIdentityOnly = false,
                ),
            )
            assertNull(
                helper.classifyMatchKind(
                    node = node(
                        htmlAttributes = mapOf("name" to token, "type" to "text", "autocomplete" to token),
                        autofillHints = listOf(token),
                    ),
                    isManualRequest = false,
                    isClaimedByUpstream = true,
                    isClaimedIdentityOnly = true,
                ),
            )
        }
    }

    @Test
    fun `bare tel input claimed as identity stays rejected (S4)`() {
        assertNull(
            helper.classifyMatchKind(
                node = node(htmlAttributes = mapOf("type" to "tel")),
                isManualRequest = false,
                isClaimedByUpstream = true,
                isClaimedIdentityOnly = true,
            ),
        )
    }

    @Test
    fun `claimed username and password never preempt, manual included`() {
        assertNull(
            helper.classifyMatchKind(
                node = node(
                    htmlAttributes = mapOf("name" to "username", "type" to "text"),
                    autofillHints = listOf("username"),
                ),
                isManualRequest = false,
                isClaimedByUpstream = true,
            ),
        )
        assertNull(
            helper.classifyMatchKind(
                node = node(
                    htmlAttributes = mapOf("name" to "password", "type" to "password"),
                    autofillHints = listOf("current-password"),
                ),
                isManualRequest = true,
                isClaimedByUpstream = true,
            ),
        )
        assertNull(
            helper.classifyMatchKind(
                node = node(
                    htmlAttributes = mapOf("name" to "cc_number", "type" to "text"),
                    autofillHints = listOf("cc-number"),
                ),
                isManualRequest = false,
                isClaimedByUpstream = true,
            ),
        )
    }

    @Test
    fun `cc_exp matches only when unclaimed so claimed card fields stay upstream (B1 and B5)`() {
        val ccExp = node(
            htmlAttributes = mapOf("name" to "cc_exp", "type" to "text", "id" to "cc_exp"),
            autofillHints = listOf("cc-exp"),
            hint = "MM/YY",
        )
        assertEquals(
            "cardExpiry:COMBINED_MM_YY",
            helper.classifyMatchKind(ccExp, isManualRequest = false),
        )
        assertNull(
            helper.classifyMatchKind(ccExp, isManualRequest = false, isClaimedByUpstream = true),
        )
    }

    @Test
    fun `Chrome htmlInfo label makes an otherwise unnamed input a plausible custom target`() {
        val labelOnlyNode = node(
            htmlAttributes = mapOf("type" to "text", "label" to "Father's name"),
        )
        assertEquals(
            "customCandidate",
            helper.classifyMatchKind(labelOnlyNode, isManualRequest = false),
        )
    }
}
