package com.x8bit.bitwarden.data.autofill.totp

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.net.toUri
import com.bitwarden.core.util.toPendingIntentMutabilityFlag
import kotlin.random.Random

/**
 * PendingIntent builders matching upstream's autofill authentication contract:
 * - `setAuthentication()` PendingIntent: explicit component, `exported=false` target, unique
 *   data URI + request code, `FLAG_CANCEL_CURRENT.toPendingIntentMutabilityFlag()` (`FLAG_MUTABLE`
 *   on API 31+ so Android attaches `EXTRA_ASSIST_STRUCTURE` at tap time). All sensitive metadata
 *   lives in-process in [TotpPendingFillStore] behind an opaque one-time UUID token.
 * - Inline attribution dummy PendingIntent: `FLAG_IMMUTABLE`.
 */
object TotpPendingFillIntentContract {
    const val EXTRA_PENDING_TOKEN = "com.x8bit.bitwarden.autofill.totp.EXTRA_PENDING_TOKEN"
    const val ACTION_FILL_TOTP = "com.x8bit.bitwarden.autofill.totp.ACTION_FILL_TOTP"

    fun createAuthenticationPendingIntent(
        context: Context,
        token: String,
    ): PendingIntent {
        val intent = Intent(context, TotpAutofillTrampolineActivity::class.java).apply {
            action = ACTION_FILL_TOTP
            data = "bitwarden-totp://fill/$token".toUri()
            putExtra(EXTRA_PENDING_TOKEN, token)
        }
        return PendingIntent.getActivity(
            context,
            Random.nextInt(),
            intent,
            PendingIntent.FLAG_CANCEL_CURRENT.toPendingIntentMutabilityFlag(),
        )
    }

    fun createInlineAttributionPendingIntent(
        context: Context,
        token: String,
    ): PendingIntent {
        val intent = Intent(context, TotpAutofillTrampolineActivity::class.java).apply {
            data = "bitwarden-totp://inline/$token".toUri()
        }
        return PendingIntent.getActivity(
            context,
            Random.nextInt(),
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_CANCEL_CURRENT,
        )
    }
}
