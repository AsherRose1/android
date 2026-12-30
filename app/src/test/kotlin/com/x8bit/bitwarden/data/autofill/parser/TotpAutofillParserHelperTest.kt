package com.x8bit.bitwarden.data.autofill.parser

import android.app.assist.AssistStructure
import android.text.InputType
import android.view.View
import android.view.ViewStructure.HtmlInfo
import android.util.Pair
import android.view.autofill.AutofillId
import com.x8bit.bitwarden.data.autofill.model.AutofillView
import io.mockk.every
import io.mockk.mockk
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class TotpAutofillParserHelperTest {

    private fun htmlInfo(tag: String, attrs: Map<String, String>): HtmlInfo = mockk {
        every { this@mockk.tag } returns tag
        every { attributes } returns attrs.entries.map { Pair(it.key, it.value) }
    }

    private fun node(
        autofillId: AutofillId,
        className: String,
        focused: Boolean = false,
        autofillType: Int = View.AUTOFILL_TYPE_NONE,
        inputType: Int = InputType.TYPE_NULL,
        idEntry: String? = null,
        html: HtmlInfo? = null,
        children: List<AssistStructure.ViewNode> = emptyList(),
        webDomain: String? = null,
    ): AssistStructure.ViewNode = mockk {
        every { this@mockk.autofillId } returns autofillId
        every { this@mockk.className } returns className
        every { isFocused } returns focused
        every { this@mockk.autofillType } returns autofillType
        every { this@mockk.inputType } returns inputType
        every { this@mockk.idEntry } returns idEntry
        every { htmlInfo } returns html
        every { childCount } returns children.size
        children.forEachIndexed { index, child -> every { getChildAt(index) } returns child }
        every { visibility } returns View.VISIBLE
        every { isEnabled } returns true
        every { maxTextLength } returns -1
        every { autofillHints } returns null
        every { hint } returns null
        every { contentDescription } returns null
        every { this@mockk.webDomain } returns webDomain
        every { webScheme } returns if (webDomain == null) null else "https"
    }

    private fun structure(root: AssistStructure.ViewNode): AssistStructure = mockk {
        every { windowNodeCount } returns 1
        every { getWindowNodeAt(0) } returns mockk { every { rootViewNode } returns root }
    }

    private val viewData: (AssistStructure.ViewNode, String?) -> AutofillView.Data? =
        { node, website ->
            AutofillView.Data(
                autofillId = node.autofillId!!,
                autofillOptions = emptyList(),
                autofillType = View.AUTOFILL_TYPE_TEXT,
                isFocused = false,
                textValue = null,
                hasPasswordTerms = false,
                website = website,
            )
        }

    @Test
    fun `focused WebView container finds claimed totpPin tel descendant`() {
        val totpId: AutofillId = mockk()
        val totpChild = node(
            autofillId = totpId,
            className = "android.widget.EditText",
            autofillType = View.AUTOFILL_TYPE_TEXT,
            inputType = InputType.TYPE_CLASS_PHONE,
            idEntry = "totpPin",
            html = htmlInfo(
                "input",
                mapOf(
                    "type" to "tel",
                    "name" to "totpPin",
                    "id" to "totpPin",
                    "autocomplete" to "off",
                    "aria-label" to "Enter code",
                ),
            ),
        )
        val webView = node(
            autofillId = mockk(),
            className = "android.webkit.WebView",
            focused = true,
            idEntry = "main_webview",
            html = htmlInfo("form", emptyMap()),
            children = listOf(totpChild),
            webDomain = "accounts.google.com",
        )

        val partition = TotpAutofillParserHelper().parseFocusedTotpPartition(
            structure = structure(webView),
            // Upstream claimed the code field as a login field; scan must still rescue it.
            claimedAutofillIds = setOf(totpId),
            toAutofillViewData = viewData,
        )

        assertNotNull(partition)
        assertEquals(totpId, partition!!.view.data.autofillId)
        assertEquals("https://accounts.google.com", partition.view.data.website)
    }

    @Test
    fun `focused editable non-OTP field does not hijack descendant OTP`() {
        val username = node(
            autofillId = mockk(),
            className = "android.widget.EditText",
            focused = true,
            autofillType = View.AUTOFILL_TYPE_TEXT,
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
            idEntry = "identifierId",
            html = htmlInfo("input", mapOf("type" to "email", "name" to "identifier")),
        )
        val partition = TotpAutofillParserHelper().parseFocusedTotpPartition(
            structure = structure(username),
            claimedAutofillIds = emptySet(),
            toAutofillViewData = viewData,
        )
        assertNull(partition)
    }

    @Test
    fun `nested focused password input beats focused WebView ancestor so sibling OTP cannot hijack (B4)`() {
        val passwordId: AutofillId = mockk()
        val otpId: AutofillId = mockk()
        val passwordNode = node(
            autofillId = passwordId,
            className = "android.widget.EditText",
            focused = true,
            autofillType = View.AUTOFILL_TYPE_TEXT,
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
            idEntry = "password",
            html = htmlInfo("input", mapOf("type" to "password", "name" to "password")),
        )
        val otpSibling = node(
            autofillId = otpId,
            className = "android.widget.EditText",
            focused = false,
            autofillType = View.AUTOFILL_TYPE_TEXT,
            inputType = InputType.TYPE_CLASS_NUMBER,
            idEntry = "totp",
            html = htmlInfo("input", mapOf("name" to "totp", "autocomplete" to "one-time-code")),
        )
        val webView = node(
            autofillId = mockk(),
            className = "android.webkit.WebView",
            focused = true,
            html = htmlInfo("form", emptyMap()),
            children = listOf(passwordNode, otpSibling),
            webDomain = "example.com",
        )
        assertNull(
            TotpAutofillParserHelper().parseFocusedTotpPartition(
                structure = structure(webView),
                claimedAutofillIds = setOf(passwordId),
                hardClaimedAutofillIds = setOf(passwordId),
                toAutofillViewData = viewData,
            ),
        )
    }

    @Test
    fun `hard-claimed node such as Card CSC is never overridden by TOTP (S3)`() {
        val cscId: AutofillId = mockk()
        val cscNode = node(
            autofillId = cscId,
            className = "android.widget.EditText",
            focused = true,
            autofillType = View.AUTOFILL_TYPE_TEXT,
            inputType = InputType.TYPE_CLASS_NUMBER,
            idEntry = "totpPin",
            html = htmlInfo("input", mapOf("name" to "totpPin", "autocomplete" to "one-time-code")),
        )
        assertNull(
            TotpAutofillParserHelper().parseFocusedTotpPartition(
                structure = structure(cscNode),
                claimedAutofillIds = setOf(cscId),
                hardClaimedAutofillIds = setOf(cscId),
                toAutofillViewData = viewData,
            ),
        )
    }

    @Test
    fun `collectRecursive caps recursion depth at MAX_TREE_DEPTH`() {
        var current = node(
            autofillId = mockk(),
            className = "android.widget.EditText",
            focused = true,
            autofillType = View.AUTOFILL_TYPE_TEXT,
            inputType = InputType.TYPE_CLASS_NUMBER,
            idEntry = "totpPin",
            html = htmlInfo("input", mapOf("name" to "totpPin", "autocomplete" to "one-time-code")),
        )
        repeat(TotpAutofillParserHelper.MAX_TREE_DEPTH + 10) {
            current = node(
                autofillId = mockk(),
                className = "android.widget.FrameLayout",
                focused = false,
                children = listOf(current),
            )
        }
        assertNull(
            TotpAutofillParserHelper().parseFocusedTotpPartition(
                structure = structure(current),
                claimedAutofillIds = emptySet(),
                toAutofillViewData = viewData,
            ),
        )
    }
}
