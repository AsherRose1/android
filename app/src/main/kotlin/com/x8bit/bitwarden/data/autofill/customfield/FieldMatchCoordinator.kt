package com.x8bit.bitwarden.data.autofill.customfield

import javax.inject.Inject

import com.x8bit.bitwarden.data.autofill.parser.AutofillScannedNode

/**
 * Coordinates automatic single-field offer matching across:
 * 1. URI-matched Login custom fields (`Text` + `Linked`) — higher specificity, checked first.
 * 2. Vault Identity fields (non-sensitive only) — offered when the focused field matches standard
 *    identity semantics and no Login custom field took priority.
 *
 * Security invariant: emits [AutoOfferFieldDescriptor]s containing ONLY labels and item names —
 * NEVER field values.
 *
 * Whole-form readiness: a future whole-form autofill increment can call [matchForSingleNode]
 * over `AutofillNodeScanner.scanAllUnclaimedEditableNodes(...)` to build multi-field bindings.
 */
class FieldMatchCoordinator @Inject constructor(
    private val customFieldMatcher: CustomFieldMatcher,
    private val identityFieldMatcher: IdentityFieldMatcher,
    private val cardExpiryMatcher: CardExpiryMatcher = CardExpiryMatcher(),
) {

    /**
     * Computes up to [maxAutoOffers] presentation-only dataset descriptors for [focusedNode].
     *
     * @param uriMatchedCustomFields Resolved `Text`/`Linked` fields from URI-matched active Login
     * items (empty when the URI fell back to a browser package name or had no Login matches).
     * @param orderedIdentityFields Resolved non-sensitive Identity fields already sorted in
     * deterministic Identity item order (`favorite` desc → `revisionDate` desc → `name` asc).
     */
    fun matchForSingleNode(
        focusedNode: AutofillScannedNode,
        uriMatchedCustomFields: List<ResolvedFillField>,
        orderedIdentityFields: List<ResolvedFillField>,
        orderedCardExpiryFields: List<ResolvedFillField> = emptyList(),
        maxAutoOffers: Int = DEFAULT_MAX_AUTO_OFFERS,
    ): List<AutoOfferFieldDescriptor> {
        val offers = mutableListOf<AutoOfferFieldDescriptor>()

        // 0. Card expiry (only when the focused field is an expiry field; fields were
        //    pre-rendered in that field's format by the gateway).
        if (orderedCardExpiryFields.isNotEmpty() &&
            cardExpiryMatcher.match(focusedNode) != null
        ) {
            for (field in orderedCardExpiryFields.take(MAX_CARD_AUTO_OFFERS)) {
                if (offers.size >= maxAutoOffers) break
                offers.add(
                    AutoOfferFieldDescriptor(
                        key = field.key,
                        title = field.label,
                        subtitle = field.itemName,
                        sensitivity = field.sensitivity,
                        requiresUriMatch = false,
                    ),
                )
            }
        }

        // 1. URI-matched Login custom fields (most specific to this site/app).
        val customMatches = customFieldMatcher.match(
            node = focusedNode,
            candidates = uriMatchedCustomFields,
        )
        for (match in customMatches) {
            if (offers.size >= maxAutoOffers) break
            val field = match.field
            val subtitle = if (field.sensitivity == FillFieldSensitivity.LINKED_PASSWORD) {
                "${field.itemName} · password"
            } else {
                field.itemName
            }
            offers.add(
                AutoOfferFieldDescriptor(
                    key = field.key,
                    title = field.label,
                    subtitle = subtitle,
                    sensitivity = field.sensitivity,
                    requiresUriMatch = true,
                ),
            )
        }

        // 2. Identity custom Text fields (B7: exact/normalized name match, e.g. "father's name").
        if (offers.size < maxAutoOffers && orderedIdentityFields.isNotEmpty()) {
            val identityCustomFields = orderedIdentityFields.filter {
                it.key is FillFieldKey.IdentityCustomField
            }
            val identityCustomMatches = customFieldMatcher.match(
                node = focusedNode,
                candidates = identityCustomFields,
            )
            for (match in identityCustomMatches) {
                if (offers.size >= maxAutoOffers) break
                val field = match.field
                offers.add(
                    AutoOfferFieldDescriptor(
                        key = field.key,
                        title = field.label,
                        subtitle = field.itemName,
                        sensitivity = field.sensitivity,
                        requiresUriMatch = false,
                    ),
                )
            }
        }

        // 3. Built-in Identity fields by field semantics (only if room remains and node matches an
        //    explicit, non-sensitive IdentityFieldKind).
        if (offers.size < maxAutoOffers && orderedIdentityFields.isNotEmpty()) {
            val matchedKind = identityFieldMatcher.match(focusedNode)
            if (matchedKind != null) {
                val matchingIdentityFields = orderedIdentityFields.filter { resolved ->
                    (resolved.key as? FillFieldKey.IdentityField)?.kind == matchedKind
                }
                val identityCap = minOf(MAX_IDENTITY_AUTO_OFFERS, maxAutoOffers - offers.size)
                for (field in matchingIdentityFields.take(identityCap)) {
                    offers.add(
                        AutoOfferFieldDescriptor(
                            key = field.key,
                            title = field.label,
                            subtitle = field.itemName,
                            sensitivity = field.sensitivity,
                            requiresUriMatch = false,
                        ),
                    )
                }
            }
        }

        return offers
    }

    companion object {
        const val DEFAULT_MAX_AUTO_OFFERS = 5
        const val MAX_IDENTITY_AUTO_OFFERS = 3
        const val MAX_CARD_AUTO_OFFERS = 3
    }
}