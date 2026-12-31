package com.antigravity.control.data.model

import kotlinx.serialization.Serializable

enum class ExecutionTarget {
    ALL_DEVICES,
    CLOUD_DRIVE,
    PC_BRIDGE
}

enum class ConnectionState {
    CONNECTED_DIRECT,
    CONNECTED_TAILSCALE,
    CLOUD_ONLINE,
    CONNECTING,
    LOCKED,
    OFFLINE
}

enum class ThreadStatus {
    NEEDS_YOU,
    RUNNING,
    UNREAD,
    IDLE
}

enum class GroupByMode {
    STATUS,
    PROJECT
}

enum class PermissionPreset(val label: String, val cliMode: String) {
    REQUEST_REVIEW("Hỏi duyệt trước", "plan"),
    TURBO("Turbo (Tự động)", "auto")
}

enum class ThinkingEffort(val label: String, val apiValue: String) {
    LOW("Low", "low"),
    MEDIUM("Medium", "medium"),
    HIGH("High", "high"),
    EXTRA("Extra", "xhigh")
}

enum class AppThemeMode { SYSTEM, DARK, LIGHT }
enum class LogoStyle { FULL_COLOR, ZENITH, GRAPHITE }

@Serializable
data class PairedComputer(
    val id: String,
    val name: String,
    val lanHost: String,
    val tailscaleHost: String? = null,
    val tunnelUrl: String? = null,
    val port: Int = 4810,
    val token: String = "",
    val lastSeenIso: String? = null,
    val isOnline: Boolean = false,
    val isTailscaleActive: Boolean = false,
    val isInternetTunnelActive: Boolean = false,
    val isDuoRelayActive: Boolean = false,
    val duoRelayReady: Boolean = false,
    val nativeWindowOpen: Boolean = false,
    val agyVersion: String? = null,
    val windowsAppVersion: String? = null,
    val protocolVersion: Int = 1,
    val rdpEnabled: Boolean = false,
    val rdpPort: Int = 3389,
    val rdpUser: String? = null
) {
    fun activeBaseUrl(): String {
        if (isInternetTunnelActive && !tunnelUrl.isNullOrBlank()) {
            return tunnelUrl.trim().trimEnd('/')
        }
        val host = if (isTailscaleActive && !tailscaleHost.isNullOrBlank()) tailscaleHost else lanHost
        return "http://$host:$port"
    }

    fun activeWsUrl(): String {
        if (isInternetTunnelActive && !tunnelUrl.isNullOrBlank()) {
            val clean = tunnelUrl.trim().trimEnd('/')
            val wsBase = when {
                clean.startsWith("https://", ignoreCase = true) -> "wss://" + clean.substring(8)
                clean.startsWith("http://", ignoreCase = true) -> "ws://" + clean.substring(7)
                else -> "wss://$clean"
            }
            return "$wsBase/ws?token=$token"
        }
        val host = if (isTailscaleActive && !tailscaleHost.isNullOrBlank()) tailscaleHost else lanHost
        return "ws://$host:$port/ws?token=$token"
    }

    fun transportLabel(): String = when {
        isInternetTunnelActive -> "Internet · $name"
        isTailscaleActive -> "VPN · $name"
        isDuoRelayActive -> "DUO · $name"
        else -> "LAN · $name"
    }
}

@Serializable
data class ProjectInfo(
    val name: String,
    val driveFolderId: String? = null,
    val fileCount: Int = 0,
    val remoteFileCount: Int = 0,
    val cachedFileCount: Int = 0,
    val cachedSizeBytes: Long = 0L,
    val dirtyCount: Int = 0,
    val conflictCount: Int = 0,
    val lastSyncTimeMs: Long = 0L,
    val gitBranch: String? = null,
    val githubRepo: String? = null,
    val source: String = "Google Drive"
)

@Serializable
data class ProjectFileNode(
    val path: String,
    val name: String,
    val isDirectory: Boolean,
    val sizeBytes: Long = 0L,
    val isDirty: Boolean = false,
    val isCachedLocally: Boolean = true,
    val changeStatus: String? = null // ADDED, MODIFIED, DELETED
)

@Serializable
data class DiffFile(
    val path: String,
    val status: String, // MODIFIED, ADDED, DELETED
    val additions: Int,
    val deletions: Int,
    val diff: String
)

