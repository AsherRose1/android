package com.x8bit.bitwarden.data.autofill.customfield

import android.service.autofill.FillResponse
import com.bitwarden.ui.platform.resource.BitwardenDrawable
import com.x8bit.bitwarden.data.autofill.model.AutofillAppInfo
import com.x8bit.bitwarden.data.autofill.model.AutofillPartition
import com.x8bit.bitwarden.data.autofill.model.AutofillRequest
import android.widget.RemoteViews
import androidx.compose.ui.graphics.toArgb
import com.bitwarden.ui.platform.theme.color.darkBitwardenColorScheme
import com.bitwarden.ui.platform.theme.color.lightBitwardenColorScheme
import com.x8bit.bitwarden.R
import com.x8bit.bitwarden.ui.autofill.util.isSystemDarkMode
import com.x8bit.bitwarden.data.autofill.totp.TotpDebugLog
import javax.inject.Inject

/**
 * Builds the [FillResponse] for [AutofillPartition.CustomField], bypassing upstream's
 * `FillResponseBuilderImpl` so no unconditional vault/unlock dataset or `SaveInfo` is added.
 *
 * Rules:
 * - Locked vault + passive focus (`!isManualRequest`): returns `null` (zero nagging).
 * - Locked vault + manual request (`isManualRequest`): returns single `"Unlock Bitwarden"` dataset.
 * - Unlocked vault + passive focus: returns auto-matched custom/identity datasets (or `null` if 0).
 * - Unlocked vault + manual request: returns auto-matched datasets (if any) PLUS a manual picker
 *   entry (`"Choose another field…"` or `"Fill custom or identity field"`).
 */
