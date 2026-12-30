package com.antigravity.control.ui.components

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AlternateEmail
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.CheckBox
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CloudSync
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.antigravity.control.data.model.ComposerAttachment
import com.antigravity.control.data.model.ModelCatalogSnapshot
import com.antigravity.control.data.model.PermissionPreset
import com.antigravity.control.data.model.ProjectInfo
import com.antigravity.control.data.model.QuotaAccount
import com.antigravity.control.data.models.ModelCatalogManager
import com.antigravity.control.ui.theme.AgyColors

private val SLASH_COMMANDS = listOf(
    "/plan" to "Lập kế hoạch chi tiết trước khi sửa code",
    "/review" to "Kiểm tra lỗi và đánh giá các thay đổi hiện tại",
    "/fix" to "Tìm và sửa bug trong dự án",
    "/explain" to "Giải thích kiến trúc và luồng mã nguồn",
    "/sync" to "Đẩy thay đổi lên Google Drive ngay",
    "/build" to "Chạy lệnh build trên PC Bridge (khi máy tính bật)"
)

/**
 * Official Antigravity Desktop-faithful unified Composer Box:
 * - Single dark rounded card with subtle border
 * - Top inside card: attached image thumbnails (with × remove badge) + active project/context pills
 * - Middle: multi-line editable prompt box (supports full finger text selection & paste)
 * - Bottom toolbar inside card:
 *     Left:  [+] Add Context menu (Files / Folder / Mentions / Actions / Browser / Drive)  ·  [✦ Model Effort ⌄]
 *     Right: [🛡 Turbo / Review ⌄]  ·  [🎤]  ·  [→] Blue circle send button (or Red Stop when running)
 */
