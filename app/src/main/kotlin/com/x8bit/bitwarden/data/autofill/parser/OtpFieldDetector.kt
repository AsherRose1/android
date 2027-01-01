package com.x8bit.bitwarden.data.autofill.parser

import android.text.InputType
import androidx.autofill.HintConstants
import com.x8bit.bitwarden.data.autofill.totp.TotpDebugLog

/**
 * Confidence tier for an OTP field detection result.
 */
enum class OtpDetectionTier {
    /**
     * Explicit Android autofill hint or HTML `autocomplete="one-time-code"`.
     * Safe to offer an "Unlock to fill TOTP" prompt even while the vault is locked.
     */
    EXPLICIT_HINT,

    /**
     * Strict heuristic match on field identifiers/labels with negative blocklist filtering.
     * Only eligible when the vault is unlocked and a URI-matched cipher has a TOTP secret.
     */
    HEURISTIC,

    /**
     * Bare "code" token combined with numeric input and max length 6..8.
     * Only eligible when the vault is unlocked and a URI-matched cipher has a TOTP secret.
     */
    HEURISTIC_BARE_CODE,
}

/**
 * Result of evaluating a candidate input node for OTP autofill eligibility.
 */
sealed class OtpDetectionResult {
    /** Field is not eligible for single-field OTP autofill. */
    data object NotOtp : OtpDetectionResult()

    /** Field matched at the given [tier]. */
    data class Matched(val tier: OtpDetectionTier) : OtpDetectionResult()
}

/**
 * Framework-independent snapshot of a candidate autofill view node for pure unit testing.
 */
data class OtpCandidateNode(
    val isEditable: Boolean,
    val isVisible: Boolean,
    val isEnabled: Boolean,
    val isAlreadyClaimed: Boolean,
    val inputType: Int = InputType.TYPE_NULL,
    val maxTextLength: Int = -1,
    val autofillHints: List<String> = emptyList(),
    val idEntry: String? = null,
    val hint: String? = null,
    val contentDescription: String? = null,
    val htmlTag: String? = null,
    val htmlAttributes: Map<String, String> = emptyMap(),
)

/**
 * Pure-Kotlin detector for single-field one-time-password (TOTP/OTP) inputs.
 *
 * Designed for high precision: rejects claimed fields, non-OTP input types, single-character
 * segmented boxes (deferred to Phase 1.5), and common numeric traps (ZIP, CVV, phone, etc.).
 */
class OtpFieldDetector {

    /**
     * Evaluates [node] and returns [OtpDetectionResult.Matched] or [OtpDetectionResult.NotOtp].
     */
    fun detect(node: OtpCandidateNode): OtpDetectionResult {
        val preFilter = passesPreFilter(node)
        val password = isPasswordField(node)
        val card = isCardField(node)
        val result = when {
            !preFilter || password || card -> OtpDetectionResult.NotOtp
            matchesExplicitHint(node) -> OtpDetectionResult.Matched(OtpDetectionTier.EXPLICIT_HINT)
            else -> matchHeuristics(node, hasSoftTypeRejection = hasSoftTypeRejection(node))
        }
        val htmlType = node.htmlAttribute("type")?.lowercase()
        val inputMode = node.htmlAttribute("inputmode")?.lowercase()
        TotpDebugLog.log(
            "detector verdict=$result preFilter=$preFilter password=$password card=$card " +
                "softTel=${hasSoftTypeRejection(node)} editable=${node.isEditable} " +
                "visible=${node.isVisible} enabled=${node.isEnabled} claimed=${node.isAlreadyClaimed} " +
                "inputType=${node.inputType} maxLen=${resolveMaxLength(node)} " +
                "hasHints=${node.autofillHints.isNotEmpty()} " +
                "htmlTag=${node.htmlTag} htmlType=$htmlType inputMode=$inputMode",
        )
        return result
    }

