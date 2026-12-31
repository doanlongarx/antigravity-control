package com.antigravity.control.ui.screens

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.AudioFile
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.Cancel
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CloudSync
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Difference
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.antigravity.control.data.ai.ApprovalDecision
import com.antigravity.control.data.model.ActivityItem
import com.antigravity.control.data.model.ChatMessage
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.runtime.mutableIntStateOf
import com.antigravity.control.data.model.ComposerAttachment
import com.antigravity.control.data.model.ComposerLinkChip
import com.antigravity.control.data.model.ComposerStatusState
import com.antigravity.control.data.model.ConversationThread
import com.antigravity.control.data.model.DiffFile
import com.antigravity.control.data.model.DriveSearchItem
import com.antigravity.control.data.model.LiveTimerState
import com.antigravity.control.data.model.MessageAttachment
import com.antigravity.control.data.model.ModelCatalogSnapshot
import com.antigravity.control.data.model.PendingApproval
import com.antigravity.control.data.model.PendingReviewChanges
import com.antigravity.control.data.model.PendingReviewFile
import com.antigravity.control.data.model.PermissionPreset
import com.antigravity.control.data.model.ProjectInfo
import com.antigravity.control.data.model.QueuedMessageItem
import com.antigravity.control.data.model.QuotaAccount
import com.antigravity.control.data.model.RemoteDraftAttachment
import com.antigravity.control.data.model.RunningTaskItem
import com.antigravity.control.data.model.StepItem
import com.antigravity.control.data.model.ThreadStatus
import com.antigravity.control.data.model.ToolCallRecord
import com.antigravity.control.ui.components.ComposerBar
import com.antigravity.control.ui.components.FourDotPulseGlyph
import com.antigravity.control.ui.components.MarkdownText
import com.antigravity.control.ui.components.ShimmerFocusText
import com.antigravity.control.ui.components.StepProgressPieGlyph
import com.antigravity.control.ui.components.formatLiveElapsed
import com.antigravity.control.ui.components.formatWorkedDuration
import com.antigravity.control.ui.theme.AgyColors
import kotlinx.coroutines.delay

