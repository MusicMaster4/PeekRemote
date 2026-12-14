package com.peekremote.mobile.updater

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.peekremote.mobile.BuildConfig
import com.peekremote.mobile.net.PeekApiClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest

data class UpdateInfo(
    val version: String,
    val tag: String,
    val channel: String,
    val apkUrl: String,
    val sha256: String?,
    val notes: String,
)

sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data object UpToDate : UpdateState
    data class Available(val info: UpdateInfo) : UpdateState
    data class Downloading(val info: UpdateInfo, val percent: Int) : UpdateState
    data class Ready(val info: UpdateInfo, val apkFile: File) : UpdateState
    data class Error(val message: String) : UpdateState
}

/**
 * Channel-aware self-updater matching Peek Remote's desktop release channels:
 *  - Builds from `testing` follow GitHub prereleases tagged `vX.Y.Z-testing.N`
 *    (manifest `android-testing.json`).
 *  - Builds from `main` follow stable GitHub Releases tagged `vX.Y.Z`
 *    (manifest `android-latest.json`).
 */
object AppUpdater {
    private const val API_BASE = "https://api.github.com/repos/${BuildConfig.GITHUB_REPO}"

    val currentVersion: String get() = BuildConfig.APP_VERSION_NAME
    val currentChannel: String get() = BuildConfig.UPDATE_CHANNEL

    fun compareVersions(aRaw: String, bRaw: String): Int {
        data class Parsed(val major: Int, val minor: Int, val patch: Int, val isTesting: Boolean, val testingNum: Int)
        fun parse(raw: String): Parsed {
            val clean = raw.trim().removePrefix("v")
            val m = Regex("""^(\d+)\.(\d+)\.(\d+)(?:-testing\.(\d+))?""").find(clean)
                ?: return Parsed(0, 0, 0, true, 0)
            val testingStr = m.groupValues[4]
            return Parsed(
                major = m.groupValues[1].toIntOrNull() ?: 0,
                minor = m.groupValues[2].toIntOrNull() ?: 0,
                patch = m.groupValues[3].toIntOrNull() ?: 0,
                isTesting = testingStr.isNotEmpty(),
                testingNum = testingStr.toIntOrNull() ?: 0,
            )
        }
        val a = parse(aRaw)
        val b = parse(bRaw)
        if (a.major != b.major) return a.major.compareTo(b.major)
        if (a.minor != b.minor) return a.minor.compareTo(b.minor)
        if (a.patch != b.patch) return a.patch.compareTo(b.patch)
        if (a.isTesting != b.isTesting) return if (a.isTesting) -1 else 1
        return a.testingNum.compareTo(b.testingNum)
    }

    suspend fun checkForUpdate(): UpdateInfo? = withContext(Dispatchers.IO) {
        val channel = currentChannel.lowercase()
        val release = if (channel == "testing") {
            findLatestTestingRelease()
        } else {
            fetchStableLatestRelease()
        } ?: return@withContext null

        val info = extractUpdateInfo(release, channel) ?: return@withContext null
        if (compareVersions(info.version, currentVersion) > 0) info else null
    }

    suspend fun downloadUpdate(
        context: Context,
        info: UpdateInfo,
        onProgress: (Int) -> Unit,
    ): File = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        dir.listFiles()?.forEach { if (it.name.endsWith(".apk")) it.delete() }
        val target = File(dir, "Peek-Remote-${info.version}.apk")
        val tmp = File(dir, "Peek-Remote-${info.version}.apk.part")

        val req = Request.Builder()
            .url(info.apkUrl)
            .header("User-Agent", PeekApiClient.userAgent())
            .build()

        PeekApiClient.httpClient.newCall(req).execute().use { res ->
            if (!res.isSuccessful) throw IOException("Download failed (HTTP ${res.code})")
            val body = res.body ?: throw IOException("Empty APK response")
            val total = body.contentLength()
            val digest = MessageDigest.getInstance("SHA-256")
            var written = 0L
            var lastPct = -1

            body.byteStream().use { input ->
                FileOutputStream(tmp).use { output ->
                    val buf = ByteArray(32 * 1024)
                    while (true) {
                        val read = input.read(buf)
                        if (read <= 0) break
                        output.write(buf, 0, read)
                        digest.update(buf, 0, read)
                        written += read
                        if (total > 0) {
                            val pct = ((written * 100) / total).toInt().coerceIn(0, 100)
                            if (pct != lastPct) {
                                lastPct = pct
                                onProgress(pct)
                            }
                        }
                    }
                }
            }

            if (!info.sha256.isNullOrBlank()) {
                val actual = digest.digest().joinToString("") { "%02x".format(it) }
                if (!actual.equals(info.sha256.trim(), ignoreCase = true)) {
                    tmp.delete()
                    throw IOException("Downloaded APK checksum mismatch.")
                }
            }
        }

