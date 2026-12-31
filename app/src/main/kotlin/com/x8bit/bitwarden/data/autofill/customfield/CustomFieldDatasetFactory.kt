package com.x8bit.bitwarden.data.autofill.customfield

import android.annotation.SuppressLint
import android.content.Context
import android.content.IntentSender
import android.graphics.drawable.Icon
import android.os.Build
import android.service.autofill.Dataset
import android.service.autofill.Field
import android.service.autofill.InlinePresentation
import android.service.autofill.Presentations
import android.view.autofill.AutofillId
import android.widget.RemoteViews
import android.widget.inline.InlinePresentationSpec
import androidx.annotation.RequiresApi
import androidx.autofill.inline.UiVersions
import androidx.autofill.inline.v1.InlineSuggestionUi
import com.bitwarden.ui.platform.resource.BitwardenString
import javax.inject.Inject

/**
 * Constructs authentication-gated [Dataset]s for Phase 2 auto-offered custom/identity fields and
 * manual picker entries on API 33+ and API 29-32.
 *
 * Security invariant: NEVER attaches a field value during `onFillRequest()`, and NEVER renders a
 * field value in inline chips or popup rows (names/subtitles only).
 */
class CustomFieldDatasetFactory @Inject constructor(
    private val pendingFillStore: CustomFieldPendingFillStore,
) {

    fun buildAutoOfferDataset(
        context: Context,
        descriptor: AutoOfferFieldDescriptor,
        autofillId: AutofillId,
        expectedUri: String,
        iconRes: Int,
        inlinePresentationSpec: InlinePresentationSpec?,
        buildMenuPresentation: (title: String, subtitle: String, iconRes: Int) -> RemoteViews,
        bindings: List<FieldFillBinding> = emptyList(),
    ): Dataset {
        // When the focused field itself has no stored value (e.g., focused ADDRESS_2 blank while
        // street/city/state/postal are populated), keep `autofillId` as the presentation anchor so
        // the chip appears on the focused field, while setting the pending fill's primary target
        // to the first bound sibling (matching `descriptor.key`).
        val primaryAutofillId = if (
            bindings.isNotEmpty() && bindings.none { it.autofillId == autofillId }
        ) {
            bindings.first().autofillId
        } else {
            autofillId
        }
        val token = pendingFillStore.put(
            mode = PendingFieldFillMode.AUTO_MATCHED_FIELD,
            preselectedKey = descriptor.key,
            autofillId = primaryAutofillId,
            expectedUri = expectedUri,
            bindings = bindings,
        )
        return buildGatedDataset(
            context = context,
            token = token,
            autofillId = autofillId,
            extraAutofillIds = bindings.map { it.autofillId },
            title = descriptor.title,
            subtitle = descriptor.subtitle,
            iconRes = iconRes,
            inlinePresentationSpec = inlinePresentationSpec,
            buildMenuPresentation = buildMenuPresentation,
        )
    }

    fun buildManualPickerDataset(
        context: Context,
        autofillId: AutofillId,
        expectedUri: String,
        isVaultLocked: Boolean,
        hasAutoOffersAlongside: Boolean,
        iconRes: Int,
        inlinePresentationSpec: InlinePresentationSpec?,
        buildMenuPresentation: (title: String, subtitle: String, iconRes: Int) -> RemoteViews,
    ): Dataset {
        val token = pendingFillStore.put(
            mode = PendingFieldFillMode.MANUAL_PICKER,
            preselectedKey = null,
            autofillId = autofillId,
            expectedUri = expectedUri,
        )
        val title = when {
            isVaultLocked -> context.getString(BitwardenString.fork_totp_autofill_unlock_title)
            hasAutoOffersAlongside -> context.getString(BitwardenString.fork_custom_field_autofill_more_title)
            else -> context.getString(BitwardenString.fork_custom_field_autofill_manual_title)
        }
        val subtitle = when {
            isVaultLocked -> context.getString(BitwardenString.fork_custom_field_autofill_unlock_subtitle)
            else -> context.getString(BitwardenString.fork_custom_field_autofill_manual_subtitle)
        }
        return buildGatedDataset(
            context = context,
            token = token,
            autofillId = autofillId,
            title = title,
            subtitle = subtitle,
            iconRes = iconRes,
            inlinePresentationSpec = inlinePresentationSpec,
            buildMenuPresentation = buildMenuPresentation,
        )
    }

    private fun buildGatedDataset(
        context: Context,
        token: String,
        autofillId: AutofillId,
        extraAutofillIds: List<AutofillId> = emptyList(),
        title: String,
        subtitle: String,
        iconRes: Int,
        inlinePresentationSpec: InlinePresentationSpec?,
        buildMenuPresentation: (title: String, subtitle: String, iconRes: Int) -> RemoteViews,
    ): Dataset {
        val authIntentSender = CustomFieldPendingIntentContract
            .createAuthenticationPendingIntent(context, token)
            .intentSender
        val menuPresentation = buildMenuPresentation(title, subtitle, iconRes)
        val inlinePresentation = if (
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
            inlinePresentationSpec != null
        ) {
            buildInlinePresentationApi30OrNull(
                context = context,
                token = token,
                title = title,
                subtitle = subtitle,
                iconRes = iconRes,
                spec = inlinePresentationSpec,
            )
        } else {
            null
        }

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            buildDatasetApi33(
                autofillId = autofillId,
                extraAutofillIds = extraAutofillIds,
                authIntentSender = authIntentSender,
                menuPresentation = menuPresentation,
                inlinePresentation = inlinePresentation,
            )
        } else {
            buildDatasetPre33(
                autofillId = autofillId,
                extraAutofillIds = extraAutofillIds,
                authIntentSender = authIntentSender,
                menuPresentation = menuPresentation,
                inlinePresentation = inlinePresentation,
            )
        }
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun buildDatasetApi33(
        autofillId: AutofillId,
        extraAutofillIds: List<AutofillId> = emptyList(),
        authIntentSender: IntentSender,
        menuPresentation: RemoteViews,
        inlinePresentation: InlinePresentation?,
    ): Dataset {
        val presentationsBuilder = Presentations.Builder()
            .setMenuPresentation(menuPresentation)
        if (inlinePresentation != null) {
            presentationsBuilder.setInlinePresentation(inlinePresentation)
        }
        val presentations = presentationsBuilder.build()
        val builder = Dataset.Builder(presentations)
            .setAuthentication(authIntentSender)
        (listOf(autofillId) + extraAutofillIds).distinct().forEach { id ->
            // Explicit setFilter(null) creates DatasetFieldFilter(null) to disable AOSP FillUi
            // filtering while typing/backspacing on an active auth-gated response (no field value
            // is ever attached here). Note: this cannot force Chrome to re-issue onFillRequest().
            builder.setField(
                id,
                Field.Builder()
                    .setPresentations(presentations)
                    .setFilter(null)
                    .build(),
            )
        }
        return builder.build()
    }

    @Suppress("DEPRECATION")
    private fun buildDatasetPre33(
        autofillId: AutofillId,
        extraAutofillIds: List<AutofillId> = emptyList(),
        authIntentSender: IntentSender,
        menuPresentation: RemoteViews,
        inlinePresentation: InlinePresentation?,
    ): Dataset {
        val builder = Dataset.Builder(menuPresentation)
            .setAuthentication(authIntentSender)
        (listOf(autofillId) + extraAutofillIds).distinct().forEach { id ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && inlinePresentation != null) {
                builder.setValue(id, null, null, menuPresentation, inlinePresentation)
            } else {
                builder.setValue(id, null, null, menuPresentation)
            }
        }
        return builder.build()
    }

    @RequiresApi(Build.VERSION_CODES.R)
    @SuppressLint("RestrictedApi")
    private fun buildInlinePresentationApi30OrNull(
        context: Context,
        token: String,
        title: String,
        subtitle: String,
        iconRes: Int,
        spec: InlinePresentationSpec,
    ): InlinePresentation? {
        val isInlineCompatible = UiVersions
            .getVersions(spec.style)
            .contains(UiVersions.INLINE_UI_VERSION_1)
        if (!isInlineCompatible) return null
        val attribution = CustomFieldPendingIntentContract.createInlineAttributionPendingIntent(
            context = context,
            token = token,
        )
        val slice = InlineSuggestionUi.newContentBuilder(attribution)
            .setTitle(title)
            .setSubtitle(subtitle)
            .setStartIcon(Icon.createWithResource(context, iconRes))
            .build()
            .slice
        return InlinePresentation(slice, spec, false)
    }
}