@Composable
fun ThreadScreen(
    thread: ConversationThread,
    projects: List<ProjectInfo>,
    modelCatalog: ModelCatalogSnapshot,
    isRefreshingModels: Boolean,
    onRefreshModels: () -> Unit,
    mentionableFiles: List<String>,
    threadsForMention: List<ConversationThread> = emptyList(),
    driveSearchResults: List<DriveSearchItem> = emptyList(),
    isSearchingDriveFiles: Boolean = false,
    onSearchDriveFiles: (String) -> Unit = {},
    remoteDraftChips: List<ComposerLinkChip> = emptyList(),
    resolvedDriveLabels: Map<String, String> = emptyMap(),
    attachments: List<ComposerAttachment> = emptyList(),
    remoteDraftAttachments: List<RemoteDraftAttachment> = emptyList(),
    onPickAttachment: () -> Unit = {},
    onRemoveAttachment: (String) -> Unit = {},
    onRemoveRemoteAttachment: (id: String, index: Int) -> Unit = { _, _ -> },
    onOpenBrowser: () -> Unit = {},
    onViewUsage: () -> Unit = {},
    quotaAccounts: List<QuotaAccount> = emptyList(),
    composerValue: TextFieldValue,
    onComposerValueChange: (TextFieldValue) -> Unit,
    onBack: () -> Unit,
    onOpenFiles: (String) -> Unit,
    onOpenDiff: (String) -> Unit,
    onOpenArtifactPreview: (String, String) -> Unit,
    onSyncProject: (String) -> Unit,
    onTogglePin: () -> Unit,
    onToggleArchive: () -> Unit,
    onDelete: () -> Unit,
    onResolveApproval: (ApprovalDecision) -> Unit,
    onUndoToMessage: (messageId: String) -> Unit = {},
    onRegenerateMessage: (assistantMessageId: String) -> Unit = {},
    onCopiedMessage: (String) -> Unit = {},
    onVoiceInput: () -> Unit,
    onSend: () -> Unit,
    onStop: () -> Unit,
    onUpdateThreadScope: (project: String?, model: String, effort: String, preset: PermissionPreset) -> Unit,
    queuedMessages: List<QueuedMessageItem> = emptyList(),
    onQueuedMessageAction: (action: String, index: Int, item: QueuedMessageItem) -> Unit = { _, _, _ -> },
    liveTimerState: LiveTimerState = LiveTimerState(),
    serverClockOffsetMs: Long = 0L,
    pendingReviewChanges: PendingReviewChanges = PendingReviewChanges(),
    localProjectDiffs: List<DiffFile> = emptyList(),
    onAcceptAllChanges: () -> Unit = {},
    onRejectAllChanges: () -> Unit = {},
    onReviewDockDismissed: () -> Unit = {},
    getCachedBitmap: (MessageAttachment) -> Bitmap? = { null },
    onLoadAttachmentBitmap: suspend (MessageAttachment) -> Bitmap? = { null },
    onOpenAttachmentExternal: (MessageAttachment) -> Unit = {},
    composerStatus: ComposerStatusState = ComposerStatusState(),
    onRetryFailedSend: () -> Unit = {},
    showBackButton: Boolean = true
) {
    val cs = MaterialTheme.colorScheme
    val clipboard = LocalClipboardManager.current
    val listState = rememberLazyListState()
    var showMenu by remember { mutableStateOf(false) }
    var lightboxAttachment by remember { mutableStateOf<MessageAttachment?>(null) }
    var didInitialScroll by remember(thread.id) { mutableStateOf(false) }

    val preset = runCatching { PermissionPreset.valueOf(thread.permissionPreset) }
        .getOrDefault(PermissionPreset.REQUEST_REVIEW)

    // Smart bottom-sticky auto-scroll: jumps immediately on thread open, only follows new output when near bottom!
    LaunchedEffect(thread.id, thread.messages.size, thread.pendingApproval?.id, thread.steps.size, thread.activities.size) {
        val total = listState.layoutInfo.totalItemsCount
        if (total <= 0) return@LaunchedEffect
        val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
        if (!didInitialScroll) {
            didInitialScroll = true
            listState.scrollToItem(total - 1)
        } else if (lastVisible >= total - 3) {
            listState.animateScrollToItem(total - 1)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(cs.background)
    ) {
        // Top Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (showBackButton) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Quay lại")
                }
            }

            Column(modifier = Modifier.weight(1f).padding(horizontal = 4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = thread.title,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (thread.isLiveNative) {
                        val liveRunning = thread.statusEnum() == ThreadStatus.RUNNING
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(
                                    if (liveRunning) AgyColors.ConnectedGreen.copy(alpha = 0.16f)
                                    else cs.surfaceVariant
                                )
                                .border(
                                    1.dp,
                                    if (liveRunning) AgyColors.ConnectedGreen.copy(alpha = 0.55f) else cs.outline,
                                    RoundedCornerShape(6.dp)
                                )
                                .padding(horizontal = 5.dp, vertical = 1.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(if (liveRunning) AgyColors.ConnectedGreen else cs.onSurfaceVariant)
                            )
                            Text(
                                text = if (liveRunning) "LIVE" else "PC",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (liveRunning) AgyColors.ConnectedGreen else cs.onSurfaceVariant
                            )
                        }
                    }
                }
                Text(
                    text = buildString {
                        append(thread.deviceLabel)
                        if (!thread.projectName.isNullOrBlank()) append(" · ${thread.projectName}")
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (!thread.projectName.isNullOrBlank()) {
                IconButton(onClick = { onOpenFiles(thread.projectName) }) {
                    Icon(Icons.Outlined.Code, contentDescription = "Tệp dự án", tint = cs.onSurfaceVariant)
                }
                IconButton(onClick = { onOpenDiff(thread.projectName) }) {
                    Icon(Icons.Outlined.Difference, contentDescription = "Review Changes", tint = cs.onSurfaceVariant)
                }
            }

            Box {
                IconButton(onClick = { showMenu = true }) {
                    Icon(Icons.Outlined.MoreVert, contentDescription = "Thêm")
                }
                DropdownMenu(expanded = showMenu, onDismissRequest = { showMenu = false }) {
                    if (!thread.projectName.isNullOrBlank()) {
                        DropdownMenuItem(
                            text = { Text("Đồng bộ dự án lên Drive") },
                            leadingIcon = { Icon(Icons.Outlined.CloudSync, null) },
                            onClick = { showMenu = false; onSyncProject(thread.projectName) }
                        )
                    }
                    DropdownMenuItem(
                        text = { Text(if (thread.pinned) "Bỏ ghim" else "Ghim lên đầu") },
                        leadingIcon = { Icon(Icons.Outlined.PushPin, null) },
                        onClick = { showMenu = false; onTogglePin() }
                    )
                    DropdownMenuItem(
                        text = { Text(if (thread.archived) "Bỏ lưu trữ" else "Lưu trữ luồng") },
                        leadingIcon = { Icon(Icons.Outlined.Archive, null) },
                        onClick = { showMenu = false; onToggleArchive() }
                    )
                    DropdownMenuItem(
                        text = { Text("Xóa cuộc trò chuyện", color = AgyColors.DangerRed) },
                        leadingIcon = { Icon(Icons.Outlined.Delete, null, tint = AgyColors.DangerRed) },
                        onClick = { showMenu = false; onDelete() }
                    )
                }
            }
        }

        // Messages Stream
        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            itemsIndexed(thread.messages, key = { idx, msg -> "${msg.id}_$idx" }) { _, msg ->
                MessageItemView(
                    message = msg,
                    projectName = thread.projectName,
                    resolvedDriveLabels = resolvedDriveLabels,
                    onCopyFull = {
                        clipboard.setText(AnnotatedString(msg.text))
                        onCopiedMessage(if (msg.role == "user") "Đã sao chép toàn bộ lệnh" else "Đã sao chép toàn bộ phản hồi")
                    },
                    onUndoToHere = { onUndoToMessage(msg.id) },
                    onRegenerate = { onRegenerateMessage(msg.id) },
                    onOpenArtifact = { path, _ ->
                        if (!thread.projectName.isNullOrBlank()) onOpenArtifactPreview(thread.projectName, path)
                    },
                    onOpenDiff = {
                        if (!thread.projectName.isNullOrBlank()) onOpenDiff(thread.projectName)
                    },
                    getCachedBitmap = getCachedBitmap,
                    onLoadAttachmentBitmap = onLoadAttachmentBitmap,
                    onPreviewImage = { att -> lightboxAttachment = att },
                    onOpenAttachmentExternal = onOpenAttachmentExternal
                )
            }

            // Official Antigravity Zin Live Progress Block:
            // - Finished background task notifications ("... finished ›")
            // - Bordered Steps Checklist Card (shown while running/active; collapses to "Worked for Xm › ✓ N/N steps" once done!)
            // - Live CLI execution line ("Running ... ›" / "Ran ... ›" with expandable dark CLI terminal drawer!)
            // - Bottom "Working" / Live focus line + synced elapsed timer
            val isThreadRunning = thread.statusEnum() == ThreadStatus.RUNNING
            val hasActiveSteps = thread.steps.isNotEmpty() && isThreadRunning
            val hasActivitiesToShow = isThreadRunning && thread.activities.isNotEmpty()
            val hasFocusToShow = isThreadRunning
            val hasRunningTasks = thread.runningTasks.isNotEmpty()

            if (hasActiveSteps || hasActivitiesToShow || hasFocusToShow) {
                item(key = "live_official_progress") {
                    val syncedRunStartedAtMs = remember(
                        thread.isLiveNative,
                        thread.runStartedAtMs,
                        liveTimerState.liveRunStartedAtMs,
                        liveTimerState.updatedAtMs
                    ) {
                        val timerFresh = thread.isLiveNative &&
                            liveTimerState.liveRunStartedAtMs > 0L &&
                            (System.currentTimeMillis() + serverClockOffsetMs - liveTimerState.updatedAtMs) < 30_000L
                        if (timerFresh) liveTimerState.liveRunStartedAtMs else thread.runStartedAtMs
                    }
                    OfficialAntigravityProgressBlock(
                        steps = if (hasActiveSteps) thread.steps else emptyList(),
                        activities = thread.activities,
                        liveFocus = if (isThreadRunning) thread.liveFocus else null,
                        runStartedAtMs = syncedRunStartedAtMs,
                        serverClockOffsetMs = if (thread.isLiveNative) serverClockOffsetMs else 0L,
                        isRunning = isThreadRunning
                    )
                }
            }

            // Official Antigravity Zin "1 task running" / "2 tasks running" expandable CLI strip!
            if (hasRunningTasks) {
                item(key = "running_tasks_strip") {
                    OfficialRunningTasksStrip(
                        tasks = thread.runningTasks,
                        serverClockOffsetMs = if (thread.isLiveNative) serverClockOffsetMs else 0L
                    )
                }
            }

            if (thread.pendingApproval != null) {
                item(key = "approval_${thread.pendingApproval.id}") {
                    ApprovalCard(
                        approval = thread.pendingApproval,
                        onResolve = onResolveApproval
                    )
                }
            }
        }

        // Official Antigravity Desktop "N Files With Changes  |  Reject all  [Accept all]" Dock!
        // Single-pass sequential top-to-bottom resolve & dismiss (zero flicker / no stale poll resurrection)
        val liveReviewFiles = remember(pendingReviewChanges, localProjectDiffs) {
            if (pendingReviewChanges.files.isNotEmpty()) {
                pendingReviewChanges.files
            } else {
                localProjectDiffs.map { d ->
                    PendingReviewFile(
                        name = d.path.substringAfterLast('/').substringAfterLast('\\'),
                        path = d.path,
                        fullPath = d.path,
                        status = d.status,
                        additions = d.additions,
                        deletions = d.deletions
                    )
                }
            }
        }
        val liveShouldShow = pendingReviewChanges.hasAcceptAll ||
            pendingReviewChanges.hasRejectAll ||
            liveReviewFiles.isNotEmpty()

        // Snapshot state owned by the dock so sequential dismissal finishes cleanly in ONE pass
        var resolvingAction by remember { mutableStateOf<String?>(null) } // "accept_all" | "reject_all" | null
        var snapshotFiles by remember { mutableStateOf<List<PendingReviewFile>>(emptyList()) }
        var snapshotHeader by remember { mutableStateOf("") }
        var panelDismissedUntilNew by remember { mutableStateOf(false) }

        // Only allow re-opening once PC legitimately reports a fresh non-empty batch after previous dismissal cleared
        LaunchedEffect(liveShouldShow, liveReviewFiles.size, pendingReviewChanges.updatedAtMs) {
            if (!liveShouldShow && resolvingAction == null) {
                panelDismissedUntilNew = false
            }
        }

        val showAcceptDock = resolvingAction != null || (liveShouldShow && !panelDismissedUntilNew)
        val dockFiles = if (resolvingAction != null) snapshotFiles else liveReviewFiles
        val dockHeader = if (resolvingAction != null) {
            snapshotHeader
        } else {
            val cnt = liveReviewFiles.size
            if (cnt > 0) {
                if (cnt == 1) "1 File With Changes" else "$cnt Files With Changes"
            } else pendingReviewChanges.headerText.ifBlank { "Files With Changes" }
        }

        AnimatedVisibility(
            visible = showAcceptDock,
            exit = shrinkVertically(animationSpec = tween(200)) + fadeOut(animationSpec = tween(160))
        ) {
            OfficialFilesWithChangesDock(
                headerText = dockHeader,
                files = dockFiles,
                resolvingAction = resolvingAction,
                onOpenDiff = {
                    val p = pendingReviewChanges.projectName ?: thread.projectName
                    if (!p.isNullOrBlank()) onOpenDiff(p)
                },
                onRejectAll = {
                    if (resolvingAction != null) return@OfficialFilesWithChangesDock
                    snapshotFiles = liveReviewFiles
                    snapshotHeader = dockHeader
                    resolvingAction = "reject_all"
                    onRejectAllChanges()
                },
                onAcceptAll = {
                    if (resolvingAction != null) return@OfficialFilesWithChangesDock
                    snapshotFiles = liveReviewFiles
                    snapshotHeader = dockHeader
                    resolvingAction = "accept_all"
                    onAcceptAllChanges()
                },
                onSequentialDismissDone = {
                    panelDismissedUntilNew = true
                    resolvingAction = null
                    snapshotFiles = emptyList()
                    onReviewDockDismissed()
                }
            )
        }

        // Official Antigravity Desktop "Queued Messages [N] Sends after agent finishes working" card!
        if (queuedMessages.isNotEmpty()) {
            OfficialQueuedMessagesCard(
                queuedMessages = queuedMessages,
                onSendNow = { idx, item -> onQueuedMessageAction("send_now", idx, item) },
                onEdit = { idx, item -> onQueuedMessageAction("edit", idx, item) },
                onDelete = { idx, item -> onQueuedMessageAction("delete", idx, item) }
            )
        }

        ComposerBar(
            value = composerValue,
            onValueChange = onComposerValueChange,
            placeholder = "Hỏi bất cứ điều gì, @tệp, /lệnh…",
            isRunning = thread.statusEnum() == ThreadStatus.RUNNING,
            projects = projects,
            selectedProject = thread.projectName,
            onSelectProject = { onUpdateThreadScope(it, thread.model, thread.effort, preset) },
            modelCatalog = modelCatalog,
            selectedModel = thread.model,
            selectedEffort = thread.effort,
            isRefreshingModels = isRefreshingModels,
            onRefreshModels = onRefreshModels,
            onSelectModelAndEffort = { model, eff ->
                onUpdateThreadScope(thread.projectName, model, eff, preset)
            },
            permissionPreset = preset,
            onSelectPermission = { next ->
                onUpdateThreadScope(thread.projectName, thread.model, thread.effort, next)
            },
            mentionableFiles = mentionableFiles,
            threadsForMention = threadsForMention,
            driveSearchResults = driveSearchResults,
            isSearchingDriveFiles = isSearchingDriveFiles,
            onSearchDriveFiles = onSearchDriveFiles,
            remoteDraftChips = remoteDraftChips,
            resolvedDriveLabels = resolvedDriveLabels,
            attachments = attachments,
            remoteDraftAttachments = remoteDraftAttachments,
            onPickAttachment = onPickAttachment,
            onRemoveAttachment = onRemoveAttachment,
            onRemoveRemoteAttachment = onRemoveRemoteAttachment,
            onOpenBrowser = onOpenBrowser,
            onOpenDrive = {
                if (!thread.projectName.isNullOrBlank()) onSyncProject(thread.projectName)
            },
            onViewUsage = onViewUsage,
            quotaAccounts = quotaAccounts,
            composerStatus = composerStatus,
            onRetryFailedSend = onRetryFailedSend,
            onVoiceInput = onVoiceInput,
            onSend = onSend,
            onStop = onStop
        )
    }

    val previewAtt = lightboxAttachment
    if (previewAtt != null) {
        ImageLightboxDialog(
            attachment = previewAtt,
            getCachedBitmap = getCachedBitmap,
            onLoadBitmap = onLoadAttachmentBitmap,
            onOpenExternal = { onOpenAttachmentExternal(previewAtt) },
            onDismiss = { lightboxAttachment = null }
        )
    }
}

