package com.x8bit.bitwarden.data.autofill.parser

import android.text.InputType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

class OtpFieldDetectorTest {

    private val detector = OtpFieldDetector()

    private fun baseNode(
        isEditable: Boolean = true,
        isVisible: Boolean = true,
        isEnabled: Boolean = true,
        isAlreadyClaimed: Boolean = false,
        inputType: Int = InputType.TYPE_CLASS_TEXT,
        maxTextLength: Int = -1,
        autofillHints: List<String> = emptyList(),
        idEntry: String? = null,
        hint: String? = null,
        contentDescription: String? = null,
        htmlTag: String? = null,
        htmlAttributes: Map<String, String> = emptyMap(),
    ) = OtpCandidateNode(
        isEditable = isEditable,
        isVisible = isVisible,
        isEnabled = isEnabled,
        isAlreadyClaimed = isAlreadyClaimed,
        inputType = inputType,
        maxTextLength = maxTextLength,
        autofillHints = autofillHints,
        idEntry = idEntry,
        hint = hint,
        contentDescription = contentDescription,
        htmlTag = htmlTag,
        htmlAttributes = htmlAttributes,
    )

    // --- Pre-filter rejections ---

    @Test
    fun `rejects non-editable, invisible, disabled, or already claimed views`() {
        val hint = listOf("2faAppOTPCode")
        assertEquals(OtpDetectionResult.NotOtp, detector.detect(baseNode(isEditable = false, autofillHints = hint)))
        assertEquals(OtpDetectionResult.NotOtp, detector.detect(baseNode(isVisible = false, autofillHints = hint)))
        assertEquals(OtpDetectionResult.NotOtp, detector.detect(baseNode(isEnabled = false, autofillHints = hint)))
        assertEquals(OtpDetectionResult.NotOtp, detector.detect(baseNode(isAlreadyClaimed = true, autofillHints = hint)))
    }

    @Test
    fun `rejects single-character segmented box in Phase 1`() {
        val node = baseNode(autofillHints = listOf("smsOTPCode1"), maxTextLength = 1)
        assertEquals(OtpDetectionResult.NotOtp, detector.detect(node))
    }

    @ParameterizedTest
    @ValueSource(
        ints = [
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE,
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS,
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI,
            InputType.TYPE_CLASS_DATETIME,
        ],
    )
    fun `rejects disallowed Android inputTypes even with explicit OTP hint`(inputType: Int) {
        val node = baseNode(inputType = inputType, autofillHints = listOf("2faAppOTPCode"))
        assertEquals(OtpDetectionResult.NotOtp, detector.detect(node))
    }

    @ParameterizedTest
    @ValueSource(strings = ["email", "url", "date", "datetime-local", "search"])
    fun `rejects disallowed HTML input types`(htmlType: String) {
        val node = baseNode(
            htmlTag = "input",
            htmlAttributes = mapOf("type" to htmlType, "autocomplete" to "one-time-code"),
        )
        assertEquals(OtpDetectionResult.NotOtp, detector.detect(node))
    }

    // --- Tier 1: Explicit hints ---

    @ParameterizedTest
    @ValueSource(
        strings = [
            "2faAppOTPCode",
            "smsOTPCode",
            "emailOTPCode",
            "one-time-code",
            "smsOTPCode1",
            "smsOTPCode6",
        ],
    )
    fun `matches Tier 1 explicit Android autofill hints`(hint: String) {
        val result = detector.detect(baseNode(autofillHints = listOf(hint)))
        assertEquals(OtpDetectionResult.Matched(OtpDetectionTier.EXPLICIT_HINT), result)
    }

    @Test
    fun `matches Tier 1 HTML autocomplete one-time-code including multi-token values`() {
        val result = detector.detect(
            baseNode(
                htmlTag = "input",
                htmlAttributes = mapOf("autocomplete" to "section-login one-time-code"),
            ),
        )
        assertEquals(OtpDetectionResult.Matched(OtpDetectionTier.EXPLICIT_HINT), result)
    }

    // --- Tier 2: Positive heuristics ---