@Serializable
data class StepItem(
    val title: String,
    val done: Boolean = false,
    val active: Boolean = false,
    val status: String = ""
) {
    fun isDone(): Boolean = done || status.equals("done", ignoreCase = true)
    fun isInProgress(): Boolean = active || status.equals("in_progress", ignoreCase = true)
    fun isFailed(): Boolean = status.equals("failed", ignoreCase = true)
}

@Serializable
data class ActivityItem(
    val id: String,
    val label: String,
    val kind: String = "tool", // command, task_finished, read, edit, write, search, thinking, agent, tool
    val status: String = "done", // running, done, error
    val detail: String = "",
    val command: String = "",
    val exitCode: Int? = null,
    val cliOutput: String = ""
)

@Serializable
data class ToolCallRecord(
    val id: String,
    val name: String,
    val summary: String,
    val output: String = "",
    val status: String = "done", // running, waiting, done, denied, error
    val kind: String = "tool",
    val command: String = "",
    val exitCode: Int? = null
)

@Serializable
data class RunningTaskItem(
    val id: String,
    val summary: String,
    val command: String = "",
    val startedAtMs: Long = 0L
)

@Serializable
data class PendingApproval(
    val id: String,
    val kind: String, // WRITE_FILE, EDIT_FILE, DELETE_FILE, SHELL_COMMAND, QUESTION
    val title: String,
    val description: String,
    val targetPath: String? = null,
    val previewDiff: String? = null,
    val options: List<String> = emptyList()
)

@Serializable
data class MessageAttachment(
    val name: String,
    val mimeType: String = "",
    val localPath: String? = null,
    val pcMediaPath: String? = null,
    val conversationId: String? = null,
    val isImage: Boolean = false
) {
    fun isImageAttachment(): Boolean {
        if (isImage || mimeType.startsWith("image/", ignoreCase = true)) return true
        val low = name.lowercase()
        return low.endsWith(".jpg") || low.endsWith(".jpeg") || low.endsWith(".png") ||
            low.endsWith(".webp") || low.endsWith(".gif") || low.endsWith(".bmp")
    }

    fun isVideoAttachment(): Boolean {
        if (mimeType.startsWith("video/", ignoreCase = true)) return true
        val low = name.lowercase()
        return low.endsWith(".mp4") || low.endsWith(".mkv") || low.endsWith(".webm") ||
            low.endsWith(".mov") || low.endsWith(".avi") || low.endsWith(".3gp")
    }

    fun isAudioAttachment(): Boolean {
        if (mimeType.startsWith("audio/", ignoreCase = true)) return true
        val low = name.lowercase()
        return low.endsWith(".mp3") || low.endsWith(".wav") || low.endsWith(".m4a") ||
            low.endsWith(".aac") || low.endsWith(".ogg") || low.endsWith(".opus") || low.endsWith(".flac")
    }
}

@Serializable
data class ChatMessage(
    val id: String,
    val role: String, // user, assistant, system
    val text: String,
    val timestampMs: Long = System.currentTimeMillis(),
    val workedDurationMs: Long = 0L,
    val stepsDone: Int = 0,
    val stepsTotal: Int = 0,
    val toolCalls: List<ToolCallRecord> = emptyList(),
    val artifactPath: String? = null,
    val artifactTitle: String? = null,
    val diffSummary: String? = null,
    val changedFiles: List<PendingReviewFile> = emptyList(),
    val attachmentLabels: List<String> = emptyList(),
    val attachments: List<MessageAttachment> = emptyList()
)

data class ComposerAttachment(
    val id: String,
    val name: String,
    val mimeType: String,
    val isImage: Boolean,
    val localPath: String,
    val textContent: String? = null,
    val stagedOnPc: Boolean = false,
    val pcLocalPath: String? = null
)

@Serializable
data class RemoteDraftAttachment(
    val id: String,
    val name: String,
    val mimeType: String = "image/jpeg",
    val isImage: Boolean = true,
    val thumbBase64: String = ""
)

