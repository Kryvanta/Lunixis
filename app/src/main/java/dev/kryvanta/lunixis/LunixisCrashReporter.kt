// Lunixis. SPDX-License-Identifier: AGPL-3.0-or-later
package dev.kryvanta.lunixis

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.net.Uri
import android.os.Build
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Records uncaught JVM/Kotlin crashes and Android 11+ native/ANR process exits locally,
 * offering a one-time GitHub issue prompt on the next launch. Nothing is sent automatically.
 */
object LunixisCrashReporter {
    private const val FILE = "last-crash.txt"
    private const val PREFS = "lunixis_updates"
    private const val KEY_EXIT_SEEN = "exit_seen"
    private const val MAX_REPORT = 6000
    private const val MAX_IN_URL = 3000

    private var installed = false

    fun install(context: Context) {
        if (installed) return
        installed = true
        val file = File(context.applicationContext.filesDir, FILE)
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching { file.writeText(describe(thread, error)) }
            previous?.uncaughtException(thread, error)
        }
    }

    fun takeLastReport(context: Context): String? {
        val app = context.applicationContext
        val file = File(app.filesDir, FILE)
        var report: String? = null
        if (file.exists()) {
            report = runCatching { file.readText() }.getOrNull()
            file.delete()
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val lastSeen = prefs.getLong(KEY_EXIT_SEEN, 0L)
            val am = app.getSystemService(ActivityManager::class.java)
            val exit = runCatching {
                am?.getHistoricalProcessExitReasons(app.packageName, 0, 1)?.firstOrNull()
            }.getOrNull()
            if (lastSeen == 0L) {
                prefs.edit().putLong(KEY_EXIT_SEEN, exit?.timestamp ?: System.currentTimeMillis()).apply()
            } else if (exit != null && exit.timestamp > lastSeen) {
                prefs.edit().putLong(KEY_EXIT_SEEN, exit.timestamp).apply()
                val kind = when (exit.reason) {
                    ApplicationExitInfo.REASON_CRASH_NATIVE -> "Native crash"
                    ApplicationExitInfo.REASON_ANR -> "Not responding (ANR)"
                    ApplicationExitInfo.REASON_CRASH -> if (report == null) "Crash" else null
                    ApplicationExitInfo.REASON_LOW_MEMORY -> "Closed by Android: low memory"
                    else -> null
                }
                if (kind != null && report == null) {
                    report = buildString {
                        appendLine("Exception: $kind")
                        appendLine("Time: ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.US).format(Date(exit.timestamp))}")
                        appendLine("Lunixis: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
                        appendLine("Device: $device")
                        appendLine("Status: ${exit.status}")
                        appendLine("Description: ${exit.description.orEmpty()}")
                        appendLine("Memory sample: PSS ${exit.pss} kB, RSS ${exit.rss} kB")
                    }
                }
            }
        }
        return report?.takeIf { it.isNotBlank() }?.let {
            if (it.length > MAX_REPORT) it.take(MAX_REPORT) + "\n..." else it
        }
    }

    val device: String
        get() = "${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE}) - Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})"

    fun issueUrl(report: String): String {
        val short = if (report.length > MAX_IN_URL) report.take(MAX_IN_URL) + "\n..." else report
        val firstLine = report.lineSequence().firstOrNull { it.startsWith("Exception:") }
            ?.removePrefix("Exception:")?.trim()?.take(80)
        val title = "[Crash] Lunixis ${BuildConfig.VERSION_NAME}" + (firstLine?.let { " - $it" } ?: "")
        val body = """
            |**Lunixis:** ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})
            |**Thiết bị / Device:** $device
            |**Lúc đó đang làm gì? / What were you doing?**
            |
            |
            |```
            |$short
            |```
        """.trimMargin()
        return Uri.parse("https://github.com/${LunixisUpdateChecker.REPO}/issues/new").buildUpon()
            .appendQueryParameter("title", title)
            .appendQueryParameter("labels", "bug")
            .appendQueryParameter("body", body)
            .build()
            .toString()
    }

    fun bugReportUrl(diagnostics: String? = null): String {
        val diagBlock = diagnostics?.takeIf { it.isNotBlank() }?.let {
            val trimmed = if (it.length > 2500) it.take(2500) + "\n..." else it
            "\n\n```text\n$trimmed\n```"
        }.orEmpty()
        val body = """
            |**Lunixis:** ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})
            |**Thiết bị / Device:** $device
            |**Mô tả lỗi / Description:**
            |
            |$diagBlock
        """.trimMargin()
        return Uri.parse("https://github.com/${LunixisUpdateChecker.REPO}/issues/new").buildUpon()
            .appendQueryParameter("title", "[Bug] Lunixis ${BuildConfig.VERSION_NAME}")
            .appendQueryParameter("labels", "bug")
            .appendQueryParameter("body", body)
            .build()
            .toString()
    }

    private fun describe(thread: Thread, error: Throwable): String {
        val trace = StringWriter().also { error.printStackTrace(PrintWriter(it)) }.toString()
        val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.US).format(Date())
        return buildString {
            appendLine("Exception: ${error.javaClass.name}: ${error.message.orEmpty()}")
            appendLine("Thread: ${thread.name}")
            appendLine("Time: $time")
            appendLine("Lunixis: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
            appendLine("Device: $device")
            appendLine()
            append(trace)
        }
    }
}
