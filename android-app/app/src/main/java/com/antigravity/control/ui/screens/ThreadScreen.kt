package com.antigravity.control.ui.screens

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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.CloudSync
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Difference
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.Refresh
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.antigravity.control.data.ai.ApprovalDecision
import com.antigravity.control.data.model.ChatMessage
import com.antigravity.control.data.model.ComposerAttachment
import com.antigravity.control.data.model.ConversationThread
import com.antigravity.control.data.model.ModelCatalogSnapshot
import com.antigravity.control.data.model.PendingApproval
import com.antigravity.control.data.model.PermissionPreset
import com.antigravity.control.data.model.ProjectInfo
import com.antigravity.control.data.model.QuotaAccount
import com.antigravity.control.data.model.StepItem
import com.antigravity.control.data.model.ThreadStatus
import com.antigravity.control.data.model.ToolCallRecord
import com.antigravity.control.ui.components.ComposerBar
import com.antigravity.control.ui.components.MarkdownText
import com.antigravity.control.ui.theme.AgyColors

@Composable
fun ThreadScreen(
    thread: ConversationThread,
    projects: List<ProjectInfo>,
    modelCatalog: ModelCatalogSnapshot,
    isRefreshingModels: Boolean,
    onRefreshModels: () -> Unit,
    mentionableFiles: List<String>,
    attachments: List<ComposerAttachment> = emptyList(),
    onPickAttachment: () -> Unit = {},
    onRemoveAttachment: (String) -> Unit = {},
    onOpenBrowser: () -> Unit = {},
    onViewUsage: () -> Unit = {},
    quotaAccounts: List<QuotaAccount> = emptyList(),
    composerText: String,
    onComposerTextChange: (String) -> Unit,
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
    showBackButton: Boolean = true
) {
    val cs = MaterialTheme.colorScheme
    val clipboard = LocalClipboardManager.current
    val listState = rememberLazyListState()
    var showMenu by remember { mutableStateOf(false) }

    val preset = runCatching { PermissionPreset.valueOf(thread.permissionPreset) }
        .getOrDefault(PermissionPreset.REQUEST_REVIEW)

    LaunchedEffect(thread.messages.size, thread.pendingApproval?.id, thread.steps.size) {
        if (thread.messages.isNotEmpty()) {
            listState.animateScrollToItem(thread.messages.lastIndex)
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
                Text(
                    text = thread.title,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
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
            items(thread.messages, key = { it.id }) { msg ->
                MessageItemView(
                    message = msg,
                    projectName = thread.projectName,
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
                    }
                )
            }

            // Live Step Checklist Card inline inside the conversation (matches Antigravity Desktop screenshot!)
            val isThreadRunning = thread.statusEnum() == ThreadStatus.RUNNING
            if (thread.steps.isNotEmpty() && (isThreadRunning || thread.steps.any { it.done })) {
                item(key = "live_steps_card") {
                    DesktopStepsCard(
                        steps = thread.steps,
                        isRunning = isThreadRunning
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

        ComposerBar(
            text = composerText,
            onTextChange = onComposerTextChange,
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
            attachments = attachments,
            onPickAttachment = onPickAttachment,
            onRemoveAttachment = onRemoveAttachment,
            onOpenBrowser = onOpenBrowser,
            onOpenDrive = {
                if (!thread.projectName.isNullOrBlank()) onSyncProject(thread.projectName)
            },
            onViewUsage = onViewUsage,
            quotaAccounts = quotaAccounts,
            onVoiceInput = onVoiceInput,
            onSend = onSend,
            onStop = onStop
        )
    }
}

@Composable
private fun MessageItemView(
    message: ChatMessage,
    projectName: String?,
    onCopyFull: () -> Unit,
    onUndoToHere: () -> Unit,
    onRegenerate: () -> Unit,
    onOpenArtifact: (String, String) -> Unit,
    onOpenDiff: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val isUser = message.role == "user"

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = if (isUser) Alignment.End else Alignment.Start,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        if (isUser) {
            // Official Antigravity Desktop user prompt card — supports finger long-press word selection!
            Column(
                modifier = Modifier
                    .widthIn(max = 340.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(cs.surfaceVariant)
                    .border(1.dp, cs.outline, RoundedCornerShape(14.dp))
                    .padding(horizontal = 14.dp, vertical = 11.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (message.attachmentLabels.isNotEmpty()) {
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

                // SelectionContainer allows finger long-press to select & copy individual words!
                SelectionContainer {
                    Text(
                        text = message.text,
                        style = MaterialTheme.typography.bodyMedium,
                        lineHeight = 21.sp,
                        color = cs.onSurface
                    )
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
            // Tool Execution Summary Cards
            if (message.toolCalls.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    message.toolCalls.forEach { tc ->
                        ToolCallRow(tc)
                    }
                }
            }

            // Selectable Markdown reply (supports finger long-press word-by-word copy!)
            MarkdownText(markdown = message.text, modifier = Modifier.fillMaxWidth())

            // Inline Artifact Preview Card
            if (!message.artifactPath.isNullOrBlank() && !projectName.isNullOrBlank()) {
                InlineActionCard(
                    icon = Icons.Outlined.Public,
                    title = message.artifactTitle ?: message.artifactPath,
                    subtitle = "Xem trước tương tác · ${message.artifactPath}",
                    onClick = { onOpenArtifact(message.artifactPath, message.artifactTitle ?: message.artifactPath) }
                )
            }

            // Official Antigravity Desktop Review bar: "N files changed +add -del >   [Review]"
            if (!message.diffSummary.isNullOrBlank() && !projectName.isNullOrBlank()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(cs.surface)
                        .border(1.dp, cs.outline, RoundedCornerShape(12.dp))
                        .clickable(onClick = onOpenDiff)
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = message.diffSummary,
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        color = cs.onSurface,
                        modifier = Modifier.weight(1f)
                    )
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(cs.surfaceVariant)
                            .border(1.dp, cs.outline, RoundedCornerShape(8.dp))
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(Icons.Outlined.Difference, null, tint = cs.onSurface, modifier = Modifier.size(14.dp))
                        Text("Review", style = MaterialTheme.typography.labelSmall, color = cs.onSurface, fontWeight = FontWeight.Medium)
                    }
                }
            }

            // Official Antigravity Desktop assistant action bar: "[Copy]  [Regenerate]  5m ago"
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.padding(top = 2.dp)
            ) {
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
                        contentDescription = "Sao chép phản hồi",
                        tint = cs.onSurfaceVariant,
                        modifier = Modifier.size(14.dp)
                    )
                    Text("Copy", fontSize = 11.sp, color = cs.onSurfaceVariant)
                }
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(onClick = onRegenerate)
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Icon(
                        Icons.Outlined.Refresh,
                        contentDescription = "Chạy lại",
                        tint = cs.onSurfaceVariant,
                        modifier = Modifier.size(14.dp)
                    )
                    Text("Chạy lại", fontSize = 11.sp, color = cs.onSurfaceVariant)
                }
                Text(
                    text = formatMessageAge(message.timestampMs),
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun DesktopStepsCard(
    steps: List<StepItem>,
    isRunning: Boolean
) {
    val cs = MaterialTheme.colorScheme
    val activeStep = steps.firstOrNull { it.active }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(cs.surface)
                .border(1.dp, cs.outline, RoundedCornerShape(14.dp))
                .padding(horizontal = 14.dp, vertical = 11.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            steps.forEach { st ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    when {
                        st.done -> Icon(Icons.Outlined.CheckCircle, null, tint = cs.onSurfaceVariant, modifier = Modifier.size(16.dp))
                        isRunning && st.active -> CircularProgressIndicator(modifier = Modifier.size(15.dp), strokeWidth = 2.dp, color = cs.onSurface)
                        else -> Icon(Icons.Outlined.RadioButtonUnchecked, null, tint = cs.onSurfaceVariant.copy(alpha = 0.6f), modifier = Modifier.size(16.dp))
                    }
                    Text(
                        text = st.title,
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = if (st.active) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (st.active) cs.onSurface else cs.onSurfaceVariant
                    )
                }
            }
        }

        if (isRunning && activeStep != null) {
            Text(
                text = "${activeStep.title}…",
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 4.dp)
            )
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
