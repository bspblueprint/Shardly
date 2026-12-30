package com.bspblueprint.swiftget

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import com.bspblueprint.swiftget.data.Tombstone
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Notices when Shardly closed by itself the last time, and writes down why, so the cause can be
 * found. The report stays on the phone unless the user shares it.
 */
object CrashReport {
    private const val PREFS = "crash"
    private const val SEEN = "seenUntil"

    private fun javaFile(context: Context) = File(context.filesDir, "crash-java.txt")
    private fun reportFile(context: Context) = File(context.filesDir, "crash-report.txt")

    /** The last report written, if Shardly ever closed by itself. */
    fun last(context: Context): String? = runCatching { reportFile(context).readText() }.getOrNull()

    /** Keeps the details of a crash in the app's own code, which Android doesn't keep. */
    fun install(context: Context) {
        val next = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching { javaFile(context).writeText("Thread ${thread.name}\n" + error.stackTraceToString().take(8000)) }
            next?.uncaughtException(thread, error)
        }
    }

    /** A report if Shardly closed by itself since the last time this was asked, else null. */
    fun check(context: Context): String? = runCatching {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val seen = prefs.getLong(SEEN, 0L)
        val java = javaFile(context).takeIf { it.isFile }
        val found = if (Build.VERSION.SDK_INT >= 30) {
            fromSystem(context, seen)
        } else {
            java?.takeIf { it.lastModified() > seen }?.let { it.lastModified() to "Error in the app" }
        }
        val trace = java?.takeIf { it.lastModified() > seen }?.readText()
        java?.delete()
        if (found == null) return@runCatching null
        val (at, what) = found
        prefs.edit().putLong(SEEN, maxOf(at, System.currentTimeMillis())).commit()
        val report = buildString {
            append("${BuildConfig.APPLICATION_ID} ${BuildConfig.VERSION_NAME} crash report\n")
            append("${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}\n")
            append("Closed ${SimpleDateFormat("d MMM yyyy HH:mm:ss", Locale.US).format(Date(at))}\n")
            append(what).append('\n')
            trace?.let { append(it) }
        }
        reportFile(context).writeText(report)
        report
    }.getOrNull()

    /** The newest crash Android recorded for this app after [seen]: when, and what happened. */
    @androidx.annotation.RequiresApi(30)
    private fun fromSystem(context: Context, seen: Long): Pair<Long, String>? {
        val am = context.getSystemService(ActivityManager::class.java) ?: return null
        val crash = am.getHistoricalProcessExitReasons(context.packageName, 0, 16)
            .filter { it.timestamp > seen && it.processName == context.packageName }
            .firstOrNull { isCrash(it.reason, it.status) } ?: return null
        val name = when (crash.reason) {
            ApplicationExitInfo.REASON_CRASH_NATIVE -> "Crash in native code"
            ApplicationExitInfo.REASON_CRASH -> "Error in the app"
            ApplicationExitInfo.REASON_ANR -> "The app stopped responding"
            else -> "Closed by Android (signal ${crash.status})"
        }
        val trace = if (Build.VERSION.SDK_INT >= 31 && crash.reason == ApplicationExitInfo.REASON_CRASH_NATIVE) {
            runCatching { crash.traceInputStream?.use { Tombstone.summary(it.readBytes()) } }.getOrNull().orEmpty()
        } else ""
        return crash.timestamp to listOf(name, crash.description.orEmpty().take(500), trace).filter { it.isNotBlank() }.joinToString("\n")
    }

    @androidx.annotation.RequiresApi(30)
    private fun isCrash(reason: Int, status: Int) = when (reason) {
        ApplicationExitInfo.REASON_CRASH, ApplicationExitInfo.REASON_CRASH_NATIVE,
        ApplicationExitInfo.REASON_ANR, ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> true
        // SIGINT is how Android closes an app when its file service crashed under it; then
        // SIGILL, SIGABRT, SIGBUS and SIGSEGV.
        ApplicationExitInfo.REASON_SIGNALED -> status in setOf(2, 4, 6, 7, 11)
        else -> false
    }
}
