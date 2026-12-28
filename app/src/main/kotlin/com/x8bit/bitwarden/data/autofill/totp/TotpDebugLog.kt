package com.x8bit.bitwarden.data.autofill.totp

import android.content.Context
import android.util.Log

/**
 * Fork-only TOTP autofill debug logging, gated by the Settings > About toggle
 * next to Flight Recorder. Default off, persisted in SharedPreferences.
 * Logs field metadata and routing decisions only — never values, codes, or secrets.
 * Read with: logcat -d -s BW_TOTP_DEBUG
 */
object TotpDebugLog {
    const val TAG = "BW_TOTP_DEBUG"
    private const val PREFS = "fork_totp_debug"
    private const val KEY_ENABLED = "totp_debug_logging_enabled"

    @Volatile
    var enabled: Boolean = false
        private set

    fun init(context: Context) {
        enabled = isEnabled(context)
    }

    fun isEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_ENABLED, false)

    fun setEnabled(context: Context, value: Boolean) {
        enabled = value
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_ENABLED, value)
            .apply()
    }

    fun log(message: String) {
        if (!enabled) return
        try {
            Log.d(TAG, message)
        } catch (_: RuntimeException) {
            // Unit tests: android.util.Log is a stub.
        }
    }
}
