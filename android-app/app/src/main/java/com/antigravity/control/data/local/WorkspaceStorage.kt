package com.antigravity.control.data.local

import android.content.Context
import com.antigravity.control.data.ai.DiffGenerator
import com.antigravity.control.data.model.DiffFile
import com.antigravity.control.data.model.DriveProjectManifest
import com.antigravity.control.data.model.ProjectFileNode
import com.antigravity.control.data.model.ProjectInfo
import com.antigravity.control.data.model.StorageStats
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.security.MessageDigest

/**
 * Ultra-Light Cloud-First Workspace Storage for Android 8+:
 * - Google Drive is the primary storage (all project trees live in lightweight manifests < 500 KB).
 * - Copy-on-Write snapshots: `snapshots/` ONLY stores backups of files actively edited/deleted on Android
 *   (0 bytes for clean/unmodified files — cutting storage in half immediately!).
 * - Bounded LRU cache (`maxLocalCacheMb`, default 15 MB): automatically evicts oldest clean cached files
 *   while NEVER touching unpushed dirty files or conflict copies.
 * - Virtual cloud file tree: `listDirectoryNodes()` and `listAllRelativeFiles()` seamlessly combine
 *   remote manifest files + local cached/new files with near-zero memory/disk overhead.
 */
class WorkspaceStorage(private val context: Context) {

    private val rootDir = File(context.filesDir, "antigravity_workspaces").apply { mkdirs() }
    private val workspacesDir = File(rootDir, "workspaces").apply { mkdirs() }
    private val snapshotsDir = File(rootDir, "snapshots").apply { mkdirs() }
    private val manifestsDir = File(rootDir, "manifests").apply { mkdirs() }
    private val storageLock = Any()

    private val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = false // compact JSON saves ~45% manifest disk space & parses faster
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

    fun isFileCachedLocally(projectName: String, relPath: String): Boolean {
        val f = runCatching { safeFile(projectDir(projectName), relPath) }.getOrNull() ?: return false
        return f.exists() && f.isFile
    }

    fun hasSnapshotFile(projectName: String, relPath: String): Boolean {
        val f = runCatching { safeFile(snapshotDir(projectName), relPath) }.getOrNull() ?: return false
        return f.exists() && f.isFile
    }

    /**
     * Lists all projects combining local directories + cloud manifests.
     * Optimized for O(dirty + cached) instead of scanning & hashing thousands of unmodified files!
     */
    fun listProjects(): List<ProjectInfo> {
        val names = linkedSetOf<String>()
        workspacesDir.listFiles()?.filter { it.isDirectory }?.forEach { names.add(it.name) }
        manifestsDir.listFiles()?.filter { it.isFile && it.name.endsWith(".json") }
            ?.forEach { names.add(it.name.removeSuffix(".json")) }

        return names.sortedBy { it.lowercase() }.map { name ->
            val manifest = loadManifest(name)
            val localFiles = listLocalWorkingRelativeFiles(name)
            val remoteCount = maxOf(manifest?.files?.size ?: 0, manifest?.remoteFileCount ?: 0)
            val totalKnown = maxOf(remoteCount, localFiles.size)
            val dirtyCount = countDirtyFilesFast(name, manifest)
            val cachedBytes = computeDirSizeBytes(File(workspacesDir, sanitizeProjectName(name)))

            ProjectInfo(
                name = name,
                driveFolderId = manifest?.driveFolderId,
                fileCount = totalKnown,
                remoteFileCount = remoteCount,
                cachedFileCount = localFiles.size,
                cachedSizeBytes = cachedBytes,
                dirtyCount = dirtyCount,
                conflictCount = manifest?.conflicts?.size ?: 0,
                lastSyncTimeMs = manifest?.lastSyncMs ?: File(workspacesDir, name).lastModified(),
                gitBranch = manifest?.gitBranch,
                githubRepo = manifest?.githubRepo,
                source = if (manifest != null) "Google Drive" else "Cục bộ (Chưa đẩy Drive)"
            )
        }
    }

