// Lunixis. SPDX-License-Identifier: AGPL-3.0-or-later
package dev.kryvanta.lunixis

import android.content.Context
import java.io.File
import dev.kryvanta.suite.CrashReporter as SuiteCrashReporter

/**
 * Records uncaught JVM/Kotlin crashes and Android 11+ native/ANR process exits locally,
 * offering a one-time GitHub issue prompt on the next launch. Nothing is sent automatically.
 */
object LunixisCrashReporter {
    private const val FILE = "last-crash.txt"
    private const val PREFS = "lunixis_updates"
    private const val KEY_EXIT_SEEN = "exit_seen"

    @Volatile private var shared: SuiteCrashReporter? = null

    private fun reporter(context: Context): SuiteCrashReporter = shared ?: SuiteCrashReporter(
        "Lunixis",
        LunixisUpdateChecker.REPO,
        BuildConfig.VERSION_NAME,
        BuildConfig.VERSION_CODE.toLong(),
        File(context.applicationContext.filesDir, FILE),
    ).also { shared = it }

    fun install(context: Context) = reporter(context).install()

    fun takeLastReport(context: Context): String? {
        val app = context.applicationContext
        return reporter(app).takeLastReport(app, app.getSharedPreferences(PREFS, Context.MODE_PRIVATE), KEY_EXIT_SEEN)
    }

    val device: String get() = SuiteCrashReporter.deviceSummary()

    fun issueUrl(report: String): String = checkNotNull(shared) { "install() first" }.issueUrl(report)

    fun bugReportUrl(diagnostics: String? = null): String = checkNotNull(shared) { "install() first" }.bugReportUrl(diagnostics)
}