        if (target.exists()) target.delete()
        if (!tmp.renameTo(target)) throw IOException("Could not prepare downloaded APK.")
        onProgress(100)
        target
    }

    fun installApk(context: Context, apkFile: File): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !context.packageManager.canRequestPackageInstalls()
        ) {
            val permIntent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(permIntent)
            return false
        }

        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile
        )
        val installIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(installIntent)
        return true
    }

    private fun fetchStableLatestRelease(): JSONObject? {
        val req = Request.Builder()
            .url("$API_BASE/releases/latest")
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", PeekApiClient.userAgent())
            .build()
        PeekApiClient.httpClient.newCall(req).execute().use { res ->
            if (!res.isSuccessful) return null
            val raw = res.body?.string() ?: return null
            val obj = JSONObject(raw)
            return if (obj.optBoolean("draft", false) || obj.optBoolean("prerelease", false)) null else obj
        }
    }

    private fun findLatestTestingRelease(): JSONObject? {
        val req = Request.Builder()
            .url("$API_BASE/releases?per_page=20")
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", PeekApiClient.userAgent())
            .build()
        PeekApiClient.httpClient.newCall(req).execute().use { res ->
            if (!res.isSuccessful) return null
            val arr = JSONArray(res.body?.string() ?: "[]")
            var best: JSONObject? = null
            var bestVer = ""
            for (i in 0 until arr.length()) {
                val rel = arr.optJSONObject(i) ?: continue
                if (rel.optBoolean("draft", false)) continue
                val tag = rel.optString("tag_name", "")
                if (!rel.optBoolean("prerelease", false) || !tag.contains("-testing.", ignoreCase = true)) {
                    continue
                }
                val ver = tag.removePrefix("v")
                if (best == null || compareVersions(ver, bestVer) > 0) {
                    best = rel
                    bestVer = ver
                }
            }
            return best
        }
    }

    private fun extractUpdateInfo(release: JSONObject, channel: String): UpdateInfo? {
        val tag = release.optString("tag_name", "")
        val version = tag.removePrefix("v")
        val notes = release.optString("body", "")
        val assets = release.optJSONArray("assets") ?: JSONArray()
        val manifestName = if (channel == "testing") "android-testing.json" else "android-latest.json"

        var manifestUrl: String? = null
        var fallbackApkUrl: String? = null
        for (i in 0 until assets.length()) {
            val asset = assets.optJSONObject(i) ?: continue
            val name = asset.optString("name", "")
            val url = asset.optString("browser_download_url", "")
            if (name.equals(manifestName, ignoreCase = true) && url.isNotBlank()) {
                manifestUrl = url
            } else if (name.endsWith(".apk", ignoreCase = true) && url.isNotBlank()) {
                fallbackApkUrl = url
            }
        }

        if (manifestUrl != null) {
            try {
                val req = Request.Builder()
                    .url(manifestUrl)
                    .header("User-Agent", PeekApiClient.userAgent())
                    .build()
                PeekApiClient.httpClient.newCall(req).execute().use { res ->
                    if (res.isSuccessful) {
                        val m = JSONObject(res.body?.string() ?: "{}")
                        val apkUrl = m.optString("apkUrl", fallbackApkUrl ?: "")
                        if (apkUrl.isNotBlank()) {
                            return UpdateInfo(
                                version = m.optString("version", version).removePrefix("v"),
                                tag = m.optString("tag", tag),
                                channel = m.optString("channel", channel),
                                apkUrl = apkUrl,
                                sha256 = m.optString("sha256", "").ifBlank { null },
                                notes = notes,
                            )
                        }
                    }
                }
            } catch (_: Exception) {
                // Fall back to direct APK asset URL below
            }
        }

        val apk = fallbackApkUrl ?: return null
        return UpdateInfo(
            version = version,
            tag = tag,
            channel = channel,
            apkUrl = apk,
            sha256 = null,
            notes = notes,
        )
    }
}