class CustomFieldFillResponseBuilder @Inject constructor(
    private val vaultGateway: CustomFieldVaultGateway,
    private val identityFieldMatcher: IdentityFieldMatcher,
    private val cardExpiryMatcher: CardExpiryMatcher,
    private val fieldMatchCoordinator: FieldMatchCoordinator,
    private val datasetFactory: CustomFieldDatasetFactory,
    private val liveStructureUriExtractor: LiveStructureUriExtractor,
) {

    suspend fun build(
        autofillAppInfo: AutofillAppInfo,
        autofillRequest: AutofillRequest.Fillable,
        customFieldPartition: AutofillPartition.CustomField,
    ): FillResponse? {
        val uri = autofillRequest.uri ?: return null
        if (liveStructureUriExtractor.isBlockListedUri(uri)) return null

        val view = customFieldPartition.view
        val autofillId = view.data.autofillId
        val isManualRequest = view.isManualRequest
        val context = autofillAppInfo.context
        val inlineSpecs = autofillRequest.inlinePresentationSpecs.orEmpty()
        val maxInline = autofillRequest.maxInlineSuggestionsCount
        val iconRes = BitwardenDrawable.logo_bitwarden_icon

        val buildMenuPresentation: (String, String, Int) -> RemoteViews =
            { title, subtitle, icon ->
                val colorScheme = if (context.isSystemDarkMode) {
                    darkBitwardenColorScheme
                } else {
                    lightBitwardenColorScheme
                }
                RemoteViews(autofillAppInfo.packageName, R.layout.autofill_remote_view).apply {
                    setTextViewText(R.id.title, title)
                    setTextViewText(R.id.subtitle, subtitle)
                    setImageViewResource(R.id.icon, icon)
                    setInt(R.id.container, "setBackgroundColor", colorScheme.background.primary.toArgb())
                    setInt(R.id.title, "setTextColor", colorScheme.text.primary.toArgb())
                    setInt(R.id.subtitle, "setTextColor", colorScheme.text.secondary.toArgb())
                }
            }

        if (vaultGateway.isVaultLocked()) {
            TotpDebugLog.log(
                "custom builder locked=true manual=$isManualRequest " +
                    "responseNull=${!isManualRequest}",
            )
            if (!isManualRequest) return null
            val spec = if (maxInline > 0) inlineSpecs.firstOrNull() else null
            val unlockDataset = datasetFactory.buildManualPickerDataset(
                context = context,
                autofillId = autofillId,
                expectedUri = uri,
                isVaultLocked = true,
                hasAutoOffersAlongside = false,
                iconRes = iconRes,
                inlinePresentationSpec = spec,
                buildMenuPresentation = buildMenuPresentation,
            )
            return FillResponse.Builder().addDataset(unlockDataset).build()
        }

        val isBrowserFallback = liveStructureUriExtractor.isBrowserPackageFallbackUri(uri)
        val uriMatchedCustomFields = if (isBrowserFallback) {
            emptyList()
        } else {
            vaultGateway
                .loadUriMatchedLoginCustomFields(liveUri = uri)
                .flatMap { it.fields }
        }

        // Fast-path: only decrypt Identity items on passive focus if the focused node actually
        // matches an explicit, non-sensitive IdentityFieldKind.
        val matchedIdentityKind = identityFieldMatcher.match(view.scannedNode)
        val orderedIdentityFields = if (matchedIdentityKind != null) {
            vaultGateway
                .loadOrderedIdentityFields()
                .flatMap { it.fields }
        } else {
            emptyList()
        }

        // Card expiry: only decrypt Card items when the focused field is an expiry field.
        val matchedCardExpiryFormat = cardExpiryMatcher.match(view.scannedNode)
        val orderedCardExpiryFields = if (matchedCardExpiryFormat != null) {
            vaultGateway
                .loadOrderedCardExpiryFields(format = matchedCardExpiryFormat)
                .flatMap { it.fields }
        } else {
            emptyList()
        }

        val autoOffers = fieldMatchCoordinator.matchForSingleNode(
            focusedNode = view.scannedNode,
            uriMatchedCustomFields = uriMatchedCustomFields,
            orderedIdentityFields = orderedIdentityFields,
            orderedCardExpiryFields = orderedCardExpiryFields,
        )

        TotpDebugLog.log(
            "custom builder locked=false manual=$isManualRequest " +
                "identityKind=$matchedIdentityKind " +
                "cardExpiryFormat=$matchedCardExpiryFormat " +
                "uriMatchedCustomFields=${uriMatchedCustomFields.size} " +
                "identityFields=${orderedIdentityFields.size} " +
                "cardExpiryFields=${orderedCardExpiryFields.size} " +
                "autoOffers=${autoOffers.size} " +
                "offerKinds=${autoOffers.map { offer ->
                    when (val key = offer.key) {
                        is FillFieldKey.IdentityField -> "identity:${key.kind}"
                        is FillFieldKey.LoginCustomField -> "loginCustomField"
                        is FillFieldKey.CardExpiry -> "cardExpiry:${key.format}"
                    }
                }}",
        )
        if (autoOffers.isEmpty() && !isManualRequest) {
            TotpDebugLog.log("custom builder responseNull=true reason=noAutoOffersPassive")
            return null
        }

        val responseBuilder = FillResponse.Builder()
        var specIndex = 0

        for (offer in autoOffers) {
            val spec = if (specIndex < maxInline) {
                inlineSpecs.getOrNull(specIndex) ?: inlineSpecs.lastOrNull()
            } else {
                null
            }
            specIndex++
            val offerIcon = when (offer.key) {
                is FillFieldKey.IdentityField -> BitwardenDrawable.ic_id_card
                is FillFieldKey.CardExpiry -> BitwardenDrawable.ic_payment_card
                is FillFieldKey.LoginCustomField -> iconRes
            }
            val bindings = wholeFormIdentityBindings(offer, view.formNodes, orderedIdentityFields)
            if (bindings.isNotEmpty()) {
                TotpDebugLog.log(
                    "custom wholeForm bindings=${bindings.size} kinds=" +
                        bindings.map { (it.key as? FillFieldKey.IdentityField)?.kind },
                )
            }
            responseBuilder.addDataset(
                datasetFactory.buildAutoOfferDataset(
                    context = context,
                    descriptor = offer,
                    autofillId = autofillId,
                    expectedUri = uri,
                    iconRes = offerIcon,
                    inlinePresentationSpec = spec,
                    buildMenuPresentation = buildMenuPresentation,
                    bindings = bindings,
                ),
            )
        }

        if (isManualRequest) {
            val spec = if (specIndex < maxInline) {
                inlineSpecs.getOrNull(specIndex) ?: inlineSpecs.lastOrNull()
            } else {
                null
            }
            responseBuilder.addDataset(
                datasetFactory.buildManualPickerDataset(
                    context = context,
                    autofillId = autofillId,
                    expectedUri = uri,
                    isVaultLocked = false,
                    hasAutoOffersAlongside = autoOffers.isNotEmpty(),
                    iconRes = iconRes,
                    inlinePresentationSpec = spec,
                    buildMenuPresentation = buildMenuPresentation,
                ),
            )
        }

        return responseBuilder.build()
    }

    /**
     * Whole-form identity: when the offer is an Identity field, bind every other form node
     * that matches an Identity kind on the SAME identity item (name/email/phone/address/...).
     * Excludes USERNAME (login piggyback); matcher hard-rejects password/card/OTP/search.
     */
    private fun wholeFormIdentityBindings(
        offer: AutoOfferFieldDescriptor,
        formNodes: List<com.x8bit.bitwarden.data.autofill.parser.AutofillScannedNode>,
        orderedIdentityFields: List<ResolvedFillField>,
    ): List<FieldFillBinding> {
        val offerKey = offer.key as? FillFieldKey.IdentityField ?: return emptyList()
        val seenKinds = mutableSetOf<IdentityFieldKind>()
        val seenIds = mutableSetOf<android.view.autofill.AutofillId>()
        return formNodes.mapNotNull { node ->
            val id = node.autofillId ?: return@mapNotNull null
            if (!seenIds.add(id)) return@mapNotNull null
            val kind = identityFieldMatcher.match(node) ?: return@mapNotNull null
            if (kind == IdentityFieldKind.USERNAME) return@mapNotNull null
            if (!seenKinds.add(kind)) return@mapNotNull null
            val field = orderedIdentityFields.firstOrNull {
                it.cipherId == offerKey.cipherId &&
                    (it.key as? FillFieldKey.IdentityField)?.kind == kind &&
                    it.value.isNotBlank()
            } ?: return@mapNotNull null
            FieldFillBinding(autofillId = id, key = field.key, requiresUriMatch = false)
        }
    }
}