package com.x8bit.bitwarden.data.autofill.customfield

import android.view.autofill.AutofillId
import com.x8bit.bitwarden.data.autofill.parser.AutofillScannedNode
import com.x8bit.bitwarden.data.autofill.totp.TotpDebugLog
import javax.inject.Inject

/**
 * Planned class-scoped identity fill result (bindings + honest chip label).
 */
data class ClassScopedIdentityPlan(
    val fillClass: IdentityFillClass,
    val bindings: List<FieldFillBinding>,
    val boundKinds: List<IdentityFieldKind>,
    val chipTitle: String,
    val chipSubtitle: String,
    val focusedHasValue: Boolean = true,
)

/**
 * Replaces whole-form identity harvesting with strictly class-scoped identity fills:
 * - [IdentityFillClass.NAME]: first / middle / last / full name (no split+full mixing)
 * - [IdentityFillClass.CONTACT]: email / phone
 * - [IdentityFillClass.ADDRESS]: street lines / full address / city / state / postal / country /
 *   company (no split+full mixing)
 * - `USERNAME` is never included in multi-field fills.
 * - Card, password, login-email, and OTP fields are never bound as class secondaries.
 *
 * Safety filters enforced on every secondary (non-focused) node:
 * 1. Hierarchy-visible (`isVisible`, which already checks all ancestor nodes), enabled, editable.
 * 2. Reasonably sized (`width >= MIN_FIELD_DIMENSION_PX && height >= MIN_FIELD_DIMENSION_PX`, or
 *    unpopulated `width == 0 && height == 0` for off-viewport Chrome/WebView virtual nodes without
 *    inline CSS hiding) and non-zero `alpha > 0f`.
 * 3. Same-origin as the focused node (matching `windowIndex`, scheme + domain for web nodes, or
 *    null domain + matching `appPackage` for native app nodes).
 * 4. Identity-kind only (not in `blockedSecondaryAutofillIds`, not in `loginUsernameAutofillIds`
 *    for non-CONTACT classes, and no password/card/OTP semantics). Upstream Identity claims (even
 *    hard-claimed ones) ARE allowed as class secondaries because upstream claiming an identity
 *    field does not mean upstream fills it when `IdentityAutofill` is off or unmatched.
 * 5. No duplicate-kind piggybacking: if two or more candidate nodes share a kind inside the class,
 *    bind neither secondary node for that kind.
 *
 * NOTE (S5 platform limit): Android's `setAuthentication()` callback supplies only the saved
 * `AssistStructure` snapshot from `onFillRequest()`, never a live post-tap structure. For this
 * personal fork, the owner accepted snapshot-only verification (Dec 29) with class scoping
 * enabled by default in [CustomFieldFillResponseBuilder], relying on the five safety filters above
 * and honest class chip labels to bound within-class risk.
 */
