package com.antigravity.control.system

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.antigravity.control.data.model.ReleaseInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream

/**
 * Direct In-App APK Self-Updater powered by GitHub Releases.
 * Compatible with Android 8.0 (API 26) through Android 16 via FileProvider + REQUEST_INSTALL_PACKAGES.
 */
class AppUpdateManager(
    private val context: Context,
    private val http: OkHttpClient
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val updatesDir: File
        get() = File(context.cacheDir, "updates").apply { mkdirs() }

    /**
     * Automatically deletes obsolete downloaded APK installers from cache (saves ~22 MB per release!).
     */
    fun cleanupObsoleteApkCache(currentVersionName: String): Long {
        val dir = File(context.cacheDir, "updates")
        if (!dir.exists()) return 0L
        var freed = 0L
        val now = System.currentTimeMillis()
        dir.listFiles()?.forEach { f ->
            if (!f.isFile) return@forEach
            val verMatch = Regex("v(\\d+\\.\\d+\\.\\d+)").find(f.name)
            val fileVer = verMatch?.groupValues?.getOrNull(1)
            val isObsolete = when {
                f.name.endsWith(".part") && (now - f.lastModified() > 3600_000L) -> true
                fileVer != null && !isNewerVersion(fileVer, currentVersionName) -> true
                now - f.lastModified() > 24 * 3600_000L -> true
                else -> false
            }
            if (isObsolete) {
                val sz = f.length()
                if (runCatching { f.delete() }.getOrDefault(false)) freed += sz
            }
        }
        return freed
    }

    fun clearAllCachedApks(): Long {
        val dir = File(context.cacheDir, "updates")
        if (!dir.exists()) return 0L
        var freed = 0L
        dir.listFiles()?.forEach { f ->
            if (f.isFile) {
                val sz = f.length()
                if (runCatching { f.delete() }.getOrDefault(false)) freed += sz
            }
        }
        return freed
    }

    suspend fun fetchLatestRelease(repo: String, githubToken: String = ""): ReleaseInfo? = withContext(Dispatchers.IO) {
        val cleanRepo = repo.trim().removePrefix("https://github.com/").trim('/')
        require(cleanRepo.contains("/")) { "Định dạng GitHub repo không hợp lệ (cần owner/repo)." }

        val reqBuilder = Request.Builder()
            .url("https://api.github.com/repos/$cleanRepo/releases/latest")
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "AntigravityControl-Android")
        if (githubToken.isNotBlank()) {
            reqBuilder.header("Authorization", "Bearer ${githubToken.trim()}")
        }

        http.newCall(reqBuilder.build()).execute().use { res ->
            if (res.code == 404) return@withContext null
            val body = res.body?.string().orEmpty()
            if (!res.isSuccessful) {
                error("GitHub Releases lỗi (${res.code}): ${body.take(200)}")
            }

            val obj = json.parseToJsonElement(body).jsonObject
            val tagName = obj["tag_name"]?.jsonPrimitive?.content.orEmpty()
            val versionName = normalizeVersion(tagName)
            val title = obj["name"]?.jsonPrimitive?.content?.ifBlank { tagName } ?: tagName
            val changelog = obj["body"]?.jsonPrimitive?.content.orEmpty()
            val publishedAt = obj["published_at"]?.jsonPrimitive?.content.orEmpty()
            val htmlUrl = obj["html_url"]?.jsonPrimitive?.content.orEmpty()

            val assets = obj["assets"]?.jsonArray.orEmpty().map { it.jsonObject }
            val apkAsset = assets.firstOrNull {
                val n = it["name"]?.jsonPrimitive?.content.orEmpty().lowercase()
                n.endsWith(".apk") && n.contains("release")
            } ?: assets.firstOrNull {
                it["name"]?.jsonPrimitive?.content.orEmpty().lowercase().endsWith(".apk")
            }

            ReleaseInfo(
                tagName = tagName,
                versionName = versionName,
                title = title,
                changelog = changelog,
                apkName = apkAsset?.get("name")?.jsonPrimitive?.content ?: "antigravity-control-$tagName.apk",
                apkDownloadUrl = apkAsset?.get("browser_download_url")?.jsonPrimitive?.content.orEmpty(),
                apkSizeBytes = apkAsset?.get("size")?.jsonPrimitive?.longOrNull ?: 0L,
                publishedAt = publishedAt,
                htmlUrl = htmlUrl
            )
        }
    }

    suspend fun downloadApk(
        release: ReleaseInfo,
        githubToken: String = "",
        onProgress: (downloadedBytes: Long, totalBytes: Long, progress: Float) -> Unit
    ): File = withContext(Dispatchers.IO) {
        require(release.apkDownloadUrl.isNotBlank()) {
            "Bản phát hành ${release.tagName} chưa đính kèm tệp .apk."
        }

        // Clean stale cached APKs
        updatesDir.listFiles()?.forEach { old ->
            if (old.isFile) runCatching { old.delete() }
        }

        val safeName = release.apkName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        val targetFile = File(updatesDir, safeName)
        val partFile = File(updatesDir, "$safeName.part")

        val reqBuilder = Request.Builder()
            .url(release.apkDownloadUrl)
            .header("User-Agent", "AntigravityControl-Android")
        if (githubToken.isNotBlank()) {
            reqBuilder.header("Authorization", "Bearer ${githubToken.trim()}")
        }

        http.newCall(reqBuilder.build()).execute().use { res ->
            if (!res.isSuccessful) {
                error("Tải APK thất bại (HTTP ${res.code})")
            }
            val body = res.body ?: error("Phản hồi tải APK trống")
            val total = body.contentLength().takeIf { it > 0 } ?: release.apkSizeBytes

            body.byteStream().use { input ->
                FileOutputStream(partFile).use { output ->
                    val buffer = ByteArray(16 * 1024)
                    var downloaded = 0L
                    var lastReport = 0L
                    var read: Int
                    while (input.read(buffer).also { read = it } != -1) {
                        output.write(buffer, 0, read)
                        downloaded += read
                        if (downloaded - lastReport >= 64 * 1024 || downloaded == total) {
                            lastReport = downloaded
                            val pct = if (total > 0) (downloaded.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0f
                            onProgress(downloaded, total, pct)
                        }
                    }
                    output.flush()
                }
            }
        }

        if (targetFile.exists()) targetFile.delete()
        if (!partFile.renameTo(targetFile)) {
            partFile.copyTo(targetFile, overwrite = true)
            partFile.delete()
        }
        onProgress(targetFile.length(), targetFile.length(), 1f)
        targetFile
    }

    fun canRequestPackageInstalls(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.packageManager.canRequestPackageInstalls()
        } else {
            true
        }
    }

    fun buildInstallPermissionIntent(): Intent {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        } else {
            Intent(Settings.ACTION_SECURITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    fun installApk(apkFile: File): Boolean {
        if (!apkFile.exists()) return false
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        return true
    }

    companion object {
        fun normalizeVersion(raw: String): String {
            return raw.trim().removePrefix("v").removePrefix("V").substringBefore("-")
        }

        /**
         * Returns true if [remoteVersion] is strictly newer than [currentVersion] (SemVer numeric compare).
         */
        fun isNewerVersion(remoteVersion: String, currentVersion: String): Boolean {
            val remoteParts = normalizeVersion(remoteVersion).split(".").map { it.toIntOrNull() ?: 0 }
            val currentParts = normalizeVersion(currentVersion).split(".").map { it.toIntOrNull() ?: 0 }
            val maxLen = maxOf(remoteParts.size, currentParts.size)
            for (i in 0 until maxLen) {
                val r = remoteParts.getOrElse(i) { 0 }
                val c = currentParts.getOrElse(i) { 0 }
                if (r != c) return r > c
            }
            return false
        }
    }
}
