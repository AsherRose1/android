package com.x8bit.bitwarden.data.autofill.customfield

import javax.inject.Inject

import android.text.InputType
import androidx.autofill.HintConstants
import com.x8bit.bitwarden.data.autofill.parser.AutofillScannedNode

/**
 * Maps an unclaimed, editable [AutofillScannedNode] to an [IdentityFieldKind] using:
 * 1. Explicit HTML `autocomplete` tokens (WHATWG standard vocabulary)
 * 2. Explicit Android `autofillHints` (`androidx.autofill.HintConstants`)
 * 3. Normalized HTML `id`/`name`/`aria-label`/`placeholder` and native `idEntry`/`hint`/`contentDescription`
 * 4. HTML `<input type="email">` / Android email inputType hints (never `type=tel` or
 *    `TYPE_CLASS_PHONE`, which misclassify card number, expiry, CSC, SMS-code, and account fields).
 *
 * Security invariants:
 * - Hard-rejects SSN, passport, driver's license, tax ID, credit card (`cc-*`), CVV, password,
 *   OTP, search, and captcha fields BEFORE positive matching so sensitive or unrelated inputs are
 *   never auto-offered.
 */
class IdentityFieldMatcher @Inject constructor() {

    fun match(node: AutofillScannedNode): IdentityFieldKind? {
        if (!passesPreFilter(node)) return null

        val rawSignals = collectRawSignals(node)
        val normalizedSignals = rawSignals.map(::normalizeToken).filter { it.isNotEmpty() }

        // Hard-reject sensitive/non-identity concepts across hints, autocomplete, and labels.
        val rawHintTokens = buildList {
            node.autofillHints.forEach { add(it.trim().lowercase()) }
            node.htmlAttribute("autocomplete")
                ?.lowercase()
                ?.split(WHITESPACE_REGEX)
                ?.forEach { add(it.trim()) }
        }
        if (rawHintTokens.any { token ->
                token.startsWith("cc-") ||
                    token.contains("creditcard") ||
                    token.contains("credit_card") ||
                    token.contains("credit-card")
            }
        ) {
            return null
        }
        val allRejectionSources = buildList {
            addAll(normalizedSignals)
            node.autofillHints.forEach { add(normalizeToken(it)) }
            node.htmlAttribute("autocomplete")?.let { add(normalizeToken(it)) }
        }
        if (allRejectionSources.any { sig -> SENSITIVE_OR_NOISY_BLOCKLIST.any { it.containsMatchIn(sig) } }) {
            return null
        }

        // Tier 1: HTML autocomplete tokens (highest semantic fidelity on web/WebView)
        matchHtmlAutocomplete(node.htmlAttribute("autocomplete"))?.let { return it }

        // Tier 2: Android autofillHints
        matchAndroidAutofillHints(node.autofillHints)?.let { return it }

        // Tier 3: Normalized attribute/label synonym table
        for (signal in normalizedSignals) {
            matchNormalizedSynonym(signal)?.let { return it }
        }

        // Tier 3.5: Example-email placeholder/hint (e.g. "you@example.com") when no other signal matched
        matchPlaceholderEmailFallback(node)?.let { return it }

        // Tier 4: Explicit input type fallbacks (email / phone only when no blocklist fired)
        matchInputTypeFallback(node)?.let { return it }

        return null
    }

    private fun passesPreFilter(node: AutofillScannedNode): Boolean {
        if (!node.isEditable || !node.isVisible || !node.isEnabled) return false
        if (node.htmlTag?.equals("textarea", ignoreCase = true) == true) return false

        val htmlType = node.htmlAttribute("type")?.lowercase()
        if (htmlType != null && htmlType in REJECTED_HTML_TYPES) return false

        if (node.inputType != InputType.TYPE_NULL) {
            val typeClass = node.inputType and InputType.TYPE_MASK_CLASS
            if (typeClass == InputType.TYPE_CLASS_DATETIME) return false
            if (typeClass == InputType.TYPE_CLASS_TEXT) {
                val flags = node.inputType and InputType.TYPE_MASK_FLAGS
                if ((flags and InputType.TYPE_TEXT_FLAG_MULTI_LINE) != 0) return false
                val variation = node.inputType and InputType.TYPE_MASK_VARIATION
                if (variation in REJECTED_TEXT_VARIATIONS) return false
            }
            if (typeClass == InputType.TYPE_CLASS_NUMBER) {
                val variation = node.inputType and InputType.TYPE_MASK_VARIATION
                if (variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD) return false
            }
        }
        return true
    }

