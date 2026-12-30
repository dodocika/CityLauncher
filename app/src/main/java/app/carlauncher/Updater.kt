package app.carlauncher

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

const val UPDATE_REPO = "dodocika/CityLauncher"
private const val AUTO_CHECK_INTERVAL_MS = 6L * 60L * 60L * 1000L // 6 hours

data class ReleaseUpdate(
    val tag: String,
    val versionName: String,
    val apkUrl: String,
    val sizeBytes: Long,
    val notes: String?,
)

enum class UpdateError {
    NETWORK,
    NO_APK,
    INSTALL_FAILED,
}

sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data class UpToDate(val checkedAtMs: Long) : UpdateState
    data class Available(val release: ReleaseUpdate) : UpdateState
    data class Downloading(val release: ReleaseUpdate, val progress: Int) : UpdateState
    data class ReadyToInstall(val release: ReleaseUpdate, val file: File) : UpdateState
    data class Failed(val error: UpdateError) : UpdateState
}

/** Strips a leading "v"/"V" and whitespace from a release tag or version string. */
fun normalizeVersion(raw: String): String =
    raw.trim().removePrefix("v").removePrefix("V").trim()

/** Extracts dotted numeric version segments before any "-suffix" (e.g. "0.7.25-city" -> [0, 7, 25]). */
fun parseVersionNumbers(version: String): List<Int> {
    val core = normalizeVersion(version).substringBefore('-').substringBefore('+')
    if (core.isEmpty()) return emptyList()
    return core.split('.').mapNotNull { it.trim().toIntOrNull() }
}

/** Returns true iff [remoteVersion] has a strictly higher numeric version than [currentVersion]. */
fun isNewerVersion(remoteVersion: String, currentVersion: String): Boolean {
    val remote = parseVersionNumbers(remoteVersion)
    val current = parseVersionNumbers(currentVersion)
    if (remote.isEmpty() || current.isEmpty()) return false
    val len = maxOf(remote.size, current.size)
    for (i in 0 until len) {
        val r = remote.getOrElse(i) { 0 }
        val c = current.getOrElse(i) { 0 }
        if (r != c) return r > c
    }
    return false
}

/** Checks that a download URL points over HTTPS to GitHub's release/asset hosts. */
fun isTrustedReleaseUrl(url: String): Boolean {
    val lower = url.trim().lowercase()
    if (!lower.startsWith("https://")) return false
    val host = lower.removePrefix("https://").substringBefore('/').substringBefore(':')
    return host == "github.com" ||
        host.endsWith(".github.com") ||
        host == "githubusercontent.com" ||
        host.endsWith(".githubusercontent.com")
}

/**
 * Parses either a GitHub Releases `/releases/latest` JSON payload or the lightweight `latest.json`
 * manifest on the `apk` branch, picking the best trusted `.apk` download URL.
 */
fun parseLatestRelease(json: String): ReleaseUpdate? {
    val obj = runCatching { JSONObject(json) }.getOrNull() ?: return null
    if (obj.optBoolean("draft", false) || obj.optBoolean("prerelease", false)) return null
    val tag = obj.optString("tag_name").trim().ifEmpty { obj.optString("version_name").trim() }
    if (tag.isEmpty()) return null
    val notes = obj.optString("body").trim().ifEmpty { obj.optString("notes").trim() }.ifEmpty { null }

    var pickedUrl: String? = null
    var pickedSize = 0L
    var pickedPreferred = false
    val assets = obj.optJSONArray("assets")
    if (assets != null) {
        for (i in 0 until assets.length()) {
            val asset = assets.optJSONObject(i) ?: continue
            val name = asset.optString("name").trim()
            if (!name.endsWith(".apk", ignoreCase = true)) continue
            val url = asset.optString("browser_download_url").trim()
            if (!isTrustedReleaseUrl(url)) continue
            val preferred = name.contains("city", ignoreCase = true)
            if (pickedUrl == null || (preferred && !pickedPreferred)) {
                pickedUrl = url
                pickedSize = asset.optLong("size", 0L)
                pickedPreferred = preferred
            }
        }
    }
    if (pickedUrl == null) {
        val direct = obj.optString("apk_url").trim()
        if (direct.endsWith(".apk", ignoreCase = true) && isTrustedReleaseUrl(direct)) {
            pickedUrl = direct
            pickedSize = obj.optLong("size", 0L)
        }
    }
    val apkUrl = pickedUrl ?: return null
    return ReleaseUpdate(
        tag = tag,
        versionName = normalizeVersion(tag),
        apkUrl = apkUrl,
        sizeBytes = pickedSize,
        notes = notes,
    )
}

/**
 * Checks GitHub Releases for newer CityLauncher APKs, optionally downloads them silently in the
 * background, and hands the cached APK to Android's package installer via FileProvider.
 */
class AppUpdater(private val context: Context) {
    var state by mutableStateOf<UpdateState>(UpdateState.Idle)
        private set

