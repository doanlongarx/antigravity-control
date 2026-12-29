package com.antigravity.control.data.drive

import com.antigravity.control.data.local.PreferencesStore
import com.antigravity.control.data.local.WorkspaceStorage
import com.antigravity.control.data.model.CloudCommandResult
import com.antigravity.control.data.model.ConflictRecord
import com.antigravity.control.data.model.DriveProjectManifest
import com.antigravity.control.data.model.DriveSyncFileRecord
import com.antigravity.control.data.model.PairedComputer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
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
    private val json = Json { ignoreUnknownKeys = true }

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
     * Ultra-fast Registry Discovery (< 1 second): reads single `AntigravityControl/registry.json`
     * to immediately display ALL PC projects + GitHub repos + branches + file counts!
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

                    storage.projectDir(name)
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
                storage.projectDir(folder.name)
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
     * Full 2-way Cloud-First sync between Android local workspace and Google Drive.
     * - Phase 1 (< 1s): Reads `registry.json` + project folders so ALL projects & GitHub repos appear immediately!
     * - Phase 2: Delta Sync per project with 6-way parallelism, non-destructive conflict detection, and live progress.
     */
    suspend fun syncAll(
        onProgress: (String) -> Unit = {},
        onProjectsUpdated: () -> Unit = {}
    ): SyncResultSummary = withContext(Dispatchers.IO) {
        onProgress("Đang đọc registry.json từ Google Drive…")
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

        for ((name, folder) in remoteFolders) {
            storage.projectDir(name)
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
            onProgress("Delta Sync (${idx + 1}/${allProjectNames.size}): $projectName…")
            runCatching {
                val folderId = remoteFolders[projectName]?.id ?: api.ensureFolder(projectsRootId, projectName)
                syncProjectInternal(projectName, folderId)
            }.onSuccess { res ->
                downloaded += res.downloaded
                uploaded += res.uploaded
                deleted += res.deleted
                conflicts += res.conflicts
                onProjectsUpdated()
            }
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

    suspend fun syncSingleProject(projectName: String): Triple<Int, Int, Int> = withContext(Dispatchers.IO) {
        val (_, projectsRootId, _) = ensureRoots()
        val folderId = storage.loadManifest(projectName)?.driveFolderId?.takeIf { it.isNotBlank() }
            ?: api.ensureFolder(projectsRootId, projectName)
        val res = syncProjectInternal(projectName, folderId)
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

    private suspend fun syncProjectInternal(projectName: String, folderId: String): ProjectSyncCounts {
        val oldManifest = storage.loadManifest(projectName)
        val oldRecords = oldManifest?.files ?: emptyMap()
        val nextRecords = ConcurrentHashMap<String, DriveSyncFileRecord>()
        val detectedConflicts = CopyOnWriteArrayList<ConflictRecord>(oldManifest?.conflicts.orEmpty())

        val remoteFiles = api.listTreeFiles(folderId)
            .filterNot { shouldSkipRemotePath(it.relPath) }
            .associateBy { it.relPath }

        val localWorking = storage.listAllRelativeFiles(projectName).toSet()
        val localSnapshot = storage.listSnapshotRelativeFiles(projectName).toSet()
        val localDirtyPaths = storage.computeProjectDiffs(projectName).map { it.path }.toSet()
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

                            val workMd5 = if (hasWork) storage.md5OfWorkingFile(projectName, rel) else null
                            val localModified = when {
                                hasWork && !hasSnap -> true
                                !hasWork && hasSnap -> true
                                hasWork && hasSnap -> workMd5 != prev?.md5 && (rel in localDirtyPaths)
                                else -> false
                            }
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
                                        if (prev != null) nextRecords[rel] = prev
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
                                        modifiedBy = "android"
                                    )
                                    uploaded.incrementAndGet()
                                }

                                // Locally deleted -> trash on Drive
                                !hasWork && hasSnap && remote != null -> {
                                    api.trashFile(remote.id)
                                    storage.promoteWorkingToSnapshot(projectName, rel)
                                    deleted.incrementAndGet()
                                }

                                // Delta Sync: Remote exists & hash differs or missing locally -> download
                                remote != null && (!hasWork || remote.md5Checksum != workMd5) -> {
                                    if (remote.size <= 10 * 1024 * 1024) {
                                        val bytes = api.downloadBytes(remote.id)
                                        storage.writeBaselineBytes(projectName, rel, bytes)
                                        nextRecords[rel] = DriveSyncFileRecord(
                                            relPath = rel,
                                            driveFileId = remote.id,
                                            md5 = remote.md5Checksum ?: storage.md5OfWorkingFile(projectName, rel),
                                            modifiedTime = remote.modifiedTime,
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
                                        modifiedBy = prev?.modifiedBy ?: "windows"
                                    )
                                }

                                // Remote was deleted while unmodified locally -> remove local copy
                                remote == null && !hasWork && hasSnap -> {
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
                remoteFileCount = maxOf(oldManifest?.remoteFileCount ?: 0, nextRecords.size),
                gitBranch = oldManifest?.gitBranch,
                githubRepo = oldManifest?.githubRepo,
                files = nextRecords.toMap(),
                conflicts = detectedConflicts.toList()
            )
        )

        return ProjectSyncCounts(downloaded.get(), uploaded.get(), deleted.get(), conflicts.get())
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
                val tailscaleIp = obj["tailscaleIp"]?.jsonPrimitive?.content
                val port = obj["bridgePort"]?.jsonPrimitive?.intOrNull ?: 4810
                val lastSeen = obj["lastSeen"]?.jsonPrimitive?.content
                val online = obj["online"]?.jsonPrimitive?.booleanOrNull ?: false
                val existing = existingById[id]

                out.add(
                    PairedComputer(
                        id = id,
                        name = name,
                        lanHost = lanIp,
                        tailscaleHost = tailscaleIp,
                        port = port,
                        token = existing?.token.orEmpty(),
                        lastSeenIso = lastSeen,
                        isOnline = online
                    )
                )
            }
        }
        return out
    }
}
