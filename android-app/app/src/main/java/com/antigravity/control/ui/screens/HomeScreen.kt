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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.CloudDone
import androidx.compose.material.icons.outlined.CloudSync
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.Computer
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material.icons.outlined.Difference
import androidx.compose.material.icons.outlined.FilterList
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material.icons.outlined.RocketLaunch
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.antigravity.control.data.model.AppSettings
import com.antigravity.control.data.model.ConversationThread
import com.antigravity.control.data.model.GroupByMode
import com.antigravity.control.data.model.LogoStyle
import com.antigravity.control.data.model.ModelCatalogSnapshot
import com.antigravity.control.data.model.PermissionPreset
import com.antigravity.control.data.model.QuotaAccount
import com.antigravity.control.data.model.ThreadStatus
import com.antigravity.control.data.model.UpdateState
import com.antigravity.control.data.model.UpdateStatus
import com.antigravity.control.ui.UiState
import com.antigravity.control.ui.components.AccountInitialAvatar
import com.antigravity.control.ui.components.AntigravityLogoMark
import com.antigravity.control.ui.components.ComposerBar
import com.antigravity.control.ui.components.FourDotPulseGlyph
import com.antigravity.control.ui.components.GoogleGMark
import com.antigravity.control.ui.theme.AgyColors

