/*
 * Weave Racer - update/Updater.kt
 * The in-app updater: the latest GitHub release, the build-number compare, the trusted-URL rule, the kept download
 * (pure, UpdaterTest), the download and the hand-off to the system installer. The install starts as soon as the download is
 * done; the file is kept until it is installed, so a cancelled install is offered again (Install / Later) on the way back,
 * in the menu and at the next start, without downloading it anew (4.0.7).
 */
package com.weaveracer.game.update

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean

// ---- pure logic (unit-tested) ----------------------------------------------------------------

/**
 * The GitHub repository the updates come from (owner/name). The build sets it from the repository it was built in (BuildConfig
 * RELEASE_REPOSITORY, set at start in MainActivity), so the app updates itself from whatever new repository it is pushed to.
 */
@Volatile var releaseRepo = "Szucsy92/WeaveRacer"
fun releasesApi() = "https://api.github.com/repos/$releaseRepo/releases/latest"
private fun releasePathPrefix() = "/$releaseRepo/releases/download/"

data class Asset(val name: String, val url: String)
data class Release(val tag: String?, val name: String?, val assets: List<Asset>)
data class UpdateInfo(val build: Int, val name: String, val apkUrl: String)

/** Tags look like v2.0.0-2026-11-10_21-30-build12; the build number is the Android versionCode. */
fun buildFromTag(tag: String): Int? = Regex("build(\\d+)", RegexOption.IGNORE_CASE).find(tag)?.groupValues?.get(1)?.toIntOrNull()

fun pickUpdate(release: Release, current: Int): UpdateInfo? {
    val build = buildFromTag(release.tag ?: "") ?: return null
    val apk = release.assets.firstOrNull { it.name.lowercase().endsWith(".apk") } ?: return null
    if (build <= current) return null
    return UpdateInfo(build, release.name ?: release.tag ?: "", apk.url)
}

fun parseRelease(json: String): Release {
    val o = JSONObject(json)
    val arr = o.optJSONArray("assets")
    val assets = buildList {
        if (arr != null) for (i in 0 until arr.length()) {
            val a = arr.getJSONObject(i)
            add(Asset(a.optString("name"), a.optString("browser_download_url")))
        }
    }
    return Release(o.optString("tag_name").ifEmpty { null }, o.optString("name").ifEmpty { null }, assets)
}

/** Only this game's own GitHub release assets, over https, may be downloaded. */
fun isTrustedUpdateUrl(url: String?): Boolean {
    if (url == null) return false
    return try {
        val u = URL(url)
        u.protocol == "https" && u.host == "github.com" && u.path.startsWith(releasePathPrefix())
    } catch (_: Exception) { false }
}

/** The kept download's file name: the build is in it, so the next start knows what it holds without opening it. */
fun keptApkName(build: Int) = "update-build$build.apk"

/** The build of a kept download from its file name, or null when the name is not one of ours. */
fun buildFromKeptName(name: String): Int? = Regex("^update-build(\\d+)\\.apk$").find(name)?.groupValues?.get(1)?.toIntOrNull()

/**
 * Which kept download to offer: the newest one that is still newer than the installed build (null: none). Every other kept file
 * (installed by now, older, or not ours) is to be deleted - the second of the pair.
 */
fun pickKept(names: List<String>, current: Int): Pair<String?, List<String>> {
    val best = names.filter { (buildFromKeptName(it) ?: 0) > current }.maxByOrNull { buildFromKeptName(it) ?: 0 }
    return best to names.filter { it != best }
}

/** Whether a release still needs downloading next to a kept download: only when it is newer than what is kept. */
fun needsDownload(remote: UpdateInfo?, keptBuild: Int?): Boolean = remote != null && (keptBuild == null || remote.build > keptBuild)

enum class UpdateState { PROGRESS, READY, PERMISSION, INSTALLING, ERROR }
data class UpdateEvent(val state: UpdateState, val percent: Int = 0, val message: String = "")

fun describeUpdateEvent(e: UpdateEvent) = when (e.state) {
    UpdateState.PROGRESS -> "Downloading… ${e.percent}%"
    UpdateState.READY -> "Update downloaded. Install it now?"
    UpdateState.PERMISSION -> "Allow installing from this app, then come back."
    UpdateState.INSTALLING -> "Downloaded. Confirm the install."
    UpdateState.ERROR -> "Update failed" + if (e.message.isNotEmpty()) ": ${e.message}" else "."
}

