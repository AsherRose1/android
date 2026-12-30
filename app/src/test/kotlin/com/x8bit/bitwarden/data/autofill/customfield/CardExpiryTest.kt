package com.x8bit.bitwarden.data.autofill.customfield

import android.text.InputType
import android.view.View
import android.view.autofill.AutofillId
import com.bitwarden.vault.CardView
import com.bitwarden.vault.CipherRepromptType
import com.bitwarden.vault.CipherType
import com.bitwarden.vault.CipherView
import com.x8bit.bitwarden.data.autofill.parser.AutofillScannedNode
import io.mockk.every
import io.mockk.mockk
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class CardExpiryTest {

    private val matcher = CardExpiryMatcher()
    private val resolver = CardExpiryFieldResolver()

    private fun node(
        htmlAttributes: Map<String, String> = emptyMap(),
        autofillHints: List<String> = emptyList(),
        hint: String? = null,
        maxTextLength: Int = -1,
    ) = AutofillScannedNode(
        autofillId = mockk<AutofillId>(),
        isFocused = true,
        isEditable = true,
        isVisible = true,
        isEnabled = true,
        autofillType = View.AUTOFILL_TYPE_TEXT,
        inputType = InputType.TYPE_CLASS_TEXT,
        maxTextLength = maxTextLength,
        className = null,
        autofillHints = autofillHints,
        idEntry = null,
        hint = hint,
        contentDescription = null,
        htmlTag = "input",
        htmlAttributes = htmlAttributes,
        inheritedWebDomain = "formfillerapp.com",
        inheritedWebScheme = "https",
    )

    @Test
    fun `Chrome test form cc_exp with MM YY hint is combined MM YY`() {
        assertEquals(
            CardExpiryFormat.COMBINED_MM_YY,
            matcher.match(
                node(
                    htmlAttributes = mapOf("name" to "cc_exp", "type" to "text", "id" to "cc_exp"),
                    autofillHints = listOf("cc-exp"),
                    hint = "MM/YY",
                ),
            ),
        )
    }

    @Test
    fun `autocomplete month and year tokens map to split formats`() {
        assertEquals(
            CardExpiryFormat.MONTH_MM,
            matcher.match(node(htmlAttributes = mapOf("autocomplete" to "cc-exp-month"))),
        )
        assertEquals(
            CardExpiryFormat.YEAR_YYYY,
            matcher.match(node(htmlAttributes = mapOf("autocomplete" to "cc-exp-year"))),
        )
        assertEquals(
            CardExpiryFormat.YEAR_YY,
            matcher.match(
                node(
                    htmlAttributes = mapOf("autocomplete" to "cc-exp-year"),
                    maxTextLength = 2,
                ),
            ),
        )
        assertEquals(
            CardExpiryFormat.COMBINED_MM_YYYY,
            matcher.match(
                node(
                    htmlAttributes = mapOf("autocomplete" to "cc-exp"),
                    hint = "MM/YYYY",
                ),
            ),
        )
    }

    @Test
    fun `named exp month and expiry date fields match, card number and csc do not`() {
        assertEquals(
            CardExpiryFormat.MONTH_MM,
            matcher.match(node(htmlAttributes = mapOf("name" to "exp_month", "type" to "text"))),
        )
        assertEquals(
            CardExpiryFormat.COMBINED_MM_YY,
            matcher.match(node(htmlAttributes = mapOf("name" to "card_expiry", "type" to "text"))),
        )
        assertNull(
            matcher.match(
                node(
                    htmlAttributes = mapOf("name" to "cc_number", "type" to "text"),
                    autofillHints = listOf("cc-number"),
                ),
            ),
        )
        assertNull(
            matcher.match(
                node(
                    htmlAttributes = mapOf("name" to "cc_csc", "type" to "text"),
                    autofillHints = listOf("cc-csc"),
                ),
            ),
        )
        assertNull(
            matcher.match(node(htmlAttributes = mapOf("name" to "email", "type" to "email"))),
        )
    }

    @Test
    fun `renderExpiry formats MMYY and MMYYYY without slash and rejects garbage`() {
        assertEquals(
            "0327",
            CardExpiryFieldResolver.renderExpiry("3", "2027", CardExpiryFormat.COMBINED_MM_YY),
        )
        assertEquals(
            "032027",
            CardExpiryFieldResolver.renderExpiry("03", "27", CardExpiryFormat.COMBINED_MM_YYYY),
        )
        assertEquals(
            "03",
            CardExpiryFieldResolver.renderExpiry("3", null, CardExpiryFormat.MONTH_MM),
        )
        assertEquals(
            "2027",
            CardExpiryFieldResolver.renderExpiry(null, "27", CardExpiryFormat.YEAR_YYYY),
        )
        assertEquals(
            "27",
            CardExpiryFieldResolver.renderExpiry(null, "2027", CardExpiryFormat.YEAR_YY),
        )
        assertNull(CardExpiryFieldResolver.renderExpiry("13", "2027", CardExpiryFormat.COMBINED_MM_YY))
        assertNull(CardExpiryFieldResolver.renderExpiry("", "", CardExpiryFormat.COMBINED_MM_YY))
        assertNull(CardExpiryFieldResolver.renderExpiry("3", "abc", CardExpiryFormat.COMBINED_MM_YY))
    }

    @Test
    fun `resolver returns expiry only and excludes reprompt cards`() {
        fun cardCipher(reprompt: CipherRepromptType): CipherView {
            val card = mockk<CardView>(relaxed = true) {
                every { this@mockk.expMonth } returns "3"
                every { this@mockk.expYear } returns "2027"
            }
            return mockk(relaxed = true) {
                every { this@mockk.id } returns "card-1"
                every { this@mockk.name } returns "Visa"
                every { this@mockk.type } returns CipherType.CARD
                every { this@mockk.deletedDate } returns null
                every { this@mockk.archivedDate } returns null
                every { this@mockk.reprompt } returns reprompt
                every { this@mockk.card } returns card
            }
        }
        val field = resolver.resolveCardExpiry(
            cardCipher(CipherRepromptType.NONE),
            CardExpiryFormat.COMBINED_MM_YY,
        )
        assertEquals("0327", field?.value)
        assertEquals("Card expiry", field?.label)
        assertNull(
            resolver.resolveCardExpiry(
                cardCipher(CipherRepromptType.PASSWORD),
                CardExpiryFormat.COMBINED_MM_YY,
            ),
        )
    }

    @Test
    fun `rejects bare expiry and non-card document expiry fields (B6)`() {
        listOf(
            "passport_expiry",
            "license_expiration",
            "years_exp",
            "token-expiry",
            "expiry",
            "expiration",
            "passport_expiration_date",
        ).forEach { name ->
            assertNull(matcher.match(node(htmlAttributes = mapOf("name" to name))))
        }
    }

    @Test
    fun `matches camelCase Android credit card expiry hints (B12)`() {
        assertEquals(
            CardExpiryFormat.COMBINED_MM_YY,
            matcher.match(node(autofillHints = listOf(View.AUTOFILL_HINT_CREDIT_CARD_EXPIRATION_DATE))),
        )
        assertEquals(
            CardExpiryFormat.MONTH_MM,
            matcher.match(node(autofillHints = listOf(View.AUTOFILL_HINT_CREDIT_CARD_EXPIRATION_MONTH))),
        )
        assertEquals(
            CardExpiryFormat.YEAR_YYYY,
            matcher.match(node(autofillHints = listOf(View.AUTOFILL_HINT_CREDIT_CARD_EXPIRATION_YEAR))),
        )
    }

    @Test
    fun `excludes archived card ciphers (S10)`() {
        val card = mockk<CardView>(relaxed = true) {
            every { expMonth } returns "3"
            every { expYear } returns "2027"
        }
        val archived = mockk<CipherView>(relaxed = true) {
            every { id } returns "card-archived"
            every { name } returns "Old Visa"
            every { type } returns CipherType.CARD
            every { deletedDate } returns null
            every { archivedDate } returns java.time.Instant.now()
            every { reprompt } returns CipherRepromptType.NONE
            every { this@mockk.card } returns card
        }
        assertNull(resolver.resolveCardExpiry(archived, CardExpiryFormat.COMBINED_MM_YY))
    }

    @Test
    fun `matches Chrome W3C cc-exp autofillHints in Tier 2 and htmlInfo label in Tier 3`() {
        assertEquals(
            CardExpiryFormat.COMBINED_MM_YY,
            matcher.match(node(autofillHints = listOf("cc-exp"))),
        )
        assertEquals(
            CardExpiryFormat.MONTH_MM,
            matcher.match(node(autofillHints = listOf("cc-exp-month"))),
        )
        assertEquals(
            CardExpiryFormat.YEAR_YYYY,
            matcher.match(node(autofillHints = listOf("cc-exp-year"))),
        )
        assertEquals(
            CardExpiryFormat.COMBINED_MM_YY,
            matcher.match(node(htmlAttributes = mapOf("type" to "text", "label" to "Card expiration date"))),
        )
        assertEquals(
            CardExpiryFormat.MONTH_MM,
            matcher.match(node(htmlAttributes = mapOf("type" to "text", "label" to "Exp month"))),
        )
    }
}
