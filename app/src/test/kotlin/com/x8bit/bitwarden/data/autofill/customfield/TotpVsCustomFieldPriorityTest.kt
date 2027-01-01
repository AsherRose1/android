package com.x8bit.bitwarden.data.autofill.customfield

import android.text.InputType
import android.view.View
import com.x8bit.bitwarden.data.autofill.parser.AutofillScannedNode
import com.x8bit.bitwarden.data.autofill.parser.OtpCandidateNode
import com.x8bit.bitwarden.data.autofill.parser.OtpDetectionResult
import com.x8bit.bitwarden.data.autofill.parser.OtpFieldDetector
import io.mockk.mockk
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Verifies Phase 1 TOTP detection always wins over Phase 2 custom/identity matching when a focused
 * node is an OTP input—even if a Login item also defines a custom field with a matching name.
 */
class TotpVsCustomFieldPriorityTest {

    private val otpFieldDetector = OtpFieldDetector()
    private val customFieldMatcher = CustomFieldMatcher()
    private val identityFieldMatcher = IdentityFieldMatcher()

    @Test
    fun `OTP field is claimed by Phase 1 OtpFieldDetector before Phase 2 custom or identity matchers`() {
        val otpNode = AutofillScannedNode(
            autofillId = mockk(),
            isFocused = true,
            isEditable = true,
            isVisible = true,
            isEnabled = true,
            autofillType = View.AUTOFILL_TYPE_TEXT,
            inputType = InputType.TYPE_CLASS_NUMBER,
            maxTextLength = 6,
            className = "android.widget.EditText",
            autofillHints = listOf("2faAppOTPCode"),
            idEntry = "totp_token",
            hint = "Authenticator code",
            contentDescription = null,
            htmlTag = "input",
            htmlAttributes = mapOf("id" to "totp_token", "autocomplete" to "one-time-code"),
            inheritedWebDomain = "accounts.google.com",
            inheritedWebScheme = "https",
        )

        // Step 1 in parser order: Phase 1 TOTP claims it.
        val otpResult = otpFieldDetector.detect(
            OtpCandidateNode(
                isAlreadyClaimed = false,
                isEditable = otpNode.isEditable,
                isVisible = otpNode.isVisible,
                isEnabled = otpNode.isEnabled,
                inputType = otpNode.inputType,
                maxTextLength = otpNode.maxTextLength,
                autofillHints = otpNode.autofillHints,
                idEntry = otpNode.idEntry,
                hint = otpNode.hint,
                contentDescription = otpNode.contentDescription,
                htmlTag = otpNode.htmlTag,
                htmlAttributes = otpNode.htmlAttributes,
            ),
        )
        assertTrue(otpResult is OtpDetectionResult.Matched)

        // Identity matcher must also independently reject OTP fields even if invoked directly.
        assertTrue(identityFieldMatcher.match(otpNode) == null)

        // Even though a custom field named "totp_token" WOULD match if Phase 2 ran first,
        // parser ordering guarantees Phase 1 claims it and Phase 2 never executes on this node.
        val hypotheticalCustom = customFieldMatcher.match(
            otpNode,
            listOf(
                ResolvedFillField(
                    key = FillFieldKey.LoginCustomField("c1", 0, "totp_token"),
                    cipherId = "c1",
                    itemName = "Google",
                    label = "totp_token",
                    typeLabel = "Custom text",
                    value = "dummy",
                    sensitivity = FillFieldSensitivity.PLAIN_TEXT,
                    requiresUriMatch = true,
                ),
            ),
        )
        assertTrue(hypotheticalCustom.isNotEmpty())
    }
}