enum class ComposerStatusKind(val labelEn: String, val labelVi: String) {
    READY("Ready", "Sẵn sàng"),
    THINKING("Thinking...", "Đang suy nghĩ..."),
    PLANNING("Planning...", "Đang lập kế hoạch..."),
    EXECUTING("Executing...", "Đang thực thi..."),
    REVIEW("Review", "Chờ duyệt"),
    FINISHED("Finished", "Hoàn thành"),
    SENDING("Sending...", "Đang gửi..."),
    SENT("Sent", "Đã gửi"),
    FAILED_TO_SEND("Failed to send", "Gửi thất bại"),
    WAITING_APPROVAL("Waiting approval", "Chờ xác nhận"),
    QUEUED("Queued", "Đang xếp hàng"),
    STOPPING("Stopping...", "Đang dừng..."),
    STOPPED("Stopped", "Đã dừng"),
    SYNCING("Syncing...", "Đang đồng bộ..."),
    RECONNECTING("Reconnecting...", "Đang kết nối lại..."),
    OFFLINE("Offline", "Ngoại tuyến"),
    ERROR("Error", "Lỗi")
}

data class ComposerStatusState(
    val kind: ComposerStatusKind = ComposerStatusKind.READY,
    val progressPercent: Int? = null,
    val detail: String = "",
    val canRetry: Boolean = false,
    val failedThreadId: String? = null,
    val failedPrompt: String? = null,
    val updatedAtMs: Long = System.currentTimeMillis()
) {
    fun shortLabel(): String = when (kind) {
        ComposerStatusKind.SENDING -> if (progressPercent != null) "Đang gửi... (${progressPercent.coerceIn(0, 100)}%)" else "Đang gửi..."
        else -> kind.labelVi
    }

    fun bilingualTitle(): String = when (kind) {
        ComposerStatusKind.SENDING -> if (progressPercent != null) "Sending... ($progressPercent%) / Đang gửi... ($progressPercent%)" else "Sending... / Đang gửi..."
        else -> "${kind.labelEn} / ${kind.labelVi}"
    }
}

data class UploadedAttachmentRef(
    val name: String,
    val mimeType: String,
    val sizeBytes: Long,
    val sha256: String,
    val localPath: String
)

@Serializable
data class ConversationThread(
    val id: String,
    val title: String,
    val projectName: String? = null,
    val deviceId: String = "cloud-drive", // "cloud-drive" or paired PC id
    val deviceLabel: String = "Cloud · Google Drive",
    val model: String = "gemini-4-neon",
    val effort: String = "xhigh",
    val permissionPreset: String = "REQUEST_REVIEW",
    val status: String = "IDLE", // NEEDS_YOU, RUNNING, UNREAD, IDLE
    val agentPhase: String = "ready", // ready, thinking, planning, executing, review, error
    val pinned: Boolean = false,
    val archived: Boolean = false,
    val updatedAtMs: Long = System.currentTimeMillis(),
    val runStartedAtMs: Long = 0L,
    val serverNowMs: Long = 0L,
    val liveFocus: String? = null,
    val isLiveNative: Boolean = false,
    val nativeConversationId: String? = null,
    val cliConversationId: String? = null,
    val sourceKind: String = "android", // "pc_native" or "android"
    val sidebarOrder: Int = 9999,
    val ageLabel: String? = null,
    val isSidebarActive: Boolean = false,
    val messages: List<ChatMessage> = emptyList(),
    val steps: List<StepItem> = emptyList(),
    val activities: List<ActivityItem> = emptyList(),
    val runningTasks: List<RunningTaskItem> = emptyList(),
    val pendingApproval: PendingApproval? = null
) {
    fun statusEnum(): ThreadStatus = runCatching { ThreadStatus.valueOf(status) }.getOrDefault(ThreadStatus.IDLE)
}

@Serializable
data class QueuedMessageItem(
    val id: String,
    val text: String,
    val source: String = "pc" // "pc" or "android"
)

@Serializable
data class ComposerLinkChip(
    val provider: String = "drive", // drive, github, web, mention
    val label: String,
    val url: String = ""
)

@Serializable
data class DriveSearchItem(
    val id: String,
    val name: String,
    val mimeType: String = "",
    val modifiedTime: String = "",
    val webViewLink: String = "",
    val isFolder: Boolean = false
)

@Serializable
data class LiveTimerState(
    val liveElapsedText: String = "",
    val liveElapsedMs: Long = 0L,
    val liveRunStartedAtMs: Long = 0L,
    val updatedAtMs: Long = 0L
)

