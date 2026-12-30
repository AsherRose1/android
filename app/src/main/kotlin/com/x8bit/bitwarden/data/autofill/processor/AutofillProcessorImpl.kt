package com.x8bit.bitwarden.data.autofill.processor

import android.os.CancellationSignal
import android.service.autofill.FillCallback
import android.service.autofill.FillContext
import android.service.autofill.FillRequest
import android.service.autofill.SaveCallback
import android.service.autofill.SaveRequest
import com.bitwarden.core.data.manager.dispatcher.DispatcherManager
import com.bitwarden.core.data.manager.model.FlagKey
import com.bitwarden.policies.PolicyType
import com.x8bit.bitwarden.data.autofill.builder.FillResponseBuilder
import com.x8bit.bitwarden.data.autofill.builder.FilledDataBuilder
import com.x8bit.bitwarden.data.autofill.builder.SaveInfoBuilder
import com.x8bit.bitwarden.data.autofill.model.AutofillAppInfo
import com.x8bit.bitwarden.data.autofill.model.AutofillPartition
import com.x8bit.bitwarden.data.autofill.model.AutofillRequest
import com.x8bit.bitwarden.data.autofill.model.AutofillSaveItem
import com.x8bit.bitwarden.data.autofill.parser.AutofillParser
import com.x8bit.bitwarden.data.autofill.customfield.CustomFieldFillResponseBuilder
import com.x8bit.bitwarden.data.autofill.totp.TotpDebugLog
import com.x8bit.bitwarden.data.autofill.totp.TotpFillResponseBuilder
import com.x8bit.bitwarden.data.autofill.util.buildVaultItemDataset
import com.x8bit.bitwarden.data.autofill.util.createAutofillSavedItemIntentSender
import com.x8bit.bitwarden.data.autofill.util.fillableAutofillIds
import com.x8bit.bitwarden.data.autofill.util.logName
import com.x8bit.bitwarden.data.autofill.util.toAutofillSaveItem
import com.x8bit.bitwarden.data.autofill.util.toSaveItemWithEarlierUsername
import com.x8bit.bitwarden.data.platform.manager.FeatureFlagManager
import com.x8bit.bitwarden.data.platform.manager.PolicyManager
import com.x8bit.bitwarden.data.platform.repository.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import timber.log.Timber

/**
 * The default implementation of [AutofillProcessor]. Its purpose is to handle autofill related
 * processing.
 */
