package com.antigravity.control.data.local

import android.content.Context
import com.antigravity.control.data.ai.DiffGenerator
import com.antigravity.control.data.model.DiffFile
import com.antigravity.control.data.model.DriveProjectManifest
import com.antigravity.control.data.model.ProjectFileNode
import com.antigravity.control.data.model.ProjectInfo
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.security.MessageDigest

/**
 * Local offline-capable workspace storage on Android 8+:
 * - workspaces/<project>/ : live editable files
 * - snapshots/<project>/  : last-synced baseline from Google Drive (powers offline Review Changes diffs!)
 * - manifests/<project>.json : Drive fileId & MD5 state for fast incremental 2-way sync
 */
class WorkspaceStorage(context: Context) {

    private val rootDir = File(context.filesDir, "antigravity_workspaces").apply { mkdirs() }
    private val workspacesDir = File(rootDir, "workspaces").apply { mkdirs() }
    private val snapshotsDir = File(rootDir, "snapshots").apply { mkdirs() }
    private val manifestsDir = File(rootDir, "manifests").apply { mkdirs() }

    private val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = true
        encodeDefaults = true
    }

    fun projectDir(projectName: String): File =
        File(workspacesDir, sanitizeProjectName(projectName)).apply { mkdirs() }

    fun snapshotDir(projectName: String): File =
        File(snapshotsDir, sanitizeProjectName(projectName)).apply { mkdirs() }

    private fun manifestFile(projectName: String): File =
        File(manifestsDir, "${sanitizeProjectName(projectName)}.json")

    fun sanitizeProjectName(name: String): String =
        name.trim().replace(Regex("[\\\\/:*?\"<>|]"), "_").ifBlank { "Untitled" }

    private fun safeFile(baseDir: File, relPath: String): File {
        val clean = relPath.replace('\\', '/').trimStart('/')
        val target = File(baseDir, clean).canonicalFile
        val canonicalBase = baseDir.canonicalFile
        require(target.path == canonicalBase.path || target.path.startsWith(canonicalBase.path + File.separator)) {
            "Đường dẫn file không hợp lệ: $relPath"
        }
        return target
    }

    fun loadManifest(projectName: String): DriveProjectManifest? {
        val f = manifestFile(projectName)
        if (!f.exists()) return null
        return runCatching { json.decodeFromString<DriveProjectManifest>(f.readText()) }.getOrNull()
    }

    fun saveManifest(manifest: DriveProjectManifest) {
        manifestFile(manifest.projectName).writeText(json.encodeToString(manifest))
    }

    fun listProjects(): List<ProjectInfo> {
        val dirs = workspacesDir.listFiles()?.filter { it.isDirectory } ?: emptyList()
        return dirs.sortedBy { it.name.lowercase() }.map { dir ->
            val manifest = loadManifest(dir.name)
            val allFiles = listAllRelativeFiles(dir.name)
            val diffs = computeProjectDiffs(dir.name)
            ProjectInfo(
                name = dir.name,
                driveFolderId = manifest?.driveFolderId,
                fileCount = allFiles.size,
                remoteFileCount = manifest?.remoteFileCount ?: 0,
                dirtyCount = diffs.size,
                conflictCount = manifest?.conflicts?.size ?: 0,
                lastSyncTimeMs = manifest?.lastSyncMs ?: dir.lastModified(),
                gitBranch = manifest?.gitBranch,
                githubRepo = manifest?.githubRepo,
                source = if (manifest != null) "Google Drive" else "Cục bộ (Chưa đẩy Drive)"
            )
        }
    }

    fun ensureSampleProjectIfEmpty() {
        val existing = workspacesDir.listFiles()?.filter { it.isDirectory } ?: emptyList()
        if (existing.isNotEmpty()) return

        val name = "Demo-Cloud-Workspace"
        writeBaselineFile(
            name,
            "README.md",
            """
            # Demo Cloud Workspace

            Dự án mẫu sẵn sàng trên Android 8+ ngay cả khi máy tính tắt nguồn!

            - Kết nối **Google Drive** trong **Cài đặt** để đồng bộ tự động 2 chiều với PC Windows Sync Agent.
            - Hoặc chỉnh sửa file trực tiếp trong tab **Tệp**, nhờ **AI Agent** viết/sửa code, rồi kiểm tra **Review Changes** và đẩy lên Drive.
            """.trimIndent()
        )
        writeBaselineFile(
            name,
            "src/Main.kt",
            """
            package com.demo

            fun greet(name: String): String {
                return "Xin chào ${'$'}name từ Antigravity Control (Android 8+)!"
            }

            fun main() {
                println(greet("Developer"))
            }
            """.trimIndent()
        )
        writeBaselineFile(
            name,
            "preview/dashboard.html",
            """
            <!doctype html>
            <html lang="vi">
            <head>
              <meta charset="utf-8" />
              <meta name="viewport" content="width=device-width,initial-scale=1" />
              <style>
                body { margin:0; font-family:system-ui; background:#0b0c10; color:#f3f4f6; padding:20px; }
                .card { background:#14171f; border:1px solid #262b38; border-radius:16px; padding:18px; margin-bottom:14px; }
                .ring { width:110px; height:110px; border-radius:50%; border:8px solid #22c55e; display:flex; align-items:center; justify-content:center; font-size:26px; font-weight:700; margin:12px auto; }
                button { background:#2563eb; color:#fff; border:none; border-radius:10px; padding:10px 14px; font-weight:600; }
              </style>
            </head>
            <body>
              <div class="card">
                <h2 style="margin:0 0 6px">Antigravity Live Preview</h2>
                <p style="color:#9ca3af;margin:0">Xem trước HTML/SVG tương tác ngay trên Android 8+.</p>
                <div class="ring" id="score">98%</div>
                <div style="text-align:center">
                  <button onclick="bump()">Kiểm tra sức khỏe</button>
                </div>
              </div>
              <script>
                let s = 98;
                function bump() {
                  s = s >= 100 ? 94 : s + 1;
                  document.getElementById('score').textContent = s + '%';
                }
              </script>
            </body>
            </html>
            """.trimIndent()
        )
    }

    fun writeBaselineFile(projectName: String, relPath: String, content: String) {
        writeBaselineBytes(projectName, relPath, content.toByteArray(Charsets.UTF_8))
    }

    fun writeBaselineBytes(projectName: String, relPath: String, bytes: ByteArray) {
        val workFile = safeFile(projectDir(projectName), relPath)
        workFile.parentFile?.mkdirs()
        workFile.writeBytes(bytes)

        val snapFile = safeFile(snapshotDir(projectName), relPath)
        snapFile.parentFile?.mkdirs()
        snapFile.writeBytes(bytes)
    }

    fun writeWorkingFile(projectName: String, relPath: String, content: String) {
        val workFile = safeFile(projectDir(projectName), relPath)
        workFile.parentFile?.mkdirs()
        workFile.writeText(content, Charsets.UTF_8)
    }

    fun writeWorkingBytes(projectName: String, relPath: String, bytes: ByteArray) {
        val workFile = safeFile(projectDir(projectName), relPath)
        workFile.parentFile?.mkdirs()
        workFile.writeBytes(bytes)
    }

    fun writeConflictCopyBytes(projectName: String, relPath: String, bytes: ByteArray): String {
        val stamp = System.currentTimeMillis()
        val dotIdx = relPath.lastIndexOf('.')
        val slashIdx = relPath.lastIndexOf('/')
        val conflictRel = if (dotIdx > slashIdx && dotIdx > 0) {
            "${relPath.substring(0, dotIdx)}.conflict_$stamp${relPath.substring(dotIdx)}"
        } else {
            "$relPath.conflict_$stamp"
        }
        val f = safeFile(projectDir(projectName), conflictRel)
        f.parentFile?.mkdirs()
        f.writeBytes(bytes)
        return conflictRel
    }

    fun readWorkingFile(projectName: String, relPath: String): String {
        val workFile = safeFile(projectDir(projectName), relPath)
        if (!workFile.exists()) throw IllegalArgumentException("Không tìm thấy tệp: $relPath")
        return workFile.readText(Charsets.UTF_8)
    }

    fun readWorkingBytes(projectName: String, relPath: String): ByteArray {
        val workFile = safeFile(projectDir(projectName), relPath)
        if (!workFile.exists()) throw IllegalArgumentException("Không tìm thấy tệp: $relPath")
        return workFile.readBytes()
    }

    fun deleteWorkingFile(projectName: String, relPath: String): Boolean {
        val workFile = safeFile(projectDir(projectName), relPath)
        return if (workFile.exists()) workFile.delete() else false
    }

    fun deleteBaselineAndWorkingFile(projectName: String, relPath: String) {
        runCatching { safeFile(projectDir(projectName), relPath).delete() }
        runCatching { safeFile(snapshotDir(projectName), relPath).delete() }
    }

    fun revertFile(projectName: String, relPath: String) {
        val workFile = safeFile(projectDir(projectName), relPath)
        val snapFile = safeFile(snapshotDir(projectName), relPath)
        if (snapFile.exists()) {
            workFile.parentFile?.mkdirs()
            snapFile.copyTo(workFile, overwrite = true)
        } else if (workFile.exists()) {
            workFile.delete()
        }
    }

    fun promoteWorkingToSnapshot(projectName: String, relPath: String) {
        val workFile = safeFile(projectDir(projectName), relPath)
        val snapFile = safeFile(snapshotDir(projectName), relPath)
        if (workFile.exists()) {
            snapFile.parentFile?.mkdirs()
            workFile.copyTo(snapFile, overwrite = true)
        } else if (snapFile.exists()) {
            snapFile.delete()
        }
    }

    fun listAllRelativeFiles(projectName: String): List<String> {
        val base = projectDir(projectName)
        if (!base.exists()) return emptyList()
        val out = mutableListOf<String>()
        base.walkTopDown().forEach { f ->
            if (f.isFile) {
                val rel = f.relativeTo(base).path.replace('\\', '/')
                if (!rel.contains(".conflict_")) {
                    out.add(rel)
                }
            }
        }
        return out.sorted()
    }

    fun listSnapshotRelativeFiles(projectName: String): List<String> {
        val base = snapshotDir(projectName)
        if (!base.exists()) return emptyList()
        val out = mutableListOf<String>()
        base.walkTopDown().forEach { f ->
            if (f.isFile) {
                out.add(f.relativeTo(base).path.replace('\\', '/'))
            }
        }
        return out.sorted()
    }

    fun listDirectoryNodes(projectName: String, subDir: String = ""): List<ProjectFileNode> {
        val base = projectDir(projectName)
        val target = if (subDir.isBlank()) base else safeFile(base, subDir)
        if (!target.exists() || !target.isDirectory) return emptyList()

        val diffMap = computeProjectDiffs(projectName).associateBy { it.path }

        return (target.listFiles() ?: emptyArray())
            .sortedWith(compareBy<File> { !it.isDirectory }.thenBy { it.name.lowercase() })
            .map { file ->
                val rel = file.relativeTo(base).path.replace('\\', '/')
                val diff = diffMap[rel]
                val hasChildDirty = file.isDirectory && diffMap.keys.any { it.startsWith("$rel/") }
                ProjectFileNode(
                    path = rel,
                    name = file.name,
                    isDirectory = file.isDirectory,
                    sizeBytes = if (file.isFile) file.length() else 0L,
                    isDirty = diff != null || hasChildDirty,
                    changeStatus = diff?.status
                )
            }
    }

    fun computeProjectDiffs(projectName: String): List<DiffFile> {
        val workFiles = listAllRelativeFiles(projectName).toSet()
        val snapFiles = listSnapshotRelativeFiles(projectName).toSet()
        val allPaths = (workFiles + snapFiles).sorted()
        val diffs = mutableListOf<DiffFile>()

        for (rel in allPaths) {
            val wFile = safeFile(projectDir(projectName), rel)
            val sFile = safeFile(snapshotDir(projectName), rel)

            when {
                wFile.exists() && !sFile.exists() -> {
                    if (wFile.length() <= 250_000) {
                        val content = runCatching { wFile.readText() }.getOrDefault("")
                        diffs.add(DiffGenerator.generateFileDiff(rel, "", content, "ADDED"))
                    }
                }
                !wFile.exists() && sFile.exists() -> {
                    if (sFile.length() <= 250_000) {
                        val old = runCatching { sFile.readText() }.getOrDefault("")
                        diffs.add(DiffGenerator.generateFileDiff(rel, old, "", "DELETED"))
                    }
                }
                wFile.exists() && sFile.exists() -> {
                    if (md5(wFile) != md5(sFile) && wFile.length() <= 250_000 && sFile.length() <= 250_000) {
                        val old = runCatching { sFile.readText() }.getOrDefault("")
                        val cur = runCatching { wFile.readText() }.getOrDefault("")
                        diffs.add(DiffGenerator.generateFileDiff(rel, old, cur, "MODIFIED"))
                    }
                }
            }
        }
        return diffs
    }

    fun searchCode(projectName: String, query: String, maxMatches: Int = 40): List<String> {
        if (query.isBlank()) return emptyList()
        val lower = query.lowercase()
        val matches = mutableListOf<String>()
        for (rel in listAllRelativeFiles(projectName)) {
            val f = safeFile(projectDir(projectName), rel)
            if (f.length() > 300_000) continue
            val lines = runCatching { f.readLines() }.getOrNull() ?: continue
            lines.forEachIndexed { idx, line ->
                if (line.lowercase().contains(lower)) {
                    matches.add("$rel:${idx + 1}: ${line.trim().take(160)}")
                    if (matches.size >= maxMatches) return matches
                }
            }
        }
        return matches
    }

    fun md5OfWorkingFile(projectName: String, relPath: String): String {
        val f = safeFile(projectDir(projectName), relPath)
        return md5(f)
    }

    companion object {
        fun md5(file: File): String {
            val digest = MessageDigest.getInstance("MD5")
            file.inputStream().use { input ->
                val buf = ByteArray(8192)
                var n: Int
                while (input.read(buf).also { n = it } > 0) {
                    digest.update(buf, 0, n)
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }
    }
}
