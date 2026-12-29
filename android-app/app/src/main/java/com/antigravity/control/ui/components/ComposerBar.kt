package com.antigravity.control.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.AlternateEmail
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.SmartToy
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.antigravity.control.data.model.ModelCatalogSnapshot
import com.antigravity.control.data.model.PermissionPreset
import com.antigravity.control.data.model.ProjectInfo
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

@Composable
fun ComposerBar(
    text: String,
    onTextChange: (String) -> Unit,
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
    onTogglePermission: () -> Unit,
    mentionableFiles: List<String>,
    onVoiceInput: () -> Unit,
    onSend: () -> Unit,
    onStop: () -> Unit,
    modifier: Modifier = Modifier
) {
    val cs = MaterialTheme.colorScheme
    var showProjectMenu by remember { mutableStateOf(false) }
    var showModelPicker by remember { mutableStateOf(false) }

    val modelsList = modelCatalog.models.ifEmpty { ModelCatalogManager.builtinModels() }
    val matchedModel = modelsList.find {
        it.id.equals(selectedModel, ignoreCase = true) ||
            it.variantIds.values.any { v -> v.equals(selectedModel, ignoreCase = true) }
    }
    val modelDisplayName = matchedModel?.displayName ?: selectedModel
    val modelProvider = matchedModel?.provider ?: if (selectedModel.contains("claude", true)) "claude" else "gemini"
    val effortLabel = ModelCatalogManager.effortLabel(selectedEffort)

    // Detect inline "@" mention or "/" slash command popups
    val lastWord = text.substringAfterLast(' ').substringAfterLast('\n')
    val showSlashSuggestions = lastWord.startsWith("/") && lastWord.length <= 14
    val showAtSuggestions = lastWord.startsWith("@") && mentionableFiles.isNotEmpty()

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
                                    onTextChange("$prefix$cmd ")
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
                                    onTextChange("$prefix@$path ")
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

        // Compact Scope Chips Row (Project · Model · Effort · Permission)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box {
                MiniScopeChip(
                    icon = Icons.Outlined.Folder,
                    label = selectedProject ?: "Không chọn dự án",
                    onClick = { showProjectMenu = true }
                )
                DropdownMenu(expanded = showProjectMenu, onDismissRequest = { showProjectMenu = false }) {
                    DropdownMenuItem(
                        text = { Text("Không chọn dự án (Hỏi đáp chung)") },
                        onClick = { onSelectProject(null); showProjectMenu = false }
                    )
                    projects.forEach { proj ->
                        DropdownMenuItem(
                            text = { Text("${proj.name} (${proj.fileCount} tệp)") },
                            onClick = { onSelectProject(proj.name); showProjectMenu = false }
                        )
                    }
                }
            }

            // Antigravity Live Model + Thinking Effort Picker Chip
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(cs.surface)
                    .border(1.dp, cs.outline, RoundedCornerShape(10.dp))
                    .clickable { showModelPicker = true }
                    .padding(horizontal = 9.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                ModelProviderGlyph(provider = modelProvider, size = 14.dp)
                Spacer(Modifier.width(5.dp))
                Text(
                    text = "$modelDisplayName · $effortLabel",
                    style = MaterialTheme.typography.labelMedium,
                    color = cs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            MiniScopeChip(
                icon = Icons.Outlined.Shield,
                label = if (permissionPreset == PermissionPreset.TURBO) "Turbo" else "Hỏi duyệt",
                accent = permissionPreset == PermissionPreset.TURBO,
                onClick = onTogglePermission
            )
        }

        if (showModelPicker) {
            ModelPickerSheet(
                catalog = modelCatalog,
                selectedModelId = selectedModel,
                selectedEffort = selectedEffort,
                isRefreshing = isRefreshingModels,
                onRefresh = onRefreshModels,
                onSelect = onSelectModelAndEffort,
                onDismiss = { showModelPicker = false }
            )
        }

        // Main Pill Input matching official Antigravity Mobile Android UI
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(26.dp))
                .background(cs.surfaceVariant)
                .border(1.dp, cs.outline, RoundedCornerShape(26.dp))
                .padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 36.dp, max = 120.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                if (text.isEmpty()) {
                    Text(
                        text = placeholder,
                        style = MaterialTheme.typography.bodyMedium,
                        color = cs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                BasicTextField(
                    value = text,
                    onValueChange = onTextChange,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = cs.onSurface),
                    cursorBrush = SolidColor(cs.primary),
                    modifier = Modifier.fillMaxWidth()
                )
            }

            IconButton(onClick = onVoiceInput, modifier = Modifier.size(38.dp)) {
                Icon(Icons.Outlined.Mic, contentDescription = "Đọc giọng nói", tint = cs.onSurfaceVariant)
            }

            if (isRunning) {
                IconButton(
                    onClick = onStop,
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(AgyColors.DangerRed)
                ) {
                    Icon(Icons.Outlined.Stop, contentDescription = "Dừng", tint = androidx.compose.ui.graphics.Color.White)
                }
            } else {
                IconButton(
                    onClick = onSend,
                    enabled = text.isNotBlank(),
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(if (text.isNotBlank()) cs.primary else cs.outline.copy(alpha = 0.5f))
                ) {
                    Icon(
                        Icons.AutoMirrored.Outlined.Send,
                        contentDescription = "Gửi",
                        tint = androidx.compose.ui.graphics.Color.White,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun MiniScopeChip(
    icon: androidx.compose.ui.graphics.vector.ImageVector?,
    label: String,
    accent: Boolean = false,
    onClick: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (accent) cs.primary.copy(alpha = 0.16f) else cs.surface)
            .border(1.dp, if (accent) cs.primary else cs.outline, RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (icon != null) {
            Icon(
                icon,
                contentDescription = null,
                tint = if (accent) cs.primary else cs.onSurfaceVariant,
                modifier = Modifier.size(14.dp)
            )
            Spacer(Modifier.width(5.dp))
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = if (accent) cs.primary else cs.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
