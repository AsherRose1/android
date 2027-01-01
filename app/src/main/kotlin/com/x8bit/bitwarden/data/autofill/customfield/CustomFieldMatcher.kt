package com.x8bit.bitwarden.data.autofill.customfield

import javax.inject.Inject

import android.text.InputType
import com.x8bit.bitwarden.data.autofill.parser.AutofillScannedNode

/**
 * Match confidence tier for custom-field automatic offering.
 */
enum class CustomFieldMatchTier {
    /** Exact case-insensitive match on a target attribute (allowed for Text and Linked-Password). */
    TIER_A_EXACT,

    /** Conservative camelCase/separator-normalized match, length >= 3 (Text & Linked-Username ONLY). */
    TIER_B_NORMALIZED,
}

data class CustomFieldMatchResult(
    val field: ResolvedFillField,
    val tier: CustomFieldMatchTier,
)

/**
 * Matches an unclaimed editable [AutofillScannedNode] against a URI-matched Login item's
 * resolved `Text` and `Linked` custom fields.
 *
 * Safety rules:
 * - Never matches noisy target views (search, query, comment, captcha, omnibox, etc.).
 * - Never auto-matches generic custom field names (`id`, `key`, `note`, `name`, `code`, etc.) —
 *   those remain available via the manual picker only.
 * - `LINKED_PASSWORD` fields require an explicit password input AND [CustomFieldMatchTier.TIER_A_EXACT]
 *   against structural identifiers (`id`/`name`/`idEntry`), never plaintext inputs or attacker-facing
 *   labels like `placeholder`/`aria-label`. They remain available in the manual picker (masked).
 * - Tier B requires normalized token length >= 3.
 */
class CustomFieldMatcher @Inject constructor() {

    /**
     * Returns all matching custom fields from [candidates], ordered Tier A first then Tier B.
     */
    fun match(
        node: AutofillScannedNode,
        candidates: List<ResolvedFillField>,
    ): List<CustomFieldMatchResult> {
        if (candidates.isEmpty() || !passesTargetPreFilter(node)) return emptyList()

        val rawTargetAttributes = collectTargetAttributes(node)
        if (rawTargetAttributes.isEmpty()) return emptyList()

        val normalizedTargets = rawTargetAttributes
            .flatMap(::normalizePossessiveVariants)

        // Hard-reject noisy target fields (search boxes, comment fields, URL bars, captchas).
        if (normalizedTargets.any { target -> target in NOISY_TARGET_EXACT || NOISY_TARGET_REGEXES.any { it.containsMatchIn(target) } }) {
            return emptyList()
        }

        val exactLowerTargets = rawTargetAttributes.map { it.trim().lowercase() }.toSet()
        val exactStructuralTargets = listOfNotNull(
            node.htmlAttribute("id"),
            node.htmlAttribute("name"),
            node.idEntry?.substringAfterLast('/'),
        ).map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()
        val normalizedTargetSet = normalizedTargets.toSet()
        val isPasswordTarget = isPasswordInput(node)

        val tierAMatches = mutableListOf<CustomFieldMatchResult>()
        val tierBMatches = mutableListOf<CustomFieldMatchResult>()

        for (field in candidates) {
            val rawFieldName = field.label.trim()
            val fieldVariants = normalizePossessiveVariants(rawFieldName)
            if (fieldVariants.isEmpty()) continue
            if (fieldVariants.any { it.length < MIN_AUTO_MATCH_LENGTH || it in GENERIC_FIELD_NAME_BLOCKLIST }) {
                continue
            }

            val exactFieldLower = rawFieldName.lowercase()
            // Linked-Password MUST NEVER be auto-offered into a plaintext (non-password) input,
            // and requires an exact match on id/name/idEntry (not placeholder/aria-label).
            if (field.sensitivity == FillFieldSensitivity.LINKED_PASSWORD) {
                if (isPasswordTarget && exactFieldLower in exactStructuralTargets) {
                    tierAMatches.add(
                        CustomFieldMatchResult(
                            field = field,
                            tier = CustomFieldMatchTier.TIER_A_EXACT,
                        ),
                    )
                }
                continue
            }

            if (exactFieldLower in exactLowerTargets) {
                tierAMatches.add(
                    CustomFieldMatchResult(
                        field = field,
                        tier = CustomFieldMatchTier.TIER_A_EXACT,
                    ),
                )
                continue
            }

            if (fieldVariants.any { it in normalizedTargetSet }) {
                tierBMatches.add(
                    CustomFieldMatchResult(
                        field = field,
                        tier = CustomFieldMatchTier.TIER_B_NORMALIZED,
                    ),
                )
            }
        }

        return tierAMatches + tierBMatches
    }

    private fun isPasswordInput(node: AutofillScannedNode): Boolean {
        if (node.htmlAttribute("type")?.equals("password", ignoreCase = true) == true) return true
        if (node.inputType != InputType.TYPE_NULL) {
            val typeClass = node.inputType and InputType.TYPE_MASK_CLASS
            if (typeClass == InputType.TYPE_CLASS_TEXT) {
                val variation = node.inputType and InputType.TYPE_MASK_VARIATION
                if (variation in PASSWORD_TEXT_VARIATIONS) return true
            }
            if (typeClass == InputType.TYPE_CLASS_NUMBER) {
                val variation = node.inputType and InputType.TYPE_MASK_VARIATION
                if (variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD) return true
            }
        }
        return false
    }