    var bannerDismissed by mutableStateOf(false)
        private set

    private var active = false

    fun dismissBanner() {
        bannerDismissed = true
    }

    /**
     * Checks GitHub Releases for an update.
     * When [force] is false, skips if checked within the last 6 hours.
     * When [autoDownload] is true, downloads any newer APK automatically without requiring a tap.
     */
    suspend fun check(
        prefs: Prefs,
        force: Boolean = false,
        autoDownload: Boolean = prefs.autoUpdate,
    ) {
        if (active) return
        val now = System.currentTimeMillis()
        if (!force && now - prefs.lastUpdateCheckMs < AUTO_CHECK_INTERVAL_MS && state !is UpdateState.Idle) {
            return
        }
        if (!force && now - prefs.lastUpdateCheckMs < AUTO_CHECK_INTERVAL_MS && state is UpdateState.Idle) {
            // Still check if a previously downloaded newer APK is sitting in cache ready to install.
            val cached = findCachedUpdate()
            if (cached != null) {
                state = cached
                return
            }
            return
        }
        active = true
        if (force || state is UpdateState.Idle || state is UpdateState.Failed) {
            state = UpdateState.Checking
        }
        try {
            val release = withContext(Dispatchers.IO) { fetchLatestRelease() }
            if (release == null) {
                state = if (force) UpdateState.Failed(UpdateError.NETWORK) else UpdateState.Idle
                return
            }
            prefs.lastUpdateCheckMs = System.currentTimeMillis()
            if (!isNewerVersion(release.versionName, BuildConfig.VERSION_NAME)) {
                withContext(Dispatchers.IO) { cleanUpdatesDir(keepName = null) }
                state = UpdateState.UpToDate(prefs.lastUpdateCheckMs)
                return
            }
            val target = apkFileFor(release.versionName)
            val alreadyDownloaded = withContext(Dispatchers.IO) {
                target.isFile && target.length() > 1_000_000L &&
                    (release.sizeBytes <= 0L || target.length() == release.sizeBytes)
            }
            if (alreadyDownloaded) {
                bannerDismissed = false
                state = UpdateState.ReadyToInstall(release, target)
                return
            }
            bannerDismissed = false
            state = UpdateState.Available(release)
            if (autoDownload) {
                downloadInternal(release)
            }
        } finally {
            active = false
        }
    }

    /** Downloads the currently available release APK into the app's cache directory. */
    suspend fun download(release: ReleaseUpdate) {
        if (active) return
        active = true
        try {
            downloadInternal(release)
        } finally {
            active = false
        }
    }

    private suspend fun downloadInternal(release: ReleaseUpdate) {
        state = UpdateState.Downloading(release, 0)
        val resultFile = withContext(Dispatchers.IO) {
            val dir = updatesDir()
            dir.mkdirs()
            val target = apkFileFor(release.versionName)
            val part = File(dir, "${target.name}.part")
            part.delete()
            try {
                val conn = openFollowingRedirects(release.apkUrl, connectMs = 15_000, readMs = 30_000)
                    ?: return@withContext null
                try {
                    if (conn.responseCode !in 200..299) return@withContext null
                    val headerLen = conn.getHeaderField("Content-Length")?.trim()?.toLongOrNull() ?: conn.contentLength.toLong()
                    val total = headerLen.takeIf { it > 0L } ?: release.sizeBytes
                    var downloaded = 0L
                    var lastReportedPct = -1
                    var lastReportMs = 0L
                    conn.inputStream.use { input ->
                        part.outputStream().use { output ->
                            val buf = ByteArray(16 * 1024)
                            while (true) {
                                val read = input.read(buf)
                                if (read < 0) break
                                output.write(buf, 0, read)
                                downloaded += read
                                val now = System.currentTimeMillis()
                                val pct = if (total > 0L) ((downloaded * 100L) / total).toInt().coerceIn(0, 100) else -1
                                if (pct != lastReportedPct && (now - lastReportMs >= 200L || pct == 100)) {
                                    lastReportedPct = pct
                                    lastReportMs = now
                                    withContext(Dispatchers.Main) {
                                        state = UpdateState.Downloading(release, pct)
                                    }
                                }
                            }
                            output.flush()
                        }
                    }
                    if (downloaded < 500_000L) {
                        part.delete()
                        return@withContext null
                    }
                    if (release.sizeBytes > 0L && downloaded != release.sizeBytes) {
                        part.delete()
                        return@withContext null
                    }
                    target.delete()
                    if (!part.renameTo(target)) {
                        part.copyTo(target, overwrite = true)
                        part.delete()
                    }
                    cleanUpdatesDir(keepName = target.name)
                    target
                } finally {
                    conn.disconnect()
                }
            } catch (_: Exception) {
                part.delete()
                null
            }
        }
        if (resultFile != null) {
            bannerDismissed = false
            state = UpdateState.ReadyToInstall(release, resultFile)
        } else {
            state = UpdateState.Failed(UpdateError.NETWORK)
        }
    }