@Serializable
data class PendingReviewFile(
    val name: String,
    val path: String,
    val fullPath: String = "",
    val status: String = "MODIFIED",
    val additions: Int = 0,
    val deletions: Int = 0
)

@Serializable
data class PendingReviewChanges(
    val hasAcceptAll: Boolean = false,
    val hasRejectAll: Boolean = false,
    val headerText: String = "",
    val projectName: String? = null,
    val files: List<PendingReviewFile> = emptyList(),
    val updatedAtMs: Long = 0L
)

@Serializable
data class ProjectModelPref(
    val model: String = "gemini-4-neon",
    val effort: String = "xhigh",
    val updatedAtMs: Long = 0L
)

@Serializable
data class LiveSyncedPrefs(
    val defaultModel: String = "gemini-4-neon",
    val defaultEffort: String = "xhigh",
    val permissionPreset: String = "TURBO",
    val selectedProject: String? = null,
    val activeConversationId: String? = null,
    val activeConversationTitle: String? = null,
    val projectModels: Map<String, ProjectModelPref> = emptyMap(),
    val updatedAtMs: Long = 0L,
    val updatedBy: String = "android"
)

@Serializable
data class DriveSyncFileRecord(
    val relPath: String,
    val driveFileId: String,
    val md5: String,
    val modifiedTime: String,
    val sizeBytes: Long = 0L,
    val modifiedBy: String = "windows"
)

data class StorageStats(
    val workspaceCacheBytes: Long = 0L,
    val snapshotBytes: Long = 0L,
    val manifestBytes: Long = 0L,
    val apkCacheBytes: Long = 0L,
    val cachedFileCount: Int = 0,
    val totalCloudFileCount: Int = 0,
    val dirtyFileCount: Int = 0
) {
    val totalDeviceBytes: Long get() = workspaceCacheBytes + snapshotBytes + manifestBytes + apkCacheBytes
}

@Serializable
data class ConflictRecord(
    val relPath: String,
    val conflictCopyPath: String,
    val remoteFileId: String,
    val remoteModifiedTime: String,
    val detectedAtMs: Long = System.currentTimeMillis()
)

@Serializable
data class DriveProjectManifest(
    val projectName: String,
    val driveFolderId: String,
    val lastSyncMs: Long,
    val remoteFileCount: Int = 0,
    val gitBranch: String? = null,
    val githubRepo: String? = null,
    val files: Map<String, DriveSyncFileRecord> = emptyMap(),
    val conflicts: List<ConflictRecord> = emptyList()
)

@Serializable
data class GitHubWorkflowRun(
    val id: Long,
    val name: String,
    val status: String, // queued, in_progress, completed
    val conclusion: String? = null, // success, failure, cancelled
    val headBranch: String = "",
    val commitMessage: String = "",
    val createdAt: String = "",
    val updatedAt: String = "",
    val htmlUrl: String = ""
)

@Serializable
data class GitHubReleaseAssetItem(
    val name: String,
    val downloadUrl: String,
    val sizeBytes: Long = 0L
)

@Serializable
data class GitHubReleaseSummary(
    val tagName: String,
    val name: String,
    val publishedAt: String,
    val htmlUrl: String,
    val assets: List<GitHubReleaseAssetItem> = emptyList()
)

@Serializable
data class CloudCommandResult(
    val id: String,
    val status: String,
    val project: String? = null,
    val deviceName: String = "",
    val exitCode: Int = 0,
    val output: String = "",
    val finishedAtIso: String = ""
)