    @ParameterizedTest
    @ValueSource(
        strings = [
            "totp_input",
            "etOtpCode",
            "one-time-password",
            "input_2fa",
            "mfaToken",
            "authenticator_code",
            "verificationCode",
            "authCode",
            "passcode",
            "twoFactorCode",
        ],
    )
    fun `matches Tier 2 heuristic positive signals`(signal: String) {
        val result = detector.detect(baseNode(idEntry = signal))
        assertEquals(OtpDetectionResult.Matched(OtpDetectionTier.HEURISTIC), result)
    }

    @Test
    fun `rejects card cc-star autocomplete, credit card hints, and bare security code (S3)`() {
        val traps = listOf(
            baseNode(htmlTag = "input", htmlAttributes = mapOf("name" to "securityCode", "autocomplete" to "cc-csc")),
            baseNode(htmlTag = "input", htmlAttributes = mapOf("name" to "securityCode", "autocomplete" to "cc-csc one-time-code")),
            baseNode(htmlTag = "input", htmlAttributes = mapOf("autocomplete" to "cc-number")),
            baseNode(htmlTag = "input", htmlAttributes = mapOf("autocomplete" to "cc-exp")),
            baseNode(htmlTag = "input", htmlAttributes = mapOf("autocomplete" to "cc-exp-month")),
            baseNode(htmlTag = "input", htmlAttributes = mapOf("autocomplete" to "cc-exp-year")),
            baseNode(autofillHints = listOf("creditCardSecurityCode", "one-time-code")),
            baseNode(autofillHints = listOf("cc-csc")),
            baseNode(idEntry = "security_code_field"),
            baseNode(htmlTag = "input", htmlAttributes = mapOf("name" to "securityCode")),
            baseNode(idEntry = "cvv2"),
            baseNode(idEntry = "cvc2"),
            baseNode(idEntry = "csc2"),
        )
        traps.forEach { trap ->
            assertEquals(OtpDetectionResult.NotOtp, detector.detect(trap))
        }
    }

    @Test
    fun `rejects single-character HTML maxlength segmented OTP box (B14)`() {
        val node = baseNode(
            htmlTag = "input",
            htmlAttributes = mapOf(
                "autocomplete" to "one-time-code",
                "maxlength" to "1",
                "inputmode" to "numeric",
            ),
        )
        assertEquals(OtpDetectionResult.NotOtp, detector.detect(node))
    }

    @Test
    fun `matches Tier 2 heuristic from HTML aria-label and placeholder`() {
        val result = detector.detect(
            baseNode(
                htmlAttributes = mapOf("aria-label" to "Enter verification code"),
            ),
        )
        assertEquals(OtpDetectionResult.Matched(OtpDetectionTier.HEURISTIC), result)
    }

    // --- Tier 2: Negative blocklist traps (must hard-reject every single one) ---

    @ParameterizedTest
    @ValueSource(
        strings = [
            "zip_code",
            "postalCode",
            "card_cvv_code",
            "cvc_security_code",
            "card_verification_code",
            "phone_verification_code",
            "tel_code",
            "ssn_code",
            "coupon_code",
            "promoCode",
            "captcha_code",
            "search_code",
            "amount_otp",
            "price_code",
            "quantity_code",
            "year_code",
            "month_code",
            "day_code",
            "birth_code",
            "dob_code",
            "routing_code",
            "iban_code",
            "account_number_code",
            "accountNumberVerification",
        ],
    )
    fun `hard-rejects every blocklist trap even when paired with OTP or code keywords`(trap: String) {
        val node = baseNode(
            idEntry = trap,
            inputType = InputType.TYPE_CLASS_NUMBER,
            maxTextLength = 6,
        )
        assertEquals(OtpDetectionResult.NotOtp, detector.detect(node))
    }

    // --- Tier 2: Bare "code" rule ---

    @Test
    fun `bare code matches only with maxLength 6 to 8 and numeric input`() {
        val numericAndroid = baseNode(
            hint = "Enter code",
            inputType = InputType.TYPE_CLASS_NUMBER,
            maxTextLength = 6,
        )
        assertEquals(
            OtpDetectionResult.Matched(OtpDetectionTier.HEURISTIC_BARE_CODE),
            detector.detect(numericAndroid),
        )

        val numericHtml = baseNode(
            htmlAttributes = mapOf(
                "placeholder" to "Code",
                "inputmode" to "numeric",
                "maxlength" to "8",
            ),
        )
        assertEquals(
            OtpDetectionResult.Matched(OtpDetectionTier.HEURISTIC_BARE_CODE),
            detector.detect(numericHtml),
        )
    }