class IdentityClassFillPlanner @Inject constructor(
    private val identityFieldMatcher: IdentityFieldMatcher = IdentityFieldMatcher(),
) {

    fun plan(
        offer: AutoOfferFieldDescriptor,
        focusedNode: AutofillScannedNode,
        formNodes: List<AutofillScannedNode>,
        orderedIdentityFields: List<ResolvedFillField>,
        blockedSecondaryAutofillIds: Set<AutofillId> = emptySet(),
        loginUsernameAutofillIds: Set<AutofillId> = emptySet(),
    ): ClassScopedIdentityPlan? {
        val offerKey = offer.key as? FillFieldKey.IdentityField ?: return null
        val fillClass = IdentityFillClass.forKind(offerKey.kind) ?: return null
        val focusedId = focusedNode.autofillId ?: return null

        val availableFieldsByKind = orderedIdentityFields
            .filter { it.cipherId == offerKey.cipherId && it.value.isNotBlank() }
            .mapNotNull { field ->
                val kind = (field.key as? FillFieldKey.IdentityField)?.kind ?: return@mapNotNull null
                if (kind !in fillClass.kinds) return@mapNotNull null
                kind to field
            }
            .toMap()

        val focusedField = availableFieldsByKind[offerKey.kind]
        val focusedHasValue = focusedField != null
        val excludedIncompatibleKinds = incompatibleKindsFor(offerKey.kind)

        // Collect all eligible same-origin, visible, sized, identity-only secondary nodes in this
        // class. Upstream Identity claims (including hard-claimed ones) are permitted; Card,
        // Login.Password, Login.Email, Totp, and non-CONTACT Login.Username claims are blocked.
        val candidatesByKind = LinkedHashMap<IdentityFieldKind, MutableList<AutofillScannedNode>>()
        val skipCounts = LinkedHashMap<String, Int>()
        fun recordSkip(reason: String) {
            skipCounts[reason] = (skipCounts[reason] ?: 0) + 1
        }
        var webZeroDimCount = 0
        val seenIds = mutableSetOf(focusedId)
        for (node in formNodes) {
            val id = node.autofillId ?: continue
            if (!seenIds.add(id)) continue
            val skipReason = secondarySkipReason(
                node = node,
                focusedNode = focusedNode,
                fillClass = fillClass,
                blockedSecondaryAutofillIds = blockedSecondaryAutofillIds,
                loginUsernameAutofillIds = loginUsernameAutofillIds,
            )
            if (skipReason != null) {
                recordSkip(skipReason)
                continue
            }
            if (isWebNode(node) && node.width == 0 && node.height == 0) {
                webZeroDimCount++
            }
            val kind = identityFieldMatcher.match(node)
            if (kind == null) {
                recordSkip("unmatchedKind")
                continue
            }
            if (kind !in fillClass.kinds) {
                recordSkip("otherClass")
                continue
            }
            if (kind == offerKey.kind || kind in excludedIncompatibleKinds) {
                recordSkip("incompatible")
                continue
            }
            candidatesByKind.getOrPut(kind) { mutableListOf() }.add(node)
        }

        val bindings = mutableListOf<FieldFillBinding>()
        val boundKinds = mutableListOf<IdentityFieldKind>()
        if (focusedField != null) {
            bindings.add(
                FieldFillBinding(
                    autofillId = focusedId,
                    key = focusedField.key,
                    requiresUriMatch = false,
                ),
            )
            boundKinds.add(offerKey.kind)
        }

        // Bind a secondary kind ONLY if exactly one safe candidate matched it and the cipher
        // has a non-blank value for that kind.
        for ((kind, nodes) in candidatesByKind) {
            if (nodes.size != 1) {
                recordSkip("duplicateKind")
                continue
            }
            val field = availableFieldsByKind[kind]
            if (field == null) {
                recordSkip("noValue")
                continue
            }
            val id = nodes.single().autofillId ?: continue
            bindings.add(
                FieldFillBinding(
                    autofillId = id,
                    key = field.key,
                    requiresUriMatch = false,
                ),
            )
            boundKinds.add(kind)
        }

        if (formNodes.size > 1) {
            TotpDebugLog.log(
                "custom classPlan class=$fillClass focusedHasValue=$focusedHasValue " +
                    "bindings=${bindings.size} kinds=$boundKinds " +
                    "totalNodes=${formNodes.size} " +
                    "blockedCount=${blockedSecondaryAutofillIds.size} " +
                    "webZeroDim=$webZeroDimCount skips=$skipCounts",
            )
        }

        if (bindings.isEmpty()) return null

        val useClassLabel = bindings.size > 1 || !focusedHasValue
        val chipTitle = if (useClassLabel) fillClass.displayLabel else offer.title
        val chipSubtitle = if (useClassLabel) {
            val kindSummary = boundKinds.joinToString(", ") { it.shortClassChipLabel }
            "${offer.subtitle} · fills $kindSummary"
        } else {
            offer.subtitle
        }

        return ClassScopedIdentityPlan(
            fillClass = fillClass,
            bindings = bindings,
            boundKinds = boundKinds,
            chipTitle = chipTitle,
            chipSubtitle = chipSubtitle,
            focusedHasValue = focusedHasValue,
        )
    }

    private fun secondarySkipReason(
        node: AutofillScannedNode,
        focusedNode: AutofillScannedNode,
        fillClass: IdentityFillClass,
        blockedSecondaryAutofillIds: Set<AutofillId>,
        loginUsernameAutofillIds: Set<AutofillId>,
    ): String? {
        val id = node.autofillId ?: return "noId"
        if (id in blockedSecondaryAutofillIds) return "blockedClaim"
        if (fillClass != IdentityFillClass.CONTACT && id in loginUsernameAutofillIds) {
            return "blockedLoginUsername"
        }
        if (isForbiddenSecondarySemantics(node)) return "forbiddenSem"
        if (!node.isEditable || !node.isVisible || !node.isEnabled) return "notVisOrEditable"
        if (isHiddenByInlineStyle(node)) return "hiddenStyle"
        if (isTooSmall(node)) return "tooSmall"
        if (node.alpha <= 0f) return "zeroAlpha"
        if (!isSameOrigin(node, focusedNode)) return "diffOrigin"
        return null
    }

    private fun isWebNode(node: AutofillScannedNode): Boolean =
        !node.htmlTag.isNullOrBlank() || !node.inheritedWebDomain.isNullOrBlank()

    private fun isTooSmall(node: AutofillScannedNode): Boolean {
        // In Chrome mobile site mode on narrow screens, Chromium leaves off-viewport virtual HTML
        // inputs with unpopulated 0x0 bounds while keeping visible/in-viewport fields
        // positively sized. Allow unpopulated (0x0) only on web virtual nodes; keep native
        // 0x0, positive tiny honeypots (1..15px), and asymmetric collapsed traps (e.g. 200x0)
        // strictly rejected.
        if (isWebNode(node) && node.width == 0 && node.height == 0) {
            return false
        }
        return node.width < MIN_FIELD_DIMENSION_PX || node.height < MIN_FIELD_DIMENSION_PX
    }

    private fun isHiddenByInlineStyle(node: AutofillScannedNode): Boolean {
        val style = node.htmlAttribute("style")?.lowercase() ?: return false
        return HIDDEN_INLINE_STYLE_REGEX.containsMatchIn(style)
    }

    private fun isForbiddenSecondarySemantics(node: AutofillScannedNode): Boolean {
        val htmlType = node.htmlAttribute("type")?.lowercase()
        if (htmlType == "password") return true
        val hintTokens = buildList {
            node.autofillHints.forEach { add(it.trim().lowercase()) }
            node.htmlAttribute("autocomplete")
                ?.lowercase()
                ?.split(WHITESPACE_REGEX)
                ?.forEach { if (it.isNotBlank()) add(it) }
        }
        return hintTokens.any { token ->
            token.contains("password") ||
                token.startsWith("cc-") ||
                token == "cc" ||
                token.contains("creditcard") ||
                token.contains("credit_card") ||
                token.contains("credit-card") ||
                token == "one-time-code" ||
                token == "2faappotpcode" ||
                token == "emailotpcode" ||
                token.startsWith("smsotpcode")
        }
    }

    internal fun isSameOrigin(
        candidate: AutofillScannedNode,
        focusedNode: AutofillScannedNode,
    ): Boolean {
        if (candidate.windowIndex != focusedNode.windowIndex) return false
        val focusedDomain = focusedNode.inheritedWebDomain?.trim()?.lowercase()?.ifEmpty { null }
        val candidateDomain = candidate.inheritedWebDomain?.trim()?.lowercase()?.ifEmpty { null }
        if (focusedDomain != null || candidateDomain != null) {
            if (focusedDomain == null || candidateDomain == null) return false
            if (focusedDomain != candidateDomain) return false
            val focusedScheme = focusedNode.inheritedWebScheme?.trim()?.lowercase()?.ifEmpty { null }
                ?: DEFAULT_SCHEME
            val candidateScheme = candidate.inheritedWebScheme?.trim()?.lowercase()?.ifEmpty { null }
                ?: DEFAULT_SCHEME
            return focusedScheme == candidateScheme
        }
        val focusedPkg = focusedNode.appPackage?.trim()?.lowercase()?.ifEmpty { null }
        val candidatePkg = candidate.appPackage?.trim()?.lowercase()?.ifEmpty { null }
        return focusedPkg != null && focusedPkg == candidatePkg
    }

    private fun incompatibleKindsFor(focusedKind: IdentityFieldKind): Set<IdentityFieldKind> =
        when (focusedKind) {
            IdentityFieldKind.FULL_NAME -> setOf(
                IdentityFieldKind.FIRST_NAME,
                IdentityFieldKind.MIDDLE_NAME,
                IdentityFieldKind.LAST_NAME,
            )

            IdentityFieldKind.FIRST_NAME,
            IdentityFieldKind.MIDDLE_NAME,
            IdentityFieldKind.LAST_NAME,
            -> setOf(IdentityFieldKind.FULL_NAME)

            IdentityFieldKind.FULL_ADDRESS -> setOf(
                IdentityFieldKind.ADDRESS_1,
                IdentityFieldKind.ADDRESS_2,
                IdentityFieldKind.ADDRESS_3,
            )

            IdentityFieldKind.ADDRESS_1,
            IdentityFieldKind.ADDRESS_2,
            IdentityFieldKind.ADDRESS_3,
            IdentityFieldKind.CITY,
            IdentityFieldKind.STATE,
            IdentityFieldKind.POSTAL_CODE,
            IdentityFieldKind.COUNTRY,
            IdentityFieldKind.COMPANY,
            -> setOf(IdentityFieldKind.FULL_ADDRESS)

            else -> emptySet()
        }

    internal companion object {
        const val MIN_FIELD_DIMENSION_PX = 16
        private const val DEFAULT_SCHEME = "https"
        private val WHITESPACE_REGEX = Regex("\\s+")
        private val HIDDEN_INLINE_STYLE_REGEX = Regex(
            "(?:^|;)\\s*(?:display\\s*:\\s*none|visibility\\s*:\\s*hidden|opacity\\s*:\\s*0(?:\\.0+)?(?:\\s*;|$))",
        )
    }
}
