// Lunixis. SPDX-License-Identifier: AGPL-3.0-or-later
package dev.kryvanta.lunixis

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.core.content.FileProvider
import dev.kryvanta.suite.DownloadListener
import dev.kryvanta.suite.UpdateClient
import dev.kryvanta.suite.Versions
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

/**
 * Checks GitHub Releases (`Kryvanta/Lunixis`) at launch and on return (at most hourly) or on demand,
 * downloads the release APK safely, and launches Android's package installer via [FileProvider].
 */
object LunixisUpdateChecker {
    const val REPO = "Kryvanta/Lunixis"
    private const val PREFS = "lunixis_updates"
    private const val KEY_AUTO = "auto"
    private const val KEY_LAST = "last_check"
    private const val KEY_DISMISSED = "dismissed"

    data class Release(val version: String, val page: String, val apk: String?, val sha256: String? = null)

    sealed interface Step {
        data class Downloading(val fraction: Float) : Step
        data object Installing : Step
    }

    private val client = UpdateClient(REPO, "Lunixis", "Lunixis")

    private val _available = MutableStateFlow<Release?>(null)
    val available = _available.asStateFlow()
    private val _checking = MutableStateFlow(false)
    val checking = _checking.asStateFlow()
    private val _lastResult = MutableStateFlow<String?>(null)
    val lastResult = _lastResult.asStateFlow()
    private val _step = MutableStateFlow<Step?>(null)
    val step = _step.asStateFlow()
    private val _dismissed = MutableStateFlow<String?>(null)
    val dismissed = _dismissed.asStateFlow()
    private val _automatic = MutableStateFlow(true)
    val automatic = _automatic.asStateFlow()

    val current: String get() = BuildConfig.VERSION_NAME

    private var initialized = false

    fun init(context: Context) {
        if (initialized) return
        initialized = true
        val p = prefs(context)
        _automatic.value = p.getBoolean(KEY_AUTO, true)
        _dismissed.value = p.getString(KEY_DISMISSED, null)
    }

    fun setAutomatic(context: Context, on: Boolean) {
        init(context)
        _automatic.value = on
        prefs(context).edit().putBoolean(KEY_AUTO, on).apply()
    }

    fun dismiss(context: Context, version: String) {
        init(context)
        _dismissed.value = version
        prefs(context).edit().putString(KEY_DISMISSED, version).apply()
    }

    fun checkIfDue(context: Context) {
        init(context)
        if (!_automatic.value) return
        val last = prefs(context).getLong(KEY_LAST, 0L)
        if (System.currentTimeMillis() - last > 3_600_000L) {
            check(context, userAsked = false)
        }
    }

    fun check(context: Context, userAsked: Boolean) {
        init(context)
        if (_checking.value) return
        _checking.value = true
        val app = context.applicationContext
        client.check { found ->
            _checking.value = false
            if (found == null) {
                _lastResult.value = app.getString(R.string.update_unreachable)
                if (userAsked) toast(app, _lastResult.value!!)
                return@check
            }
            val release = Release(found.version, found.page, found.apk, found.sha256)
            prefs(app).edit().putLong(KEY_LAST, System.currentTimeMillis()).apply()
            if (isNewer(release.version, current)) {
                val isNew = _available.value?.version != release.version
                _available.value = release
                _lastResult.value = app.getString(R.string.update_available, release.version)
                if (isNew || userAsked) toast(app, _lastResult.value!!)
            } else {
                _available.value = null
                _lastResult.value = app.getString(R.string.update_latest, current)
                if (userAsked) toast(app, _lastResult.value!!)
            }
        }
    }

    fun download(context: Context) {
        val release = _available.value ?: return
        if (_step.value != null) return
        val app = context.applicationContext
        val apkUrl = release.apk
        if (apkUrl == null) {
            openUrl(app, release.page)
            return
        }
        _step.value = Step.Downloading(0f)
        toast(app, app.getString(R.string.update_downloading_toast, release.version))
        val target = dev.kryvanta.suite.Release(release.version, release.page, apkUrl, release.sha256)
        client.download(target, File(app.cacheDir, "updates"), object : DownloadListener {
            override fun onProgress(percent: Int) {
                _step.value = Step.Downloading(percent / 100f)
            }

            override fun onFinished(apk: File) {
                _step.value = Step.Installing
                install(app, apk)
                _step.value = null
            }

            override fun onFailed(reason: String) {
                _step.value = null
                toast(app, app.getString(R.string.update_download_failed, reason))
            }
        })
    }

    private fun install(context: Context, apk: File) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", apk)
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }
            .onFailure { toast(context, context.getString(R.string.update_install_failed)) }
    }

    fun isNewer(a: String, than: String): Boolean = Versions.isNewer(a, than)

    fun openUrl(context: Context, url: String) {
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    private fun toast(context: Context, text: String) = Toast.makeText(context, text, Toast.LENGTH_LONG).show()

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
