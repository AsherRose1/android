package com.x8bit.bitwarden.data.autofill.customfield

import android.text.InputType
import android.view.View
import androidx.autofill.HintConstants
import com.x8bit.bitwarden.data.autofill.parser.AutofillScannedNode
import io.mockk.mockk
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource

class IdentityFieldMatcherTest {

    private val matcher = IdentityFieldMatcher()

    private fun node(
        isEditable: Boolean = true,
        isVisible: Boolean = true,
        isEnabled: Boolean = true,
        inputType: Int = InputType.TYPE_CLASS_TEXT,
        autofillHints: List<String> = emptyList(),
        idEntry: String? = null,
        hint: String? = null,
        contentDescription: String? = null,
        htmlTag: String? = "input",
        htmlAttributes: Map<String, String> = emptyMap(),
    ) = AutofillScannedNode(
        autofillId = mockk(),
        isFocused = true,
        isEditable = isEditable,
        isVisible = isVisible,
        isEnabled = isEnabled,
        autofillType = View.AUTOFILL_TYPE_TEXT,
        inputType = inputType,
        maxTextLength = -1,
        className = "android.widget.EditText",
        autofillHints = autofillHints,
        idEntry = idEntry,
        hint = hint,
        contentDescription = contentDescription,
        htmlTag = htmlTag,
        htmlAttributes = htmlAttributes,
        inheritedWebDomain = "shop.example.com",
        inheritedWebScheme = "https",
    )

    @ParameterizedTest
    @CsvSource(
        "given-name, FIRST_NAME",
        "additional-name, MIDDLE_NAME",
        "family-name, LAST_NAME",
        "name, FULL_NAME",
        "organization, COMPANY",
        "email, EMAIL",
        "tel, PHONE",
        "username, USERNAME",
        "address-line1, ADDRESS_1",
        "address-line2, ADDRESS_2",
        "address-line3, ADDRESS_3",
        "street-address, FULL_ADDRESS",
        "address-level2, CITY",
        "address-level1, STATE",
        "postal-code, POSTAL_CODE",
        "country-name, COUNTRY",
    )
    fun `matches standard HTML autocomplete tokens`(
        autocomplete: String,
        expectedKind: IdentityFieldKind,
    ) {
        val result = matcher.match(
            node(htmlAttributes = mapOf("autocomplete" to "shipping $autocomplete")),
        )
        assertEquals(expectedKind, result)
    }

    @Test
    fun `matches Android HintConstants autofill hints`() {
        assertEquals(
            IdentityFieldKind.FIRST_NAME,
            matcher.match(node(autofillHints = listOf(HintConstants.AUTOFILL_HINT_PERSON_NAME_GIVEN))),
        )
        assertEquals(
            IdentityFieldKind.POSTAL_CODE,
            matcher.match(node(autofillHints = listOf(HintConstants.AUTOFILL_HINT_POSTAL_CODE))),
        )
        assertEquals(
            IdentityFieldKind.CITY,
            matcher.match(node(autofillHints = listOf(HintConstants.AUTOFILL_HINT_POSTAL_ADDRESS_LOCALITY))),
        )
    }