@Composable
private fun OfficialFilesWithChangesDock(
    headerText: String,
    files: List<PendingReviewFile>,
    resolvingAction: String?,
    onOpenDiff: () -> Unit,
    onRejectAll: () -> Unit,
    onAcceptAll: () -> Unit,
    onSequentialDismissDone: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    var expanded by remember(files.isNotEmpty()) { mutableStateOf(files.isNotEmpty()) }
    var resolvedCount by remember(resolvingAction) { mutableIntStateOf(0) }
    var dismissedCount by remember(resolvingAction) { mutableIntStateOf(0) }

    // Sequential top-to-bottom resolve & dismiss loop (runs ONCE per click, then closes panel!)
    LaunchedEffect(resolvingAction) {
        if (resolvingAction == null) return@LaunchedEffect
        val total = files.size
        if (total == 0) {
            delay(120L)
            onSequentialDismissDone()
            return@LaunchedEffect
        }
        expanded = true
        // Fast enough for large lists (~1.2s total for 14 files), crisp enough to see every row resolve top-to-bottom!
        val checkDelayMs = when {
            total <= 3 -> 150L
            total <= 7 -> 95L
            else -> 65L
        }
        val collapseDelayMs = when {
            total <= 3 -> 130L
            total <= 7 -> 80L
            else -> 55L
        }
        for (i in 0 until total) {
            resolvedCount = i + 1
            delay(checkDelayMs)
            dismissedCount = i + 1
            delay(collapseDelayMs)
        }
        delay(160L)
        onSequentialDismissDone()
    }

    val isResolving = resolvingAction != null
    val isAccepting = resolvingAction == "accept_all"
    val remaining = (files.size - dismissedCount).coerceAtLeast(0)
    val dynamicHeader = if (isResolving) {
        when {
            remaining == 0 -> if (isAccepting) "All changes accepted" else "All changes rejected"
            remaining == 1 -> "1 File With Changes"
            else -> "$remaining Files With Changes"
        }
    } else headerText

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(11.dp))
            .background(Color(0xFF12141A))
            .border(1.dp, cs.outline.copy(alpha = 0.85f), RoundedCornerShape(11.dp))
    ) {
        AnimatedVisibility(
            visible = expanded && files.isNotEmpty() && remaining > 0,
            exit = shrinkVertically(animationSpec = tween(180)) + fadeOut(animationSpec = tween(130))
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 196.dp)
                        .verticalScroll(rememberScrollState())
                        .padding(vertical = 6.dp)
                ) {
                    files.forEachIndexed { idx, f ->
                        val isRowResolved = isResolving && idx < resolvedCount
                        val isRowDismissed = isResolving && idx < dismissedCount
                        AnimatedVisibility(
                            visible = !isRowDismissed,
                            exit = shrinkVertically(animationSpec = tween(150)) + fadeOut(animationSpec = tween(115))
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable(enabled = !isResolving, onClick = onOpenDiff)
                                    .padding(horizontal = 11.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(7.dp)
                            ) {
                                if (isRowResolved) {
                                    Box(
                                        modifier = Modifier
                                            .size(14.dp)
                                            .clip(CircleShape)
                                            .background(
                                                if (isAccepting) Color(0xFF22C55E).copy(alpha = 0.22f)
                                                else Color(0xFFEF4444).copy(alpha = 0.22f)
                                            ),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(6.dp)
                                                .clip(CircleShape)
                                                .background(if (isAccepting) Color(0xFF22C55E) else Color(0xFFEF4444))
                                        )
                                    }
                                } else {
                                    Box(
                                        modifier = Modifier
                                            .size(14.dp)
                                            .border(1.2.dp, Color(0xFFE58A3C), CircleShape),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(4.5.dp)
                                                .clip(CircleShape)
                                                .background(Color(0xFFE58A3C))
                                        )
                                    }
                                }
                                Text(
                                    text = "+${f.additions}",
                                    color = if (isRowResolved) AgyColors.DiffAddText.copy(alpha = 0.55f) else AgyColors.DiffAddText,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Medium
                                )
                                Text(
                                    text = "-${f.deletions}",
                                    color = if (isRowResolved) AgyColors.DiffDelText.copy(alpha = 0.55f) else AgyColors.DiffDelText,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Medium
                                )
                                Text(
                                    text = f.name,
                                    color = if (isRowResolved) Color(0xFFF3F5F8).copy(alpha = 0.58f) else Color(0xFFF3F5F8),
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = f.fullPath.ifBlank { f.path },
                                    color = cs.onSurfaceVariant.copy(alpha = if (isRowResolved) 0.42f else 0.72f),
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(1.dp)
                        .background(cs.outline.copy(alpha = 0.55f))
                )
            }
        }

        // Bottom bar: "📄 N Files With Changes ⌃        Reject all   [Accept all]"
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(6.dp))
                    .clickable(enabled = !isResolving) {
                        if (files.isNotEmpty()) expanded = !expanded else onOpenDiff()
                    }
                    .padding(horizontal = 4.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    Icons.Outlined.Description,
                    contentDescription = null,
                    tint = if (isResolving && remaining == 0) {
                        if (isAccepting) Color(0xFF22C55E) else Color(0xFFEF4444)
                    } else cs.onSurfaceVariant,
                    modifier = Modifier.size(14.dp)
                )
                Text(
                    text = dynamicHeader,
                    color = if (isResolving && remaining == 0) {
                        if (isAccepting) Color(0xFF4ADE80) else Color(0xFFF87171)
                    } else Color(0xFFE5E8EF),
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (!isResolving) {
                    Icon(
                        imageVector = if (expanded) Icons.Outlined.KeyboardArrowDown else Icons.Outlined.KeyboardArrowUp,
                        contentDescription = null,
                        tint = cs.onSurfaceVariant,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }

            Text(
                text = "Reject all",
                color = cs.onSurfaceVariant.copy(alpha = if (isResolving) 0.4f else 1f),
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .clickable(enabled = !isResolving, onClick = onRejectAll)
                    .padding(horizontal = 8.dp, vertical = 5.dp)
            )

            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(
                        when {
                            isAccepting && remaining == 0 -> Color(0xFF16A34A)
                            isResolving -> Color(0xFF1A73E8).copy(alpha = 0.55f)
                            else -> Color(0xFF1A73E8)
                        }
                    )
                    .clickable(enabled = !isResolving, onClick = onAcceptAll)
                    .padding(horizontal = 11.dp, vertical = 5.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = if (isAccepting) (if (remaining == 0) "Done" else "Accepting…") else "Accept all",
                    color = Color.White,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

@Composable
private fun MessageItemView(
    message: ChatMessage,
    projectName: String?,
    resolvedDriveLabels: Map<String, String> = emptyMap(),
    onCopyFull: () -> Unit,
    onUndoToHere: () -> Unit,
    onRegenerate: () -> Unit,
    onOpenArtifact: (String, String) -> Unit,
    onOpenDiff: () -> Unit,
    getCachedBitmap: (MessageAttachment) -> Bitmap? = { null },
    onLoadAttachmentBitmap: suspend (MessageAttachment) -> Bitmap? = { null },
    onPreviewImage: (MessageAttachment) -> Unit = {},
    onOpenAttachmentExternal: (MessageAttachment) -> Unit = {}
) {
    val cs = MaterialTheme.colorScheme
    val isUser = message.role == "user"

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = if (isUser) Alignment.End else Alignment.Start,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        if (isUser) {
            // Official Antigravity Desktop user prompt card — renders inline images & external-openable media/files!
            val structuredAttachments = message.attachments
            val imageAttachments = remember(structuredAttachments) { structuredAttachments.filter { it.isImageAttachment() } }
            val otherAttachments = remember(structuredAttachments) { structuredAttachments.filterNot { it.isImageAttachment() } }
            val showTextBody = message.text.isNotBlank() &&
                !(structuredAttachments.isNotEmpty() && message.text.startsWith("(Đính kèm "))

            Column(
                modifier = Modifier
                    .widthIn(max = 340.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(cs.surfaceVariant)
                    .border(1.dp, cs.outline, RoundedCornerShape(14.dp))
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // 1. Direct inline image thumbnails (1 tap -> full-screen lightbox / external app)
                if (imageAttachments.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        imageAttachments.forEach { imgAtt ->
                            InlineImageAttachmentCard(
                                attachment = imgAtt,
                                getCachedBitmap = getCachedBitmap,
                                onLoadBitmap = onLoadAttachmentBitmap,
                                onClick = { onPreviewImage(imgAtt) }
                            )
                        }
                    }
                }

                // 2. Audio / Video / PDF / APK / Other file cards -> 1 tap opens in external Android app!
                if (otherAttachments.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        otherAttachments.forEach { fileAtt ->
                            ExternalFileAttachmentCard(
                                attachment = fileAtt,
                                onOpenExternal = { onOpenAttachmentExternal(fileAtt) }
                            )
                        }
                    }
                }

                // 3. Fallback filename pills for legacy messages that only saved attachmentLabels
                if (structuredAttachments.isEmpty() && message.attachmentLabels.isNotEmpty()) {
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        message.attachmentLabels.forEach { label ->
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(cs.surface)
                                    .border(1.dp, cs.outline, RoundedCornerShape(8.dp))
                                    .padding(horizontal = 7.dp, vertical = 3.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(Icons.Outlined.AttachFile, null, tint = cs.primary, modifier = Modifier.size(12.dp))
                                Text(label, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
                            }
                        }
                    }
                }

                // Renders rich @[label](drive-url) chips & clickable links with full word-by-word selection!
                if (showTextBody) {
                    val hasRichLink = message.text.contains("@[") || message.text.contains("http://") || message.text.contains("https://")
                    if (hasRichLink) {
                        MarkdownText(
                            markdown = message.text,
                            modifier = Modifier.fillMaxWidth(),
                            resolvedDriveLabels = resolvedDriveLabels
                        )
                    } else {
                        SelectionContainer {
                            Text(
                                text = message.text,
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    lineHeight = 21.sp,
                                    lineHeightStyle = LineHeightStyle(
                                        alignment = LineHeightStyle.Alignment.Center,
                                        trim = LineHeightStyle.Trim.None
                                    ),
                                    platformStyle = PlatformTextStyle(includeFontPadding = false)
                                ),
                                color = cs.onSurface
                            )
                        }
                    }
                }
            }

            // Action row right below user bubble matching official Antigravity Desktop:
            // "2m ago   [Copy]   [Undo to this point]"
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.padding(end = 2.dp)
            ) {
                Text(
                    text = formatMessageAge(message.timestampMs),
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant
                )
                Spacer(Modifier.width(4.dp))
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(onClick = onCopyFull)
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Icon(
                        Icons.Outlined.ContentCopy,
                        contentDescription = "Sao chép toàn bộ lệnh",
                        tint = cs.onSurfaceVariant,
                        modifier = Modifier.size(14.dp)
                    )
                    Text("Copy", fontSize = 11.sp, color = cs.onSurfaceVariant)
                }
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(onClick = onUndoToHere)
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Icon(
                        Icons.AutoMirrored.Outlined.Undo,
                        contentDescription = "Quay lại sửa đổi",
                        tint = cs.onSurfaceVariant,
                        modifier = Modifier.size(15.dp)
                    )
                    Text("Sửa lại", fontSize = 11.sp, color = cs.onSurfaceVariant)
                }
            }
        } else {
            // 1:1 Antigravity Zin turn header: "Worked for 43s ›" / "Worked for 14m ›  ◔ 4/5 steps"
            // Tapping expands the CLI & tool call inspector!
            if (message.workedDurationMs > 0L || message.toolCalls.isNotEmpty() || message.stepsTotal > 0) {
                WorkedForTurnHeader(
                    workedDurationMs = message.workedDurationMs,
                    stepsDone = message.stepsDone,
                    stepsTotal = message.stepsTotal,
                    toolCalls = message.toolCalls
                )
            }

            // Selectable Markdown reply (supports finger long-press word-by-word copy!)
            MarkdownText(markdown = message.text, modifier = Modifier.fillMaxWidth(), resolvedDriveLabels = resolvedDriveLabels)

            // Inline Artifact Preview Card
            if (!message.artifactPath.isNullOrBlank() && !projectName.isNullOrBlank()) {
                InlineActionCard(
                    icon = Icons.Outlined.Public,
                    title = message.artifactTitle ?: message.artifactPath,
                    subtitle = "Xem trước tương tác · ${message.artifactPath}",
                    onClick = { onOpenArtifact(message.artifactPath, message.artifactTitle ?: message.artifactPath) }
                )
            }

            // Official Antigravity Zin Review bar: "20 files changed  +1060  -139  ›       [📄 Review]"
            // Tapping the summary expands per-file +add/-del list; tapping Review opens full Diff view!
            if (!message.diffSummary.isNullOrBlank()) {
                OfficialFilesChangedSummaryBar(
                    diffSummary = message.diffSummary,
                    changedFiles = message.changedFiles,
                    canOpenFullReview = !projectName.isNullOrBlank(),
                    onOpenDiff = onOpenDiff
                )
            }

            // Official Antigravity Zin assistant action bar: "[Copy]  [Regenerate]  just now" (clean icon-only style)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.padding(top = 2.dp)
            ) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(7.dp))
                        .clickable(onClick = onCopyFull)
                        .padding(horizontal = 6.dp, vertical = 5.dp)
                ) {
                    Icon(
                        Icons.Outlined.ContentCopy,
                        contentDescription = "Sao chép phản hồi",
                        tint = cs.onSurfaceVariant.copy(alpha = 0.8f),
                        modifier = Modifier.size(14.dp)
                    )
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(7.dp))
                        .clickable(onClick = onRegenerate)
                        .padding(horizontal = 6.dp, vertical = 5.dp)
                ) {
                    Icon(
                        Icons.Outlined.Refresh,
                        contentDescription = "Chạy lại",
                        tint = cs.onSurfaceVariant.copy(alpha = 0.8f),
                        modifier = Modifier.size(14.dp)
                    )
                }
                Spacer(Modifier.width(2.dp))
                Text(
                    text = formatMessageAge(message.timestampMs),
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant.copy(alpha = 0.78f)
                )
            }
        }
    }
}

