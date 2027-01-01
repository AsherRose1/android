package com.x8bit.bitwarden.data.autofill.customfield

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import kotlin.random.Random

/**
 * PendingIntent builders for [CustomFieldPickerActivity], matching upstream's `VERIFY 14` contract:
 * - `setAuthentication()` uses explicit component, `exported="false"` target, unique `data` URI,
 *   unique request code, `FLAG_CANCEL_CURRENT`, and `FLAG_MUTABLE` on API 31+ so Android attaches
 *   `EXTRA_ASSIST_STRUCTURE` at tap time.
 * - Inline attribution PendingIntent uses `FLAG_IMMUTABLE`.
 */
object CustomFieldPendingIntentContract {
    const val EXTRA_PENDING_TOKEN = "com.x8bit.bitwarden.autofill.customfield.EXTRA_PENDING_TOKEN"
    const val ACTION_FILL_FIELD = "com.x8bit.bitwarden.autofill.customfield.ACTION_FILL_FIELD"

    fun createAuthenticationPendingIntent(
        context: Context,
        token: String,
    ): PendingIntent {
        val intent = Intent(context, CustomFieldPickerActivity::class.java).apply {
            action = ACTION_FILL_FIELD
            data = Uri.parse("bitwarden-cf://fill/$token")
            putExtra(EXTRA_PENDING_TOKEN, token)
        }
        val mutabilityFlag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            PendingIntent.FLAG_MUTABLE
        } else {
            0
        }
        return PendingIntent.getActivity(
            context,
            Random.nextInt(),
            intent,
            PendingIntent.FLAG_CANCEL_CURRENT or mutabilityFlag,
        )
    }

    fun createInlineAttributionPendingIntent(
        context: Context,
        token: String,
    ): PendingIntent {
        val intent = Intent(context, CustomFieldPickerActivity::class.java).apply {
            data = Uri.parse("bitwarden-cf://inline/$token")
        }
        return PendingIntent.getActivity(
            context,
            Random.nextInt(),
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_CANCEL_CURRENT,
        )
    }
}
