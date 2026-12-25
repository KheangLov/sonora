package com.sonora.music.data.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.sonora.music.AppGraph
import com.sonora.music.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * In-app updates: checks this repo's newest GitHub Release (published by the "Build APK"
 * workflow for every build of main), downloads the APK and hands it to Android's installer.
 * The new build carries the same release key, so it installs over this one and keeps your library.
 */
object AppUpdater {

    data class Release(
        val versionCode: Int,
        val versionName: String,
        val notes: String,
        val apkUrl: String,
        val sizeBytes: Long,
    )

    sealed interface State {
        data object Idle : State
        data object Checking : State
        data object UpToDate : State
        data class Available(val release: Release) : State
        data class Downloading(val release: Release, val progress: Float) : State
        data class Ready(val release: Release, val file: File) : State
        /** The download is signed with another key: Android would refuse to install it over this app. */
        data class KeyMismatch(val release: Release) : State
        data class Failed(val message: String, val release: Release? = null) : State
    }

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state.asStateFlow()

    /** Bumped to show the update dialog again after you closed it (from Library). */
    private val _prompt = MutableStateFlow(0)
    val prompt: StateFlow<Int> = _prompt.asStateFlow()
    fun showDialog() { _prompt.value++ }

    val currentVersionName: String get() = BuildConfig.VERSION_NAME
    val currentVersionCode: Int get() = BuildConfig.VERSION_CODE

    private const val PREFS = "app_updates"
    private const val CHECK_EVERY_MS = 6 * 60 * 60 * 1000L
    private var job: Job? = null