    /** Returns true if Android currently allows this app to launch the package installer. */
    fun canRequestInstall(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.O || context.packageManager.canRequestPackageInstalls()

    /**
     * Launches Android's system package installer for the ready APK, or opens the "Install unknown
     * apps" settings screen if permission has not been granted yet.
     * Returns true if the installer was launched, false if permission settings were opened instead.
     */
    fun install(activity: Activity): Boolean {
        val ready = state as? UpdateState.ReadyToInstall ?: return false
        if (!ready.file.isFile) {
            state = UpdateState.Available(ready.release)
            return false
        }
        if (!canRequestInstall()) {
            val permIntent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${activity.packageName}"),
            )
            activity.tryStart(permIntent, Intent(Settings.ACTION_SECURITY_SETTINGS), Intent(Settings.ACTION_SETTINGS))
            return false
        }
        return runCatching {
            val uri = FileProvider.getUriForFile(activity, "${activity.packageName}.provider", ready.file)
            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            activity.startActivity(installIntent)
            true
        }.getOrElse {
            state = UpdateState.Failed(UpdateError.INSTALL_FAILED)
            false
        }
    }

    private fun fetchLatestRelease(): ReleaseUpdate? {
        val fromApi = fetchReleaseFromUrl(
            "https://api.github.com/repos/$UPDATE_REPO/releases/latest",
            acceptJson = true,
        )
        val fromManifest = fetchReleaseFromUrl(
            "https://raw.githubusercontent.com/$UPDATE_REPO/apk/latest.json",
            acceptJson = false,
        )
        return when {
            fromApi != null && fromManifest != null ->
                if (isNewerVersion(fromManifest.versionName, fromApi.versionName)) fromManifest else fromApi
            fromApi != null -> fromApi
            else -> fromManifest
        }
    }

    private fun fetchReleaseFromUrl(url: String, acceptJson: Boolean): ReleaseUpdate? {
        val conn = openFollowingRedirects(url, connectMs = 10_000, readMs = 15_000, acceptJson = acceptJson) ?: return null
        return try {
            if (conn.responseCode !in 200..299) null
            else conn.inputStream.bufferedReader().use { parseLatestRelease(it.readText()) }
        } catch (_: Exception) {
            null
        } finally {
            conn.disconnect()
        }
    }

    private fun openFollowingRedirects(
        startUrl: String,
        connectMs: Int,
        readMs: Int,
        acceptJson: Boolean = false,
    ): HttpURLConnection? {
        var current = startUrl
        repeat(5) {
            if (!isTrustedReleaseUrl(current)) return null
            val conn = (URL(current).openConnection() as? HttpURLConnection) ?: return null
            conn.instanceFollowRedirects = false
            conn.connectTimeout = connectMs
            conn.readTimeout = readMs
            conn.setRequestProperty("User-Agent", "CityLauncher/${BuildConfig.VERSION_NAME}")
            if (acceptJson) {
                conn.setRequestProperty("Accept", "application/vnd.github+json")
            }
            val code = conn.responseCode
            if (code in setOf(301, 302, 303, 307, 308)) {
                val next = conn.getHeaderField("Location")
                conn.disconnect()
                if (next.isNullOrBlank()) return null
                current = next
            } else {
                return conn
            }
        }
        return null
    }

    private fun updatesDir(): File = File(context.cacheDir, "updates")

    private fun apkFileFor(versionName: String): File {
        val safe = versionName.replace(Regex("[^A-Za-z0-9._-]"), "_")
        return File(updatesDir(), "CityLauncher-$safe.apk")
    }

    private fun cleanUpdatesDir(keepName: String?) {
        val files = updatesDir().listFiles() ?: return
        for (f in files) {
            if (f.name != keepName) f.delete()
        }
    }

    private fun findCachedUpdate(): UpdateState.ReadyToInstall? {
        val files = updatesDir().listFiles() ?: return null
        val newest = files
            .filter { it.isFile && it.name.startsWith("CityLauncher-") && it.name.endsWith(".apk") && it.length() > 1_000_000L }
            .mapNotNull { file ->
                val ver = file.name.removePrefix("CityLauncher-").removeSuffix(".apk")
                if (isNewerVersion(ver, BuildConfig.VERSION_NAME)) ver to file else null
            }
            .maxByOrNull { (ver, _) -> parseVersionNumbers(ver).fold(0L) { acc, n -> acc * 10_000L + n } }
            ?: return null
        val release = ReleaseUpdate(
            tag = "v${newest.first}",
            versionName = newest.first,
            apkUrl = "",
            sizeBytes = newest.second.length(),
            notes = null,
        )
        return UpdateState.ReadyToInstall(release, newest.second)
    }
}