@Composable
fun ComposerBar(
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    placeholder: String,
    isRunning: Boolean,
    projects: List<ProjectInfo>,
    selectedProject: String?,
    onSelectProject: (String?) -> Unit,
    modelCatalog: ModelCatalogSnapshot,
    selectedModel: String,
    selectedEffort: String,
    isRefreshingModels: Boolean,
    onRefreshModels: () -> Unit,
    onSelectModelAndEffort: (modelId: String, effort: String) -> Unit,
    permissionPreset: PermissionPreset,
    onSelectPermission: (PermissionPreset) -> Unit,
    mentionableFiles: List<String>,
    attachments: List<ComposerAttachment> = emptyList(),
    onPickAttachment: () -> Unit = {},
    onRemoveAttachment: (String) -> Unit = {},
    onOpenBrowser: () -> Unit = {},
    onOpenDrive: () -> Unit = {},
    onViewUsage: () -> Unit = {},
    quotaAccounts: List<QuotaAccount> = emptyList(),
    onVoiceInput: () -> Unit,
    onSend: () -> Unit,
    onStop: () -> Unit,
    modifier: Modifier = Modifier
) {
    val cs = MaterialTheme.colorScheme
    var showAddContextMenu by remember { mutableStateOf(false) }
    var showFolderDialog by remember { mutableStateOf(false) }
    var showModelPicker by remember { mutableStateOf(false) }
    var showPermissionMenu by remember { mutableStateOf(false) }

    val modelsList = modelCatalog.models.ifEmpty { ModelCatalogManager.builtinModels() }
    val matchedModel = modelsList.find {
        it.id.equals(selectedModel, ignoreCase = true) ||
            it.variantIds.values.any { v -> v.equals(selectedModel, ignoreCase = true) }
    }
    val modelDisplayName = matchedModel?.displayName ?: selectedModel
    val modelProvider = matchedModel?.provider ?: if (selectedModel.contains("claude", true)) "claude" else "gemini"
    val effortLabel = ModelCatalogManager.effortLabel(selectedEffort)

    val text = value.text
    val lastWord = text.substringAfterLast(' ').substringAfterLast('\n')
    val showSlashSuggestions = lastWord.startsWith("/") && lastWord.length <= 14
    val showAtSuggestions = lastWord.startsWith("@") && mentionableFiles.isNotEmpty()

    val updateTextToEnd: (String) -> Unit = { next ->
        onValueChange(TextFieldValue(text = next, selection = TextRange(next.length)))
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(cs.background)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        // Inline / slash commands popup
        if (showSlashSuggestions) {
            val matches = SLASH_COMMANDS.filter { it.first.startsWith(lastWord, ignoreCase = true) }
            if (matches.isNotEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(cs.surface)
                        .border(1.dp, cs.outline, RoundedCornerShape(14.dp))
                        .padding(6.dp)
                ) {
                    matches.forEach { (cmd, desc) ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable {
                                    val prefix = text.dropLast(lastWord.length)
                                    updateTextToEnd("$prefix$cmd ")
                                }
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(cmd, color = cs.primary, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodySmall)
                            Text(desc, color = cs.onSurfaceVariant, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }

        // Inline @ file mention popup
        if (showAtSuggestions) {
            val q = lastWord.removePrefix("@")
            val matches = mentionableFiles.filter { q.isBlank() || it.contains(q, ignoreCase = true) }.take(6)
            if (matches.isNotEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(cs.surface)
                        .border(1.dp, cs.outline, RoundedCornerShape(14.dp))
                        .padding(6.dp)
                ) {
                    matches.forEach { path ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable {
                                    val prefix = text.dropLast(lastWord.length)
                                    updateTextToEnd("$prefix@$path ")
                                }
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Outlined.AlternateEmail, contentDescription = null, tint = cs.primary, modifier = Modifier.size(16.dp))
                            Text(path, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }

        // Unified Antigravity Desktop Composer Card
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(cs.surface)
                .border(1.dp, cs.outline, RoundedCornerShape(18.dp))
                .padding(start = 12.dp, end = 10.dp, top = 10.dp, bottom = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Top context strip inside card: attached image thumbnails (like Desktop) + active workspace folder chip
            if (attachments.isNotEmpty() || selectedProject != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    attachments.forEach { att ->
                        if (att.isImage) {
                            AttachmentImageThumb(
                                attachment = att,
                                onRemove = { onRemoveAttachment(att.id) }
                            )
                        } else {
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(cs.surfaceVariant)
                                    .border(1.dp, cs.outline, RoundedCornerShape(10.dp))
                                    .padding(horizontal = 8.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Icon(Icons.Outlined.AttachFile, null, tint = cs.primary, modifier = Modifier.size(14.dp))
                                Text(att.name, style = MaterialTheme.typography.labelSmall, color = cs.onSurface, maxLines = 1)
                                Icon(
                                    Icons.Outlined.Close,
                                    contentDescription = "Gỡ tệp",
                                    tint = cs.onSurfaceVariant,
                                    modifier = Modifier
                                        .size(14.dp)
                                        .clickable { onRemoveAttachment(att.id) }
                                )
                            }
                        }
                    }

                    if (selectedProject != null) {
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(cs.surfaceVariant.copy(alpha = 0.7f))
                                .border(1.dp, cs.outline.copy(alpha = 0.8f), RoundedCornerShape(10.dp))
                                .clickable { showFolderDialog = true }
                                .padding(horizontal = 8.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Icon(Icons.Outlined.Folder, null, tint = cs.onSurfaceVariant, modifier = Modifier.size(13.dp))
                            Text(
                                text = selectedProject,
                                style = MaterialTheme.typography.labelSmall,
                                color = cs.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Icon(Icons.Outlined.KeyboardArrowDown, null, tint = cs.onSurfaceVariant, modifier = Modifier.size(13.dp))
                        }
                    }
                }
            }

            // Multi-line Prompt Text Input
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 42.dp, max = 140.dp)
                    .padding(horizontal = 2.dp),
                contentAlignment = Alignment.TopStart
            ) {
                if (text.isEmpty()) {
                    Text(
                        text = placeholder,
                        style = MaterialTheme.typography.bodyMedium,
                        color = cs.onSurfaceVariant.copy(alpha = 0.8f),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                BasicTextField(
                    value = value,
                    onValueChange = onValueChange,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(
                        color = cs.onSurface,
                        lineHeight = 21.sp
                    ),
                    cursorBrush = SolidColor(cs.primary),
                    modifier = Modifier.fillMaxWidth()
                )
            }

            // Bottom Toolbar INSIDE the Composer Card — faithful to official Antigravity Desktop
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // [+] Add Context Menu Button
                Box {
                    IconButton(
                        onClick = { showAddContextMenu = true },
                        modifier = Modifier.size(30.dp)
                    ) {
                        Icon(
                            Icons.Outlined.Add,
                            contentDescription = "Add Context",
                            tint = cs.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    DropdownMenu(
                        expanded = showAddContextMenu,
                        onDismissRequest = { showAddContextMenu = false },
                        containerColor = cs.surfaceVariant
                    ) {
                        Text(
                            text = "Add Context",
                            style = MaterialTheme.typography.labelMedium,
                            color = cs.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                        )
                        HorizontalDivider(color = cs.outline.copy(alpha = 0.5f))
                        DropdownMenuItem(
                            leadingIcon = { Icon(Icons.Outlined.AttachFile, null, modifier = Modifier.size(18.dp)) },
                            text = { Text("Files (Ảnh / Tệp)") },
                            onClick = {
                                showAddContextMenu = false
                                onPickAttachment()
                            }
                        )
                        DropdownMenuItem(
                            leadingIcon = { Icon(Icons.Outlined.Folder, null, modifier = Modifier.size(18.dp)) },
                            text = { Text("Folder (Chọn dự án)") },
                            onClick = {
                                showAddContextMenu = false
                                showFolderDialog = true
                            }
                        )
                        DropdownMenuItem(
                            leadingIcon = { Icon(Icons.Outlined.AlternateEmail, null, modifier = Modifier.size(18.dp)) },
                            text = { Text("Mentions (@tệp)") },
                            onClick = {
                                showAddContextMenu = false
                                val sep = if (text.isNotEmpty() && !text.endsWith(" ") && !text.endsWith("\n")) " " else ""
                                updateTextToEnd("$text$sep@")
                            }
                        )
                        DropdownMenuItem(
                            leadingIcon = { Icon(Icons.Outlined.CheckBox, null, modifier = Modifier.size(18.dp)) },
                            text = { Text("Actions (/lệnh)") },
                            onClick = {
                                showAddContextMenu = false
                                val sep = if (text.isNotEmpty() && !text.endsWith(" ") && !text.endsWith("\n")) " " else ""
                                updateTextToEnd("$text$sep/")
                            }
                        )
                        DropdownMenuItem(
                            leadingIcon = { Icon(Icons.Outlined.Public, null, modifier = Modifier.size(18.dp)) },
                            text = { Text("Browser") },
                            onClick = {
                                showAddContextMenu = false
                                onOpenBrowser()
                            }
                        )
                        DropdownMenuItem(
                            leadingIcon = { Icon(Icons.Outlined.CloudSync, null, modifier = Modifier.size(18.dp)) },
                            text = { Text("Drive") },
                            onClick = {
                                showAddContextMenu = false
                                onOpenDrive()
                            }
                        )
                    }
                }

                // [✦ Gemini Neon Extra High ⌄] Model Picker Trigger — uses full available space without truncation
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { showModelPicker = true }
                        .padding(horizontal = 4.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    ModelProviderGlyph(provider = modelProvider, size = 15.dp)
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = buildAnnotatedString {
                            withStyle(SpanStyle(color = cs.onSurface, fontWeight = FontWeight.Medium)) {
                                append(modelDisplayName)
                            }
                            append(" ")
                            withStyle(SpanStyle(color = cs.onSurfaceVariant, fontWeight = FontWeight.Normal)) {
                                append(effortLabel)
                            }
                        },
                        fontSize = 12.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    Icon(
                        Icons.Outlined.KeyboardArrowDown,
                        contentDescription = null,
                        tint = cs.onSurfaceVariant,
                        modifier = Modifier.size(15.dp)
                    )
                }

                // [🛡 Turbo / Review ⌄] Permission Selector
                Box {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { showPermissionMenu = true }
                            .padding(horizontal = 4.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Outlined.Shield,
                            contentDescription = null,
                            tint = if (permissionPreset == PermissionPreset.TURBO) cs.onSurfaceVariant else cs.primary,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(Modifier.width(3.dp))
                        Text(
                            text = if (permissionPreset == PermissionPreset.TURBO) "Turbo" else "Review",
                            fontSize = 12.sp,
                            color = cs.onSurfaceVariant,
                            maxLines = 1
                        )
                        Icon(
                            Icons.Outlined.KeyboardArrowDown,
                            contentDescription = null,
                            tint = cs.onSurfaceVariant,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                    DropdownMenu(
                        expanded = showPermissionMenu,
                        onDismissRequest = { showPermissionMenu = false },
                        containerColor = cs.surfaceVariant
                    ) {
                        DropdownMenuItem(
                            text = { Text("Turbo (Tự động thực thi)") },
                            onClick = {
                                onSelectPermission(PermissionPreset.TURBO)
                                showPermissionMenu = false
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Review (Hỏi duyệt trước khi sửa)") },
                            onClick = {
                                onSelectPermission(PermissionPreset.REQUEST_REVIEW)
                                showPermissionMenu = false
                            }
                        )
                    }
                }

                // Mic button
                IconButton(onClick = onVoiceInput, modifier = Modifier.size(30.dp)) {
                    Icon(
                        Icons.Outlined.Mic,
                        contentDescription = "Đọc giọng nói",
                        tint = cs.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }

                Spacer(Modifier.width(3.dp))

                // Blue circular ArrowForward Send/Queue button + Red Stop button when running
                val canSend = text.isNotBlank() || attachments.isNotEmpty()
                if (isRunning) {
                    if (canSend) {
                        Box(
                            modifier = Modifier
                                .size(32.dp)
                                .clip(CircleShape)
                                .background(cs.primary)
                                .clickable(onClick = onSend),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                Icons.AutoMirrored.Outlined.ArrowForward,
                                contentDescription = "Xếp hàng gửi sau khi xong",
                                tint = Color.White,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                        Spacer(Modifier.width(5.dp))
                    }
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(AgyColors.DangerRed)
                            .clickable(onClick = onStop),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Outlined.Stop, contentDescription = "Dừng", tint = Color.White, modifier = Modifier.size(17.dp))
                    }
                } else {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(if (canSend) cs.primary else cs.primary.copy(alpha = 0.42f))
                            .clickable(enabled = canSend, onClick = onSend),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.AutoMirrored.Outlined.ArrowForward,
                            contentDescription = "Gửi lệnh",
                            tint = if (canSend) Color.White else Color.White.copy(alpha = 0.78f),
                            modifier = Modifier.size(17.dp)
                        )
                    }
                }
            }
        }

        if (showModelPicker) {
            ModelPickerSheet(
                catalog = modelCatalog,
                selectedModelId = selectedModel,
                selectedEffort = selectedEffort,
                isRefreshing = isRefreshingModels,
                quotaAccounts = quotaAccounts,
                onRefresh = onRefreshModels,
                onSelect = onSelectModelAndEffort,
                onViewUsage = onViewUsage,
                onDismiss = { showModelPicker = false }
            )
        }

        if (showFolderDialog) {
            AlertDialog(
                onDismissRequest = { showFolderDialog = false },
                title = { Text("Chọn thư mục dự án (Workspace)") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (selectedProject == null) cs.primary.copy(alpha = 0.16f) else Color.Transparent)
                                .clickable { onSelectProject(null); showFolderDialog = false }
                                .padding(horizontal = 10.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Không chọn dự án (Hỏi đáp chung)", style = MaterialTheme.typography.bodyMedium)
                        }
                        projects.forEach { proj ->
                            val picked = proj.name == selectedProject
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (picked) cs.primary.copy(alpha = 0.16f) else Color.Transparent)
                                    .clickable { onSelectProject(proj.name); showFolderDialog = false }
                                    .padding(horizontal = 10.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(Icons.Outlined.Folder, null, tint = if (picked) cs.primary else cs.onSurfaceVariant, modifier = Modifier.size(18.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(proj.name, style = MaterialTheme.typography.bodyMedium, fontWeight = if (picked) FontWeight.SemiBold else FontWeight.Normal)
                                    Text("${proj.fileCount} tệp · ☁ Drive", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                                }
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { showFolderDialog = false }) { Text("Đóng") }
                }
            )
        }
    }
}

@Composable
private fun AttachmentImageThumb(
    attachment: ComposerAttachment,
    onRemove: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val bitmap = remember(attachment.localPath) {
        runCatching {
            val opts = BitmapFactory.Options().apply { inSampleSize = 4 }
            BitmapFactory.decodeFile(attachment.localPath, opts)?.asImageBitmap()
        }.getOrNull()
    }
    Box(modifier = Modifier.size(48.dp)) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .align(Alignment.BottomStart)
                .clip(RoundedCornerShape(10.dp))
                .background(cs.surfaceVariant)
                .border(1.dp, cs.outline, RoundedCornerShape(10.dp)),
            contentAlignment = Alignment.Center
        ) {
            if (bitmap != null) {
                Image(
                    bitmap = bitmap,
                    contentDescription = attachment.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Icon(Icons.Outlined.AttachFile, null, tint = cs.primary, modifier = Modifier.size(18.dp))
            }
        }
        Box(
            modifier = Modifier
                .size(18.dp)
                .align(Alignment.TopEnd)
                .clip(CircleShape)
                .background(Color(0xFF1F232B))
                .border(1.dp, cs.outline, CircleShape)
                .clickable(onClick = onRemove),
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Outlined.Close, contentDescription = "Gỡ ảnh", tint = Color.White, modifier = Modifier.size(11.dp))
        }
    }
}
