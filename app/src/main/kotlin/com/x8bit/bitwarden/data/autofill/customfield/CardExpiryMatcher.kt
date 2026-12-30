package com.x8bit.bitwarden.data.autofill.customfield

import android.text.InputType
import android.view.View
import com.x8bit.bitwarden.data.autofill.parser.AutofillScannedNode
import javax.inject.Inject

/**
 * Maps a focused editable node to a [CardExpiryFormat] when the field is a card expiry
 * field (`cc-exp`, `cc_exp`, "Card expiration", MM/YY hint, ...).
 *
 * Upstream Card partition claims card number/name/csc on many forms but leaves a combined
 * `cc-exp` field unclaimed (Chrome test form, 2026-12-28), and IdentityFieldMatcher
 * hard-rejects card fields -- so expiry fell through both. This matcher is deliberately
 * narrow: expiry semantics only, never card number, cardholder name, or security code.
 */
class CardExpiryMatcher @Inject constructor() {

    fun match(node: AutofillScannedNode): CardExpiryFormat? {
        if (!node.isEditable || !node.isVisible || !node.isEnabled) return null
        if (node.htmlTag?.equals("textarea", ignoreCase = true) == true) return null
        val htmlType = node.htmlAttribute("type")?.lowercase()
        if (htmlType != null && htmlType in REJECTED_HTML_TYPES) return null
        if (node.inputType != InputType.TYPE_NULL) {
            val typeClass = node.inputType and InputType.TYPE_MASK_CLASS
            if (typeClass == InputType.TYPE_CLASS_TEXT) {
                val variation = node.inputType and InputType.TYPE_MASK_VARIATION
                if (variation in REJECTED_TEXT_VARIATIONS) return null
            }
            if (typeClass == InputType.TYPE_CLASS_NUMBER) {
                val variation = node.inputType and InputType.TYPE_MASK_VARIATION
                if (variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD) return null
            }
        }

        // Tier 1: HTML autocomplete tokens (WHATWG).
        node.htmlAttribute("autocomplete")?.lowercase()?.split(WHITESPACE_REGEX)?.forEach { token ->
            when (token) {
                "cc-exp" -> return combinedFormat(node)
                "cc-exp-month" -> return CardExpiryFormat.MONTH_MM
                "cc-exp-year" -> return yearFormat(node)
            }
        }

        // Tier 2: Android autofill hints (also what Chrome synthesizes from autocomplete).
        // Compare case-insensitively because Android's constants are camelCase (B12).
        for (rawHint in node.autofillHints) {
            val hint = rawHint.trim()
            when {
                hint.equals(View.AUTOFILL_HINT_CREDIT_CARD_EXPIRATION_DATE, ignoreCase = true) ||
                    hint.equals("cc-exp", ignoreCase = true) ->
                    return combinedFormat(node)
                hint.equals(View.AUTOFILL_HINT_CREDIT_CARD_EXPIRATION_MONTH, ignoreCase = true) ||
                    hint.equals("cc-exp-month", ignoreCase = true) ->
                    return CardExpiryFormat.MONTH_MM
                hint.equals(View.AUTOFILL_HINT_CREDIT_CARD_EXPIRATION_YEAR, ignoreCase = true) ||
                    hint.equals("cc-exp-year", ignoreCase = true) ->
                    return yearFormat(node)
            }
        }

        // Tier 3: normalized id/name/label signals. Month/year checked before combined so
        // "exp_month" is not swallowed by the broader expiry rule.
        val signals = listOfNotNull(
            node.htmlAttribute("id"),
            node.htmlAttribute("name"),
            node.htmlAttribute("aria-label"),
            node.htmlAttribute("label"),
            node.htmlAttribute("placeholder"),
            node.idEntry?.substringAfterLast('/'),
            node.hint,
            node.contentDescription,
        ).map { normalize(it) }.filter { it.isNotEmpty() }

        // Never expiry: number / name / security code fields.
        if (signals.any { sig -> NON_EXPIRY_BLOCKLIST.any { it.containsMatchIn(sig) } }) {
            return null
        }
        if (signals.any { EXPIRY_MONTH_REGEX.containsMatchIn(it) }) {
            return CardExpiryFormat.MONTH_MM
        }
        if (signals.any { EXPIRY_YEAR_REGEX.containsMatchIn(it) }) {
            return yearFormat(node)
        }
        if (signals.any { EXPIRY_COMBINED_REGEX.containsMatchIn(it) }) {
            return combinedFormat(node)
        }
        // Bare MM/YY (or MM/YYYY) placeholder/hint is expiry semantics on its own.
        val hintSignals = listOfNotNull(node.hint, node.htmlAttribute("placeholder"))
            .map { it.trim().uppercase() }
        if (hintSignals.any { it == "MM/YY" || it == "MM / YY" }) {
            return CardExpiryFormat.COMBINED_MM_YY
        }
        if (hintSignals.any { it == "MM/YYYY" || it == "MM / YYYY" }) {
            return CardExpiryFormat.COMBINED_MM_YYYY
        }
        return null
    }