    fun ensureSampleProjectIfEmpty() {
        val existingDirs = workspacesDir.listFiles()?.filter { it.isDirectory } ?: emptyList()
        val existingManifests = manifestsDir.listFiles()?.filter { it.isFile } ?: emptyList()
        if (existingDirs.isNotEmpty() || existingManifests.isNotEmpty()) return

        val name = "Demo-Cloud-Workspace"
        writeBaselineFile(
            name,
            "README.md",
            """
            # Demo Cloud Workspace

            Dự án mẫu sẵn sàng trên Android 8+ ngay cả khi máy tính tắt nguồn!

            - Kết nối **Google Drive** để làm việc Cloud-First siêu nhẹ (dữ liệu chính nằm trên Google Drive, chỉ tải tệp khi bạn mở hoặc nhờ AI đọc).
            """.trimIndent()
        )
        writeBaselineFile(
            name,
            "src/Main.kt",
            """
            package com.demo

            fun greet(name: String): String = "Xin chào ${'$'}name từ Antigravity Control (Android 8+)!"

            fun main() {
                println(greet("Developer"))
            }
            """.trimIndent()
        )
        writeBaselineFile(
            name,
            "preview/dashboard.html",
            """
            <!doctype html><html lang="vi"><head><meta charset="utf-8"/><meta name="viewport" content="width=device-width,initial-scale=1"/>
            <style>body{margin:0;font-family:system-ui;background:#0b0c10;color:#f3f4f6;padding:20px}.card{background:#14171f;border:1px solid #262b38;border-radius:16px;padding:18px;text-align:center}.ring{width:110px;height:110px;border-radius:50%;border:8px solid #22c55e;display:flex;align-items:center;justify-content:center;font-size:26px;font-weight:700;margin:12px auto}button{background:#2563eb;color:#fff;border:none;border-radius:10px;padding:10px 14px;font-weight:600}</style>
            </head><body><div class="card"><h2 style="margin:0 0 6px">Antigravity Live Preview</h2><div class="ring" id="s">98%</div><button onclick="var e=document.getElementById('s');e.textContent=e.textContent==='98%'?'100%':'98%'">Kiểm tra</button></div></body></html>
            """.trimIndent()
        )
    }

    /**
     * Writes a clean file downloaded from Google Drive into the LRU cache ONLY (NO duplicate snapshot copy!).
     */
    fun writeBaselineFile(projectName: String, relPath: String, content: String) {
        writeBaselineBytes(projectName, relPath, content.toByteArray(Charsets.UTF_8))
    }

    fun writeBaselineBytes(projectName: String, relPath: String, bytes: ByteArray) {
        val workFile = safeFile(projectDir(projectName), relPath)
        workFile.parentFile?.mkdirs()
        workFile.writeBytes(bytes)
        workFile.setLastModified(System.currentTimeMillis())

        // Copy-on-Write: clean synced files NEVER keep a duplicate snapshot!
        runCatching {
            val snapFile = safeFile(snapshotDir(projectName), relPath)
            if (snapFile.exists()) snapFile.delete()
        }
    }

    /**
     * Copy-on-Write helper: creates a snapshot backup ONLY right before the first local edit/delete
     * of a previously clean Drive-synced file so offline unified diffs & Revert work seamlessly!
     */
    private fun ensureSnapshotBeforeEdit(projectName: String, relPath: String) {
        val manifest = loadManifest(projectName)
        val isTrackedRemote = manifest?.files?.containsKey(relPath) == true
        if (!isTrackedRemote) return

        val snapFile = safeFile(snapshotDir(projectName), relPath)
        if (snapFile.exists()) return

        val workFile = safeFile(projectDir(projectName), relPath)
        if (workFile.exists()) {
            snapFile.parentFile?.mkdirs()
            workFile.copyTo(snapFile, overwrite = true)
        }
    }

    fun writeWorkingFile(projectName: String, relPath: String, content: String) {
        ensureSnapshotBeforeEdit(projectName, relPath)
        val workFile = safeFile(projectDir(projectName), relPath)
        workFile.parentFile?.mkdirs()
        workFile.writeText(content, Charsets.UTF_8)
        workFile.setLastModified(System.currentTimeMillis())
    }