    /**
     * Soft type rejections (HTML `tel`, Android phone class) veto only the weak
     * bare-"code" tier. Explicit hints and strong-token heuristics still match:
     * Google's TOTP field is `<input type="tel" name="totpPin">`, which a hard
     * tel/phone rejection silently killed before heuristics ever ran.
     */
    private fun hasSoftTypeRejection(node: OtpCandidateNode): Boolean {
        if ((node.inputType and InputType.TYPE_MASK_CLASS) == InputType.TYPE_CLASS_PHONE) {
            return true
        }
        return node.htmlAttribute("type")?.lowercase() == "tel"
    }

    /** Password fields are never OTP fields, even with OTP-looking identifiers. */
    private fun isPasswordField(node: OtpCandidateNode): Boolean {
        if (node.htmlAttribute("type")?.lowercase() == "password") return true
        val autocomplete = node.htmlAttribute("autocomplete")?.lowercase()
        if (autocomplete != null &&
            autocomplete.split(WHITESPACE_REGEX).any { it.contains("password") }
        ) {
            return true
        }
        if (node.autofillHints.any { it.contains("password", ignoreCase = true) }) return true
        if ((node.inputType and InputType.TYPE_MASK_CLASS) == InputType.TYPE_CLASS_TEXT) {
            val variation = node.inputType and InputType.TYPE_MASK_VARIATION
            if (variation in PASSWORD_TEXT_VARIATIONS) return true
        }
        return false
    }

    /**
     * Payment card fields (`cc-*` autocomplete tokens, Android credit-card hints) are never OTP
     * fields, even if paired with an explicit hint or misleading identifiers like `securityCode`.
     */
    private fun isCardField(node: OtpCandidateNode): Boolean {
        val autocompleteTokens = node.htmlAttribute("autocomplete")
            ?.lowercase()
            ?.split(WHITESPACE_REGEX)
            .orEmpty()
        if (autocompleteTokens.any { it.startsWith("cc-") || it == "cc" }) return true
        return node.autofillHints.any { rawHint ->
            val hint = rawHint.trim().lowercase()
            hint.startsWith("cc-") ||
                hint.contains("creditcard") ||
                hint.contains("credit_card") ||
                hint.contains("credit-card")
        }
    }

    private fun passesPreFilter(node: OtpCandidateNode): Boolean {
        if (!node.isEditable || !node.isVisible || !node.isEnabled || node.isAlreadyClaimed) {
            return false
        }
        // Phase 1 is single-field OTP only; avoid truncating 6-8 digit codes into 1-3 char boxes.
        val effectiveMaxLength = resolveMaxLength(node)
        if (effectiveMaxLength in MIN_REJECTED_MAX_LENGTH..MAX_REJECTED_SHORT_LENGTH) {
            return false
        }
        if (hasRejectedInputType(node.inputType)) {
            return false
        }
        val htmlType = node.htmlAttribute("type")?.lowercase()
        if (htmlType != null && htmlType in REJECTED_HTML_INPUT_TYPES) {
            return false
        }
        if (node.htmlTag?.equals("textarea", ignoreCase = true) == true) {
            return false
        }
        return true
    }

    private fun hasRejectedInputType(inputType: Int): Boolean {
        if (inputType == InputType.TYPE_NULL) return false
        val typeClass = inputType and InputType.TYPE_MASK_CLASS
        if (typeClass == InputType.TYPE_CLASS_DATETIME) {
            return true
        }
        if (typeClass == InputType.TYPE_CLASS_TEXT) {
            val flags = inputType and InputType.TYPE_MASK_FLAGS
            if ((flags and InputType.TYPE_TEXT_FLAG_MULTI_LINE) != 0) {
                return true
            }
            val variation = inputType and InputType.TYPE_MASK_VARIATION
            if (variation in REJECTED_TEXT_VARIATIONS) {
                return true
            }
        }
        return false
    }

