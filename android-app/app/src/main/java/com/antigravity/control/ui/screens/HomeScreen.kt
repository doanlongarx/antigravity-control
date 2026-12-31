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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.CloudDone
import androidx.compose.material.icons.outlined.CloudSync
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.Computer
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material.icons.outlined.Difference
import androidx.compose.material.icons.outlined.FilterList
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.RocketLaunch
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDrawerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import com.antigravity.control.data.model.AppSettings
import com.antigravity.control.data.model.ComposerStatusState
import com.antigravity.control.data.model.ConversationThread
import com.antigravity.control.data.model.GroupByMode
import com.antigravity.control.data.model.LogoStyle
import com.antigravity.control.data.model.ModelCatalogSnapshot
import com.antigravity.control.data.model.PermissionPreset
import com.antigravity.control.data.model.QuotaAccount
import com.antigravity.control.data.model.RemoteDraftAttachment
import com.antigravity.control.data.model.ThreadStatus
import com.antigravity.control.data.model.UpdateState
import com.antigravity.control.data.model.UpdateStatus
import com.antigravity.control.ui.UiState
import com.antigravity.control.ui.components.AccountInitialAvatar
import com.antigravity.control.ui.components.AntigravityLogoMark
import com.antigravity.control.ui.components.ComposerBar
import com.antigravity.control.ui.components.FourDotPulseGlyph
import com.antigravity.control.ui.components.GoogleGMark
import com.antigravity.control.ui.components.ShimmerFocusText
import com.antigravity.control.ui.components.formatLiveElapsed
import com.antigravity.control.ui.theme.AgyColors

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    ui: UiState,
    settings: AppSettings,
    threads: List<ConversationThread>,
    composerValue: TextFieldValue,
    onComposerValueChange: (TextFieldValue) -> Unit,
    modelCatalog: ModelCatalogSnapshot,
    selectedModel: String,
    selectedEffort: String,
    onRefreshModels: () -> Unit,
    onSelectModelAndEffort: (modelId: String, effort: String) -> Unit,
    permissionPreset: PermissionPreset,
    onSelectPermission: (PermissionPreset) -> Unit,
    mentionableFiles: List<String>,
    onSearchDriveFiles: (String) -> Unit = {},
    onPickAttachment: () -> Unit = {},
    onRemoveAttachment: (String) -> Unit = {},
    onRemoveRemoteAttachment: (id: String, index: Int) -> Unit = { _, _ -> },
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
    onNewConversation: () -> Unit = {},
    onVoiceInput: () -> Unit,
    onSendNewRun: () -> Unit,
    updateState: UpdateState = UpdateState(),
    onOpenUpdateDialog: () -> Unit = {},
    onOpenGoogleSignIn: () -> Unit = {},
    quotaAccounts: List<QuotaAccount> = emptyList(),
    onOpenQuota: () -> Unit = {},
    composerStatus: ComposerStatusState = ComposerStatusState(),
    onRetryFailedSend: () -> Unit = {},
    showComposer: Boolean = true
) {
    val cs = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    var showSearchBar by remember { mutableStateOf(false) }
    var showProjectPickerSheet by remember { mutableStateOf(false) }
    var focusProjectFilter by remember { mutableStateOf(false) }

    val logoStyle = runCatching { LogoStyle.valueOf(settings.logoStyle) }.getOrDefault(LogoStyle.FULL_COLOR)
    val selectedPc = settings.pairedComputers.find { it.id == ui.selectedDeviceId }
    val onlinePc = settings.pairedComputers.firstOrNull { it.isOnline }
    val activeLanPc = when {
        ui.selectedDeviceId == "cloud-drive" -> null
        selectedPc != null && selectedPc.isOnline -> selectedPc
        ui.selectedDeviceId == "all" && onlinePc != null -> onlinePc
        else -> null
    }

    val devicePillTitle = when {
        activeLanPc != null -> activeLanPc.transportLabel()
        ui.selectedDeviceId == "cloud-drive" -> "Cloud · Backup"
        selectedPc != null -> selectedPc.name
        else -> "Cloud · Backup"
    }

    val activeProjectObj = remember(ui.projects, ui.selectedProjectName) {
        ui.projects.find { it.name == ui.selectedProjectName }
    }

    val filteredThreads = remember(
        threads,
        ui.showArchived,
        ui.onlyNeedsYou,
        ui.selectedDeviceId,
        focusProjectFilter,
        ui.selectedProjectName,
        ui.searchQuery
    ) {
        threads.filter { t ->
            val archiveOk = if (ui.showArchived) true else !t.archived
            val needsOk = if (ui.onlyNeedsYou) t.statusEnum() == ThreadStatus.NEEDS_YOU else true
            val deviceOk = when (ui.selectedDeviceId) {
                "all" -> true
                "cloud-drive" -> t.deviceId == "cloud-drive"
                else -> t.deviceId == ui.selectedDeviceId || t.isLiveNative
            }
            val projectOk = !focusProjectFilter || ui.selectedProjectName.isNullOrBlank() ||
                t.projectName.equals(ui.selectedProjectName, ignoreCase = true)
            val queryOk = ui.searchQuery.isBlank() ||
                t.title.contains(ui.searchQuery, ignoreCase = true) ||
                (t.projectName?.contains(ui.searchQuery, ignoreCase = true) == true)
            archiveOk && needsOk && deviceOk && projectOk && queryOk
        }
    }

    val needsYouCount = remember(threads) { threads.count { !it.archived && it.statusEnum() == ThreadStatus.NEEDS_YOU } }
    val totalDirtyFiles = remember(ui.projects) { ui.projects.sumOf { it.dirtyCount } }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            OfficialAntigravitySidebarDrawer(
                logoStyle = logoStyle,
                threads = threads.filterNot { it.archived },
                activeThreadId = ui.activeThreadId,
                projects = ui.projects,
                selectedProjectName = if (focusProjectFilter) ui.selectedProjectName else null,
                onNewConversation = {
                    scope.launch { drawerState.close() }
                    onNewConversation()
                },
                onPickProject = { proj ->
                    if (proj == null) {
                        focusProjectFilter = false
                    } else {
                        onSelectProject(proj)
                        focusProjectFilter = true
                    }
                    scope.launch { drawerState.close() }
                },
                onOpenThread = { tid ->
                    scope.launch { drawerState.close() }
                    onOpenThread(tid)
                },
                onOpenQuota = {
                    scope.launch { drawerState.close() }
                    onOpenQuota()
                },
                onOpenSettings = {
                    scope.launch { drawerState.close() }
                    onOpenSettings()
                }
            )
        }
    ) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(cs.background)
    ) {
        // Top App Bar: Balanced single-row layout (Sidebar + Flexible Device Pill + Compact Action Pill + Profile Avatar)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            // Left: Sidebar drawer trigger (Antigravity logo + menu)
            Row(
                modifier = Modifier
                    .height(34.dp)
                    .clip(RoundedCornerShape(17.dp))
                    .clickable { scope.launch { drawerState.open() } }
                    .padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                AntigravityLogoMark(style = logoStyle, size = 22.dp)
                Icon(
                    Icons.Outlined.Menu,
                    contentDescription = "Thanh bên Antigravity",
                    tint = cs.onSurfaceVariant,
                    modifier = Modifier.size(17.dp)
                )
            }

            // Center-Left: Flexible Smart LAN / Cloud Device Picker Pill (yields width so right actions never clip)
            Box(
                modifier = Modifier.weight(1f),
                contentAlignment = Alignment.CenterStart
            ) {
                Row(
                    modifier = Modifier
                        .height(34.dp)
                        .clip(RoundedCornerShape(17.dp))
                        .background(if (activeLanPc != null) AgyColors.ConnectedGreen.copy(alpha = 0.14f) else cs.surfaceVariant)
                        .border(
                            1.dp,
                            if (activeLanPc != null) AgyColors.ConnectedGreen.copy(alpha = 0.55f) else cs.outline,
                            RoundedCornerShape(17.dp)
                        )
                        .clickable(onClick = onOpenDevicesSheet)
                        .padding(horizontal = 9.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box {
                        Icon(
                            imageVector = when {
                                activeLanPc != null -> Icons.Outlined.Computer
                                ui.selectedDeviceId == "cloud-drive" -> Icons.Outlined.Cloud
                                selectedPc != null -> Icons.Outlined.Computer
                                else -> Icons.Outlined.Cloud
                            },
                            contentDescription = null,
                            tint = if (activeLanPc != null) AgyColors.ConnectedGreen else cs.onSurface,
                            modifier = Modifier.size(14.dp)
                        )
                        if (activeLanPc != null || (ui.selectedDeviceId == "cloud-drive" && settings.isDriveSignedIn())) {
                            Box(
                                modifier = Modifier
                                    .size(5.5.dp)
                                    .clip(CircleShape)
                                    .background(AgyColors.ConnectedGreen)
                                    .align(Alignment.TopEnd)
                            )
                        }
                    }
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = devicePillTitle,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (activeLanPc != null) FontWeight.SemiBold else FontWeight.Medium,
                        color = if (activeLanPc != null) AgyColors.ConnectedGreen else cs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    Spacer(Modifier.width(2.dp))
                    Icon(
                        Icons.Outlined.KeyboardArrowDown,
                        contentDescription = null,
                        tint = if (activeLanPc != null) AgyColors.ConnectedGreen else cs.onSurfaceVariant,
                        modifier = Modifier.size(14.dp)
                    )
                }
            }

            // Right: Compact, evenly spaced Action Pill (Filter + Sync + Search + Settings)
            Row(
                modifier = Modifier
                    .height(34.dp)
                    .clip(RoundedCornerShape(17.dp))
                    .background(cs.surfaceVariant)
                    .border(1.dp, cs.outline, RoundedCornerShape(17.dp))
                    .padding(horizontal = 3.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onOpenViewOptions),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Outlined.FilterList,
                        contentDescription = "Tùy chọn hiển thị",
                        tint = cs.onSurface,
                        modifier = Modifier.size(17.5.dp)
                    )
                    if (needsYouCount > 0) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(top = 2.dp, end = 2.dp)
                                .size(13.dp)
                                .clip(CircleShape)
                                .background(AgyColors.DangerRed),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = needsYouCount.coerceAtMost(9).toString(),
                                color = Color.White,
                                fontSize = 8.5.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }

                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onSyncDrive),
                    contentAlignment = Alignment.Center
                ) {
                    if (ui.isSyncingDrive) {
                        CircularProgressIndicator(modifier = Modifier.size(15.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(
                            if (settings.isDriveSignedIn()) Icons.Outlined.CloudDone else Icons.Outlined.CloudSync,
                            contentDescription = "Đồng bộ Google Drive",
                            tint = if (settings.isDriveSignedIn()) AgyColors.ConnectedGreen else cs.onSurfaceVariant,
                            modifier = Modifier.size(17.5.dp)
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .clip(CircleShape)
                        .background(if (showSearchBar) cs.primary.copy(alpha = 0.16f) else Color.Transparent)
                        .clickable { showSearchBar = !showSearchBar },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Outlined.Search,
                        contentDescription = "Tìm kiếm",
                        tint = if (showSearchBar) cs.primary else cs.onSurface,
                        modifier = Modifier.size(17.5.dp)
                    )
                }

                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onOpenSettings),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Outlined.Settings,
                        contentDescription = "Cài đặt",
                        tint = cs.onSurface,
                        modifier = Modifier.size(17.5.dp)
                    )
                }
            }

            // Far-Right: Standalone Google Account Avatar button (balanced height with pills)
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(cs.surfaceVariant)
                    .border(1.dp, cs.outline, CircleShape)
                    .clickable(onClick = onOpenGoogleSignIn),
                contentAlignment = Alignment.Center
            ) {
                if (settings.hasGoogleAccount()) {
                    AccountInitialAvatar(
                        label = settings.driveAccountName.ifBlank { settings.driveAccountEmail },
                        size = 28.dp
                    )
                } else {
                    GoogleGMark(size = 17.dp)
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

        // Mobile-Ergonomic Project Selector Bar (1-tap Bottom Sheet to pick active workspace & view synced live progress)
        if (ui.projects.isNotEmpty()) {
            val runningCountInProj = if (focusProjectFilter && activeProjectObj != null) {
                threads.count { !it.archived && it.statusEnum() == ThreadStatus.RUNNING && it.projectName.equals(activeProjectObj.name, true) }
            } else {
                threads.count { !it.archived && it.statusEnum() == ThreadStatus.RUNNING }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 5.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(cs.surface)
                    .border(
                        width = if (focusProjectFilter) 1.3.dp else 1.dp,
                        color = if (focusProjectFilter) cs.primary.copy(alpha = 0.7f) else cs.outline,
                        shape = RoundedCornerShape(14.dp)
                    )
                    .clickable { showProjectPickerSheet = true }
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(9.dp)
            ) {
                Icon(
                    imageVector = if (focusProjectFilter) Icons.Outlined.FolderOpen else Icons.Outlined.Folder,
                    contentDescription = null,
                    tint = if (focusProjectFilter) cs.primary else AgyColors.ConnectedGreen,
                    modifier = Modifier.size(19.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = if (focusProjectFilter && activeProjectObj != null) activeProjectObj.name else "Chọn dự án để làm (${ui.projects.size})",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = cs.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        if (runningCountInProj > 0) {
                            FourDotPulseGlyph(color = AgyColors.ConnectedGreen, size = 13.dp)
                        }
                    }
                    Text(
                        text = if (focusProjectFilter && activeProjectObj != null) {
                            buildString {
                                append("${activeProjectObj.fileCount} tệp")
                                if (!activeProjectObj.gitBranch.isNullOrBlank()) append(" · ${activeProjectObj.gitBranch}")
                                if (activeProjectObj.dirtyCount > 0) append(" · +${activeProjectObj.dirtyCount} sửa")
                                append(
                                    when {
                                        activeLanPc?.isInternetTunnelActive == true -> " · 🌐 Internet Live"
                                        activeLanPc != null -> " · LAN Live"
                                        else -> " · ☁ Drive"
                                    }
                                )
                            }
                        } else {
                            "Đang hiện tất cả dự án · Chạm để lọc & xem tiến trình"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                if (focusProjectFilter && activeProjectObj != null) {
                    Text(
                        text = "Tệp",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = cs.primary,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(cs.primary.copy(alpha = 0.14f))
                            .clickable { onOpenProjectFiles(activeProjectObj.name) }
                            .padding(horizontal = 9.dp, vertical = 5.dp)
                    )
                }

                Icon(
                    Icons.Outlined.KeyboardArrowDown,
                    contentDescription = "Đổi dự án",
                    tint = cs.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
            }
        }

        // Official Antigravity Zin Synced Board (+ New Conversation, Pinned, Conversations)
        val activeProjectLiveSession = if (focusProjectFilter && activeProjectObj != null) {
            threads.firstOrNull {
                !it.archived &&
                    it.projectName.equals(activeProjectObj.name, ignoreCase = true) &&
                    (it.statusEnum() == ThreadStatus.RUNNING || (it.isLiveNative && it.steps.isNotEmpty()))
            }
        } else null

        val sortedBoardThreads = remember(filteredThreads, ui.selectedDeviceId) {
            val liveNativeMatches = filteredThreads.filter { it.isLiveNative }
            val showOfficialZinBoard = ui.selectedDeviceId != "cloud-drive" && liveNativeMatches.isNotEmpty()
            val displayThreads = if (showOfficialZinBoard) {
                liveNativeMatches
            } else {
                filteredThreads.filterNot {
                    it.projectName == "Demo-Cloud-Workspace" &&
                        it.title == "Khởi động Cloud-First Workspace" &&
                        filteredThreads.size > 1
                }
            }
            displayThreads.sortedWith(
                compareBy<ConversationThread>({ !it.pinned }, { it.sidebarOrder }, { -it.updatedAtMs })
            )
        }
        val pinnedBoard = remember(sortedBoardThreads) { sortedBoardThreads.filter { it.pinned } }
        val conversationsBoard = remember(sortedBoardThreads) { sortedBoardThreads.filterNot { it.pinned } }

        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            // Synced Live Project Progress Card (mirrors PC Antigravity Steps + Ran... + Live Focus for the chosen project!)
            if (activeProjectLiveSession != null) {
                item(key = "active_proj_live_progress") {
                    ProjectLiveProgressCard(
                        session = activeProjectLiveSession,
                        onOpenSession = { onOpenThread(activeProjectLiveSession.id) }
                    )
                }
            }

            // "+ New Conversation" pill button (1:1 Official Antigravity Zin)
            item(key = "zin_new_conversation_btn") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 2.dp, bottom = 10.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(cs.surface)
                        .border(1.dp, cs.outline.copy(alpha = 0.85f), RoundedCornerShape(10.dp))
                        .clickable(onClick = onNewConversation)
                        .padding(horizontal = 14.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Add,
                        contentDescription = null,
                        tint = cs.onSurface.copy(alpha = 0.86f),
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = "New Conversation",
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.Normal,
                        color = cs.onSurface
                    )
                }
            }

            if (sortedBoardThreads.isEmpty()) {
                item(key = "empty_board") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 44.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        AntigravityLogoMark(style = logoStyle, size = 44.dp)
                        Text("Chưa có cuộc trò chuyện nào", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Đang chờ đồng bộ danh sách Pinned & Conversations từ Antigravity zin trên PC hoặc nhập lệnh mới bên dưới.",
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                            modifier = Modifier.padding(horizontal = 24.dp)
                        )
                    }
                }
            } else if (ui.groupBy == GroupByMode.STATUS) {
                if (pinnedBoard.isNotEmpty()) {
                    item(key = "zin_hdr_pinned") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 6.dp, end = 4.dp, top = 4.dp, bottom = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Pinned",
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Medium,
                                color = cs.onSurfaceVariant,
                                modifier = Modifier.weight(1f)
                            )
                            Icon(
                                imageVector = Icons.Outlined.Tune,
                                contentDescription = "Tùy chọn hiển thị",
                                tint = cs.onSurfaceVariant.copy(alpha = 0.8f),
                                modifier = Modifier
                                    .size(17.dp)
                                    .clickable(onClick = onOpenViewOptions)
                            )
                        }
                    }
                    itemsIndexed(pinnedBoard, key = { idx, t -> "zin_pin_${t.id}_$idx" }) { _, thread ->
                        val isHighlighted = thread.isSidebarActive || (ui.activeThreadId != null && thread.id == ui.activeThreadId)
                        OfficialZinConversationRow(
                            thread = thread,
                            isHighlighted = isHighlighted,
                            onClick = { onOpenThread(thread.id) }
                        )
                    }
                }

                if (conversationsBoard.isNotEmpty()) {
                    item(key = "zin_hdr_conversations") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(
                                    start = 6.dp,
                                    end = 4.dp,
                                    top = if (pinnedBoard.isNotEmpty()) 16.dp else 4.dp,
                                    bottom = 6.dp
                                ),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Conversations",
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Medium,
                                color = cs.onSurfaceVariant,
                                modifier = Modifier.weight(1f)
                            )
                            Icon(
                                imageVector = Icons.Outlined.CreateNewFolder,
                                contentDescription = "Chọn dự án",
                                tint = cs.onSurfaceVariant.copy(alpha = 0.8f),
                                modifier = Modifier
                                    .size(17.dp)
                                    .clickable { showProjectPickerSheet = true }
                            )
                        }
                    }
                    itemsIndexed(conversationsBoard, key = { idx, t -> "zin_conv_${t.id}_$idx" }) { _, thread ->
                        val isHighlighted = thread.isSidebarActive || (ui.activeThreadId != null && thread.id == ui.activeThreadId)
                        OfficialZinConversationRow(
                            thread = thread,
                            isHighlighted = isHighlighted,
                            onClick = { onOpenThread(thread.id) }
                        )
                    }
                }
            } else {
                val byProject = sortedBoardThreads.groupBy { it.projectName ?: "Không có dự án" }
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
                    itemsIndexed(list, key = { idx, t -> "proj_${project}_${t.id}_$idx" }) { _, thread ->
                        OfficialZinConversationRow(
                            thread = thread,
                            isHighlighted = thread.isSidebarActive || thread.id == ui.activeThreadId,
                            onClick = { onOpenThread(thread.id) }
                        )
                    }
                }
            }
        }

        // Full-width Official Antigravity Desktop Composer Box (hidden on left pane of tablet split-view)
        if (showComposer) {
            ComposerBar(
                value = composerValue,
                onValueChange = onComposerValueChange,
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
                threadsForMention = threads,
                driveSearchResults = ui.driveSearchResults,
                isSearchingDriveFiles = ui.isSearchingDriveFiles,
                onSearchDriveFiles = onSearchDriveFiles,
                remoteDraftChips = ui.remoteLiveDraftChips,
                resolvedDriveLabels = ui.resolvedDriveLabels,
                attachments = ui.pendingAttachments,
                remoteDraftAttachments = ui.remoteDraftAttachments,
                onPickAttachment = onPickAttachment,
                onRemoveAttachment = onRemoveAttachment,
                onRemoveRemoteAttachment = onRemoveRemoteAttachment,
                onOpenBrowser = onOpenBrowser,
                onOpenDrive = onSyncDrive,
                onViewUsage = onOpenQuota,
                quotaAccounts = quotaAccounts,
                composerStatus = composerStatus,
                onRetryFailedSend = onRetryFailedSend,
                onVoiceInput = onVoiceInput,
                onSend = onSendNewRun,
                onStop = {}
            )
        }
    }

    if (showProjectPickerSheet) {
        MobileProjectPickerSheet(
            projects = ui.projects,
            threads = threads.filterNot { it.archived },
            selectedProjectName = if (focusProjectFilter) ui.selectedProjectName else null,
            onSelectAll = {
                focusProjectFilter = false
                showProjectPickerSheet = false
            },
            onSelectProject = { name ->
                onSelectProject(name)
                focusProjectFilter = true
                showProjectPickerSheet = false
            },
            onOpenFiles = { name ->
                onSelectProject(name)
                focusProjectFilter = true
                showProjectPickerSheet = false
                onOpenProjectFiles(name)
            },
            onDismiss = { showProjectPickerSheet = false }
        )
    }
    }
}