@Serializable
data class AppSettings(
    val googleClientId: String = "1069291716509-pund56m34c8ssftp116jqh5m8adjsu5q.apps.googleusercontent.com",
    val googleClientSecret: String = "",
    val oauthRedirectMode: String = "ANDROID_OIDC", // ANDROID_OIDC (Reversed Client ID), PACKAGE_SCHEME, or LOOPBACK (Desktop)
    val driveRootFolderName: String = "AntigravityControl",
    val driveAccountEmail: String = "",
    val driveAccountName: String = "",
    val driveAccountPicture: String = "",
    val oidcSub: String = "",
    val oidcIdToken: String = "",
    val oidcEmailVerified: Boolean = false,
    val driveAccessToken: String = "",
    val driveRefreshToken: String = "",
    val driveTokenExpiryMs: Long = 0L,
    val hasCompletedWelcome: Boolean = false,
    val geminiApiKey: String = "",
    val defaultModel: String = "gemini-4-neon",
    val defaultEffort: String = "xhigh",
    val defaultPermission: String = "REQUEST_REVIEW",
    val requireBiometricForPc: Boolean = true,
    val redactLockScreenNotifications: Boolean = true,
    val autoSyncOnWifi: Boolean = true,
    val themeMode: String = "DARK",
    val logoStyle: String = "FULL_COLOR",
    val fontScale: Float = 0.88f,
    val pairedComputers: List<PairedComputer> = emptyList(),
    val githubRepo: String = "doanlongarx/antigravity-control",
    val githubToken: String = "",
    val autoCheckUpdates: Boolean = true,
    val pinQuotaNotification: Boolean = false,
    val showClaudeQuota: Boolean = false,
    val quotaRefreshIntervalSeconds: Int = 120,
    val lastQuotaPcHost: String = "",
    val lastQuotaPcPort: Int = 4810,
    val cloudFirstMinimalStorage: Boolean = true,
    val maxLocalCacheMb: Int = 15,
    val telegramBotToken: String = "",
    val telegramChatId: String = ""
) {
    fun isDriveSignedIn(): Boolean = driveRefreshToken.isNotBlank() || driveAccessToken.isNotBlank()
    fun isOidcSignedIn(): Boolean = oidcSub.isNotBlank() && isDriveSignedIn()
    fun hasGoogleAccount(): Boolean = isDriveSignedIn() || oidcSub.isNotBlank() || driveAccountEmail.isNotBlank()
}

@Serializable
data class ReleaseInfo(
    val tagName: String,
    val versionName: String,
    val title: String,
    val changelog: String,
    val apkName: String,
    val apkDownloadUrl: String,
    val apkSizeBytes: Long,
    val publishedAt: String,
    val htmlUrl: String
)

enum class UpdateStatus {
    IDLE,
    CHECKING,
    UP_TO_DATE,
    UPDATE_AVAILABLE,
    DOWNLOADING,
    READY_TO_INSTALL,
    NEEDS_INSTALL_PERMISSION,
    ERROR
}

data class UpdateState(
    val status: UpdateStatus = UpdateStatus.IDLE,
    val currentVersion: String = "1.0.0",
    val latestRelease: ReleaseInfo? = null,
    val downloadProgress: Float = 0f,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val downloadedApkPath: String? = null,
    val message: String? = null
)

@Serializable
data class QuotaBucket(
    val percentLeft: Int,
    val resetText: String = "",
    val resetIso: String = ""
)

@Serializable
data class QuotaAccount(
    val id: String,
    val email: String,
    val label: String = "",
    val source: String = "Độc lập",
    val plan: String? = null,
    val isActive: Boolean = false,
    val needsRelogin: Boolean = false,
    val geminiWeekly: QuotaBucket? = null,
    val gemini5h: QuotaBucket? = null,
    val claudeWeekly: QuotaBucket? = null,
    val claude5h: QuotaBucket? = null,
    val updatedAtIso: String = ""
)

data class RemoteQuotaSwitchSession(
    val sessionId: String,
    val targetEmail: String,
    val authUrl: String,
    val baseUrl: String = "",
    val token: String = "",
    val duoPcId: String? = null,
    val isSubmittingCode: Boolean = false,
    val errorMessage: String? = null
)

data class DiscoveredQuotaHost(
    val host: String,
    val port: Int,
    val deviceName: String,
    val accountCount: Int
)

@Serializable
data class AiModelOption(
    val id: String,
    val displayName: String,
    val provider: String = "gemini", // gemini, orchestrator, claude, gpt
    val isNew: Boolean = false,
    val defaultEffort: String = "high",
    val supportedEfforts: List<String> = listOf("low", "medium", "high"),
    val variantIds: Map<String, String> = emptyMap(),
    val cloudApiTier: String = "pro", // pro, flash, flash_lite
    val directApiModelId: String? = null
)

@Serializable
data class ModelCatalogSnapshot(
    val source: String = "builtin",
    val updatedAtIso: String = "",
    val latestReleaseModel: String = "gemini-helium",
    val models: List<AiModelOption> = emptyList(),
    val liveGeminiApiModels: List<String> = emptyList()
)