@Suppress("LongParameterList")
class AutofillProcessorImpl(
    dispatcherManager: DispatcherManager,
    private val featureFlagManager: FeatureFlagManager,
    private val policyManager: PolicyManager,
    private val filledDataBuilder: FilledDataBuilder,
    private val fillResponseBuilder: FillResponseBuilder,
    private val parser: AutofillParser,
    private val saveInfoBuilder: SaveInfoBuilder,
    private val settingsRepository: SettingsRepository,
    private val totpFillResponseBuilder: TotpFillResponseBuilder,
    private val customFieldFillResponseBuilder: CustomFieldFillResponseBuilder,
) : AutofillProcessor {

    /**
     * The coroutine scope for launching asynchronous operations.
     */
    private val scope: CoroutineScope = CoroutineScope(dispatcherManager.unconfined)

    /**
     * The job being used to process the fill request.
     */
    private var job: Job = Job().apply { complete() }

    override fun processFillRequest(
        autofillAppInfo: AutofillAppInfo,
        cancellationSignal: CancellationSignal,
        fillCallback: FillCallback,
        request: FillRequest,
    ) {
        TotpDebugLog.init(autofillAppInfo.context)
        TotpDebugLog.log("processor fillRequest id=${request.id} contexts=${request.fillContexts.size}")
        Timber.d("Begin processing Autofill fill request -- ${request.id}")
        // Set the listener so that any long running work is cancelled when it is no longer needed.
        cancellationSignal.setOnCancelListener {
            Timber.d("Autofill job cancelled")
            job.cancel()
        }
        // Process the OS data and handle invoking the callback with the result.
        job.cancel()
        job = scope.launch {
            process(
                autofillAppInfo = autofillAppInfo,
                fillCallback = fillCallback,
                fillRequest = request,
            )
        }
    }

    override fun processSaveRequest(
        autofillAppInfo: AutofillAppInfo,
        request: SaveRequest,
        saveCallback: SaveCallback,
    ) {
        TotpDebugLog.log("processor saveRequest contexts=${request.fillContexts.size}")
        if (settingsRepository.isAutofillSavePromptDisabled) {
            Timber.d("Autofill save skipped: SAVE_PROMPT_DISABLED")
            saveCallback.onSuccess()
            return
        }

        if (policyManager.getActivePolicies(PolicyType.ORGANIZATION_DATA_OWNERSHIP).any()) {
            saveCallback.onSuccess()
            return
        }

        // The flag is read again here, so if it changed since the fill request this can differ from
        // what was used to build the save info. The worst case is the original behavior, a save
        // from the last screen only, without the username from an earlier screen.
        if (featureFlagManager.getFeatureFlag(FlagKey.AutofillImprovements)) {
            saveFromAllScreens(
                autofillAppInfo = autofillAppInfo,
                request = request,
                saveCallback = saveCallback,
            )
        } else {
            saveFromLastScreen(
                autofillAppInfo = autofillAppInfo,
                request = request,
                saveCallback = saveCallback,
            )
        }
    }

    /**
     * Process the [request] using only the last fill context. This is how a save request is
     * handled when the autofill improvements are not enabled.
     */
    private fun saveFromLastScreen(
        autofillAppInfo: AutofillAppInfo,
        request: SaveRequest,
        saveCallback: SaveCallback,
    ) {
        request
            .fillContexts
            .lastOrNull()
            ?.structure
            ?.let { assistStructure ->
                val autofillRequest = parser.parseForSave(
                    assistStructure = assistStructure,
                    autofillAppInfo = autofillAppInfo,
                )

                when (autofillRequest) {
                    is AutofillRequest.Fillable -> {
                        autofillRequest
                            .toAutofillSaveItem()
                            ?.let { autofillSaveItem ->
                                createAutofillSavedItemIntentSender(
                                    autofillAppInfo = autofillAppInfo,
                                    autofillSaveItem = autofillSaveItem,
                                )
                            }
                            ?.let { saveCallback.onSuccess(it) }
                            ?: run {
                                Timber.d(
                                    "Autofill save skipped: NO_SAVE_ITEM " +
                                        "partition=${autofillRequest.partition.logName}",
                                )
                                saveCallback.onSuccess()
                            }
                    }

                    AutofillRequest.Unfillable -> saveCallback.onSuccess()
                }
            }
            ?: run {
                Timber.d("Autofill save skipped: SAVE_NO_FILL_CONTEXT")
                saveCallback.onSuccess()
            }
    }

    /**
     * Process the [request] using every fill context, so that a login that is split over more
     * than one screen is saved with the username from an earlier screen. This is how a save
     * request is handled when the autofill improvements are enabled.
     */
    private fun saveFromAllScreens(
        autofillAppInfo: AutofillAppInfo,
        request: SaveRequest,
        saveCallback: SaveCallback,
    ) {
        if (request.fillContexts.lastOrNull()?.structure == null) {
            Timber.d("Autofill save skipped: SAVE_NO_FILL_CONTEXT")
            saveCallback.onSuccess()
            return
        }

        // A login split over more than one screen has one fill context per screen, so every
        // context is parsed. Each entry is null when that context has nothing to save.
        val saveItems = request
            .fillContexts
            .map { fillContext ->
                fillContext.toSaveItemOrNull(autofillAppInfo = autofillAppInfo)
            }

        Timber.d(
            "Autofill save request: contexts=${saveItems.size} " +
                "withItem=${saveItems.count { it != null }}",
        )

        // The last screen decides whether there is anything to save, the same as when there is
        // only one screen. Earlier screens only add to it, see below.
        if (saveItems.lastOrNull() == null) {
            saveCallback.onSuccess()
            return
        }

        saveItems
            .filterNotNull()
            .toSaveItemWithEarlierUsername()
            ?.also { saveItem ->
                // Presence only, never the values.
                val login = saveItem as? AutofillSaveItem.Login
                Timber.d(
                    "Autofill save request item=${saveItem.logName} " +
                        "hasUsername=${!login?.username.isNullOrBlank()} " +
                        "hasPassword=${!login?.password.isNullOrBlank()}",
                )
            }
            // A login with no password (for example, when the flow stopped on the username
            // screen) is not worth saving.
            ?.takeUnless { it is AutofillSaveItem.Login && it.password.isNullOrBlank() }
            ?.let { autofillSaveItem ->
                createAutofillSavedItemIntentSender(
                    autofillAppInfo = autofillAppInfo,
                    autofillSaveItem = autofillSaveItem,
                )
            }
            ?.let { saveCallback.onSuccess(it) }
            ?: saveCallback.onSuccess()
    }

    /**
     * Parse this [FillContext] into the [AutofillSaveItem] to save, or null if the context has no
     * structure or nothing to save.
     */
    private fun FillContext.toSaveItemOrNull(autofillAppInfo: AutofillAppInfo): AutofillSaveItem? {
        val assistStructure = structure ?: return null
        val autofillRequest = parser.parseForSave(
            assistStructure = assistStructure,
            autofillAppInfo = autofillAppInfo,
        )
        return when (autofillRequest) {
            is AutofillRequest.Fillable -> {
                autofillRequest.toAutofillSaveItem() ?: run {
                    Timber.d(
                        "Autofill save skipped: NO_SAVE_ITEM " +
                            "partition=${autofillRequest.partition.logName}",
                    )
                    null
                }
            }

            AutofillRequest.Unfillable -> null
        }
    }

    /**
     * Process the [fillRequest] and invoke the [FillCallback] with the response.
     */
    private suspend fun process(
        autofillAppInfo: AutofillAppInfo,
        fillCallback: FillCallback,
        fillRequest: FillRequest,
    ) {
        // Parse the OS data into an [AutofillRequest] for easier processing.
        val autofillRequest = parser.parse(
            autofillAppInfo = autofillAppInfo,
            fillRequest = fillRequest,
        )
        TotpDebugLog.log(
            "processor parsed=" + when (autofillRequest) {
                is AutofillRequest.Fillable ->
                    "Fillable partition=${autofillRequest.partition::class.simpleName} " +
                        "hasUri=${autofillRequest.uri != null} " +
                        "hasFallback=${autofillRequest.fallbackPartition != null}"
                AutofillRequest.Unfillable -> "Unfillable"
            },
        )
        when (autofillRequest) {
            is AutofillRequest.Fillable -> {
                Timber.d("Autofill request is Fillable -- ${fillRequest.id}")
                var activeRequest = autofillRequest
                val totpPartition = activeRequest.partition
                if (totpPartition is AutofillPartition.Totp) {
                    val totpResponse = totpFillResponseBuilder.build(
                        autofillAppInfo = autofillAppInfo,
                        autofillRequest = activeRequest,
                        totpPartition = totpPartition,
                    )
                    TotpDebugLog.log("processor totpResponseNull=${totpResponse == null}")
                    if (totpResponse != null) {
                        @Suppress("TooGenericExceptionCaught")
                        try {
                            Timber.d("Autofill request success: Totp -- ${fillRequest.id}")
                            fillCallback.onSuccess(totpResponse)
                        } catch (e: RuntimeException) {
                            Timber.e(e, "Autofill Error")
                        }
                        return
                    }
                    // B2: fall through to upstream partition/SaveInfo instead of returning null.
                    val fallback = activeRequest.fallbackPartition
                    if (fallback == null) {
                        fillCallback.onSuccess(null)
                        return
                    }
                    TotpDebugLog.log(
                        "processor totpFallback=${fallback::class.simpleName}",
                    )
                    activeRequest = activeRequest.copy(
                        partition = fallback,
                        uri = activeRequest.fallbackUri ?: activeRequest.uri,
                        fallbackPartition = null,
                        fallbackUri = null,
                    )
                }
                val customPartition = activeRequest.partition
                if (customPartition is AutofillPartition.CustomField) {
                    val customResponse = customFieldFillResponseBuilder.build(
                        autofillAppInfo = autofillAppInfo,
                        autofillRequest = activeRequest,
                        customFieldPartition = customPartition,
                    )
                    TotpDebugLog.log("processor customFieldResponseNull=${customResponse == null}")
                    if (customResponse != null) {
                        @Suppress("TooGenericExceptionCaught")
                        try {
                            fillCallback.onSuccess(customResponse)
                        } catch (e: RuntimeException) {
                            Timber.e(e, "Autofill Error")
                        }
                        return
                    }
                    // B2: fall through to upstream partition/SaveInfo instead of returning null.
                    val fallback = activeRequest.fallbackPartition
                    if (fallback == null) {
                        fillCallback.onSuccess(null)
                        return
                    }
                    TotpDebugLog.log(
                        "processor customFallback=${fallback::class.simpleName}",
                    )
                    activeRequest = activeRequest.copy(
                        partition = fallback,
                        uri = activeRequest.fallbackUri ?: activeRequest.uri,
                        fallbackPartition = null,
                        fallbackUri = null,
                    )
                }
                // Fulfill the [activeRequest].
                val filledData = filledDataBuilder.build(
                    autofillRequest = activeRequest,
                )
                val saveInfo = saveInfoBuilder.build(
                    autofillPartition = activeRequest.partition,
                    fillRequest = fillRequest,
                    packageName = activeRequest.packageName,
                )

                // Contact-form email/phone regression fix: when upstream claimed an email/phone
                // field as Login.Username, the vault is UNLOCKED, and zero saved Login ciphers
                // matched this URI, offer Identity email/phone while keeping the upstream vault
                // item dataset and SaveInfo intact. Locked vaults and matched logins stay 100%
                // untouched on upstream.
                val fallbackCustom = activeRequest.fallbackCustomFieldPartition
                if (fallbackCustom != null &&
                    activeRequest.partition is AutofillPartition.Login &&
                    !filledData.isVaultLocked &&
                    filledData.filledPartitions.isEmpty()
                ) {
                    val vaultItemDataset = if (filledData.fillableAutofillIds.isNotEmpty()) {
                        filledData.buildVaultItemDataset(autofillAppInfo = autofillAppInfo)
                    } else {
                        null
                    }
                    val fallbackRequest = activeRequest.copy(
                        partition = fallbackCustom,
                        uri = activeRequest.fallbackCustomFieldUri ?: activeRequest.uri,
                        fallbackPartition = null,
                        fallbackUri = null,
                        fallbackCustomFieldPartition = null,
                        fallbackCustomFieldUri = null,
                    )
                    val customResponse = customFieldFillResponseBuilder.build(
                        autofillAppInfo = autofillAppInfo,
                        autofillRequest = fallbackRequest,
                        customFieldPartition = fallbackCustom,
                        saveInfo = saveInfo,
                        trailingDataset = vaultItemDataset,
                    )
                    TotpDebugLog.log(
                        "processor loginEmailPhoneFallbackResponseNull=${customResponse == null}",
                    )
                    if (customResponse != null) {
                        @Suppress("TooGenericExceptionCaught")
                        try {
                            fillCallback.onSuccess(customResponse)
                        } catch (e: RuntimeException) {
                            Timber.e(e, "Autofill Error")
                        }
                        return
                    }
                }

                // Load the filledData and saveInfo into a FillResponse.
                val response = fillResponseBuilder.build(
                    autofillAppInfo = autofillAppInfo,
                    filledData = filledData,
                    saveInfo = saveInfo,
                )

                @Suppress("TooGenericExceptionCaught")
                try {
                    Timber.d("Autofill request success: Fillable -- ${fillRequest.id}")
                    fillCallback.onSuccess(response)
                } catch (e: RuntimeException) {
                    // This is to catch any TransactionTooLargeExceptions that could occur here.
                    // These exceptions get wrapped as a RuntimeException.
                    Timber.e(e, "Autofill Error")
                }
            }

            AutofillRequest.Unfillable -> {
                // If we are unable to fulfill the request, we should invoke the callback
                // with null. This effectively disables autofill for this view set and
                // allows the [AutofillService] to be unbound.
                Timber.d("Autofill request success: Unfillable -- ${fillRequest.id}")
                fillCallback.onSuccess(null)
            }
        }
    }
}