@Composable
fun HomeScreen(
    ui: UiState,
    settings: AppSettings,
    threads: List<ConversationThread>,
    composerText: String,
    onComposerTextChange: (String) -> Unit,
    modelCatalog: ModelCatalogSnapshot,
    selectedModel: String,
    selectedEffort: String,
    onRefreshModels: () -> Unit,
    onSelectModelAndEffort: (modelId: String, effort: String) -> Unit,
    permissionPreset: PermissionPreset,
    onSelectPermission: (PermissionPreset) -> Unit,
    mentionableFiles: List<String>,
    onPickAttachment: () -> Unit = {},
    onRemoveAttachment: (String) -> Unit = {},
    onOpenBrowser: () -> Unit = {},
    onOpenDevicesSheet: () -> Unit,
    onOpenViewOptions: () -> Unit,
    onSyncDrive: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenFiles: () -> Unit,
    onOpenProjectFiles: (String) -> Unit = { onOpenFiles() },
    onOpenReviewChanges: () -> Unit,
    onOpenTerminal: () -> Unit,
    onOpenGitHubCi: () -> Unit = {},
    onOpenQrScanner: () -> Unit,
    onSelectProject: (String?) -> Unit,
    onSearchChange: (String) -> Unit,
    onClearNeedsYou: () -> Unit,
    onOpenThread: (String) -> Unit,
    onVoiceInput: () -> Unit,
    onSendNewRun: () -> Unit,
    updateState: UpdateState = UpdateState(),
    onOpenUpdateDialog: () -> Unit = {},
    onOpenGoogleSignIn: () -> Unit = {},
    quotaAccounts: List<QuotaAccount> = emptyList(),
    onOpenQuota: () -> Unit = {}
) {
    val cs = MaterialTheme.colorScheme
    var showSearchBar by remember { mutableStateOf(false) }

    val logoStyle = runCatching { LogoStyle.valueOf(settings.logoStyle) }.getOrDefault(LogoStyle.FULL_COLOR)
    val selectedPc = settings.pairedComputers.find { it.id == ui.selectedDeviceId }
    val onlinePc = settings.pairedComputers.firstOrNull { it.isOnline }

    val devicePillTitle = when {
        ui.selectedDeviceId == "all" -> "Tất cả thiết bị"
        ui.selectedDeviceId == "cloud-drive" -> "Cloud · Drive"
        selectedPc != null -> selectedPc.name
        else -> "Tất cả thiết bị"
    }

    val filteredThreads = threads.filter { t ->
        val archiveOk = if (ui.showArchived) true else !t.archived
        val needsOk = if (ui.onlyNeedsYou) t.statusEnum() == ThreadStatus.NEEDS_YOU else true
        val deviceOk = when (ui.selectedDeviceId) {
            "all" -> true
            else -> t.deviceId == ui.selectedDeviceId
        }
        val queryOk = ui.searchQuery.isBlank() ||
            t.title.contains(ui.searchQuery, ignoreCase = true) ||
            (t.projectName?.contains(ui.searchQuery, ignoreCase = true) == true)
        archiveOk && needsOk && deviceOk && queryOk
    }

    val needsYouCount = threads.count { !it.archived && it.statusEnum() == ThreadStatus.NEEDS_YOU }
    val totalDirtyFiles = ui.projects.sumOf { it.dirtyCount }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(cs.background)
    ) {
        // Top App Bar faithfully matching official Android Antigravity Mobile
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            AntigravityLogoMark(style = logoStyle, size = 28.dp)
            Spacer(Modifier.width(10.dp))

            // Devices Picker Pill
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(20.dp))
                    .background(cs.surfaceVariant)
                    .border(1.dp, cs.outline, RoundedCornerShape(20.dp))
                    .clickable(onClick = onOpenDevicesSheet)
                    .padding(horizontal = 11.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box {
                    Icon(
                        imageVector = when {
                            ui.selectedDeviceId == "cloud-drive" -> Icons.Outlined.Cloud
                            selectedPc != null -> Icons.Outlined.Computer
                            else -> Icons.Outlined.Devices
                        },
                        contentDescription = null,
                        tint = cs.onSurface,
                        modifier = Modifier.size(16.dp)
                    )
                    if ((ui.selectedDeviceId == "cloud-drive" && settings.isDriveSignedIn()) || selectedPc?.isOnline == true) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(AgyColors.ConnectedGreen)
                                .align(Alignment.TopEnd)
                        )
                    }
                }
                Spacer(Modifier.width(6.dp))
                Text(
                    text = devicePillTitle,
                    style = MaterialTheme.typography.labelMedium,
                    color = cs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.width(2.dp))
                Icon(
                    Icons.Outlined.KeyboardArrowDown,
                    contentDescription = null,
                    tint = cs.onSurfaceVariant,
                    modifier = Modifier.size(16.dp)
                )
            }

            Spacer(Modifier.weight(1f))

            // Right Action Pill Group (Filter with Badge + Sync + Settings)
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(20.dp))
                    .background(cs.surfaceVariant)
                    .border(1.dp, cs.outline, RoundedCornerShape(20.dp)),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box {
                    IconButton(onClick = onOpenViewOptions, modifier = Modifier.size(38.dp)) {
                        Icon(Icons.Outlined.FilterList, contentDescription = "Tùy chọn hiển thị", modifier = Modifier.size(19.dp))
                    }
                    if (needsYouCount > 0) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(top = 4.dp, end = 4.dp)
                                .size(15.dp)
                                .clip(CircleShape)
                                .background(AgyColors.DangerRed),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = needsYouCount.coerceAtMost(9).toString(),
                                color = Color.White,
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }

                IconButton(onClick = onSyncDrive, modifier = Modifier.size(38.dp)) {
                    if (ui.isSyncingDrive) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(
                            if (settings.isDriveSignedIn()) Icons.Outlined.CloudDone else Icons.Outlined.CloudSync,
                            contentDescription = "Đồng bộ Google Drive",
                            tint = if (settings.isDriveSignedIn()) AgyColors.ConnectedGreen else cs.onSurfaceVariant,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                }

                IconButton(onClick = { showSearchBar = !showSearchBar }, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Outlined.Search, contentDescription = "Tìm kiếm", modifier = Modifier.size(18.dp))
                }

                IconButton(onClick = onOpenSettings, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Outlined.Settings, contentDescription = "Cài đặt", modifier = Modifier.size(19.dp))
                }

                Box(
                    modifier = Modifier
                        .padding(end = 5.dp)
                        .size(30.dp)
                        .clip(CircleShape)
                        .background(cs.background)
                        .clickable(onClick = onOpenGoogleSignIn),
                    contentAlignment = Alignment.Center
                ) {
                    if (settings.hasGoogleAccount()) {
                        AccountInitialAvatar(
                            label = settings.driveAccountName.ifBlank { settings.driveAccountEmail },
                            size = 28.dp
                        )
                    } else {
                        GoogleGMark(size = 18.dp)
                    }
                }
            }
        }

        // Quick Workspace Strip (Cloud Files, Review Changes, QR Pair, Optional PC Build)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 14.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (ui.onlyNeedsYou) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(18.dp))
                        .background(cs.primary)
                        .clickable(onClick = onClearNeedsYou)
                        .padding(horizontal = 12.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Cần bạn duyệt $needsYouCount", color = Color.White, style = MaterialTheme.typography.labelMedium)
                    Spacer(Modifier.width(6.dp))
                    Icon(Icons.Outlined.Close, contentDescription = null, tint = Color.White, modifier = Modifier.size(14.dp))
                }
            }

            val primaryQuota = quotaAccounts.firstOrNull()
            val quotaLabel = if (primaryQuota != null) {
                val p5 = primaryQuota.gemini5h?.percentLeft
                val pw = primaryQuota.geminiWeekly?.percentLeft
                when {
                    p5 != null && pw != null -> "Quota ${p5}%·W${pw}%"
                    p5 != null -> "Quota 5h ${p5}%"
                    pw != null -> "Quota W ${pw}%"
                    else -> "Quota (${quotaAccounts.size})"
                }
            } else "Quota"

            QuickActionPill(
                icon = Icons.Outlined.Bolt,
                label = quotaLabel,
                highlight = primaryQuota != null,
                onClick = onOpenQuota
            )
            QuickActionPill(
                icon = Icons.Outlined.Code,
                label = "Tệp dự án (${ui.projects.size})",
                onClick = onOpenFiles
            )
            QuickActionPill(
                icon = Icons.Outlined.Difference,
                label = if (totalDirtyFiles > 0) "Review ($totalDirtyFiles)" else "Review Changes",
                highlight = totalDirtyFiles > 0,
                onClick = onOpenReviewChanges
            )
            QuickActionPill(
                icon = Icons.Outlined.RocketLaunch,
                label = "CI/CD GitHub",
                onClick = onOpenGitHubCi
            )
            QuickActionPill(
                icon = Icons.Outlined.Terminal,
                label = if (onlinePc != null) "Build · ${onlinePc.name}" else "Lệnh PC / 4G",
                highlight = onlinePc != null,
                onClick = onOpenTerminal
            )
            QuickActionPill(
                icon = Icons.Outlined.QrCodeScanner,
                label = "Quét QR",
                onClick = onOpenQrScanner
            )
        }

        // Quick Sign-In with Google (OAuth 2.0 / OIDC) banner if not yet authenticated
        if (!settings.isDriveSignedIn()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 5.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(cs.surface)
                    .border(1.dp, cs.outline, RoundedCornerShape(14.dp))
                    .clickable(onClick = onOpenGoogleSignIn)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .background(Color.White),
                    contentAlignment = Alignment.Center
                ) {
                    if (ui.isSigningInGoogle) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    } else {
                        GoogleGMark(size = 18.dp)
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (ui.isSigningInGoogle) "Đang xác thực Google OAuth 2.0 / OIDC…" else "Đăng nhập bằng Google (OAuth 2.0 / OIDC)",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = cs.onSurface
                    )
                    Text(
                        text = "Tự động đăng nhập ứng dụng & đồng bộ Google Drive 2 chiều",
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant
                    )
                }
                Text("Đăng nhập", style = MaterialTheme.typography.labelMedium, color = cs.primary, fontWeight = FontWeight.Bold)
            }
        }

        // Direct In-App Update Banner when a newer GitHub Release is found
        val showUpdateBanner = updateState.latestRelease != null && (
            updateState.status == UpdateStatus.UPDATE_AVAILABLE ||
                updateState.status == UpdateStatus.DOWNLOADING ||
                updateState.status == UpdateStatus.READY_TO_INSTALL ||
                updateState.status == UpdateStatus.NEEDS_INSTALL_PERMISSION
            )
        if (showUpdateBanner) {
            val rel = updateState.latestRelease!!
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 6.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(cs.primary.copy(alpha = 0.16f))
                    .border(1.dp, cs.primary.copy(alpha = 0.6f), RoundedCornerShape(14.dp))
                    .clickable(onClick = onOpenUpdateDialog)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(Icons.Outlined.SystemUpdate, contentDescription = null, tint = cs.primary, modifier = Modifier.size(18.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (updateState.status == UpdateStatus.DOWNLOADING) {
                            "Đang tải cập nhật ${rel.tagName} (${(updateState.downloadProgress * 100).toInt()}%)"
                        } else {
                            "Có bản cập nhật mới ${rel.tagName}"
                        },
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = cs.primary
                    )
                    Text(
                        text = "Chạm để xem chi tiết & cập nhật trực tiếp",
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant
                    )
                }
                Text("Cập nhật", style = MaterialTheme.typography.labelMedium, color = cs.primary, fontWeight = FontWeight.Bold)
            }
        }

        // Live Google Drive Sync Progress Banner
        if (ui.isSyncingDrive && !ui.syncStatusBanner.isNullOrBlank()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 5.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(cs.primary.copy(alpha = 0.14f))
                    .border(1.dp, cs.primary.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = cs.primary)
                Text(
                    text = ui.syncStatusBanner,
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        // Optional Search Input
        if (showSearchBar) {
            OutlinedTextField(
                value = ui.searchQuery,
                onValueChange = onSearchChange,
                placeholder = { Text("Tìm cuộc trò chuyện hoặc dự án…") },
                leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                trailingIcon = {
                    IconButton(onClick = { onSearchChange(""); showSearchBar = false }) {
                        Icon(Icons.Outlined.Close, contentDescription = "Đóng")
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    unfocusedBorderColor = cs.outline,
                    focusedBorderColor = cs.primary,
                    unfocusedContainerColor = cs.surface,
                    focusedContainerColor = cs.surface
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 6.dp)
            )
        }

        // Mission Control Dashboard List
        var expandAllProjects by remember { mutableStateOf(false) }
        val displayedProjects = ui.projects.filter { p ->
            ui.searchQuery.isBlank() || p.name.contains(ui.searchQuery, ignoreCase = true)
        }

        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            // Active Synced Projects Strip — lets users immediately see & launch any PC/Drive project!
            if (displayedProjects.isNotEmpty()) {
                item(key = "hdr_workspaces") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp, bottom = 6.dp, start = 4.dp, end = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Dự án của bạn (${displayedProjects.size})",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = cs.onSurfaceVariant,
                            modifier = Modifier.weight(1f)
                        )
                        if (displayedProjects.size > 3) {
                            Text(
                                text = if (expandAllProjects) "Thu gọn" else "Xem tất cả",
                                style = MaterialTheme.typography.labelMedium,
                                color = cs.primary,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable { expandAllProjects = !expandAllProjects }
                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                }

                if (!expandAllProjects) {
                    item(key = "workspaces_carousel") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .padding(bottom = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            displayedProjects.forEach { proj ->
                                val isPicked = ui.selectedProjectName == proj.name
                                ProjectWorkspaceCard(
                                    project = proj,
                                    selected = isPicked,
                                    compact = true,
                                    onSelect = { onSelectProject(proj.name) },
                                    onOpenFiles = {
                                        onSelectProject(proj.name)
                                        onOpenProjectFiles(proj.name)
                                    }
                                )
                            }
                        }
                    }
                } else {
                    items(displayedProjects, key = { "proj_card_${it.name}" }) { proj ->
                        val isPicked = ui.selectedProjectName == proj.name
                        Box(modifier = Modifier.padding(bottom = 6.dp)) {
                            ProjectWorkspaceCard(
                                project = proj,
                                selected = isPicked,
                                compact = false,
                                onSelect = { onSelectProject(proj.name) },
                                onOpenFiles = {
                                    onSelectProject(proj.name)
                                    onOpenProjectFiles(proj.name)
                                }
                            )
                        }
                    }
                }
            }

            if (filteredThreads.isEmpty()) {
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 48.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        AntigravityLogoMark(style = logoStyle, size = 44.dp)
                        Text("Chưa có tác vụ nào phù hợp", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Nhập yêu cầu ở thanh bên dưới để bắt đầu làm việc Cloud-First trên Google Drive ngay cả khi tắt PC.",
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                            modifier = Modifier.padding(horizontal = 24.dp)
                        )
                    }
                }
            } else if (ui.groupBy == GroupByMode.STATUS) {
                val pinned = filteredThreads.filter { it.pinned }
                val needsYou = filteredThreads.filter { !it.pinned && it.statusEnum() == ThreadStatus.NEEDS_YOU }
                val running = filteredThreads.filter { !it.pinned && it.statusEnum() == ThreadStatus.RUNNING }
                val unread = filteredThreads.filter { !it.pinned && it.statusEnum() == ThreadStatus.UNREAD }
                val idle = filteredThreads.filter { !it.pinned && it.statusEnum() == ThreadStatus.IDLE }

                val sections = listOf(
                    "Đã ghim" to pinned,
                    "Cần bạn duyệt" to needsYou,
                    "Đang chạy" to running,
                    "Chưa đọc" to unread,
                    "Gần đây" to idle
                ).filter { it.second.isNotEmpty() }

                sections.forEach { (header, list) ->
                    item(key = "hdr_$header") {
                        Text(
                            text = header,
                            style = MaterialTheme.typography.labelMedium,
                            color = cs.onSurfaceVariant,
                            modifier = Modifier.padding(top = 12.dp, bottom = 6.dp, start = 4.dp)
                        )
                    }
                    items(list, key = { it.id }) { thread ->
                        ThreadDashboardRow(
                            thread = thread,
                            isSelected = thread.id == ui.activeThreadId,
                            onClick = { onOpenThread(thread.id) }
                        )
                    }
                }
            } else {
                val byProject = filteredThreads.groupBy { it.projectName ?: "Không có dự án" }
                byProject.forEach { (project, list) ->
                    item(key = "proj_$project") {
                        Row(
                            modifier = Modifier.padding(top = 12.dp, bottom = 6.dp, start = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(Icons.Outlined.Folder, contentDescription = null, tint = cs.onSurfaceVariant, modifier = Modifier.size(15.dp))
                            Text(project, style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
                        }
                    }
                    items(list, key = { it.id }) { thread ->
                        ThreadDashboardRow(
                            thread = thread,
                            isSelected = thread.id == ui.activeThreadId,
                            onClick = { onOpenThread(thread.id) }
                        )
                    }
                }
            }
        }

        // Full-width Official Antigravity Desktop Composer Box
        ComposerBar(
            text = composerText,
            onTextChange = onComposerTextChange,
            placeholder = "Hỏi bất cứ điều gì, @tệp, /lệnh…",
            isRunning = false,
            projects = ui.projects,
            selectedProject = ui.selectedProjectName,
            onSelectProject = onSelectProject,
            modelCatalog = modelCatalog,
            selectedModel = selectedModel,
            selectedEffort = selectedEffort,
            isRefreshingModels = ui.isRefreshingModels,
            onRefreshModels = onRefreshModels,
            onSelectModelAndEffort = onSelectModelAndEffort,
            permissionPreset = permissionPreset,
            onSelectPermission = onSelectPermission,
            mentionableFiles = mentionableFiles,
            attachments = ui.pendingAttachments,
            onPickAttachment = onPickAttachment,
            onRemoveAttachment = onRemoveAttachment,
            onOpenBrowser = onOpenBrowser,
            onOpenDrive = onSyncDrive,
            onViewUsage = onOpenQuota,
            quotaAccounts = quotaAccounts,
            onVoiceInput = onVoiceInput,
            onSend = onSendNewRun,
            onStop = {}
        )
    }
}