    @ParameterizedTest
    @CsvSource(
        "firstNameInput, FIRST_NAME",
        "et_last_name, LAST_NAME",
        "billing_postal_code, POSTAL_CODE",
        "shipping_city, CITY",
        "company_name, COMPANY",
        "addressLine2, ADDRESS_2",
        "phone_number, PHONE",
    )
    fun `matches normalized native and HTML field names`(
        idEntry: String,
        expectedKind: IdentityFieldKind,
    ) {
        assertEquals(expectedKind, matcher.match(node(idEntry = idEntry)))
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "ssn",
            "social_security_number",
            "passport_number",
            "drivers_license",
            "license_number",
            "tax_id",
            "credit_card_number",
            "cardholder_name",
            "cvv",
            "password",
            "totp_code",
            "one_time_code",
            "search_city",
            "captcha_input",
            "promo_code",
        ],
    )
    fun `hard-rejects sensitive IDs payment auth OTP search and captcha traps`(trap: String) {
        assertNull(matcher.match(node(idEntry = trap)))
        assertNull(matcher.match(node(htmlAttributes = mapOf("name" to trap, "autocomplete" to "name"))))
    }

    @Test
    fun `rejects password inputType and multiline textarea`() {
        val passwordField = node(
            idEntry = "first_name",
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
        )
        val textarea = node(
            idEntry = "street_address",
            htmlTag = "textarea",
        )
        assertNull(matcher.match(passwordField))
        assertNull(matcher.match(textarea))
    }

    @Test
    fun `rejects tel and TYPE_CLASS_PHONE fallbacks on non-phone fields (S4)`() {
        val traps = listOf(
            node(htmlAttributes = mapOf("type" to "tel", "name" to "cardnumber")),
            node(htmlAttributes = mapOf("type" to "tel", "name" to "ccnum")),
            node(htmlAttributes = mapOf("type" to "tel", "name" to "exp-date", "autocomplete" to "cc-exp")),
            node(htmlAttributes = mapOf("type" to "tel", "name" to "securityCode")),
            node(htmlAttributes = mapOf("type" to "tel", "name" to "code", "maxlength" to "6")),
            node(htmlAttributes = mapOf("type" to "tel", "name" to "accountNumber")),
            node(htmlAttributes = mapOf("type" to "tel")),
            node(inputType = InputType.TYPE_CLASS_PHONE, idEntry = "generic_input"),
            node(idEntry = "phone_country_code"),
            node(htmlAttributes = mapOf("aria-label" to "Email verification code")),
            node(htmlAttributes = mapOf("autocomplete" to "cc-number", "name" to "phone")),
        )
        traps.forEach { assertNull(matcher.match(it)) }
    }

    @ParameterizedTest
    @CsvSource(
        "address-line1, ADDRESS_1",
        "address-line2, ADDRESS_2",
        "address-level2, CITY",
        "address-level1, STATE",
        "postal-code, POSTAL_CODE",
        "country-name, COUNTRY",
        "tel, PHONE",
        "email, EMAIL",
        "shipping address-line1, ADDRESS_1",
        "billing postal-code, POSTAL_CODE",
    )
    fun `matches Chrome FormData W3C autocomplete tokens placed in autofillHints`(
        hintToken: String,
        expectedKind: IdentityFieldKind,
    ) {
        val result = matcher.match(
            node(
                autofillHints = listOf(hintToken),
                htmlAttributes = mapOf("name" to "field_opaque_1", "type" to "text"),
            ),
        )
        assertEquals(expectedKind, result)
    }

    @Test
    fun `matches Chrome htmlInfo label attribute and still enforces rejection blocklist on label`() {
        assertEquals(
            IdentityFieldKind.ADDRESS_1,
            matcher.match(node(htmlAttributes = mapOf("name" to "f_1", "label" to "Street Address"))),
        )
        assertEquals(
            IdentityFieldKind.CITY,
            matcher.match(node(htmlAttributes = mapOf("name" to "f_2", "label" to "City"))),
        )
        assertEquals(
            IdentityFieldKind.POSTAL_CODE,
            matcher.match(node(htmlAttributes = mapOf("name" to "f_3", "label" to "Postal Code"))),
        )
        assertEquals(
            IdentityFieldKind.PHONE,
            matcher.match(node(htmlAttributes = mapOf("name" to "f_4", "label" to "Phone Number"))),
        )
        assertNull(
            matcher.match(
                node(
                    autofillHints = listOf("postal-code"),
                    htmlAttributes = mapOf("name" to "f_5", "label" to "Social Security Number"),
                ),
            ),
        )
        assertNull(
            matcher.match(
                node(
                    autofillHints = listOf("tel"),
                    htmlAttributes = mapOf("name" to "f_6", "label" to "Credit Card Number"),
                ),
            ),
        )
    }

    @Test
    fun `matches Android View AUTOFILL_HINT_PHONE and tel name synonyms while keeping bare type=tel rejected`() {
        assertEquals(
            IdentityFieldKind.PHONE,
            matcher.match(
                node(
                    autofillHints = listOf("phone"),
                    htmlAttributes = mapOf("name" to "f_opaque", "type" to "tel"),
                ),
            ),
        )
        assertEquals(
            IdentityFieldKind.PHONE,
            matcher.match(
                node(
                    htmlAttributes = mapOf("name" to "tel", "type" to "tel"),
                ),
            ),
        )
        assertEquals(
            IdentityFieldKind.PHONE,
            matcher.match(
                node(
                    htmlAttributes = mapOf("id" to "user_tel_number", "type" to "tel"),
                ),
            ),
        )
        // Bare type="tel" with no phone/tel hint or label still rejected (S4).
        assertNull(
            matcher.match(
                node(htmlAttributes = mapOf("name" to "f_opaque", "type" to "tel")),
            ),
        )
    }

    @Test
    fun `matches split tel-local phone and placeholder-only email while rejecting country code and select-one`() {
        // Split country/phone: local phone field matches PHONE; country code stays rejected.
        assertEquals(
            IdentityFieldKind.PHONE,
            matcher.match(
                node(
                    autofillHints = listOf("tel-local"),
                    htmlAttributes = mapOf("name" to "f_local", "type" to "tel"),
                ),
            ),
        )
        assertNull(
            matcher.match(
                node(
                    autofillHints = listOf("tel-country-code"),
                    htmlAttributes = mapOf("name" to "country_code", "type" to "tel"),
                ),
            ),
        )
        // Placeholder-only email (example address like "you@example.com") matches EMAIL.
        assertEquals(
            IdentityFieldKind.EMAIL,
            matcher.match(
                node(
                    htmlAttributes = mapOf(
                        "name" to "f_opaque",
                        "type" to "text",
                        "placeholder" to "you@example.com",
                    ),
                ),
            ),
        )
        // select-one dropdown is rejected.
        assertNull(
            matcher.match(
                node(
                    htmlTag = "select",
                    htmlAttributes = mapOf("name" to "country", "type" to "select-one"),
                ),
            ),
        )
    }
}