    private fun matchHtmlAutocomplete(rawAutocomplete: String?): IdentityFieldKind? {
        if (rawAutocomplete.isNullOrBlank()) return null
        val tokens = rawAutocomplete.lowercase().split(WHITESPACE_REGEX)
        for (token in tokens) {
            HTML_AUTOCOMPLETE_MAP[token]?.let { return it }
        }
        return null
    }

    private fun matchAndroidAutofillHints(hints: List<String>): IdentityFieldKind? {
        for (rawHint in hints) {
            val key = rawHint.trim().lowercase()
            ANDROID_HINT_MAP[key]?.let { return it }
            // Chrome's FormData.fillViewStructure() surfaces W3C autocomplete tokens
            // (e.g. "address-line1", "address-level2", "postal-code", "tel", "email",
            // or multi-token "shipping address-line1") verbatim in autofillHints rather
            // than htmlInfo["autocomplete"].
            for (token in key.split(WHITESPACE_REGEX)) {
                HTML_AUTOCOMPLETE_MAP[token]?.let { return it }
            }
        }
        return null
    }

    private fun matchNormalizedSynonym(normalizedSignal: String): IdentityFieldKind? {
        // Exact normalized match first (most precise)
        EXACT_SYNONYM_MAP[normalizedSignal]?.let { return it }

        // Word-boundary regex rules ordered from most specific (first/middle/last/address2)
        // to broader (full name / street address).
        for ((regex, kind) in REGEX_SYNONYM_RULES) {
            if (regex.containsMatchIn(normalizedSignal)) {
                return kind
            }
        }
        return null
    }

    private fun matchPlaceholderEmailFallback(node: AutofillScannedNode): IdentityFieldKind? {
        val candidates = listOfNotNull(
            node.htmlAttribute("placeholder")?.trim(),
            node.hint?.trim(),
        )
        return if (candidates.any { PLACEHOLDER_EMAIL_REGEX.containsMatchIn(it) }) {
            IdentityFieldKind.EMAIL
        } else {
            null
        }
    }

    private fun matchInputTypeFallback(node: AutofillScannedNode): IdentityFieldKind? {
        val htmlType = node.htmlAttribute("type")?.lowercase()
        if (htmlType == "email") return IdentityFieldKind.EMAIL

        if (node.inputType != InputType.TYPE_NULL) {
            val typeClass = node.inputType and InputType.TYPE_MASK_CLASS
            if (typeClass == InputType.TYPE_CLASS_TEXT) {
                val variation = node.inputType and InputType.TYPE_MASK_VARIATION
                if (
                    variation == InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS ||
                    variation == InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS
                ) {
                    return IdentityFieldKind.EMAIL
                }
            }
        }
        return null
    }

    private fun collectRawSignals(node: AutofillScannedNode): List<String> = listOfNotNull(
        node.htmlAttribute("id"),
        node.htmlAttribute("name"),
        node.htmlAttribute("label"),
        node.htmlAttribute("aria-label"),
        node.htmlAttribute("placeholder"),
        node.idEntry?.substringAfterLast('/'),
        node.hint,
        node.contentDescription,
    )