    private val http by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .build()
    }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Quiet check at startup, at most every few hours. */
    fun checkIfDue(context: Context) {
        if (_state.value !is State.Idle) return
        val last = prefs(context).getLong("lastCheck", 0)
        if (System.currentTimeMillis() - last < CHECK_EVERY_MS) {
            // Still show a known update after an app restart without asking GitHub again.
            cachedRelease(context)?.takeIf { it.versionCode > currentVersionCode }?.let {
                _state.value = State.Available(it)
            }
            return
        }
        checkNow(context)
    }

    fun checkNow(context: Context) {
        if (job?.isActive == true) return
        val app = context.applicationContext
        _state.value = State.Checking
        job = AppGraph.scope.launch {
            _state.value = runCatching { fetchLatest() }.fold(
                { release ->
                    prefs(app).edit()
                        .putLong("lastCheck", System.currentTimeMillis())
                        .putString("release", release?.let(::encode))
                        .apply()
                    if (release != null && release.versionCode > currentVersionCode) State.Available(release)
                    else State.UpToDate
                },
                { State.Failed("Couldn't check for updates. Check your connection.") },
            )
        }
    }

    /** The update dialog's "Later": don't ask again for this version (Library still shows it). */
    fun snooze(context: Context, release: Release) {
        prefs(context).edit().putInt("snoozed", release.versionCode).apply()
    }

    fun isSnoozed(context: Context, release: Release) =
        prefs(context).getInt("snoozed", 0) >= release.versionCode

    fun download(context: Context, release: Release) {
        if (job?.isActive == true && _state.value is State.Downloading) return
        val app = context.applicationContext
        job = AppGraph.scope.launch {
            val dir = File(app.cacheDir, "updates").apply { mkdirs() }
            dir.listFiles()?.forEach { it.delete() }
            val out = File(dir, "Sonora-${release.versionName}.apk")
            _state.value = State.Downloading(release, 0f)
            val ok = runCatching {
                val request = Request.Builder().url(release.apkUrl).header("User-Agent", "Sonora-Android").build()
                http.newCall(request).execute().use { resp ->
                    check(resp.isSuccessful) { "HTTP ${resp.code}" }
                    val body = resp.body ?: error("empty body")
                    val total = body.contentLength().takeIf { it > 0 } ?: release.sizeBytes
                    body.byteStream().use { input ->
                        out.outputStream().use { output ->
                            val buf = ByteArray(64 * 1024)
                            var read = 0L
                            var lastShown = 0f
                            while (true) {
                                val n = input.read(buf)
                                if (n < 0) break
                                output.write(buf, 0, n)
                                read += n
                                val p = if (total > 0) (read.toFloat() / total).coerceIn(0f, 1f) else 0f
                                if (p - lastShown >= 0.01f) {
                                    lastShown = p
                                    _state.value = State.Downloading(release, p)
                                }
                            }
                        }
                    }
                }
            }.isSuccess
            _state.value = when {
                !ok -> State.Failed("The download didn't finish. Try again.", release)
                !sameSigner(app, out) -> State.KeyMismatch(release)
                else -> State.Ready(release, out)
            }
            if (_state.value is State.Ready) install(app, out)
        }
    }

    /**
     * Opens Android's installer for the downloaded APK. The first time, Android asks you to let
     * Sonora install apps: that settings page opens instead, then tap Update again.
     */
    fun install(context: Context, file: File) {
        val pm = context.packageManager
        if (!pm.canRequestPackageInstalls()) {
            val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { context.startActivity(intent) }
            return
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", file)
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }
            .onFailure { _state.value = State.Failed("Android's installer didn't open.") }
    }

    // ------------------------------------------------------------------ internals

    private suspend fun fetchLatest(): Release? = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url("https://api.github.com/repos/${BuildConfig.UPDATE_REPO}/releases/latest")
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "Sonora-Android")
            .build()
        http.newCall(request).execute().use { resp ->
            if (resp.code == 404) return@withContext null // no release published yet
            check(resp.isSuccessful) { "HTTP ${resp.code}" }
            parse(JSONObject(resp.body?.string().orEmpty()))
        }
    }

    /** Tags look like "build-123"; the build's versionCode is 100 + the run number. */
    private fun parse(o: JSONObject): Release? {
        val run = o.optString("tag_name").removePrefix("build-").toIntOrNull() ?: return null
        val assets = o.optJSONArray("assets") ?: return null
        for (i in 0 until assets.length()) {
            val a = assets.getJSONObject(i)
            if (a.optString("name").endsWith(".apk")) {
                return Release(
                    versionCode = 100 + run,
                    versionName = "1.1.$run",
                    notes = o.optString("body").take(500),
                    apkUrl = a.optString("browser_download_url"),
                    sizeBytes = a.optLong("size"),
                )
            }
        }
        return null
    }

    private fun encode(r: Release) = JSONObject()
        .put("code", r.versionCode).put("name", r.versionName).put("notes", r.notes)
        .put("url", r.apkUrl).put("size", r.sizeBytes).toString()

    private fun cachedRelease(context: Context): Release? = runCatching {
        val o = JSONObject(prefs(context).getString("release", null) ?: return null)
        Release(o.getInt("code"), o.getString("name"), o.optString("notes"), o.getString("url"), o.optLong("size"))
    }.getOrNull()

    private fun sameSigner(context: Context, apk: File): Boolean = runCatching {
        val pm = context.packageManager
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES
        else @Suppress("DEPRECATION") PackageManager.GET_SIGNATURES
        val downloaded = pm.getPackageArchiveInfo(apk.path, flags) ?: return false
        if (downloaded.packageName != context.packageName) return false
        val installed = pm.getPackageInfo(context.packageName, flags)
        val a = signers(installed)
        val b = signers(downloaded)
        a.isNotEmpty() && a == b
    }.getOrDefault(false)

    private fun signers(info: PackageInfo): Set<String> {
        val sigs = if (Build.VERSION.SDK_INT >= 28) {
            info.signingInfo?.let { if (it.hasMultipleSigners()) it.apkContentsSigners else it.signingCertificateHistory }
        } else {
            @Suppress("DEPRECATION") info.signatures
        }
        val md = MessageDigest.getInstance("SHA-256")
        return sigs.orEmpty().map { s -> md.digest(s.toByteArray()).joinToString("") { "%02x".format(it) } }.toSet()
    }
}
