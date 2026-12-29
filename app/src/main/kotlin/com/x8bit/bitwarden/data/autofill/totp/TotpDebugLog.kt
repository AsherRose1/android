package com.x8bit.bitwarden.data.autofill.totp

import android.content.Context
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Fork-only TOTP autofill debug logging, gated by the Settings > About toggle
 * next to Flight Recorder. Default off, persisted in SharedPreferences.
 *
 * Lines go to logcat (BW_TOTP_DEBUG) AND to a ring-buffer file in filesDir so
 * they can be viewed/copied/shared from the About screen without Termux.
 * Logs field metadata and routing decisions only — never values, codes, or secrets.
 *
 * The gate is re-read from SharedPreferences on every log call (fill requests
 * are infrequent) so a stale in-memory flag or init-order/process issue can
 * never silently suppress capture; the toggle writes with commit().
 */
object TotpDebugLog {
    const val TAG = "BW_TOTP_DEBUG"
    private const val PREFS = "fork_totp_debug"
    private const val KEY_ENABLED = "totp_debug_logging_enabled"
    private const val LOG_FILE = "fork_totp_debug.log"
    private const val MAX_LOG_BYTES = 200_000

    @Volatile
    private var appContext: Context? = null

    private val lock = Any()

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    fun isEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_ENABLED, false)

    fun setEnabled(context: Context, value: Boolean) {
        init(context)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_ENABLED, value)
            // commit(), not apply(): the autofill service may run in a fresh
            // process, and the toggle must be durable before it reads prefs.
            .commit()
        if (value) {
            // Marker proves toggle + file capture work before any autofill test.
            log("debug logging enabled")
        }
    }

    fun log(message: String) {
        val context = appContext ?: return
        if (!isEnabled(context)) return
        try {
            Log.d(TAG, message)
        } catch (_: RuntimeException) {
            // Unit tests: android.util.Log is a stub.
        }
        synchronized(lock) {
            try {
                val file = logFile(context)
                val timestamp = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US)
                    .format(Date())
                file.appendText("$timestamp $message\n")
                if (file.length() > MAX_LOG_BYTES) {
                    // Ring buffer: keep the newest half, aligned to a line start.
                    val text = file.readText()
                    val cut = text.indexOf('\n', text.length / 2)
                    file.writeText(if (cut >= 0) text.substring(cut + 1) else text)
                }
            } catch (_: Exception) {
                // Debug logging must never break autofill.
            }
        }
    }

    fun readLog(context: Context): String {
        init(context)
        return synchronized(lock) {
            try {
                val file = logFile(context)
                if (file.exists()) file.readText() else ""
            } catch (_: Exception) {
                ""
            }
        }
    }

    /**
     * Copies the current log to a timestamped .txt in cacheDir for sharing as a file
     * (FileProvider cache-path). Returns null when there is nothing to export.
     */
    fun exportFile(context: Context): File? {
        init(context)
        return synchronized(lock) {
            try {
                val source = logFile(context)
                if (!source.exists() || source.length() == 0L) {
                    null
                } else {
                    val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
                    val target = File(context.cacheDir, "bitwarden-fork-debug-log-$stamp.txt")
                    source.copyTo(target, overwrite = true)
                    target
                }
            } catch (_: Exception) {
                null
            }
        }
    }

    fun clearLog(context: Context) {
        init(context)
        synchronized(lock) {
            try {
                logFile(context).delete()
            } catch (_: Exception) {
                // Ignore: clearing debug logs is best-effort.
            }
        }
    }

    private fun logFile(context: Context): File = File(context.filesDir, LOG_FILE)
}
