package com.x8bit.bitwarden.data.autofill.totp

import android.annotation.SuppressLint
import android.content.Context
import android.content.IntentSender
import android.graphics.BlendMode
import android.graphics.drawable.Icon
import android.os.Build
import android.service.autofill.Dataset
import android.service.autofill.Field
import android.service.autofill.InlinePresentation
import android.service.autofill.Presentations
import android.view.autofill.AutofillId
import android.view.autofill.AutofillValue
import android.widget.RemoteViews
import android.widget.inline.InlinePresentationSpec
import androidx.annotation.RequiresApi
import androidx.autofill.inline.UiVersions
import androidx.autofill.inline.v1.InlineSuggestionUi
import androidx.compose.ui.graphics.toArgb
import com.bitwarden.ui.platform.resource.BitwardenString
import com.x8bit.bitwarden.data.autofill.model.AutofillCipher
import com.x8bit.bitwarden.ui.autofill.iconTint
import javax.inject.Inject

/**
 * Builds authentication-gated [Dataset]s for fill-time TOTP autofill on both API 33+
 * (`Presentations.Builder` + `Field.Builder`) and API 29-32.
 *
 * Security invariant: NEVER attaches a TOTP value or digits during `onFillRequest()`.
 */
class TotpDatasetFactory @Inject constructor(
    private val pendingFillStore: TotpPendingFillStore,
) {

    @Suppress("LongParameterList")
    fun buildUnlockedTotpDataset(
        context: Context,
        cipher: AutofillCipher.Totp,
        autofillId: AutofillId,
        expectedUri: String,
        inlinePresentationSpec: InlinePresentationSpec?,
        buildMenuPresentation: (title: String, subtitle: String, iconRes: Int) -> RemoteViews,
    ): Dataset {
        val token = pendingFillStore.put(
            cipherId = cipher.cipherId,
            autofillId = autofillId,
            expectedUri = expectedUri,
        )
        val subtitle = cipher.subtitle.ifBlank {
            context.getString(BitwardenString.fork_totp_autofill_subtitle_default)
        }
        return buildGatedDataset(
            context = context,
            token = token,
            autofillId = autofillId,
            title = cipher.name,
            subtitle = subtitle,
            iconRes = cipher.iconRes,
            shouldTintIcon = true,
            inlinePresentationSpec = inlinePresentationSpec,
            buildMenuPresentation = buildMenuPresentation,
        )
    }

    @Suppress("LongParameterList")
    fun buildLockedTotpDataset(
        context: Context,
        autofillId: AutofillId,
        expectedUri: String,
        iconRes: Int,
        inlinePresentationSpec: InlinePresentationSpec?,
        buildMenuPresentation: (title: String, subtitle: String, iconRes: Int) -> RemoteViews,
    ): Dataset {
        val token = pendingFillStore.put(
            cipherId = null,
            autofillId = autofillId,
            expectedUri = expectedUri,
        )
        return buildGatedDataset(
            context = context,
            token = token,
            autofillId = autofillId,
            title = context.getString(BitwardenString.fork_totp_autofill_unlock_title),
            subtitle = context.getString(BitwardenString.fork_totp_autofill_unlock_subtitle),
            iconRes = iconRes,
            shouldTintIcon = false,
            inlinePresentationSpec = inlinePresentationSpec,
            buildMenuPresentation = buildMenuPresentation,
        )
    }

    @Suppress("LongParameterList")
    private fun buildGatedDataset(
        context: Context,
        token: String,
        autofillId: AutofillId,
        title: String,
        subtitle: String,
        iconRes: Int,
        shouldTintIcon: Boolean,
        inlinePresentationSpec: InlinePresentationSpec?,
        buildMenuPresentation: (title: String, subtitle: String, iconRes: Int) -> RemoteViews,
    ): Dataset {
        val authIntentSender = TotpPendingFillIntentContract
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
                shouldTintIcon = shouldTintIcon,
                spec = inlinePresentationSpec,
            )
        } else {
            null
        }

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            buildDatasetApi33(
                autofillId = autofillId,
                authIntentSender = authIntentSender,
                menuPresentation = menuPresentation,
                inlinePresentation = inlinePresentation,
            )
        } else {
            buildDatasetPre33(
                autofillId = autofillId,
                authIntentSender = authIntentSender,
                menuPresentation = menuPresentation,
                inlinePresentation = inlinePresentation,
            )
        }
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun buildDatasetApi33(
        autofillId: AutofillId,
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
        return Dataset.Builder()
            .setAuthentication(authIntentSender)
            .setField(
                autofillId,
                Field.Builder()
                    // Placeholder only; replaced by the authentication trampoline on tap.
                    .setValue(AutofillValue.forText(PLACEHOLDER_VALUE))
                    .setPresentations(presentations)
                    .build(),
            )
            .build()
    }

    @Suppress("DEPRECATION")
    private fun buildDatasetPre33(
        autofillId: AutofillId,
        authIntentSender: IntentSender,
        menuPresentation: RemoteViews,
        inlinePresentation: InlinePresentation?,
    ): Dataset {
        val builder = Dataset.Builder()
            .setAuthentication(authIntentSender)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && inlinePresentation != null) {
            builder.setInlinePresentation(inlinePresentation)
        }
        builder.setValue(
            autofillId,
            // Placeholder only; replaced by the authentication trampoline on tap.
            AutofillValue.forText(PLACEHOLDER_VALUE),
            menuPresentation,
        )
        return builder.build()
    }

    @Suppress("LongParameterList")
    @RequiresApi(Build.VERSION_CODES.R)
    @SuppressLint("RestrictedApi")
    private fun buildInlinePresentationApi30OrNull(
        context: Context,
        token: String,
        title: String,
        subtitle: String,
        iconRes: Int,
        shouldTintIcon: Boolean,
        spec: InlinePresentationSpec,
    ): InlinePresentation? {
        val isInlineCompatible = UiVersions
            .getVersions(spec.style)
            .contains(UiVersions.INLINE_UI_VERSION_1)
        if (!isInlineCompatible) return null

        val attribution = TotpPendingFillIntentContract.createInlineAttributionPendingIntent(
            context = context,
            token = token,
        )
        val icon = Icon.createWithResource(context, iconRes).run {
            if (shouldTintIcon) {
                setTint(context.iconTint.toArgb())
            } else {
                setTintBlendMode(BlendMode.DST)
            }
        }
        val slice = InlineSuggestionUi.newContentBuilder(attribution)
            .setTitle(title)
            .setSubtitle(subtitle)
            .setStartIcon(icon)
            .build()
            .slice
        return InlinePresentation(slice, spec, false)
    }

    private companion object {
        private const val PLACEHOLDER_VALUE = "PLACEHOLDER"
    }
}
