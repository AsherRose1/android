package com.x8bit.bitwarden.data.autofill.customfield

import android.view.autofill.AutofillId
import com.x8bit.bitwarden.data.autofill.parser.AutofillScannedNode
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
)

/**
 * Replaces whole-form identity harvesting with strictly class-scoped identity fills:
 * - [IdentityFillClass.NAME]: first / middle / last / full name (no split+full mixing)
 * - [IdentityFillClass.CONTACT]: email / phone
 * - [IdentityFillClass.ADDRESS]: street lines / full address / city / state / postal / country /
 *   company (no split+full mixing)
 * - `USERNAME` is never included in multi-field fills.
 * - Card fields stay strictly on upstream's `AutofillPartition.Card` path.
 *
 * Safety filters enforced on every secondary (non-focused) node:
 * 1. Hierarchy-visible (`isVisible`, which already checks all ancestor nodes), enabled, editable.
 * 2. Reasonably sized (`width >= MIN_FIELD_DIMENSION_PX && height >= MIN_FIELD_DIMENSION_PX`) and
 *    non-zero `alpha > 0f`.
 * 3. Same-origin as the focused node (matching `windowIndex`, scheme + domain for web nodes, or
 *    null domain + matching `appPackage` for native app nodes).
 * 4. Not claimed by upstream (`autofillId !in claimedAutofillIds`).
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
        claimedAutofillIds: Set<AutofillId>,
        orderedIdentityFields: List<ResolvedFillField>,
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

        val focusedField = availableFieldsByKind[offerKey.kind] ?: return null
        val excludedIncompatibleKinds = incompatibleKindsFor(offerKey.kind)

        // Collect all eligible same-origin, visible, sized, unclaimed secondary nodes in this class.
        val candidatesByKind = LinkedHashMap<IdentityFieldKind, MutableList<AutofillScannedNode>>()
        val seenIds = mutableSetOf(focusedId)
        for (node in formNodes) {
            val id = node.autofillId ?: continue
            if (!seenIds.add(id)) continue
            if (!isSafeSecondaryNode(node, focusedNode, claimedAutofillIds)) continue
            val kind = identityFieldMatcher.match(node) ?: continue
            if (kind !in fillClass.kinds) continue
            if (kind == offerKey.kind || kind in excludedIncompatibleKinds) continue
            candidatesByKind.getOrPut(kind) { mutableListOf() }.add(node)
        }

        val bindings = mutableListOf(
            FieldFillBinding(
                autofillId = focusedId,
                key = focusedField.key,
                requiresUriMatch = false,
            ),
        )
        val boundKinds = mutableListOf(offerKey.kind)

        // Bind a secondary kind ONLY if exactly one safe candidate matched it and the cipher
        // has a non-blank value for that kind.
        for ((kind, nodes) in candidatesByKind) {
            if (nodes.size != 1) continue
            val field = availableFieldsByKind[kind] ?: continue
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

        val isMultiField = bindings.size > 1
        val chipTitle = if (isMultiField) fillClass.displayLabel else offer.title
        val chipSubtitle = if (isMultiField) {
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
        )
    }

    internal fun isSafeSecondaryNode(
        node: AutofillScannedNode,
        focusedNode: AutofillScannedNode,
        claimedAutofillIds: Set<AutofillId>,
    ): Boolean {
        val id = node.autofillId ?: return false
        if (id in claimedAutofillIds) return false
        if (!node.isEditable || !node.isVisible || !node.isEnabled) return false
        if (node.width < MIN_FIELD_DIMENSION_PX || node.height < MIN_FIELD_DIMENSION_PX) {
            return false
        }
        if (node.alpha <= 0f) return false
        return isSameOrigin(node, focusedNode)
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
    }
}
