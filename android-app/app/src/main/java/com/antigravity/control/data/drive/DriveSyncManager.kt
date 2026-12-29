package com.antigravity.control.data.drive

import com.antigravity.control.data.local.PreferencesStore
import com.antigravity.control.data.local.WorkspaceStorage
import com.antigravity.control.data.model.DriveProjectManifest
import com.antigravity.control.data.model.DriveSyncFileRecord
import com.antigravity.control.data.model.PairedComputer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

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

    private suspend fun ensureRoots(): Triple<String, String, String> {
        val rootName = prefs.settings.value.driveRootFolderName.ifBlank { "AntigravityControl" }
        val rootId = api.ensureFolder("root", rootName)
        val projectsId = api.ensureFolder(rootId, "projects")
        val devicesId = api.ensureFolder(rootId, "devices")
        return Triple(rootId, projectsId, devicesId)
    }

    /**
     * Full 2-way Cloud-First sync between Android local workspace and Google Drive.
     * Works completely independently even while the user's Windows PC is powered OFF!
     */
    suspend fun syncAll(): SyncResultSummary = withContext(Dispatchers.IO) {
        val (_, projectsRootId, devicesRootId) = ensureRoots()

        val remoteFolders = api.listChildren(projectsRootId)
            .filter { it.mimeType == GoogleDriveApi.FOLDER_MIME }
            .associateBy { it.name }

        val localProjectNames = storage.listProjects()
            .map { it.name }
            .filterNot { it == "Demo-Cloud-Workspace" && remoteFolders.isNotEmpty() }
            .toSet()

        val allProjectNames = (remoteFolders.keys + localProjectNames).sorted()
        var downloaded = 0
        var uploaded = 0
        var deleted = 0

        for (projectName in allProjectNames) {
            val folderId = remoteFolders[projectName]?.id ?: api.ensureFolder(projectsRootId, projectName)
            val res = syncProjectInternal(projectName, folderId)
            downloaded += res.first
            uploaded += res.second
            deleted += res.third
        }

        val discovered = discoverPcDevicesFromDrive(devicesRootId)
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
        val oldRecords = oldManifest?.files?.toMutableMap() ?: mutableMapOf()
        val nextRecords = mutableMapOf<String, DriveSyncFileRecord>()

        val remoteFiles = api.listTreeFiles(folderId)
            .filterNot { it.relPath.startsWith(".antigravity-sync/") }
            .associateBy { it.relPath }

        val localWorking = storage.listAllRelativeFiles(projectName).toSet()
        val localSnapshot = storage.listSnapshotRelativeFiles(projectName).toSet()
        val allPaths = (remoteFiles.keys + localWorking + localSnapshot).sorted()

        var downloaded = 0
        var uploaded = 0
        var deleted = 0

        for (rel in allPaths) {
            val remote = remoteFiles[rel]
            val hasWork = rel in localWorking
            val hasSnap = rel in localSnapshot
            val prev = oldRecords[rel]

            val workMd5 = if (hasWork) storage.md5OfWorkingFile(projectName, rel) else null
            val localModified = when {
                hasWork && !hasSnap -> true
                !hasWork && hasSnap -> true
                hasWork && hasSnap -> workMd5 != prev?.md5 && (storage.computeProjectDiffs(projectName).any { it.path == rel })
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
                    uploaded++
                }

                // Locally deleted -> trash on Drive
                !hasWork && hasSnap && remote != null -> {
                    api.trashFile(remote.id)
                    storage.promoteWorkingToSnapshot(projectName, rel)
                    deleted++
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
                        downloaded++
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

        storage.saveManifest(
            DriveProjectManifest(
                projectName = projectName,
                driveFolderId = folderId,
                lastSyncMs = System.currentTimeMillis(),
                files = nextRecords
            )
        )

        return Triple(downloaded, uploaded, deleted)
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