    @Test
    fun `bare code rejects non-numeric or out-of-range maxLength`() {
        val nonNumeric = baseNode(
            hint = "Enter code",
            inputType = InputType.TYPE_CLASS_TEXT,
            maxTextLength = 6,
        )
        val tooShort = baseNode(
            hint = "Enter code",
            inputType = InputType.TYPE_CLASS_NUMBER,
            maxTextLength = 4,
        )
        val tooLong = baseNode(
            hint = "Enter code",
            inputType = InputType.TYPE_CLASS_NUMBER,
            maxTextLength = 12,
        )
        val unsetLength = baseNode(
            hint = "Enter code",
            inputType = InputType.TYPE_CLASS_NUMBER,
            maxTextLength = -1,
        )
        assertEquals(OtpDetectionResult.NotOtp, detector.detect(nonNumeric))
        assertEquals(OtpDetectionResult.NotOtp, detector.detect(tooShort))
        assertEquals(OtpDetectionResult.NotOtp, detector.detect(tooLong))
        assertEquals(OtpDetectionResult.NotOtp, detector.detect(unsetLength))
    }

    // --- Soft tel/phone rejection (Google totpPin regression) ---

    @Test
    fun `matches Google tel totpPin field as heuristic`() {
        val node = baseNode(
            htmlTag = "input",
            htmlAttributes = mapOf(
                "type" to "tel",
                "name" to "totpPin",
                "id" to "totpPin",
                "aria-label" to "Enter code",
                "autocomplete" to "off",
            ),
        )
        assertEquals(OtpDetectionResult.Matched(OtpDetectionTier.HEURISTIC), detector.detect(node))
    }

    @Test
    fun `tel with explicit one-time-code matches explicit hint`() {
        val node = baseNode(
            htmlTag = "input",
            htmlAttributes = mapOf("type" to "tel", "autocomplete" to "one-time-code"),
        )
        assertEquals(OtpDetectionResult.Matched(OtpDetectionTier.EXPLICIT_HINT), detector.detect(node))
    }

    @Test
    fun `phone input class with totpPin matches heuristic`() {
        val node = baseNode(inputType = InputType.TYPE_CLASS_PHONE, idEntry = "totpPin")
        assertEquals(OtpDetectionResult.Matched(OtpDetectionTier.HEURISTIC), detector.detect(node))
    }

    @Test
    fun `tel traps stay rejected`() {
        // Blocklisted phone field.
        assertEquals(
            OtpDetectionResult.NotOtp,
            detector.detect(
                baseNode(htmlTag = "input", htmlAttributes = mapOf("type" to "tel", "name" to "phone")),
            ),
        )
        // Bare "code" on tel: soft rejection vetoes weak tier even when numeric/length fit.
        assertEquals(
            OtpDetectionResult.NotOtp,
            detector.detect(
                baseNode(
                    htmlTag = "input",
                    htmlAttributes = mapOf(
                        "type" to "tel",
                        "aria-label" to "Enter code",
                        "maxlength" to "6",
                        "inputmode" to "numeric",
                    ),
                ),
            ),
        )
        // Search remains a hard rejection.
        assertEquals(
            OtpDetectionResult.NotOtp,
            detector.detect(
                baseNode(
                    htmlTag = "input",
                    htmlAttributes = mapOf("type" to "search", "name" to "verification_code"),
                ),
            ),
        )
    }

    @Test
    fun `password guard rejects password fields even with OTP identifiers`() {
        assertEquals(
            OtpDetectionResult.NotOtp,
            detector.detect(
                baseNode(htmlTag = "input", htmlAttributes = mapOf("type" to "password", "name" to "totpPin")),
            ),
        )
        assertEquals(
            OtpDetectionResult.NotOtp,
            detector.detect(
                baseNode(
                    inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
                    autofillHints = listOf("2faAppOTPCode"),
                ),
            ),
        )
        assertEquals(
            OtpDetectionResult.NotOtp,
            detector.detect(
                baseNode(
                    htmlTag = "input",
                    htmlAttributes = mapOf("autocomplete" to "current-password", "name" to "totpPin"),
                ),
            ),
        )
    }
}
