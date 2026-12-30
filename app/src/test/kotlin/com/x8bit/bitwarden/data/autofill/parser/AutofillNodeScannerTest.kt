package com.x8bit.bitwarden.data.autofill.parser

import android.text.InputType
import android.view.View
import android.view.autofill.AutofillId
import io.mockk.mockk
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class AutofillNodeScannerTest {

    private val scanner = AutofillNodeScanner()
    private val otpDetector = OtpFieldDetector()

    private fun node(
        autofillId: AutofillId? = mockk(),
        isFocused: Boolean = false,
        isEditable: Boolean = false,
        isVisible: Boolean = true,
        isEnabled: Boolean = true,
        autofillType: Int = View.AUTOFILL_TYPE_TEXT,
        inputType: Int = InputType.TYPE_CLASS_TEXT,
        maxTextLength: Int = -1,
        className: String? = "android.widget.EditText",
        autofillHints: List<String> = emptyList(),
        idEntry: String? = null,
        hint: String? = null,
        contentDescription: String? = null,
        htmlTag: String? = null,
        htmlAttributes: Map<String, String> = emptyMap(),
        inheritedWebDomain: String? = null,
        inheritedWebScheme: String? = null,
        children: List<AutofillScannedNode> = emptyList(),
    ) = AutofillScannedNode(
        autofillId = autofillId,
        isFocused = isFocused,
        isEditable = isEditable,
        isVisible = isVisible,
        isEnabled = isEnabled,
        autofillType = autofillType,
        inputType = inputType,
        maxTextLength = maxTextLength,
        className = className,
        autofillHints = autofillHints,
        idEntry = idEntry,
        hint = hint,
        contentDescription = contentDescription,
        htmlTag = htmlTag,
        htmlAttributes = htmlAttributes,
        inheritedWebDomain = inheritedWebDomain,
        inheritedWebScheme = inheritedWebScheme,
        children = children,
    )

    @Test
    fun `Phase 1 Google WebView regression - finds nested OTP input when WebView container holds focus`() {
        val webViewId: AutofillId = mockk()
        val wrapperDivId: AutofillId = mockk()
        val otpInputId: AutofillId = mockk()

        // Mirrors Google 2FA WebView where the WebView container has isFocused=true
        // while the nested virtual <input id="totpPin"> does not report isFocused=true.
        val otpInput = node(
            autofillId = otpInputId,
            isFocused = false,
            isEditable = true,
            className = "android.view.View",
            htmlTag = "input",
            htmlAttributes = mapOf(
                "id" to "totpPin",
                "name" to "totpPin",
                "type" to "tel",
                "autocomplete" to "one-time-code",
            ),
            inputType = InputType.TYPE_CLASS_NUMBER,
            inheritedWebDomain = "accounts.google.com",
            inheritedWebScheme = "https",
        )
        // Note: on Google 2FA, input type="tel" with autocomplete="one-time-code" is replaced
        // here with standard numeric input; also test numeric inputType below.
        val googleNumericOtpInput = otpInput.copy(
            htmlAttributes = mapOf(
                "id" to "totpPin",
                "name" to "totpPin",
                "inputmode" to "numeric",
                "autocomplete" to "one-time-code",
            ),
        )
        val wrapperDiv = node(
            autofillId = wrapperDivId,
            isFocused = false,
            isEditable = false,
            className = "android.view.View",
            htmlTag = "div",
            inheritedWebDomain = "accounts.google.com",
            inheritedWebScheme = "https",
            children = listOf(googleNumericOtpInput),
        )
        val webViewRoot = node(
            autofillId = webViewId,
            isFocused = true,
            isEditable = false,
            className = "android.webkit.WebView",
            inheritedWebDomain = "accounts.google.com",
            inheritedWebScheme = "https",
            children = listOf(wrapperDiv),
        )

        val matched = scanner.findFocusedUnclaimedEditableInTrees(
            roots = listOf(webViewRoot),
            claimedAutofillIds = emptySet(),
        )

        assertEquals(otpInputId, matched?.autofillId)
        assertEquals("accounts.google.com", matched?.inheritedWebDomain)
        assertEquals(
            OtpDetectionResult.Matched(OtpDetectionTier.EXPLICIT_HINT),
            otpDetector.detect(matched!!.toOtpCandidateNode(isAlreadyClaimed = false)),
        )
    }

    @Test
    fun `returns null when directly focused editable node is already claimed by upstream`() {
        val usernameId: AutofillId = mockk()
        val otherFieldId: AutofillId = mockk()

        val root = node(
            autofillId = mockk(),
            isFocused = false,
            isEditable = false,
            children = listOf(
                node(autofillId = usernameId, isFocused = true, isEditable = true, idEntry = "username"),
                node(autofillId = otherFieldId, isFocused = false, isEditable = true, idEntry = "company_id"),
            ),
        )

        val matched = scanner.findFocusedUnclaimedEditableInTrees(
            roots = listOf(root),
            claimedAutofillIds = setOf(usernameId),
        )

        assertNull(matched)
    }

    @Test
    fun `prefers deepest focused editable node over focused ancestor container`() {
        val containerId: AutofillId = mockk()
        val firstInputId: AutofillId = mockk()
        val secondInputId: AutofillId = mockk()

        val root = node(
            autofillId = containerId,
            isFocused = true,
            isEditable = false,
            children = listOf(
                node(autofillId = firstInputId, isFocused = false, isEditable = true, idEntry = "first"),
                node(autofillId = secondInputId, isFocused = true, isEditable = true, idEntry = "second"),
            ),
        )

        val matched = scanner.findFocusedUnclaimedEditableInTrees(
            roots = listOf(root),
            claimedAutofillIds = emptySet(),
        )

        assertEquals(secondInputId, matched?.autofillId)
    }

    @Test
    fun `skips invisible or disabled descendants during WebView descendant scan`() {
        val invisibleId: AutofillId = mockk()
        val disabledId: AutofillId = mockk()
        val visibleId: AutofillId = mockk()

        val webView = node(
            autofillId = mockk(),
            isFocused = true,
            isEditable = false,
            children = listOf(
                node(autofillId = invisibleId, isEditable = true, isVisible = false, idEntry = "hidden_input"),
                node(autofillId = disabledId, isEditable = true, isEnabled = false, idEntry = "disabled_input"),
                node(autofillId = visibleId, isEditable = true, isVisible = true, isEnabled = true, idEntry = "postal_code"),
            ),
        )

        val matched = scanner.findFocusedUnclaimedEditableInTrees(
            roots = listOf(webView),
            claimedAutofillIds = emptySet(),
        )

        assertEquals(visibleId, matched?.autofillId)
    }

    @Test
    fun `returns null when all editable descendants in focused WebView are already claimed`() {
        val emailId: AutofillId = mockk()
        val passwordId: AutofillId = mockk()

        val webView = node(
            autofillId = mockk(),
            isFocused = true,
            isEditable = false,
            children = listOf(
                node(autofillId = emailId, isEditable = true, idEntry = "email"),
                node(autofillId = passwordId, isEditable = true, idEntry = "password"),
            ),
        )

        val matched = scanner.findFocusedUnclaimedEditableInTrees(
            roots = listOf(webView),
            claimedAutofillIds = setOf(emailId, passwordId),
        )

        assertNull(matched)
    }

    @Test
    fun `scanAllUnclaimedEditableNodes returns only visible enabled unclaimed fields for future whole-form`() {
        val claimedId: AutofillId = mockk()
        val firstNameId: AutofillId = mockk()
        val cityId: AutofillId = mockk()
        val invisibleId: AutofillId = mockk()

        val root = node(
            autofillId = mockk(),
            isEditable = false,
            children = listOf(
                node(autofillId = claimedId, isEditable = true, idEntry = "email"),
                node(autofillId = firstNameId, isEditable = true, idEntry = "first_name"),
                node(autofillId = invisibleId, isEditable = true, isVisible = false, idEntry = "hidden"),
                node(autofillId = cityId, isEditable = true, idEntry = "city"),
            ),
        )

        val results = scanner.scanAllUnclaimedEditableNodes(
            roots = listOf(root),
            claimedAutofillIds = setOf(claimedId),
        )

        assertEquals(listOf(firstNameId, cityId), results.map { it.autofillId })
    }

    @Test
    fun `claimed directly focused node returned only when allowClaimedFocused`() {
        val emailId: AutofillId = mockk()
        val root = node(
            autofillId = mockk(),
            isFocused = false,
            isEditable = false,
            children = listOf(
                node(autofillId = emailId, isFocused = true, isEditable = true, idEntry = "email"),
            ),
        )
        assertNull(
            scanner.findFocusedEditableInTrees(listOf(root), setOf(emailId), allowClaimedFocused = false),
        )
        assertEquals(
            emailId,
            scanner.findFocusedEditableInTrees(listOf(root), setOf(emailId), allowClaimedFocused = true)
                ?.autofillId,
        )
    }

    @Test
    fun `container fallback stays unclaimed-only even when allowClaimedFocused`() {
        val emailId: AutofillId = mockk()
        val webView = node(
            autofillId = mockk(),
            isFocused = true,
            isEditable = false,
            children = listOf(
                node(autofillId = emailId, isFocused = false, isEditable = true, idEntry = "email"),
            ),
        )
        assertNull(
            scanner.findFocusedEditableInTrees(listOf(webView), setOf(emailId), allowClaimedFocused = true),
        )
    }

    @Test
    fun `scanAllEditableNodes marks children of GONE parent invisible and captures geometry alpha window and package (S1)`() {
        val hiddenChildId: AutofillId = mockk()
        val visibleChildId: AutofillId = mockk()

        fun viewNode(
            id: AutofillId,
            vis: Int,
            children: List<android.app.assist.AssistStructure.ViewNode> = emptyList(),
            editable: Boolean = false,
            w: Int = 200,
            h: Int = 48,
            a: Float = 1f,
            pkg: String? = "com.android.chrome",
        ): android.app.assist.AssistStructure.ViewNode = mockk {
            io.mockk.every { autofillId } returns id
            io.mockk.every { isFocused } returns false
            io.mockk.every { visibility } returns vis
            io.mockk.every { isEnabled } returns true
            io.mockk.every { autofillType } returns if (editable) View.AUTOFILL_TYPE_TEXT else View.AUTOFILL_TYPE_NONE
            io.mockk.every { inputType } returns if (editable) InputType.TYPE_CLASS_TEXT else InputType.TYPE_NULL
            io.mockk.every { maxTextLength } returns -1
            io.mockk.every { className } returns if (editable) "android.widget.EditText" else "android.widget.LinearLayout"
            io.mockk.every { autofillHints } returns null
            io.mockk.every { idEntry } returns null
            io.mockk.every { idPackage } returns pkg
            io.mockk.every { hint } returns null
            io.mockk.every { contentDescription } returns null
            io.mockk.every { htmlInfo } returns null
            io.mockk.every { webDomain } returns "shop.example.com"
            io.mockk.every { webScheme } returns "https"
            io.mockk.every { width } returns w
            io.mockk.every { height } returns h
            io.mockk.every { alpha } returns a
            io.mockk.every { childCount } returns children.size
            children.forEachIndexed { idx, child -> io.mockk.every { getChildAt(idx) } returns child }
        }

        val goneParent = viewNode(
            id = mockk(),
            vis = View.GONE,
            children = listOf(viewNode(hiddenChildId, View.VISIBLE, editable = true)),
        )
        val visibleChild = viewNode(visibleChildId, View.VISIBLE, editable = true, w = 220, h = 50, a = 0.9f)
        val root = viewNode(mockk(), View.VISIBLE, children = listOf(goneParent, visibleChild))
        val structure: android.app.assist.AssistStructure = mockk {
            io.mockk.every { activityComponent } returns mockk {
                io.mockk.every { packageName } returns "com.android.chrome"
            }
            io.mockk.every { windowNodeCount } returns 1
            io.mockk.every { getWindowNodeAt(0) } returns mockk {
                io.mockk.every { rootViewNode } returns root
            }
        }

        val scanned = scanner.scanAllEditableNodes(structure)
        assertEquals(listOf(visibleChildId), scanned.map { it.autofillId })
        assertEquals(220, scanned.single().width)
        assertEquals(50, scanned.single().height)
        assertEquals(0.9f, scanned.single().alpha)
        assertEquals(0, scanned.single().windowIndex)
        assertEquals("com.android.chrome", scanned.single().appPackage)
    }
}
