package com.antigravity.control.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.CloudSync
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.OpenInBrowser
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.antigravity.control.system.AppLogger
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import com.antigravity.control.data.model.AppSettings
import com.antigravity.control.data.model.AppThemeMode
import com.antigravity.control.data.model.LogoStyle
import com.antigravity.control.data.model.ModelCatalogSnapshot
import com.antigravity.control.data.model.StorageStats
import com.antigravity.control.data.model.UpdateState
import com.antigravity.control.data.model.UpdateStatus
import com.antigravity.control.ui.components.GoogleSignInPillButton
import com.antigravity.control.ui.components.formatMb
import com.antigravity.control.ui.theme.AgyColors

@Composable
fun SettingsScreen(
    settings: AppSettings,
    updateState: UpdateState,
    modelCatalog: ModelCatalogSnapshot = ModelCatalogSnapshot(),
    isRefreshingModels: Boolean = false,
    onRefreshModels: () -> Unit = {},
    storageStats: StorageStats = StorageStats(),
    isCleaningCache: Boolean = false,
    onClearLocalCache: () -> Unit = {},
    onUpdateCacheBudget: (Int) -> Unit = {},
    onUpdateSettings: ((AppSettings) -> AppSettings) -> Unit,
    onSignInDrive: () -> Unit,
    onOpenGoogleAccountScreen: () -> Unit,
    onSignOutDrive: () -> Unit,
    onSyncDriveNow: () -> Unit,
    onOpenQrScanner: () -> Unit,
    onAddManualPc: (name: String, lanHost: String, tailscaleHost: String, port: Int, token: String) -> Unit,
    onRemovePc: (String) -> Unit,
    onOpenOfficialWeb: () -> Unit,
    onCheckUpdates: () -> Unit,
    onOpenUpdateDialog: () -> Unit,
    isSendingLogsTelegram: Boolean = false,
    lastTelegramLogStatus: String? = null,
    onSendBundledErrorsTelegram: (errorsOnly: Boolean) -> Unit = {},
    onClearAppLogs: () -> Unit = {},
    onCopiedLogs: (String) -> Unit = {},
    onBack: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val clipboard = LocalClipboardManager.current
    val logEntries by AppLogger.entries.collectAsState()
    var logErrorsOnly by remember { mutableStateOf(true) }
    var telegramBotToken by remember(settings.telegramBotToken) { mutableStateOf(settings.telegramBotToken) }
    var telegramChatId by remember(settings.telegramChatId) { mutableStateOf(settings.telegramChatId) }
    var showTelegramAdvanced by remember { mutableStateOf(false) }
    var clientId by remember(settings.googleClientId) { mutableStateOf(settings.googleClientId) }
    var clientSecret by remember(settings.googleClientSecret) { mutableStateOf(settings.googleClientSecret) }
    var redirectMode by remember(settings.oauthRedirectMode) { mutableStateOf(settings.oauthRedirectMode) }
    var driveFolder by remember(settings.driveRootFolderName) { mutableStateOf(settings.driveRootFolderName) }
    var geminiKey by remember(settings.geminiApiKey) { mutableStateOf(settings.geminiApiKey) }
    var githubRepo by remember(settings.githubRepo) { mutableStateOf(settings.githubRepo) }
    var githubToken by remember(settings.githubToken) { mutableStateOf(settings.githubToken) }
    var showAddPcDialog by remember { mutableStateOf(false) }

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
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Quay lại")
            }
            Text("Cài đặt Antigravity Control", style = MaterialTheme.typography.titleMedium)
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 14.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Section 1: Cloud-First Google Drive Sync
            SettingsCard(title = "1. Google Drive Sync (Cloud-First)") {
                Text(
                    text = if (settings.isDriveSignedIn()) {
                        "Đã kết nối: ${settings.driveAccountEmail.ifBlank { "Google Account" }}"
                    } else {
                        "Chưa kết nối Google Drive. Đăng nhập để mở, sửa mã nguồn & đồng bộ 2 chiều ngay cả khi tắt PC."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (settings.isDriveSignedIn()) AgyColors.ConnectedGreen else cs.onSurfaceVariant
                )

                OutlinedTextField(
                    value = clientId,
                    onValueChange = { clientId = it },
                    label = { Text("Google OAuth Client ID") },
                    placeholder = { Text("xxxx.apps.googleusercontent.com") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = clientSecret,
                    onValueChange = { clientSecret = it },
                    label = { Text("Client Secret (tùy chọn)") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = driveFolder,
                    onValueChange = { driveFolder = it },
                    label = { Text("Thư mục gốc trên Google Drive") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(
                        selected = redirectMode == "ANDROID_OIDC",
                        onClick = { redirectMode = "ANDROID_OIDC" },
                        label = { Text("Android OIDC") }
                    )
                    FilterChip(
                        selected = redirectMode == "PACKAGE_SCHEME",
                        onClick = { redirectMode = "PACKAGE_SCHEME" },
                        label = { Text("Package URI") }
                    )
                    FilterChip(
                        selected = redirectMode == "LOOPBACK",
                        onClick = { redirectMode = "LOOPBACK" },
                        label = { Text("Desktop") }
                    )
                }

                GoogleSignInPillButton(
                    text = if (settings.isDriveSignedIn()) {
                        "Chuyển tài khoản Google (OIDC)"
                    } else {
                        "Đăng nhập bằng Google (OAuth 2.0 / OIDC)"
                    },
                    onClick = {
                        onUpdateSettings {
                            it.copy(
                                googleClientId = clientId.trim(),
                                googleClientSecret = clientSecret.trim(),
                                oauthRedirectMode = redirectMode,
                                driveRootFolderName = driveFolder.trim().ifBlank { "AntigravityControl" }
                            )
                        }
                        onSignInDrive()
                    }
                )

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = onOpenGoogleAccountScreen,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text("Trang đăng nhập Google")
                    }

                    if (settings.isDriveSignedIn()) {
                        OutlinedButton(onClick = onSyncDriveNow, shape = RoundedCornerShape(12.dp)) {
                            Icon(Icons.Outlined.CloudSync, contentDescription = null)
                            Spacer(Modifier.width(4.dp))
                            Text("Đồng bộ")
                        }
                    }
                }
                if (settings.hasGoogleAccount()) {
                    TextButton(onClick = onSignOutDrive) {
                        Text("Đăng xuất tài khoản Google", color = AgyColors.DangerRed)
                    }
                }
            }

            // Section 2: Cloud AI Agent & Auto-Updating Model Catalog (Works when PC is OFF)
            SettingsCard(title = "2. AI Agent & Tự động cập nhật Mô hình") {
                Text(
                    text = "Danh mục hiện có ${modelCatalog.models.size} mô hình Antigravity (${modelCatalog.source})" +
                        (if (modelCatalog.liveGeminiApiModels.isNotEmpty()) " + ${modelCatalog.liveGeminiApiModels.size} Gemini API trực tiếp" else "") +
                        ". Tự động cập nhật mỗi khi Google ra mắt hoặc đổi tên mô hình mới.",
                    style = MaterialTheme.typography.bodySmall,
                    color = AgyColors.ConnectedGreen
                )
                OutlinedTextField(
                    value = geminiKey,
                    onValueChange = { geminiKey = it },
                    label = { Text("Gemini API Key") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(
                        onClick = { onUpdateSettings { it.copy(geminiApiKey = geminiKey.trim()) } },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Lưu API Key")
                    }
                    OutlinedButton(
                        onClick = onRefreshModels,
                        enabled = !isRefreshingModels,
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Icon(Icons.Outlined.Refresh, contentDescription = null)
                        Spacer(Modifier.width(4.dp))
                        Text(if (isRefreshingModels) "Đang tải…" else "Cập nhật mô hình")
                    }
                }
            }

            // Section 2B: Ultra-Light Cloud-First Storage & Performance Optimizer
            SettingsCard(title = "2B. Bộ nhớ thiết bị & Tối ưu Cloud-First") {
                val usedMb = storageStats.totalDeviceBytes / (1024.0 * 1024.0)
                val limitMb = settings.maxLocalCacheMb.coerceAtLeast(5)
                val usageRatio = (usedMb / limitMb.toDouble()).toFloat().coerceIn(0f, 1f)

                Text(
                    text = "Đang dùng trên Android: ${"%.2f".format(usedMb)} MB / Giới hạn $limitMb MB",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = if (usageRatio > 0.85f) AgyColors.NeedsYouOrange else AgyColors.ConnectedGreen
                )
                LinearProgressIndicator(
                    progress = { usageRatio },
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    text = "☁ Lưu trên Google Drive: ${storageStats.totalCloudFileCount} tệp · Đã cache cục bộ: ${storageStats.cachedFileCount} tệp" +
                        (if (storageStats.dirtyFileCount > 0) " · ${storageStats.dirtyFileCount} tệp đang sửa" else "") +
                        (if (storageStats.apkCacheBytes > 0L) " · APK cũ: ${formatMb(storageStats.apkCacheBytes)}" else ""),
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Chế độ Cloud-First Siêu nhẹ", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "Chỉ lưu chỉ mục cây tệp trên máy (~0 MB), chỉ tải tệp khi mở hoặc AI đọc và tự dọn cache cũ",
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = settings.cloudFirstMinimalStorage,
                        onCheckedChange = { v -> onUpdateSettings { it.copy(cloudFirstMinimalStorage = v) } }
                    )
                }

                Text("Giới hạn bộ nhớ đệm cục bộ (LRU tự dọn)", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(10, 15, 30, 50).forEach { mb ->
                        FilterChip(
                            selected = settings.maxLocalCacheMb == mb,
                            onClick = { onUpdateCacheBudget(mb) },
                            label = { Text("$mb MB") }
                        )
                    }
                }

                OutlinedButton(
                    onClick = onClearLocalCache,
                    enabled = !isCleaningCache,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(Icons.Outlined.Delete, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text(if (isCleaningCache) "Đang giải phóng bộ nhớ…" else "Dọn sạch bộ nhớ đệm ngay (Giữ file đang sửa)")
                }
            }

            // Section 3: Optional PC Desktop Bridge (LAN / Tailscale)
            SettingsCard(title = "3. Desktop Bridge (Tùy chọn khi bật PC)") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(
                        onClick = onOpenQrScanner,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Icon(Icons.Outlined.QrCodeScanner, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("Quét QR từ PC")
                    }
                    OutlinedButton(
                        onClick = { showAddPcDialog = true },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text("Nhập IP tay")
                    }
                }

                if (settings.pairedComputers.isEmpty()) {
                    Text(
                        "Chưa ghép đôi máy tính nào. Bạn vẫn có thể làm việc hoàn toàn qua Google Drive.",
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant
                    )
                } else {
                    settings.pairedComputers.forEach { pc ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(cs.background)
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(pc.name, fontWeight = FontWeight.Medium)
                                Text(
                                    text = "${pc.lanHost}:${pc.port}${pc.tailscaleHost?.let { " · TS: $it" } ?: ""}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (pc.isOnline) AgyColors.ConnectedGreen else cs.onSurfaceVariant
                                )
                            }
                            IconButton(onClick = { onRemovePc(pc.id) }) {
                                Icon(Icons.Outlined.Delete, contentDescription = "Xóa", tint = AgyColors.DangerRed)
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Yêu cầu vân tay / khóa màn hình", style = MaterialTheme.typography.bodyMedium)
                        Text("Bảo vệ phiên kết nối Desktop Bridge", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                    }
                    Switch(
                        checked = settings.requireBiometricForPc,
                        onCheckedChange = { v -> onUpdateSettings { it.copy(requireBiometricForPc = v) } }
                    )
                }
            }

            // Section 4: Appearance & Privacy Notifications
            SettingsCard(title = "4. Giao diện & Thông báo Android 8+") {
                Text("Chủ đề", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AppThemeMode.entries.forEach { mode ->
                        FilterChip(
                            selected = settings.themeMode == mode.name,
                            onClick = { onUpdateSettings { it.copy(themeMode = mode.name) } },
                            label = {
                                Text(
                                    when (mode) {
                                        AppThemeMode.DARK -> "Tối"
                                        AppThemeMode.LIGHT -> "Sáng"
                                        AppThemeMode.SYSTEM -> "Hệ thống"
                                    }
                                )
                            }
                        )
                    }
                }

                val fontPct = (settings.fontScale * 100f).toInt()
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Kích thước font chữ", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
                    Text(
                        text = "$fontPct%" + if (fontPct == 88) " · Mặc định" else "",
                        style = MaterialTheme.typography.labelMedium,
                        color = cs.primary,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                Slider(
                    value = settings.fontScale.coerceIn(0.75f, 1.30f),
                    onValueChange = { v ->
                        val snapped = (kotlin.math.round(v * 20f) / 20f).coerceIn(0.75f, 1.30f)
                        onUpdateSettings { it.copy(fontScale = snapped) }
                    },
                    valueRange = 0.75f..1.30f,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(
                        0.80f to "Nhỏ",
                        0.88f to "Mặc định",
                        1.00f to "Vừa",
                        1.15f to "Lớn"
                    ).forEach { (sc, label) ->
                        FilterChip(
                            selected = kotlin.math.abs(settings.fontScale - sc) < 0.025f,
                            onClick = { onUpdateSettings { it.copy(fontScale = sc) } },
                            label = { Text(label) }
                        )
                    }
                }
                Text(
                    text = "Xem trước: Giao diện bao quát gọn gàng giống Antigravity Zin (${fontPct}%).",
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant
                )

                Text("Biểu tượng Antigravity", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    LogoStyle.entries.forEach { st ->
                        FilterChip(
                            selected = settings.logoStyle == st.name,
                            onClick = { onUpdateSettings { it.copy(logoStyle = st.name) } },
                            label = {
                                Text(
                                    when (st) {
                                        LogoStyle.FULL_COLOR -> "Full color"
                                        LogoStyle.ZENITH -> "Zenith"
                                        LogoStyle.GRAPHITE -> "Graphite"
                                    }
                                )
                            }
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Ẩn nội dung trên màn hình khóa", style = MaterialTheme.typography.bodyMedium)
                        Text("Che tên dự án và chi tiết lệnh duyệt khi điện thoại đang khóa", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                    }
                    Switch(
                        checked = settings.redactLockScreenNotifications,
                        onCheckedChange = { v -> onUpdateSettings { it.copy(redactLockScreenNotifications = v) } }
                    )
                }
            }

            // Section 5: Direct In-App Update (GitHub Releases)
            SettingsCard(title = "5. Cập nhật trực tiếp trong ứng dụng") {
                Text(
                    text = "Phiên bản hiện tại: v${updateState.currentVersion}",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold
                )
                if (!updateState.message.isNullOrBlank()) {
                    Text(
                        text = updateState.message,
                        style = MaterialTheme.typography.bodySmall,
                        color = when (updateState.status) {
                            UpdateStatus.UPDATE_AVAILABLE, UpdateStatus.READY_TO_INSTALL -> AgyColors.ConnectedGreen
                            UpdateStatus.ERROR, UpdateStatus.NEEDS_INSTALL_PERMISSION -> AgyColors.NeedsYouOrange
                            else -> cs.onSurfaceVariant
                        }
                    )
                }

                if (updateState.status == UpdateStatus.DOWNLOADING) {
                    LinearProgressIndicator(
                        progress = { updateState.downloadProgress },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        text = "Đang tải ${(updateState.downloadProgress * 100).toInt()}% (${formatMb(updateState.downloadedBytes)} / ${formatMb(updateState.totalBytes)})",
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.primary
                    )
                }

                OutlinedTextField(
                    value = githubRepo,
                    onValueChange = { githubRepo = it },
                    label = { Text("GitHub Repository (owner/repo)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = githubToken,
                    onValueChange = { githubToken = it },
                    label = { Text("GitHub Token (chỉ cần nếu repo Private)") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Tự kiểm tra cập nhật khi mở app", style = MaterialTheme.typography.bodyMedium)
                    Switch(
                        checked = settings.autoCheckUpdates,
                        onCheckedChange = { v -> onUpdateSettings { it.copy(autoCheckUpdates = v) } }
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(
                        onClick = {
                            onUpdateSettings {
                                it.copy(
                                    githubRepo = githubRepo.trim().ifBlank { "doanlongarx/antigravity-control" },
                                    githubToken = githubToken.trim()
                                )
                            }
                            onCheckUpdates()
                        },
                        enabled = updateState.status != UpdateStatus.CHECKING && updateState.status != UpdateStatus.DOWNLOADING,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Icon(Icons.Outlined.Refresh, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text(if (updateState.status == UpdateStatus.CHECKING) "Đang kiểm tra…" else "Kiểm tra cập nhật")
                    }

                    if (updateState.latestRelease != null &&
                        (updateState.status == UpdateStatus.UPDATE_AVAILABLE ||
                            updateState.status == UpdateStatus.READY_TO_INSTALL ||
                            updateState.status == UpdateStatus.NEEDS_INSTALL_PERMISSION)
                    ) {
                        OutlinedButton(
                            onClick = onOpenUpdateDialog,
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Icon(Icons.Outlined.Download, contentDescription = null)
                            Spacer(Modifier.width(4.dp))
                            Text("Cập nhật")
                        }
                    }
                }
            }

            // Section 6: Diagnostic Logs & Bundled Telegram Error Reporter
            SettingsCard(title = "6. Nhật ký & Gộp toàn bộ lỗi gửi Telegram (Logs)") {
                val errCount = logEntries.count { it.level == "ERROR" || it.level == "CRASH" }
                val warnCount = logEntries.count { it.level == "WARN" }
                val displayedLogs = remember(logEntries, logErrorsOnly) {
                    val base = if (logErrorsOnly) {
                        logEntries.filter { it.level == "ERROR" || it.level == "CRASH" || it.level == "WARN" }
                    } else logEntries
                    base.takeLast(80).reversed()
                }
                val tsFmt = remember { SimpleDateFormat("HH:mm:ss", Locale.US) }

                Text(
                    text = "Tự động ghi lại toàn bộ lỗi, cảnh báo và Crash Stack Trace (gộp cả log PC khi kết nối) thành 1 file .txt rồi gửi thẳng về Telegram đã đăng nhập của bạn (@tinhthanhhung Saved Messages hoặc Bot Token).",
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant
                )

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    FilterChip(
                        selected = logErrorsOnly,
                        onClick = { logErrorsOnly = true },
                        label = { Text("Chỉ Lỗi & Crash ($errCount · $warnCount cảnh báo)", fontSize = 11.5.sp) }
                    )
                    FilterChip(
                        selected = !logErrorsOnly,
                        onClick = { logErrorsOnly = false },
                        label = { Text("Tất cả (${logEntries.size})", fontSize = 11.5.sp) }
                    )
                }

                // Live Scrollable Log Console Box
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 110.dp, max = 220.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0xFF0A0C10))
                        .border(1.dp, cs.outline, RoundedCornerShape(10.dp))
                        .verticalScroll(rememberScrollState())
                        .padding(10.dp)
                ) {
                    if (displayedLogs.isEmpty()) {
                        Text(
                            text = if (logErrorsOnly) "✓ Chưa ghi nhận lỗi hoặc crash nào trong phiên này." else "Chưa có dòng nhật ký nào.",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.5.sp,
                            color = cs.onSurfaceVariant
                        )
                    } else {
                        SelectionContainer {
                            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                displayedLogs.forEach { entry ->
                                    val lvlColor = when (entry.level) {
                                        "CRASH", "ERROR" -> AgyColors.DangerRed
                                        "WARN" -> AgyColors.NeedsYouOrange
                                        else -> Color(0xFFB8C0CC)
                                    }
                                    val timeStr = remember(entry.timestampMs) { tsFmt.format(Date(entry.timestampMs)) }
                                    Text(
                                        text = "[$timeStr] [${entry.level}] [${entry.scope}] ${entry.message}",
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 11.sp,
                                        lineHeight = 15.sp,
                                        color = lvlColor
                                    )
                                }
                            }
                        }
                    }
                }

                if (!lastTelegramLogStatus.isNullOrBlank()) {
                    Text(
                        text = lastTelegramLogStatus,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (lastTelegramLogStatus.startsWith("✓")) AgyColors.ConnectedGreen else AgyColors.NeedsYouOrange
                    )
                }

                Button(
                    onClick = {
                        onUpdateSettings {
                            it.copy(
                                telegramBotToken = telegramBotToken.trim(),
                                telegramChatId = telegramChatId.trim()
                            )
                        }
                        onSendBundledErrorsTelegram(logErrorsOnly)
                    },
                    enabled = !isSendingLogsTelegram,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(Icons.AutoMirrored.Outlined.Send, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        if (isSendingLogsTelegram) "Đang gộp toàn bộ log lỗi & gửi Telegram…"
                        else "Gộp toàn bộ lỗi & gửi về Telegram (.txt)"
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = {
                            val (txt, _, _) = AppLogger.buildBundledText(logErrorsOnly)
                            clipboard.setText(AnnotatedString(txt))
                            onCopiedLogs("Đã sao chép toàn bộ log lỗi!")
                        },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Icon(Icons.Outlined.ContentCopy, contentDescription = null)
                        Spacer(Modifier.width(5.dp))
                        Text("Copy Log")
                    }
                    OutlinedButton(
                        onClick = onClearAppLogs,
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Icon(Icons.Outlined.Delete, contentDescription = null)
                        Spacer(Modifier.width(4.dp))
                        Text("Xóa")
                    }
                }

                TextButton(onClick = { showTelegramAdvanced = !showTelegramAdvanced }) {
                    Text(
                        if (showTelegramAdvanced) "Ẩn cấu hình Telegram Bot (gửi khi tắt PC)"
                        else "Cấu hình Bot Token / Chat ID riêng (tùy chọn khi tắt PC)"
                    )
                }

                if (showTelegramAdvanced) {
                    OutlinedTextField(
                        value = telegramBotToken,
                        onValueChange = { telegramBotToken = it },
                        label = { Text("Telegram Bot Token (để trống = dùng Telegram trên PC)") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = telegramChatId,
                        onValueChange = { telegramChatId = it },
                        label = { Text("Telegram Chat ID") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedButton(
                        onClick = {
                            onUpdateSettings {
                                it.copy(
                                    telegramBotToken = telegramBotToken.trim(),
                                    telegramChatId = telegramChatId.trim()
                                )
                            }
                            onCopiedLogs("Đã lưu cấu hình Telegram.")
                        },
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text("Lưu cấu hình Telegram")
                    }
                }
            }

            // Section 7: Official Antigravity Web Dashboard shortcut
            SettingsCard(title = "7. Google Antigravity Web chính thức") {
                Text(
                    "Mở bảng điều khiển chính thức antigravity.google.com qua Chrome Custom Tabs (hỗ trợ Google Sign-In & Remote Agents trên Android 8+).",
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant
                )
                OutlinedButton(
                    onClick = onOpenOfficialWeb,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(Icons.Outlined.OpenInBrowser, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Mở antigravity.google.com")
                }
            }

            Spacer(Modifier.height(24.dp))
        }
    }

    if (showAddPcDialog) {
        var name by remember { mutableStateOf("My-Windows-PC") }
        var lanHost by remember { mutableStateOf("192.168.1.") }
        var tsHost by remember { mutableStateOf("") }
        var port by remember { mutableStateOf("4810") }
        var token by remember { mutableStateOf("") }

        AlertDialog(
            onDismissRequest = { showAddPcDialog = false },
            title = { Text("Thêm PC Desktop Bridge") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Tên máy tính") }, singleLine = true)
                    OutlinedTextField(value = lanHost, onValueChange = { lanHost = it }, label = { Text("IP LAN (vd: 192.168.1.10)") }, singleLine = true)
                    OutlinedTextField(value = tsHost, onValueChange = { tsHost = it }, label = { Text("IP Tailscale (tùy chọn 100.x.y.z)") }, singleLine = true)
                    OutlinedTextField(value = port, onValueChange = { port = it }, label = { Text("Cổng (mặc định 4810)") }, singleLine = true)
                    OutlinedTextField(value = token, onValueChange = { token = it }, label = { Text("Bridge Token") }, singleLine = true)
                }
            },
            confirmButton = {
                Button(onClick = {
                    onAddManualPc(name, lanHost, tsHost, port.toIntOrNull() ?: 4810, token)
                    showAddPcDialog = false
                }) { Text("Lưu PC") }
            },
            dismissButton = {
                TextButton(onClick = { showAddPcDialog = false }) { Text("Hủy") }
            }
        )
    }
}

@Composable
private fun SettingsCard(
    title: String,
    content: @Composable () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(cs.surface)
            .border(1.dp, cs.outline, RoundedCornerShape(16.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium, color = cs.primary)
        content()
    }
}