/**
 * Exact 1:1 reproduction of Google Antigravity Desktop's real-time execution block:
 *   ┌──────────────────────────────────────────────────────────┐
 *   │  ✓  Completed step title (muted)                         │
 *   │  ∷  Active step title (bright white + 4-dot pulse)       │
 *   │  ○  Pending step title (muted)                           │
 *   └──────────────────────────────────────────────────────────┘
 *   Ran commit, push main, and publish GitHub Release  >
 *
 *   Pushing v1.11.0 to GitHub and publishing parallel release assets   2m 18s
 */
@Composable
private fun OfficialAntigravityProgressBlock(
    steps: List<StepItem>,
    activities: List<ActivityItem>,
    liveFocus: String?,
    runStartedAtMs: Long,
    serverClockOffsetMs: Long = 0L,
    isRunning: Boolean
) {
    val cs = MaterialTheme.colorScheme
    var activitiesExpanded by remember { mutableStateOf(false) }
    var expandedTaskId by remember { mutableStateOf<String?>(null) }

    val finishedTasks = remember(activities) {
        activities.filter { it.kind == "task_finished" }.takeLast(3)
    }
    val nonTaskActivities = remember(activities) {
        activities.filterNot { it.kind == "task_finished" }
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // 0. Finished Background Task Notifications above Steps Card ("Install Windows v1.21.0 ... finished ›")
        finishedTasks.forEach { ft ->
            val isOpen = expandedTaskId == ft.id
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { expandedTaskId = if (isOpen) null else ft.id }
                        .padding(horizontal = 2.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = ft.label,
                        style = MaterialTheme.typography.bodySmall,
                        fontSize = 13.sp,
                        color = cs.onSurfaceVariant.copy(alpha = 0.85f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    Icon(
                        imageVector = if (isOpen) Icons.Outlined.ExpandMore else Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                        contentDescription = null,
                        tint = cs.onSurfaceVariant.copy(alpha = 0.7f),
                        modifier = Modifier.size(16.dp)
                    )
                }
                if (isOpen) {
                    CliCommandTerminalCard(
                        summary = ft.label,
                        command = ft.command.ifBlank { ft.detail },
                        output = ft.cliOutput,
                        exitCode = ft.exitCode,
                        isRunning = false
                    )
                }
            }
        }

        // 1. Bordered Steps Checklist Card
        if (steps.isNotEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(cs.surface)
                    .border(1.dp, cs.outline.copy(alpha = 0.72f), RoundedCornerShape(14.dp))
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(9.dp)
            ) {
                steps.forEach { st ->
                    val isDone = st.isDone()
                    val isActive = isRunning && st.isInProgress() && !isDone
                    val isFailed = st.isFailed()
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(11.dp)
                    ) {
                        when {
                            isDone -> Icon(
                                Icons.Outlined.CheckCircle,
                                contentDescription = null,
                                tint = cs.onSurfaceVariant.copy(alpha = 0.78f),
                                modifier = Modifier.size(16.dp)
                            )
                            isActive -> FourDotPulseGlyph(
                                color = cs.onSurface,
                                size = 16.dp
                            )
                            isFailed -> Icon(
                                Icons.Outlined.Cancel,
                                contentDescription = null,
                                tint = AgyColors.DangerRed,
                                modifier = Modifier.size(16.dp)
                            )
                            else -> Icon(
                                Icons.Outlined.RadioButtonUnchecked,
                                contentDescription = null,
                                tint = cs.onSurfaceVariant.copy(alpha = 0.52f),
                                modifier = Modifier.size(16.dp)
                            )
                        }
                        if (isActive) {
                            ShimmerFocusText(
                                text = st.title,
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 2
                            )
                        } else {
                            Text(
                                text = st.title,
                                style = MaterialTheme.typography.bodyMedium,
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.Normal,
                                color = when {
                                    isFailed -> AgyColors.DangerRed
                                    else -> cs.onSurfaceVariant.copy(alpha = 0.82f)
                                }
                            )
                        }
                    }
                }
            }
        }

        // 2. Live CLI / Activity Line right below Steps Card ("Running ... ›" / "Ran ... ›")
        if (nonTaskActivities.isNotEmpty()) {
            val latest = nonTaskActivities.last()
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { activitiesExpanded = !activitiesExpanded }
                        .padding(horizontal = 2.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (isRunning && latest.status == "running") {
                        ShimmerFocusText(
                            text = latest.label,
                            fontSize = 13.sp,
                            maxLines = 1,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                    } else {
                        Text(
                            text = latest.label,
                            style = MaterialTheme.typography.bodyMedium,
                            fontSize = 13.sp,
                            color = cs.onSurfaceVariant.copy(alpha = 0.86f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                    }
                    Icon(
                        imageVector = if (activitiesExpanded) Icons.Outlined.ExpandMore else Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                        contentDescription = null,
                        tint = cs.onSurfaceVariant.copy(alpha = 0.72f),
                        modifier = Modifier.size(16.dp)
                    )
                }

                if (activitiesExpanded) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        nonTaskActivities.takeLast(12).forEach { act ->
                            if (act.kind == "command" || act.command.isNotBlank() || act.cliOutput.isNotBlank()) {
                                CliCommandTerminalCard(
                                    summary = act.label,
                                    command = act.command.ifBlank { act.detail },
                                    output = act.cliOutput,
                                    exitCode = act.exitCode,
                                    isRunning = isRunning && act.status == "running"
                                )
                            } else {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(9.dp))
                                        .background(cs.surface.copy(alpha = 0.65f))
                                        .border(1.dp, cs.outline.copy(alpha = 0.45f), RoundedCornerShape(9.dp))
                                        .padding(horizontal = 10.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(7.dp)
                                ) {
                                    if (isRunning && act.status == "running") {
                                        FourDotPulseGlyph(color = cs.primary, size = 12.dp)
                                    } else {
                                        Icon(
                                            Icons.Outlined.CheckCircle,
                                            contentDescription = null,
                                            tint = cs.onSurfaceVariant.copy(alpha = 0.65f),
                                            modifier = Modifier.size(12.dp)
                                        )
                                    }
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = act.label,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = if (act.status == "running") cs.onSurface else cs.onSurfaceVariant
                                        )
                                        if (act.detail.isNotBlank()) {
                                            Text(
                                                text = act.detail.take(180),
                                                fontFamily = FontFamily.Monospace,
                                                fontSize = 10.5.sp,
                                                color = cs.onSurfaceVariant.copy(alpha = 0.65f),
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // 3. Bottom Live Focus / "Working" line matching Antigravity Zin!
        if (isRunning) {
            val focusText = liveFocus?.takeIf { it.isNotBlank() } ?: "Working"
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 2.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ShimmerFocusText(
                    text = focusText,
                    fontSize = 13.5.sp,
                    maxLines = 2,
                    modifier = Modifier.weight(1f, fill = false)
                )
                LiveElapsedClock(
                    runStartedAtMs = runStartedAtMs,
                    serverClockOffsetMs = serverClockOffsetMs,
                    isRunning = isRunning
                )
            }
        }
    }
}

/**
 * Official Antigravity Zin dark CLI Terminal Card showing exact `$ command`, exit badge, and selectable stdout/stderr!
 */
@Composable
private fun CliCommandTerminalCard(
    summary: String,
    command: String,
    output: String,
    exitCode: Int?,
    isRunning: Boolean
) {
    val cs = MaterialTheme.colorScheme
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(Color(0xFF0A0C10))
            .border(1.dp, cs.outline.copy(alpha = 0.65f), RoundedCornerShape(10.dp))
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (isRunning) {
                FourDotPulseGlyph(color = cs.primary, size = 12.dp)
            } else {
                Icon(
                    Icons.Outlined.Terminal,
                    contentDescription = null,
                    tint = cs.onSurfaceVariant.copy(alpha = 0.78f),
                    modifier = Modifier.size(13.dp)
                )
            }
            Text(
                text = summary,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = Color(0xFFE5E9F0),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            when {
                isRunning -> Text(
                    text = "RUNNING",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = cs.primary
                )
                exitCode != null -> Text(
                    text = "exit $exitCode",
                    fontFamily = FontFamily.Monospace,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (exitCode == 0) AgyColors.ConnectedGreen else AgyColors.DangerRed
                )
            }
        }
        if (command.isNotBlank()) {
            SelectionContainer {
                Text(
                    text = "$ $command",
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                    color = Color(0xFF93C5FD),
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        if (output.isNotBlank() && output != command) {
            SelectionContainer {
                Text(
                    text = output.take(1000),
                    fontFamily = FontFamily.Monospace,
                    fontSize = 10.5.sp,
                    lineHeight = 14.5.sp,
                    color = Color(0xFFB7C0CE)
                )
            }
        }
    }
}

/**
 * Exact 1:1 reproduction of Antigravity Zin's horizontal "20 files changed +1060 -139 ›   [Review]" bar
 * with top/bottom subtle dividers and expandable per-file +add/-del breakdown!
 */
@Composable
private fun OfficialFilesChangedSummaryBar(
    diffSummary: String,
    changedFiles: List<PendingReviewFile>,
    canOpenFullReview: Boolean,
    onOpenDiff: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    var expanded by remember { mutableStateOf(false) }

    val diffAnnotated = remember(diffSummary, cs.onSurface, cs.onSurfaceVariant) {
        buildAnnotatedString {
            val tokens = diffSummary.split(" ")
            tokens.forEachIndexed { idx, tok ->
                if (idx > 0) append(" ")
                when {
                    tok.startsWith("+") && tok.length > 1 && tok[1].isDigit() ->
                        withStyle(
                            SpanStyle(
                                color = AgyColors.DiffAddText,
                                fontWeight = FontWeight.SemiBold,
                                fontFamily = FontFamily.Monospace
                            )
                        ) { append(tok) }
                    tok.startsWith("-") && tok.length > 1 && tok[1].isDigit() ->
                        withStyle(
                            SpanStyle(
                                color = AgyColors.DiffDelText,
                                fontWeight = FontWeight.SemiBold,
                                fontFamily = FontFamily.Monospace
                            )
                        ) { append(tok) }
                    tok == ">" || tok == "›" ->
                        withStyle(SpanStyle(color = cs.onSurfaceVariant.copy(alpha = 0.7f))) { append("›") }
                    else ->
                        withStyle(SpanStyle(color = cs.onSurface.copy(alpha = 0.88f))) { append(tok) }
                }
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp, bottom = 2.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(cs.outline.copy(alpha = 0.55f))
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable {
                    if (changedFiles.isNotEmpty()) expanded = !expanded
                    else if (canOpenFullReview) onOpenDiff()
                }
                .padding(vertical = 8.dp, horizontal = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = diffAnnotated,
                style = MaterialTheme.typography.bodySmall,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f)
            )
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(cs.surfaceVariant.copy(alpha = 0.85f))
                    .border(1.dp, cs.outline.copy(alpha = 0.85f), RoundedCornerShape(8.dp))
                    .clickable {
                        if (canOpenFullReview) onOpenDiff()
                        else if (changedFiles.isNotEmpty()) expanded = !expanded
                    }
                    .padding(horizontal = 10.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(Icons.Outlined.Difference, null, tint = cs.onSurface, modifier = Modifier.size(14.dp))
                Text("Review", style = MaterialTheme.typography.labelSmall, color = cs.onSurface, fontWeight = FontWeight.Medium)
            }
        }

        if (expanded && changedFiles.isNotEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(cs.surface.copy(alpha = 0.72f))
                    .border(1.dp, cs.outline.copy(alpha = 0.45f), RoundedCornerShape(9.dp))
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                changedFiles.forEach { f ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(enabled = canOpenFullReview, onClick = onOpenDiff),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        Text(
                            text = "+${f.additions}",
                            color = AgyColors.DiffAddText,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = "-${f.deletions}",
                            color = AgyColors.DiffDelText,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = f.name,
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurface,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(cs.outline.copy(alpha = 0.55f))
        )
    }
}

/**
 * Exact 1:1 reproduction of Antigravity Zin's "1 task running" / "2 tasks running" line below the turn summary.
 */
@Composable
private fun OfficialRunningTasksStrip(
    tasks: List<RunningTaskItem>,
    serverClockOffsetMs: Long
) {
    val cs = MaterialTheme.colorScheme
    var expanded by remember { mutableStateOf(false) }
    val label = if (tasks.size == 1) "1 task running" else "${tasks.size} tasks running"

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .clickable { expanded = !expanded }
                .padding(horizontal = 2.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            FourDotPulseGlyph(color = cs.onSurfaceVariant, size = 12.dp)
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                fontSize = 13.sp,
                color = cs.onSurfaceVariant.copy(alpha = 0.88f)
            )
            Icon(
                imageVector = if (expanded) Icons.Outlined.ExpandMore else Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                contentDescription = null,
                tint = cs.onSurfaceVariant.copy(alpha = 0.7f),
                modifier = Modifier.size(15.dp)
            )
        }
        if (expanded) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                tasks.forEach { t ->
                    val elapsed = if (t.startedAtMs > 0L) {
                        formatLiveElapsed(t.startedAtMs, System.currentTimeMillis() + serverClockOffsetMs)
                    } else ""
                    CliCommandTerminalCard(
                        summary = if (elapsed.isNotBlank()) "${t.summary} · $elapsed" else t.summary,
                        command = t.command,
                        output = "",
                        exitCode = null,
                        isRunning = true
                    )
                }
            }
        }
    }
}

/**
 * Isolated leaf composable for the 1-second elapsed timer synced to PC Antigravity Zin's clock
 * via `serverClockOffsetMs`, so ticking NEVER recomposes steps/activities/shimmer!
 */
@Composable
private fun LiveElapsedClock(
    runStartedAtMs: Long,
    serverClockOffsetMs: Long = 0L,
    isRunning: Boolean
) {
    if (!isRunning || runStartedAtMs <= 0L) return
    val cs = MaterialTheme.colorScheme
    var nowMs by remember(runStartedAtMs, serverClockOffsetMs) {
        mutableStateOf(System.currentTimeMillis() + serverClockOffsetMs)
    }
    LaunchedEffect(isRunning, runStartedAtMs, serverClockOffsetMs) {
        while (true) {
            nowMs = System.currentTimeMillis() + serverClockOffsetMs
            delay(1000L)
        }
    }
    val elapsed = formatLiveElapsed(runStartedAtMs, nowMs)
    if (elapsed.isNotBlank()) {
        Text(
            text = "$elapsed ›",
            fontSize = 12.5.sp,
            color = cs.onSurfaceVariant.copy(alpha = 0.70f)
        )
    }
}

/**
 * Exact 1:1 reproduction of Antigravity Zin's "Queued Messages [N]  Sends after agent finishes working" card
 * displayed directly above the Composer bar while the agent is busy!
 */
@Composable
private fun OfficialQueuedMessagesCard(
    queuedMessages: List<QueuedMessageItem>,
    onSendNow: (index: Int, item: QueuedMessageItem) -> Unit,
    onEdit: (index: Int, item: QueuedMessageItem) -> Unit,
    onDelete: (index: Int, item: QueuedMessageItem) -> Unit
) {
    val cs = MaterialTheme.colorScheme
    var expanded by remember { mutableStateOf(true) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(13.dp))
            .background(cs.surface)
            .border(1.dp, cs.outline.copy(alpha = 0.85f), RoundedCornerShape(13.dp))
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { expanded = !expanded },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            Text(
                text = "Queued Messages",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = cs.onSurface.copy(alpha = 0.9f)
            )
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(cs.surfaceVariant)
                    .padding(horizontal = 6.dp, vertical = 1.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "${queuedMessages.size}",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = cs.onSurfaceVariant
                )
            }
            Text(
                text = "Sends after agent finishes working",
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant.copy(alpha = 0.78f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Icon(
                imageVector = if (expanded) Icons.Outlined.KeyboardArrowDown else Icons.Outlined.KeyboardArrowUp,
                contentDescription = null,
                tint = cs.onSurfaceVariant,
                modifier = Modifier.size(16.dp)
            )
        }

        if (expanded) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                queuedMessages.forEachIndexed { idx, item ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = item.text,
                            style = MaterialTheme.typography.bodyMedium,
                            color = cs.onSurface,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(
                            onClick = { onSendNow(idx, item) },
                            modifier = Modifier.size(28.dp)
                        ) {
                            Icon(
                                Icons.AutoMirrored.Outlined.ArrowForward,
                                contentDescription = "Gửi ngay",
                                tint = cs.onSurfaceVariant,
                                modifier = Modifier.size(15.dp)
                            )
                        }
                        IconButton(
                            onClick = { onEdit(idx, item) },
                            modifier = Modifier.size(28.dp)
                        ) {
                            Icon(
                                Icons.Outlined.Edit,
                                contentDescription = "Chỉnh sửa",
                                tint = cs.onSurfaceVariant,
                                modifier = Modifier.size(15.dp)
                            )
                        }
                        IconButton(
                            onClick = { onDelete(idx, item) },
                            modifier = Modifier.size(28.dp)
                        ) {
                            Icon(
                                Icons.Outlined.Delete,
                                contentDescription = "Xóa khỏi hàng đợi",
                                tint = cs.onSurfaceVariant,
                                modifier = Modifier.size(15.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Exact 1:1 reproduction of Antigravity Zin's per-turn header above every assistant reply:
 *   "Worked for 43s ›"
 *   "Worked for 14m ›  ◔ 4/5 steps"
 *   "Worked for 15m ›  ✓ 5/5 steps"
 * Tapping expands the CLI terminal cards & file action list for that turn!
 */
@Composable
private fun WorkedForTurnHeader(
    workedDurationMs: Long,
    stepsDone: Int,
    stepsTotal: Int,
    toolCalls: List<ToolCallRecord>
) {
    val cs = MaterialTheme.colorScheme
    var expanded by remember { mutableStateOf(false) }

    val primaryLabel = remember(workedDurationMs, toolCalls) {
        val worked = formatWorkedDuration(workedDurationMs)
        when {
            worked.isNotBlank() -> worked
            toolCalls.size == 1 -> toolCalls.first().summary
            toolCalls.isNotEmpty() -> "Worked (${toolCalls.size} actions)"
            else -> "Worked"
        }
    }
    val canExpand = toolCalls.isNotEmpty()

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .clickable(enabled = canExpand) { expanded = !expanded }
                .padding(horizontal = 2.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Text(
                text = primaryLabel,
                style = MaterialTheme.typography.bodySmall,
                fontSize = 12.5.sp,
                color = cs.onSurfaceVariant.copy(alpha = 0.82f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (canExpand) {
                Icon(
                    imageVector = if (expanded) Icons.Outlined.ExpandMore else Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                    contentDescription = null,
                    tint = cs.onSurfaceVariant.copy(alpha = 0.68f),
                    modifier = Modifier.size(15.dp)
                )
            }
            if (stepsTotal > 0) {
                Spacer(Modifier.width(4.dp))
                if (stepsDone >= stepsTotal) {
                    Icon(
                        Icons.Outlined.CheckCircle,
                        contentDescription = null,
                        tint = cs.onSurfaceVariant.copy(alpha = 0.72f),
                        modifier = Modifier.size(13.dp)
                    )
                } else {
                    StepProgressPieGlyph(
                        done = stepsDone,
                        total = stepsTotal,
                        color = cs.onSurfaceVariant,
                        size = 13.dp
                    )
                }
                Text(
                    text = "$stepsDone/$stepsTotal steps",
                    style = MaterialTheme.typography.bodySmall,
                    fontSize = 12.sp,
                    color = cs.onSurfaceVariant.copy(alpha = 0.78f)
                )
            }
        }

        if (expanded && toolCalls.isNotEmpty()) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                toolCalls.forEach { tc ->
                    val isCli = tc.kind == "command" || tc.name == "run_command" || tc.command.isNotBlank() || tc.exitCode != null
                    if (isCli) {
                        CliCommandTerminalCard(
                            summary = tc.summary,
                            command = tc.command,
                            output = tc.output,
                            exitCode = tc.exitCode,
                            isRunning = tc.status == "running"
                        )
                    } else {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(9.dp))
                                .background(cs.surface.copy(alpha = 0.68f))
                                .border(1.dp, cs.outline.copy(alpha = 0.45f), RoundedCornerShape(9.dp))
                                .padding(horizontal = 10.dp, vertical = 7.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = if (tc.status == "done") Icons.Outlined.CheckCircle else Icons.Outlined.Build,
                                    contentDescription = null,
                                    tint = when (tc.status) {
                                        "done" -> cs.onSurfaceVariant.copy(alpha = 0.65f)
                                        "denied" -> AgyColors.NeedsYouOrange
                                        else -> cs.primary
                                    },
                                    modifier = Modifier.size(12.dp)
                                )
                                Text(
                                    text = tc.summary,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = cs.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (tc.output.isNotBlank()) {
                                SelectionContainer {
                                    Text(
                                        text = tc.output.take(400),
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 10.5.sp,
                                        lineHeight = 14.sp,
                                        color = cs.onSurfaceVariant.copy(alpha = 0.7f),
                                        modifier = Modifier.padding(start = 18.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ToolCallRow(tc: ToolCallRecord) {
    val cs = MaterialTheme.colorScheme
    var expanded by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(cs.surface)
            .border(1.dp, cs.outline, RoundedCornerShape(12.dp))
            .clickable { expanded = !expanded }
            .padding(horizontal = 12.dp, vertical = 9.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = if (tc.status == "done") Icons.Outlined.CheckCircle else Icons.Outlined.Build,
                contentDescription = null,
                tint = when (tc.status) {
                    "done" -> AgyColors.ConnectedGreen
                    "denied" -> AgyColors.NeedsYouOrange
                    else -> cs.primary
                },
                modifier = Modifier.size(16.dp)
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = tc.summary,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Icon(
                if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                contentDescription = null,
                tint = cs.onSurfaceVariant,
                modifier = Modifier.size(16.dp)
            )
        }
        if (expanded && tc.output.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            SelectionContainer {
                Text(
                    text = tc.output.take(800),
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                    color = cs.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun InlineActionCard(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(cs.surface)
            .border(1.dp, cs.outline, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, contentDescription = null, tint = cs.primary, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
        }
        Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = null, tint = cs.onSurfaceVariant)
    }
}

@Composable
private fun ApprovalCard(
    approval: PendingApproval,
    onResolve: (ApprovalDecision) -> Unit
) {
    val cs = MaterialTheme.colorScheme
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(cs.surface)
            .border(1.5.dp, AgyColors.NeedsYouOrange, RoundedCornerShape(16.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Outlined.WarningAmber, contentDescription = null, tint = AgyColors.NeedsYouOrange)
            Text(approval.title, style = MaterialTheme.typography.titleMedium, color = AgyColors.NeedsYouOrange)
        }
        Text(approval.description, style = MaterialTheme.typography.bodyMedium)

        if (!approval.previewDiff.isNullOrBlank()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(cs.background)
                    .border(1.dp, cs.outline, RoundedCornerShape(10.dp))
                    .horizontalScroll(rememberScrollState())
                    .padding(10.dp)
            ) {
                approval.previewDiff.lines().take(24).forEach { line ->
                    val color = when {
                        line.startsWith("+") -> AgyColors.DiffAddText
                        line.startsWith("-") -> AgyColors.DiffDelText
                        line.startsWith("@@") -> cs.secondary
                        else -> cs.onSurfaceVariant
                    }
                    Text(line, fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = color)
                }
            }
        }

        if (approval.kind == "QUESTION" && approval.options.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                approval.options.forEach { opt ->
                    OutlinedButton(
                        onClick = { onResolve(ApprovalDecision(approved = true, instruction = opt)) },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text(opt)
                    }
                }
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = { onResolve(ApprovalDecision(approved = true, allowForConversation = false)) },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("Cho phép")
                }
                OutlinedButton(
                    onClick = { onResolve(ApprovalDecision(approved = true, allowForConversation = true)) },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("Luôn cho phép", maxLines = 1)
                }
            }
            OutlinedButton(
                onClick = { onResolve(ApprovalDecision(approved = false)) },
                colors = ButtonDefaults.outlinedButtonColors(contentColor = AgyColors.DangerRed),
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp)
            ) {
                Text("Từ chối")
            }
        }
    }
}

private fun formatMessageAge(tsMs: Long): String {
    val diffSec = ((System.currentTimeMillis() - tsMs) / 1000L).coerceAtLeast(0)
    return when {
        diffSec < 60 -> "vừa xong"
        diffSec < 3600 -> "${diffSec / 60}p trước"
        diffSec < 86400 -> "${diffSec / 3600}g trước"
        else -> "${diffSec / 86400}ng trước"
    }
}

@Composable
private fun InlineImageAttachmentCard(
    attachment: MessageAttachment,
    getCachedBitmap: (MessageAttachment) -> Bitmap?,
    onLoadBitmap: suspend (MessageAttachment) -> Bitmap?,
    onClick: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val bitmap by produceState<Bitmap?>(initialValue = getCachedBitmap(attachment), key1 = attachment) {
        if (value == null) {
            value = onLoadBitmap(attachment)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(11.dp))
            .background(cs.surface)
            .border(1.dp, cs.outline.copy(alpha = 0.7f), RoundedCornerShape(11.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        val bmp = bitmap
        if (bmp != null) {
            val imageBitmap = remember(bmp) { bmp.asImageBitmap() }
            val aspectRatio = remember(bmp) {
                if (bmp.width > 0 && bmp.height > 0) {
                    (bmp.width.toFloat() / bmp.height.toFloat()).coerceIn(0.25f, 10f)
                } else {
                    16f / 9f
                }
            }
            Image(
                bitmap = imageBitmap,
                contentDescription = attachment.name,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(aspectRatio)
            )
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 96.dp)
                    .padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically)
            ) {
                Icon(Icons.Outlined.Image, null, tint = cs.primary, modifier = Modifier.size(28.dp))
                Text(
                    text = attachment.name,
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun ExternalFileAttachmentCard(
    attachment: MessageAttachment,
    onOpenExternal: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val (icon, typeLabel, tint) = when {
        attachment.isVideoAttachment() -> Triple(Icons.Outlined.PlayCircle, "Video · Mở ứng dụng ngoài", Color(0xFFF97316))
        attachment.isAudioAttachment() -> Triple(Icons.Outlined.AudioFile, "Âm thanh · Mở ứng dụng ngoài", Color(0xFF22C55E))
        else -> Triple(Icons.Outlined.Description, "Tệp · Mở ứng dụng ngoài", cs.primary)
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(cs.surface)
            .border(1.dp, cs.outline.copy(alpha = 0.8f), RoundedCornerShape(10.dp))
            .clickable(onClick = onOpenExternal)
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(9.dp)
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(24.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = attachment.name,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.SemiBold,
                color = cs.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = typeLabel,
                fontSize = 11.sp,
                color = cs.onSurfaceVariant
            )
        }
        Icon(
            Icons.AutoMirrored.Outlined.OpenInNew,
            contentDescription = "Mở bằng ứng dụng ngoài",
            tint = cs.primary,
            modifier = Modifier.size(18.dp)
        )
    }
}

@Composable
private fun ImageLightboxDialog(
    attachment: MessageAttachment,
    getCachedBitmap: (MessageAttachment) -> Bitmap?,
    onLoadBitmap: suspend (MessageAttachment) -> Bitmap?,
    onOpenExternal: () -> Unit,
    onDismiss: () -> Unit
) {
    val bitmap by produceState<Bitmap?>(initialValue = getCachedBitmap(attachment), key1 = attachment) {
        if (value == null) value = onLoadBitmap(attachment)
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.94f))
                .clickable(onClick = onDismiss)
        ) {
            val bmp = bitmap
            if (bmp != null) {
                val img = remember(bmp) { bmp.asImageBitmap() }
                Image(
                    bitmap = img,
                    contentDescription = attachment.name,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(vertical = 64.dp, horizontal = 8.dp)
                )
            } else {
                CircularProgressIndicator(modifier = Modifier.align(Alignment.Center), color = Color.White)
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopCenter)
                    .background(Color.Black.copy(alpha = 0.55f))
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = attachment.name,
                    color = Color.White,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color(0xFF1A73E8))
                        .clickable(onClick = onOpenExternal)
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(Icons.AutoMirrored.Outlined.OpenInNew, null, tint = Color.White, modifier = Modifier.size(15.dp))
                    Text("Mở ngoài", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Outlined.Close, contentDescription = "Đóng", tint = Color.White)
                }
            }
        }
    }
}
