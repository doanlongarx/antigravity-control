package com.antigravity.control.data.drive

import com.antigravity.control.data.local.PreferencesStore
import com.antigravity.control.data.local.WorkspaceStorage
import com.antigravity.control.data.model.CloudCommandResult
import com.antigravity.control.data.model.ConflictRecord
import com.antigravity.control.data.model.ConversationThread
import com.antigravity.control.data.model.DriveProjectManifest
import com.antigravity.control.data.model.DriveSyncFileRecord
import com.antigravity.control.data.model.LiveSyncedPrefs
import com.antigravity.control.data.model.PairedComputer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.time.Instant
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

data class SyncResultSummary(
    val projectsSynced: Int,
    val downloaded: Int,
    val uploaded: Int,
    val deleted: Int,
    val conflicts: Int = 0,
    val discoveredDevices: List<PairedComputer>
)

class DriveSyncManager(
    private val prefs: PreferencesStore,
    private val api: GoogleDriveApi,
    private val storage: WorkspaceStorage
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; isLenient = true }
    private val lastPulledLiveSessionMs = ConcurrentHashMap<String, Long>()

    companion object {
        private val IGNORED_SEGMENTS = setOf(
            "build", ".gradle", ".kotlin", "node_modules", ".git", ".dart_tool", "dist", "out", "target",
            ".next", "__pycache__", ".venv", "EBWebView", "BrowserMetrics", "Code Cache",
            "GPUCache", "GrShaderCache", "ShaderCache", "Service Worker", "Crashpad",
            "Session Storage", "Local Storage", "IndexedDB", "blob_storage", "Cache", "Cache_Data",
            "Extension State", "WebStorage"
        )

        fun shouldSkipRemotePath(relPath: String): Boolean {
            if (relPath.startsWith(".antigravity-sync/")) return true
            if (relPath.contains(".conflict_")) return true
            val segs = relPath.split("/")
            if (segs.any { it in IGNORED_SEGMENTS }) return true
            val name = segs.lastOrNull().orEmpty()
            return name.endsWith(".pma", true) || name == "LOCK" || name == "LOCKFILE" || name.startsWith("MANIFEST-")
        }
    }

    private suspend fun ensureRoots(): Triple<String, String, String> {
        val rootName = prefs.settings.value.driveRootFolderName.ifBlank { "AntigravityControl" }
        val rootId = api.ensureFolder("root", rootName)
        val projectsId = api.ensureFolder(rootId, "projects")
        val devicesId = api.ensureFolder(rootId, "devices")
        return Triple(rootId, projectsId, devicesId)
    }

    /**
     * Ultra-fast Registry Discovery (< 1 second, ~4 KB download):
     * Reads `AntigravityControl/registry.json` to display ALL PC projects + GitHub repos + branches
     * using practically ZERO local phone storage!
     */
    suspend fun syncRegistryFast(onProjectsUpdated: () -> Unit = {}): Int = withContext(Dispatchers.IO) {
        val (rootId, projectsRootId, _) = ensureRoots()
        var discoveredCount = 0

        val regFile = runCatching { api.findChild(rootId, "registry.json") }.getOrNull()
        if (regFile != null) {
            runCatching {
                val raw = api.downloadBytes(regFile.id).toString(Charsets.UTF_8)
                val arr = json.parseToJsonElement(raw).jsonObject["projects"]?.jsonArray ?: return@runCatching
                for (elem in arr) {
                    val obj = elem.jsonObject
                    val name = obj["name"]?.jsonPrimitive?.content ?: continue
                    val folderId = obj["driveFolderId"]?.jsonPrimitive?.content.orEmpty()
                    val remoteCount = obj["fileCount"]?.jsonPrimitive?.intOrNull ?: 0
                    val branch = obj["gitBranch"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() && it != "null" }
                    val repo = obj["githubRepo"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() && it != "null" }

                    val existing = storage.loadManifest(name)
                    storage.saveManifest(
                        DriveProjectManifest(
                            projectName = name,
                            driveFolderId = folderId.ifBlank { existing?.driveFolderId.orEmpty() },
                            lastSyncMs = existing?.lastSyncMs ?: 0L,
                            remoteFileCount = remoteCount,
                            gitBranch = branch ?: existing?.gitBranch,
                            githubRepo = repo ?: existing?.githubRepo,
                            files = existing?.files ?: emptyMap(),
                            conflicts = existing?.conflicts ?: emptyList()
                        )
                    )
                    discoveredCount++
                }
            }
        }

        if (discoveredCount == 0) {
            val remoteFolders = api.listChildren(projectsRootId)
                .filter { it.mimeType == GoogleDriveApi.FOLDER_MIME }
            for (folder in remoteFolders) {
                if (storage.loadManifest(folder.name) == null) {
                    storage.saveManifest(
                        DriveProjectManifest(
                            projectName = folder.name,
                            driveFolderId = folder.id,
                            lastSyncMs = 0L,
                            files = emptyMap()
                        )
                    )
                }
                discoveredCount++
            }
        }

        if (discoveredCount > 0) onProjectsUpdated()
        discoveredCount
    }

    /**
     * Cloud-First 2-way sync:
     * - When `cloudFirstMinimalStorage == true` (default): syncs lightweight metadata indexes for all projects
     *   and pushes any locally edited files — WITHOUT eagerly downloading gigabytes of untouched files!
     * - Enforces LRU cache budget (`maxLocalCacheMb`) automatically after sync.
     */
    suspend fun syncAll(
        onProgress: (String) -> Unit = {},
        onProjectsUpdated: () -> Unit = {}
    ): SyncResultSummary = withContext(Dispatchers.IO) {
        onProgress("Đang đọc chỉ mục registry.json từ Google Drive…")
        syncRegistryFast(onProjectsUpdated)

        val (_, projectsRootId, devicesRootId) = ensureRoots()
        val remoteFolders = api.listChildren(projectsRootId)
            .filter { it.mimeType == GoogleDriveApi.FOLDER_MIME }
            .associateBy { it.name }

        val localProjectNames = storage.listProjects()
            .map { it.name }
            .filterNot { it == "Demo-Cloud-Workspace" && remoteFolders.isNotEmpty() }
            .toSet()

        val allProjectNames = (remoteFolders.keys + localProjectNames).sorted()
        val minimalMode = prefs.settings.value.cloudFirstMinimalStorage

        for ((name, folder) in remoteFolders) {
            val old = storage.loadManifest(name)
            if (old == null || old.driveFolderId.isBlank()) {
                storage.saveManifest(
                    (old ?: DriveProjectManifest(name, folder.id, 0L)).copy(driveFolderId = folder.id)
                )
            }
        }
        onProjectsUpdated()

        val discovered = discoverPcDevicesFromDrive(devicesRootId)

        var downloaded = 0
        var uploaded = 0
        var deleted = 0
        var conflicts = 0

        allProjectNames.forEachIndexed { idx, projectName ->
            val modeLabel = if (minimalMode) "Đồng bộ chỉ mục" else "Delta Sync"
            onProgress("$modeLabel (${idx + 1}/${allProjectNames.size}): $projectName…")
            runCatching {
                val folderId = remoteFolders[projectName]?.id ?: api.ensureFolder(projectsRootId, projectName)
                syncProjectInternal(projectName, folderId, metadataOnly = minimalMode)
            }.onSuccess { res ->
                downloaded += res.downloaded
                uploaded += res.uploaded
                deleted += res.deleted
                conflicts += res.conflicts
                onProjectsUpdated()
            }
        }

        if (minimalMode) {
            storage.enforceCacheBudget(prefs.settings.value.maxLocalCacheMb)
        } else {
            storage.pruneRedundantSnapshots()
        }

        SyncResultSummary(
            projectsSynced = allProjectNames.size,
            downloaded = downloaded,
            uploaded = uploaded,
            deleted = deleted,
            conflicts = conflicts,
            discoveredDevices = discovered
        )
    }

    /**
     * Loads ONLY the lightweight cloud file tree index for a project (< 50 KB) so browsing folders
     * & files works instantaneously without downloading file contents to phone storage!
     */
    suspend fun ensureProjectIndexLoaded(projectName: String, forceRefresh: Boolean = false): Int =
        withContext(Dispatchers.IO) {
            val existing = storage.loadManifest(projectName)
            if (!forceRefresh && existing != null && existing.files.isNotEmpty()) {
                return@withContext existing.files.size
            }
            if (!prefs.settings.value.isDriveSignedIn()) {
                return@withContext storage.listAllRelativeFiles(projectName).size
            }
            val (_, projectsRootId, _) = ensureRoots()
            val folderId = existing?.driveFolderId?.takeIf { it.isNotBlank() }
                ?: api.ensureFolder(projectsRootId, projectName)
            syncProjectInternal(projectName, folderId, metadataOnly = true)
            storage.loadManifest(projectName)?.files?.size ?: 0
        }

    /**
     * On-Demand Cloud File Streaming:
     * Fetches ONLY the requested file from Google Drive when the user opens it or AI reads it,
     * caches it within the bounded LRU budget, and returns its UTF-8 text.
     */
    suspend fun ensureFileCached(projectName: String, relPath: String): String = withContext(Dispatchers.IO) {
        val cleanPath = relPath.replace('\\', '/').trimStart('/')
        val isDirty = cleanPath in storage.getDirtyPaths(projectName)
        if (storage.isFileCachedLocally(projectName, cleanPath)) {
            if (isDirty || !prefs.settings.value.isDriveSignedIn()) {
                return@withContext storage.readWorkingFile(projectName, cleanPath)
            }
            val rec = storage.loadManifest(projectName)?.files?.get(cleanPath)
            if (rec == null || rec.md5.isBlank() || storage.md5OfWorkingFile(projectName, cleanPath) == rec.md5) {
                return@withContext storage.readWorkingFile(projectName, cleanPath)
            }
        }

        if (!prefs.settings.value.isDriveSignedIn()) {
            return@withContext storage.readWorkingFile(projectName, cleanPath)
        }

        var manifest = storage.loadManifest(projectName)
        var rec = manifest?.files?.get(cleanPath)
        if (rec == null) {
            ensureProjectIndexLoaded(projectName, forceRefresh = true)
            manifest = storage.loadManifest(projectName)
            rec = manifest?.files?.get(cleanPath)
        }
        val target = rec ?: error("Không tìm thấy tệp \"$cleanPath\" trên Google Drive.")
        if (target.sizeBytes > 10 * 1024 * 1024) {
            error("Tệp quá lớn (>10 MB) để mở trực tiếp trên điện thoại.")
        }

        val bytes = api.downloadBytes(target.driveFileId)
        storage.writeBaselineBytes(projectName, cleanPath, bytes)
        storage.enforceCacheBudget(prefs.settings.value.maxLocalCacheMb, protectedProject = projectName)
        bytes.toString(Charsets.UTF_8)
    }

    /**
     * Cloud-First Code Search:
     * Searches locally cached files first, then queries Google Drive Full-Text Search API to search
     * across ALL 500+ cloud-only files without downloading the whole project onto the phone!
     */
    suspend fun searchProjectCloudCode(
        projectName: String,
        query: String,
        maxMatches: Int = 35
    ): List<String> = withContext(Dispatchers.IO) {
        val localHits = storage.searchCode(projectName, query, maxMatches).toMutableList()
        if (localHits.size >= 15 || !prefs.settings.value.isDriveSignedIn()) {
            return@withContext localHits
        }

        ensureProjectIndexLoaded(projectName, forceRefresh = false)
        val manifest = storage.loadManifest(projectName) ?: return@withContext localHits
        val idToRel = manifest.files.values.associate { it.driveFileId to it.relPath }
        val alreadyLocal = storage.listLocalWorkingRelativeFiles(projectName).toSet()

        val remoteHits = runCatching { api.searchFullText(query, pageSize = 25) }.getOrDefault(emptyList())
        val matchedProjectFiles = remoteHits
            .mapNotNull { rf -> idToRel[rf.id]?.let { rel -> rel to rf } }
            .filter { (rel, rf) -> rel !in alreadyLocal && rf.size <= 200_000 }
            .take(6)

        val lower = query.lowercase()
        for ((rel, rf) in matchedProjectFiles) {
            if (localHits.size >= maxMatches) break
            runCatching {
                val text = api.downloadBytes(rf.id).toString(Charsets.UTF_8)
                text.lines().forEachIndexed { idx, line ->
                    if (localHits.size < maxMatches && line.lowercase().contains(lower)) {
                        localHits.add("$rel:${idx + 1}: ${line.trim().take(160)}")
                    }
                }
            }
        }
        localHits
    }

    suspend fun syncSingleProject(
        projectName: String,
        downloadAllContents: Boolean = false
    ): Triple<Int, Int, Int> = withContext(Dispatchers.IO) {
        val (_, projectsRootId, _) = ensureRoots()
        val folderId = storage.loadManifest(projectName)?.driveFolderId?.takeIf { it.isNotBlank() }
            ?: api.ensureFolder(projectsRootId, projectName)
        val metadataOnly = prefs.settings.value.cloudFirstMinimalStorage && !downloadAllContents
        val res = syncProjectInternal(projectName, folderId, metadataOnly = metadataOnly)
        if (prefs.settings.value.cloudFirstMinimalStorage) {
            storage.enforceCacheBudget(prefs.settings.value.maxLocalCacheMb, protectedProject = projectName)
        }
        Triple(res.downloaded, res.uploaded, res.deleted)
    }

    /**
     * Resolves a detected offline conflict (`KEEP_ANDROID`, `KEEP_REMOTE`, or `AI_MERGE`).
     */
    suspend fun resolveConflict(
        projectName: String,
        conflict: ConflictRecord,
        strategy: String,
        mergedContent: String? = null
    ) = withContext(Dispatchers.IO) {
        val manifest = storage.loadManifest(projectName) ?: return@withContext
        val (_, projectsRootId, _) = ensureRoots()
        val folderId = manifest.driveFolderId.ifBlank { api.ensureFolder(projectsRootId, projectName) }
        val nextFiles = manifest.files.toMutableMap()

        when (strategy) {
            "KEEP_REMOTE" -> {
                val remoteBytes = runCatching { storage.readWorkingBytes(projectName, conflict.conflictCopyPath) }
                    .getOrElse { api.downloadBytes(conflict.remoteFileId) }
                storage.writeBaselineBytes(projectName, conflict.relPath, remoteBytes)
                nextFiles[conflict.relPath] = DriveSyncFileRecord(
                    relPath = conflict.relPath,
                    driveFileId = conflict.remoteFileId,
                    md5 = storage.md5OfWorkingFile(projectName, conflict.relPath),
                    modifiedTime = conflict.remoteModifiedTime,
                    sizeBytes = remoteBytes.size.toLong(),
                    modifiedBy = "windows"
                )
            }
            "AI_MERGE" -> {
                if (mergedContent != null) {
                    storage.writeWorkingFile(projectName, conflict.relPath, mergedContent)
                }
                val bytes = storage.readWorkingBytes(projectName, conflict.relPath)
                val parts = conflict.relPath.split("/")
                val parentId = if (parts.size > 1) api.ensureFolderPath(folderId, parts.dropLast(1)) else folderId
                val up = api.uploadBytes(parentId, parts.last(), bytes, conflict.remoteFileId.takeIf { it.isNotBlank() })
                storage.promoteWorkingToSnapshot(projectName, conflict.relPath)
                nextFiles[conflict.relPath] = DriveSyncFileRecord(
                    relPath = conflict.relPath,
                    driveFileId = up.id,
                    md5 = up.md5Checksum ?: storage.md5OfWorkingFile(projectName, conflict.relPath),
                    modifiedTime = up.modifiedTime,
                    sizeBytes = bytes.size.toLong(),
                    modifiedBy = "android"
                )
            }
            else -> { // KEEP_ANDROID
                val bytes = storage.readWorkingBytes(projectName, conflict.relPath)
                val parts = conflict.relPath.split("/")
                val parentId = if (parts.size > 1) api.ensureFolderPath(folderId, parts.dropLast(1)) else folderId
                val up = api.uploadBytes(parentId, parts.last(), bytes, conflict.remoteFileId.takeIf { it.isNotBlank() })
                storage.promoteWorkingToSnapshot(projectName, conflict.relPath)
                nextFiles[conflict.relPath] = DriveSyncFileRecord(
                    relPath = conflict.relPath,
                    driveFileId = up.id,
                    md5 = up.md5Checksum ?: storage.md5OfWorkingFile(projectName, conflict.relPath),
                    modifiedTime = up.modifiedTime,
                    sizeBytes = bytes.size.toLong(),
                    modifiedBy = "android"
                )
            }
        }

        storage.deleteWorkingFile(projectName, conflict.conflictCopyPath)
        storage.saveManifest(
            manifest.copy(
                lastSyncMs = System.currentTimeMillis(),
                files = nextFiles,
                conflicts = manifest.conflicts.filterNot { it.relPath == conflict.relPath }
            )
        )
    }

    /**
     * Submits a remote Cloud Command to `AntigravityControl/commands/cmd-<id>.json`
     * so the PC executes `agy` CLI or build commands even when Android is on 4G (no LAN/Tailscale)!
     */
    suspend fun submitCloudCommand(
        projectName: String?,
        command: String,
        type: String = "shell_exec",
        model: String? = null,
        effort: String? = null,
        mode: String = "plan"
    ): String = withContext(Dispatchers.IO) {
        val (rootId, _, _) = ensureRoots()
        val commandsFolderId = api.ensureFolder(rootId, "commands")
        val cmdId = UUID.randomUUID().toString().take(12)
        val payload = buildJsonObject {
            put("id", cmdId)
            put("type", type)
            put("project", projectName.orEmpty())
            put("command", command)
            put("prompt", command)
            if (!model.isNullOrBlank()) put("model", model)
            if (!effort.isNullOrBlank()) put("effort", effort)
            put("mode", mode)
            put("status", "pending")
            put("createdAtIso", Instant.now().toString())
        }.toString()

        api.uploadBytes(
            parentId = commandsFolderId,
            fileName = "cmd-$cmdId.json",
            content = payload.toByteArray(Charsets.UTF_8),
            existingFileId = null,
            mimeType = "application/json"
        )
        cmdId
    }

    suspend fun pollCloudCommandResult(cmdId: String): CloudCommandResult? = withContext(Dispatchers.IO) {
        val (rootId, _, _) = ensureRoots()
        val commandsFolderId = api.ensureFolder(rootId, "commands")
        val resFile = api.findChild(commandsFolderId, "res-$cmdId.json") ?: return@withContext null
        val raw = api.downloadBytes(resFile.id).toString(Charsets.UTF_8)
        runCatching { json.decodeFromString<CloudCommandResult>(raw) }.getOrNull()
    }

    private data class ProjectSyncCounts(
        val downloaded: Int,
        val uploaded: Int,
        val deleted: Int,
        val conflicts: Int
    )

    private suspend fun syncProjectInternal(
        projectName: String,
        folderId: String,
        metadataOnly: Boolean
    ): ProjectSyncCounts {
        val oldManifest = storage.loadManifest(projectName)
        val oldRecords = oldManifest?.files ?: emptyMap()
        val nextRecords = ConcurrentHashMap<String, DriveSyncFileRecord>()
        val detectedConflicts = CopyOnWriteArrayList<ConflictRecord>(oldManifest?.conflicts.orEmpty())

        val remoteFiles = api.listTreeFiles(folderId)
            .filterNot { shouldSkipRemotePath(it.relPath) }
            .associateBy { it.relPath }

        val localWorking = storage.listLocalWorkingRelativeFiles(projectName).toSet()
        val localSnapshot = storage.listSnapshotRelativeFiles(projectName).toSet()
        val localDirtyPaths = storage.getDirtyPaths(projectName, oldManifest)
        val allPaths = (remoteFiles.keys + localWorking + localSnapshot).sorted()

        val downloaded = AtomicInteger(0)
        val uploaded = AtomicInteger(0)
        val deleted = AtomicInteger(0)
        val conflicts = AtomicInteger(0)
        val gate = Semaphore(6)

        coroutineScope {
            allPaths.map { rel ->
                async(Dispatchers.IO) {
                    gate.withPermit {
                        runCatching {
                            val remote = remoteFiles[rel]
                            val hasWork = rel in localWorking
                            val hasSnap = rel in localSnapshot
                            val prev = oldRecords[rel]
                            val localModified = rel in localDirtyPaths

                            val workMd5 = if (hasWork) storage.md5OfWorkingFile(projectName, rel) else null
                            val remoteModifiedSinceBase = remote != null && prev != null &&
                                !remote.md5Checksum.isNullOrBlank() &&
                                remote.md5Checksum != prev.md5 &&
                                remote.md5Checksum != workMd5

                            when {
                                // CONFLICT: Both Android and Windows edited the same file offline!
                                hasWork && localModified && remote != null && remoteModifiedSinceBase -> {
                                    if (remote.size <= 10 * 1024 * 1024) {
                                        val remoteBytes = api.downloadBytes(remote.id)
                                        val conflictPath = storage.writeConflictCopyBytes(projectName, rel, remoteBytes)
                                        detectedConflicts.removeAll { it.relPath == rel }
                                        detectedConflicts.add(
                                            ConflictRecord(
                                                relPath = rel,
                                                conflictCopyPath = conflictPath,
                                                remoteFileId = remote.id,
                                                remoteModifiedTime = remote.modifiedTime
                                            )
                                        )
                                        nextRecords[rel] = prev
                                        conflicts.incrementAndGet()
                                    }
                                }

                                // Local new or modified -> push directly to Google Drive!
                                hasWork && (localModified || remote == null) -> {
                                    val parts = rel.split("/")
                                    val fileName = parts.last()
                                    val parentId = if (parts.size > 1) {
                                        api.ensureFolderPath(folderId, parts.dropLast(1))
                                    } else folderId

                                    val bytes = storage.readWorkingBytes(projectName, rel)
                                    val up = api.uploadBytes(parentId, fileName, bytes, remote?.id)
                                    storage.promoteWorkingToSnapshot(projectName, rel)
                                    nextRecords[rel] = DriveSyncFileRecord(
                                        relPath = rel,
                                        driveFileId = up.id,
                                        md5 = up.md5Checksum ?: workMd5.orEmpty(),
                                        modifiedTime = up.modifiedTime,
                                        sizeBytes = bytes.size.toLong(),
                                        modifiedBy = "android"
                                    )
                                    uploaded.incrementAndGet()
                                }

                                // Locally deleted (has Copy-on-Write snapshot) -> trash on Drive
                                !hasWork && hasSnap && remote != null -> {
                                    api.trashFile(remote.id)
                                    storage.promoteWorkingToSnapshot(projectName, rel)
                                    deleted.incrementAndGet()
                                }

                                // Cloud-First Minimal Mode: keep uncached remote files in index ONLY (0 bytes on phone!)
                                remote != null && !hasWork && metadataOnly -> {
                                    nextRecords[rel] = DriveSyncFileRecord(
                                        relPath = rel,
                                        driveFileId = remote.id,
                                        md5 = remote.md5Checksum.orEmpty(),
                                        modifiedTime = remote.modifiedTime,
                                        sizeBytes = remote.size,
                                        modifiedBy = "windows"
                                    )
                                }

                                // Cached locally & remote updated -> update or evict clean cache
                                remote != null && hasWork && remote.md5Checksum != workMd5 -> {
                                    if (metadataOnly) {
                                        // Evict stale clean cache copy so it streams fresh on next open (saves bandwidth + disk!)
                                        storage.deleteBaselineAndWorkingFile(projectName, rel)
                                        nextRecords[rel] = DriveSyncFileRecord(
                                            relPath = rel,
                                            driveFileId = remote.id,
                                            md5 = remote.md5Checksum.orEmpty(),
                                            modifiedTime = remote.modifiedTime,
                                            sizeBytes = remote.size,
                                            modifiedBy = "windows"
                                        )
                                    } else if (remote.size <= 10 * 1024 * 1024) {
                                        val bytes = api.downloadBytes(remote.id)
                                        storage.writeBaselineBytes(projectName, rel, bytes)
                                        nextRecords[rel] = DriveSyncFileRecord(
                                            relPath = rel,
                                            driveFileId = remote.id,
                                            md5 = remote.md5Checksum ?: storage.md5OfWorkingFile(projectName, rel),
                                            modifiedTime = remote.modifiedTime,
                                            sizeBytes = remote.size,
                                            modifiedBy = "windows"
                                        )
                                        downloaded.incrementAndGet()
                                    }
                                }

                                // Full offline mode download for uncached file
                                remote != null && !hasWork && !metadataOnly -> {
                                    if (remote.size <= 10 * 1024 * 1024) {
                                        val bytes = api.downloadBytes(remote.id)
                                        storage.writeBaselineBytes(projectName, rel, bytes)
                                        nextRecords[rel] = DriveSyncFileRecord(
                                            relPath = rel,
                                            driveFileId = remote.id,
                                            md5 = remote.md5Checksum ?: storage.md5OfWorkingFile(projectName, rel),
                                            modifiedTime = remote.modifiedTime,
                                            sizeBytes = remote.size,
                                            modifiedBy = "windows"
                                        )
                                        downloaded.incrementAndGet()
                                    }
                                }

                                // Unchanged and in sync
                                remote != null && hasWork -> {
                                    nextRecords[rel] = DriveSyncFileRecord(
                                        relPath = rel,
                                        driveFileId = remote.id,
                                        md5 = remote.md5Checksum ?: workMd5.orEmpty(),
                                        modifiedTime = remote.modifiedTime,
                                        sizeBytes = remote.size,
                                        modifiedBy = prev?.modifiedBy ?: "windows"
                                    )
                                }

                                // Remote was deleted while unmodified locally -> remove stale local cache copy
                                remote == null && !localModified -> {
                                    storage.deleteBaselineAndWorkingFile(projectName, rel)
                                }
                            }
                        }
                    }
                }
            }.awaitAll()
        }

        storage.saveManifest(
            DriveProjectManifest(
                projectName = projectName,
                driveFolderId = folderId,
                lastSyncMs = System.currentTimeMillis(),
                remoteFileCount = nextRecords.size,
                gitBranch = oldManifest?.gitBranch,
                githubRepo = oldManifest?.githubRepo,
                files = nextRecords.toMap(),
                conflicts = detectedConflicts.toList()
            )
        )

        return ProjectSyncCounts(downloaded.get(), uploaded.get(), deleted.get(), conflicts.get())
    }

    /**
     * Ultra-fast PC Auto-Discovery via the user's private Google Drive `devices/<id>.json` (< 1 KB):
     * Lets Android automatically connect to the PC on the same LAN without manual QR scanning!
     */
    suspend fun discoverPcDevicesFast(): List<PairedComputer> = withContext(Dispatchers.IO) {
        if (!prefs.settings.value.isDriveSignedIn()) return@withContext emptyList()
        runCatching {
            val (_, _, devicesId) = ensureRoots()
            discoverPcDevicesFromDrive(devicesId)
        }.getOrDefault(emptyList())
    }

    private suspend fun discoverPcDevicesFromDrive(devicesFolderId: String): List<PairedComputer> {
        val out = mutableListOf<PairedComputer>()
        val children = runCatching { api.listChildren(devicesFolderId) }.getOrDefault(emptyList())
        val existingById = prefs.settings.value.pairedComputers.associateBy { it.id }

        for (file in children) {
            if (!file.name.endsWith(".json")) continue
            runCatching {
                val raw = api.downloadBytes(file.id).toString(Charsets.UTF_8)
                val obj = json.parseToJsonElement(raw).jsonObject
                val id = obj["deviceId"]?.jsonPrimitive?.content ?: return@runCatching
                val name = obj["deviceName"]?.jsonPrimitive?.content ?: "Windows PC"
                val lanIp = obj["lanIp"]?.jsonPrimitive?.content ?: "127.0.0.1"
                val tailscaleIp = obj["tailscaleIp"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() && it != "null" }
                val tunnelUrl = obj["tunnelUrl"]?.jsonPrimitive?.content?.takeIf { it.startsWith("http", true) }
                val port = obj["bridgePort"]?.jsonPrimitive?.intOrNull ?: 4810
                val driveToken = obj["bridgeToken"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() && it != "null" }
                val lastSeen = obj["lastSeen"]?.jsonPrimitive?.content
                val online = obj["online"]?.jsonPrimitive?.booleanOrNull ?: false
                val duoReady = obj["duoRelayReady"]?.jsonPrimitive?.booleanOrNull ?: false
                val nativeOpen = obj["nativeWindowOpen"]?.jsonPrimitive?.booleanOrNull ?: false
                val agyVer = obj["agyVersion"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() && it != "null" }
                val winVer = obj["appVersion"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() && it != "null" }
                val protoVer = obj["protocolVersion"]?.jsonPrimitive?.intOrNull ?: 1
                val rdpEnabled = obj["rdpEnabled"]?.jsonPrimitive?.booleanOrNull ?: false
                val rdpPort = obj["rdpPort"]?.jsonPrimitive?.intOrNull ?: 3389
                val rdpUser = obj["rdpUser"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() && it != "null" }
                val existing = existingById[id]

                out.add(
                    PairedComputer(
                        id = id,
                        name = name,
                        lanHost = lanIp,
                        tailscaleHost = tailscaleIp,
                        tunnelUrl = tunnelUrl ?: existing?.tunnelUrl,
                        port = port,
                        token = driveToken ?: existing?.token.orEmpty(),
                        lastSeenIso = lastSeen,
                        isOnline = online,
                        duoRelayReady = duoReady,
                        nativeWindowOpen = nativeOpen,
                        agyVersion = agyVer ?: existing?.agyVersion,
                        windowsAppVersion = winVer ?: existing?.windowsAppVersion,
                        protocolVersion = protoVer,
                        rdpEnabled = rdpEnabled,
                        rdpPort = rdpPort,
                        rdpUser = rdpUser ?: existing?.rdpUser
                    )
                )
            }
        }
        return out
    }

    /**
     * 4G / Cloud Real-time Mirror Pull:
     * Reads lightweight `AntigravityControl/live_sessions/index.json` (~2 KB) and downloads ONLY the
     * changed official Antigravity PC session JSONs (~15 KB each) so Android tracks PC runs live anywhere!
     */
    suspend fun pullNativeLiveSessions(forceAll: Boolean = false): List<ConversationThread> = withContext(Dispatchers.IO) {
        if (!prefs.settings.value.isDriveSignedIn()) return@withContext emptyList()
        runCatching {
            val (rootId, _, _) = ensureRoots()
            val liveFolder = api.findChild(rootId, "live_sessions", GoogleDriveApi.FOLDER_MIME) ?: return@withContext emptyList()
            val indexNode = api.findChild(liveFolder.id, "index.json") ?: return@withContext emptyList()
            val rawIndex = api.downloadBytes(indexNode.id).toString(Charsets.UTF_8)
            val indexObj = json.parseToJsonElement(rawIndex).jsonObject
            val arr = indexObj["sessions"]?.jsonArray ?: return@withContext emptyList()
            val fallbackDeviceId = indexObj["deviceId"]?.jsonPrimitive?.content ?: "pc-local"
            val fallbackDeviceName = indexObj["deviceName"]?.jsonPrimitive?.content ?: "Windows PC"

            val filesByName = api.listChildren(liveFolder.id).associateBy { it.name }
            val out = mutableListOf<ConversationThread>()
            var downloadedFull = 0

            for (elem in arr) {
                val obj = elem.jsonObject
                val id = obj["id"]?.jsonPrimitive?.content ?: continue
                val updatedAt = obj["updatedAtMs"]?.jsonPrimitive?.longOrNull
                    ?: obj["updatedAtMs"]?.jsonPrimitive?.doubleOrNull?.toLong()
                    ?: 0L
                val idxPinned = obj["pinned"]?.jsonPrimitive?.booleanOrNull ?: false
                val idxOrder = obj["sidebarOrder"]?.jsonPrimitive?.intOrNull ?: 9999
                val idxAge = obj["ageLabel"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() && it != "null" }
                val idxActive = obj["isSidebarActive"]?.jsonPrimitive?.booleanOrNull ?: false

                val prev = lastPulledLiveSessionMs[id] ?: -1L
                val f = filesByName["$id.json"]
                if (f != null && (forceAll || updatedAt > prev) && downloadedFull < 6) {
                    val parsed = runCatching {
                        val raw = api.downloadBytes(f.id).toString(Charsets.UTF_8)
                        json.decodeFromString<ConversationThread>(raw)
                    }.getOrNull()
                    if (parsed != null) {
                        downloadedFull++
                        lastPulledLiveSessionMs[id] = maxOf(updatedAt, parsed.updatedAtMs)
                        out.add(
                            parsed.copy(
                                pinned = idxPinned || parsed.pinned,
                                sidebarOrder = if (idxOrder < 9999) idxOrder else parsed.sidebarOrder,
                                ageLabel = idxAge ?: parsed.ageLabel,
                                isSidebarActive = idxActive
                            )
                        )
                        continue
                    }
                }

                // Lightweight index-only metadata entry so all Pinned & Conversations items mirror over 4G without heavy downloads
                if (idxOrder < 9999 || forceAll || prev < 0L) {
                    val cid = obj["nativeConversationId"]?.jsonPrimitive?.content ?: id.removePrefix("native-")
                    out.add(
                        ConversationThread(
                            id = id,
                            title = obj["title"]?.jsonPrimitive?.content ?: "Antigravity PC",
                            projectName = obj["projectName"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() && it != "null" },
                            deviceId = obj["deviceId"]?.jsonPrimitive?.content ?: fallbackDeviceId,
                            deviceLabel = obj["deviceLabel"]?.jsonPrimitive?.content ?: "$fallbackDeviceName · Antigravity PC",
                            model = obj["model"]?.jsonPrimitive?.content ?: "gemini-4-neon",
                            effort = obj["effort"]?.jsonPrimitive?.content ?: "high",
                            status = obj["status"]?.jsonPrimitive?.content ?: "IDLE",
                            pinned = idxPinned,
                            updatedAtMs = if (updatedAt > 0L) updatedAt else System.currentTimeMillis(),
                            runStartedAtMs = obj["runStartedAtMs"]?.jsonPrimitive?.longOrNull ?: 0L,
                            liveFocus = obj["liveFocus"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() && it != "null" },
                            isLiveNative = true,
                            nativeConversationId = cid,
                            sourceKind = "pc_native",
                            sidebarOrder = idxOrder,
                            ageLabel = idxAge,
                            isSidebarActive = idxActive
                        )
                    )
                }
            }
            out
        }.getOrDefault(emptyList())
    }

    /**
     * Reverse 2-way Sync (Android -> PC):
     * Uploads compact Android-created conversation snapshot to `AntigravityControl/conversations/<id>.json`
     * so `Antigravity Control Support` on Windows displays mobile chats & progress in real time!
     */
    suspend fun pushAndroidConversation(thread: ConversationThread) = withContext(Dispatchers.IO) {
        if (thread.isLiveNative || !prefs.settings.value.isDriveSignedIn()) return@withContext
        runCatching {
            val (rootId, _, _) = ensureRoots()
            val convFolderId = api.ensureFolder(rootId, "conversations")
            val compact = thread.copy(
                messages = thread.messages.takeLast(24),
                activities = thread.activities.takeLast(20)
            )
            val bytes = json.encodeToString(compact).toByteArray(Charsets.UTF_8)
            val existing = api.findChild(convFolderId, "${thread.id}.json")
            api.uploadBytes(convFolderId, "${thread.id}.json", bytes, existing?.id)
        }
    }

    /**
     * 2-Way Live Preferences Sync over Google Drive (`AntigravityControl/live_sessions/prefs.json`):
     * Keeps Model, Thinking Effort, Permission Mode (Turbo/Review), and Active Project synchronized
     * between Windows and Android even across 4G / sleep transitions!
     */
    suspend fun pushLivePrefs(prefsObj: LiveSyncedPrefs) = withContext(Dispatchers.IO) {
        if (!prefs.settings.value.isDriveSignedIn()) return@withContext
        runCatching {
            val (rootId, _, _) = ensureRoots()
            val liveFolderId = api.ensureFolder(rootId, "live_sessions")
            val bytes = json.encodeToString(prefsObj).toByteArray(Charsets.UTF_8)
            val existing = api.findChild(liveFolderId, "prefs.json")
            api.uploadBytes(liveFolderId, "prefs.json", bytes, existing?.id)
        }
    }

    suspend fun pullLivePrefs(): LiveSyncedPrefs? = withContext(Dispatchers.IO) {
        if (!prefs.settings.value.isDriveSignedIn()) return@withContext null
        runCatching {
            val (rootId, _, _) = ensureRoots()
            val liveFolder = api.findChild(rootId, "live_sessions", GoogleDriveApi.FOLDER_MIME) ?: return@withContext null
            val node = api.findChild(liveFolder.id, "prefs.json") ?: return@withContext null
            val raw = api.downloadBytes(node.id).toString(Charsets.UTF_8)
            json.decodeFromString<LiveSyncedPrefs>(raw)
        }.getOrNull()
    }
}
