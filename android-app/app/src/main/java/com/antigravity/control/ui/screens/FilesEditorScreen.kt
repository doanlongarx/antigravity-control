package com.antigravity.control.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.InsertDriveFile
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.antigravity.control.data.model.ProjectFileNode
import com.antigravity.control.data.model.ProjectInfo
import com.antigravity.control.ui.theme.AgyColors
import kotlinx.coroutines.launch

@Composable
fun FilesEditorScreen(
    projects: List<ProjectInfo>,
    selectedProject: String,
    initialFilePath: String? = null,
    listNodes: (project: String, subDir: String) -> List<ProjectFileNode>,
    onEnsureProjectIndex: suspend (project: String) -> Unit = {},
    onLoadFileOnDemand: suspend (project: String, relPath: String) -> Result<String>,
    onSelectProject: (String) -> Unit,
    onCreateProject: (String) -> Unit,
    onSaveFile: (project: String, relPath: String, content: String, pushToDrive: Boolean) -> Unit,
    onPushProject: (String) -> Unit,
    onOpenPreview: (project: String, relPath: String) -> Unit,
    onBack: () -> Unit,
    showBackButton: Boolean = true
) {
    val cs = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    var currentDir by remember(selectedProject) { mutableStateOf("") }
    var editingPath by remember(selectedProject, initialFilePath) { mutableStateOf(initialFilePath) }
    var editorText by remember(selectedProject, editingPath) { mutableStateOf("") }
    var isLoadingFile by remember { mutableStateOf(false) }
    var isLoadingIndex by remember { mutableStateOf(false) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var refreshKey by remember { mutableStateOf(0) }
    var showProjectDropdown by remember { mutableStateOf(false) }
    var showNewFileDialog by remember { mutableStateOf(false) }
    var showNewProjectDialog by remember { mutableStateOf(false) }

    val nodes = remember(selectedProject, currentDir, refreshKey) {
        listNodes(selectedProject, currentDir)
    }

    // Automatically load cloud index (0 MB file download!) when entering an unindexed project
    LaunchedEffect(selectedProject) {
        if (listNodes(selectedProject, "").isEmpty()) {
            isLoadingIndex = true
            runCatching { onEnsureProjectIndex(selectedProject) }
            isLoadingIndex = false
            refreshKey++
        }
    }

    // Stream file content on-demand from Google Drive when editingPath changes
    LaunchedEffect(selectedProject, editingPath) {
        val target = editingPath ?: return@LaunchedEffect
        isLoadingFile = true
        loadError = null
        val res = onLoadFileOnDemand(selectedProject, target)
        isLoadingFile = false
        res.onSuccess { text ->
            editorText = text
            refreshKey++
        }.onFailure { err ->
            loadError = err.message ?: "Không thể tải tệp từ Google Drive"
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
            if (showBackButton || editingPath != null) {
                IconButton(onClick = {
                    when {
                        editingPath != null -> { editingPath = null; loadError = null }
                        currentDir.isNotBlank() -> currentDir = currentDir.substringBeforeLast('/', "")
                        else -> onBack()
                    }
                }) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Quay lại")
                }
            }

            if (editingPath != null) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = editingPath!!.substringAfterLast('/'),
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "$selectedProject/$editingPath",
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                if (editingPath!!.endsWith(".html", true) || editingPath!!.endsWith(".svg", true)) {
                    IconButton(onClick = {
                        onSaveFile(selectedProject, editingPath!!, editorText, false)
                        onOpenPreview(selectedProject, editingPath!!)
                    }) {
                        Icon(Icons.Outlined.Public, contentDescription = "Xem trước", tint = cs.primary)
                    }
                }
                IconButton(onClick = {
                    onSaveFile(selectedProject, editingPath!!, editorText, false)
                    refreshKey++
                }) {
                    Icon(Icons.Outlined.Save, contentDescription = "Lưu cục bộ")
                }
                IconButton(onClick = {
                    onSaveFile(selectedProject, editingPath!!, editorText, true)
                    refreshKey++
                }) {
                    Icon(Icons.Outlined.CloudUpload, contentDescription = "Lưu & Đẩy Drive", tint = AgyColors.ConnectedGreen)
                }
            } else {
                Box(modifier = Modifier.weight(1f)) {
                    Column(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { showProjectDropdown = true }
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    ) {
                        Text(selectedProject, style = MaterialTheme.typography.titleMedium, maxLines = 1)
                        Text(
                            text = if (currentDir.isBlank()) "☁ Cloud-First Workspace ▾" else "/$currentDir",
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant
                        )
                    }
                    DropdownMenu(expanded = showProjectDropdown, onDismissRequest = { showProjectDropdown = false }) {
                        projects.forEach { p ->
                            DropdownMenuItem(
                                text = { Text("${p.name} (${p.fileCount} tệp)") },
                                onClick = {
                                    onSelectProject(p.name)
                                    currentDir = ""
                                    showProjectDropdown = false
                                }
                            )
                        }
                    }
                }

                IconButton(onClick = { showNewProjectDialog = true }) {
                    Icon(Icons.Outlined.CreateNewFolder, contentDescription = "Tạo dự án mới")
                }
                IconButton(onClick = { showNewFileDialog = true }) {
                    Icon(Icons.Outlined.Add, contentDescription = "Tạo tệp mới")
                }
                IconButton(onClick = {
                    onPushProject(selectedProject)
                    scope.launch {
                        isLoadingIndex = true
                        runCatching { onEnsureProjectIndex(selectedProject) }
                        isLoadingIndex = false
                        refreshKey++
                    }
                }) {
                    Icon(Icons.Outlined.CloudUpload, contentDescription = "Đồng bộ Google Drive", tint = AgyColors.ConnectedGreen)
                }
            }
        }

        if (editingPath != null) {
            if (isLoadingFile) {
                Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        CircularProgressIndicator(strokeWidth = 2.5.dp)
                        Text("Đang tải trực tiếp từ Google Drive…", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                    }
                }
            } else if (loadError != null) {
                Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Không thể tải tệp", style = MaterialTheme.typography.titleMedium, color = AgyColors.NeedsYouOrange)
                        Text(loadError!!, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                    }
                }
            } else {
                val lineCount = editorText.lines().size
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(cs.surface)
                        .padding(horizontal = 14.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("$lineCount dòng · UTF-8", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
                    Text("Cloud-First · Tối ưu bộ nhớ", style = MaterialTheme.typography.labelSmall, color = AgyColors.ConnectedGreen)
                }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .horizontalScroll(rememberScrollState())
                        .padding(14.dp)
                ) {
                    BasicTextField(
                        value = editorText,
                        onValueChange = { editorText = it },
                        textStyle = TextStyle(
                            fontFamily = FontFamily.Monospace,
                            fontSize = 13.sp,
                            lineHeight = 20.sp,
                            color = cs.onSurface
                        ),
                        cursorBrush = SolidColor(cs.primary),
                        modifier = Modifier.fillMaxSize()
                    )
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(cs.surface)
                        .padding(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            onSaveFile(selectedProject, editingPath!!, editorText, false)
                            refreshKey++
                        },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text("Lưu cục bộ")
                    }
                    Button(
                        onClick = {
                            onSaveFile(selectedProject, editingPath!!, editorText, true)
                            refreshKey++
                        },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text("Lưu & Đẩy Drive")
                    }
                }
            }
        } else {
            if (isLoadingIndex && nodes.isEmpty()) {
                Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        CircularProgressIndicator(strokeWidth = 2.5.dp)
                        Text("Đang đọc cây thư mục từ Google Drive (0 MB bộ nhớ máy)…", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(12.dp)
                ) {
                    if (currentDir.isNotBlank()) {
                        item {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(cs.surface)
                                    .clickable { currentDir = currentDir.substringBeforeLast('/', "") }
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Outlined.Folder, contentDescription = null, tint = cs.onSurfaceVariant)
                                Spacer(Modifier.width(12.dp))
                                Text("..", style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }

                    items(nodes, key = { it.path }) { node ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(cs.surface)
                                .border(1.dp, cs.outline.copy(alpha = 0.6f), RoundedCornerShape(12.dp))
                                .clickable {
                                    if (node.isDirectory) {
                                        currentDir = node.path
                                    } else {
                                        editingPath = node.path
                                    }
                                }
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = if (node.isDirectory) Icons.Outlined.Folder else Icons.AutoMirrored.Outlined.InsertDriveFile,
                                contentDescription = null,
                                tint = if (node.isDirectory) cs.primary else cs.onSurfaceVariant,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(node.name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                                if (!node.isDirectory) {
                                    val sizeLabel = formatFileSizeCompact(node.sizeBytes)
                                    Text(
                                        text = if (node.isCachedLocally) "$sizeLabel · Đã cache" else "$sizeLabel · Trên Google Drive",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (node.isCachedLocally) cs.onSurfaceVariant else cs.primary
                                    )
                                }
                            }
                            if (!node.isDirectory && !node.isCachedLocally) {
                                Icon(
                                    Icons.Outlined.Cloud,
                                    contentDescription = "Trên Google Drive",
                                    tint = cs.primary.copy(alpha = 0.8f),
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                            if (node.isDirty) {
                                Spacer(Modifier.width(6.dp))
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(AgyColors.NeedsYouOrange.copy(alpha = 0.18f))
                                        .padding(horizontal = 7.dp, vertical = 2.dp)
                                ) {
                                    Text(
                                        text = node.changeStatus?.take(1) ?: "M",
                                        color = AgyColors.NeedsYouOrange,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showNewFileDialog) {
        var newPath by remember { mutableStateOf(if (currentDir.isBlank()) "src/NewFile.kt" else "$currentDir/NewFile.kt") }
        AlertDialog(
            onDismissRequest = { showNewFileDialog = false },
            title = { Text("Tạo tệp mới trong $selectedProject") },
            text = {
                OutlinedTextField(
                    value = newPath,
                    onValueChange = { newPath = it },
                    label = { Text("Đường dẫn tương đối") },
                    singleLine = true
                )
            },
            confirmButton = {
                Button(onClick = {
                    val clean = newPath.trim().trimStart('/')
                    if (clean.isNotBlank()) {
                        onSaveFile(selectedProject, clean, "", false)
                        editingPath = clean
                        editorText = ""
                        refreshKey++
                    }
                    showNewFileDialog = false
                }) { Text("Tạo") }
            },
            dismissButton = {
                TextButton(onClick = { showNewFileDialog = false }) { Text("Hủy") }
            }
        )
    }

    if (showNewProjectDialog) {
        var newProjName by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showNewProjectDialog = false },
            title = { Text("Tạo dự án Cloud mới") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Dự án mới sẽ được đẩy lên Google Drive và tự động tải về PC Windows khi máy tính bật.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    OutlinedTextField(
                        value = newProjName,
                        onValueChange = { newProjName = it },
                        label = { Text("Tên dự án") },
                        singleLine = true
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    if (newProjName.isNotBlank()) {
                        onCreateProject(newProjName.trim())
                        currentDir = ""
                    }
                    showNewProjectDialog = false
                }) { Text("Tạo dự án") }
            },
            dismissButton = {
                TextButton(onClick = { showNewProjectDialog = false }) { Text("Hủy") }
            }
        )
    }
}

private fun formatFileSizeCompact(bytes: Long): String = when {
    bytes <= 0L -> "0 B"
    bytes < 1024L -> "$bytes B"
    bytes < 1024L * 1024L -> "%.1f KB".format(bytes / 1024.0)
    else -> "%.2f MB".format(bytes / (1024.0 * 1024.0))
}