    private fun combinedFormat(node: AutofillScannedNode): CardExpiryFormat {
        val hints = listOfNotNull(node.hint, node.htmlAttribute("placeholder"))
            .joinToString(" ").uppercase()
        return if ("YYYY" in hints) {
            CardExpiryFormat.COMBINED_MM_YYYY
        } else {
            CardExpiryFormat.COMBINED_MM_YY
        }
    }

    private fun yearFormat(node: AutofillScannedNode): CardExpiryFormat =
        if (node.maxTextLength == 2) CardExpiryFormat.YEAR_YY else CardExpiryFormat.YEAR_YYYY

    private fun normalize(raw: String): String = raw
        .replace(CAMEL_LOWER_UPPER, "$1 $2")
        .lowercase()
        .replace(NON_ALNUM_REGEX, " ")
        .trim()

    private companion object {
        val WHITESPACE_REGEX = Regex("\\s+")
        val NON_ALNUM_REGEX = Regex("[^a-z0-9]+")
        val CAMEL_LOWER_UPPER = Regex("([a-z])([A-Z])")
        val REJECTED_HTML_TYPES = setOf(
            "password", "search", "url", "hidden", "checkbox", "radio", "file",
            "submit", "button", "reset", "image",
        )
        val REJECTED_TEXT_VARIATIONS = setOf(
            InputType.TYPE_TEXT_VARIATION_PASSWORD,
            InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
            InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD,
            InputType.TYPE_TEXT_VARIATION_URI,
        )
        val NON_EXPIRY_BLOCKLIST = listOf(
            Regex("\\bcc\\s+(number|name|csc|cvc|cvv)\\b"),
            Regex("\\bcard\\s+(number|holder|name)\\b"),
            Regex("\\b(security\\s+code|cvv2?|cvc2?|csc2?)\\b"),
            Regex("\\bpassword\\b"),
            Regex("\\b(passport|licen[cs]e|driver|ssn|token|session|years|coupon|promo|offer|warranty|domain|cert|certificate|trial|subscription)\\b"),
        )
        val EXPIRY_MONTH_REGEX =
            Regex("\\b(cc|card)?\\s*(exp|expiry|expiration)\\s*(month|mm)\\b|\\bexp\\s*month\\b")
        val EXPIRY_YEAR_REGEX =
            Regex("\\b(cc|card)?\\s*(exp|expiry|expiration)\\s*(year|yy|yyyy)\\b|\\bexp\\s*year\\b")
        // Require "date" unless prefixed by cc/card (B6), preventing bare "expiry"/"expiration"
        // or "passport expiry" / "years exp" from matching as card expiry.
        val EXPIRY_COMBINED_REGEX = Regex(
            "\\bcc\\s*exp(\\s+date)?\\b|\\bcard\\s+(exp|expiry|expiration)(\\s+date)?\\b|" +
                "\\b(exp|expiry|expiration)\\s+date\\b",
        )
    }
}
