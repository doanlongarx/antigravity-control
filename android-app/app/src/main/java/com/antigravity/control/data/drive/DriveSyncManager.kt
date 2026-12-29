package com.antigravity.control.data.drive

import com.antigravity.control.data.local.PreferencesStore
import com.antigravity.control.data.local.WorkspaceStorage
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
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

data class SyncResultSummary(
    val projectsSynced: Int,
    val downloaded: Int,
    val uploaded: Int,
    val deleted: Int,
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
            "build", ".gradle", "node_modules", ".git", ".dart_tool", "dist", "out", "target",
            ".next", "__pycache__", ".venv", "EBWebView", "BrowserMetrics", "Code Cache",
            "GPUCache", "GrShaderCache", "ShaderCache", "Service Worker", "Crashpad",
            "Session Storage", "Local Storage", "IndexedDB", "blob_storage", "Cache", "Cache_Data",
            "Extension State", "WebStorage"
        )

        fun shouldSkipRemotePath(relPath: String): Boolean {
            if (relPath.startsWith(".antigravity-sync/")) return true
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
     * Full 2-way Cloud-First sync between Android local workspace and Google Drive.
     * - Phase 1 (< 2s): Immediately registers ALL remote projects locally and triggers `onProjectsUpdated()`
     *   so the user sees EVERY project right away!
     * - Phase 2: Downloads/uploads files per project with 6-way parallelism and per-project error isolation,
     *   updating the UI progressively after each project finishes.
     */
    suspend fun syncAll(
        onProgress: (String) -> Unit = {},
        onProjectsUpdated: () -> Unit = {}
    ): SyncResultSummary = withContext(Dispatchers.IO) {
        onProgress("Đang kết nối Google Drive…")
        val (_, projectsRootId, devicesRootId) = ensureRoots()

        val remoteFolders = api.listChildren(projectsRootId)
            .filter { it.mimeType == GoogleDriveApi.FOLDER_MIME }
            .associateBy { it.name }

        val localProjectNames = storage.listProjects()
            .map { it.name }
            .filterNot { it == "Demo-Cloud-Workspace" && remoteFolders.isNotEmpty() }
            .toSet()

        val allProjectNames = (remoteFolders.keys + localProjectNames).sorted()

        // Phase 1: Register every remote project locally RIGHT NOW so UI displays all projects immediately!
        for ((name, folder) in remoteFolders) {
            storage.projectDir(name)
            if (storage.loadManifest(name) == null) {
                storage.saveManifest(
                    DriveProjectManifest(
                        projectName = name,
                        driveFolderId = folder.id,
                        lastSyncMs = 0L,
                        files = emptyMap()
                    )
                )
            }
        }
        onProjectsUpdated()

        val discovered = discoverPcDevicesFromDrive(devicesRootId)

        var downloaded = 0
        var uploaded = 0
        var deleted = 0

        // Phase 2: Sync files per project (smaller / faster projects first when newly discovered)
        allProjectNames.forEachIndexed { idx, projectName ->
            onProgress("Đang đồng bộ (${idx + 1}/${allProjectNames.size}): $projectName…")
            runCatching {
                val folderId = remoteFolders[projectName]?.id ?: api.ensureFolder(projectsRootId, projectName)
                syncProjectInternal(projectName, folderId)
            }.onSuccess { res ->
                downloaded += res.first
                uploaded += res.second
                deleted += res.third
                onProjectsUpdated()
            }
        }

        SyncResultSummary(
            projectsSynced = allProjectNames.size,
            downloaded = downloaded,
            uploaded = uploaded,
            deleted = deleted,
            discoveredDevices = discovered
        )
    }

    suspend fun syncSingleProject(projectName: String): Triple<Int, Int, Int> = withContext(Dispatchers.IO) {
        val (_, projectsRootId, _) = ensureRoots()
        val folderId = api.ensureFolder(projectsRootId, projectName)
        syncProjectInternal(projectName, folderId)
    }

    private suspend fun syncProjectInternal(projectName: String, folderId: String): Triple<Int, Int, Int> {
        val oldManifest = storage.loadManifest(projectName)
        val oldRecords = oldManifest?.files ?: emptyMap()
        val nextRecords = ConcurrentHashMap<String, DriveSyncFileRecord>()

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

                            when {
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
                                        modifiedTime = up.modifiedTime
                                    )
                                    uploaded.incrementAndGet()
                                }

                                // Locally deleted -> trash on Drive
                                !hasWork && hasSnap && remote != null -> {
                                    api.trashFile(remote.id)
                                    storage.promoteWorkingToSnapshot(projectName, rel)
                                    deleted.incrementAndGet()
                                }

                                // Remote exists & newer / missing locally -> download to Android
                                remote != null && (!hasWork || remote.md5Checksum != workMd5) -> {
                                    if (remote.size <= 10 * 1024 * 1024) {
                                        val bytes = api.downloadBytes(remote.id)
                                        storage.writeBaselineBytes(projectName, rel, bytes)
                                        nextRecords[rel] = DriveSyncFileRecord(
                                            relPath = rel,
                                            driveFileId = remote.id,
                                            md5 = remote.md5Checksum ?: storage.md5OfWorkingFile(projectName, rel),
                                            modifiedTime = remote.modifiedTime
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
                                        modifiedTime = remote.modifiedTime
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
                files = nextRecords.toMap()
            )
        )

        return Triple(downloaded.get(), uploaded.get(), deleted.get())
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
