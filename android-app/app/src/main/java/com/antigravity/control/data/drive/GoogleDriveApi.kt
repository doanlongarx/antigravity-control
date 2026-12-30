package com.antigravity.control.data.drive

import com.antigravity.control.data.model.DriveSearchItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.ByteArrayOutputStream
import java.net.URLEncoder
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

data class RemoteDriveFile(
    val id: String,
    val name: String,
    val mimeType: String,
    val md5Checksum: String?,
    val modifiedTime: String,
    val size: Long,
    val relPath: String = name
)

class GoogleDriveApi(
    private val auth: GoogleDriveAuth,
    private val http: OkHttpClient
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val folderCache = ConcurrentHashMap<String, String>()

    companion object {
        private const val DRIVE_API = "https://www.googleapis.com/drive/v3"
        private const val DRIVE_UPLOAD_API = "https://www.googleapis.com/upload/drive/v3"
        const val FOLDER_MIME = "application/vnd.google-apps.folder"
    }

    private fun escapeQuery(s: String): String = s.replace("\\", "\\\\").replace("'", "\\'")
    private fun encode(s: String): String = URLEncoder.encode(s, "UTF-8")

    private suspend fun executeString(requestBuilder: Request.Builder): String = withContext(Dispatchers.IO) {
        var lastError: Throwable? = null
        for (attempt in 0..2) {
            val token = auth.getValidAccessToken()
            val req = requestBuilder.header("Authorization", "Bearer $token").build()
            val res = http.newCall(req).execute()
            val code = res.code
            val body = res.use { it.body?.string().orEmpty() }
            if (code in 200..299) return@withContext body
            if (code == 429 || code in 500..504) {
                lastError = IllegalStateException("Google Drive API $code: ${body.take(260)}")
                kotlinx.coroutines.delay(500L * (1 shl attempt))
                continue
            }
            error("Google Drive API $code: ${body.take(260)}")
        }
        throw lastError ?: IllegalStateException("Google Drive API failed")
    }

    suspend fun findChild(parentId: String, name: String, mimeType: String? = null): RemoteDriveFile? {
        val clauses = mutableListOf(
            "'$parentId' in parents",
            "name = '${escapeQuery(name)}'",
            "trashed = false"
        )
        if (mimeType != null) clauses.add("mimeType = '$mimeType'")
        val q = encode(clauses.joinToString(" and "))
        val fields = encode("files(id,name,mimeType,md5Checksum,modifiedTime,size)")
        val raw = executeString(Request.Builder().url("$DRIVE_API/files?q=$q&fields=$fields&pageSize=5"))
        val files = json.parseToJsonElement(raw).jsonObject["files"]?.jsonArray ?: return null
        return files.firstOrNull()?.jsonObject?.toRemoteFile()
    }

    suspend fun ensureFolder(parentId: String, name: String): String {
        val key = "$parentId/$name"
        folderCache[key]?.let { return it }

        val existing = findChild(parentId, name, FOLDER_MIME)
        if (existing != null) {
            folderCache[key] = existing.id
            return existing.id
        }

        val payload = buildJsonObject {
            put("name", name)
            put("mimeType", FOLDER_MIME)
            put("parents", buildJsonArray { add(kotlinx.serialization.json.JsonPrimitive(parentId)) })
        }.toString()

        val raw = executeString(
            Request.Builder()
                .url("$DRIVE_API/files?fields=id,name")
                .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
        )
        val id = json.parseToJsonElement(raw).jsonObject["id"]!!.jsonPrimitive.content
        folderCache[key] = id
        return id
    }

    suspend fun ensureFolderPath(rootId: String, segments: List<String>): String {
        var current = rootId
        for (seg in segments) {
            if (seg.isBlank()) continue
            current = ensureFolder(current, seg)
        }
        return current
    }

    suspend fun listChildren(folderId: String): List<RemoteDriveFile> {
        val out = mutableListOf<RemoteDriveFile>()
        var pageToken: String? = null
        do {
            val q = encode("'$folderId' in parents and trashed = false")
            val fields = encode("nextPageToken,files(id,name,mimeType,md5Checksum,modifiedTime,size)")
            val tokenQuery = if (pageToken != null) "&pageToken=${encode(pageToken)}" else ""
            val raw = executeString(Request.Builder().url("$DRIVE_API/files?q=$q&fields=$fields&pageSize=500$tokenQuery"))
            val obj = json.parseToJsonElement(raw).jsonObject
            val arr = obj["files"] as? JsonArray
            arr?.forEach { elem -> out.add(elem.jsonObject.toRemoteFile()) }
            pageToken = obj["nextPageToken"]?.jsonPrimitive?.content
        } while (!pageToken.isNullOrBlank())
        return out
    }

    suspend fun listTreeFiles(folderId: String, prefix: String = ""): List<RemoteDriveFile> {
        val result = mutableListOf<RemoteDriveFile>()
        for (child in listChildren(folderId)) {
            val rel = if (prefix.isBlank()) child.name else "$prefix/${child.name}"
            if (child.mimeType == FOLDER_MIME) {
                folderCache["$folderId/${child.name}"] = child.id
                result.addAll(listTreeFiles(child.id, rel))
            } else {
                result.add(child.copy(relPath = rel))
            }
        }
        return result
    }

    suspend fun downloadBytes(fileId: String): ByteArray = withContext(Dispatchers.IO) {
        val token = auth.getValidAccessToken()
        val req = Request.Builder()
            .url("$DRIVE_API/files/$fileId?alt=media")
            .header("Authorization", "Bearer $token")
            .build()
        http.newCall(req).execute().use { res ->
            if (!res.isSuccessful) error("Tải file thất bại (${res.code})")
            res.body?.bytes() ?: ByteArray(0)
        }
    }

    suspend fun uploadBytes(
        parentId: String,
        fileName: String,
        content: ByteArray,
        existingFileId: String? = null,
        mimeType: String = "text/plain"
    ): RemoteDriveFile {
        val boundary = "agy_${UUID.randomUUID().toString().replace("-", "")}"
        val metadata = if (existingFileId != null) {
            buildJsonObject { put("name", fileName) }.toString()
        } else {
            buildJsonObject {
                put("name", fileName)
                put("parents", buildJsonArray { add(kotlinx.serialization.json.JsonPrimitive(parentId)) })
            }.toString()
        }

        val baos = ByteArrayOutputStream()
        baos.write("--$boundary\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n$metadata\r\n".toByteArray())
        baos.write("--$boundary\r\nContent-Type: $mimeType\r\n\r\n".toByteArray())
        baos.write(content)
        baos.write("\r\n--$boundary--".toByteArray())

        val fields = encode("id,name,mimeType,md5Checksum,modifiedTime,size")
        val url = if (existingFileId != null) {
            "$DRIVE_UPLOAD_API/files/$existingFileId?uploadType=multipart&fields=$fields"
        } else {
            "$DRIVE_UPLOAD_API/files?uploadType=multipart&fields=$fields"
        }

        val body = baos.toByteArray().toRequestBody("multipart/related; boundary=$boundary".toMediaType())
        val builder = Request.Builder().url(url)
        val raw = executeString(if (existingFileId != null) builder.patch(body) else builder.post(body))
        return json.parseToJsonElement(raw).jsonObject.toRemoteFile()
    }

    suspend fun trashFile(fileId: String) {
        val body = """{"trashed":true}""".toRequestBody("application/json; charset=utf-8".toMediaType())
        executeString(Request.Builder().url("$DRIVE_API/files/$fileId").patch(body))
    }

    /**
     * Cloud-First Full-Text Search on Google Drive — finds matching code files WITHOUT downloading
     * the whole repository to Android storage!
     */
    suspend fun searchFullText(query: String, pageSize: Int = 25): List<RemoteDriveFile> {
        val clean = query.trim()
        if (clean.isBlank()) return emptyList()
        val q = encode("fullText contains '${escapeQuery(clean)}' and trashed = false and mimeType != '$FOLDER_MIME'")
        val fields = encode("files(id,name,mimeType,md5Checksum,modifiedTime,size)")
        val raw = executeString(Request.Builder().url("$DRIVE_API/files?q=$q&fields=$fields&pageSize=$pageSize"))
        val arr = json.parseToJsonElement(raw).jsonObject["files"] as? JsonArray ?: return emptyList()
        return arr.map { it.jsonObject.toRemoteFile() }
    }

    suspend fun searchRecentOrByName(query: String = "", pageSize: Int = 25): List<DriveSearchItem> {
        val clean = query.trim()
        val clauses = mutableListOf("trashed = false")
        if (clean.isNotBlank()) clauses.add("name contains '${escapeQuery(clean)}'")
        val q = encode(clauses.joinToString(" and "))
        val fields = encode("files(id,name,mimeType,modifiedTime,webViewLink)")
        val orderBy = encode("modifiedTime desc")
        val raw = executeString(Request.Builder().url("$DRIVE_API/files?q=$q&fields=$fields&orderBy=$orderBy&pageSize=$pageSize"))
        val arr = json.parseToJsonElement(raw).jsonObject["files"] as? JsonArray ?: return emptyList()
        return arr.map { elem -> elem.jsonObject.toDriveSearchItem() }
    }

    suspend fun getFileMetadata(fileId: String): DriveSearchItem? {
        val clean = fileId.trim()
        if (clean.isBlank()) return null
        val fields = encode("id,name,mimeType,modifiedTime,webViewLink")
        val raw = executeString(Request.Builder().url("$DRIVE_API/files/${encode(clean)}?fields=$fields"))
        return json.parseToJsonElement(raw).jsonObject.toDriveSearchItem()
    }

    private fun JsonObject.toDriveSearchItem(): DriveSearchItem {
        val id = this["id"]?.jsonPrimitive?.content.orEmpty()
        val mime = this["mimeType"]?.jsonPrimitive?.content.orEmpty()
        val isFolder = mime == FOLDER_MIME
        val link = this["webViewLink"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
            ?: if (isFolder) "https://drive.google.com/drive/folders/$id"
            else "https://drive.google.com/file/d/$id/view?usp=drivesdk"
        return DriveSearchItem(
            id = id,
            name = this["name"]?.jsonPrimitive?.content.orEmpty(),
            mimeType = mime,
            modifiedTime = this["modifiedTime"]?.jsonPrimitive?.content.orEmpty(),
            webViewLink = link,
            isFolder = isFolder
        )
    }

    private fun JsonObject.toRemoteFile(): RemoteDriveFile = RemoteDriveFile(
        id = this["id"]?.jsonPrimitive?.content.orEmpty(),
        name = this["name"]?.jsonPrimitive?.content.orEmpty(),
        mimeType = this["mimeType"]?.jsonPrimitive?.content.orEmpty(),
        md5Checksum = this["md5Checksum"]?.jsonPrimitive?.content,
        modifiedTime = this["modifiedTime"]?.jsonPrimitive?.content.orEmpty(),
        size = this["size"]?.jsonPrimitive?.longOrNull ?: 0L
    )
}