    private fun matchesExplicitHint(node: OtpCandidateNode): Boolean {
        val hasAutofillOtpHint = node.autofillHints.any { rawHint ->
            val hint = rawHint.trim()
            hint.equals(HintConstants.AUTOFILL_HINT_2FA_APP_OTP, ignoreCase = true) ||
                hint.equals(HintConstants.AUTOFILL_HINT_SMS_OTP, ignoreCase = true) ||
                hint.equals(HintConstants.AUTOFILL_HINT_EMAIL_OTP, ignoreCase = true) ||
                hint.equals(HTML_AUTOCOMPLETE_ONE_TIME_CODE, ignoreCase = true) ||
                SMS_OTP_INDEXED_HINT_REGEX.matches(hint)
        }
        if (hasAutofillOtpHint) return true

        val autocomplete = node.htmlAttribute("autocomplete") ?: return false
        val tokens = autocomplete.lowercase().split(WHITESPACE_REGEX)
        return tokens.any { it == HTML_AUTOCOMPLETE_ONE_TIME_CODE }
    }

    private fun matchHeuristics(
        node: OtpCandidateNode,
        hasSoftTypeRejection: Boolean,
    ): OtpDetectionResult {
        val rawSignals = listOfNotNull(
            node.idEntry,
            node.htmlAttribute("id"),
            node.htmlAttribute("name"),
            node.htmlAttribute("aria-label"),
            node.htmlAttribute("placeholder"),
            node.hint,
            node.contentDescription,
        )
        if (rawSignals.isEmpty()) return OtpDetectionResult.NotOtp

        val normalizedSignals = rawSignals.map(::normalizeSignal).filter { it.isNotEmpty() }
        if (normalizedSignals.isEmpty()) return OtpDetectionResult.NotOtp

        // Hard-reject if ANY signal contains a blocklisted concept.
        if (normalizedSignals.any { signal -> BLOCKLIST_REGEXES.any { it.containsMatchIn(signal) } }) {
            return OtpDetectionResult.NotOtp
        }

        if (normalizedSignals.any { signal -> POSITIVE_OTP_REGEXES.any { it.containsMatchIn(signal) } }) {
            return OtpDetectionResult.Matched(OtpDetectionTier.HEURISTIC)
        }

        // Bare "code" rule: only with max length 6..8 AND numeric input.
        val hasBareCode = normalizedSignals.any { BARE_CODE_REGEX.containsMatchIn(it) }
        if (!hasSoftTypeRejection && hasBareCode && isBareCodeLengthAndNumeric(node)) {
            return OtpDetectionResult.Matched(OtpDetectionTier.HEURISTIC_BARE_CODE)
        }

        return OtpDetectionResult.NotOtp
    }

    private fun isBareCodeLengthAndNumeric(node: OtpCandidateNode): Boolean {
        val effectiveMaxLength = resolveMaxLength(node)
        if (effectiveMaxLength !in BARE_CODE_MIN_LENGTH..BARE_CODE_MAX_LENGTH) {
            return false
        }
        val inputClass = node.inputType and InputType.TYPE_MASK_CLASS
        if (inputClass == InputType.TYPE_CLASS_NUMBER) {
            return true
        }
        val htmlType = node.htmlAttribute("type")?.lowercase()
        val htmlInputMode = node.htmlAttribute("inputmode")?.lowercase()
        return htmlType == "number" || htmlInputMode == "numeric"
    }

    private fun resolveMaxLength(node: OtpCandidateNode): Int {
        if (node.maxTextLength > 0) return node.maxTextLength
        return node.htmlAttribute("maxlength")?.toIntOrNull() ?: -1
    }

    private fun OtpCandidateNode.htmlAttribute(key: String): String? =
        htmlAttributes.entries.firstOrNull { it.key.equals(key, ignoreCase = true) }?.value