// ---- the controller (replaces the AndroidUpdater JavaScript bridge) ---------------------------

class UpdateController(private val activity: Activity, private val scope: CoroutineScope) {
    private val _event = MutableStateFlow<UpdateEvent?>(null)
    val event: StateFlow<UpdateEvent?> = _event
    private val _pending = MutableStateFlow<UpdateInfo?>(null)
    /** A newer release to download (null: none, or it is already downloaded and kept). */
    val pending: StateFlow<UpdateInfo?> = _pending
    private val _ready = MutableStateFlow<Int?>(null)
    /** The build of a downloaded update kept on the device, waiting for Install (null: none). */
    val ready: StateFlow<Int?> = _ready
    /** Where downloads are kept: the app's own files (not the cache, which the system may empty). */
    private val keptDir get() = File(activity.filesDir, "updates")
    private val downloading = AtomicBoolean(false)
    private var pendingApk: File? = null
    private var lastLook = 0L

    fun currentBuild(): Int = try {
        PackageInfoCompat.getLongVersionCode(activity.packageManager.getPackageInfo(activity.packageName, 0)).toInt()
    } catch (_: Exception) { 0 }

    /** Asks GitHub for the latest release. Throws on network errors so the caller can say so. */
    suspend fun check(): UpdateInfo? = withContext(Dispatchers.IO) {
        val conn = URL(releasesApi()).openConnection() as HttpURLConnection
        try {
            conn.setRequestProperty("Accept", "application/vnd.github+json")
            conn.setRequestProperty("User-Agent", "WeaveRacer")
            conn.useCaches = false
            conn.connectTimeout = 15000; conn.readTimeout = 20000
            if (conn.responseCode != 200) throw Exception("status ${conn.responseCode}")
            pickUpdate(parseRelease(conn.inputStream.bufferedReader().readText()), currentBuild())
        } finally { conn.disconnect() }
    }

    /**
     * The kept download, if there is one that is newer than the installed build and is a whole APK of this app; the rest of
     * the kept files (installed by now, older, broken) are deleted. Needs no network.
     */
    fun restoreKept() {
        if (downloading.get()) return   // (a download under way: its .part is not stale)
        val dir = keptDir
        val names = dir.list()?.toList() ?: emptyList()
        val (best, stale) = pickKept(names, currentBuild())
        for (n in stale) File(dir, n).delete()
        File(activity.cacheDir, "updates").deleteRecursively()   // (the place of the downloads before 4.0.7)
        var build = best?.let { buildFromKeptName(it) }
        if (best != null && !isWholeApk(File(dir, best), build!!)) { File(dir, best).delete(); build = null }
        _ready.value = build
    }

    /** The kept file is an APK of this app with the build its name says (a cut-off or foreign file is not). */
    private fun isWholeApk(apk: File, build: Int): Boolean = try {
        val info = activity.packageManager.getPackageArchiveInfo(apk.path, 0)
        info != null && info.packageName == activity.packageName && PackageInfoCompat.getLongVersionCode(info).toInt() == build
    } catch (_: Exception) { false }

    /** Quiet look on launch and when the app returns to the foreground, at most every ten minutes. A kept download is offered at once. */
    fun lookQuietly() {
        val now = System.currentTimeMillis()
        if (now - lastLook < 10 * 60 * 1000) return
        lastLook = now
        scope.launch {
            withContext(Dispatchers.IO) { restoreKept() }   // (reading the kept APK's header is file work: off the main thread)
            try {
                val remote = check()
                _pending.value = if (needsDownload(remote, _ready.value)) remote else null
            } catch (_: Exception) { }
        }
    }