@Composable
private fun ProjectLiveProgressCard(
    session: ConversationThread,
    onOpenSession: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val isRunning = session.statusEnum() == ThreadStatus.RUNNING
    val latestAct = session.activities.lastOrNull()

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 8.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(cs.surface)
            .border(
                1.dp,
                if (isRunning) AgyColors.ConnectedGreen.copy(alpha = 0.5f) else cs.outline,
                RoundedCornerShape(14.dp)
            )
            .clickable(onClick = onOpenSession)
            .padding(horizontal = 13.dp, vertical = 11.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            if (isRunning) {
                FourDotPulseGlyph(color = AgyColors.ConnectedGreen, size = 14.dp)
            } else {
                Icon(Icons.Outlined.CheckCircle, null, tint = cs.primary, modifier = Modifier.size(14.dp))
            }
            Text(
                text = if (isRunning) "Tiến trình trực tiếp (PC ↔ Android)" else "Tiến trình gần nhất",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = if (isRunning) AgyColors.ConnectedGreen else cs.onSurface,
                modifier = Modifier.weight(1f)
            )
            Text("Mở ›", style = MaterialTheme.typography.labelMedium, color = cs.primary)
        }

        if (session.steps.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                session.steps.take(5).forEach { st ->
                    val active = isRunning && st.isInProgress() && !st.isDone()
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        when {
                            st.isDone() -> Icon(Icons.Outlined.CheckCircle, null, tint = cs.onSurfaceVariant.copy(alpha = 0.7f), modifier = Modifier.size(13.dp))
                            active -> FourDotPulseGlyph(color = cs.onSurface, size = 13.dp)
                            else -> Icon(Icons.Outlined.RadioButtonUnchecked, null, tint = cs.onSurfaceVariant.copy(alpha = 0.5f), modifier = Modifier.size(13.dp))
                        }
                        Text(
                            text = st.title,
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = if (active) FontWeight.Medium else FontWeight.Normal,
                            color = if (active) cs.onSurface else cs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        if (latestAct != null) {
            Text(
                text = "${latestAct.label} ›",
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant.copy(alpha = 0.85f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (isRunning && !session.liveFocus.isNullOrBlank()) {
            val elapsed = formatLiveElapsed(session.runStartedAtMs, System.currentTimeMillis())
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ShimmerFocusText(
                    text = session.liveFocus,
                    fontSize = 13.sp,
                    maxLines = 2,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (elapsed.isNotBlank()) {
                    Text(
                        text = "$elapsed ›",
                        fontSize = 11.5.sp,
                        color = cs.onSurfaceVariant.copy(alpha = 0.68f)
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MobileProjectPickerSheet(
    projects: List<com.antigravity.control.data.model.ProjectInfo>,
    threads: List<ConversationThread>,
    selectedProjectName: String?,
    onSelectAll: () -> Unit,
    onSelectProject: (String) -> Unit,
    onOpenFiles: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var query by remember { mutableStateOf("") }
    val filtered = projects.filter { query.isBlank() || it.name.contains(query, ignoreCase = true) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = cs.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "Chọn dự án để làm (${projects.size})",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )

            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("Tìm nhanh dự án…") },
                leadingIcon = { Icon(Icons.Outlined.Search, null, modifier = Modifier.size(18.dp)) },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            )

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(380.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                contentPadding = PaddingValues(bottom = 24.dp)
            ) {
                item(key = "all_projects_row") {
                    val isAll = selectedProjectName == null
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(13.dp))
                            .background(if (isAll) cs.primary.copy(alpha = 0.14f) else cs.surfaceVariant.copy(alpha = 0.55f))
                            .border(
                                1.dp,
                                if (isAll) cs.primary else cs.outline.copy(alpha = 0.6f),
                                RoundedCornerShape(13.dp)
                            )
                            .clickable(onClick = onSelectAll)
                            .padding(horizontal = 13.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(Icons.Outlined.Devices, null, tint = if (isAll) cs.primary else cs.onSurfaceVariant, modifier = Modifier.size(19.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Tất cả dự án", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                            Text("Hiển thị toàn bộ tiến trình & hội thoại PC + Android", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                        }
                        if (isAll) {
                            Icon(Icons.Outlined.CheckCircle, null, tint = cs.primary, modifier = Modifier.size(18.dp))
                        }
                    }
                }

                items(filtered, key = { "sheet_proj_${it.name}" }) { proj ->
                    val picked = proj.name.equals(selectedProjectName, ignoreCase = true)
                    val projThreads = threads.filter { it.projectName.equals(proj.name, ignoreCase = true) }
                    val isProjRunning = projThreads.any { it.statusEnum() == ThreadStatus.RUNNING }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(13.dp))
                            .background(if (picked) cs.primary.copy(alpha = 0.14f) else cs.surfaceVariant.copy(alpha = 0.45f))
                            .border(
                                1.dp,
                                if (picked) cs.primary else cs.outline.copy(alpha = 0.55f),
                                RoundedCornerShape(13.dp)
                            )
                            .clickable { onSelectProject(proj.name) }
                            .padding(horizontal = 13.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            Icons.Outlined.Folder,
                            null,
                            tint = if (isProjRunning) AgyColors.ConnectedGreen else if (picked) cs.primary else cs.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    text = proj.name,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false)
                                )
                                if (isProjRunning) {
                                    Text(
                                        text = "LIVE",
                                        fontSize = 9.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = AgyColors.ConnectedGreen,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(4.dp))
                                            .background(AgyColors.ConnectedGreen.copy(alpha = 0.16f))
                                            .padding(horizontal = 4.dp, vertical = 1.dp)
                                    )
                                }
                            }
                            Text(
                                text = buildString {
                                    append("${proj.fileCount} tệp")
                                    if (!proj.gitBranch.isNullOrBlank()) append(" · ${proj.gitBranch}")
                                    if (projThreads.isNotEmpty()) append(" · ${projThreads.size} luồng")
                                    if (proj.dirtyCount > 0) append(" · +${proj.dirtyCount} sửa")
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = cs.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Text(
                            text = "Mở tệp",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = cs.primary,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(cs.primary.copy(alpha = 0.14f))
                                .clickable { onOpenFiles(proj.name) }
                                .padding(horizontal = 9.dp, vertical = 5.dp)
                        )
                    }
                }
            }
        }
    }
}

/**
 * Official Antigravity Desktop-faithful Slide-Out Navigation Drawer (`Pinned` + `Conversations` + `Settings`).
 */
@Composable
private fun OfficialAntigravitySidebarDrawer(
    logoStyle: LogoStyle,
    threads: List<ConversationThread>,
    activeThreadId: String?,
    projects: List<com.antigravity.control.data.model.ProjectInfo>,
    selectedProjectName: String?,
    onNewConversation: () -> Unit,
    onPickProject: (String?) -> Unit,
    onOpenThread: (String) -> Unit,
    onOpenQuota: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val liveOnly = threads.filter { it.isLiveNative }
    val source = if (liveOnly.isNotEmpty()) liveOnly else threads
    val sorted = source.sortedWith(compareBy<ConversationThread>({ !it.pinned }, { it.sidebarOrder }, { -it.updatedAtMs }))
    val pinned = sorted.filter { it.pinned }
    val others = sorted.filterNot { it.pinned }

    ModalDrawerSheet(
        drawerContainerColor = cs.surface,
        modifier = Modifier.width(305.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp, vertical = 12.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                AntigravityLogoMark(style = logoStyle, size = 22.dp)
                Text("Antigravity", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            }

            Spacer(Modifier.height(8.dp))

            // "+ New Conversation" button (matches Screenshot 1!)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(cs.surfaceVariant)
                    .border(1.dp, cs.outline, RoundedCornerShape(10.dp))
                    .clickable(onClick = onNewConversation)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(Icons.Outlined.Add, null, tint = cs.onSurface, modifier = Modifier.size(17.dp))
                Text("New Conversation", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            }

            Spacer(Modifier.height(10.dp))

            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                if (pinned.isNotEmpty()) {
                    item(key = "dr_hdr_pinned") {
                        Text(
                            text = "Pinned",
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
                        )
                    }
                    itemsIndexed(pinned, key = { idx, t -> "dr_pin_${t.id}_$idx" }) { _, t ->
                        SidebarConversationRow(
                            thread = t,
                            selected = t.isSidebarActive || t.id == activeThreadId,
                            onClick = { onOpenThread(t.id) }
                        )
                    }
                }

                if (others.isNotEmpty()) {
                    item(key = "dr_hdr_convs") {
                        Text(
                            text = "Conversations",
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.onSurfaceVariant,
                            modifier = Modifier.padding(start = 8.dp, end = 8.dp, top = 12.dp, bottom = 6.dp)
                        )
                    }
                    itemsIndexed(others, key = { idx, t -> "dr_conv_${t.id}_$idx" }) { _, t ->
                        SidebarConversationRow(
                            thread = t,
                            selected = t.isSidebarActive || t.id == activeThreadId,
                            onClick = { onOpenThread(t.id) }
                        )
                    }
                }

                if (projects.isNotEmpty()) {
                    item(key = "dr_hdr_projs") {
                        Text(
                            text = "Projects (${projects.size})",
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.onSurfaceVariant,
                            modifier = Modifier.padding(start = 8.dp, end = 8.dp, top = 14.dp, bottom = 6.dp)
                        )
                    }
                    item(key = "dr_proj_all") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (selectedProjectName == null) cs.surfaceVariant else Color.Transparent)
                                .clickable { onPickProject(null) }
                                .padding(horizontal = 8.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Outlined.Devices, null, tint = cs.onSurfaceVariant, modifier = Modifier.size(15.dp))
                            Text("Tất cả dự án", style = MaterialTheme.typography.bodySmall, color = cs.onSurface)
                        }
                    }
                    items(projects, key = { "dr_p_${it.name}" }) { proj ->
                        val picked = proj.name.equals(selectedProjectName, ignoreCase = true)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (picked) cs.primary.copy(alpha = 0.16f) else Color.Transparent)
                                .clickable { onPickProject(proj.name) }
                                .padding(horizontal = 8.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Outlined.Folder, null, tint = if (picked) cs.primary else cs.onSurfaceVariant, modifier = Modifier.size(15.dp))
                            Text(
                                text = proj.name,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (picked) cs.primary else cs.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }

            HorizontalDivider(color = cs.outline.copy(alpha = 0.5f), modifier = Modifier.padding(vertical = 8.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(9.dp))
                    .clickable(onClick = onOpenQuota)
                    .padding(horizontal = 10.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(Icons.Outlined.Bolt, null, tint = cs.primary, modifier = Modifier.size(18.dp))
                Text("Antigravity Quota", style = MaterialTheme.typography.bodyMedium)
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(9.dp))
                    .clickable(onClick = onOpenSettings)
                    .padding(horizontal = 10.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(Icons.Outlined.Settings, null, tint = cs.onSurfaceVariant, modifier = Modifier.size(18.dp))
                Text("Settings", style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
private fun SidebarConversationRow(
    thread: ConversationThread,
    selected: Boolean,
    onClick: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val isRunning = thread.statusEnum() == ThreadStatus.RUNNING
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(if (selected) cs.surfaceVariant else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = thread.title,
            style = MaterialTheme.typography.bodySmall,
            fontSize = 13.sp,
            color = if (isRunning || selected) cs.onSurface else cs.onSurface.copy(alpha = 0.86f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        if (isRunning) {
            FourDotPulseGlyph(color = cs.onSurface, size = 14.dp)
        } else {
            Text(
                text = thread.ageLabel?.takeIf { it.isNotBlank() } ?: formatRelativeTime(thread.updatedAtMs),
                fontSize = 11.5.sp,
                color = cs.onSurfaceVariant
            )
        }
    }
}

/**
 * 1:1 Official Antigravity Zin conversation row (`Pinned` & `Conversations` board):
 * Single clean line with exact title on left, subtle dark highlight pill when active,
 * animated 4-dot indicator when running, or compact age (`49m`, `56m`, `3d`, `21h`) on right.
 */
@Composable
private fun OfficialZinConversationRow(
    thread: ConversationThread,
    isHighlighted: Boolean,
    onClick: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val status = thread.statusEnum()
    val isRunning = status == ThreadStatus.RUNNING

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(if (isHighlighted) cs.surfaceVariant.copy(alpha = 0.85f) else Color.Transparent)
            .then(
                if (isHighlighted) {
                    Modifier.border(1.dp, cs.outline.copy(alpha = 0.7f), RoundedCornerShape(10.dp))
                } else Modifier
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            text = thread.title,
            fontSize = 14.5.sp,
            fontWeight = if (isHighlighted || isRunning) FontWeight.Medium else FontWeight.Normal,
            color = if (isHighlighted || isRunning) cs.onSurface else cs.onSurface.copy(alpha = 0.80f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )

        when (status) {
            ThreadStatus.NEEDS_YOU -> Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(AgyColors.NeedsYouOrange)
            )
            ThreadStatus.RUNNING -> FourDotPulseGlyph(
                color = cs.onSurface,
                size = 15.dp
            )
            else -> Text(
                text = thread.ageLabel?.takeIf { it.isNotBlank() } ?: formatRelativeTime(thread.updatedAtMs),
                fontSize = 12.5.sp,
                color = cs.onSurfaceVariant.copy(alpha = 0.82f)
            )
        }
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
        diffSec < 60 -> "now"
        diffSec < 3600 -> "${diffSec / 60}m"
        diffSec < 86400 -> "${diffSec / 3600}h"
        else -> "${diffSec / 86400}d"
    }
}
