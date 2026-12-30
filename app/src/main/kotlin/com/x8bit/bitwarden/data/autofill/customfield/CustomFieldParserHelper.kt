package com.x8bit.bitwarden.data.autofill.customfield

import android.app.assist.AssistStructure
import android.text.InputType
import android.view.autofill.AutofillId
import com.x8bit.bitwarden.data.autofill.model.AutofillPartition
import com.x8bit.bitwarden.data.autofill.model.AutofillView
import com.x8bit.bitwarden.data.autofill.parser.AutofillNodeScanner
import com.x8bit.bitwarden.data.autofill.parser.AutofillScannedNode
import com.x8bit.bitwarden.data.autofill.totp.TotpDebugLog
import javax.inject.Inject

/**
 * Parser producing [AutofillPartition.CustomField] for a focused editable node that upstream
 * Login/Card/Identity/Fill Assist did NOT claim (its autofillId is not in claimedAutofillIds),
 * after Phase 1 TOTP has declined. This runs even when upstream claimed OTHER fields on the
 * same form (e.g. Chrome test form: email/password claimed, first_name unclaimed) -- the
 * previous wiring only tried custom fields when upstream found no focused view at all, so a
 * claimed sibling silently suppressed identity/custom auto-offers for the focused field.
 *
 * Preemption gate ([classifyMatchKind]): manual request, an identity-kind match, a card-expiry
 * match, or a plausible custom-field target (named, non-noisy, non-sensitive). Bare
 * message/search/entry fields do not preempt upstream, so login/card popups and save info on
 * those forms stay intact.
 *
 * B1 + contact-form email/phone fix:
 * - A directly focused node claimed by upstream Login or Card (or Fill Assist login/card) MUST
 *   NOT preempt upstream in [parseFocusedCustomFieldPartition], preserving normal login datasets,
 *   card datasets, and locked-vault Unlock offers.
 * - A directly focused node claimed ONLY by `AutofillView.Identity` (no Login/Card claim) may
 *   offer fork Identity EMAIL/PHONE (or manual picker).
 * - For email/phone fields claimed as `AutofillView.Login.Username` (upstream maps email/phone
 *   hints to `Login.Username` even on contact forms like formfillerapp.com),
 *   [parseFocusedIdentityEmailOrPhonePartition] supplies a fallback partition invoked ONLY by
 *   `AutofillProcessorImpl` when the vault is UNLOCKED and upstream matched ZERO saved logins.
 */
