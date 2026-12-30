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
     * duplicate-kind, hierarchy visibility, size >= 16, alpha > 0, identity-only (allowing
     * upstream Identity claims while blocking card/password/login-email/OTP/non-contact username),
     * no split+full mixing checks, and honest class chip labels.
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

        val offerPlans: List<Pair<AutoOfferFieldDescriptor, ClassScopedIdentityPlan?>> =
            if (autoOffers.isNotEmpty()) {
                autoOffers.map { offer ->
                    val plan = if (enableMultiFieldClassBindings) {
                        identityClassFillPlanner.plan(
                            offer = offer,
                            focusedNode = view.scannedNode,
                            formNodes = view.formNodes,
                            claimedAutofillIds = view.claimedAutofillIds,
                            orderedIdentityFields = orderedIdentityFields,
                            blockedSecondaryAutofillIds = view.blockedSecondaryAutofillIds,
                            loginUsernameAutofillIds = view.loginUsernameAutofillIds,
                        )
                    } else {
                        null
                    }
                    offer to plan
                }
            } else if (
                enableMultiFieldClassBindings &&
                matchedIdentityKind != null &&
                IdentityFillClass.forKind(matchedIdentityKind) != null &&
                orderedIdentityFields.isNotEmpty()
            ) {
                // Handle focused class fields with no stored value (e.g., empty ADDRESS_2):
                // if other fields in the same Identity class have values, offer the class dataset
                // instead of returning null.
                orderedIdentityFields
                    .filter { it.key is FillFieldKey.IdentityField && it.value.isNotBlank() }
                    .distinctBy { it.cipherId }
                    .take(FieldMatchCoordinator.MAX_IDENTITY_AUTO_OFFERS)
                    .mapNotNull { seed ->
                        val syntheticOffer = AutoOfferFieldDescriptor(
                            key = FillFieldKey.IdentityField(seed.cipherId, matchedIdentityKind),
                            title = matchedIdentityKind.defaultDisplayLabel,
                            subtitle = seed.itemName,
                            sensitivity = FillFieldSensitivity.PLAIN_TEXT,
                            requiresUriMatch = false,
                        )
                        val plan = identityClassFillPlanner.plan(
                            offer = syntheticOffer,
                            focusedNode = view.scannedNode,
                            formNodes = view.formNodes,
                            claimedAutofillIds = view.claimedAutofillIds,
                            orderedIdentityFields = orderedIdentityFields,
                            blockedSecondaryAutofillIds = view.blockedSecondaryAutofillIds,
                            loginUsernameAutofillIds = view.loginUsernameAutofillIds,
                        )
                        if (plan != null && plan.bindings.isNotEmpty()) {
                            syntheticOffer to plan
                        } else {
                            null
                        }
                    }
            } else {
                emptyList()
            }

        TotpDebugLog.log(
            "custom builder locked=false manual=$isManualRequest " +
                "identityKind=$matchedIdentityKind " +
                "cardExpiryFormat=$matchedCardExpiryFormat " +
                "uriMatchedCustomFields=${uriMatchedCustomFields.size} " +
                "identityFields=${orderedIdentityFields.size} " +
                "cardExpiryFields=${orderedCardExpiryFields.size} " +
                "autoOffers=${autoOffers.size} " +
                "emptyFocusOffers=${if (autoOffers.isEmpty()) offerPlans.size else 0} " +
                "inlineSpecs=${inlineSpecs.size} maxInline=$maxInline " +
                "hasTrailing=${trailingDataset != null} " +
                "offerKinds=${offerPlans.map { (offer, plan) ->
                    when (val key = plan?.bindings?.firstOrNull()?.key ?: offer.key) {
                        is FillFieldKey.IdentityField -> "identity:${key.kind}"
                        is FillFieldKey.IdentityCustomField -> "identityCustomField"
                        is FillFieldKey.LoginCustomField -> "loginCustomField"
                        is FillFieldKey.CardExpiry -> "cardExpiry:${key.format}"
                    }
                }}",
        )
        if (offerPlans.isEmpty() && !isManualRequest) {
            TotpDebugLog.log("custom builder responseNull=true reason=noAutoOffersPassive")
            return null
        }

        val responseBuilder = FillResponse.Builder()
        var specIndex = 0

        for ((offer, classPlan) in offerPlans) {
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
            val usePlan = classPlan != null &&
                (classPlan.bindings.size > 1 || !classPlan.focusedHasValue)
            val bindings = if (usePlan) {
                TotpDebugLog.log(
                    "custom classFill class=${classPlan.fillClass} " +
                        "focusedHasValue=${classPlan.focusedHasValue} " +
                        "bindings=${classPlan.bindings.size} kinds=${classPlan.boundKinds}",
                )
                classPlan.bindings
            } else {
                emptyList()
            }
            val honestDescriptor = if (usePlan) {
                offer.copy(
                    key = classPlan.bindings.first().key,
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
                    hasAutoOffersAlongside = offerPlans.isNotEmpty(),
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