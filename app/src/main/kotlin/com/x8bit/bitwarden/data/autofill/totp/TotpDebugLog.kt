package com.x8bit.bitwarden.data.autofill.totp

import android.content.Context
import android.util.Log
import com.x8bit.bitwarden.BuildConfig
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

/**
 * Fork-only autofill debug logging, gated by the Settings > About toggle.
 * Default off, persisted in SharedPreferences.
 *
 * Security invariants (S6):
 * - Off by default; never logs URLs, package names, field ids/names/labels/hints, or values —
 *   only structural flags, counts, and verdicts.
 * - Logcat output is restricted to `BuildConfig.DEBUG` builds.
 * - Disabling the toggle or logging out deletes BOTH the ring-buffer log file AND all exported
 *   copies under `cacheDir`.
 * - File writes run off the autofill main thread (B15) with a generation counter so a queued
 *   write cannot resurrect a cleared log.
 */
object TotpDebugLog {
    const val TAG = "BW_TOTP_DEBUG"
    private const val PREFS = "fork_totp_debug"
    private const val KEY_ENABLED = "totp_debug_logging_enabled"
    private const val LOG_FILE = "fork_totp_debug.log"
    private const val EXPORT_DIR = "debug_log_exports"
    private const val EXPORT_FILE_PREFIX = "steward-debug-log-"
    private const val LEGACY_EXPORT_FILE_PREFIX = "bitwarden-fork-debug-log-"
    private const val MAX_LOG_BYTES = 100_000

    @Volatile
    private var appContext: Context? = null

    private val lock = Any()
    private val generation = AtomicLong(0L)
    private val writeExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "TotpDebugLogWriter").apply { isDaemon = true }
    }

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
            log("debug logging enabled")
        } else {
            // S6: turning off debug logging wipes the log file and any exported cache copies.
            clearLog(context)
        }
    }

    fun log(message: String) {
        val context = appContext ?: return
        if (!isEnabled(context)) return
        if (BuildConfig.DEBUG) {
            try {
                Log.d(TAG, message)
            } catch (_: RuntimeException) {
                // Unit tests: android.util.Log is a stub.
            }
        }
        val expectedGen = generation.get()
        val timestamp = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US).format(Date())
        val line = "$timestamp $message\n"
        try {
            writeExecutor.execute {
                synchronized(lock) {
                    if (generation.get() != expectedGen || !isEnabled(context)) return@synchronized
                    try {
                        val file = logFile(context)
                        file.appendText(line)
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
        } catch (_: Exception) {
            // Ignore executor errors so debug logging never disrupts autofill.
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
     * Copies the current log to a timestamped .txt in `cacheDir/debug_log_exports/` for sharing
     * as a file (FileProvider cache-path). Cleared by [clearLog].
     */
    fun exportFile(context: Context): File? {
        init(context)
        return synchronized(lock) {
            try {
                val source = logFile(context)
                if (!source.exists() || source.length() == 0L) {
                    null
                } else {
                    val dir = exportDir(context)
                    dir.mkdirs()
                    val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
                    val target = File(dir, "$EXPORT_FILE_PREFIX$stamp.txt")
                    source.copyTo(target, overwrite = true)
                    target
                }
            } catch (_: Exception) {
                null
            }
        }
    }

    /**
     * Deletes the ring-buffer log file, the export directory, and any legacy exported copies
     * written directly into `cacheDir`.
     */
    fun clearLog(context: Context) {
        init(context)
        generation.incrementAndGet()
        synchronized(lock) {
            try {
                logFile(context).delete()
                exportDir(context).deleteRecursively()
                // Also remove legacy exports from earlier builds written directly in cacheDir.
                context.cacheDir
                    ?.listFiles { file ->
                        file.name.startsWith(EXPORT_FILE_PREFIX) ||
                            file.name.startsWith(LEGACY_EXPORT_FILE_PREFIX)
                    }
                    ?.forEach { it.delete() }
            } catch (_: Exception) {
                // Ignore: clearing debug logs is best-effort.
            }
        }
    }

    /**
     * Best-effort wipe on logout (S6) when an application context has been initialized.
     */
    fun clearLogIfInitialized() {
        val context = appContext ?: return
        clearLog(context)
    }

    private fun logFile(context: Context): File = File(context.filesDir, LOG_FILE)

    private fun exportDir(context: Context): File = File(context.cacheDir, EXPORT_DIR)
}
