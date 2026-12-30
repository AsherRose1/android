package com.x8bit.bitwarden.data.autofill.totp

import android.service.autofill.FillResponse
import android.widget.RemoteViews
import androidx.annotation.DrawableRes
import androidx.compose.ui.graphics.toArgb
import com.bitwarden.ui.platform.resource.BitwardenDrawable
import com.bitwarden.ui.platform.theme.color.darkBitwardenColorScheme
import com.bitwarden.ui.platform.theme.color.lightBitwardenColorScheme
import com.x8bit.bitwarden.R
import com.x8bit.bitwarden.data.autofill.model.AutofillAppInfo
import com.x8bit.bitwarden.data.autofill.model.AutofillCipher
import com.x8bit.bitwarden.data.autofill.model.AutofillPartition
import com.x8bit.bitwarden.data.autofill.model.AutofillRequest
import com.x8bit.bitwarden.data.autofill.parser.OtpDetectionTier
import com.x8bit.bitwarden.data.autofill.provider.AutofillCipherProvider
import com.x8bit.bitwarden.ui.autofill.buildAutofillRemoteViews
import com.x8bit.bitwarden.ui.autofill.util.isSystemDarkMode
import javax.inject.Inject

/**
 * Builds the entire [FillResponse] for [AutofillPartition.Totp], bypassing upstream's
 * `FillResponseBuilderImpl` so no unconditional vault/unlock dataset or `SaveInfo` is attached.
 */
class TotpFillResponseBuilder @Inject constructor(
    private val autofillCipherProvider: AutofillCipherProvider,
    private val totpDatasetFactory: TotpDatasetFactory,
) {

    suspend fun build(
        autofillAppInfo: AutofillAppInfo,
        autofillRequest: AutofillRequest.Fillable,
        totpPartition: AutofillPartition.Totp,
    ): FillResponse? {
        val uri = autofillRequest.uri
        TotpDebugLog.log(
            "builder tier=${totpPartition.view.detectionTier} hasUri=${uri != null} " +
                "locked=${autofillCipherProvider.isVaultLocked()}",
        )
        if (uri == null) return null
        val autofillId = totpPartition.view.data.autofillId
        val context = autofillAppInfo.context
        val inlineSpecs = autofillRequest.inlinePresentationSpecs.orEmpty()
        val maxInline = autofillRequest.maxInlineSuggestionsCount

        if (autofillCipherProvider.isVaultLocked()) {
            // Locked vault offers unlock ONLY for Tier 1 explicit OTP hints.
            if (totpPartition.view.detectionTier != OtpDetectionTier.EXPLICIT_HINT) {
                return null
            }
            val spec = if (maxInline > 0) inlineSpecs.firstOrNull() else null
            val dataset = totpDatasetFactory.buildLockedTotpDataset(
                context = context,
                autofillId = autofillId,
                expectedUri = uri,
                iconRes = BitwardenDrawable.logo_bitwarden_icon,
                inlinePresentationSpec = spec,
                buildMenuPresentation = { title, subtitle, iconRes ->
                    buildLockedRemoteViews(
                        autofillAppInfo = autofillAppInfo,
                        title = title,
                        subtitle = subtitle,
                        iconRes = iconRes,
                    )
                },
            )
            return FillResponse.Builder().addDataset(dataset).build()
        }

        // Unlocked path: reuse upstream's URI-matched Login ciphers filtered by isTotpEnabled.
        // No TOTP secret or digits ever enter AutofillCipher.Totp.
        val loginCiphers = autofillCipherProvider.getLoginAutofillCiphers(uri = uri)
        val totpCiphers = loginCiphers
            .filter { it.isTotpEnabled && it.cipherId != null }
            .map { login ->
                AutofillCipher.Totp(
                    cipherId = login.cipherId?.toString(),
                    name = login.name,
                    subtitle = login.subtitle,
                )
            }

        TotpDebugLog.log(
            "builder loginCiphers=${loginCiphers.size} " +
                "totpEnabled=${loginCiphers.count { it.isTotpEnabled }} matched=${totpCiphers.size}",
        )
        if (totpCiphers.isEmpty()) return null

        val responseBuilder = FillResponse.Builder()
        totpCiphers.forEachIndexed { index, cipher ->
            val spec = if (index < maxInline) {
                inlineSpecs.getOrNull(index) ?: inlineSpecs.lastOrNull()
            } else {
                null
            }
            val dataset = totpDatasetFactory.buildUnlockedTotpDataset(
                context = context,
                cipher = cipher,
                autofillId = autofillId,
                expectedUri = uri,
                inlinePresentationSpec = spec,
                buildMenuPresentation = { _, _, _ ->
                    buildAutofillRemoteViews(
                        autofillAppInfo = autofillAppInfo,
                        autofillCipher = cipher,
                    )
                },
            )
            responseBuilder.addDataset(dataset)
        }
        return responseBuilder.build()
    }

    private fun buildLockedRemoteViews(
        autofillAppInfo: AutofillAppInfo,
        title: String,
        subtitle: String,
        @DrawableRes iconRes: Int,
    ): RemoteViews {
        val colorScheme = if (autofillAppInfo.context.isSystemDarkMode) {
            darkBitwardenColorScheme
        } else {
            lightBitwardenColorScheme
        }
        return RemoteViews(
            autofillAppInfo.packageName,
            R.layout.autofill_remote_view,
        ).apply {
            setTextViewText(R.id.title, title)
            setTextViewText(R.id.subtitle, subtitle)
            setImageViewResource(R.id.icon, iconRes)
            setInt(R.id.container, "setBackgroundColor", colorScheme.background.primary.toArgb())
            setInt(R.id.title, "setTextColor", colorScheme.text.primary.toArgb())
            setInt(R.id.subtitle, "setTextColor", colorScheme.text.secondary.toArgb())
        }
    }
}
