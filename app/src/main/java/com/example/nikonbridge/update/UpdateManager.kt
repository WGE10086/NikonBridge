package com.example.nikonbridge.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

/** Information about the latest release published on GitHub. */
data class UpdateInfo(
    val versionCode: Int,
    val versionName: String,
    val downloadUrl: String,
    val publishedAt: String,
    val notes: String
)

/** Result of a version check. */
sealed class UpdateCheckResult {
    data class Available(val info: UpdateInfo) : UpdateCheckResult()
    object UpToDate : UpdateCheckResult()
    data class Error(val message: String) : UpdateCheckResult()
}

/**
 * Online self-update: checks the GitHub Releases API for a newer build,
 * downloads the APK and opens the system installer through a FileProvider.
 *
 * This is the ONLY network feature in the app and it is used solely to fetch
 * the app's own update package — no account, AI or cloud photo service.
 */
object UpdateManager {

    private const val RELEASES_API =
        "https://api.github.com/repos/WGE10086/NikonBridge/releases/latest"
    private const val APK_NAME = "app-debug.apk"
    private const val AUTHORITY_SUFFIX = ".fileprovider"

    private fun currentVersionCode(context: Context): Int = try {
        val p = context.packageManager.getPackageInfo(context.packageName, 0)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) p.longVersionCode.toInt()
        else @Suppress("DEPRECATION") p.versionCode
    } catch (_: Exception) {
        0
    }

    /** Query the latest GitHub release and compare versionCode with the installed app. */
    suspend fun checkForUpdate(context: Context): UpdateCheckResult = withContext(Dispatchers.IO) {
        try {
            val conn = URL(RELEASES_API).openConnection() as HttpURLConnection
            conn.requestMethod = "GET"
            conn.setRequestProperty("Accept", "application/vnd.github+json")
            conn.setRequestProperty("User-Agent", "NikonBridge-Updater")
            conn.connectTimeout = 15000
            conn.readTimeout = 15000
            val body = try {
                conn.inputStream.bufferedReader().use { it.readText() }
            } finally {
                conn.disconnect()
            }
            val json = JSONObject(body)
            val remoteCode = parseTagCode(json.optString("tag_name"))
            val installed = currentVersionCode(context)

            val assets = json.optJSONArray("assets")
            var downloadUrl = ""
            if (assets != null) {
                for (i in 0 until assets.length()) {
                    val a = assets.optJSONObject(i) ?: continue
                    if (a.optString("name") == APK_NAME) {
                        downloadUrl = a.optString("browser_download_url")
                        break
                    }
                }
            }
            if (remoteCode <= 0) {
                UpdateCheckResult.Error("无法解析远程版本号")
            } else if (remoteCode <= installed) {
                UpdateCheckResult.UpToDate
            } else if (downloadUrl.isBlank()) {
                UpdateCheckResult.Error("最新版本未提供 APK 安装包")
            } else {
                UpdateCheckResult.Available(
                    UpdateInfo(
                        versionCode = remoteCode,
                        versionName = json.optString("tag_name"),
                        downloadUrl = downloadUrl,
                        publishedAt = json.optString("published_at"),
                        notes = json.optString("body")
                    )
                )
            }
        } catch (e: Exception) {
            UpdateCheckResult.Error(e.message ?: "检查更新失败")
        }
    }

    /** Parse a tag like "v42" into 42. */
    private fun parseTagCode(tag: String): Int {
        val digits = tag.trim().trimStart('v', 'V')
        return digits.toIntOrNull() ?: 0
    }

    /** Download the APK into the app cache, reporting 0..100 progress. */
    suspend fun downloadApk(
        context: Context,
        info: UpdateInfo,
        onProgress: (Int) -> Unit
    ): File = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        val out = File(dir, "update-${info.versionCode}.apk")
        val conn = URL(info.downloadUrl).openConnection() as HttpURLConnection
        conn.requestMethod = "GET"
        conn.setRequestProperty("User-Agent", "NikonBridge-Updater")
        conn.connectTimeout = 20000
        conn.readTimeout = 60000
        conn.instanceFollowRedirects = true
        try {
            conn.connect()
            val total = conn.contentLength
            val input = conn.inputStream
            val fos = FileOutputStream(out)
            val buf = ByteArray(16 * 1024)
            var read: Int
            var downloaded = 0L
            while (input.read(buf).also { read = it } != -1) {
                fos.write(buf, 0, read)
                downloaded += read
                val pct = if (total > 0) ((downloaded * 100) / total).toInt() else -1
                onProgress(pct)
            }
            fos.flush()
            fos.close()
            input.close()
        } finally {
            conn.disconnect()
        }
        if (!out.exists() || out.length() < 1024L) {
            throw IllegalStateException("下载的安装包不完整")
        }
        out
    }

    /** Whether the OS allows installing APKs from unknown sources. */
    fun canInstallUnknownApps(context: Context): Boolean = try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.packageManager.canRequestPackageInstalls()
        } else {
            true
        }
    } catch (_: Exception) {
        false
    }

    /** Build an intent that opens the "install unknown apps" settings screen. */
    fun unknownAppsSettingsIntent(context: Context): Intent {
        val uri = Uri.parse("package:${context.packageName}")
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, uri)
        } else {
            Intent(android.provider.Settings.ACTION_SECURITY_SETTINGS)
        }
    }

    /** Open the system installer for the downloaded APK. */
    fun installApk(context: Context, apk: File) {
        val uri: Uri = FileProvider.getUriForFile(
            context,
            context.packageName + AUTHORITY_SUFFIX,
            apk
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK
        }
        context.startActivity(intent)
    }

    /** Delete stale downloaded update packages. */
    fun clearDownloads(context: Context) {
        File(context.cacheDir, "updates").deleteRecursively()
    }
}