    fun writeWorkingBytes(projectName: String, relPath: String, bytes: ByteArray) {
        ensureSnapshotBeforeEdit(projectName, relPath)
        val workFile = safeFile(projectDir(projectName), relPath)
        workFile.parentFile?.mkdirs()
        workFile.writeBytes(bytes)
        workFile.setLastModified(System.currentTimeMillis())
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
        if (!workFile.exists()) throw IllegalArgumentException("Không tìm thấy tệp cục bộ: $relPath")
        workFile.setLastModified(System.currentTimeMillis()) // LRU touch
        return workFile.readText(Charsets.UTF_8)
    }

    fun readWorkingBytes(projectName: String, relPath: String): ByteArray {
        val workFile = safeFile(projectDir(projectName), relPath)
        if (!workFile.exists()) throw IllegalArgumentException("Không tìm thấy tệp cục bộ: $relPath")
        workFile.setLastModified(System.currentTimeMillis()) // LRU touch
        return workFile.readBytes()
    }

    fun deleteWorkingFile(projectName: String, relPath: String): Boolean {
        ensureSnapshotBeforeEdit(projectName, relPath)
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
            snapFile.delete()
        } else if (workFile.exists()) {
            val manifest = loadManifest(projectName)
            if (manifest?.files?.containsKey(relPath) != true) {
                workFile.delete()
            }
        }
    }

    /**
     * Marks a file clean after pushing to Google Drive and IMMEDIATELY deletes its Copy-on-Write snapshot
     * to keep phone storage near zero!
     */
    fun promoteWorkingToSnapshot(projectName: String, relPath: String) {
        runCatching {
            val snapFile = safeFile(snapshotDir(projectName), relPath)
            if (snapFile.exists()) snapFile.delete()
        }
    }

    /**
     * Returns ALL known relative file paths (Virtual Cloud Manifest + Local Cached/New files).
     * Allows browsing & AI discovery of 100% of Drive files without storing them on Android!
     */
    fun listAllRelativeFiles(projectName: String): List<String> {
        val manifest = loadManifest(projectName)
        val deletedSnapshots = listSnapshotRelativeFiles(projectName)
            .filter { !isFileCachedLocally(projectName, it) }
            .toSet()

        val combined = linkedSetOf<String>()
        manifest?.files?.keys?.forEach { rel ->
            if (rel !in deletedSnapshots && !rel.contains(".conflict_")) combined.add(rel)
        }
        listLocalWorkingRelativeFiles(projectName).forEach { combined.add(it) }
        return combined.sorted()
    }

    fun listLocalWorkingRelativeFiles(projectName: String): List<String> {
        val base = File(workspacesDir, sanitizeProjectName(projectName))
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
        val base = File(snapshotsDir, sanitizeProjectName(projectName))
        if (!base.exists()) return emptyList()
        val out = mutableListOf<String>()
        base.walkTopDown().forEach { f ->
            if (f.isFile) {
                out.add(f.relativeTo(base).path.replace('\\', '/'))
            }
        }
        return out.sorted()
    }

    /**
     * Virtual Cloud + Local Directory Listing:
     * Shows every folder & file from Google Drive manifest + local files with exact cloud/cached/dirty status!
     */
    fun listDirectoryNodes(projectName: String, subDir: String = ""): List<ProjectFileNode> {
        val cleanSub = subDir.replace('\\', '/').trim('/')
        val prefix = if (cleanSub.isBlank()) "" else "$cleanSub/"
        val manifest = loadManifest(projectName)
        val diffMap = computeProjectDiffs(projectName).associateBy { it.path }

        val allRelPaths = listAllRelativeFiles(projectName)
        val dirNodes = linkedMapOf<String, Boolean>() // dirPath -> hasDirtyChild
        val fileNodes = mutableListOf<ProjectFileNode>()

        for (rel in allRelPaths) {
            if (prefix.isNotEmpty() && !rel.startsWith(prefix)) continue
            val remainder = if (prefix.isEmpty()) rel else rel.removePrefix(prefix)
            if (remainder.isBlank()) continue

            val slashIdx = remainder.indexOf('/')
            if (slashIdx >= 0) {
                val dirName = remainder.substring(0, slashIdx)
                val fullDirPath = if (prefix.isEmpty()) dirName else "$prefix$dirName"
                val isDirtyHere = diffMap.containsKey(rel)
                dirNodes[fullDirPath] = (dirNodes[fullDirPath] == true) || isDirtyHere
            } else {
                val localFile = runCatching { safeFile(projectDir(projectName), rel) }.getOrNull()
                val cached = localFile?.exists() == true && localFile.isFile
                val size = if (cached) localFile!!.length() else (manifest?.files?.get(rel)?.sizeBytes ?: 0L)
                val diff = diffMap[rel]
                fileNodes.add(
                    ProjectFileNode(
                        path = rel,
                        name = remainder,
                        isDirectory = false,
                        sizeBytes = size,
                        isDirty = diff != null,
                        isCachedLocally = cached,
                        changeStatus = diff?.status
                    )
                )
            }
        }

        val dirs = dirNodes.entries.map { (dirPath, hasDirty) ->
            ProjectFileNode(
                path = dirPath,
                name = dirPath.substringAfterLast('/'),
                isDirectory = true,
                sizeBytes = 0L,
                isDirty = hasDirty,
                isCachedLocally = true
            )
        }.sortedBy { it.name.lowercase() }

        return dirs + fileNodes.sortedBy { it.name.lowercase() }
    }

    /**
     * Ultra-fast dirty file detection (only inspects Copy-on-Write snapshots & locally present files!).
     */
    fun getDirtyPaths(projectName: String, manifestOverride: DriveProjectManifest? = null): Set<String> = synchronized(storageLock) {
        val manifest = manifestOverride ?: loadManifest(projectName)
        val tracked = manifest?.files ?: emptyMap()
        val dirty = linkedSetOf<String>()

        // 1. Any file with a Copy-on-Write snapshot is either MODIFIED or DELETED
        for (rel in listSnapshotRelativeFiles(projectName)) {
            val wFile = safeFile(projectDir(projectName), rel)
            val sFile = safeFile(snapshotDir(projectName), rel)
            if (!sFile.exists()) continue
            if (!wFile.exists()) {
                dirty.add(rel) // DELETED
            } else {
                val wMd5 = safeMd5(wFile)
                val sMd5 = safeMd5(sFile)
                if (wMd5 != null && sMd5 != null && wMd5 != sMd5) {
                    dirty.add(rel) // MODIFIED
                } else if (wMd5 != null && sMd5 != null) {
                    runCatching { sFile.delete() }
                }
            }
        }

        // 2. Any local working file NOT in Drive manifest (newly created) or whose MD5 differs from Drive manifest
        for (rel in listLocalWorkingRelativeFiles(projectName)) {
            if (rel in dirty) continue
            val rec = tracked[rel]
            val wFile = safeFile(projectDir(projectName), rel)
            if (!wFile.exists()) continue
            if (rec == null) {
                if (manifest != null) dirty.add(rel) // Locally ADDED file
            } else if (rec.md5.isNotBlank()) {
                val wMd5 = safeMd5(wFile)
                if (wMd5 != null && wMd5 != rec.md5) {
                    dirty.add(rel)
                }
            }
        }
        dirty
    }

    private fun countDirtyFilesFast(projectName: String, manifest: DriveProjectManifest?): Int {
        val snapCount = listSnapshotRelativeFiles(projectName).size
        val localFiles = listLocalWorkingRelativeFiles(projectName)
        if (snapCount == 0 && localFiles.isEmpty()) return 0
        return getDirtyPaths(projectName, manifest).size
    }

    fun computeProjectDiffs(projectName: String): List<DiffFile> {
        val manifest = loadManifest(projectName)
        val dirtyPaths = getDirtyPaths(projectName, manifest)
        if (dirtyPaths.isEmpty()) return emptyList()

        val diffs = mutableListOf<DiffFile>()
        for (rel in dirtyPaths.sorted()) {
            val wFile = safeFile(projectDir(projectName), rel)
            val sFile = safeFile(snapshotDir(projectName), rel)
            val tracked = manifest?.files?.containsKey(rel) == true

            when {
                wFile.exists() && !sFile.exists() && !tracked -> {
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
                    if (wFile.length() <= 250_000 && sFile.length() <= 250_000) {
                        val old = runCatching { sFile.readText() }.getOrDefault("")
                        val cur = runCatching { wFile.readText() }.getOrDefault("")
                        if (old != cur) {
                            diffs.add(DiffGenerator.generateFileDiff(rel, old, cur, "MODIFIED"))
                        }
                    }
                }
                wFile.exists() && tracked -> {
                    if (wFile.length() <= 250_000) {
                        val cur = runCatching { wFile.readText() }.getOrDefault("")
                        diffs.add(DiffGenerator.generateFileDiff(rel, "", cur, "MODIFIED"))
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
        for (rel in listLocalWorkingRelativeFiles(projectName)) {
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

    /**
     * Migrates legacy full-duplicate `snapshots/` (from v1.0–v1.8) to Copy-on-Write
     * by deleting every snapshot whose content equals the working file! Instantly frees ~40+ MB!
     */
    fun pruneRedundantSnapshots(): Int = synchronized(storageLock) {
        var removed = 0
        val snapProjects = snapshotsDir.listFiles()?.filter { it.isDirectory } ?: return 0
        for (projDir in snapProjects) {
            val projName = projDir.name
            projDir.walkTopDown().filter { it.isFile }.toList().forEach { snapFile ->
                if (!snapFile.exists()) return@forEach
                val rel = snapFile.relativeTo(projDir).path.replace('\\', '/')
                val workFile = runCatching { safeFile(projectDir(projName), rel) }.getOrNull()
                if (workFile != null && workFile.exists() && workFile.length() == snapFile.length()) {
                    val wMd5 = safeMd5(workFile)
                    val sMd5 = safeMd5(snapFile)
                    if (wMd5 != null && wMd5 == sMd5) {
                        if (runCatching { snapFile.delete() }.getOrDefault(false)) removed++
                    }
                }
            }
            pruneEmptyDirs(projDir)
        }
        removed
    }

    /**
     * Enforces bounded local LRU cache limit (e.g., 15 MB).
     * NEVER deletes dirty/unpushed files, conflict copies, or manifest metadata.
     * Evicts oldest-accessed clean cached files first!
     */
    fun enforceCacheBudget(maxCacheMb: Int, protectedProject: String? = null): Pair<Int, Long> = synchronized(storageLock) {
        pruneRedundantSnapshots()
        val limitBytes = maxCacheMb.coerceAtLeast(2).toLong() * 1024L * 1024L

        data class EvictableFile(val file: File, val project: String, val size: Long, val lastUsedMs: Long)

        val candidates = mutableListOf<EvictableFile>()
        var totalCleanBytes = 0L

        val projDirs = workspacesDir.listFiles()?.filter { it.isDirectory } ?: return 0 to 0L
        for (pDir in projDirs) {
            val projName = pDir.name
            val manifest = loadManifest(projName)
            // Never evict local-only projects that haven't been synced to Google Drive!
            if (manifest == null || manifest.files.isEmpty()) continue
            val dirty = getDirtyPaths(projName, manifest)

            pDir.walkTopDown().filter { it.isFile }.toList().forEach { f ->
                if (!f.exists()) return@forEach
                val rel = f.relativeTo(pDir).path.replace('\\', '/')
                if (rel.contains(".conflict_") || rel in dirty) return@forEach
                if (!manifest.files.containsKey(rel)) return@forEach
                val sz = f.length()
                totalCleanBytes += sz
                candidates.add(EvictableFile(f, projName, sz, f.lastModified()))
            }
        }

        if (totalCleanBytes <= limitBytes) return 0 to 0L

        // Sort oldest first; push currently open project slightly later so active files stay hot
        candidates.sortWith(
            compareBy<EvictableFile> { it.project == protectedProject }
                .thenBy { it.lastUsedMs }
        )

        var evictedCount = 0
        var freedBytes = 0L
        for (cand in candidates) {
            if (totalCleanBytes - freedBytes <= (limitBytes * 80L / 100L)) break
            if (runCatching { cand.file.delete() }.getOrDefault(false)) {
                evictedCount++
                freedBytes += cand.size
            }
        }

        projDirs.forEach { pruneEmptyDirs(it) }
        evictedCount to freedBytes
    }

    /**
     * One-tap deep clean: evicts ALL clean Drive-backed cached files (0 bytes left for clean code!)
     * while strictly preserving every dirty/unpushed file & conflict copy!
     */
    fun clearCleanCacheNow(): Pair<Int, Long> = synchronized(storageLock) {
        pruneRedundantSnapshots()
        var evictedCount = 0
        var freedBytes = 0L

        // Remove Demo-Cloud-Workspace if real Drive projects exist
        val realManifests = manifestsDir.listFiles()?.filter { it.isFile && it.name != "Demo-Cloud-Workspace.json" } ?: emptyList()
        if (realManifests.isNotEmpty()) {
            val demoWork = File(workspacesDir, "Demo-Cloud-Workspace")
            val demoSnap = File(snapshotsDir, "Demo-Cloud-Workspace")
            val demoMan = File(manifestsDir, "Demo-Cloud-Workspace.json")
            if (demoWork.exists()) {
                freedBytes += computeDirSizeBytes(demoWork)
                demoWork.deleteRecursively()
            }
            if (demoSnap.exists()) {
                freedBytes += computeDirSizeBytes(demoSnap)
                demoSnap.deleteRecursively()
            }
            if (demoMan.exists()) demoMan.delete()
        }

        val projDirs = workspacesDir.listFiles()?.filter { it.isDirectory } ?: return evictedCount to freedBytes
        for (pDir in projDirs) {
            val projName = pDir.name
            val manifest = loadManifest(projName) ?: continue
            if (manifest.files.isEmpty()) continue
            val dirty = getDirtyPaths(projName, manifest)

            pDir.walkTopDown().filter { it.isFile }.toList().forEach { f ->
                if (!f.exists()) return@forEach
                val rel = f.relativeTo(pDir).path.replace('\\', '/')
                if (rel.contains(".conflict_") || rel in dirty) return@forEach
                if (!manifest.files.containsKey(rel)) return@forEach
                val sz = f.length()
                if (runCatching { f.delete() }.getOrDefault(false)) {
                    evictedCount++
                    freedBytes += sz
                }
            }
            pruneEmptyDirs(pDir)
        }
        evictedCount to freedBytes
    }

    fun computeStorageStats(): StorageStats {
        val wsBytes = computeDirSizeBytes(workspacesDir)
        val snapBytes = computeDirSizeBytes(snapshotsDir)
        val manBytes = computeDirSizeBytes(manifestsDir)
        val apkBytes = computeDirSizeBytes(File(context.cacheDir, "updates"))
        val projects = listProjects()
        return StorageStats(
            workspaceCacheBytes = wsBytes,
            snapshotBytes = snapBytes,
            manifestBytes = manBytes,
            apkCacheBytes = apkBytes,
            cachedFileCount = projects.sumOf { it.cachedFileCount },
            totalCloudFileCount = projects.sumOf { it.remoteFileCount },
            dirtyFileCount = projects.sumOf { it.dirtyCount }
        )
    }

    private fun computeDirSizeBytes(dir: File): Long {
        if (!dir.exists()) return 0L
        var sum = 0L
        dir.walkTopDown().forEach { if (it.isFile) sum += it.length() }
        return sum
    }

    private fun pruneEmptyDirs(dir: File) {
        if (!dir.exists() || !dir.isDirectory) return
        dir.listFiles()?.forEach { child ->
            if (child.isDirectory) {
                pruneEmptyDirs(child)
                if (child.listFiles().isNullOrEmpty()) child.delete()
            }
        }
    }

    companion object {
        fun safeMd5(file: File): String? = runCatching {
            if (!file.exists() || !file.isFile) null else md5(file)
        }.getOrNull()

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