    /** "Install" on a kept download: to the system installer (via the "install unknown apps" screen the first time). */
    fun installKept() {
        val build = _ready.value ?: return
        val apk = File(keptDir, keptApkName(build))
        if (!apk.exists()) { _ready.value = null; return }
        if (!mayInstall()) {
            pendingApk = apk
            notify(UpdateState.PERMISSION, 100)
            val settings = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + activity.packageName))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            activity.startActivity(settings)
            return
        }
        try { launchInstall(apk) } catch (e: Exception) { notify(UpdateState.ERROR, 0, e.message ?: "") }
    }

    fun clearEvent() { _event.value = null }

    fun download(info: UpdateInfo) {
        if (!isTrustedUpdateUrl(info.apkUrl)) return
        if (!downloading.compareAndSet(false, true)) return
        Thread {
            try { downloadAndKeep(info) } finally { downloading.set(false) }
        }.start()
    }

    private fun notify(state: UpdateState, percent: Int = 0, message: String = "") { _event.value = UpdateEvent(state, percent, message) }

    private fun mayInstall() = activity.packageManager.canRequestPackageInstalls()

    private fun launchInstall(apk: File) {
        val uri = FileProvider.getUriForFile(activity, activity.packageName + ".fileprovider", apk)
        val install = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        activity.startActivity(install)
        notify(UpdateState.INSTALLING, 100)
    }

    /** Back from the "install unknown apps" screen: continue with the saved download. */
    fun resumePending() {
        // back from a cancelled install: the banner asks again ("Update downloaded. Install it now?")
        if (_event.value?.state == UpdateState.INSTALLING) _event.value = null
        val apk = pendingApk ?: return
        if (!mayInstall()) return
        pendingApk = null
        try { launchInstall(apk) } catch (e: Exception) { notify(UpdateState.ERROR, 0, e.message ?: "") }
    }

    /**
     * Downloads the release into the kept place and starts the install at once. The file is kept until it is installed: when the
     * install is cancelled, the banner asks Install / Later, and every later start (restoreKept) or return to the menu offers it
     * again instead of downloading it anew.
     */
    private fun downloadAndKeep(info: UpdateInfo) {
        val url = info.apkUrl
        val dir = keptDir.also { it.mkdirs() }
        val part = File(dir, keptApkName(info.build) + ".part")
        val apk = File(dir, keptApkName(info.build))
        try {
            notify(UpdateState.PROGRESS, 0)
            var current = url
            var conn: HttpURLConnection? = null
            // GitHub answers with redirects to another host; follow them by hand.
            for (hop in 0 until 8) {
                val c = URL(current).openConnection() as HttpURLConnection
                c.instanceFollowRedirects = false
                c.connectTimeout = 15000; c.readTimeout = 30000
                c.setRequestProperty("User-Agent", "WeaveRacer")
                // No transparent gzip: it hides Content-Length and with it the integrity check.
                c.setRequestProperty("Accept-Encoding", "identity")
                val code = c.responseCode
                if (code in 300..399) {
                    val next = c.getHeaderField("Location")
                    c.disconnect()
                    if (next == null) throw Exception("redirect without target")
                    val target = URL(URL(current), next)
                    if (target.protocol != "https") throw Exception("insecure redirect")
                    current = target.toString()
                    continue
                }
                if (code != 200) { c.disconnect(); throw Exception("HTTP $code") }
                conn = c
                break
            }
            if (conn == null) throw Exception("too many redirects")
            val total = conn.contentLengthLong
            var done = 0L
            var lastPct = -1
            conn.inputStream.use { input ->
                FileOutputStream(part).use { out ->
                    val buf = ByteArray(65536)
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                        done += n
                        if (total > 0) {
                            val pct = (done * 100 / total).toInt()
                            if (pct != lastPct) { lastPct = pct; notify(UpdateState.PROGRESS, pct) }
                        }
                    }
                }
            }
            conn.disconnect()
            if (total > 0 && done != total) throw Exception("incomplete download")
            if (apk.exists()) apk.delete()
            if (!part.renameTo(apk)) throw Exception("cannot save file")
            if (!isWholeApk(apk, info.build)) { apk.delete(); throw Exception("the download is not a whole update") }
            // the older kept downloads go; this one waits for Install / Later
            dir.list()?.filter { it != apk.name }?.forEach { File(dir, it).delete() }
            _pending.value = null
            _ready.value = info.build
            notify(UpdateState.READY, 100)
            // and the install starts at once, as before 4.0.7; cancelled, the file stays and is offered again (back in the app, the menu, the next start)
            activity.runOnUiThread { installKept() }
        } catch (e: Exception) {
            part.delete()
            notify(UpdateState.ERROR, 0, e.message ?: "")
        }
    }
}
