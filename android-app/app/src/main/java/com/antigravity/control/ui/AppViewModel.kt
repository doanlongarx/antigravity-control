package com.antigravity.control.ui

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.browser.customtabs.CustomTabsIntent
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.antigravity.control.AntigravityApp
import com.antigravity.control.BuildConfig
import com.antigravity.control.data.ai.ApprovalDecision
import com.antigravity.control.data.github.GitHubFileChange
import com.antigravity.control.data.model.AppSettings
import com.antigravity.control.data.model.ChatMessage
import com.antigravity.control.data.model.ComposerAttachment
import com.antigravity.control.data.model.ComposerLinkChip
import com.antigravity.control.data.model.ComposerStatusKind
import com.antigravity.control.data.model.ComposerStatusState
import com.antigravity.control.data.model.ConflictRecord
import com.antigravity.control.data.model.ConversationThread
import com.antigravity.control.data.model.DiffFile
import com.antigravity.control.data.model.DiscoveredQuotaHost
import com.antigravity.control.data.model.DriveSearchItem
import com.antigravity.control.data.model.GitHubReleaseSummary
import com.antigravity.control.data.model.GitHubWorkflowRun
import com.antigravity.control.data.model.GroupByMode
import com.antigravity.control.data.model.LiveSyncedPrefs
import com.antigravity.control.data.model.LiveTimerState
import com.antigravity.control.data.model.MessageAttachment
import com.antigravity.control.data.model.ModelCatalogSnapshot
import com.antigravity.control.data.model.PairedComputer
import com.antigravity.control.data.model.PendingReviewChanges
import com.antigravity.control.data.model.PendingReviewFile
import com.antigravity.control.data.model.PermissionPreset
import com.antigravity.control.data.model.ProjectInfo
import com.antigravity.control.data.model.ProjectModelPref
import com.antigravity.control.data.model.QueuedMessageItem
import com.antigravity.control.data.model.QuotaAccount
import com.antigravity.control.data.model.RemoteDraftAttachment
import com.antigravity.control.data.model.RemoteQuotaSwitchSession
import com.antigravity.control.data.model.StepItem
import com.antigravity.control.data.model.StorageStats
import com.antigravity.control.data.model.ToolCallRecord
import com.antigravity.control.data.model.UpdateState
import com.antigravity.control.data.model.UpdateStatus
import com.antigravity.control.system.AppLogger
import com.antigravity.control.system.AppUpdateManager
import com.antigravity.control.system.NotificationHelper
import com.antigravity.control.system.NotificationReplyBus
import com.antigravity.control.system.QuotaWidgetProvider
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.WebSocket
import java.util.UUID

data class UiState(
    val selectedDeviceId: String = "all", // "all", "cloud-drive", or PC id
    val selectedProjectName: String? = null,
    val groupBy: GroupByMode = GroupByMode.STATUS,
    val onlyNeedsYou: Boolean = false,
    val showArchived: Boolean = false,
    val searchQuery: String = "",
    val projects: List<ProjectInfo> = emptyList(),
    val isSyncingDrive: Boolean = false,
    val isSigningInGoogle: Boolean = false,
    val syncStatusBanner: String? = null,
    val snackbarMessage: String? = null,
    val activeThreadId: String? = null,
    val currentDiffs: List<DiffFile> = emptyList(),
    val currentConflicts: List<ConflictRecord> = emptyList(),
    val isResolvingConflict: Boolean = false,
    val isPushingGitHub: Boolean = false,
    val isLoadingGitHubCi: Boolean = false,
    val githubRuns: List<GitHubWorkflowRun> = emptyList(),
    val githubReleases: List<GitHubReleaseSummary> = emptyList(),
    val terminalOutput: String = "",
    val terminalRunning: Boolean = false,
    val unlockedPcIds: Set<String> = emptySet(),
    val prefilledPrompt: String = "",
    val isRefreshingQuota: Boolean = false,
    val switchingQuotaEmail: String? = null,
    val remoteSwitchSession: RemoteQuotaSwitchSession? = null,
    val isScanningLaptops: Boolean = false,
    val discoveredQuotaHosts: List<DiscoveredQuotaHost> = emptyList(),
    val isRefreshingModels: Boolean = false,
    val storageStats: StorageStats = StorageStats(),
    val isCleaningCache: Boolean = false,
    val pendingAttachments: List<ComposerAttachment> = emptyList(),
    val remoteDraftAttachments: List<RemoteDraftAttachment> = emptyList(),
    val remoteLiveDraft: String? = null,
    val remoteLiveDraftCursorStart: Int = 0,
    val remoteLiveDraftCursorEnd: Int = 0,
    val remoteLiveDraftChips: List<ComposerLinkChip> = emptyList(),
    val remoteLiveDraftSeq: Long = 0L,
    val remoteLiveDraftClearSeq: Long = 0L,
    val driveSearchResults: List<DriveSearchItem> = emptyList(),
    val isSearchingDriveFiles: Boolean = false,
    val resolvedDriveLabels: Map<String, String> = emptyMap(),
    val queuedMessages: List<QueuedMessageItem> = emptyList(),
    val liveTimerState: LiveTimerState = LiveTimerState(),
    val serverClockOffsetMs: Long = 0L,
    val pendingReviewChanges: PendingReviewChanges = PendingReviewChanges(),
    val deliveryStatus: ComposerStatusState? = null,
    val finishedBadgeThreadIds: Set<String> = emptySet(),
    val stoppedBadgeThreadIds: Set<String> = emptySet(),
    val errorBadgeByThread: Map<String, String> = emptyMap(),
    val isSendingLogsTelegram: Boolean = false,
    val lastTelegramLogStatus: String? = null
)

class AppViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as AntigravityApp
    val settings: StateFlow<AppSettings> = app.prefs.settings
    val threads: StateFlow<List<ConversationThread>> = app.conversationStore.threads
    val quotaAccounts: StateFlow<List<QuotaAccount>> = app.quotaRepository.accounts
    val modelCatalog: StateFlow<ModelCatalogSnapshot> = app.modelCatalogManager.catalog

    private val _ui = MutableStateFlow(UiState())
    val ui: StateFlow<UiState> = _ui.asStateFlow()

    private val _updateState = MutableStateFlow(UpdateState(currentVersion = BuildConfig.VERSION_NAME))
    val updateState: StateFlow<UpdateState> = _updateState.asStateFlow()

    private val activeJobs = mutableMapOf<String, Job>()
    private val activeBridgeSockets = mutableMapOf<String, WebSocket>()
    private val activeBridgeRunIds = mutableMapOf<String, String>()
    private val pendingApprovals = mutableMapOf<String, CompletableDeferred<ApprovalDecision>>()
    private var liveMirrorSocket: WebSocket? = null
    private var liveMirrorPcId: String? = null
    private var liveMirrorReceivedOverLan = false
    private var lastLiveMirrorPacketMs = 0L
    private var lastSyncedPrefsMs = 0L
    private var syncedProjectModels: Map<String, ProjectModelPref> = emptyMap()
    private var lastSentDraftText: String? = null
    private var lastSentDraftCursorStart: Int = -1
    private var lastSentDraftCursorEnd: Int = -1
    private var lastSentDraftMs = 0L
    private var draftSendJob: Job? = null
    private var driveSearchJob: Job? = null
    private val pendingDriveResolveIds = mutableSetOf<String>()
    private var liveDrivePollerJob: Job? = null
    private var quotaRefreshLoopJob: Job? = null
    private var terminalSocket: WebSocket? = null
    private var terminalRunId: String? = null
    private var cloudCommandJob: Job? = null
    private var updateDownloadJob: Job? = null
    private var deliveryClearJob: Job? = null
    private val finishedResetJobs = mutableMapOf<String, Job>()
    private val stoppedResetJobs = mutableMapOf<String, Job>()
    private var lastFailedAttachments: List<ComposerAttachment> = emptyList()
    @Volatile private var reviewDismissedLockUntilMs: Long = 0L
    @Volatile private var lastAppliedReviewTimestampMs: Long = 0L
    @Volatile private var queuedActionLockUntilMs: Long = 0L
    @Volatile private var lastRemovedQueuedText: String? = null
    @Volatile private var lastRemovedQueuedItem: QueuedMessageItem? = null

    init {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                app.appUpdateManager.cleanupObsoleteApkCache(BuildConfig.VERSION_NAME)
                app.workspaceStorage.pruneRedundantSnapshots()
                val s = settings.value
                if (s.cloudFirstMinimalStorage) {
                    app.workspaceStorage.enforceCacheBudget(s.maxLocalCacheMb)
                }
            }
            refreshLocalProjects()
        }
        refreshPcHealth()
        observeNotificationDirectReplies()
        if (settings.value.autoCheckUpdates) {
            checkForUpdates(silent = true)
        }
        refreshQuotaAll(silent = true)
        refreshModelCatalog(silent = true)
        if (settings.value.isDriveSignedIn()) {
            viewModelScope.launch {
                runCatching { app.driveSyncManager.syncRegistryFast { refreshLocalProjects() } }
                // Auto-discover PC on the same LAN via user's private Drive heartbeat (zero manual QR needed!)
                val discoveredPcs = runCatching { app.driveSyncManager.discoverPcDevicesFast() }.getOrDefault(emptyList())
                if (discoveredPcs.isNotEmpty()) {
                    mergeDiscoveredComputers(discoveredPcs)
                    refreshPcHealth()
                }
            }
        }
        startLiveMirrorPoller()
        startPeriodicQuotaRefreshLoop()
    }

    private fun mergeDiscoveredComputers(discovered: List<PairedComputer>) {
        if (discovered.isEmpty()) return
        app.prefs.update { cur ->
            val byId = cur.pairedComputers
                .filterNot { it.id == "pc-prefs-1" && it.name == "Prefs-PC" }
                .associateBy { it.id }
                .toMutableMap()
            for (d in discovered) {
                if (d.id == "pc-prefs-1" && d.name == "Prefs-PC") continue
                val old = byId[d.id]
                byId[d.id] = d.copy(
                    token = d.token.ifBlank { old?.token.orEmpty() },
                    tunnelUrl = d.tunnelUrl ?: old?.tunnelUrl,
                    isOnline = old?.isOnline ?: d.isOnline,
                    isTailscaleActive = old?.isTailscaleActive ?: false,
                    isInternetTunnelActive = old?.isInternetTunnelActive ?: false
                )
            }
            cur.copy(pairedComputers = byId.values.toList())
        }
    }

    private fun mergeLiveNativeSessions(sessions: List<ConversationThread>, replaceOfficialSidebar: Boolean = false) {
        if (sessions.isEmpty()) return
        val hasSidebarSnapshot = replaceOfficialSidebar || sessions.any { it.sidebarOrder < 9999 }
        val incomingIds = sessions.map { it.id }.toSet()
        val deleteIds = mutableSetOf<String>()

        // Once real Antigravity PC sessions arrive, remove the initial demo seed thread
        app.conversationStore.threads.value
            .filter { it.projectName == "Demo-Cloud-Workspace" && it.title == "Khởi động Cloud-First Workspace" }
            .forEach { deleteIds.add(it.id) }

        // If PC sent an authoritative official sidebar snapshot, prune old unlisted pc_native sessions
        if (hasSidebarSnapshot && sessions.size >= 2) {
            app.conversationStore.threads.value
                .filter { it.isLiveNative && it.id !in incomingIds && it.status != "RUNNING" }
                .forEach { deleteIds.add(it.id) }
        }

        val nowMs = System.currentTimeMillis()
        val redactLock = settings.value.redactLockScreenNotifications
        val mergedList = sessions.map { incoming ->
            val existing = app.conversationStore.getById(incoming.id)
            val prevLastAssistantId = existing?.messages?.lastOrNull { it.role == "assistant" }?.id
            val newLastAssistant = incoming.messages.lastOrNull { it.role == "assistant" }

            // Detect newly completed Antigravity Zin "Worked" turn -> fire rich summary notification!
            if (newLastAssistant != null && newLastAssistant.text.isNotBlank()) {
                val dedupeKey = "${incoming.id}::${newLastAssistant.id}"
                val isFresh = (nowMs - newLastAssistant.timestampMs) <= 120_000L
                val isNewAssistantTurn = existing != null && newLastAssistant.id != prevLastAssistantId
                val justFinishedRun = existing?.status == "RUNNING" && incoming.status != "RUNNING"
                if (justFinishedRun) {
                    markThreadFinishedBriefly(incoming.id)
                }
                val hasWorkedSignal = newLastAssistant.workedDurationMs > 0L ||
                    newLastAssistant.toolCalls.isNotEmpty() ||
                    newLastAssistant.stepsTotal > 0 ||
                    justFinishedRun

                if (existing == null && !isFresh) {
                    // Historical message imported on startup: mark silently so it never spams
                    NotificationHelper.markWorkedNotified(app, dedupeKey)
                } else if ((isNewAssistantTurn || justFinishedRun || isFresh) && hasWorkedSignal) {
                    NotificationHelper.notifyWorkedCompleted(
                        context = app,
                        threadId = incoming.id,
                        messageId = newLastAssistant.id,
                        projectName = incoming.projectName,
                        threadTitle = incoming.title,
                        rawMarkdown = newLastAssistant.text,
                        workedDurationMs = newLastAssistant.workedDurationMs,
                        stepsDone = newLastAssistant.stepsDone,
                        stepsTotal = newLastAssistant.stepsTotal,
                        toolSummaries = newLastAssistant.toolCalls.map { it.summary },
                        redactOnLockScreen = redactLock
                    )
                }
            }

            val usePcPin = hasSidebarSnapshot || incoming.sidebarOrder < 9999 || incoming.pinned
            incoming.copy(
                pinned = if (usePcPin) incoming.pinned else (existing?.pinned ?: incoming.pinned),
                archived = existing?.archived ?: incoming.archived,
                sidebarOrder = if (incoming.sidebarOrder < 9999) incoming.sidebarOrder else (existing?.sidebarOrder ?: 9999),
                ageLabel = incoming.ageLabel ?: existing?.ageLabel,
                isSidebarActive = incoming.isSidebarActive,
                messages = if (incoming.messages.isNotEmpty()) incoming.messages else (existing?.messages ?: emptyList()),
                steps = if (incoming.steps.isNotEmpty()) incoming.steps else (existing?.steps ?: emptyList()),
                activities = if (incoming.activities.isNotEmpty()) incoming.activities else (existing?.activities ?: emptyList()),
                runningTasks = incoming.runningTasks,
                isLiveNative = true,
                sourceKind = "pc_native"
            )
        }
        app.conversationStore.batchMerge(mergedList, deleteIds)
    }

    fun startNewNativeConversation() {
        _ui.update { it.copy(activeThreadId = null) }
        val ws = liveMirrorSocket
        if (ws != null) {
            ws.send(app.desktopBridgeClient.buildNewConversationWsPayload())
            showMessage("Đã mở cuộc trò chuyện mới trên Antigravity zin")
            return
        }
        val onlineDuoPc = settings.value.pairedComputers.firstOrNull { it.isOnline && it.isDuoRelayActive }
        if (onlineDuoPc != null) {
            viewModelScope.launch(Dispatchers.IO) {
                app.duoRelayClient.sendEncryptedCommand(
                    onlineDuoPc,
                    buildJsonObject { put("type", "new_conversation") },
                    timeoutMs = 5000L
                )
            }
            showMessage("Đã gửi lệnh New Conversation qua DUO Relay")
        }
    }

    private fun connectLiveMirrorSocket(pc: PairedComputer, forceReconnect: Boolean = false) {
        if (!forceReconnect && liveMirrorPcId == pc.id && liveMirrorSocket != null) return
        liveMirrorSocket?.close(1000, "Reconnect")
        liveMirrorPcId = pc.id
        lastLiveMirrorPacketMs = System.currentTimeMillis()
        liveMirrorSocket = app.desktopBridgeClient.connectLiveMirror(
            pc = pc,
            onSnapshot = { list ->
                lastLiveMirrorPacketMs = System.currentTimeMillis()
                if (list.isNotEmpty()) liveMirrorReceivedOverLan = true
                mergeLiveNativeSessions(list, replaceOfficialSidebar = true)
            },
            onSessionUpdate = { session ->
                lastLiveMirrorPacketMs = System.currentTimeMillis()
                liveMirrorReceivedOverLan = true
                mergeLiveNativeSessions(listOf(session))
            },
            onPrefsUpdate = { remotePrefs ->
                lastLiveMirrorPacketMs = System.currentTimeMillis()
                applyRemoteLivePrefs(remotePrefs)
            },
            onLiveDraftUpdate = { draftText, cStart, cEnd, chips, source ->
                lastLiveMirrorPacketMs = System.currentTimeMillis()
                applyRemoteLiveDraft(draftText, cStart, cEnd, chips, source)
            },
            onLiveDraftCleared = {
                lastLiveMirrorPacketMs = System.currentTimeMillis()
                forceClearComposerFromPc()
            },
            onLiveDraftAttachmentsUpdate = { atts ->
                lastLiveMirrorPacketMs = System.currentTimeMillis()
                _ui.update { it.copy(remoteDraftAttachments = atts) }
            },
            onQueuedMessagesUpdate = { queued ->
                val now = System.currentTimeMillis()
                lastLiveMirrorPacketMs = now
                // Anti-resurrection lock: never re-display a queued item right after Edit/Delete/Send now!
                val filtered = if (now < queuedActionLockUntilMs && !lastRemovedQueuedText.isNullOrBlank()) {
                    queued.filterNot { it.text.trim() == lastRemovedQueuedText?.trim() }
                } else queued
                _ui.update { it.copy(queuedMessages = filtered) }
                // If PC just queued the exact text sitting in our composer (user hit Enter on Antigravity Zin), clear Android composer too!
                val pending = lastSentDraftText?.trim().orEmpty()
                if (pending.isNotEmpty() && filtered.any { it.text.trim() == pending }) {
                    forceClearComposerFromPc()
                }
            },
            onQueuedMessageAck = { action, _, _, ok, error ->
                if (!ok) {
                    val restoreItem = lastRemovedQueuedItem
                    queuedActionLockUntilMs = 0L
                    lastRemovedQueuedText = null
                    lastRemovedQueuedItem = null
                    if (restoreItem != null) {
                        _ui.update { cur ->
                            if (cur.queuedMessages.any { it.text.trim() == restoreItem.text.trim() }) cur
                            else cur.copy(queuedMessages = listOf(restoreItem) + cur.queuedMessages)
                        }
                    }
                    val label = when (action) {
                        "edit" -> "thu hồi để sửa"
                        "send_now" -> "gửi ngay"
                        else -> "xóa"
                    }
                    showMessage("Không thể $label lệnh trên Antigravity Zin (${error ?: "không rõ lỗi"})")
                }
            },
            onLiveTimerUpdate = { timer, serverNow ->
                lastLiveMirrorPacketMs = System.currentTimeMillis()
                val offset = if (serverNow > 0L) serverNow - System.currentTimeMillis() else _ui.value.serverClockOffsetMs
                _ui.update { it.copy(liveTimerState = timer, serverClockOffsetMs = offset) }
            },
            onServerClockSample = { serverNow ->
                if (serverNow > 0L) {
                    _ui.update { it.copy(serverClockOffsetMs = serverNow - System.currentTimeMillis()) }
                }
            },
            onPendingChangesUpdate = { pending ->
                val now = System.currentTimeMillis()
                lastLiveMirrorPacketMs = now
                val hasItems = pending.hasAcceptAll || pending.hasRejectAll || pending.files.isNotEmpty()
                // Anti-flicker lock: drop stale polling re-emissions right after Accept all / Reject all!
                if (hasItems && now < reviewDismissedLockUntilMs) return@connectLiveMirror
                // Drop out-of-order older snapshots
                if (pending.updatedAtMs > 0L && pending.updatedAtMs < lastAppliedReviewTimestampMs) return@connectLiveMirror
                if (pending.updatedAtMs > 0L) lastAppliedReviewTimestampMs = pending.updatedAtMs
                _ui.update { cur ->
                    val curP = cur.pendingReviewChanges
                    if (curP.hasAcceptAll == pending.hasAcceptAll &&
                        curP.hasRejectAll == pending.hasRejectAll &&
                        curP.headerText == pending.headerText &&
                        curP.files == pending.files
                    ) cur
                    else cur.copy(pendingReviewChanges = pending)
                }
            },
            onQuotaUpdate = { rawQuotaJson ->
                val remoteInterval = app.quotaRepository.ingestQuotaSnapshotJson(rawQuotaJson)
                if (remoteInterval != null && remoteInterval >= 30 && remoteInterval != settings.value.quotaRefreshIntervalSeconds) {
                    app.prefs.update { it.copy(quotaRefreshIntervalSeconds = remoteInterval) }
                    startPeriodicQuotaRefreshLoop()
                }
                syncQuotaSurfaces()
            },
            onClosed = {
                if (liveMirrorPcId == pc.id) {
                    liveMirrorSocket = null
                    liveMirrorPcId = null
                    liveMirrorReceivedOverLan = false
                    // Clear stale running timer & schedule immediate health/reconnect check so UI never stays frozen on old "Đang thực thi..."
                    _ui.update { it.copy(liveTimerState = LiveTimerState()) }
                    viewModelScope.launch {
                        kotlinx.coroutines.delay(1500L)
                        if (liveMirrorSocket == null) {
                            refreshPcHealth()
                        }
                    }
                }
            }
        )
    }

    /**
     * Called from MainActivity.onResume() so returning from sleep/background immediately restores
     * low-latency LAN WebSocket without waiting for any polling timer!
     */
    fun onAppForegrounded() {
        val onlinePc = settings.value.pairedComputers.firstOrNull { it.isOnline && !it.isDuoRelayActive }
        if (onlinePc != null) {
            val stale = liveMirrorSocket == null || (System.currentTimeMillis() - lastLiveMirrorPacketMs) > 25_000L
            if (stale) {
                connectLiveMirrorSocket(onlinePc, forceReconnect = true)
            } else {
                // Request immediate lightweight resync over existing WS
                liveMirrorSocket?.send("""{"type":"subscribe_live"}""")
            }
            val activeId = _ui.value.activeThreadId
            if (!activeId.isNullOrBlank()) {
                val active = app.conversationStore.getById(activeId)
                if (active?.isLiveNative == true) {
                    viewModelScope.launch {
                        app.desktopBridgeClient.fetchNativeSessionDetail(onlinePc, active.nativeConversationId ?: active.id)
                            ?.let { mergeLiveNativeSessions(listOf(it)) }
                    }
                }
            }
        } else {
            refreshPcHealth()
        }
    }

    private fun applyRemoteLivePrefs(remote: LiveSyncedPrefs) {
        val isAuthoritativePc = remote.updatedBy == "pc_native"
        if (!isAuthoritativePc && remote.updatedAtMs <= lastSyncedPrefsMs) return
        lastSyncedPrefsMs = maxOf(lastSyncedPrefsMs, remote.updatedAtMs, System.currentTimeMillis() - 1L)

        // Merge per-project/conversation AI model map
        if (remote.projectModels.isNotEmpty()) {
            val merged = syncedProjectModels.toMutableMap()
            remote.projectModels.forEach { (k, v) ->
                val prev = merged[k]
                if (isAuthoritativePc || prev == null || v.updatedAtMs >= prev.updatedAtMs) {
                    merged[k] = v
                }
            }
            syncedProjectModels = merged
            // Update every thread whose project or title matches a synced entry!
            merged.forEach { (scopeKey, pref) ->
                val matches = app.conversationStore.threads.value.filter { t ->
                    t.projectName.equals(scopeKey, ignoreCase = true) ||
                        t.title.equals(scopeKey, ignoreCase = true)
                }
                matches.forEach { t ->
                    if (t.model != pref.model || t.effort != pref.effort) {
                        app.conversationStore.updateById(t.id) { cur ->
                            cur.copy(model = pref.model, effort = pref.effort)
                        }
                    }
                }
            }
        }

        val nextModel = remote.defaultModel.ifBlank { settings.value.defaultModel }
        val nextEffort = remote.defaultEffort.ifBlank { settings.value.defaultEffort }
        val nextPerm = remote.permissionPreset.ifBlank { settings.value.defaultPermission }

        app.prefs.update { cur ->
            cur.copy(
                defaultModel = nextModel,
                defaultEffort = nextEffort,
                defaultPermission = nextPerm
            )
        }
        val activeTid = _ui.value.activeThreadId
        if (!activeTid.isNullOrBlank()) {
            app.conversationStore.updateById(activeTid) { cur ->
                cur.copy(
                    model = nextModel,
                    effort = nextEffort,
                    permissionPreset = nextPerm
                )
            }
        }
        if (!remote.activeConversationTitle.isNullOrBlank()) {
            val targetTitle = remote.activeConversationTitle.trim()
            app.conversationStore.threads.value
                .filter { it.title.equals(targetTitle, ignoreCase = true) }
                .forEach { t ->
                    if (t.model != nextModel || t.effort != nextEffort || t.permissionPreset != nextPerm) {
                        app.conversationStore.updateById(t.id) { cur ->
                            cur.copy(model = nextModel, effort = nextEffort, permissionPreset = nextPerm)
                        }
                    }
                }
        }
        if (!remote.selectedProject.isNullOrBlank() &&
            _ui.value.projects.any { it.name.equals(remote.selectedProject, ignoreCase = true) }
        ) {
            _ui.update { it.copy(selectedProjectName = remote.selectedProject) }
        }
    }

    fun selectGlobalOrProjectModel(projectName: String?, model: String, effort: String) {
        app.prefs.update { it.copy(defaultModel = model, defaultEffort = effort) }
        val now = System.currentTimeMillis()
        val projKey = projectName?.trim()?.takeIf { it.isNotBlank() }
        if (projKey != null) {
            syncedProjectModels = syncedProjectModels + (projKey to ProjectModelPref(model = model, effort = effort, updatedAtMs = now))
            app.conversationStore.threads.value
                .filter { it.projectName.equals(projKey, ignoreCase = true) }
                .forEach { t ->
                    app.conversationStore.updateById(t.id) { cur ->
                        cur.copy(model = model, effort = effort)
                    }
                }
        }
        val activeTid = _ui.value.activeThreadId
        if (!activeTid.isNullOrBlank()) {
            app.conversationStore.updateById(activeTid) { cur ->
                cur.copy(model = model, effort = effort)
            }
        }
        broadcastLocalPrefsChange(model = model, effort = effort, project = projKey ?: _ui.value.selectedProjectName)
    }

    private fun broadcastLocalPrefsChange(
        model: String = settings.value.defaultModel,
        effort: String = settings.value.defaultEffort,
        permission: String = settings.value.defaultPermission,
        project: String? = _ui.value.selectedProjectName,
        conversationId: String? = _ui.value.activeThreadId,
        conversationTitle: String? = _ui.value.activeThreadId?.let { app.conversationStore.getById(it)?.title }
    ) {
        val now = System.currentTimeMillis()
        lastSyncedPrefsMs = now
        val nextMap = syncedProjectModels.toMutableMap()
        if (!project.isNullOrBlank()) {
            nextMap[project.trim()] = ProjectModelPref(model = model, effort = effort, updatedAtMs = now)
        }
        if (!conversationTitle.isNullOrBlank()) {
            nextMap[conversationTitle.trim()] = ProjectModelPref(model = model, effort = effort, updatedAtMs = now)
        }
        syncedProjectModels = nextMap
        val payload = LiveSyncedPrefs(
            defaultModel = model,
            defaultEffort = effort,
            permissionPreset = permission,
            selectedProject = project,
            activeConversationId = conversationId,
            activeConversationTitle = conversationTitle,
            projectModels = nextMap,
            updatedAtMs = now,
            updatedBy = "android"
        )
        liveMirrorSocket?.send(app.desktopBridgeClient.buildSyncPrefsWsPayload(payload))
        viewModelScope.launch(Dispatchers.IO) {
            val onlinePc = settings.value.pairedComputers.firstOrNull { it.isOnline }
            if (onlinePc != null && liveMirrorSocket == null) {
                if (!onlinePc.isDuoRelayActive) {
                    app.desktopBridgeClient.postLivePrefs(onlinePc, payload)
                } else {
                    app.duoRelayClient.sendEncryptedCommand(
                        onlinePc,
                        buildJsonObject {
                            put("type", "live_prefs")
                            put("prefs", buildJsonObject {
                                put("defaultModel", payload.defaultModel)
                                put("defaultEffort", payload.defaultEffort)
                                put("permissionPreset", payload.permissionPreset)
                                if (!payload.selectedProject.isNullOrBlank()) put("selectedProject", payload.selectedProject)
                                if (!payload.activeConversationId.isNullOrBlank()) put("activeConversationId", payload.activeConversationId)
                                if (!payload.activeConversationTitle.isNullOrBlank()) put("activeConversationTitle", payload.activeConversationTitle)
                                put("updatedAtMs", payload.updatedAtMs)
                                put("updatedBy", "android")
                            })
                        },
                        timeoutMs = 5000L
                    )
                }
            }
            if (settings.value.isDriveSignedIn()) {
                app.driveSyncManager.pushLivePrefs(payload)
            }
        }
    }

    private fun forceClearComposerFromPc() {
        lastSentDraftText = ""
        lastSentDraftCursorStart = 0
        lastSentDraftCursorEnd = 0
        lastSentDraftMs = 0L
        draftSendJob?.cancel()
        _ui.update { cur ->
            cur.copy(
                remoteLiveDraft = "",
                remoteLiveDraftCursorStart = 0,
                remoteLiveDraftCursorEnd = 0,
                remoteLiveDraftChips = emptyList(),
                remoteLiveDraftSeq = cur.remoteLiveDraftSeq + 1L,
                remoteLiveDraftClearSeq = cur.remoteLiveDraftClearSeq + 1L
            )
        }
    }

    private fun applyRemoteLiveDraft(
        text: String,
        cursorStart: Int,
        cursorEnd: Int,
        chips: List<ComposerLinkChip> = emptyList(),
        source: String
    ) {
        if (source == "android") return
        val now = System.currentTimeMillis()
        // HARD ANTI-OVERWRITE GUARD: never let stale PC drafts overwrite active Android typing or Vietnamese IME!
        if ((now - lastSentDraftMs) < 2600L) return
        val cStart = cursorStart.coerceIn(0, text.length)
        val cEnd = cursorEnd.coerceIn(cStart, text.length)
        _ui.update { cur ->
            if (cur.remoteLiveDraft == text &&
                cur.remoteLiveDraftCursorStart == cStart &&
                cur.remoteLiveDraftCursorEnd == cEnd &&
                cur.remoteLiveDraftChips == chips
            ) cur
            else cur.copy(
                remoteLiveDraft = text,
                remoteLiveDraftCursorStart = cStart,
                remoteLiveDraftCursorEnd = cEnd,
                remoteLiveDraftChips = chips,
                remoteLiveDraftSeq = cur.remoteLiveDraftSeq + 1L
            )
        }
        resolveDriveLinksInText(text)
    }

    fun searchDriveFilesForComposer(query: String) {
        driveSearchJob?.cancel()
        driveSearchJob = viewModelScope.launch {
            _ui.update { it.copy(isSearchingDriveFiles = true) }
            kotlinx.coroutines.delay(180L)
            val onlinePc = settings.value.pairedComputers.firstOrNull { it.isOnline && !it.isDuoRelayActive }
            val results = runCatching {
                val fromPc = if (onlinePc != null) app.desktopBridgeClient.searchDriveFiles(onlinePc, query, 25) else emptyList()
                if (fromPc.isNotEmpty()) fromPc
                else if (settings.value.isDriveSignedIn()) app.googleDriveApi.searchRecentOrByName(query, 25)
                else emptyList()
            }.getOrDefault(emptyList())
            val labelUpdates = results.associate { it.id to it.name }
            _ui.update { cur ->
                cur.copy(
                    driveSearchResults = results,
                    isSearchingDriveFiles = false,
                    resolvedDriveLabels = cur.resolvedDriveLabels + labelUpdates
                )
            }
        }
    }

    fun resolveDriveLinksInText(text: String) {
        val driveIdRegex = Regex("https?://drive\\.google\\.com/(?:file/d/|drive/(?:u/\\d+/)?folders/)([a-zA-Z0-9_-]{10,})")
        val ids = driveIdRegex.findAll(text).map { it.groupValues[1] }.distinct().toList()
        if (ids.isEmpty()) return
        val existing = _ui.value.resolvedDriveLabels
        val missing = ids.filter { it !in existing && pendingDriveResolveIds.add(it) }
        if (missing.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            val onlinePc = settings.value.pairedComputers.firstOrNull { it.isOnline && !it.isDuoRelayActive }
            val resolved = mutableMapOf<String, String>()
            for (fid in missing) {
                runCatching {
                    val meta = (if (onlinePc != null) app.desktopBridgeClient.fetchDriveFileMeta(onlinePc, fid) else null)
                        ?: if (settings.value.isDriveSignedIn()) app.googleDriveApi.getFileMetadata(fid) else null
                    if (meta != null && meta.name.isNotBlank()) {
                        resolved[fid] = meta.name
                    }
                }
                pendingDriveResolveIds.remove(fid)
            }
            if (resolved.isNotEmpty()) {
                _ui.update { cur -> cur.copy(resolvedDriveLabels = cur.resolvedDriveLabels + resolved) }
            }
        }
    }

    fun handleQueuedMessageAction(action: String, index: Int, item: QueuedMessageItem, onEditRestore: (String) -> Unit = {}) {
        queuedActionLockUntilMs = System.currentTimeMillis() + 3000L
        lastRemovedQueuedText = item.text
        lastRemovedQueuedItem = item
        // Remove optimistically on Android immediately so UI responds in 1 frame
        if (action == "delete" || action == "edit" || action == "send_now") {
            _ui.update { cur -> cur.copy(queuedMessages = cur.queuedMessages.filterIndexed { i, _ -> i != index }) }
        }
        val ws = liveMirrorSocket
        if (ws != null && item.source == "pc") {
            ws.send(app.desktopBridgeClient.buildQueuedMessageActionWsPayload(action, index, item.text))
        }
        // On Edit: restore silently into Android composer (do NOT blast set_draft BEFORE PC clicks Edit!)
        if (action == "edit") {
            onEditRestore(item.text)
        }
    }

    fun finalizeClearReviewDock() {
        reviewDismissedLockUntilMs = System.currentTimeMillis() + 6000L
        lastAppliedReviewTimestampMs = System.currentTimeMillis()
        _ui.update { it.copy(pendingReviewChanges = PendingReviewChanges(), currentDiffs = emptyList()) }
    }

    fun sendReviewChangesAction(action: String, projectName: String?, clearLocalImmediately: Boolean = true) {
        val isResolveAll = action == "accept_all" || action == "reject_all"
        if (isResolveAll) {
            // Immediately lock out stale PC polls & out-of-order snapshots (single pass, zero flicker!)
            reviewDismissedLockUntilMs = System.currentTimeMillis() + 6000L
            lastAppliedReviewTimestampMs = System.currentTimeMillis()
        }
        val ws = liveMirrorSocket
        if (ws != null) {
            val sent = ws.send(app.desktopBridgeClient.buildReviewChangesActionWsPayload(action, projectName))
            if (sent) {
                if (clearLocalImmediately) {
                    _ui.update { it.copy(pendingReviewChanges = PendingReviewChanges(), currentDiffs = emptyList()) }
                }
                showMessage(if (action == "accept_all") "Đã gửi Accept all trực tiếp lên Antigravity zin!" else "Đã gửi Reject all lên Antigravity zin!")
                return
            } else {
                // Socket already dead/closing — drop stale reference and fall through to DUO / refresh!
                liveMirrorSocket = null
                liveMirrorPcId = null
                liveMirrorReceivedOverLan = false
                refreshPcHealth()
            }
        }
        val onlineDuoPc = settings.value.pairedComputers.firstOrNull { it.isOnline && it.isDuoRelayActive }
        if (onlineDuoPc != null) {
            if (clearLocalImmediately) {
                _ui.update { it.copy(pendingReviewChanges = PendingReviewChanges(), currentDiffs = emptyList()) }
            }
            viewModelScope.launch {
                val res = app.duoRelayClient.sendEncryptedCommand(
                    onlineDuoPc,
                    buildJsonObject {
                        put("type", "review_changes_action")
                        put("action", action)
                        if (!projectName.isNullOrBlank()) put("project", projectName)
                    },
                    timeoutMs = 8000L
                )
                if (res != null && res["ok"]?.jsonPrimitive?.content == "true") {
                    showMessage(if (action == "accept_all") "Đã gửi Accept all qua DUO Internet Relay!" else "Đã gửi Reject all qua DUO Internet Relay!")
                } else {
                    if (isResolveAll) {
                        // Dismiss stale Accept all / Reject all panel when Antigravity zin already cleared it or PC disconnected!
                        finalizeClearReviewDock()
                    }
                    val reason = runCatching { res?.get("error")?.jsonPrimitive?.content }.getOrNull().orEmpty()
                    val label = if (action == "accept_all") "Accept all" else "Reject all"
                    showMessage(
                        when {
                            res == null -> "Mất kết nối tới PC — đã ẩn bảng $label cũ và đang kiểm tra lại kết nối…"
                            reason.contains("not_found", ignoreCase = true) -> "Antigravity zin đã xử lý xong (không còn nút $label) — đã đồng bộ!"
                            else -> "Không tìm thấy nút $label trên Antigravity zin — đã đóng bảng chờ."
                        }
                    )
                    if (res == null) refreshPcHealth()
                }
            }
            return
        }
        // Fallback for local/Cloud mode when PC is offline
        if (!projectName.isNullOrBlank()) {
            if (action == "accept_all") {
                pushProjectToDrive(projectName)
                if (clearLocalImmediately) {
                    _ui.update { it.copy(currentDiffs = emptyList(), pendingReviewChanges = PendingReviewChanges()) }
                }
            } else if (action == "reject_all") {
                val diffs = _ui.value.currentDiffs
                diffs.forEach { d -> runCatching { app.workspaceStorage.revertFile(projectName, d.path) } }
                refreshLocalProjects()
                if (clearLocalImmediately) {
                    _ui.update { it.copy(currentDiffs = emptyList(), pendingReviewChanges = PendingReviewChanges()) }
                }
                showMessage("Đã hoàn tác toàn bộ thay đổi cục bộ ($projectName)")
            }
        }
    }

    fun broadcastLiveDraft(
        text: String,
        cursorStart: Int = text.length,
        cursorEnd: Int = cursorStart,
        project: String? = _ui.value.selectedProjectName
    ) {
        val cStart = cursorStart.coerceIn(0, text.length)
        val cEnd = cursorEnd.coerceIn(cStart, text.length)
        if (text == _ui.value.remoteLiveDraft &&
            cStart == _ui.value.remoteLiveDraftCursorStart &&
            cEnd == _ui.value.remoteLiveDraftCursorEnd &&
            (System.currentTimeMillis() - lastSentDraftMs) < 400L
        ) return
        lastSentDraftText = text
        lastSentDraftCursorStart = cStart
        lastSentDraftCursorEnd = cEnd
        lastSentDraftMs = System.currentTimeMillis()
        resolveDriveLinksInText(text)
        // Convert rich @[label](https://drive.google.com/...) into raw URL for Antigravity zin clipboard paste auto-chip!
        val textForPc = text.replace(
            Regex("@\\[[^\\]]+\\]\\((https?://(?:drive|docs)\\.google\\.com/[^)]+)\\)"),
            "$1"
        )
        val ws = liveMirrorSocket
        if (ws != null) {
            ws.send(app.desktopBridgeClient.buildLiveDraftWsPayload(textForPc, cStart, cEnd, project))
            return
        }
        // Fallback over DUO encrypted Internet Relay when off LAN (fast 180ms debounce)
        val onlinePc = settings.value.pairedComputers.firstOrNull { it.isOnline && it.isDuoRelayActive } ?: return
        draftSendJob?.cancel()
        draftSendJob = viewModelScope.launch(Dispatchers.IO) {
            kotlinx.coroutines.delay(180L)
            app.duoRelayClient.sendEncryptedCommand(
                onlinePc,
                buildJsonObject {
                    put("type", "live_draft")
                    put("text", textForPc.take(8000))
                    put("cursorStart", cStart)
                    put("cursorEnd", cEnd)
                    if (!project.isNullOrBlank()) put("project", project)
                },
                timeoutMs = 3000L
            )
        }
    }

    private fun startLiveMirrorPoller() {
        liveDrivePollerJob?.cancel()
        liveDrivePollerJob = viewModelScope.launch(Dispatchers.IO) {
            kotlinx.coroutines.delay(500L)
            var ticks = 0
            while (true) {
                ticks++
                runCatching {
                    // Refresh Drive PC heartbeat periodically when WS is disconnected
                    if (ticks % 10 == 0 && liveMirrorSocket == null && settings.value.isDriveSignedIn()) {
                        val discovered = app.driveSyncManager.discoverPcDevicesFast()
                        if (discovered.isNotEmpty()) {
                            mergeDiscoveredComputers(discovered)
                            refreshPcHealth()
                        }
                    }
                    val onlinePc = settings.value.pairedComputers.firstOrNull { it.isOnline && !it.isDuoRelayActive }
                    if (onlinePc != null && liveMirrorSocket == null) {
                        connectLiveMirrorSocket(onlinePc)
                        val fetched = app.desktopBridgeClient.fetchNativeSessions(onlinePc)
                        if (fetched.isNotEmpty()) {
                            liveMirrorReceivedOverLan = true
                            mergeLiveNativeSessions(fetched, replaceOfficialSidebar = true)
                        }
                    } else if (onlinePc == null && ticks % 3 == 0) {
                        // Fast LAN probe when PC just came back online (every ~4.5s)
                        refreshPcHealth()
                    }
                    if (!liveMirrorReceivedOverLan && ticks % 3 == 0 && settings.value.isDriveSignedIn()) {
                        // 4G / Cloud Live Mirror polling from Google Drive `live_sessions/` (every ~4.5s)
                        val fromDrive = app.driveSyncManager.pullNativeLiveSessions()
                        mergeLiveNativeSessions(fromDrive)
                        val remotePrefs = app.driveSyncManager.pullLivePrefs()
                        if (remotePrefs != null) applyRemoteLivePrefs(remotePrefs)
                    }
                }
                kotlinx.coroutines.delay(1500L)
            }
        }
    }

    override fun onCleared() {
        liveDrivePollerJob?.cancel()
        quotaRefreshLoopJob?.cancel()
        liveMirrorSocket?.close(1000, "ViewModel cleared")
        liveMirrorSocket = null
        super.onCleared()
    }

    private fun observeNotificationDirectReplies() {
        viewModelScope.launch {
            NotificationReplyBus.replies.collect { reply ->
                val pending = pendingApprovals[reply.threadId]
                if (pending != null) {
                    val approved = !reply.text.lowercase().startsWith("từ chối") &&
                        !reply.text.lowercase().startsWith("deny")
                    resolveApproval(reply.threadId, ApprovalDecision(approved = approved, instruction = reply.text))
                } else {
                    sendMessageInThread(reply.threadId, reply.text)
                }
            }
        }
    }

    fun sendBundledErrorsToTelegram(errorsOnly: Boolean = true) {
        if (_ui.value.isSendingLogsTelegram) return
        viewModelScope.launch {
            _ui.update { it.copy(isSendingLogsTelegram = true, lastTelegramLogStatus = "Đang gộp toàn bộ log lỗi & gửi về Telegram…") }
            val onlinePc = settings.value.pairedComputers.firstOrNull { it.isOnline }
            val res = AppLogger.sendBundledErrorsToTelegram(
                httpClient = app.httpClient,
                settings = settings.value,
                onlinePc = onlinePc,
                duoRelayClient = app.duoRelayClient,
                errorsOnly = errorsOnly
            )
            val statusText = if (res.ok) "✓ ${res.message}" else "⚠️ ${res.error}"
            _ui.update { it.copy(isSendingLogsTelegram = false, lastTelegramLogStatus = statusText) }
            showMessage(statusText)
        }
    }

    fun clearAppLogs() {
        AppLogger.clear()
        _ui.update { it.copy(lastTelegramLogStatus = "Đã xóa sạch nhật ký.") }
        showMessage("Đã xóa nhật ký lỗi.")
    }

    fun showMessage(msg: String) {
        if (msg.contains("Lỗi", ignoreCase = true) || msg.contains("⚠️")) {
            AppLogger.warn("UI", msg)
        }
        _ui.update { it.copy(snackbarMessage = msg) }
    }

    fun clearMessage() {
        _ui.update { it.copy(snackbarMessage = null) }
    }

    fun setSearchQuery(q: String) = _ui.update { it.copy(searchQuery = q) }
    fun setGroupBy(mode: GroupByMode) = _ui.update { it.copy(groupBy = mode) }
    fun setOnlyNeedsYou(v: Boolean) = _ui.update { it.copy(onlyNeedsYou = v) }
    fun setShowArchived(v: Boolean) = _ui.update { it.copy(showArchived = v) }
    fun setSelectedDevice(id: String) = _ui.update { it.copy(selectedDeviceId = id) }
    fun setSelectedProject(name: String?) {
        val changed = _ui.value.selectedProjectName != name
        _ui.update { it.copy(selectedProjectName = name) }
        if (changed) broadcastLocalPrefsChange(project = name)
    }
    fun setActiveThread(id: String?) {
        _ui.update { it.copy(activeThreadId = id) }
        if (id != null) {
            val target = app.conversationStore.getById(id)
            app.conversationStore.updateById(id) { t ->
                if (t.status == "UNREAD") t.copy(status = "IDLE") else t
            }
            if (target != null) {
                liveMirrorSocket?.send(
                    app.desktopBridgeClient.buildFocusConversationWsPayload(
                        conversationId = target.nativeConversationId ?: target.id,
                        title = target.title,
                        project = target.projectName
                    )
                )
                // Immediately load full transcript from PC if user opened a lightweight sidebar conversation
                if (target.isLiveNative && target.messages.isEmpty()) {
                    val onlinePc = settings.value.pairedComputers.firstOrNull { it.isOnline && !it.isDuoRelayActive }
                    if (onlinePc != null) {
                        viewModelScope.launch {
                            app.desktopBridgeClient.fetchNativeSessionDetail(onlinePc, target.nativeConversationId ?: target.id)
                                ?.let { mergeLiveNativeSessions(listOf(it)) }
                        }
                    }
                }
                broadcastLocalPrefsChange(
                    project = target.projectName ?: _ui.value.selectedProjectName,
                    conversationId = target.nativeConversationId ?: target.id,
                    conversationTitle = target.title
                )
            }
        }
    }

    fun markPcUnlocked(pcId: String) {
        _ui.update { it.copy(unlockedPcIds = it.unlockedPcIds + pcId) }
    }

    fun setPrefilledPrompt(text: String) {
        _ui.update { it.copy(prefilledPrompt = text) }
    }

    fun refreshLocalProjects() {
        viewModelScope.launch(Dispatchers.IO) {
            val rawList = app.workspaceStorage.listProjects()
            val hasRealProjects = rawList.any { it.name != "Demo-Cloud-Workspace" }
            val list = if (hasRealProjects) {
                rawList.filterNot { it.name == "Demo-Cloud-Workspace" }
            } else {
                rawList
            }
            _ui.update { state ->
                val curSel = state.selectedProjectName
                val nextSel = when {
                    curSel != null && list.any { it.name == curSel } -> curSel
                    else -> list.firstOrNull()?.name
                }
                state.copy(
                    projects = list,
                    selectedProjectName = nextSel,
                    storageStats = app.workspaceStorage.computeStorageStats()
                )
            }
        }
    }

    fun refreshStorageStats() {
        viewModelScope.launch(Dispatchers.IO) {
            val stats = app.workspaceStorage.computeStorageStats()
            _ui.update { it.copy(storageStats = stats) }
        }
    }

    fun clearLocalCacheNow() {
        if (_ui.value.isCleaningCache) return
        viewModelScope.launch {
            _ui.update { it.copy(isCleaningCache = true) }
            val (filesRemoved, bytesFreed) = withContext(Dispatchers.IO) {
                val (cnt, wsBytes) = app.workspaceStorage.clearCleanCacheNow()
                val apkBytes = app.appUpdateManager.clearAllCachedApks()
                cnt to (wsBytes + apkBytes)
            }
            refreshLocalProjects()
            _ui.update { it.copy(isCleaningCache = false) }
            val mb = "%.1f MB".format(bytesFreed / (1024.0 * 1024.0))
            showMessage("Đã giải phóng $mb ($filesRemoved tệp cache sạch · giữ nguyên 100% tệp chưa đồng bộ)")
        }
    }

    fun updateCacheBudget(maxCacheMb: Int) {
        app.prefs.update { it.copy(maxLocalCacheMb = maxCacheMb) }
        viewModelScope.launch(Dispatchers.IO) {
            app.workspaceStorage.enforceCacheBudget(maxCacheMb, protectedProject = _ui.value.selectedProjectName)
            refreshLocalProjects()
        }
    }

    suspend fun ensureProjectIndexLoaded(projectName: String) {
        runCatching {
            app.driveSyncManager.ensureProjectIndexLoaded(projectName)
            refreshLocalProjects()
        }
    }

    suspend fun loadProjectFileOnDemand(projectName: String, relPath: String): Result<String> {
        val res = runCatching { app.driveSyncManager.ensureFileCached(projectName, relPath) }
        refreshStorageStats()
        return res
    }

    fun updateSettings(transform: (AppSettings) -> AppSettings) {
        val old = settings.value
        app.prefs.update(transform)
        val cur = settings.value
        if (cur.geminiApiKey != old.geminiApiKey && cur.geminiApiKey.isNotBlank()) {
            refreshModelCatalog(silent = true)
        }
        if (cur.defaultModel != old.defaultModel ||
            cur.defaultEffort != old.defaultEffort ||
            cur.defaultPermission != old.defaultPermission
        ) {
            broadcastLocalPrefsChange(
                model = cur.defaultModel,
                effort = cur.defaultEffort,
                permission = cur.defaultPermission
            )
        }
    }

    fun refreshModelCatalog(silent: Boolean = false) {
        if (_ui.value.isRefreshingModels) return
        viewModelScope.launch {
            _ui.update { it.copy(isRefreshingModels = true) }
            val onlinePc = settings.value.pairedComputers.firstOrNull { it.isOnline }
            runCatching { app.modelCatalogManager.refreshAll(onlinePc) }
                .onSuccess { snap ->
                    _ui.update { it.copy(isRefreshingModels = false) }
                    if (!silent) {
                        val apiExtra = if (snap.liveGeminiApiModels.isNotEmpty()) {
                            " + ${snap.liveGeminiApiModels.size} Gemini API"
                        } else ""
                        showMessage("Đã cập nhật ${snap.models.size} mô hình$apiExtra (${snap.source})")
                    }
                }
                .onFailure { err ->
                    _ui.update { it.copy(isRefreshingModels = false) }
                    if (!silent) showMessage("Không cập nhật được danh sách mô hình: ${err.message}")
                }
        }
    }

    fun resolveCloudApiModelPreview(modelId: String): String =
        app.modelCatalogManager.resolveCloudApiModelId(modelId)

    fun resolveCliModelPreview(modelId: String, effort: String): String =
        app.modelCatalogManager.resolveCliModelId(modelId, effort)

    fun updateThreadScope(
        threadId: String,
        projectName: String?,
        model: String,
        effort: String,
        preset: PermissionPreset
    ) {
        app.conversationStore.updateById(threadId) { cur ->
            cur.copy(
                projectName = projectName,
                model = model,
                effort = effort,
                permissionPreset = preset.name
            )
        }
        setSelectedProject(projectName)
        app.prefs.update {
            it.copy(defaultModel = model, defaultEffort = effort, defaultPermission = preset.name)
        }
        broadcastLocalPrefsChange(model = model, effort = effort, permission = preset.name, project = projectName)
    }

    fun signInWithGoogle(context: Context, onSignedIn: () -> Unit = {}) {
        viewModelScope.launch {
            _ui.update { it.copy(isSigningInGoogle = true) }
            val res = app.googleDriveAuth.signInWithGoogleOidc(context)

            res.onSuccess { profile ->
                if (profile.name == "PENDING_REDIRECT") {
                    // Wait for browser OAuth 2.0 / OIDC redirect back into MainActivity
                    _ui.update { it.copy(isSigningInGoogle = false) }
                    showMessage("Đang mở Google OAuth 2.0 / OIDC — hãy chọn tài khoản của bạn…")
                } else {
                    _ui.update { it.copy(isSigningInGoogle = false) }
                    val label = profile.name.ifBlank { profile.email }
                    showMessage("Đăng nhập Google (OIDC) thành công: $label")
                    onSignedIn()
                    syncWithGoogleDrive()
                }
            }.onFailure { err ->
                _ui.update { it.copy(isSigningInGoogle = false) }
                showMessage("Đăng nhập Google OIDC thất bại: ${err.message}")
            }
        }
    }

    fun openGoogleCloudConsole(context: Context) {
        app.googleDriveAuth.launchCloudConsoleSetup(context)
    }

    fun markWelcomeCompleted() {
        app.prefs.update { it.copy(hasCompletedWelcome = true) }
    }

    fun launchGoogleDriveSignIn(context: Context) {
        signInWithGoogle(context)
    }

    fun handleOAuthRedirect(uri: Uri) {
        viewModelScope.launch {
            _ui.update { it.copy(isSigningInGoogle = true) }
            val res = app.googleDriveAuth.handleAuthRedirect(uri)
            _ui.update { it.copy(isSigningInGoogle = false) }

            res.onSuccess { profile ->
                val label = profile.name.ifBlank { profile.email }
                showMessage("Đăng nhập Google (OIDC) thành công: $label (${profile.email})")
                if (profile.email.contains("@")) {
                    registerSignedInAccountToQuota(profile.email, label)
                }
                syncWithGoogleDrive()
            }.onFailure { err ->
                showMessage("Lỗi xác thực Google OIDC: ${err.message}")
            }
        }
    }

    fun signOutGoogleDrive() {
        app.googleDriveAuth.signOut()
        showMessage("Đã đăng xuất tài khoản Google")
    }

    fun syncWithGoogleDrive() {
        if (!settings.value.isDriveSignedIn()) {
            showMessage("Chưa đăng nhập Google Drive. Vào Cài đặt để kết nối.")
            return
        }
        if (_ui.value.isSyncingDrive) return

        viewModelScope.launch {
            _ui.update { it.copy(isSyncingDrive = true, syncStatusBanner = "Đang đồng bộ 2 chiều Google Drive…") }
            runCatching {
                app.driveSyncManager.syncAll(
                    onProgress = { banner ->
                        _ui.update { it.copy(syncStatusBanner = banner) }
                    },
                    onProjectsUpdated = {
                        refreshLocalProjects()
                    }
                )
            }
                .onSuccess { summary ->
                    // Merge discovered PC devices from Drive into settings!
                    if (summary.discoveredDevices.isNotEmpty()) {
                        app.prefs.update { cur ->
                            val merged = cur.pairedComputers.associateBy { it.id }.toMutableMap()
                            for (d in summary.discoveredDevices) {
                                val old = merged[d.id]
                                merged[d.id] = if (old != null) {
                                    old.copy(
                                        name = d.name,
                                        lanHost = d.lanHost,
                                        tailscaleHost = d.tailscaleHost ?: old.tailscaleHost,
                                        port = d.port,
                                        lastSeenIso = d.lastSeenIso
                                    )
                                } else d
                            }
                            cur.copy(pairedComputers = merged.values.toList())
                        }
                    }
                    refreshLocalProjects()
                    refreshPcHealth()
                    refreshModelCatalog(silent = true)
                    val conflictNote = if (summary.conflicts > 0) " · ⚠️ ${summary.conflicts} xung đột cần xử lý" else ""
                    val msg = "Đồng bộ Drive xong: ${summary.projectsSynced} dự án (↓${summary.downloaded} ↑${summary.uploaded})$conflictNote"
                    _ui.update { it.copy(isSyncingDrive = false, syncStatusBanner = null) }
                    showMessage(msg)
                }
                .onFailure { err ->
                    _ui.update { it.copy(isSyncingDrive = false, syncStatusBanner = "Lỗi đồng bộ: ${err.message}") }
                    showMessage("Lỗi đồng bộ Drive: ${err.message}")
                }
        }
    }

    fun pushProjectToDrive(projectName: String) {
        if (!settings.value.isDriveSignedIn()) {
            showMessage("Thay đổi đã lưu cục bộ. Đăng nhập Google Drive để đẩy lên đám mây.")
            return
        }
        viewModelScope.launch {
            _ui.update { it.copy(isSyncingDrive = true) }
            runCatching { app.driveSyncManager.syncSingleProject(projectName) }
                .onSuccess { (dl, ul, del) ->
                    refreshLocalProjects()
                    loadProjectDiffs(projectName)
                    _ui.update { it.copy(isSyncingDrive = false) }
                    showMessage("Đã đồng bộ \"$projectName\" lên Google Drive (↑$ul ↓$dl ×$del)")
                }
                .onFailure { err ->
                    _ui.update { it.copy(isSyncingDrive = false) }
                    showMessage("Lỗi đẩy lên Drive: ${err.message}")
                }
        }
    }

    fun refreshPcHealth() {
        viewModelScope.launch {
            val pcs = settings.value.pairedComputers
            if (pcs.isEmpty()) return@launch
            val updated = pcs.map { pc ->
                val health = app.desktopBridgeClient.checkHealth(pc)
                if (health.online) {
                    pc.copy(
                        isOnline = true,
                        isTailscaleActive = health.viaTailscale,
                        isInternetTunnelActive = health.viaInternetTunnel,
                        isDuoRelayActive = false,
                        duoRelayReady = health.duoRelayReady || pc.duoRelayReady,
                        nativeWindowOpen = health.nativeWindowOpen || pc.nativeWindowOpen,
                        tunnelUrl = health.tunnelUrl ?: pc.tunnelUrl,
                        agyVersion = health.agyVersion ?: pc.agyVersion,
                        windowsAppVersion = health.windowsAppVersion ?: pc.windowsAppVersion,
                        protocolVersion = health.protocolVersion
                    )
                } else {
                    // Priority 2 fallback: check DUO encrypted MQTT rendezvous over Internet (immune to Cloudflare 429!)
                    val beacon = runCatching { app.duoRelayClient.fetchBeacon(pc, timeoutMs = 2800L) }.getOrNull()
                    if (beacon != null) {
                        val freshTunnel = beacon["tunnelUrl"]?.jsonPrimitive?.content?.takeIf { it.startsWith("http", true) }
                        pc.copy(
                            isOnline = true,
                            isTailscaleActive = false,
                            isInternetTunnelActive = false,
                            isDuoRelayActive = true,
                            duoRelayReady = true,
                            nativeWindowOpen = beacon["nativeWindowOpen"]?.jsonPrimitive?.content == "true",
                            tunnelUrl = freshTunnel ?: pc.tunnelUrl,
                            windowsAppVersion = beacon["appVersion"]?.jsonPrimitive?.content ?: pc.windowsAppVersion
                        )
                    } else {
                        pc.copy(isOnline = false, isTailscaleActive = false, isInternetTunnelActive = false, isDuoRelayActive = false)
                    }
                }
            }
            app.prefs.update { it.copy(pairedComputers = updated) }
            val onlinePc = updated.firstOrNull { it.isOnline && !it.isDuoRelayActive }
            if (onlinePc != null) {
                connectLiveMirrorSocket(onlinePc)
                refreshModelCatalog(silent = true)
                // Also discover PC projects & live Antigravity PC sessions immediately when Bridge is online
                val pcProjects = app.desktopBridgeClient.listProjects(onlinePc)
                if (pcProjects.isNotEmpty()) {
                    withContext(Dispatchers.IO) {
                        pcProjects.forEach { name -> app.workspaceStorage.projectDir(name) }
                    }
                    refreshLocalProjects()
                }
                val nativeSessions = app.desktopBridgeClient.fetchNativeSessions(onlinePc)
                mergeLiveNativeSessions(nativeSessions)
            }
        }
    }

    fun selectAndEnsureProjectSynced(projectName: String) {
        setSelectedProject(projectName)
        val proj = _ui.value.projects.find { it.name == projectName }
        if (proj != null && settings.value.isDriveSignedIn()) {
            val manifest = app.workspaceStorage.loadManifest(projectName)
            if (manifest == null || manifest.files.isEmpty()) {
                viewModelScope.launch {
                    ensureProjectIndexLoaded(projectName)
                }
            }
        }
    }

    fun handleQrOrDeepLink(raw: String, context: Context): String {
        val trimmed = raw.trim()
        if (trimmed.startsWith("https://antigravity.google.com/") || trimmed.startsWith("https://antigravity.google/")) {
            val tabs = CustomTabsIntent.Builder().setShowTitle(true).build()
            tabs.launchUrl(context, Uri.parse(trimmed))
            return "Đang mở liên kết Antigravity chính thức…"
        }

        val uri = runCatching { Uri.parse(trimmed) }.getOrNull() ?: return "Mã QR không hợp lệ"
        if (uri.scheme == "antigravity-control" && uri.host == "pair") {
            val id = uri.getQueryParameter("id") ?: UUID.randomUUID().toString()
            val name = uri.getQueryParameter("name") ?: "Windows PC"
            val host = uri.getQueryParameter("host") ?: return "Thiếu địa chỉ IP máy tính"
            val tailscale = uri.getQueryParameter("tailscale")
            val port = uri.getQueryParameter("port")?.toIntOrNull() ?: 4810
            val token = uri.getQueryParameter("token").orEmpty()
            val driveRoot = uri.getQueryParameter("driveRoot")
            val googleClientId = uri.getQueryParameter("googleClientId")
            val googleClientSecret = uri.getQueryParameter("googleClientSecret")
            val geminiKey = uri.getQueryParameter("geminiKey")

            val pc = PairedComputer(
                id = id,
                name = name,
                lanHost = host,
                tailscaleHost = tailscale,
                port = port,
                token = token,
                isOnline = true
            )
            app.prefs.update { cur ->
                val others = cur.pairedComputers.filterNot { it.id == id || it.lanHost == host }
                cur.copy(
                    pairedComputers = listOf(pc) + others,
                    driveRootFolderName = driveRoot?.ifBlank { cur.driveRootFolderName } ?: cur.driveRootFolderName,
                    googleClientId = googleClientId?.ifBlank { cur.googleClientId } ?: cur.googleClientId,
                    googleClientSecret = googleClientSecret?.ifBlank { cur.googleClientSecret } ?: cur.googleClientSecret,
                    geminiApiKey = geminiKey?.ifBlank { cur.geminiApiKey } ?: cur.geminiApiKey
                )
            }
            refreshPcHealth()
            showMessage("Đã ghép đôi máy tính \"$name\" thành công!")
            return "Đã ghép đôi \"$name\""
        }

        return "Không nhận diện được định dạng mã QR: $trimmed"
    }

    fun addManualComputer(name: String, lanHost: String, tailscaleHost: String, port: Int, token: String) {
        val pc = PairedComputer(
            id = UUID.randomUUID().toString(),
            name = name.ifBlank { lanHost },
            lanHost = lanHost.trim(),
            tailscaleHost = tailscaleHost.trim().ifBlank { null },
            port = port,
            token = token.trim()
        )
        app.prefs.update { it.copy(pairedComputers = listOf(pc) + it.pairedComputers) }
        refreshPcHealth()
        showMessage("Đã thêm máy tính ${pc.name}")
    }

    fun removeComputer(pcId: String) {
        app.prefs.update { it.copy(pairedComputers = it.pairedComputers.filterNot { pc -> pc.id == pcId }) }
        if (_ui.value.selectedDeviceId == pcId) setSelectedDevice("all")
    }

    fun createProjectLocally(name: String) {
        val clean = app.workspaceStorage.sanitizeProjectName(name)
        app.workspaceStorage.writeWorkingFile(clean, "README.md", "# $clean\n\nTạo từ Antigravity Control (Android 8+).\n")
        refreshLocalProjects()
        setSelectedProject(clean)
        if (settings.value.isDriveSignedIn()) {
            pushProjectToDrive(clean)
        } else {
            showMessage("Đã tạo dự án \"$clean\" cục bộ")
        }
    }

    fun listProjectFiles(projectName: String, subDir: String = "") =
        app.workspaceStorage.listDirectoryNodes(projectName, subDir)

    fun listAllRelativeFiles(projectName: String) =
        app.workspaceStorage.listAllRelativeFiles(projectName)

    fun readProjectFile(projectName: String, relPath: String): String =
        runCatching { app.workspaceStorage.readWorkingFile(projectName, relPath) }.getOrDefault("")

    fun saveProjectFile(projectName: String, relPath: String, content: String, autoPush: Boolean = true) {
        app.workspaceStorage.writeWorkingFile(projectName, relPath, content)
        refreshLocalProjects()
        loadProjectDiffs(projectName)
        if (autoPush && settings.value.isDriveSignedIn()) {
            pushProjectToDrive(projectName)
        } else {
            showMessage("Đã lưu $relPath")
        }
    }

    fun revertProjectFile(projectName: String, relPath: String) {
        app.workspaceStorage.revertFile(projectName, relPath)
        refreshLocalProjects()
        loadProjectDiffs(projectName)
        showMessage("Đã hoàn tác $relPath")
    }

    fun loadProjectDiffs(projectName: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val activePc = settings.value.pairedComputers.find { it.id == _ui.value.selectedDeviceId && it.isOnline }
            val diffs = if (activePc != null) {
                runCatching { app.desktopBridgeClient.getGitDiff(activePc, projectName) }
                    .getOrElse { app.workspaceStorage.computeProjectDiffs(projectName) }
            } else {
                app.workspaceStorage.computeProjectDiffs(projectName)
            }
            val conflicts = app.workspaceStorage.loadManifest(projectName)?.conflicts.orEmpty()
            _ui.update { it.copy(currentDiffs = diffs, currentConflicts = conflicts) }
        }
    }

    fun resolveProjectConflict(projectName: String, conflict: ConflictRecord, strategy: String) {
        if (_ui.value.isResolvingConflict) return
        viewModelScope.launch {
            _ui.update { it.copy(isResolvingConflict = true) }
            runCatching {
                val merged = if (strategy == "AI_MERGE") {
                    val androidContent = app.workspaceStorage.readWorkingFile(projectName, conflict.relPath)
                    val pcContent = app.workspaceStorage.readWorkingFile(projectName, conflict.conflictCopyPath)
                    app.geminiAgentEngine.mergeConflictWithAi(
                        filePath = conflict.relPath,
                        androidContent = androidContent,
                        pcContent = pcContent,
                        model = settings.value.defaultModel
                    )
                } else null
                app.driveSyncManager.resolveConflict(projectName, conflict, strategy, merged)
            }.onSuccess {
                refreshLocalProjects()
                loadProjectDiffs(projectName)
                _ui.update { it.copy(isResolvingConflict = false) }
                val label = when (strategy) {
                    "AI_MERGE" -> "AI đã gộp & đẩy lên Drive"
                    "KEEP_REMOTE" -> "Đã giữ bản PC Windows"
                    else -> "Đã giữ bản Android & đẩy lên Drive"
                }
                showMessage("$label: ${conflict.relPath}")
            }.onFailure { err ->
                _ui.update { it.copy(isResolvingConflict = false) }
                showMessage("Lỗi xử lý xung đột: ${err.message}")
            }
        }
    }

    fun commitAndPushProjectToGitHub(projectName: String, repo: String, branch: String, message: String) {
        if (_ui.value.isPushingGitHub) return
        val token = settings.value.githubToken.trim()
        if (token.isBlank()) {
            showMessage("Hãy nhập GitHub Personal Access Token (PAT) trong Cài đặt > mục 5 để Push GitHub.")
            return
        }
        viewModelScope.launch {
            _ui.update { it.copy(isPushingGitHub = true) }
            val diffs = withContext(Dispatchers.IO) { app.workspaceStorage.computeProjectDiffs(projectName) }
            val changes = withContext(Dispatchers.IO) {
                diffs.map { d ->
                    if (d.status == "DELETED") {
                        GitHubFileChange(path = d.path, contentBytes = null, deleted = true)
                    } else {
                        val bytes = app.workspaceStorage.readWorkingBytes(projectName, d.path)
                        GitHubFileChange(path = d.path, contentBytes = bytes, deleted = false)
                    }
                }
            }
            val res = app.gitHubApiClient.commitAndPushChanges(
                repoInput = repo,
                branchInput = branch,
                commitMessage = message,
                token = token,
                changes = changes
            )
            _ui.update { it.copy(isPushingGitHub = false) }
            res.onSuccess { pushed ->
                // Save discovered repo & branch into project manifest and sync Drive too!
                withContext(Dispatchers.IO) {
                    val m = app.workspaceStorage.loadManifest(projectName)
                    if (m != null) {
                        app.workspaceStorage.saveManifest(m.copy(githubRepo = repo, gitBranch = branch))
                    }
                }
                if (settings.value.isDriveSignedIn()) {
                    pushProjectToDrive(projectName)
                }
                refreshLocalProjects()
                showMessage("Đã Commit & Push ${pushed.filesCommitted} tệp lên $repo (${pushed.commitSha.take(7)})!")
            }.onFailure { err ->
                showMessage("Push GitHub thất bại: ${err.message}")
            }
        }
    }

    fun refreshGitHubCi(repo: String) {
        if (repo.isBlank()) return
        val token = settings.value.githubToken.trim()
        viewModelScope.launch {
            _ui.update { it.copy(isLoadingGitHubCi = true) }
            val runsRes = app.gitHubApiClient.listWorkflowRuns(repo, token)
            val relRes = app.gitHubApiClient.listReleases(repo, token)
            _ui.update {
                it.copy(
                    isLoadingGitHubCi = false,
                    githubRuns = runsRes.getOrDefault(it.githubRuns),
                    githubReleases = relRes.getOrDefault(it.githubReleases)
                )
            }
            runsRes.onFailure { err -> showMessage("Không tải được GitHub Actions: ${err.message}") }
        }
    }

    fun runCloudDriveCommand(projectName: String?, command: String, type: String = "shell_exec") {
        if (!settings.value.isDriveSignedIn()) {
            showMessage("Hãy đăng nhập Google Drive để gửi lệnh qua Cloud Command Queue (4G).")
            return
        }
        stopBridgeTerminal()
        cloudCommandJob = viewModelScope.launch {
            _ui.update {
                it.copy(
                    terminalRunning = true,
                    terminalOutput = "☁️ [Cloud Queue · Google Drive 4G]\n$ $command\n[Dự án: ${projectName ?: "Root"} | Kiểu: $type]\n⏳ Đang gửi lệnh lên Google Drive/commands/…\n"
                )
            }
            runCatching {
                val modelId = if (type == "agy_run") {
                    app.modelCatalogManager.resolveCliModelId(settings.value.defaultModel, settings.value.defaultEffort)
                } else null
                val cmdId = app.driveSyncManager.submitCloudCommand(
                    projectName = projectName,
                    command = command,
                    type = type,
                    model = modelId,
                    effort = settings.value.defaultEffort
                )
                _ui.update {
                    it.copy(terminalOutput = it.terminalOutput + "✓ Đã xếp hàng lệnh #$cmdId — chờ PC nhận qua Drive Changes API (~7 giây)…\n")
                }
                var finished = false
                for (tick in 1..40) {
                    kotlinx.coroutines.delay(4500L)
                    val res = app.driveSyncManager.pollCloudCommandResult(cmdId)
                    if (res != null) {
                        _ui.update {
                            it.copy(
                                terminalRunning = false,
                                terminalOutput = it.terminalOutput +
                                    "\n[PC: ${res.deviceName} · Exit code: ${res.exitCode}]\n\n${res.output}\n"
                            )
                        }
                        finished = true
                        if (!projectName.isNullOrBlank()) pushProjectToDrive(projectName)
                        break
                    }
                }
                if (!finished) {
                    _ui.update {
                        it.copy(
                            terminalRunning = false,
                            terminalOutput = it.terminalOutput + "\n⏱ Quá thời gian chờ (3 phút). Lệnh vẫn nằm trên Drive và sẽ chạy ngay khi PC bật Antigravity Control Support.\n"
                        )
                    }
                }
            }.onFailure { err ->
                _ui.update {
                    it.copy(
                        terminalRunning = false,
                        terminalOutput = it.terminalOutput + "\n⚠️ Lỗi gửi Cloud Command: ${err.message}\n"
                    )
                }
            }
        }
    }

    fun startNewThreadAndSend(
        prompt: String,
        projectName: String?,
        model: String,
        effort: String,
        permissionPreset: PermissionPreset
    ): String {
        val selected = _ui.value.selectedDeviceId
        val selectedPc = when (selected) {
            "cloud-drive" -> null
            "all" -> settings.value.pairedComputers.firstOrNull { it.isOnline }
            else -> settings.value.pairedComputers.find { it.id == selected }
        }
        val usePcTarget = selectedPc != null && (selectedPc.isOnline || selected == selectedPc.id)

        val resolvedDeviceId = if (usePcTarget) selectedPc!!.id else "cloud-drive"
        val resolvedLabel = when {
            selectedPc != null && selectedPc.isOnline && selectedPc.isInternetTunnelActive -> "${selectedPc.name} · 🌐 Internet trực tiếp"
            selectedPc != null && selectedPc.isOnline && selectedPc.isTailscaleActive -> "${selectedPc.name} · Tailscale"
            selectedPc != null && selectedPc.isOnline -> "${selectedPc.name} · LAN trực tiếp"
            selectedPc != null -> "${selectedPc.name} · Drive 4G"
            else -> "Cloud · Google Drive"
        }

        val thread = ConversationThread(
            id = UUID.randomUUID().toString(),
            title = prompt.trim().take(54).ifBlank { "Tác vụ mới" },
            projectName = projectName,
            deviceId = resolvedDeviceId,
            deviceLabel = resolvedLabel,
            model = model,
            effort = effort,
            permissionPreset = permissionPreset.name,
            status = "RUNNING",
            updatedAtMs = System.currentTimeMillis(),
            runStartedAtMs = System.currentTimeMillis()
        )
        app.conversationStore.upsert(thread)
        _ui.update { it.copy(activeThreadId = thread.id) }
        sendMessageInThread(thread.id, prompt)
        return thread.id
    }

    fun sendMessageInThread(threadId: String, prompt: String) {
        val trimmed = prompt.trim()
        val attachments = _ui.value.pendingAttachments
        if (trimmed.isEmpty() && attachments.isEmpty()) return

        // Quick slash shortcut: /sync
        if (trimmed.equals("/sync", ignoreCase = true)) {
            syncWithGoogleDrive()
            return
        }

        val current = app.conversationStore.getById(threadId) ?: return
        val wasAlreadyRunning = current.status == "RUNNING" && current.isLiveNative
        val retainedAttachments = attachments.map { a ->
            val keptPath = app.mediaCacheManager.retainSentLocalFile(a.localPath, a.name)
            MessageAttachment(
                name = a.name,
                mimeType = a.mimeType,
                localPath = keptPath,
                isImage = a.isImage
            )
        }
        if (wasAlreadyRunning && trimmed.isNotBlank()) {
            // Mirror Antigravity Zin's "Queued Messages" immediately without duplicating identical tail items!
            _ui.update { cur ->
                val alreadyExists = cur.queuedMessages.any { it.text.trim() == trimmed }
                if (alreadyExists) cur
                else {
                    val qItem = QueuedMessageItem(id = "android-q-${System.currentTimeMillis()}", text = trimmed, source = "pc")
                    cur.copy(queuedMessages = cur.queuedMessages + qItem)
                }
            }
        }
        val userMsg = ChatMessage(
            id = UUID.randomUUID().toString(),
            role = "user",
            text = trimmed,
            attachmentLabels = attachments.map { it.name },
            attachments = retainedAttachments
        )
        val updated = if (wasAlreadyRunning) {
            current.copy(updatedAtMs = System.currentTimeMillis())
        } else {
            current.copy(
                messages = current.messages + userMsg,
                status = "RUNNING",
                updatedAtMs = System.currentTimeMillis(),
                runStartedAtMs = System.currentTimeMillis(),
                liveFocus = if (current.isLiveNative) "Đang gửi lệnh về Antigravity PC…" else "Đang phân tích yêu cầu…",
                pendingApproval = null
            )
        }
        app.conversationStore.upsert(updated)
        clearAttachments()

        // Reverse 2-way sync: upload Android-authored conversation to Drive for Windows Live Mirror
        if (!updated.isLiveNative && settings.value.isDriveSignedIn()) {
            viewModelScope.launch { app.driveSyncManager.pushAndroidConversation(updated) }
        }

        val explicitPcTarget = if (_ui.value.selectedDeviceId == "cloud-drive" && !updated.isLiveNative) {
            null
        } else {
            settings.value.pairedComputers.find { it.id == updated.deviceId }
                ?: settings.value.pairedComputers.firstOrNull { it.isOnline }
        }

        val retainedComposerAtts = attachments.mapIndexed { idx, a ->
            a.copy(localPath = retainedAttachments.getOrNull(idx)?.localPath ?: a.localPath)
        }

        if (explicitPcTarget != null) {
            val promptToPc = trimmed.ifBlank {
                retainedAttachments.joinToString("\n") { "[Tệp đính kèm: ${it.name}]" }
            }
            setDeliveryStatus(
                ComposerStatusKind.SENDING,
                progressPercent = 10,
                detail = if (retainedComposerAtts.isNotEmpty()) {
                    "Đang chuẩn bị gửi ${retainedComposerAtts.size} tệp đính kèm & câu lệnh…"
                } else {
                    "Đang truyền câu lệnh sang ${explicitPcTarget.name}…"
                }
            )
            if (explicitPcTarget.isOnline && !explicitPcTarget.isDuoRelayActive) {
                runViaDesktopBridge(updated, explicitPcTarget, promptToPc, retainedComposerAtts)
            } else if (explicitPcTarget.isOnline && explicitPcTarget.isDuoRelayActive) {
                runViaDuoInternetRelay(updated, explicitPcTarget, promptToPc)
            } else {
                // Selected PC appears offline right now: probe LAN/VPN/Tunnel first, then DUO Internet Relay, then Drive 4G Queue!
                viewModelScope.launch {
                    val health = app.desktopBridgeClient.checkHealth(explicitPcTarget)
                    if (health.online) {
                        val livePc = explicitPcTarget.copy(
                            isOnline = true,
                            isTailscaleActive = health.viaTailscale,
                            isInternetTunnelActive = health.viaInternetTunnel,
                            isDuoRelayActive = false,
                            tunnelUrl = health.tunnelUrl ?: explicitPcTarget.tunnelUrl
                        )
                        app.prefs.update { cur ->
                            cur.copy(pairedComputers = cur.pairedComputers.map { if (it.id == livePc.id) livePc else it })
                        }
                        runViaDesktopBridge(updated, livePc, promptToPc, retainedComposerAtts)
                    } else {
                        val duoBeacon = runCatching { app.duoRelayClient.fetchBeacon(explicitPcTarget, 2600L) }.getOrNull()
                        if (duoBeacon != null) {
                            val duoPc = explicitPcTarget.copy(isOnline = true, isDuoRelayActive = true, duoRelayReady = true)
                            app.prefs.update { cur ->
                                cur.copy(pairedComputers = cur.pairedComputers.map { if (it.id == duoPc.id) duoPc else it })
                            }
                            runViaDuoInternetRelay(updated, duoPc, promptToPc)
                        } else if (settings.value.isDriveSignedIn()) {
                            runAgyViaDriveQueue(updated, explicitPcTarget, promptToPc)
                        } else {
                            lastFailedAttachments = retainedComposerAtts
                            setDeliveryStatus(
                                kind = ComposerStatusKind.FAILED_TO_SEND,
                                progressPercent = null,
                                detail = "Không thể kết nối ${explicitPcTarget.name} (LAN/VPN/DUO đều ngoại tuyến).",
                                canRetry = true,
                                failedThreadId = updated.id,
                                failedPrompt = trimmed
                            )
                            app.conversationStore.updateById(updated.id) { cur ->
                                cur.copy(
                                    status = "IDLE",
                                    liveFocus = null,
                                    runStartedAtMs = 0L,
                                    messages = cur.messages + ChatMessage(
                                        id = UUID.randomUUID().toString(),
                                        role = "assistant",
                                        text = "⚠️ Không thể kết nối trực tiếp tới **${explicitPcTarget.name}** (LAN / VPN / DUO Relay đều ngoại tuyến) và chưa đăng nhập Google Drive."
                                    )
                                )
                            }
                        }
                    }
                }
            }
        } else {
            runViaCloudGeminiAgent(updated, trimmed, retainedComposerAtts)
        }
    }

    fun addAttachmentFromUri(context: Context, uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val cr = context.contentResolver
                val mime = cr.getType(uri) ?: "application/octet-stream"
                var fileName = "file_${System.currentTimeMillis() % 10000}"
                cr.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                    if (c.moveToFirst()) {
                        val idx = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                        if (idx >= 0) fileName = c.getString(idx) ?: fileName
                    }
                }
                val isImage = mime.startsWith("image/", ignoreCase = true) ||
                    fileName.endsWith(".png", true) || fileName.endsWith(".jpg", true) ||
                    fileName.endsWith(".jpeg", true) || fileName.endsWith(".webp", true)

                val cacheDir = File(context.cacheDir, "composer_attachments").apply { mkdirs() }
                val dest = File(cacheDir, "${UUID.randomUUID().toString().take(8)}_${fileName.replace(Regex("[^a-zA-Z0-9._-]"), "_")}")
                cr.openInputStream(uri)?.use { input ->
                    dest.outputStream().use { out -> input.copyTo(out) }
                } ?: error("Không thể đọc tệp đã chọn")

                val textContent = if (!isImage && dest.length() <= 200_000L) {
                    runCatching { dest.readText(Charsets.UTF_8) }.getOrNull()
                } else null

                val item = ComposerAttachment(
                    id = UUID.randomUUID().toString(),
                    name = fileName,
                    mimeType = mime,
                    isImage = isImage,
                    localPath = dest.absolutePath,
                    textContent = textContent
                )
                _ui.update { it.copy(pendingAttachments = (it.pendingAttachments + item).takeLast(5)) }

                // Live 2-way draft attachment sync: immediately mirror onto Antigravity Zin composer if PC is online!
                val onlinePc = settings.value.pairedComputers.firstOrNull { it.isOnline && !it.isDuoRelayActive }
                if (onlinePc != null) {
                    val upRes = app.desktopBridgeClient.uploadAttachment(onlinePc, "live-draft", item)
                    upRes.onSuccess { ref ->
                        _ui.update { cur ->
                            cur.copy(
                                pendingAttachments = cur.pendingAttachments.map { a ->
                                    if (a.id == item.id) a.copy(stagedOnPc = true, pcLocalPath = ref.localPath) else a
                                }
                            )
                        }
                        liveMirrorSocket?.send(
                            app.desktopBridgeClient.buildLiveDraftAttachWsPayload(
                                action = "add",
                                attachmentPaths = listOf(ref.localPath)
                            )
                        )
                    }
                }
            }.onFailure { err ->
                showMessage("Không thể đính kèm tệp: ${err.message}")
            }
        }
    }

    fun removeAttachment(id: String) {
        val list = _ui.value.pendingAttachments
        val idx = list.indexOfFirst { it.id == id }
        val target = if (idx >= 0) list[idx] else null
        _ui.update { it.copy(pendingAttachments = it.pendingAttachments.filterNot { a -> a.id == id }) }
        if (target?.stagedOnPc == true && idx >= 0) {
            liveMirrorSocket?.send(app.desktopBridgeClient.buildLiveDraftAttachWsPayload(action = "remove", index = idx))
        }
        if (target != null) runCatching { File(target.localPath).delete() }
    }

    fun removeRemoteDraftAttachment(id: String, index: Int) {
        _ui.update { cur ->
            cur.copy(remoteDraftAttachments = cur.remoteDraftAttachments.filterNot { it.id == id })
        }
        liveMirrorSocket?.send(app.desktopBridgeClient.buildLiveDraftAttachWsPayload(action = "remove", index = index))
    }

    fun clearAttachments() {
        _ui.update { it.copy(pendingAttachments = emptyList(), remoteDraftAttachments = emptyList()) }
    }

    fun getCachedAttachmentBitmap(att: MessageAttachment): android.graphics.Bitmap? =
        app.mediaCacheManager.getCachedBitmap(app.mediaCacheManager.cacheKeyFor(att))

    suspend fun loadAttachmentBitmap(att: MessageAttachment): android.graphics.Bitmap? {
        val onlinePc = settings.value.pairedComputers.firstOrNull { it.isOnline && !it.isDuoRelayActive }
        return app.mediaCacheManager.loadInlineBitmap(att, onlinePc)
    }

    fun openAttachmentExternally(context: Context, att: MessageAttachment) {
        viewModelScope.launch {
            val onlinePc = settings.value.pairedComputers.firstOrNull { it.isOnline && !it.isDuoRelayActive }
            val file = app.mediaCacheManager.resolveOrFetchFile(att, onlinePc)
            if (file == null || !file.exists()) {
                showMessage("Không tải được tệp ${att.name} (cần kết nối PC Bridge LAN/Tunnel hoặc tệp cục bộ)")
                return@launch
            }
            app.mediaCacheManager.openFileInExternalApp(context, file, att.mimeType)
                .onFailure { err -> showMessage("Không tìm thấy ứng dụng ngoài mở ${att.name}: ${err.message}") }
        }
    }

    /**
     * "Undo to this point" — stops running task, rolls thread back to right before [messageId],
     * and returns the original user prompt text so the user can edit & re-send cleanly.
     */
    fun undoThreadToMessage(threadId: String, messageId: String): String? {
        stopThread(threadId)
        val thread = app.conversationStore.getById(threadId) ?: return null
        val idx = thread.messages.indexOfFirst { it.id == messageId }
        if (idx < 0) return null
        val originalText = thread.messages[idx].text
        app.conversationStore.updateById(threadId) { cur ->
            cur.copy(
                messages = cur.messages.take(idx),
                steps = emptyList(),
                status = "IDLE",
                pendingApproval = null,
                updatedAtMs = System.currentTimeMillis()
            )
        }
        showMessage("Đã quay lại lệnh này — chỉnh sửa và gửi lại")
        return originalText
    }

    fun regenerateAssistantMessage(threadId: String, assistantMessageId: String) {
        stopThread(threadId)
        val thread = app.conversationStore.getById(threadId) ?: return
        val idx = thread.messages.indexOfFirst { it.id == assistantMessageId }
        if (idx <= 0) return
        val prevUserIdx = (idx - 1 downTo 0).firstOrNull { thread.messages[it].role == "user" } ?: return
        val prompt = thread.messages[prevUserIdx].text
        app.conversationStore.updateById(threadId) { cur ->
            cur.copy(
                messages = cur.messages.take(prevUserIdx),
                steps = emptyList(),
                status = "IDLE",
                pendingApproval = null
            )
        }
        sendMessageInThread(threadId, prompt)
    }

    private fun runViaDuoInternetRelay(
        thread: ConversationThread,
        pc: PairedComputer,
        prompt: String
    ) {
        val streamMsgId = UUID.randomUUID().toString()
        app.conversationStore.updateById(thread.id) { cur ->
            cur.copy(
                deviceLabel = "${pc.name} · DUO Internet",
                liveFocus = "Đang gửi lệnh mã hóa AES-256-GCM về Antigravity zin trên ${pc.name}…",
                steps = listOf(StepItem("Gửi lệnh qua DUO Internet Relay tới ${pc.name}", done = false, active = true, status = "in_progress")),
                messages = cur.messages + ChatMessage(
                    id = streamMsgId,
                    role = "assistant",
                    text = "Đang chuyển lệnh qua **DUO Internet Relay (AES-256-GCM)** tới **${pc.name}**…"
                )
            )
        }
        // When running over DUO Internet Relay, track Sending % -> Sent / Failed to send cleanly
        setDeliveryStatus(ComposerStatusKind.SENDING, progressPercent = 28, detail = "Đang truyền lệnh mã hóa qua DUO Relay tới ${pc.name}…")
        activeJobs[thread.id]?.cancel()
        activeJobs[thread.id] = viewModelScope.launch {
            val modelId = app.modelCatalogManager.resolveCliModelId(thread.model, thread.effort)
            setDeliveryStatus(ComposerStatusKind.SENDING, progressPercent = 62, detail = "Đang xác minh nội dung trên Antigravity zin (${pc.name})…")
            val res = app.duoRelayClient.sendEncryptedCommand(
                pc = pc,
                commandObj = buildJsonObject {
                    put("type", "agy_run")
                    if (!thread.projectName.isNullOrBlank()) put("project", thread.projectName)
                    put("title", thread.title)
                    put("prompt", prompt)
                    put("model", modelId)
                    put("effort", thread.effort)
                    put("verifyExact", true)
                    put("mode", runCatching { PermissionPreset.valueOf(thread.permissionPreset).cliMode }.getOrDefault("auto"))
                },
                timeoutMs = 30_000L
            )
            if (res != null && res["ok"]?.jsonPrimitive?.content == "true") {
                val exitCode = res["exitCode"]?.jsonPrimitive?.intOrNull ?: 0
                val out = res["output"]?.jsonPrimitive?.content.orEmpty()
                if (exitCode == 0) {
                    setDeliveryStatus(ComposerStatusKind.SENT, progressPercent = 100, detail = "Đã gửi hoàn chỉnh tới ${pc.name} qua DUO Internet Relay.")
                    markThreadFinishedBriefly(thread.id)
                } else {
                    setDeliveryStatus(
                        ComposerStatusKind.FAILED_TO_SEND,
                        detail = out.ifBlank { "Lỗi xác minh nội dung trên ${pc.name} (exit $exitCode)." },
                        canRetry = true,
                        failedThreadId = thread.id,
                        failedPrompt = prompt
                    )
                }
                app.conversationStore.updateById(thread.id) { cur ->
                    cur.copy(
                        status = "IDLE",
                        liveFocus = null,
                        runStartedAtMs = 0L,
                        steps = listOf(StepItem("Hoàn tất qua DUO Internet Relay (${pc.name})", done = exitCode == 0, active = false, status = if (exitCode == 0) "done" else "error")),
                        messages = cur.messages.map { m ->
                            if (m.id == streamMsgId) m.copy(text = out.ifBlank { "✓ Đã chuyển lệnh tới ${pc.name} qua DUO Internet Relay." }) else m
                        },
                        updatedAtMs = System.currentTimeMillis()
                    )
                }
            } else if (settings.value.isDriveSignedIn()) {
                app.conversationStore.updateById(thread.id) { cur ->
                    cur.copy(messages = cur.messages.filterNot { it.id == streamMsgId })
                }
                runAgyViaDriveQueue(thread, pc, prompt)
            } else {
                setDeliveryStatus(
                    ComposerStatusKind.FAILED_TO_SEND,
                    detail = "Không nhận được phản hồi từ ${pc.name} qua DUO Internet Relay.",
                    canRetry = true,
                    failedThreadId = thread.id,
                    failedPrompt = prompt
                )
                app.conversationStore.updateById(thread.id) { cur ->
                    cur.copy(
                        status = "IDLE",
                        liveFocus = null,
                        runStartedAtMs = 0L,
                        steps = emptyList(),
                        messages = cur.messages.map { m ->
                            if (m.id == streamMsgId) m.copy(text = "⚠️ Không nhận được phản hồi từ ${pc.name} qua DUO Internet Relay.") else m
                        }
                    )
                }
            }
        }
    }

    private fun runAgyViaDriveQueue(
        thread: ConversationThread,
        pc: PairedComputer,
        prompt: String
    ) {
        val streamMsgId = UUID.randomUUID().toString()
        app.conversationStore.updateById(thread.id) { cur ->
            cur.copy(
                deviceLabel = "${pc.name} · Drive 4G",
                liveFocus = "Đang gửi lệnh thẳng về agy.exe trên ${pc.name} qua Google Drive 4G…",
                steps = listOf(StepItem("Gửi lệnh về ${pc.name} (Google Drive 4G Queue)", done = false, active = true, status = "in_progress")),
                messages = cur.messages + ChatMessage(
                    id = streamMsgId,
                    role = "assistant",
                    text = "Đang chuyển lệnh tới **${pc.name}** qua Google Drive 4G (LAN/Tunnel đang bận hoặc khác mạng)…"
                )
            )
        }
        activeJobs[thread.id]?.cancel()
        activeJobs[thread.id] = viewModelScope.launch {
            runCatching {
                val modelId = app.modelCatalogManager.resolveCliModelId(thread.model, thread.effort)
                val cmdId = app.driveSyncManager.submitCloudCommand(
                    projectName = thread.projectName,
                    command = prompt,
                    type = "agy_run",
                    model = modelId,
                    effort = thread.effort
                )
                app.conversationStore.updateById(thread.id) { cur ->
                    cur.copy(liveFocus = "Chờ ${pc.name} nhận lệnh #$cmdId (~7–15 giây)…")
                }
                var finished = false
                for (tick in 1..40) {
                    kotlinx.coroutines.delay(4500L)
                    val res = app.driveSyncManager.pollCloudCommandResult(cmdId)
                    if (res != null) {
                        finished = true
                        val ok = res.exitCode == 0
                        app.conversationStore.updateById(thread.id) { cur ->
                            cur.copy(
                                status = "IDLE",
                                liveFocus = null,
                                runStartedAtMs = 0L,
                                steps = listOf(StepItem("Hoàn tất trên ${res.deviceName} (Drive 4G)", done = ok, active = false, status = if (ok) "done" else "error")),
                                messages = cur.messages.map { m ->
                                    if (m.id == streamMsgId) {
                                        m.copy(text = res.output.ifBlank { if (ok) "Đã hoàn tất trên ${res.deviceName}." else "⚠️ Lỗi thực thi (exit ${res.exitCode})." })
                                    } else m
                                },
                                updatedAtMs = System.currentTimeMillis()
                            )
                        }
                        break
                    }
                }
                if (!finished) {
                    app.conversationStore.updateById(thread.id) { cur ->
                        cur.copy(
                            status = "IDLE",
                            liveFocus = null,
                            runStartedAtMs = 0L,
                            steps = emptyList(),
                            messages = cur.messages.map { m ->
                                if (m.id == streamMsgId) {
                                    m.copy(text = "⏱ Lệnh đã xếp hàng trên Google Drive cho **${pc.name}** nhưng quá 3 phút chưa có phản hồi. Hãy kiểm tra **Antigravity Control Support** đang chạy trên máy tính.")
                                } else m
                            }
                        )
                    }
                }
            }.onFailure { err ->
                app.conversationStore.updateById(thread.id) { cur ->
                    cur.copy(
                        status = "IDLE",
                        liveFocus = null,
                        runStartedAtMs = 0L,
                        steps = emptyList(),
                        messages = cur.messages.map { m ->
                            if (m.id == streamMsgId) m.copy(text = "⚠️ Không gửi được lệnh qua Google Drive 4G: ${err.message}") else m
                        }
                    )
                }
            }
        }
    }

    private fun runViaCloudGeminiAgent(
        thread: ConversationThread,
        prompt: String,
        attachments: List<ComposerAttachment> = emptyList()
    ) {
        activeJobs[thread.id]?.cancel()
        val job = viewModelScope.launch {
            val preset = runCatching { PermissionPreset.valueOf(thread.permissionPreset) }
                .getOrDefault(PermissionPreset.REQUEST_REVIEW)

            val collectedTools = mutableListOf<ToolCallRecord>()
            runCatching {
                app.geminiAgentEngine.runAgentTurn(
                    projectName = thread.projectName,
                    history = thread.messages.dropLast(1),
                    userPrompt = prompt,
                    model = thread.model,
                    effort = thread.effort,
                    permissionPreset = preset,
                    attachments = attachments,
                    onStepUpdate = { steps ->
                        app.conversationStore.updateById(thread.id) { it.copy(steps = steps) }
                    },
                    onFocusUpdate = { focus ->
                        app.conversationStore.updateById(thread.id) { it.copy(liveFocus = focus) }
                    },
                    onActivityUpdate = { acts ->
                        app.conversationStore.updateById(thread.id) { it.copy(activities = acts) }
                    },
                    onToolEvent = { record ->
                        val idx = collectedTools.indexOfFirst { it.id == record.id }
                        if (idx >= 0) collectedTools[idx] = record else collectedTools.add(record)
                    },
                    onRequestApproval = { approval ->
                        val deferred = CompletableDeferred<ApprovalDecision>()
                        pendingApprovals[thread.id] = deferred
                        app.conversationStore.updateById(thread.id) {
                            it.copy(status = "NEEDS_YOU", pendingApproval = approval)
                        }
                        NotificationHelper.notifyNeedsYou(
                            context = app,
                            threadId = thread.id,
                            title = thread.title,
                            summary = approval.description,
                            redactOnLockScreen = settings.value.redactLockScreenNotifications
                        )
                        try {
                            deferred.await()
                        } finally {
                            pendingApprovals.remove(thread.id)
                            app.conversationStore.updateById(thread.id) {
                                it.copy(status = "RUNNING", pendingApproval = null)
                            }
                        }
                    }
                )
            }.onSuccess { result ->
                val diffSummary = if (result.modifiedPaths.isNotEmpty() && !thread.projectName.isNullOrBlank()) {
                    val diffs = app.workspaceStorage.computeProjectDiffs(thread.projectName)
                    val add = diffs.sumOf { it.additions }
                    val del = diffs.sumOf { it.deletions }
                    "${diffs.size} tệp thay đổi (+$add -$del)"
                } else null

                val replyMsg = ChatMessage(
                    id = UUID.randomUUID().toString(),
                    role = "assistant",
                    text = result.finalText,
                    toolCalls = result.toolCalls,
                    artifactPath = result.artifactPath,
                    artifactTitle = result.artifactPath?.substringAfterLast('/'),
                    diffSummary = diffSummary
                )

                app.conversationStore.updateById(thread.id) { cur ->
                    cur.copy(
                        messages = cur.messages + replyMsg,
                        status = if (_ui.value.activeThreadId == thread.id) "IDLE" else "UNREAD",
                        liveFocus = null,
                        runStartedAtMs = 0L,
                        updatedAtMs = System.currentTimeMillis(),
                        pendingApproval = null
                    )
                }
                if (settings.value.isDriveSignedIn()) {
                    app.conversationStore.getById(thread.id)?.let { latest ->
                        viewModelScope.launch { app.driveSyncManager.pushAndroidConversation(latest) }
                    }
                }
                refreshLocalProjects()
                if (result.modifiedPaths.isNotEmpty() && !thread.projectName.isNullOrBlank()) {
                    loadProjectDiffs(thread.projectName)
                }
                NotificationHelper.notifyFinished(
                    context = app,
                    threadId = thread.id,
                    title = thread.title,
                    summary = result.finalText,
                    redactOnLockScreen = settings.value.redactLockScreenNotifications,
                    projectName = thread.projectName,
                    workedDurationMs = if (thread.runStartedAtMs > 0L) (System.currentTimeMillis() - thread.runStartedAtMs).coerceAtLeast(1000L) else 0L
                )
            }.onFailure { err ->
                val errMsg = ChatMessage(
                    id = UUID.randomUUID().toString(),
                    role = "assistant",
                    text = "⚠️ Không thể hoàn thành tác vụ: ${err.message}"
                )
                app.conversationStore.updateById(thread.id) { cur ->
                    cur.copy(
                        messages = cur.messages + errMsg,
                        steps = emptyList(),
                        liveFocus = null,
                        runStartedAtMs = 0L,
                        status = "IDLE",
                        updatedAtMs = System.currentTimeMillis(),
                        pendingApproval = null
                    )
                }
            }
            // Free temporary attachment cache files immediately to keep Android storage minimal
            attachments.forEach { a -> runCatching { File(a.localPath).delete() } }
        }
        activeJobs[thread.id] = job
    }

    fun setDeliveryStatus(
        kind: ComposerStatusKind,
        progressPercent: Int? = null,
        detail: String = "",
        canRetry: Boolean = false,
        failedThreadId: String? = null,
        failedPrompt: String? = null
    ) {
        deliveryClearJob?.cancel()
        val state = ComposerStatusState(
            kind = kind,
            progressPercent = progressPercent?.coerceIn(0, 100),
            detail = detail,
            canRetry = canRetry,
            failedThreadId = failedThreadId,
            failedPrompt = failedPrompt,
            updatedAtMs = System.currentTimeMillis()
        )
        _ui.update { it.copy(deliveryStatus = state) }
        if (kind == ComposerStatusKind.SENT) {
            deliveryClearJob = viewModelScope.launch {
                kotlinx.coroutines.delay(1800L)
                _ui.update { cur ->
                    if (cur.deliveryStatus?.kind == ComposerStatusKind.SENT) cur.copy(deliveryStatus = null) else cur
                }
            }
        }
    }

    fun clearDeliveryStatus() {
        deliveryClearJob?.cancel()
        _ui.update { it.copy(deliveryStatus = null) }
    }

    fun retryLastFailedSend() {
        val st = _ui.value.deliveryStatus ?: return
        val tid = st.failedThreadId ?: return
        val prompt = st.failedPrompt ?: return
        val savedAtts = lastFailedAttachments
        clearDeliveryStatus()
        if (savedAtts.isNotEmpty() && _ui.value.pendingAttachments.isEmpty()) {
            _ui.update { it.copy(pendingAttachments = savedAtts) }
        }
        sendMessageInThread(tid, prompt)
    }

    private fun markThreadFinishedBriefly(threadId: String) {
        finishedResetJobs[threadId]?.cancel()
        _ui.update { cur ->
            cur.copy(
                finishedBadgeThreadIds = cur.finishedBadgeThreadIds + threadId,
                errorBadgeByThread = cur.errorBadgeByThread - threadId
            )
        }
        // Exact 2-second Finished -> Ready transition as requested
        finishedResetJobs[threadId] = viewModelScope.launch {
            kotlinx.coroutines.delay(2000L)
            _ui.update { cur ->
                cur.copy(finishedBadgeThreadIds = cur.finishedBadgeThreadIds - threadId)
            }
        }
    }

    private fun markThreadStoppedBriefly(threadId: String) {
        stoppedResetJobs[threadId]?.cancel()
        _ui.update { cur -> cur.copy(stoppedBadgeThreadIds = cur.stoppedBadgeThreadIds + threadId) }
        stoppedResetJobs[threadId] = viewModelScope.launch {
            kotlinx.coroutines.delay(2200L)
            _ui.update { cur -> cur.copy(stoppedBadgeThreadIds = cur.stoppedBadgeThreadIds - threadId) }
        }
    }

    private fun runViaDesktopBridge(
        thread: ConversationThread,
        pc: PairedComputer,
        prompt: String,
        attachments: List<ComposerAttachment> = emptyList()
    ) {
        val streamMsgId = UUID.randomUUID().toString()
        val clientReqId = "req-${System.currentTimeMillis()}-${UUID.randomUUID().toString().take(6)}"
        val buffer = StringBuilder()
        val liveActivities = mutableListOf<com.antigravity.control.data.model.ActivityItem>()
        val modeLabel = when {
            pc.isInternetTunnelActive -> "${pc.name} · 🌐 Internet trực tiếp"
            pc.isTailscaleActive -> "${pc.name} · Tailscale"
            else -> "${pc.name} · LAN trực tiếp"
        }

        // Convert rich @[label](https://drive.google.com/...) into verbatim URL for Antigravity zin clipboard paste auto-chip!
        val promptForPc = prompt.replace(
            Regex("@\\[[^\\]]+\\]\\((https?://(?:drive|docs)\\.google\\.com/[^)]+)\\)"),
            "$1"
        )

        app.conversationStore.updateById(thread.id) { cur ->
            cur.copy(
                deviceId = pc.id,
                deviceLabel = modeLabel,
                runStartedAtMs = System.currentTimeMillis(),
                liveFocus = if (attachments.isNotEmpty()) {
                    "Đang tải ${attachments.size} tệp đính kèm lên ${pc.name}…"
                } else {
                    "Đang truyền & xác minh lệnh trên Antigravity zin (${pc.name})…"
                },
                steps = listOf(StepItem("Gửi hoàn chỉnh tới Antigravity trên ${pc.name}", done = false, active = true, status = "in_progress")),
                messages = cur.messages + ChatMessage(id = streamMsgId, role = "assistant", text = "")
            )
        }

        activeJobs[thread.id]?.cancel()
        activeJobs[thread.id] = viewModelScope.launch {
            // Step 1: Upload only attachments NOT already live-staged on PC composer!
            val uploadedPaths = mutableListOf<String>()
            val unstaged = attachments.filterNot { it.stagedOnPc && !it.pcLocalPath.isNullOrBlank() }
            if (unstaged.isNotEmpty()) {
                val totalBytesAll = unstaged.sumOf { runCatching { File(it.localPath).length() }.getOrDefault(0L) }.coerceAtLeast(1L)
                var completedBytes = 0L
                val batchId = "b-${System.currentTimeMillis()}-${UUID.randomUUID().toString().take(6)}"
                for ((idx, att) in unstaged.withIndex()) {
                    val fileSize = runCatching { File(att.localPath).length() }.getOrDefault(0L)
                    val basePct = 10 + ((completedBytes * 50) / totalBytesAll).toInt()
                    setDeliveryStatus(
                        ComposerStatusKind.SENDING,
                        progressPercent = basePct,
                        detail = "Đang tải tệp ${idx + 1}/${unstaged.size}: ${att.name}"
                    )
                    val upRes = app.desktopBridgeClient.uploadAttachment(pc, batchId, att) { sent, _ ->
                        val pct = (10 + (((completedBytes + sent).coerceAtMost(totalBytesAll) * 50) / totalBytesAll).toInt()).coerceIn(10, 62)
                        setDeliveryStatus(
                            ComposerStatusKind.SENDING,
                            progressPercent = pct,
                            detail = "Đang tải tệp ${idx + 1}/${unstaged.size}: ${att.name}"
                        )
                    }
                    if (upRes.isFailure) {
                        val errMsg = upRes.exceptionOrNull()?.message ?: "Không tải được tệp đính kèm"
                        lastFailedAttachments = attachments
                        setDeliveryStatus(
                            ComposerStatusKind.FAILED_TO_SEND,
                            detail = "Tải tệp ${att.name} thất bại: $errMsg",
                            canRetry = true,
                            failedThreadId = thread.id,
                            failedPrompt = prompt
                        )
                        app.conversationStore.updateById(thread.id) { cur ->
                            cur.copy(
                                status = "IDLE",
                                liveFocus = null,
                                runStartedAtMs = 0L,
                                steps = emptyList(),
                                messages = cur.messages.map { m ->
                                    if (m.id == streamMsgId) m.copy(text = "⚠️ Gửi thất bại: không tải lên được tệp **${att.name}** ($errMsg). Chưa bấm gửi trên Antigravity zin để tránh thiếu nội dung.") else m
                                }
                            )
                        }
                        return@launch
                    }
                    completedBytes += fileSize
                    uploadedPaths.add(upRes.getOrThrow().localPath)
                }
            } else {
                setDeliveryStatus(ComposerStatusKind.SENDING, progressPercent = 45, detail = "Đang chuyển toàn bộ câu lệnh sang ${pc.name}…")
            }

            // Step 2: Open streaming session with strict `verifyExact = true` and `attachmentPaths`
            val preset = runCatching { PermissionPreset.valueOf(thread.permissionPreset) }
                .getOrDefault(PermissionPreset.REQUEST_REVIEW)

            val payload = if (promptForPc.startsWith("/build ")) {
                app.desktopBridgeClient.buildShellExecPayload(thread.projectName, promptForPc.removePrefix("/build ").trim())
            } else {
                val resolvedCliModel = app.modelCatalogManager.resolveCliModelId(thread.model, thread.effort)
                app.desktopBridgeClient.buildAgyRunPayload(
                    project = thread.projectName,
                    prompt = promptForPc,
                    model = resolvedCliModel,
                    effort = thread.effort,
                    mode = preset.cliMode,
                    conversationId = thread.cliConversationId ?: thread.nativeConversationId,
                    clientReqId = clientReqId,
                    attachmentPaths = uploadedPaths,
                    verifyExact = true
                )
            }

            setDeliveryStatus(
                ComposerStatusKind.SENDING,
                progressPercent = if (uploadedPaths.isNotEmpty()) 65 else 60,
                detail = "Đang nhập & xác minh đầy đủ nội dung trên Antigravity zin…"
            )

            val ws = app.desktopBridgeClient.openStreamingSession(
                pc = pc,
                payloadJson = payload,
                onEvent = { ev ->
                    if (!ev.runId.isNullOrBlank()) {
                        activeBridgeRunIds[thread.id] = ev.runId
                    }
                    if (ev.type == "send_progress") {
                        when (ev.phase) {
                            "failed" -> {
                                lastFailedAttachments = attachments
                                val reason = when (ev.error) {
                                    "verify_mismatch" -> "Nội dung trên Antigravity zin chưa khớp đủ (${ev.text}). Đã chặn bấm Enter để tránh gửi thiếu!"
                                    "attachment_missing_on_pc" -> "Thiếu tệp đính kèm trên PC. Đã chặn gửi!"
                                    "attachment_paste_failed" -> "Không dán được tệp đính kèm vào Antigravity zin."
                                    else -> ev.error ?: "Gửi sang Antigravity zin thất bại"
                                }
                                setDeliveryStatus(
                                    ComposerStatusKind.FAILED_TO_SEND,
                                    detail = reason,
                                    canRetry = true,
                                    failedThreadId = thread.id,
                                    failedPrompt = prompt
                                )
                            }
                            "sent" -> {
                                setDeliveryStatus(
                                    ComposerStatusKind.SENT,
                                    progressPercent = 100,
                                    detail = "Đã xác minh đủ nội dung & tệp đính kèm trên Antigravity zin!"
                                )
                            }
                            else -> {
                                val phaseDetail = when (ev.phase) {
                                    "attaching_files" -> "Đang chèn tệp đính kèm vào Antigravity zin…"
                                    "writing_text" -> "Đang dán & xác minh ký tự trên Antigravity zin…"
                                    "sending_api" -> "Đang gửi qua Antigravity API…"
                                    else -> "Đang gửi sang Antigravity zin…"
                                }
                                setDeliveryStatus(
                                    ComposerStatusKind.SENDING,
                                    progressPercent = ev.percent ?: 78,
                                    detail = phaseDetail
                                )
                            }
                        }
                        return@openStreamingSession
                    }
                    if (ev.pendingApproval != null) {
                        app.conversationStore.updateById(thread.id) { cur ->
                            cur.copy(
                                status = "NEEDS_YOU",
                                pendingApproval = ev.pendingApproval,
                                liveFocus = "Cần bạn xác nhận: ${ev.pendingApproval.title}"
                            )
                        }
                        NotificationHelper.notifyNeedsYou(
                            context = app,
                            threadId = thread.id,
                            title = thread.title,
                            summary = ev.pendingApproval.description,
                            redactOnLockScreen = settings.value.redactLockScreenNotifications
                        )
                        return@openStreamingSession
                    }
                    if (!ev.conversationId.isNullOrBlank()) {
                        app.conversationStore.updateById(thread.id) { cur ->
                            cur.copy(cliConversationId = ev.conversationId)
                        }
                    }
                    if (!ev.focusHint.isNullOrBlank()) {
                        app.conversationStore.updateById(thread.id) { cur ->
                            cur.copy(liveFocus = ev.focusHint)
                        }
                    }
                    if (ev.stepType == "tool_call" || ev.stepType == "command" || ev.stepType == "thinking") {
                        val label = ev.focusHint ?: "PC: ${ev.stepType}"
                        val actId = "pc-${ev.stepType}-${liveActivities.size}"
                        liveActivities.add(
                            com.antigravity.control.data.model.ActivityItem(
                                id = actId,
                                label = label,
                                kind = ev.stepType,
                                status = if (ev.stepState == "DONE") "done" else "running"
                            )
                        )
                        app.conversationStore.updateById(thread.id) { cur ->
                            cur.copy(activities = liveActivities.takeLast(20))
                        }
                    }
                    if (ev.kind == "agy_result" && !ev.finalResponse.isNullOrBlank()) {
                        buffer.setLength(0)
                        buffer.append(ev.finalResponse.trim())
                        val snapshot = buffer.toString()
                        app.conversationStore.updateById(thread.id) { cur ->
                            cur.copy(
                                messages = cur.messages.map { m ->
                                    if (m.id == streamMsgId) m.copy(text = snapshot) else m
                                }
                            )
                        }
                    } else if (ev.text.isNotBlank()) {
                        if (!ev.isDelta && buffer.isNotEmpty()) buffer.append("\n")
                        buffer.append(ev.text)
                        val snapshot = buffer.toString()
                        app.conversationStore.updateById(thread.id) { cur ->
                            cur.copy(
                                messages = cur.messages.map { m ->
                                    if (m.id == streamMsgId) m.copy(text = snapshot) else m
                                }
                            )
                        }
                    }
                    if (ev.type == "run_complete") {
                        val exitOk = (ev.exitCode ?: 0) == 0
                        if (exitOk) {
                            setDeliveryStatus(ComposerStatusKind.SENT, progressPercent = 100, detail = "Đã gửi & xác minh hoàn tất trên ${pc.name}")
                            markThreadFinishedBriefly(thread.id)
                        } else {
                            lastFailedAttachments = attachments
                            val failMsg = when (ev.error) {
                                "verify_mismatch" -> "Nội dung trên Antigravity zin chưa khớp đầy đủ với bản gốc. Đã dừng trước khi bấm Enter!"
                                "attachment_missing_on_pc" -> "Không tìm thấy tệp đính kèm trên PC."
                                else -> "Lệnh trên ${pc.name} kết thúc với mã lỗi ${ev.exitCode ?: 1}."
                            }
                            setDeliveryStatus(
                                ComposerStatusKind.FAILED_TO_SEND,
                                detail = failMsg,
                                canRetry = true,
                                failedThreadId = thread.id,
                                failedPrompt = prompt
                            )
                            _ui.update { cur -> cur.copy(errorBadgeByThread = cur.errorBadgeByThread + (thread.id to failMsg)) }
                        }
                        val fallbackEmpty = if (buffer.isBlank()) {
                            if (exitOk) "Đã hoàn tất tác vụ trực tiếp trên ${pc.name}."
                            else "⚠️ Gửi thất bại / dừng trước khi bấm Enter (${ev.error ?: "exit ${ev.exitCode}"})."
                        } else buffer.toString()
                        app.conversationStore.updateById(thread.id) { cur ->
                            cur.copy(
                                status = "IDLE",
                                liveFocus = null,
                                runStartedAtMs = 0L,
                                steps = if (exitOk) listOf(StepItem("Hoàn tất trực tiếp trên ${pc.name}", done = true, active = false, status = "done")) else emptyList(),
                                activities = cur.activities.map { it.copy(status = "done") },
                                messages = cur.messages.map { m ->
                                    if (m.id == streamMsgId) m.copy(text = fallbackEmpty) else m
                                },
                                updatedAtMs = System.currentTimeMillis()
                            )
                        }
                        if (exitOk) {
                            NotificationHelper.notifyFinished(
                                context = app,
                                threadId = thread.id,
                                title = thread.title,
                                summary = fallbackEmpty,
                                redactOnLockScreen = settings.value.redactLockScreenNotifications,
                                projectName = thread.projectName,
                                workedDurationMs = if (thread.runStartedAtMs > 0L) (System.currentTimeMillis() - thread.runStartedAtMs).coerceAtLeast(1000L) else 0L
                            )
                        }
                    }
                },
                onClosed = {
                    activeBridgeSockets.remove(thread.id)
                    activeBridgeRunIds.remove(thread.id)
                    app.conversationStore.updateById(thread.id) { cur ->
                        if (cur.status == "RUNNING") {
                            cur.copy(
                                status = "IDLE",
                                liveFocus = null,
                                runStartedAtMs = 0L,
                                steps = cur.steps.map { it.copy(active = false) }
                            )
                        } else cur
                    }
                },
                onFailure = { err ->
                    activeBridgeSockets.remove(thread.id)
                    activeBridgeRunIds.remove(thread.id)
                    lastFailedAttachments = attachments
                    setDeliveryStatus(
                        ComposerStatusKind.FAILED_TO_SEND,
                        detail = "Mất kết nối Desktop Bridge (${pc.name}): $err",
                        canRetry = true,
                        failedThreadId = thread.id,
                        failedPrompt = prompt
                    )
                    app.conversationStore.updateById(thread.id) { cur ->
                        cur.copy(
                            status = "IDLE",
                            liveFocus = null,
                            runStartedAtMs = 0L,
                            steps = emptyList(),
                            messages = cur.messages.map { m ->
                                if (m.id == streamMsgId) {
                                    m.copy(text = "⚠️ Không thể kết nối Desktop Bridge (${pc.name}): $err\n\nBạn có thể bấm **Thử gửi lại** trên thanh trạng thái hoặc chọn **Cloud · Google Drive** để chạy dự phòng.")
                                } else m
                            }
                        )
                    }
                }
            )
            activeBridgeSockets[thread.id] = ws
        }
    }

    fun resolveApproval(threadId: String, decision: ApprovalDecision) {
        val localPending = pendingApprovals[threadId]
        if (localPending != null) {
            localPending.complete(decision)
            return
        }
        // Remote 2-way approval over LAN / Global Internet WSS back to PC `agy.exe`!
        val runId = activeBridgeRunIds[threadId]
        val thread = app.conversationStore.getById(threadId)
        val approvalId = thread?.pendingApproval?.id.orEmpty()
        app.conversationStore.updateById(threadId) { cur ->
            cur.copy(status = "RUNNING", pendingApproval = null, liveFocus = "Đã gửi xác nhận về Antigravity PC…")
        }
        if (!runId.isNullOrBlank()) {
            val ws = activeBridgeSockets[threadId]
            val payload = app.desktopBridgeClient.buildApprovalResponsePayload(
                runId = runId,
                approvalId = approvalId,
                approved = decision.approved,
                allowForConversation = decision.allowForConversation,
                instruction = decision.instruction
            )
            ws?.send(payload)
            val pc = settings.value.pairedComputers.find { it.id == thread?.deviceId && it.isOnline }
                ?: settings.value.pairedComputers.firstOrNull { it.isOnline }
            if (pc != null) {
                viewModelScope.launch {
                    app.desktopBridgeClient.sendApprovalResponse(
                        pc = pc,
                        runId = runId,
                        approvalId = approvalId,
                        approved = decision.approved,
                        allowForConversation = decision.allowForConversation,
                        instruction = decision.instruction
                    )
                }
            }
        }
    }

    fun stopThread(threadId: String) {
        activeJobs[threadId]?.cancel()
        activeJobs.remove(threadId)
        activeBridgeSockets[threadId]?.close(1000, "Cancelled by user")
        activeBridgeSockets.remove(threadId)
        pendingApprovals[threadId]?.complete(ApprovalDecision(approved = false, instruction = "Người dùng đã dừng tác vụ"))
        markThreadStoppedBriefly(threadId)
        app.conversationStore.updateById(threadId) {
            it.copy(
                status = "IDLE",
                liveFocus = null,
                runStartedAtMs = 0L,
                pendingApproval = null,
                steps = it.steps.map { s -> s.copy(active = false) }
            )
        }
    }

    fun resolveComposerStatus(
        thread: ConversationThread?,
        uiState: UiState = _ui.value,
        appSettings: AppSettings = settings.value
    ): ComposerStatusState {
        // 1. Highest priority: active delivery state (Sending % / Failed to send / Sent)
        val delivery = uiState.deliveryStatus
        if (delivery != null) {
            when (delivery.kind) {
                ComposerStatusKind.SENDING, ComposerStatusKind.FAILED_TO_SEND -> return delivery
                ComposerStatusKind.SENT -> {
                    // If AI already entered Thinking/Planning/Executing, jump straight into live AI phase!
                    if (thread?.status != "RUNNING") return delivery
                }
                else -> {}
            }
        }

        // 2. Waiting for explicit approval / question
        if (thread?.pendingApproval != null || thread?.status == "NEEDS_YOU") {
            return ComposerStatusState(
                kind = ComposerStatusKind.WAITING_APPROVAL,
                detail = thread?.pendingApproval?.title ?: "Cần xác nhận từ người dùng"
            )
        }

        // 3. Review / Pending file changes waiting for Accept/Reject
        val hasReview = uiState.pendingReviewChanges.hasAcceptAll ||
            uiState.pendingReviewChanges.hasRejectAll ||
            uiState.pendingReviewChanges.files.isNotEmpty()
        if (hasReview) {
            return ComposerStatusState(
                kind = ComposerStatusKind.REVIEW,
                detail = uiState.pendingReviewChanges.headerText.ifBlank {
                    "Có ${uiState.pendingReviewChanges.files.size} tệp thay đổi chờ duyệt"
                }
            )
        }

        // 4. Live running AI phase: Planning... / Thinking... / Executing...
        if (thread?.status == "RUNNING") {
            val focus = thread.liveFocus.orEmpty()
            val focusLow = focus.lowercase()
            val lastAct = thread.activities.lastOrNull()
            val phaseLow = thread.agentPhase.lowercase()
            return when {
                phaseLow == "planning" || focusLow.contains("plan") || focusLow.contains("kế hoạch") || focusLow.contains("thiết kế") ->
                    ComposerStatusState(ComposerStatusKind.PLANNING, detail = focus.ifBlank { "AI đang lập kế hoạch hành động" })
                phaseLow == "thinking" || focusLow.contains("think") || focusLow.contains("suy nghĩ") || focusLow.contains("phân tích") ||
                    (lastAct == null || lastAct.kind == "thinking") ->
                    ComposerStatusState(ComposerStatusKind.THINKING, detail = focus.ifBlank { "AI đang phân tích yêu cầu" })
                else ->
                    ComposerStatusState(ComposerStatusKind.EXECUTING, detail = focus.ifBlank { lastAct?.label ?: "AI đang thực thi tác vụ" })
            }
        }

        // 5. Stopped badge (briefly after user taps Stop)
        if (thread != null && thread.id in uiState.stoppedBadgeThreadIds) {
            return ComposerStatusState(ComposerStatusKind.STOPPED, detail = "Đã dừng tác vụ theo yêu cầu")
        }

        // 6. Finished badge (exact 2s auto-transition -> Ready!)
        if (thread != null && thread.id in uiState.finishedBadgeThreadIds) {
            return ComposerStatusState(ComposerStatusKind.FINISHED, detail = "Toàn bộ bước thực thi đã kết thúc")
        }

        // 7. Error badge
        val errDetail = thread?.let { uiState.errorBadgeByThread[it.id] }
        if (!errDetail.isNullOrBlank()) {
            return ComposerStatusState(ComposerStatusKind.ERROR, detail = errDetail)
        }

        // 8. Queued messages waiting for agent turn
        if (uiState.queuedMessages.isNotEmpty()) {
            return ComposerStatusState(
                ComposerStatusKind.QUEUED,
                detail = "${uiState.queuedMessages.size} lệnh đang xếp hàng chờ gửi sau khi AI hoàn tất"
            )
        }

        // 9. Google Drive sync active
        if (uiState.isSyncingDrive) {
            return ComposerStatusState(ComposerStatusKind.SYNCING, detail = "Đang đồng bộ dữ liệu với Google Drive")
        }

        // 10. Offline indicator when targeting PC without any live connection
        val targetingPc = uiState.selectedDeviceId != "cloud-drive" && appSettings.pairedComputers.isNotEmpty()
        val anyOnline = appSettings.pairedComputers.any { it.isOnline }
        if (targetingPc && !anyOnline && !appSettings.isDriveSignedIn()) {
            return ComposerStatusState(ComposerStatusKind.OFFLINE, detail = "Không có kết nối tới PC hoặc Google Drive")
        }

        // 11. Default: Ready / Sẵn sàng
        return ComposerStatusState(ComposerStatusKind.READY, detail = "Tác nhân đã sẵn sàng nhận lệnh tiếp theo")
    }

    fun togglePinThread(threadId: String) {
        app.conversationStore.updateById(threadId) { it.copy(pinned = !it.pinned) }
    }

    fun toggleArchiveThread(threadId: String) {
        app.conversationStore.updateById(threadId) { it.copy(archived = !it.archived) }
    }

    fun deleteThread(threadId: String) {
        stopThread(threadId)
        app.conversationStore.delete(threadId)
        if (_ui.value.activeThreadId == threadId) _ui.update { it.copy(activeThreadId = null) }
    }

    // Optional Desktop Bridge Live Build / Terminal Runner
    fun runBridgeTerminalCommand(pc: PairedComputer, projectName: String?, command: String) {
        stopBridgeTerminal()
        _ui.update {
            it.copy(
                terminalRunning = true,
                terminalOutput = "$ $command\n[PC: ${pc.name} | Dự án: ${projectName ?: "Root"}]\n\n"
            )
        }
        val payload = app.desktopBridgeClient.buildShellExecPayload(projectName, command)
        terminalSocket = app.desktopBridgeClient.openStreamingSession(
            pc = pc,
            payloadJson = payload,
            onEvent = { ev ->
                if (ev.runId != null) terminalRunId = ev.runId
                if (ev.text.isNotBlank()) {
                    _ui.update { it.copy(terminalOutput = it.terminalOutput + ev.text) }
                }
                if (ev.type == "run_complete") {
                    _ui.update {
                        it.copy(
                            terminalRunning = false,
                            terminalOutput = it.terminalOutput + "\n\n[Hoàn tất — Exit code: ${ev.exitCode ?: 0}]\n"
                        )
                    }
                }
            },
            onClosed = {
                _ui.update { it.copy(terminalRunning = false) }
            },
            onFailure = { err ->
                _ui.update {
                    it.copy(
                        terminalRunning = false,
                        terminalOutput = it.terminalOutput + "\n[Lỗi kết nối: $err]\n"
                    )
                }
            }
        )
    }

    fun stopBridgeTerminal() {
        cloudCommandJob?.cancel()
        cloudCommandJob = null
        val runId = terminalRunId
        if (runId != null) {
            terminalSocket?.send(app.desktopBridgeClient.buildStopPayload(runId))
        }
        terminalSocket?.close(1000, "Stopped")
        terminalSocket = null
        terminalRunId = null
        _ui.update { it.copy(terminalRunning = false) }
    }

    // --- Direct In-App Update via GitHub Releases (Android 8.0+) ---

    fun checkForUpdates(silent: Boolean = false) {
        val repo = settings.value.githubRepo.trim()
        val token = settings.value.githubToken.trim()
        if (repo.isBlank()) {
            if (!silent) showMessage("Chưa nhập tên GitHub repo (owner/repo)")
            return
        }

        viewModelScope.launch {
            _updateState.update {
                it.copy(
                    status = UpdateStatus.CHECKING,
                    currentVersion = BuildConfig.VERSION_NAME,
                    message = "Đang kiểm tra bản phát hành mới trên GitHub…"
                )
            }
            runCatching { app.appUpdateManager.fetchLatestRelease(repo, token) }
                .onSuccess { release ->
                    if (release == null) {
                        _updateState.update {
                            it.copy(
                                status = UpdateStatus.UP_TO_DATE,
                                latestRelease = null,
                                message = "Chưa có bản phát hành (Release) nào trên $repo"
                            )
                        }
                        if (!silent) showMessage("Chưa có bản phát hành mới trên GitHub")
                    } else if (AppUpdateManager.isNewerVersion(release.versionName, BuildConfig.VERSION_NAME)) {
                        _updateState.update {
                            it.copy(
                                status = UpdateStatus.UPDATE_AVAILABLE,
                                latestRelease = release,
                                message = "Có phiên bản mới ${release.tagName} (hiện tại v${BuildConfig.VERSION_NAME})"
                            )
                        }
                        NotificationHelper.notifyUpdateAvailable(
                            context = app,
                            versionName = release.versionName,
                            tagName = release.tagName,
                            title = release.title,
                            changelog = release.changelog,
                            force = !silent
                        )
                        if (!silent) showMessage("Có phiên bản mới ${release.tagName}!")
                    } else {
                        _updateState.update {
                            it.copy(
                                status = UpdateStatus.UP_TO_DATE,
                                latestRelease = release,
                                message = "Bạn đang dùng phiên bản mới nhất (v${BuildConfig.VERSION_NAME})"
                            )
                        }
                        if (!silent) showMessage("Bạn đang dùng bản mới nhất (v${BuildConfig.VERSION_NAME})")
                    }
                }
                .onFailure { err ->
                    _updateState.update {
                        it.copy(
                            status = if (silent) UpdateStatus.IDLE else UpdateStatus.ERROR,
                            message = if (silent) null else "Không thể kiểm tra cập nhật: ${err.message}"
                        )
                    }
                    if (!silent) showMessage("Lỗi kiểm tra cập nhật: ${err.message}")
                }
        }
    }

    fun downloadAndInstallUpdate(context: Context) {
        val release = _updateState.value.latestRelease ?: return
        if (release.apkDownloadUrl.isBlank()) {
            showMessage("Bản phát hành ${release.tagName} chưa đính kèm tệp .apk")
            return
        }

        updateDownloadJob?.cancel()
        updateDownloadJob = viewModelScope.launch {
            _updateState.update {
                it.copy(
                    status = UpdateStatus.DOWNLOADING,
                    downloadProgress = 0f,
                    downloadedBytes = 0L,
                    totalBytes = release.apkSizeBytes,
                    message = "Đang tải ${release.apkName}…"
                )
            }
            runCatching {
                app.appUpdateManager.downloadApk(
                    release = release,
                    githubToken = settings.value.githubToken
                ) { downloaded, total, progress ->
                    _updateState.update {
                        it.copy(
                            downloadedBytes = downloaded,
                            totalBytes = total,
                            downloadProgress = progress
                        )
                    }
                }
            }.onSuccess { apkFile ->
                _updateState.update {
                    it.copy(
                        downloadedApkPath = apkFile.absolutePath,
                        downloadProgress = 1f
                    )
                }
                triggerInstallDownloadedApk(context)
            }.onFailure { err ->
                _updateState.update {
                    it.copy(
                        status = UpdateStatus.ERROR,
                        message = "Tải bản cập nhật thất bại: ${err.message}"
                    )
                }
                showMessage("Tải cập nhật thất bại: ${err.message}")
            }
        }
    }

    fun triggerInstallDownloadedApk(context: Context) {
        val path = _updateState.value.downloadedApkPath ?: return
        val file = File(path)
        if (!file.exists()) {
            _updateState.update {
                it.copy(status = UpdateStatus.UPDATE_AVAILABLE, downloadedApkPath = null)
            }
            return
        }

        if (!app.appUpdateManager.canRequestPackageInstalls()) {
            _updateState.update {
                it.copy(
                    status = UpdateStatus.NEEDS_INSTALL_PERMISSION,
                    message = "Cần bật quyền \"Cài đặt ứng dụng không xác định\" cho Antigravity Control trên Android 8+."
                )
            }
            runCatching { context.startActivity(app.appUpdateManager.buildInstallPermissionIntent()) }
            return
        }

        _updateState.update {
            it.copy(
                status = UpdateStatus.READY_TO_INSTALL,
                message = "Đang mở trình cài đặt Android…"
            )
        }
        runCatching { app.appUpdateManager.installApk(file) }
            .onFailure { err -> showMessage("Không thể mở trình cài đặt APK: ${err.message}") }
    }

    fun cancelUpdateDownload() {
        updateDownloadJob?.cancel()
        updateDownloadJob = null
        _updateState.update {
            it.copy(
                status = if (it.latestRelease != null) UpdateStatus.UPDATE_AVAILABLE else UpdateStatus.IDLE,
                downloadProgress = 0f
            )
        }
    }

    // --- Antigravity Quota (Multi-Account PC Bridge + Auto-Discover LAN + Google Drive + WebView + Widget/Pin) ---

    fun refreshQuotaAll(silent: Boolean = false, forcePcRefresh: Boolean = false) {
        if (_ui.value.isRefreshingQuota) return
        viewModelScope.launch {
            _ui.update { it.copy(isRefreshingQuota = true) }
            val s = settings.value
            var synced = false

            // 1. Try online paired PCs (LAN or Tailscale)
            val onlinePc = s.pairedComputers.firstOrNull { it.isOnline }
            if (onlinePc != null) {
                val host = if (onlinePc.isTailscaleActive && !onlinePc.tailscaleHost.isNullOrBlank()) {
                    onlinePc.tailscaleHost
                } else onlinePc.lanHost
                val res = if (forcePcRefresh) {
                    app.quotaRepository.triggerRemoteRefresh(host, onlinePc.port, onlinePc.token)
                } else {
                    app.quotaRepository.fetchFromHost(host, onlinePc.port, onlinePc.token)
                }
                if (res.isSuccess) synced = true
            }

            // 2. Try last discovered Laptop (port 4810 or legacy 47822)
            if (!synced && s.lastQuotaPcHost.isNotBlank()) {
                val res = app.quotaRepository.fetchFromHost(s.lastQuotaPcHost, s.lastQuotaPcPort)
                if (res.isSuccess) synced = true
            }

            // 3. Fallback Cloud-First: Pull `AntigravityControl/quota/accounts.json` from Google Drive (PC OFF!)
            if (!synced && s.isDriveSignedIn()) {
                val res = app.quotaRepository.fetchFromGoogleDrive()
                if (res.isSuccess) synced = true
            }

            syncQuotaSurfaces()
            _ui.update { it.copy(isRefreshingQuota = false) }
            if (!silent) {
                val count = quotaAccounts.value.size
                showMessage(
                    if (synced) "Đã cập nhật Antigravity Quota ($count tài khoản)"
                    else "Chưa kết nối được PC hoặc Drive. Hãy dùng \"Tự tìm Laptop\" hoặc tab Đăng nhập Web."
                )
            }
        }
    }

    fun scanLaptopsForQuota() {
        if (_ui.value.isScanningLaptops) return
        viewModelScope.launch {
            _ui.update { it.copy(isScanningLaptops = true) }
            val found = app.quotaRepository.discoverLaptopsOnLan()
            _ui.update { it.copy(isScanningLaptops = false, discoveredQuotaHosts = found) }
            if (found.isNotEmpty()) {
                val first = found.first()
                syncQuotaFromHost(first.host, first.port)
            } else {
                showMessage("Không tìm thấy Laptop trên Wi-Fi (cổng 4810 / 47822). Hãy bật Antigravity Control Support trên PC.")
            }
        }
    }

    fun syncQuotaFromHost(host: String, port: Int, token: String = "") {
        viewModelScope.launch {
            _ui.update { it.copy(isRefreshingQuota = true) }
            val res = app.quotaRepository.fetchFromHost(host.trim(), port, token)
            _ui.update { it.copy(isRefreshingQuota = false) }
            res.onSuccess { list ->
                syncQuotaSurfaces()
                showMessage("Đã đồng bộ ${list.size} tài khoản Quota từ $host:$port")
            }.onFailure { err ->
                showMessage("Không kết nối được $host:$port: ${err.message}")
            }
        }
    }

    fun syncQuotaFromDrive() {
        if (!settings.value.isDriveSignedIn()) {
            showMessage("Hãy đăng nhập Google trước để lấy Quota từ Google Drive khi tắt PC.")
            return
        }
        viewModelScope.launch {
            _ui.update { it.copy(isRefreshingQuota = true) }
            val res = app.quotaRepository.fetchFromGoogleDrive()
            _ui.update { it.copy(isRefreshingQuota = false) }
            res.onSuccess { list ->
                syncQuotaSurfaces()
                showMessage("Đã đồng bộ ${list.size} tài khoản Quota từ Google Drive!")
            }.onFailure { err ->
                showMessage("Chưa có dữ liệu Quota trên Drive: ${err.message}")
            }
        }
    }

    fun ingestWebQuotaJson(rawJson: String) {
        val acc = app.quotaRepository.ingestStandaloneWebPayload(rawJson)
        if (acc != null) {
            syncQuotaSurfaces()
            showMessage("Đã lưu & đồng bộ Quota: ${acc.email} (5h: ${acc.gemini5h?.percentLeft ?: "-"}%, Tuần: ${acc.geminiWeekly?.percentLeft ?: "-"}%)")
            registerAccountOnPcAsync(acc)
        }
    }

    private fun registerSignedInAccountToQuota(email: String, label: String) {
        val clean = email.trim().lowercase()
        if (!clean.contains("@")) return
        val acc = QuotaAccount(
            id = clean,
            email = clean,
            label = label.ifBlank { clean },
            source = "Android Google",
            updatedAtIso = java.time.Instant.now().toString()
        )
        app.quotaRepository.mergeAccounts(listOf(acc))
        syncQuotaSurfaces()
        registerAccountOnPcAsync(acc)
    }

    private fun registerAccountOnPcAsync(acc: QuotaAccount) {
        viewModelScope.launch(Dispatchers.IO) {
            val onlinePc = settings.value.pairedComputers.firstOrNull { it.isOnline }
            if (onlinePc != null && !onlinePc.isDuoRelayActive) {
                app.quotaRepository.registerAccountToPc(onlinePc.activeBaseUrl(), onlinePc.token, acc)
            } else if (onlinePc != null && onlinePc.isDuoRelayActive) {
                app.duoRelayClient.sendEncryptedCommand(
                    onlinePc,
                    buildJsonObject {
                        put("type", "quota_register_account")
                        put("account", buildJsonObject {
                            put("id", acc.id)
                            put("email", acc.email)
                            put("label", acc.label)
                            put("source", acc.source)
                            if (!acc.plan.isNullOrBlank()) put("plan", acc.plan)
                        })
                    },
                    timeoutMs = 8000L
                )
            }
        }
    }

    fun switchQuotaAccount(email: String) {
        val clean = email.trim().lowercase()
        if (clean.isBlank() || _ui.value.switchingQuotaEmail != null) return
        viewModelScope.launch {
            _ui.update { it.copy(switchingQuotaEmail = clean) }
            showMessage("⇄ Đang khởi tạo đổi tài khoản từ xa sang $clean (agy login --no-browser)…")

            // 1. Find an already-online PC, OR probe paired PCs immediately on LAN/Tailscale/Tunnel/DUO!
            var targetPc = settings.value.pairedComputers.firstOrNull { it.isOnline }
            if (targetPc == null && settings.value.pairedComputers.isNotEmpty()) {
                for (pc in settings.value.pairedComputers) {
                    val h = app.desktopBridgeClient.checkHealth(pc)
                    if (h.online) {
                        targetPc = pc.copy(
                            isOnline = true,
                            isTailscaleActive = h.viaTailscale,
                            isInternetTunnelActive = h.viaInternetTunnel,
                            isDuoRelayActive = false,
                            tunnelUrl = h.tunnelUrl ?: pc.tunnelUrl
                        )
                        break
                    }
                    val beacon = runCatching { app.duoRelayClient.fetchBeacon(pc, timeoutMs = 2500L) }.getOrNull()
                    if (beacon != null) {
                        targetPc = pc.copy(isOnline = true, isDuoRelayActive = true, duoRelayReady = true)
                        break
                    }
                }
            }

            // 2. Fallback to lastQuotaPcHost if user synced Quota on LAN without QR pairing
            val fallbackHost = settings.value.lastQuotaPcHost.trim()
            val fallbackPort = settings.value.lastQuotaPcPort.takeIf { it > 0 } ?: 4810
            val fallbackToken = settings.value.pairedComputers
                .firstOrNull { it.lanHost == fallbackHost || it.tailscaleHost == fallbackHost }
                ?.token.orEmpty()

            var startedRemote = false
            val resultMsg = when {
                targetPc != null && !targetPc.isDuoRelayActive -> {
                    val res = app.quotaRepository.startRemoteSwitchOnPc(targetPc.activeBaseUrl(), targetPc.token, clean)
                    res.fold(
                        onSuccess = { st ->
                            if (st.alreadyActive) {
                                "✓ ${st.message.ifBlank { "Antigravity zin đang dùng sẵn $clean" }}"
                            } else if (st.authUrl.isNotBlank()) {
                                startedRemote = true
                                val sess = RemoteQuotaSwitchSession(
                                    sessionId = st.sessionId,
                                    targetEmail = clean,
                                    authUrl = st.authUrl,
                                    baseUrl = targetPc.activeBaseUrl(),
                                    token = targetPc.token
                                )
                                _ui.update { it.copy(remoteSwitchSession = sess) }
                                openExternalAuthUrl(st.authUrl)
                                "Mở Chrome trên điện thoại → chọn $clean → dán mã xác nhận vào hộp thoại."
                            } else {
                                "⚠️ PC chưa trả về đường dẫn đăng nhập Google."
                            }
                        },
                        onFailure = { err -> "⚠️ Đổi tài khoản thất bại: ${err.message}" }
                    )
                }
                targetPc != null && targetPc.isDuoRelayActive -> {
                    val resp = app.duoRelayClient.sendEncryptedCommand(
                        targetPc,
                        buildJsonObject {
                            put("type", "quota_switch_remote_start")
                            put("email", clean)
                        },
                        timeoutMs = 30_000L
                    )
                    val qElem = resp?.get("quota")?.toString()
                    if (!qElem.isNullOrBlank() && qElem != "null") {
                        app.quotaRepository.ingestQuotaSnapshotJson(qElem)
                    }
                    if (resp?.get("ok")?.jsonPrimitive?.content == "true") {
                        val already = resp["alreadyActive"]?.jsonPrimitive?.content == "true"
                        val authUrl = resp["authUrl"]?.jsonPrimitive?.content.orEmpty()
                        val sessionId = resp["sessionId"]?.jsonPrimitive?.content.orEmpty()
                        if (already) {
                            "✓ Antigravity zin đang dùng sẵn $clean"
                        } else if (authUrl.isNotBlank()) {
                            startedRemote = true
                            val sess = RemoteQuotaSwitchSession(
                                sessionId = sessionId,
                                targetEmail = clean,
                                authUrl = authUrl,
                                duoPcId = targetPc.id
                            )
                            _ui.update { it.copy(remoteSwitchSession = sess) }
                            openExternalAuthUrl(authUrl)
                            "Mở Chrome trên điện thoại → chọn $clean → dán mã xác nhận vào hộp thoại."
                        } else {
                            "⚠️ PC chưa trả về đường dẫn đăng nhập Google."
                        }
                    } else {
                        "⚠️ ${resp?.get("error")?.jsonPrimitive?.content ?: "Không thể khởi tạo đổi tài khoản qua DUO Relay"}"
                    }
                }
                fallbackHost.isNotBlank() && fallbackPort != 47822 -> {
                    val base = "http://$fallbackHost:$fallbackPort"
                    val res = app.quotaRepository.startRemoteSwitchOnPc(base, fallbackToken, clean)
                    res.fold(
                        onSuccess = { st ->
                            if (st.alreadyActive) {
                                "✓ ${st.message.ifBlank { "Antigravity zin đang dùng sẵn $clean" }}"
                            } else if (st.authUrl.isNotBlank()) {
                                startedRemote = true
                                val sess = RemoteQuotaSwitchSession(
                                    sessionId = st.sessionId,
                                    targetEmail = clean,
                                    authUrl = st.authUrl,
                                    baseUrl = base,
                                    token = fallbackToken
                                )
                                _ui.update { it.copy(remoteSwitchSession = sess) }
                                openExternalAuthUrl(st.authUrl)
                                "Mở Chrome trên điện thoại → chọn $clean → dán mã xác nhận vào hộp thoại."
                            } else {
                                "⚠️ PC chưa trả về đường dẫn đăng nhập Google."
                            }
                        },
                        onFailure = { err ->
                            if (err.message?.contains("401") == true) {
                                "⚠️ Hãy quét mã QR ghép đôi PC 1 lần để cấp quyền đổi tài khoản từ xa."
                            } else {
                                "⚠️ Đổi tài khoản thất bại: ${err.message}"
                            }
                        }
                    )
                }
                else -> "⚠️ Không kết nối được máy tính Windows — hãy mở Antigravity Control Support trên PC và kiểm tra LAN/QR."
            }
            syncQuotaSurfaces()
            if (!startedRemote) {
                _ui.update { it.copy(switchingQuotaEmail = null) }
            }
            showMessage(resultMsg)
        }
    }

    fun openExternalAuthUrl(url: String) {
        if (url.isBlank()) return
        runCatching {
            val intent = CustomTabsIntent.Builder().build()
            intent.intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            intent.launchUrl(app, Uri.parse(url))
        }.onFailure {
            runCatching {
                val i = android.content.Intent(android.content.Intent.ACTION_VIEW, Uri.parse(url)).apply {
                    addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                app.startActivity(i)
            }
        }
    }

    fun submitRemoteQuotaCode(code: String) {
        val sess = _ui.value.remoteSwitchSession ?: return
        val cleanCode = code.trim()
        if (cleanCode.isBlank() || sess.isSubmittingCode) return
        viewModelScope.launch {
            _ui.update { it.copy(remoteSwitchSession = sess.copy(isSubmittingCode = true, errorMessage = null)) }
            val resultMsg: Result<String> = if (!sess.duoPcId.isNullOrBlank()) {
                val pc = settings.value.pairedComputers.find { it.id == sess.duoPcId }
                if (pc == null) {
                    Result.failure(Exception("Không tìm thấy PC đã ghép đôi."))
                } else {
                    val resp = app.duoRelayClient.sendEncryptedCommand(
                        pc,
                        buildJsonObject {
                            put("type", "quota_switch_remote_code")
                            put("sessionId", sess.sessionId)
                            put("code", cleanCode)
                        },
                        timeoutMs = 45_000L
                    )
                    val qElem = resp?.get("quota")?.toString()
                    if (!qElem.isNullOrBlank() && qElem != "null") {
                        app.quotaRepository.ingestQuotaSnapshotJson(qElem)
                    }
                    if (resp?.get("ok")?.jsonPrimitive?.content == "true") {
                        Result.success(resp["message"]?.jsonPrimitive?.content ?: "Đã chuyển tài khoản sang ${sess.targetEmail}!")
                    } else {
                        Result.failure(Exception(resp?.get("error")?.jsonPrimitive?.content ?: "Mã xác nhận không hợp lệ"))
                    }
                }
            } else {
                app.quotaRepository.submitRemoteSwitchCodeOnPc(sess.baseUrl, sess.token, sess.sessionId, cleanCode)
            }

            syncQuotaSurfaces()
            resultMsg.fold(
                onSuccess = { msg ->
                    _ui.update { it.copy(remoteSwitchSession = null, switchingQuotaEmail = null) }
                    showMessage("✓ $msg")
                },
                onFailure = { err ->
                    _ui.update {
                        it.copy(remoteSwitchSession = sess.copy(isSubmittingCode = false, errorMessage = err.message ?: "Lỗi xác nhận mã"))
                    }
                }
            )
        }
    }

    fun cancelRemoteQuotaSwitch() {
        val sess = _ui.value.remoteSwitchSession
        _ui.update { it.copy(remoteSwitchSession = null, switchingQuotaEmail = null) }
        if (sess == null) return
        viewModelScope.launch(Dispatchers.IO) {
            if (!sess.duoPcId.isNullOrBlank()) {
                val pc = settings.value.pairedComputers.find { it.id == sess.duoPcId } ?: return@launch
                app.duoRelayClient.sendEncryptedCommand(
                    pc,
                    buildJsonObject {
                        put("type", "quota_switch_remote_cancel")
                        put("sessionId", sess.sessionId)
                    },
                    timeoutMs = 6000L
                )
            } else if (sess.baseUrl.isNotBlank()) {
                app.quotaRepository.cancelRemoteSwitchOnPc(sess.baseUrl, sess.token, sess.sessionId)
            }
        }
    }

    fun updateQuotaRefreshInterval(seconds: Int) {
        val clean = seconds.coerceIn(30, 3600)
        app.prefs.update { it.copy(quotaRefreshIntervalSeconds = clean) }
        startPeriodicQuotaRefreshLoop()
        val label = if (clean < 60) "${clean} giây" else "${clean / 60} phút"
        showMessage("Đã đặt tự làm mới Quota mỗi $label (đồng bộ PC & Android)")

        liveMirrorSocket?.send(
            app.desktopBridgeClient.buildQuotaPrefsWsPayload(clean, settings.value.showClaudeQuota)
        )
        viewModelScope.launch(Dispatchers.IO) {
            val onlinePc = settings.value.pairedComputers.firstOrNull { it.isOnline }
            if (onlinePc != null && !onlinePc.isDuoRelayActive) {
                app.quotaRepository.pushQuotaPrefsToPc(onlinePc.activeBaseUrl(), onlinePc.token, clean, settings.value.showClaudeQuota)
            } else if (onlinePc != null && onlinePc.isDuoRelayActive) {
                app.duoRelayClient.sendEncryptedCommand(
                    onlinePc,
                    buildJsonObject {
                        put("type", "quota_update_prefs")
                        put("prefs", buildJsonObject {
                            put("refreshIntervalSeconds", clean)
                            put("showClaude", settings.value.showClaudeQuota)
                        })
                    },
                    timeoutMs = 5000L
                )
            }
        }
    }

    private fun startPeriodicQuotaRefreshLoop() {
        quotaRefreshLoopJob?.cancel()
        val intervalMs = settings.value.quotaRefreshIntervalSeconds.coerceAtLeast(30) * 1000L
        quotaRefreshLoopJob = viewModelScope.launch(Dispatchers.IO) {
            while (true) {
                kotlinx.coroutines.delay(intervalMs)
                runCatching { refreshQuotaAll(silent = true, forcePcRefresh = false) }
            }
        }
    }

    fun removeQuotaAccount(id: String) {
        app.quotaRepository.removeAccount(id)
        syncQuotaSurfaces()
    }

    fun togglePinQuotaNotification(enabled: Boolean) {
        app.prefs.update { it.copy(pinQuotaNotification = enabled) }
        if (enabled) {
            NotificationHelper.updatePinnedQuota(app, quotaAccounts.value, settings.value.showClaudeQuota)
            showMessage("Đã ghim Antigravity Quota lên thanh thông báo")
        } else {
            NotificationHelper.cancelPinnedQuota(app)
            showMessage("Đã bỏ ghim thông báo Quota")
        }
    }

    fun toggleShowClaudeQuota(enabled: Boolean) {
        app.prefs.update { it.copy(showClaudeQuota = enabled) }
        syncQuotaSurfaces()
        liveMirrorSocket?.send(
            app.desktopBridgeClient.buildQuotaPrefsWsPayload(settings.value.quotaRefreshIntervalSeconds, enabled)
        )
    }

    private fun syncQuotaSurfaces() {
        QuotaWidgetProvider.updateAllWidgets(app)
        if (settings.value.pinQuotaNotification) {
            NotificationHelper.updatePinnedQuota(app, quotaAccounts.value, settings.value.showClaudeQuota)
        }
    }
}
