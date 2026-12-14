package com.notebringer.app.core

import android.content.Context
import android.os.Build
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Lightweight uncaught-exception logger persisting stack traces to `filesDir/last_crash.txt`
 * so tablet/on-device crashes can be copied and diagnosed immediately on the next launch without ADB.
 */
object CrashLogStore {

    private const val CRASH_FILE_NAME = "last_crash.txt"
    private const val MAX_LOG_CHARS = 32_000

    fun crashFile(context: Context): File = File(context.applicationContext.filesDir, CRASH_FILE_NAME)

    fun install(context: Context) {
        val appContext = context.applicationContext
        val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        if (previousHandler is NotebringerCrashHandler) return

        Thread.setDefaultUncaughtExceptionHandler(
            NotebringerCrashHandler(appContext = appContext, delegate = previousHandler)
        )
    }

    fun readLastCrashLog(context: Context): String? = runCatching {
        val file = crashFile(context)
        if (!file.isFile) return null
        val text = file.readText(Charsets.UTF_8).trim()
        text.takeIf { it.isNotEmpty() }
    }.getOrNull()

    fun clearLastCrashLog(context: Context) {
        runCatching {
            val file = crashFile(context)
            if (file.exists()) {
                file.delete()
            }
        }
    }

    private class NotebringerCrashHandler(
        private val appContext: Context,
        private val delegate: Thread.UncaughtExceptionHandler?
    ) : Thread.UncaughtExceptionHandler {
        override fun uncaughtException(thread: Thread, throwable: Throwable) {
            runCatching {
                val sw = StringWriter()
                PrintWriter(sw).use { pw ->
                    val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss z", Locale.US).format(Date())
                    pw.println("Timestamp: $stamp")
                    pw.println("Device: ${Build.MANUFACTURER} ${Build.MODEL} (SDK ${Build.VERSION.SDK_INT})")
                    pw.println("Thread: ${thread.name}")
                    pw.println()
                    throwable.printStackTrace(pw)
                }
                val content = sw.toString().take(MAX_LOG_CHARS)
                crashFile(appContext).writeText(content, Charsets.UTF_8)
            }
            delegate?.uncaughtException(thread, throwable)
        }
    }
}
