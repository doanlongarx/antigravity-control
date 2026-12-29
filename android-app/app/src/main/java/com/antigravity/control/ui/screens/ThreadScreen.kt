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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.CloudSync
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Difference
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.antigravity.control.data.ai.ApprovalDecision
import com.antigravity.control.data.model.ChatMessage
import com.antigravity.control.data.model.ConversationThread
import com.antigravity.control.data.model.ModelCatalogSnapshot
import com.antigravity.control.data.model.PendingApproval
import com.antigravity.control.data.model.PermissionPreset
import com.antigravity.control.data.model.ProjectInfo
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
    onVoiceInput: () -> Unit,
    onSend: () -> Unit,
    onStop: () -> Unit,
    onUpdateThreadScope: (project: String?, model: String, effort: String, preset: PermissionPreset) -> Unit,
    showBackButton: Boolean = true
) {
    val cs = MaterialTheme.colorScheme
    val listState = rememberLazyListState()
    var showMenu by remember { mutableStateOf(false) }
    var stepsExpanded by remember { mutableStateOf(false) }

    val preset = runCatching { PermissionPreset.valueOf(thread.permissionPreset) }
        .getOrDefault(PermissionPreset.REQUEST_REVIEW)

    LaunchedEffect(thread.messages.size, thread.pendingApproval?.id) {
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
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            items(thread.messages, key = { it.id }) { msg ->
                MessageItemView(
                    message = msg,
                    projectName = thread.projectName,
                    onOpenArtifact = { path, title ->
                        if (!thread.projectName.isNullOrBlank()) onOpenArtifactPreview(thread.projectName, path)
                    },
                    onOpenDiff = {
                        if (!thread.projectName.isNullOrBlank()) onOpenDiff(thread.projectName)
                    }
                )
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

        // Expandable Live Step Checklist above Composer (signature Antigravity Mobile UX!)
        if (thread.steps.isNotEmpty()) {
            StepChecklistPill(
                steps = thread.steps,
                expanded = stepsExpanded,
                onToggle = { stepsExpanded = !stepsExpanded }
            )
        }

        ComposerBar(
            text = composerText,
            onTextChange = onComposerTextChange,
            placeholder = "Điều hướng hoặc yêu cầu tiếp… (@tệp, /lệnh)",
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
            onTogglePermission = {
                val next = if (preset == PermissionPreset.TURBO) PermissionPreset.REQUEST_REVIEW else PermissionPreset.TURBO
                onUpdateThreadScope(thread.projectName, thread.model, thread.effort, next)
            },
            mentionableFiles = mentionableFiles,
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
    onOpenArtifact: (String, String) -> Unit,
    onOpenDiff: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val isUser = message.role == "user"

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = if (isUser) Alignment.End else Alignment.Start,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (isUser) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(18.dp, 18.dp, 4.dp, 18.dp))
                    .background(cs.primary.copy(alpha = 0.22f))
                    .border(1.dp, cs.primary.copy(alpha = 0.45f), RoundedCornerShape(18.dp, 18.dp, 4.dp, 18.dp))
                    .padding(horizontal = 14.dp, vertical = 10.dp)
            ) {
                Text(message.text, style = MaterialTheme.typography.bodyMedium, color = cs.onSurface)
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

            MarkdownText(markdown = message.text, modifier = Modifier.fillMaxWidth())

            // Inline Artifact Preview Card (like "Canary · Page >" in official screenshot!)
            if (!message.artifactPath.isNullOrBlank() && !projectName.isNullOrBlank()) {
                InlineActionCard(
                    icon = Icons.Outlined.Public,
                    title = message.artifactTitle ?: message.artifactPath,
                    subtitle = "Xem trước tương tác · ${message.artifactPath}",
                    onClick = { onOpenArtifact(message.artifactPath, message.artifactTitle ?: message.artifactPath) }
                )
            }

            // Inline Diff Summary Card (like "2 files changed +140 -13 >" in official screenshot!)
            if (!message.diffSummary.isNullOrBlank() && !projectName.isNullOrBlank()) {
                InlineActionCard(
                    icon = Icons.Outlined.Difference,
                    title = "Review Changes",
                    subtitle = message.diffSummary,
                    onClick = onOpenDiff
                )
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

@Composable
private fun StepChecklistPill(
    steps: List<StepItem>,
    expanded: Boolean,
    onToggle: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val doneCount = steps.count { it.done }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(cs.surface)
            .border(1.dp, cs.outline, RoundedCornerShape(14.dp))
            .clickable(onClick = onToggle)
            .padding(horizontal = 12.dp, vertical = 9.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "Tiến độ: $doneCount/${steps.size} bước",
                style = MaterialTheme.typography.labelMedium,
                color = cs.primary,
                modifier = Modifier.weight(1f)
            )
            Icon(
                if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                contentDescription = null,
                tint = cs.onSurfaceVariant,
                modifier = Modifier.size(18.dp)
            )
        }
        if (expanded) {
            Spacer(Modifier.height(6.dp))
            steps.forEach { st ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(vertical = 3.dp)
                ) {
                    when {
                        st.done -> Icon(Icons.Outlined.CheckCircle, null, tint = AgyColors.ConnectedGreen, modifier = Modifier.size(15.dp))
                        st.active -> CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                        else -> Icon(Icons.Outlined.RadioButtonUnchecked, null, tint = cs.onSurfaceVariant, modifier = Modifier.size(15.dp))
                    }
                    Text(st.title, style = MaterialTheme.typography.bodySmall, color = cs.onSurface)
                }
            }
        }
    }
}
