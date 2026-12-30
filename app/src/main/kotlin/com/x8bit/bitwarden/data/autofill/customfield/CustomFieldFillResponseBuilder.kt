package com.x8bit.bitwarden.data.autofill.customfield

import android.service.autofill.Dataset
import android.service.autofill.FillResponse
import android.service.autofill.SaveInfo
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
    /**
     * Class-scoped multi-field identity planner (replaces whole-form harvesting).
     */
    private val identityClassFillPlanner: IdentityClassFillPlanner =
        IdentityClassFillPlanner(identityFieldMatcher)

    /**
     * Enabled by owner decision (Dec 29) for this personal fork: class scoping ensures tapping
     * Name cannot leak Address, Contact, or Card fields (Card stays strictly upstream-only and the
     * fork never extracts card number/CSC). Android's `setAuthentication()` callback supplies only
     * the saved `AssistStructure` snapshot from `onFillRequest()`, never a live post-tap
     * structure; snapshot-only verification (with inherent within-class CSS-hidden/off-screen
     * residual risk) is explicitly accepted while [IdentityClassFillPlanner] enforces same-origin,
     * duplicate-kind, hierarchy visibility, size >= 16, alpha > 0, unclaimed-secondary, no
     * split+full mixing checks, and honest class chip labels.
     */
    internal var enableMultiFieldClassBindings: Boolean = true

    suspend fun build(
        autofillAppInfo: AutofillAppInfo,
        autofillRequest: AutofillRequest.Fillable,
        customFieldPartition: AutofillPartition.CustomField,
        saveInfo: SaveInfo? = null,
        trailingDataset: Dataset? = null,
    ): FillResponse? {
        val uri = autofillRequest.uri ?: return null
        if (liveStructureUriExtractor.isBlockListedUri(uri)) return null

        val view = customFieldPartition.view
        val autofillId = view.data.autofillId
        val isManualRequest = view.isManualRequest
        val context = autofillAppInfo.context
        val inlineSpecs = autofillRequest.inlinePresentationSpecs.orEmpty()
        val maxInline = if (trailingDataset != null) {
            (autofillRequest.maxInlineSuggestionsCount - 1).coerceAtLeast(0)
        } else {
            autofillRequest.maxInlineSuggestionsCount
        }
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

        // Card expiry: only decrypt Card items when the focused field is an expiry field.
        val matchedCardExpiryFormat = cardExpiryMatcher.match(view.scannedNode)
        val orderedCardExpiryFields = if (matchedCardExpiryFormat != null) {
            vaultGateway
                .loadOrderedCardExpiryFields(format = matchedCardExpiryFormat)
                .flatMap { it.fields }
        } else {
            emptyList()
        }

        // Load Identity items (built-in + custom Text fields, B7) when the focused field matches
        // an Identity kind OR is a non-card-expiry custom candidate (so Identity custom fields like
        // "father's name" can auto-offer on name match).
        val matchedIdentityKind = identityFieldMatcher.match(view.scannedNode)
        val orderedIdentityFields = if (matchedIdentityKind != null || matchedCardExpiryFormat == null) {
            vaultGateway
                .loadOrderedIdentityFields()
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
                        is FillFieldKey.IdentityCustomField -> "identityCustomField"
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
                is FillFieldKey.IdentityField,
                is FillFieldKey.IdentityCustomField,
                -> BitwardenDrawable.ic_id_card
                is FillFieldKey.CardExpiry -> BitwardenDrawable.ic_payment_card
                is FillFieldKey.LoginCustomField -> iconRes
            }
            val classPlan = if (enableMultiFieldClassBindings) {
                identityClassFillPlanner.plan(
                    offer = offer,
                    focusedNode = view.scannedNode,
                    formNodes = view.formNodes,
                    claimedAutofillIds = view.claimedAutofillIds,
                    orderedIdentityFields = orderedIdentityFields,
                )
            } else {
                null
            }
            val bindings = if (classPlan != null && classPlan.bindings.size > 1) {
                TotpDebugLog.log(
                    "custom classFill class=${classPlan.fillClass} " +
                        "bindings=${classPlan.bindings.size} kinds=${classPlan.boundKinds}",
                )
                classPlan.bindings
            } else {
                emptyList()
            }
            val honestDescriptor = if (classPlan != null && bindings.size > 1) {
                offer.copy(
                    title = classPlan.chipTitle,
                    subtitle = classPlan.chipSubtitle,
                )
            } else {
                offer
            }
            responseBuilder.addDataset(
                datasetFactory.buildAutoOfferDataset(
                    context = context,
                    descriptor = honestDescriptor,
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

        trailingDataset?.let { responseBuilder.addDataset(it) }
        saveInfo?.let { responseBuilder.setSaveInfo(it) }
        return responseBuilder.build()
    }
}