    private fun passesTargetPreFilter(node: AutofillScannedNode): Boolean {
        if (!node.isEditable || !node.isVisible || !node.isEnabled) return false
        if (node.htmlTag?.equals("textarea", ignoreCase = true) == true) return false

        val htmlType = node.htmlAttribute("type")?.lowercase()
        if (htmlType != null && htmlType in REJECTED_HTML_TYPES) return false

        if (node.inputType != InputType.TYPE_NULL) {
            val typeClass = node.inputType and InputType.TYPE_MASK_CLASS
            if (typeClass == InputType.TYPE_CLASS_TEXT) {
                val flags = node.inputType and InputType.TYPE_MASK_FLAGS
                if ((flags and InputType.TYPE_TEXT_FLAG_MULTI_LINE) != 0) return false
                val variation = node.inputType and InputType.TYPE_MASK_VARIATION
                if (variation == InputType.TYPE_TEXT_VARIATION_URI) return false
            }
        }
        return true
    }

    private fun collectTargetAttributes(node: AutofillScannedNode): List<String> = listOfNotNull(
        node.htmlAttribute("id"),
        node.htmlAttribute("name"),
        node.htmlAttribute("aria-label"),
        node.htmlAttribute("label"),
        node.htmlAttribute("placeholder"),
        node.idEntry?.substringAfterLast('/'),
        node.hint,
        node.contentDescription,
    ).map { it.trim() }.filter { it.isNotEmpty() }

    internal companion object {
        private const val MIN_AUTO_MATCH_LENGTH = 3
        private val NON_ALNUM_REGEX = Regex("[^a-z0-9]+")
        private val CAMEL_LOWER_UPPER = Regex("([a-z])([A-Z])")
        private val CAMEL_ACRONYM = Regex("([A-Z]+)([A-Z][a-z])")
        private val ANDROID_VIEW_PREFIX = Regex("^(et|edt|tv|txt|input|field|edittext)\\s+")

        private val PASSWORD_TEXT_VARIATIONS = setOf(
            InputType.TYPE_TEXT_VARIATION_PASSWORD,
            InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
            InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD,
        )

        private val REJECTED_HTML_TYPES = setOf(
            "search",
            "hidden",
            "checkbox",
            "radio",
            "file",
            "submit",
            "button",
            "reset",
            "image",
        )

        private val NOISY_TARGET_EXACT = setOf(
            "q",
            "s",
            "search",
            "query",
            "filter",
            "comment",
            "comments",
            "message",
            "chat",
            "reply",
            "subject",
            "body",
            "captcha",
            "url",
            "omnibox",
            "address bar",
        )

        private val NOISY_TARGET_REGEXES = listOf(
            Regex("\\bsearch\\b"),
            Regex("\\bcaptcha\\b"),
            Regex("\\bomnibox\\b"),
            Regex("\\burl\\s+bar\\b"),
            Regex("\\baddress\\s+bar\\b"),
        )

        /**
         * Generic custom-field names that stay manual-picker-only to prevent noisy false positives.
         */
        private val GENERIC_FIELD_NAME_BLOCKLIST = setOf(
            "name",
            "text",
            "value",
            "input",
            "field",
            "data",
            "info",
            "note",
            "notes",
            "other",
            "misc",
            "code",
            "id",
            "key",
            "pin",
            "number",
            "test",
            "password",
            "username",
            "email",
        )

        private val POSSESSIVE_APOSTROPHE = Regex("['\u2019]s(?![a-zA-Z0-9])")

        internal fun normalizeConservative(raw: String): String =
            normalizeBase(raw.replace(POSSESSIVE_APOSTROPHE, ""))

        /**
         * Returns normalized variants for conservative Tier B matching.
         * When [raw] contains a possessive apostrophe (`'s` / `’s`), emits both the stripped form
         * (`father name`, matching `father_name`) and the apostrophe-removed form (`fathers name`,
         * matching `fathers_name`), working in both directions without stripping trailing `s` from
         * unrelated words like `address`, `status`, or `class`.
         */
        internal fun normalizePossessiveVariants(raw: String): Set<String> {
            val stripped = normalizeConservative(raw)
            if (!POSSESSIVE_APOSTROPHE.containsMatchIn(raw)) {
                return if (stripped.isEmpty()) emptySet() else setOf(stripped)
            }
            val keptS = normalizeBase(raw.replace(POSSESSIVE_APOSTROPHE, "s"))
            return buildSet {
                if (stripped.isNotEmpty()) add(stripped)
                if (keptS.isNotEmpty()) add(keptS)
            }
        }

        private fun normalizeBase(raw: String): String {
            val split = raw
                .replace(CAMEL_ACRONYM, "$1 $2")
                .replace(CAMEL_LOWER_UPPER, "$1 $2")
            return split
                .lowercase()
                .replace(NON_ALNUM_REGEX, " ")
                .trim()
                .replace(ANDROID_VIEW_PREFIX, "")
                .trim()
        }
    }
}