class CustomFieldParserHelper @Inject constructor(
    private val nodeScanner: AutofillNodeScanner = AutofillNodeScanner(),
    private val identityFieldMatcher: IdentityFieldMatcher = IdentityFieldMatcher(),
    private val cardExpiryMatcher: CardExpiryMatcher = CardExpiryMatcher(),
) {

    fun parseFocusedCustomFieldPartition(
        structure: AssistStructure,
        claimedAutofillIds: Set<AutofillId>,
        isManualRequest: Boolean,
        toAutofillViewData: (AssistStructure.ViewNode, String?) -> AutofillView.Data?,
        identityOnlyClaimedAutofillIds: Set<AutofillId> = emptySet(),
        blockedSecondaryAutofillIds: Set<AutofillId> = emptySet(),
        loginUsernameAutofillIds: Set<AutofillId> = emptySet(),
    ): AutofillPartition.CustomField? {
        val focusedMatch = nodeScanner.findFocusedEditableNode(
            structure = structure,
            claimedAutofillIds = claimedAutofillIds,
            allowClaimedFocused = false,
            allowedClaimedAutofillIds = identityOnlyClaimedAutofillIds,
        )
        if (focusedMatch == null) {
            TotpDebugLog.log(
                "custom parser partition=false reason=noFocusedEditable " +
                    "claimedCount=${claimedAutofillIds.size} manual=$isManualRequest",
            )
            return null
        }
        val node = focusedMatch.scannedNode
        val isClaimedIdentityOnly = node.autofillId?.let {
            it in identityOnlyClaimedAutofillIds
        } == true
        val matchKind = classifyMatchKind(
            node = node,
            isManualRequest = isManualRequest,
            isClaimedByUpstream = focusedMatch.isClaimedByUpstream,
            isClaimedIdentityOnly = isClaimedIdentityOnly,
        )
        if (matchKind == null) {
            TotpDebugLog.log(
                "custom parser partition=false reason=ineligibleFocusedField " +
                    "htmlTag=${node.htmlTag} type=${node.htmlAttribute("type")} " +
                    "claimed=${focusedMatch.isClaimedByUpstream} " +
                    "identityOnly=$isClaimedIdentityOnly " +
                    "claimedCount=${claimedAutofillIds.size} manual=$isManualRequest",
            )
            return null
        }
        val parentWebsite = node.inheritedWebDomain?.let { domain ->
            val scheme = node.inheritedWebScheme ?: "https"
            "$scheme://$domain"
        }
        val viewData = toAutofillViewData(focusedMatch.viewNode, parentWebsite)
        TotpDebugLog.log(
            "custom parser partition=${viewData != null} matchKind=$matchKind " +
                "claimed=${focusedMatch.isClaimedByUpstream} " +
                "identityOnly=$isClaimedIdentityOnly " +
                "claimedCount=${claimedAutofillIds.size} manual=$isManualRequest " +
                "hasParentWebsite=${parentWebsite != null}",
        )
        if (viewData == null) return null
        return AutofillPartition.CustomField(
            view = AutofillView.CustomField(
                data = viewData,
                scannedNode = node,
                isManualRequest = isManualRequest,
                formNodes = nodeScanner.scanAllEditableNodes(structure),
                claimedAutofillIds = claimedAutofillIds,
                blockedSecondaryAutofillIds = blockedSecondaryAutofillIds,
                loginUsernameAutofillIds = loginUsernameAutofillIds,
            ),
        )
    }

    /**
     * Narrow fallback for a directly focused email/phone field claimed as
     * `AutofillView.Login.Username` (upstream maps email/phone hints to `Login.Username` even on
     * contact forms). Intended strictly for `AutofillProcessorImpl` to invoke ONLY when the vault
     * is unlocked and upstream matched zero saved Login ciphers.
     */
    fun parseFocusedIdentityEmailOrPhonePartition(
        structure: AssistStructure,
        claimedAutofillIds: Set<AutofillId>,
        allowedUsernameAutofillIds: Set<AutofillId>,
        isManualRequest: Boolean,
        toAutofillViewData: (AssistStructure.ViewNode, String?) -> AutofillView.Data?,
        blockedSecondaryAutofillIds: Set<AutofillId> = emptySet(),
        loginUsernameAutofillIds: Set<AutofillId> = emptySet(),
    ): AutofillPartition.CustomField? {
        if (allowedUsernameAutofillIds.isEmpty()) return null
        val focusedMatch = nodeScanner.findFocusedEditableNode(
            structure = structure,
            claimedAutofillIds = claimedAutofillIds,
            allowClaimedFocused = false,
            allowedClaimedAutofillIds = allowedUsernameAutofillIds,
        ) ?: return null
        val node = focusedMatch.scannedNode
        val id = node.autofillId ?: return null
        if (id !in allowedUsernameAutofillIds) return null
        val identityKind = identityFieldMatcher.match(node)
        if (identityKind != IdentityFieldKind.EMAIL &&
            identityKind != IdentityFieldKind.PHONE
        ) {
            return null
        }
        val parentWebsite = node.inheritedWebDomain?.let { domain ->
            val scheme = node.inheritedWebScheme ?: "https"
            "$scheme://$domain"
        }
        val viewData = toAutofillViewData(focusedMatch.viewNode, parentWebsite) ?: return null
        TotpDebugLog.log(
            "custom parser loginFallback=true kind=$identityKind " +
                "manual=$isManualRequest hasParentWebsite=${parentWebsite != null}",
        )
        return AutofillPartition.CustomField(
            view = AutofillView.CustomField(
                data = viewData,
                scannedNode = node,
                isManualRequest = isManualRequest,
                formNodes = nodeScanner.scanAllEditableNodes(structure),
                claimedAutofillIds = claimedAutofillIds,
                blockedSecondaryAutofillIds = blockedSecondaryAutofillIds,
                loginUsernameAutofillIds = loginUsernameAutofillIds,
            ),
        )
    }

    /**
     * Why this focused node may preempt an upstream partition, or null to leave upstream alone.
     * Pure (no vault access): custom-field name matching against vault items happens later in the
     * response builder, which returns null if nothing matches.
     */
    internal fun classifyMatchKind(
        node: AutofillScannedNode,
        isManualRequest: Boolean,
        isClaimedByUpstream: Boolean = false,
        isClaimedIdentityOnly: Boolean = false,
    ): String? {
        if (isClaimedByUpstream) {
            if (!isClaimedIdentityOnly) {
                return null
            }
            if (isManualRequest) return "manual"
            val identityKind = identityFieldMatcher.match(node)
            return if (
                identityKind == IdentityFieldKind.EMAIL ||
                identityKind == IdentityFieldKind.PHONE
            ) {
                "identity:$identityKind"
            } else {
                null
            }
        }
        if (isManualRequest) return "manual"
        identityFieldMatcher.match(node)?.let { return "identity:$it" }
        cardExpiryMatcher.match(node)?.let { return "cardExpiry:$it" }
        return if (isPlausibleCustomTarget(node)) "customCandidate" else null
    }

    private fun isPlausibleCustomTarget(node: AutofillScannedNode): Boolean {
        if (!node.isEditable || !node.isVisible || !node.isEnabled) return false
        if (node.htmlTag?.equals("textarea", ignoreCase = true) == true) return false
        val htmlType = node.htmlAttribute("type")?.lowercase()
        if (htmlType != null && htmlType in REJECTED_HTML_TYPES) return false
        if (node.autofillHints.any { hint ->
                hint.contains("password", ignoreCase = true) ||
                    hint.equals("search", ignoreCase = true)
            }
        ) {
            return false
        }
        if (node.inputType != InputType.TYPE_NULL) {
            val typeClass = node.inputType and InputType.TYPE_MASK_CLASS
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
        val signals = listOfNotNull(
            node.htmlAttribute("id"),
            node.htmlAttribute("name"),
            node.htmlAttribute("aria-label"),
            node.htmlAttribute("placeholder"),
            node.idEntry?.substringAfterLast('/'),
            node.hint,
            node.contentDescription,
        ).map { normalize(it) }.filter { it.isNotEmpty() }
        if (signals.isEmpty()) return false
        if (signals.any { signal ->
                signal in NOISY_EXACT || NOISY_CONTAINS.any { it in signal }
            }
        ) {
            return false
        }
        // A named target a custom field could plausibly be named after.
        return signals.any { it.length >= 3 }
    }

    private fun normalize(raw: String): String =
        raw.lowercase().replace(NON_ALNUM_REGEX, " ").trim()

    private companion object {
        val NON_ALNUM_REGEX = Regex("[^a-z0-9]+")
        val REJECTED_HTML_TYPES = setOf(
            "password", "search", "url", "date", "datetime-local", "time", "month",
            "week", "hidden", "checkbox", "radio", "file", "submit", "button",
            "reset", "image",
        )
        val REJECTED_TEXT_VARIATIONS = setOf(
            InputType.TYPE_TEXT_VARIATION_PASSWORD,
            InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
            InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD,
            InputType.TYPE_TEXT_VARIATION_URI,
        )
        val NOISY_EXACT = setOf(
            "q", "s", "search", "query", "filter", "comment", "comments", "message",
            "chat", "reply", "subject", "body", "captcha", "url", "omnibox", "entry",
            "compose", "text", "input",
        )
        val NOISY_CONTAINS = listOf(
            "search", "captcha", "omnibox", "url bar", "address bar",
        )
    }
}