    internal companion object {
        private const val MIN_REJECTED_MAX_LENGTH = 1
        private const val MAX_REJECTED_SHORT_LENGTH = 3
        private const val BARE_CODE_MIN_LENGTH = 6
        private const val BARE_CODE_MAX_LENGTH = 8
        private const val HTML_AUTOCOMPLETE_ONE_TIME_CODE = "one-time-code"

        private val WHITESPACE_REGEX = Regex("\\s+")
        private val NON_ALNUM_REGEX = Regex("[^a-z0-9]+")
        private val CAMEL_SPLIT_LOWER_UPPER = Regex("([a-z])([A-Z])")
        private val CAMEL_SPLIT_ACRONYM = Regex("([A-Z]+)([A-Z][a-z])")
        private val SMS_OTP_INDEXED_HINT_REGEX = Regex("^smsOTPCode[0-9]+$", RegexOption.IGNORE_CASE)

        private val PASSWORD_TEXT_VARIATIONS = setOf(
            InputType.TYPE_TEXT_VARIATION_PASSWORD,
            InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD,
            InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
        )

        private val REJECTED_TEXT_VARIATIONS = setOf(
            InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
            InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS,
            InputType.TYPE_TEXT_VARIATION_URI,
        )

        private val REJECTED_HTML_INPUT_TYPES = setOf(
            "email",
            "url",
            "date",
            "datetime-local",
            "time",
            "month",
            "week",
            "search",
            "checkbox",
            "radio",
            "hidden",
            "file",
            "submit",
            "button",
        )

        private val BLOCKLIST_REGEXES = listOf(
            Regex("\\bzip\\b"),
            Regex("\\bpostal\\b"),
            Regex("\\bcvv2?\\b"),
            Regex("\\bcvc2?\\b"),
            Regex("\\bcsc2?\\b"),
            Regex("\\bcard\\b"),
            Regex("\\bcc\\b"),
            Regex("\\bcardholder\\b"),
            Regex("\\bcredit\\s+card\\b"),
            Regex("\\bpayment\\b"),
            Regex("\\bexpiration\\b"),
            Regex("\\bexpiry\\b"),
            Regex("\\bphone\\b"),
            Regex("\\btel\\b"),
            Regex("\\btelephone\\b"),
            Regex("\\bmobile\\b"),
            Regex("\\bssn\\b"),
            Regex("\\bcoupon\\b"),
            Regex("\\bpromo\\b"),
            Regex("\\bcaptcha\\b"),
            Regex("\\bsearch\\b"),
            Regex("\\bamount\\b"),
            Regex("\\bprice\\b"),
            Regex("\\bquantity\\b"),
            Regex("\\bqty\\b"),
            Regex("\\byear\\b"),
            Regex("\\bmonth\\b"),
            Regex("\\bday\\b"),
            Regex("\\bbirth\\b"),
            Regex("\\bbirthday\\b"),
            Regex("\\bdob\\b"),
            Regex("\\brouting\\b"),
            Regex("\\biban\\b"),
            Regex("\\baccount\\s+number\\b"),
            Regex("\\baccount\\s+no\\b"),
        )

        private val POSITIVE_OTP_REGEXES = listOf(
            Regex("\\btotp\\b"),
            Regex("\\botp\\b"),
            Regex("\\bone\\s+time\\b"),
            Regex("\\b2fa\\b"),
            Regex("\\bmfa\\b"),
            Regex("\\bauthenticator\\b"),
            Regex("\\bverification\\s+code\\b"),
            Regex("\\bauth\\s+code\\b"),
            Regex("\\bpasscode\\b"),
            Regex("\\bpass\\s+code\\b"),
            Regex("\\btwo\\s+factor\\b"),
        )

        private val BARE_CODE_REGEX = Regex("\\bcode\\b")

        /**
         * Splits camelCase/PascalCase, lowercases, replaces punctuation with spaces, and trims.
         * Example: `"etVerificationCode_2FA"` -> `"et verification code 2fa"`.
         */
        internal fun normalizeSignal(raw: String): String {
            val splitCamel = raw
                .replace(CAMEL_SPLIT_ACRONYM, "$1 $2")
                .replace(CAMEL_SPLIT_LOWER_UPPER, "$1 $2")
            return splitCamel
                .lowercase()
                .replace(NON_ALNUM_REGEX, " ")
                .trim()
        }
    }
}
