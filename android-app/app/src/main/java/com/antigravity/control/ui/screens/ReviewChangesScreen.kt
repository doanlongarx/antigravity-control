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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Publish
import androidx.compose.material.icons.outlined.RocketLaunch
import androidx.compose.material.icons.outlined.Undo
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.antigravity.control.data.model.ConflictRecord
import com.antigravity.control.data.model.DiffFile
import com.antigravity.control.ui.theme.AgyColors

@Composable
fun ReviewChangesScreen(
    projectName: String,
    diffs: List<DiffFile>,
    conflicts: List<ConflictRecord> = emptyList(),
    defaultGithubRepo: String = "",
    defaultGitBranch: String = "main",
    isPushingGitHub: Boolean = false,
    isResolvingConflict: Boolean = false,
    onRefresh: () -> Unit,
    onViewFile: (String) -> Unit,
    onRevertFile: (String) -> Unit,
    onPushAllToDrive: () -> Unit,
    onCommitAndPushGitHub: (repo: String, branch: String, message: String) -> Unit = { _, _, _ -> },
    onOpenGitHubCi: (repo: String) -> Unit = {},
    onResolveConflict: (ConflictRecord, strategy: String) -> Unit = { _, _ -> },
    onBack: () -> Unit,
    showBackButton: Boolean = true
) {
    val cs = MaterialTheme.colorScheme
    val totalAdd = diffs.sumOf { it.additions }
    val totalDel = diffs.sumOf { it.deletions }
    var showGitHubDialog by remember { mutableStateOf(false) }

    LaunchedEffect(projectName) { onRefresh() }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(cs.background)
    ) {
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
            Text("Review Changes", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            IconButton(onClick = { onOpenGitHubCi(defaultGithubRepo) }) {
                Icon(Icons.Outlined.RocketLaunch, contentDescription = "GitHub Actions CI/CD", tint = cs.primary)
            }
            if (diffs.isNotEmpty()) {
                IconButton(onClick = onPushAllToDrive) {
                    Icon(Icons.Outlined.CloudUpload, contentDescription = "Đẩy lên Google Drive", tint = AgyColors.ConnectedGreen)
                }
            }
        }

        // Summary Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 4.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(cs.surface)
                .border(1.dp, cs.outline, RoundedCornerShape(14.dp))
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "${diffs.size} tệp thay đổi · $projectName",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium
                )
                if (defaultGithubRepo.isNotBlank()) {
                    Text(
                        text = "GitHub: $defaultGithubRepo ($defaultGitBranch)",
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant
                    )
                }
            }
            Text("+$totalAdd", color = AgyColors.DiffAddText, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            Spacer(Modifier.width(8.dp))
            Text("-$totalDel", color = AgyColors.DiffDelText, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
        }

        if (diffs.isEmpty() && conflicts.isEmpty()) {
            Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Không có thay đổi chưa đồng bộ", style = MaterialTheme.typography.titleMedium)
                    Text("Mọi tệp trong $projectName đã khớp với bản Google Drive.", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                    if (defaultGithubRepo.isNotBlank()) {
                        OutlinedButton(onClick = { onOpenGitHubCi(defaultGithubRepo) }, shape = RoundedCornerShape(12.dp)) {
                            Icon(Icons.Outlined.RocketLaunch, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Xem tiến độ GitHub Actions CI/CD")
                        }
                    }
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (conflicts.isNotEmpty()) {
                    items(conflicts, key = { "conf_${it.relPath}" }) { conflict ->
                        ConflictResolutionCard(
                            conflict = conflict,
                            isBusy = isResolvingConflict,
                            onKeepAndroid = { onResolveConflict(conflict, "KEEP_ANDROID") },
                            onKeepPc = { onResolveConflict(conflict, "KEEP_REMOTE") },
                            onAiMerge = { onResolveConflict(conflict, "AI_MERGE") }
                        )
                    }
                }

                items(diffs, key = { it.path }) { file ->
                    DiffFileCard(
                        file = file,
                        onViewFile = { onViewFile(file.path) },
                        onRevert = { onRevertFile(file.path) }
                    )
                }
            }

            if (diffs.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = onPushAllToDrive,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Icon(Icons.Outlined.CloudUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Đẩy Drive", maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = { showGitHubDialog = true },
                        enabled = !isPushingGitHub,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        if (isPushingGitHub) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Outlined.Publish, contentDescription = null, modifier = Modifier.size(18.dp))
                        }
                        Spacer(Modifier.width(6.dp))
                        Text(if (isPushingGitHub) "Đang Push…" else "Push GitHub", maxLines = 1)
                    }
                }
            }
        }
    }

    if (showGitHubDialog) {
        var repo by remember { mutableStateOf(defaultGithubRepo) }
        var branch by remember { mutableStateOf(defaultGitBranch.ifBlank { "main" }) }
        var message by remember { mutableStateOf("feat($projectName): update ${diffs.size} files from Antigravity Control Android") }

        AlertDialog(
            onDismissRequest = { showGitHubDialog = false },
            title = { Text("Commit & Push lên GitHub") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "Đẩy trực tiếp ${diffs.size} tệp thay đổi qua GitHub REST API (không cần bật PC).",
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = repo,
                        onValueChange = { repo = it },
                        label = { Text("GitHub Repo (owner/repo)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = branch,
                        onValueChange = { branch = it },
                        label = { Text("Nhánh đích (branch)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = message,
                        onValueChange = { message = it },
                        label = { Text("Nội dung Commit") },
                        maxLines = 3,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        showGitHubDialog = false
                        onCommitAndPushGitHub(repo.trim(), branch.trim(), message.trim())
                    },
                    enabled = repo.contains("/") && message.isNotBlank()
                ) { Text("Commit & Push") }
            },
            dismissButton = {
                TextButton(onClick = { showGitHubDialog = false }) { Text("Hủy") }
            }
        )
    }
}

@Composable
private fun ConflictResolutionCard(
    conflict: ConflictRecord,
    isBusy: Boolean,
    onKeepAndroid: () -> Unit,
    onKeepPc: () -> Unit,
    onAiMerge: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(cs.surface)
            .border(1.5.dp, AgyColors.NeedsYouOrange, RoundedCornerShape(14.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Outlined.WarningAmber, null, tint = AgyColors.NeedsYouOrange, modifier = Modifier.size(20.dp))
            Text(
                text = "Xung đột 2 phía: ${conflict.relPath.substringAfterLast('/')}",
                style = MaterialTheme.typography.titleSmall,
                color = AgyColors.NeedsYouOrange,
                fontWeight = FontWeight.SemiBold
            )
        }
        Text(
            text = "Cả Windows PC và Android đều sửa tệp ${conflict.relPath} khi ngoại tuyến. Bản PC đã được lưu an toàn tại ${conflict.conflictCopyPath}.",
            style = MaterialTheme.typography.bodySmall,
            color = cs.onSurfaceVariant
        )
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(onClick = onKeepAndroid, enabled = !isBusy, modifier = Modifier.weight(1f), shape = RoundedCornerShape(10.dp)) {
                Text("Giữ Android", fontSize = 11.sp, maxLines = 1)
            }
            OutlinedButton(onClick = onKeepPc, enabled = !isBusy, modifier = Modifier.weight(1f), shape = RoundedCornerShape(10.dp)) {
                Text("Giữ bản PC", fontSize = 11.sp, maxLines = 1)
            }
            Button(onClick = onAiMerge, enabled = !isBusy, modifier = Modifier.weight(1f), shape = RoundedCornerShape(10.dp)) {
                Icon(Icons.Outlined.AutoAwesome, null, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(4.dp))
                Text("AI Gộp", fontSize = 11.sp, maxLines = 1)
            }
        }
    }
}