@Composable
private fun ProjectWorkspaceCard(
    project: com.antigravity.control.data.model.ProjectInfo,
    selected: Boolean,
    compact: Boolean,
    onSelect: () -> Unit,
    onOpenFiles: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    Column(
        modifier = Modifier
            .then(if (compact) Modifier.width(200.dp) else Modifier.fillMaxWidth())
            .clip(RoundedCornerShape(15.dp))
            .background(if (selected) cs.primary.copy(alpha = 0.14f) else cs.surface)
            .border(
                width = if (selected) 1.5.dp else 1.dp,
                color = if (selected) cs.primary else cs.outline,
                shape = RoundedCornerShape(15.dp)
            )
            .clickable(onClick = onSelect)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(
                Icons.Outlined.Folder,
                contentDescription = null,
                tint = if (selected) cs.primary else AgyColors.ConnectedGreen,
                modifier = Modifier.size(18.dp)
            )
            Text(
                text = project.name,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = cs.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = when {
                    project.conflictCount > 0 -> "⚠️ ${project.conflictCount} xung đột"
                    project.dirtyCount > 0 -> "${project.fileCount} tệp · +${project.dirtyCount} sửa"
                    project.fileCount > 0 && project.cachedFileCount == 0 -> "${project.fileCount} tệp · ☁ Drive"
                    project.fileCount > 0 -> "${project.fileCount} tệp · ${project.gitBranch ?: "☁ Drive"}"
                    project.remoteFileCount > 0 -> "${project.remoteFileCount} tệp · ☁ Drive"
                    else -> "☁ Google Drive"
                },
                style = MaterialTheme.typography.bodySmall,
                color = when {
                    project.conflictCount > 0 -> AgyColors.NeedsYouOrange
                    project.dirtyCount > 0 -> cs.primary
                    else -> cs.onSurfaceVariant
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = "Mở tệp",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = cs.primary,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(cs.primary.copy(alpha = 0.14f))
                    .clickable(onClick = onOpenFiles)
                    .padding(horizontal = 8.dp, vertical = 3.dp)
            )
        }
    }
}