    internal companion object {
        private val WHITESPACE_REGEX = Regex("\\s+")
        private val NON_ALNUM_REGEX = Regex("[^a-z0-9]+")
        private val CAMEL_LOWER_UPPER = Regex("([a-z])([A-Z])")
        private val CAMEL_ACRONYM = Regex("([A-Z]+)([A-Z][a-z])")
        private val PLACEHOLDER_EMAIL_REGEX = Regex("(?i)\\b[a-z0-9._%+-]+@[a-z0-9.-]+\\.[a-z]{2,}\\b")

        private val REJECTED_HTML_TYPES = setOf(
            "password",
            "search",
            "url",
            "date",
            "datetime-local",
            "time",
            "month",
            "week",
            "checkbox",
            "radio",
            "hidden",
            "file",
            "submit",
            "button",
            "select-one",
            "select-multiple",
        )

        private val REJECTED_TEXT_VARIATIONS = setOf(
            InputType.TYPE_TEXT_VARIATION_PASSWORD,
            InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
            InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD,
            InputType.TYPE_TEXT_VARIATION_URI,
        )

        /**
         * Hard-reject list: sensitive IDs (SSN, passport, driver's license) plus payment, auth,
         * OTP, search, and captcha fields that must NEVER receive Identity autofill offers.
         */
        private val SENSITIVE_OR_NOISY_BLOCKLIST = listOf(
            Regex("\\bssn\\b"),
            Regex("\\bsocial\\s+security\\b"),
            Regex("\\bpassport\\b"),
            Regex("\\bdriver\\s*s?\\s+licen[cs]e\\b"),
            Regex("\\blicen[cs]e\\s+number\\b"),
            Regex("\\btax\\s+id\\b"),
            Regex("\\bein\\b"),
            Regex("\\bitin\\b"),
            Regex("\\bnational\\s+id\\b"),
            Regex("\\bpassword\\b"),
            Regex("\\bpasswd\\b"),
            Regex("\\bpasscode\\b"),
            Regex("\\btotp\\b"),
            Regex("\\botp\\b"),
            Regex("\\bone\\s+time\\b"),
            Regex("\\b2fa\\b"),
            Regex("\\bmfa\\b"),
            Regex("\\bcredit\\s+card\\b"),
            Regex("\\bcard\\s+number\\b"),
            Regex("\\bcardnumber\\b"),
            Regex("\\bccnum\\b"),
            Regex("\\bcardholder\\b"),
            Regex("\\bcc\\s+name\\b"),
            Regex("\\bcc\\s+number\\b"),
            Regex("\\bcc\\s+exp\\b"),
            Regex("\\bcc\\s+csc\\b"),
            Regex("\\bcc\\s+cvc\\b"),
            Regex("\\bcc\\s+cvv\\b"),
            Regex("\\bexp\\s+date\\b"),
            Regex("\\bsecurity\\s+code\\b"),
            Regex("\\bverification\\s+code\\b"),
            Regex("\\bsms\\s+code\\b"),
            Regex("\\bauth\\s+code\\b"),
            Regex("\\baccount\\s+number\\b"),
            Regex("\\baccount\\s+no\\b"),
            Regex("\\bcountry\\s+code\\b"),
            Regex("\\bcvv2?\\b"),
            Regex("\\bcvc2?\\b"),
            Regex("\\bcsc2?\\b"),
            Regex("\\biban\\b"),
            Regex("\\brouting\\b"),
            Regex("\\bsearch\\b"),
            Regex("\\bquery\\b"),
            Regex("\\bcaptcha\\b"),
            Regex("\\bcoupon\\b"),
            Regex("\\bpromo\\b"),
            Regex("\\bcomment\\b"),
            Regex("\\bmessage\\b"),
            Regex("\\bomnibox\\b"),
            Regex("\\burl\\s+bar\\b"),
        )

        /** WHATWG HTML `autocomplete` token -> [IdentityFieldKind] table. */
        private val HTML_AUTOCOMPLETE_MAP: Map<String, IdentityFieldKind> = mapOf(
            "given-name" to IdentityFieldKind.FIRST_NAME,
            "additional-name" to IdentityFieldKind.MIDDLE_NAME,
            "family-name" to IdentityFieldKind.LAST_NAME,
            "name" to IdentityFieldKind.FULL_NAME,
            "organization" to IdentityFieldKind.COMPANY,
            "email" to IdentityFieldKind.EMAIL,
            "tel" to IdentityFieldKind.PHONE,
            "tel-national" to IdentityFieldKind.PHONE,
            "tel-local" to IdentityFieldKind.PHONE,
            "username" to IdentityFieldKind.USERNAME,
            "address-line1" to IdentityFieldKind.ADDRESS_1,
            "address-line2" to IdentityFieldKind.ADDRESS_2,
            "address-line3" to IdentityFieldKind.ADDRESS_3,
            "street-address" to IdentityFieldKind.FULL_ADDRESS,
            "address-level2" to IdentityFieldKind.CITY,
            "address-level1" to IdentityFieldKind.STATE,
            "postal-code" to IdentityFieldKind.POSTAL_CODE,
            "country" to IdentityFieldKind.COUNTRY,
            "country-name" to IdentityFieldKind.COUNTRY,
        )

        /** Android `autofillHints` (`HintConstants`) -> [IdentityFieldKind] table. */
        private val ANDROID_HINT_MAP: Map<String, IdentityFieldKind> = mapOf(
            HintConstants.AUTOFILL_HINT_PERSON_NAME_GIVEN.lowercase() to IdentityFieldKind.FIRST_NAME,
            HintConstants.AUTOFILL_HINT_PERSON_NAME_MIDDLE.lowercase() to IdentityFieldKind.MIDDLE_NAME,
            HintConstants.AUTOFILL_HINT_PERSON_NAME_FAMILY.lowercase() to IdentityFieldKind.LAST_NAME,
            HintConstants.AUTOFILL_HINT_PERSON_NAME.lowercase() to IdentityFieldKind.FULL_NAME,
            HintConstants.AUTOFILL_HINT_EMAIL_ADDRESS.lowercase() to IdentityFieldKind.EMAIL,
            "phone" to IdentityFieldKind.PHONE,
            HintConstants.AUTOFILL_HINT_PHONE_NUMBER.lowercase() to IdentityFieldKind.PHONE,
            HintConstants.AUTOFILL_HINT_PHONE_NATIONAL.lowercase() to IdentityFieldKind.PHONE,
            HintConstants.AUTOFILL_HINT_USERNAME.lowercase() to IdentityFieldKind.USERNAME,
            HintConstants.AUTOFILL_HINT_POSTAL_ADDRESS_STREET_ADDRESS.lowercase() to IdentityFieldKind.ADDRESS_1,
            HintConstants.AUTOFILL_HINT_POSTAL_ADDRESS_EXTENDED_ADDRESS.lowercase() to IdentityFieldKind.ADDRESS_2,
            HintConstants.AUTOFILL_HINT_POSTAL_ADDRESS.lowercase() to IdentityFieldKind.FULL_ADDRESS,
            HintConstants.AUTOFILL_HINT_POSTAL_ADDRESS_LOCALITY.lowercase() to IdentityFieldKind.CITY,
            HintConstants.AUTOFILL_HINT_POSTAL_ADDRESS_REGION.lowercase() to IdentityFieldKind.STATE,
            HintConstants.AUTOFILL_HINT_POSTAL_CODE.lowercase() to IdentityFieldKind.POSTAL_CODE,
            HintConstants.AUTOFILL_HINT_POSTAL_ADDRESS_COUNTRY.lowercase() to IdentityFieldKind.COUNTRY,
        )

        /** Exact normalized attribute/label synonyms -> [IdentityFieldKind]. */
        private val EXACT_SYNONYM_MAP: Map<String, IdentityFieldKind> = mapOf(
            "first name" to IdentityFieldKind.FIRST_NAME,
            "firstname" to IdentityFieldKind.FIRST_NAME,
            "fname" to IdentityFieldKind.FIRST_NAME,
            "given name" to IdentityFieldKind.FIRST_NAME,
            "middle name" to IdentityFieldKind.MIDDLE_NAME,
            "middlename" to IdentityFieldKind.MIDDLE_NAME,
            "mname" to IdentityFieldKind.MIDDLE_NAME,
            "last name" to IdentityFieldKind.LAST_NAME,
            "lastname" to IdentityFieldKind.LAST_NAME,
            "lname" to IdentityFieldKind.LAST_NAME,
            "surname" to IdentityFieldKind.LAST_NAME,
            "family name" to IdentityFieldKind.LAST_NAME,
            "full name" to IdentityFieldKind.FULL_NAME,
            "fullname" to IdentityFieldKind.FULL_NAME,
            "your name" to IdentityFieldKind.FULL_NAME,
            "company" to IdentityFieldKind.COMPANY,
            "company name" to IdentityFieldKind.COMPANY,
            "organization" to IdentityFieldKind.COMPANY,
            "organisation" to IdentityFieldKind.COMPANY,
            "employer" to IdentityFieldKind.COMPANY,
            "email" to IdentityFieldKind.EMAIL,
            "email address" to IdentityFieldKind.EMAIL,
            "e mail" to IdentityFieldKind.EMAIL,
            "phone" to IdentityFieldKind.PHONE,
            "phone number" to IdentityFieldKind.PHONE,
            "tel" to IdentityFieldKind.PHONE,
            "tel number" to IdentityFieldKind.PHONE,
            "telephone" to IdentityFieldKind.PHONE,
            "telephone number" to IdentityFieldKind.PHONE,
            "mobile" to IdentityFieldKind.PHONE,
            "mobile number" to IdentityFieldKind.PHONE,
            "cell phone" to IdentityFieldKind.PHONE,
            "username" to IdentityFieldKind.USERNAME,
            "user name" to IdentityFieldKind.USERNAME,
            "address 1" to IdentityFieldKind.ADDRESS_1,
            "address1" to IdentityFieldKind.ADDRESS_1,
            "address line 1" to IdentityFieldKind.ADDRESS_1,
            "street address" to IdentityFieldKind.ADDRESS_1,
            "street" to IdentityFieldKind.ADDRESS_1,
            "address 2" to IdentityFieldKind.ADDRESS_2,
            "address2" to IdentityFieldKind.ADDRESS_2,
            "address line 2" to IdentityFieldKind.ADDRESS_2,
            "apt" to IdentityFieldKind.ADDRESS_2,
            "apartment" to IdentityFieldKind.ADDRESS_2,
            "suite" to IdentityFieldKind.ADDRESS_2,
            "unit" to IdentityFieldKind.ADDRESS_2,
            "address 3" to IdentityFieldKind.ADDRESS_3,
            "address3" to IdentityFieldKind.ADDRESS_3,
            "address line 3" to IdentityFieldKind.ADDRESS_3,
            "city" to IdentityFieldKind.CITY,
            "town" to IdentityFieldKind.CITY,
            "locality" to IdentityFieldKind.CITY,
            "state" to IdentityFieldKind.STATE,
            "province" to IdentityFieldKind.STATE,
            "state province" to IdentityFieldKind.STATE,
            "region" to IdentityFieldKind.STATE,
            "zip" to IdentityFieldKind.POSTAL_CODE,
            "zip code" to IdentityFieldKind.POSTAL_CODE,
            "zipcode" to IdentityFieldKind.POSTAL_CODE,
            "postal code" to IdentityFieldKind.POSTAL_CODE,
            "postcode" to IdentityFieldKind.POSTAL_CODE,
            "country" to IdentityFieldKind.COUNTRY,
            "country region" to IdentityFieldKind.COUNTRY,
        )

        /** Ordered word-boundary fallback rules (specific before general). */
        private val REGEX_SYNONYM_RULES: List<Pair<Regex, IdentityFieldKind>> = listOf(
            Regex("\\b(first|given)\\s+name\\b") to IdentityFieldKind.FIRST_NAME,
            Regex("\\b(middle|additional)\\s+name\\b") to IdentityFieldKind.MIDDLE_NAME,
            Regex("\\b(last|family)\\s+name\\b|\\bsurname\\b") to IdentityFieldKind.LAST_NAME,
            Regex("\\bfull\\s+name\\b|\\byour\\s+name\\b|\\brecipient\\s+name\\b") to IdentityFieldKind.FULL_NAME,
            Regex("\\b(company|organization|organisation|employer)\\b") to IdentityFieldKind.COMPANY,
            Regex("\\b(email|e\\s+mail)\\b") to IdentityFieldKind.EMAIL,
            Regex("\\b(phone|telephone|tel|mobile|cell)\\b") to IdentityFieldKind.PHONE,
            Regex("\\b(address\\s+line\\s+3|address\\s*3)\\b") to IdentityFieldKind.ADDRESS_3,
            Regex("\\b(address\\s+line\\s+2|address\\s*2|apt|apartment|suite)\\b") to IdentityFieldKind.ADDRESS_2,
            Regex("\\b(address\\s+line\\s+1|address\\s*1|street\\s+address)\\b") to IdentityFieldKind.ADDRESS_1,
            Regex("\\b(zip\\s*code|postal\\s*code|postcode|\\bzip\\b)\\b") to IdentityFieldKind.POSTAL_CODE,
            Regex("\\b(city|town|locality)\\b") to IdentityFieldKind.CITY,
            Regex("\\b(state|province)\\b") to IdentityFieldKind.STATE,
            Regex("\\bcountry\\b") to IdentityFieldKind.COUNTRY,
            Regex("\\b(shipping|billing|mailing|home)\\s+address\\b") to IdentityFieldKind.FULL_ADDRESS,
        )

        internal fun normalizeToken(raw: String): String {
            val split = raw
                .replace(CAMEL_ACRONYM, "$1 $2")
                .replace(CAMEL_LOWER_UPPER, "$1 $2")
                .replace(Regex("([a-zA-Z])([0-9])"), "$1 $2")
            return split
                .lowercase()
                .replace(NON_ALNUM_REGEX, " ")
                .trim()
        }
    }
}