@Composable
private fun DiffFileCard(
    file: DiffFile,
    onViewFile: () -> Unit,
    onRevert: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    var expanded by remember { mutableStateOf(true) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(cs.surface)
            .border(1.dp, cs.outline, RoundedCornerShape(14.dp))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { expanded = !expanded }
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = file.path.substringAfterLast('/'),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = file.status,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = when (file.status) {
                            "ADDED" -> AgyColors.DiffAddText
                            "DELETED" -> AgyColors.DiffDelText
                            else -> AgyColors.NeedsYouOrange
                        }
                    )
                }
                Text(file.path, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
            }
            Text("+${file.additions}", color = AgyColors.DiffAddText, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
            Spacer(Modifier.width(6.dp))
            Text("-${file.deletions}", color = AgyColors.DiffDelText, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
            Spacer(Modifier.width(4.dp))
            Icon(if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, contentDescription = null, tint = cs.onSurfaceVariant)
        }

        if (expanded) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(cs.surfaceVariant.copy(alpha = 0.5f))
                    .padding(horizontal = 8.dp),
                horizontalArrangement = Arrangement.End
            ) {
                TextButton(onClick = onViewFile) { Text("Mở tệp") }
                TextButton(onClick = onRevert) {
                    Icon(Icons.Outlined.Undo, contentDescription = null)
                    Spacer(Modifier.width(4.dp))
                    Text("Hoàn tác")
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(cs.background)
                    .horizontalScroll(rememberScrollState())
                    .padding(vertical = 8.dp)
            ) {
                var lineNo = 1
                file.diff.lines().forEach { line ->
                    val bg = when {
                        line.startsWith("+") -> AgyColors.DiffAddBgDark
                        line.startsWith("-") -> AgyColors.DiffDelBgDark
                        else -> Color.Transparent
                    }
                    val fg = when {
                        line.startsWith("+") -> AgyColors.DiffAddText
                        line.startsWith("-") -> AgyColors.DiffDelText
                        line.startsWith("@@") -> cs.secondary
                        else -> cs.onSurface.copy(alpha = 0.85f)
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(bg)
                            .padding(horizontal = 10.dp, vertical = 1.5.dp)
                    ) {
                        val numLabel = if (line.startsWith("@@")) "  " else "%3d".format(lineNo++)
                        Text(
                            text = numLabel,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            color = cs.onSurfaceVariant.copy(alpha = 0.6f),
                            modifier = Modifier.width(30.dp)
                        )
                        Text(
                            text = line,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp,
                            lineHeight = 17.sp,
                            color = fg
                        )
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
        }
    }
}