@Composable
private fun QuickActionPill(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    highlight: Boolean = false,
    onClick: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(18.dp))
            .background(if (highlight) cs.primary.copy(alpha = 0.16f) else cs.surface)
            .border(1.dp, if (highlight) cs.primary.copy(alpha = 0.7f) else cs.outline, RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Icon(icon, contentDescription = null, tint = if (highlight) cs.primary else cs.onSurfaceVariant, modifier = Modifier.size(15.dp))
        Text(label, style = MaterialTheme.typography.labelMedium, color = if (highlight) cs.primary else cs.onSurface)
    }
}

@Composable
private fun ThreadDashboardRow(
    thread: ConversationThread,
    isSelected: Boolean,
    onClick: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val status = thread.statusEnum()

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(if (isSelected) cs.surfaceVariant else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (thread.pinned) {
                    Icon(Icons.Outlined.PushPin, contentDescription = null, tint = cs.onSurfaceVariant, modifier = Modifier.size(13.dp))
                }
                if (thread.isLiveNative) {
                    val isLiveNow = status == ThreadStatus.RUNNING
                    Text(
                        text = if (isLiveNow) "LIVE" else "PC",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (isLiveNow) AgyColors.ConnectedGreen else cs.primary,
                        modifier = Modifier
                            .clip(RoundedCornerShape(5.dp))
                            .background(
                                if (isLiveNow) AgyColors.ConnectedGreen.copy(alpha = 0.16f)
                                else cs.primary.copy(alpha = 0.14f)
                            )
                            .padding(horizontal = 5.dp, vertical = 1.dp)
                    )
                }
                Text(
                    text = thread.title,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = if (status == ThreadStatus.UNREAD || status == ThreadStatus.NEEDS_YOU || status == ThreadStatus.RUNNING) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.height(3.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                Icon(
                    imageVector = if (thread.deviceId == "cloud-drive") Icons.Outlined.Cloud else Icons.Outlined.Computer,
                    contentDescription = null,
                    tint = if (thread.isLiveNative && status == ThreadStatus.RUNNING) AgyColors.ConnectedGreen else cs.onSurfaceVariant,
                    modifier = Modifier.size(13.dp)
                )
                val subtitle = buildString {
                    if (status == ThreadStatus.RUNNING && !thread.liveFocus.isNullOrBlank()) {
                        append(thread.liveFocus)
                    } else {
                        append(thread.deviceLabel)
                        if (!thread.projectName.isNullOrBlank()) append(" · ${thread.projectName}")
                    }
                }
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (status == ThreadStatus.RUNNING && !thread.liveFocus.isNullOrBlank()) cs.onSurface.copy(alpha = 0.85f) else cs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        Spacer(Modifier.width(10.dp))

        when (status) {
            ThreadStatus.NEEDS_YOU -> Box(
                modifier = Modifier
                    .size(9.dp)
                    .clip(CircleShape)
                    .background(AgyColors.NeedsYouOrange)
            )
            ThreadStatus.RUNNING -> FourDotPulseGlyph(
                color = cs.onSurface,
                size = 16.dp
            )
            ThreadStatus.UNREAD -> Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(cs.primary)
            )
            ThreadStatus.IDLE -> Text(
                text = formatRelativeTime(thread.updatedAtMs),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant
            )
        }
    }
}

private fun formatRelativeTime(tsMs: Long): String {
    val diffSec = ((System.currentTimeMillis() - tsMs) / 1000L).coerceAtLeast(0)
    return when {
        diffSec < 60 -> "vừa xong"
        diffSec < 3600 -> "${diffSec / 60}p"
        diffSec < 86400 -> "${diffSec / 3600}g"
        else -> "${diffSec / 86400}ng"
    }
}
