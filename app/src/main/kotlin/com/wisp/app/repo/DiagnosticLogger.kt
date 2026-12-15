package com.wisp.app.repo

import android.content.Context
import android.util.Log
import java.io.BufferedWriter
import java.io.File
import java.io.FileWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Zero-cost diagnostic file logger. All hot-path calls check [isEnabled] first —
 * when disabled, no string formatting, object allocation, or disk I/O occurs.
 *
 * Activated by long-pressing the version string in Interface settings 5 times.
 * Logs are written to app-internal storage and can be shared via ACTION_SEND.
 */
object DiagnosticLogger {
    @Volatile var isEnabled: Boolean = false

    private var writer: BufferedWriter? = null
    private val lock = Any()
    private const val MAX_SIZE = 512 * 1024L  // 512KB
    private const val DIAGNOSTICS_DIR = "diagnostics"
    private const val LOG_FILE_NAME = "wisp_diagnostic.log"
    private val dateFormat = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

    private fun getDiagDir(context: Context): File =
        File(context.filesDir, DIAGNOSTICS_DIR).apply { mkdirs() }

    fun init(context: Context) {
        isEnabled = context.getSharedPreferences("wisp_settings", Context.MODE_PRIVATE)
            .getBoolean("diagnostic_mode", false)
        if (isEnabled) openWriter(context)
    }

    internal fun sanitizeLogSegment(value: String): String = buildString(value.length) {
        for (ch in value) {
            when {
                ch == '\n' -> append("\\n")
                ch == '\r' -> append("\\r")
                ch == '\t' -> append("\\t")
                ch.code < 0x20 || ch.code == 0x7F -> append('?')
                else -> append(ch)
            }
        }
    }

    fun log(tag: String, msg: String) {
        if (!isEnabled) return
        val safeTag = sanitizeLogSegment(tag)
        val safeMsg = com.wisp.app.CrashHandler.redactSecrets(sanitizeLogSegment(msg))
        synchronized(lock) {
            try {
                writer?.appendLine("[${dateFormat.format(Date())}] $safeTag: $safeMsg")
                writer?.flush()
            } catch (e: Exception) {
                Log.w("DiagLogger", "Write failed: ${e.message}")
            }
        }
    }

    fun setEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences("wisp_settings", Context.MODE_PRIVATE)
            .edit().putBoolean("diagnostic_mode", enabled).apply()
        isEnabled = enabled
        if (enabled) {
            openWriter(context)
            log("DIAG", "Diagnostic logging enabled")
        } else {
            synchronized(lock) {
                try { writer?.close() } catch (_: Exception) {}
                writer = null
            }
        }
    }

    fun getLogFile(context: Context): File {
        return File(getDiagDir(context), LOG_FILE_NAME)
    }

    fun clear(context: Context) {
        synchronized(lock) {
            try { writer?.close() } catch (_: Exception) {}
            writer = null
            getLogFile(context).delete()
            if (isEnabled) openWriter(context)
        }
    }

    private fun openWriter(context: Context) {
        synchronized(lock) {
            try {
                val diagDir = getDiagDir(context)
                val file = File(diagDir, LOG_FILE_NAME)
                // Rotate if over max size
                if (file.exists() && file.length() > MAX_SIZE) {
                    val backup = File(diagDir, "$LOG_FILE_NAME.old")
                    file.renameTo(backup)
                }
                writer = BufferedWriter(FileWriter(file, true))
            } catch (e: Exception) {
                Log.w("DiagLogger", "Failed to open log file: ${e.message}")
            }
        }
    }
}
