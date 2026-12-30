package com.antigravity.control.data.local

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.util.LruCache
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import com.antigravity.control.data.model.MessageAttachment
import com.antigravity.control.data.model.PairedComputer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * Storage-efficient Media & Attachment Cache for Android 8+:
 * - Bounded 25 MB LRU disk cache in `cacheDir/media_cache/` (respects minimal storage!)
 * - In-memory 20 MB Bitmap LruCache so scrolling inline images stays silky 60/120 FPS
 * - Streams media on demand from PC Bridge (`/api/native/media`) with Bearer auth
 * - Opens audio, video, PDF, APK, and any file via external Android apps using secure FileProvider
 */
class MediaCacheManager(
    private val context: Context,
    baseHttp: OkHttpClient
) {
    private val cacheDir = File(context.cacheDir, "media_cache").apply { mkdirs() }
    private val maxDiskBytes = 25L * 1024L * 1024L

    private val mediaHttp = baseHttp.newBuilder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .build()

    // In-memory LRU bitmap cache (20 MB cap) to avoid re-decoding images during LazyColumn scroll
    private val bitmapCache = object : LruCache<String, Bitmap>(20 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = (value.byteCount / 1024).coerceAtLeast(1)
    }

    fun getCachedBitmap(cacheKey: String): Bitmap? = bitmapCache.get(cacheKey)

    fun cacheKeyFor(att: MessageAttachment): String =
        att.localPath?.takeIf { it.isNotBlank() }
            ?: att.pcMediaPath?.takeIf { it.isNotBlank() }
            ?: att.name

    /**
     * Persists a sent local attachment inside the bounded `media_cache/` directory so images stay visible
     * inline and audio/video/files remain openable in external apps.
     */
    fun retainSentLocalFile(srcPath: String, displayName: String): String {
        val src = File(srcPath)
        if (!src.exists()) return srcPath
        val ext = displayName.substringAfterLast('.', "").take(8).replace(Regex("[^a-zA-Z0-9]"), "")
        val hash = sha1Short("$srcPath:${src.length()}:${System.currentTimeMillis()}")
        val destName = if (ext.isNotBlank()) "sent_$hash.$ext" else "sent_$hash"
        val dest = File(cacheDir, destName)
        runCatching {
            if (!src.renameTo(dest)) {
                src.copyTo(dest, overwrite = true)
                src.delete()
            }
            enforceDiskBudget()
        }
        return if (dest.exists()) dest.absolutePath else srcPath
    }

    suspend fun resolveOrFetchFile(att: MessageAttachment, onlinePc: PairedComputer?): File? =
        withContext(Dispatchers.IO) {
            if (!att.localPath.isNullOrBlank()) {
                val local = File(att.localPath)
                if (local.exists() && local.length() > 0L) {
                    local.setLastModified(System.currentTimeMillis())
                    return@withContext local
                }
            }

            val pcPath = att.pcMediaPath?.takeIf { it.isNotBlank() } ?: return@withContext null
            val ext = att.name.substringAfterLast('.', "").take(8).replace(Regex("[^a-zA-Z0-9]"), "")
            val hash = sha1Short(pcPath)
            val cached = File(cacheDir, if (ext.isNotBlank()) "pc_$hash.$ext" else "pc_$hash")
            if (cached.exists() && cached.length() > 0L) {
                cached.setLastModified(System.currentTimeMillis())
                return@withContext cached
            }

            if (onlinePc == null || onlinePc.isDuoRelayActive) return@withContext null
            val encoded = URLEncoder.encode(pcPath, "UTF-8")
            val req = Request.Builder()
                .url("${onlinePc.activeBaseUrl()}/api/native/media?path=$encoded")
                .header("Authorization", "Bearer ${onlinePc.token}")
                .build()

            runCatching {
                mediaHttp.newCall(req).execute().use { res ->
                    if (!res.isSuccessful) return@use null
                    val tmp = File(cacheDir, "${cached.name}.part")
                    res.body?.byteStream()?.use { input ->
                        tmp.outputStream().use { out -> input.copyTo(out) }
                    } ?: return@use null
                    if (tmp.exists() && tmp.length() > 0L) {
                        if (!tmp.renameTo(cached)) {
                            tmp.copyTo(cached, overwrite = true)
                            tmp.delete()
                        }
                        enforceDiskBudget()
                        cached
                    } else {
                        tmp.delete()
                        null
                    }
                }
            }.getOrNull()
        }

    suspend fun loadInlineBitmap(att: MessageAttachment, onlinePc: PairedComputer?, maxDimPx: Int = 1440): Bitmap? =
        withContext(Dispatchers.IO) {
            val key = cacheKeyFor(att)
            bitmapCache.get(key)?.let { return@withContext it }
            val file = resolveOrFetchFile(att, onlinePc) ?: return@withContext null
            val decoded = decodeDownsampled(file, maxDimPx) ?: return@withContext null
            bitmapCache.put(key, decoded)
            decoded
        }

    private fun decodeDownsampled(file: File, maxDimPx: Int): Bitmap? {
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            val w = bounds.outWidth
            val h = bounds.outHeight
            if (w <= 0 || h <= 0) return null
            var sample = 1
            while ((w / sample) > maxDimPx || (h / sample) > maxDimPx) {
                sample *= 2
            }
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.RGB_565
            }
            val raw = BitmapFactory.decodeFile(file.absolutePath, opts) ?: return null
            applyExifRotation(file, raw)
        }.getOrNull()
    }

    private fun applyExifRotation(file: File, bitmap: Bitmap): Bitmap {
        val orientation = runCatching {
            ExifInterface(file.absolutePath).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL
            )
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
        val degrees = when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90f
            ExifInterface.ORIENTATION_ROTATE_180 -> 180f
            ExifInterface.ORIENTATION_ROTATE_270 -> 270f
            else -> 0f
        }
        if (degrees == 0f) return bitmap
        return runCatching {
            val matrix = Matrix().apply { postRotate(degrees) }
            val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
            if (rotated !== bitmap) bitmap.recycle()
            rotated
        }.getOrDefault(bitmap)
    }

    fun openFileInExternalApp(activityContext: Context, file: File, mimeHint: String? = null): Result<Unit> {
        return runCatching {
            val uri = FileProvider.getUriForFile(
                activityContext,
                "${activityContext.packageName}.fileprovider",
                file
            )
            val resolvedMime = resolveMimeType(file.name, mimeHint)
            val viewIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, resolvedMime)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val chooser = Intent.createChooser(viewIntent, "Mở tệp bằng ứng dụng…").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            activityContext.startActivity(chooser)
        }
    }

    private fun resolveMimeType(fileName: String, hint: String?): String {
        if (!hint.isNullOrBlank() && hint != "application/octet-stream" && hint != "*/*") {
            return hint.substringBefore(';').trim()
        }
        val ext = fileName.substringAfterLast('.', "").lowercase()
        return when (ext) {
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "webp" -> "image/webp"
            "gif" -> "image/gif"
            "mp4", "m4v" -> "video/mp4"
            "mkv" -> "video/x-matroska"
            "webm" -> "video/webm"
            "mov" -> "video/quicktime"
            "mp3" -> "audio/mpeg"
            "wav" -> "audio/wav"
            "m4a", "aac" -> "audio/mp4"
            "ogg", "opus" -> "audio/ogg"
            "flac" -> "audio/flac"
            "pdf" -> "application/pdf"
            "apk" -> "application/vnd.android.package-archive"
            "zip" -> "application/zip"
            "txt", "log", "md" -> "text/plain"
            else -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "*/*"
        }
    }

    private fun enforceDiskBudget() {
        val files = cacheDir.listFiles()?.filter { it.isFile }?.sortedBy { it.lastModified() } ?: return
        var total = files.sumOf { it.length() }
        for (f in files) {
            if (total <= maxDiskBytes) break
            val len = f.length()
            if (f.delete()) total -= len
        }
    }

    private fun sha1Short(input: String): String {
        val digest = MessageDigest.getInstance("SHA-1").digest(input.toByteArray(Charsets.UTF_8))
        return digest.take(10).joinToString("") { "%02x".format(it) }
    }
}
