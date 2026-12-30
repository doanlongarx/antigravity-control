package com.antigravity.control.ui.screens

import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.material.icons.outlined.Computer
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.OpenInBrowser
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.antigravity.control.data.model.AppSettings
import com.antigravity.control.data.model.AppThemeMode
import com.antigravity.control.data.model.LogoStyle
import com.antigravity.control.data.model.ModelCatalogSnapshot
import com.antigravity.control.data.model.StorageStats
import com.antigravity.control.data.model.UpdateState
import com.antigravity.control.data.model.UpdateStatus
import com.antigravity.control.system.AppLogger
import com.antigravity.control.ui.components.AccountInitialAvatar
import com.antigravity.control.ui.components.GoogleGMark
import com.antigravity.control.ui.components.formatMb
import com.antigravity.control.ui.theme.AgyColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class SettingsPanel {
    DRIVE_OAUTH, BRIDGE, AI_MODELS, STORAGE, UPDATES, LOGS
}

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

    var expandedPanel by remember {
        mutableStateOf<SettingsPanel?>(
            if (updateState.status == UpdateStatus.DOWNLOADING) SettingsPanel.UPDATES else null
        )
    }
    var showOAuthAdvanced by remember { mutableStateOf(false) }
    var showGithubAdvanced by remember { mutableStateOf(false) }
    var showTelegramAdvanced by remember { mutableStateOf(false) }
    var logErrorsOnly by remember { mutableStateOf(true) }
    var showAddPcDialog by remember { mutableStateOf(false) }

    var clientId by remember(settings.googleClientId) { mutableStateOf(settings.googleClientId) }
    var clientSecret by remember(settings.googleClientSecret) { mutableStateOf(settings.googleClientSecret) }
    var redirectMode by remember(settings.oauthRedirectMode) { mutableStateOf(settings.oauthRedirectMode) }
    var driveFolder by remember(settings.driveRootFolderName) { mutableStateOf(settings.driveRootFolderName) }
    var geminiKey by remember(settings.geminiApiKey) { mutableStateOf(settings.geminiApiKey) }
    var githubRepo by remember(settings.githubRepo) { mutableStateOf(settings.githubRepo) }
    var githubToken by remember(settings.githubToken) { mutableStateOf(settings.githubToken) }
    var telegramBotToken by remember(settings.telegramBotToken) { mutableStateOf(settings.telegramBotToken) }
    var telegramChatId by remember(settings.telegramChatId) { mutableStateOf(settings.telegramChatId) }

    val togglePanel: (SettingsPanel) -> Unit = { p ->
        expandedPanel = if (expandedPanel == p) null else p
    }

    val onlinePcCount = settings.pairedComputers.count { it.isOnline }
    val errCount = logEntries.count { it.level == "ERROR" || it.level == "CRASH" }
    val warnCount = logEntries.count { it.level == "WARN" }
    val usedMb = storageStats.totalDeviceBytes / (1024.0 * 1024.0)
    val limitMb = settings.maxLocalCacheMb.coerceAtLeast(5)
    val hasUpdateReady = updateState.latestRelease != null && (
        updateState.status == UpdateStatus.UPDATE_AVAILABLE ||
            updateState.status == UpdateStatus.READY_TO_INSTALL ||
            updateState.status == UpdateStatus.NEEDS_INSTALL_PERMISSION
        )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(cs.background)
    ) {
        // Compact Top Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack, modifier = Modifier.size(38.dp)) {
                Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Quay lại", modifier = Modifier.size(20.dp))
            }
            Spacer(Modifier.width(4.dp))
            Text(
                text = "Cài đặt",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f)
            )
            Box(
                modifier = Modifier
                    .padding(end = 6.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (hasUpdateReady) AgyColors.ConnectedGreen.copy(alpha = 0.16f) else cs.surfaceVariant)
                    .border(
                        1.dp,
                        if (hasUpdateReady) AgyColors.ConnectedGreen.copy(alpha = 0.5f) else cs.outline,
                        RoundedCornerShape(10.dp)
                    )
                    .clickable {
                        if (hasUpdateReady) onOpenUpdateDialog()
                        else expandedPanel = SettingsPanel.UPDATES
                    }
                    .padding(horizontal = 9.dp, vertical = 4.dp)
            ) {
                Text(
                    text = if (hasUpdateReady) "Có bản ${updateState.latestRelease?.tagName}" else "v${updateState.currentVersion}",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (hasUpdateReady) AgyColors.ConnectedGreen else cs.onSurfaceVariant,
                    fontWeight = FontWeight.Medium
                )
            }
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 14.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // 1. Compact Google Account & Drive Card
            SettingsGroupBox {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { togglePanel(SettingsPanel.DRIVE_OAUTH) }
                        .padding(horizontal = 12.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(if (settings.hasGoogleAccount()) Color.Transparent else cs.surfaceVariant)
                            .border(1.dp, cs.outline, CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        if (settings.hasGoogleAccount()) {
                            AccountInitialAvatar(
                                label = settings.driveAccountName.ifBlank { settings.driveAccountEmail },
                                size = 34.dp
                            )
                        } else {
                            GoogleGMark(size = 19.dp)
                        }
                    }

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (settings.hasGoogleAccount()) {
                                settings.driveAccountName.ifBlank { settings.driveAccountEmail }
                            } else {
                                "Google Drive (Cloud-First)"
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = if (settings.isDriveSignedIn()) {
                                "${settings.driveAccountEmail.ifBlank { "Đã kết nối" }} · ${settings.driveRootFolderName}"
                            } else {
                                "Chưa kết nối · Chạm để đăng nhập"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (settings.isDriveSignedIn()) AgyColors.ConnectedGreen else cs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(cs.primary.copy(alpha = 0.14f))
                            .border(1.dp, cs.primary.copy(alpha = 0.45f), RoundedCornerShape(10.dp))
                            .clickable {
                                if (settings.isDriveSignedIn()) onSyncDriveNow()
                                else onOpenGoogleAccountScreen()
                            }
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Text(
                            text = if (settings.isDriveSignedIn()) "Đồng bộ" else "Đăng nhập",
                            style = MaterialTheme.typography.labelMedium,
                            color = cs.primary,
                            fontWeight = FontWeight.SemiBold
                        )
                    }

                    Icon(
                        imageVector = if (expandedPanel == SettingsPanel.DRIVE_OAUTH) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                        contentDescription = null,
                        tint = cs.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }

                AnimatedVisibility(visible = expandedPanel == SettingsPanel.DRIVE_OAUTH) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        HorizontalDivider(color = cs.outline.copy(alpha = 0.55f))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            OutlinedButton(
                                onClick = onOpenGoogleAccountScreen,
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                            ) {
                                Text(
                                    if (settings.isDriveSignedIn()) "Quản lý Google" else "Trang đăng nhập",
                                    fontSize = 12.sp
                                )
                            }
                            OutlinedButton(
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
                                },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                            ) {
                                Text(if (settings.isDriveSignedIn()) "Đổi tài khoản" else "OAuth nhanh", fontSize = 12.sp)
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = if (showOAuthAdvanced) "Ẩn cấu hình OAuth & thư mục" else "Cấu hình OAuth & thư mục Drive…",
                                style = MaterialTheme.typography.labelMedium,
                                color = cs.primary,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .clickable { showOAuthAdvanced = !showOAuthAdvanced }
                                    .padding(vertical = 4.dp)
                            )
                            if (settings.hasGoogleAccount()) {
                                Text(
                                    text = "Đăng xuất",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = AgyColors.DangerRed,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .clickable(onClick = onSignOutDrive)
                                        .padding(horizontal = 6.dp, vertical = 4.dp)
                                )
                            }
                        }

                        AnimatedVisibility(visible = showOAuthAdvanced) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedTextField(
                                    value = driveFolder,
                                    onValueChange = { driveFolder = it },
                                    label = { Text("Thư mục gốc Drive") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth()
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
                                CompactSegmentRow(
                                    options = listOf(
                                        "ANDROID_OIDC" to "Android OIDC",
                                        "PACKAGE_SCHEME" to "Package URI",
                                        "LOOPBACK" to "Desktop"
                                    ),
                                    selected = redirectMode,
                                    onSelect = { redirectMode = it }
                                )
                                Button(
                                    onClick = {
                                        onUpdateSettings {
                                            it.copy(
                                                googleClientId = clientId.trim(),
                                                googleClientSecret = clientSecret.trim(),
                                                oauthRedirectMode = redirectMode,
                                                driveRootFolderName = driveFolder.trim().ifBlank { "AntigravityControl" }
                                            )
                                        }
                                        onCopiedLogs("Đã lưu cấu hình Google Drive.")
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(10.dp),
                                    contentPadding = PaddingValues(vertical = 8.dp)
                                ) {
                                    Text("Lưu cấu hình OAuth", fontSize = 13.sp)
                                }
                            }
                        }
                    }
                }
            }

            // 2. Compact Appearance & Experience Group
            SettingsSectionLabel("GIAO DIỆN")
            SettingsGroupBox {
                // Theme row
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Chủ đề", style = MaterialTheme.typography.bodyMedium)
                    CompactSegmentRow(
                        options = listOf(
                            AppThemeMode.DARK.name to "Tối",
                            AppThemeMode.LIGHT.name to "Sáng",
                            AppThemeMode.SYSTEM.name to "Hệ thống"
                        ),
                        selected = settings.themeMode,
                        onSelect = { m -> onUpdateSettings { it.copy(themeMode = m) } }
                    )
                }

                HorizontalDivider(color = cs.outline.copy(alpha = 0.5f), modifier = Modifier.padding(horizontal = 12.dp))

                // Font size compact row
                val fontPct = (settings.fontScale * 100f).toInt()
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("Cỡ chữ", style = MaterialTheme.typography.bodyMedium)
                            Text(
                                text = "$fontPct%",
                                style = MaterialTheme.typography.labelSmall,
                                color = cs.primary,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        CompactSegmentRow(
                            options = listOf("0.80" to "Nhỏ", "0.88" to "Chuẩn", "1.00" to "Vừa", "1.15" to "Lớn"),
                            selected = when {
                                kotlin.math.abs(settings.fontScale - 0.80f) < 0.025f -> "0.80"
                                kotlin.math.abs(settings.fontScale - 0.88f) < 0.025f -> "0.88"
                                kotlin.math.abs(settings.fontScale - 1.00f) < 0.025f -> "1.00"
                                kotlin.math.abs(settings.fontScale - 1.15f) < 0.025f -> "1.15"
                                else -> ""
                            },
                            onSelect = { v -> v.toFloatOrNull()?.let { sc -> onUpdateSettings { it.copy(fontScale = sc) } } }
                        )
                    }
                    Slider(
                        value = settings.fontScale.coerceIn(0.75f, 1.30f),
                        onValueChange = { v ->
                            val snapped = (kotlin.math.round(v * 20f) / 20f).coerceIn(0.75f, 1.30f)
                            onUpdateSettings { it.copy(fontScale = snapped) }
                        },
                        valueRange = 0.75f..1.30f,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(28.dp)
                    )
                }

                HorizontalDivider(color = cs.outline.copy(alpha = 0.5f), modifier = Modifier.padding(horizontal = 12.dp))

                // Logo style row
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Biểu tượng", style = MaterialTheme.typography.bodyMedium)
                    CompactSegmentRow(
                        options = listOf(
                            LogoStyle.FULL_COLOR.name to "Màu",
                            LogoStyle.ZENITH.name to "Zenith",
                            LogoStyle.GRAPHITE.name to "Xám"
                        ),
                        selected = settings.logoStyle,
                        onSelect = { st -> onUpdateSettings { it.copy(logoStyle = st) } }
                    )
                }

                HorizontalDivider(color = cs.outline.copy(alpha = 0.5f), modifier = Modifier.padding(horizontal = 12.dp))

                // Privacy notification toggle
                CompactSwitchRow(
                    title = "Ẩn nội dung trên màn hình khóa",
                    checked = settings.redactLockScreenNotifications,
                    onCheckedChange = { v -> onUpdateSettings { it.copy(redactLockScreenNotifications = v) } }
                )
            }

            // 3. Compact System & Connectivity Accordion Group
            SettingsSectionLabel("KẾT NỐI & HỆ THỐNG")
            SettingsGroupBox {
                // 3.1 Desktop Bridge (PC)
                AccordionRow(
                    icon = Icons.Outlined.Computer,
                    iconTint = if (onlinePcCount > 0) AgyColors.ConnectedGreen else cs.onSurfaceVariant,
                    title = "Desktop Bridge (PC)",
                    subtitle = when {
                        onlinePcCount > 0 -> "$onlinePcCount máy đang online · ${settings.pairedComputers.size} đã ghép"
                        settings.pairedComputers.isNotEmpty() -> "${settings.pairedComputers.size} máy đã ghép (offline)"
                        else -> "Chưa ghép máy tính"
                    },
                    subtitleColor = if (onlinePcCount > 0) AgyColors.ConnectedGreen else cs.onSurfaceVariant,
                    expanded = expandedPanel == SettingsPanel.BRIDGE,
                    onClick = { togglePanel(SettingsPanel.BRIDGE) }
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(
                            onClick = onOpenQrScanner,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(vertical = 8.dp)
                        ) {
                            Icon(Icons.Outlined.QrCodeScanner, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Quét QR PC", fontSize = 12.5.sp)
                        }
                        OutlinedButton(
                            onClick = { showAddPcDialog = true },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(vertical = 8.dp)
                        ) {
                            Text("Nhập IP tay", fontSize = 12.5.sp)
                        }
                    }

                    settings.pairedComputers.forEach { pc ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(cs.background)
                                .padding(horizontal = 10.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(pc.name, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                                Text(
                                    text = "${pc.lanHost}:${pc.port}${pc.tailscaleHost?.let { " · TS: $it" } ?: ""}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (pc.isOnline) AgyColors.ConnectedGreen else cs.onSurfaceVariant
                                )
                            }
                            IconButton(onClick = { onRemovePc(pc.id) }, modifier = Modifier.size(30.dp)) {
                                Icon(Icons.Outlined.Delete, contentDescription = "Xóa", tint = AgyColors.DangerRed, modifier = Modifier.size(17.dp))
                            }
                        }
                    }

                    CompactSwitchRow(
                        title = "Khóa vân tay khi kết nối PC",
                        checked = settings.requireBiometricForPc,
                        onCheckedChange = { v -> onUpdateSettings { it.copy(requireBiometricForPc = v) } },
                        horizontalPadding = 0.dp
                    )
                }

                HorizontalDivider(color = cs.outline.copy(alpha = 0.5f), modifier = Modifier.padding(horizontal = 12.dp))

                // 3.2 AI & Models
                AccordionRow(
                    icon = Icons.Outlined.AutoAwesome,
                    iconTint = cs.primary,
                    title = "AI & Danh mục mô hình",
                    subtitle = "${modelCatalog.models.size} mô hình" +
                        (if (settings.geminiApiKey.isNotBlank()) " · Đã lưu API Key" else " · Chưa có API Key"),
                    expanded = expandedPanel == SettingsPanel.AI_MODELS,
                    onClick = { togglePanel(SettingsPanel.AI_MODELS) }
                ) {
                    Text(
                        text = "Nguồn: ${modelCatalog.source}" +
                            (if (modelCatalog.liveGeminiApiModels.isNotEmpty()) " (+${modelCatalog.liveGeminiApiModels.size} Gemini API)" else ""),
                        style = MaterialTheme.typography.bodySmall,
                        color = AgyColors.ConnectedGreen
                    )
                    OutlinedTextField(
                        value = geminiKey,
                        onValueChange = { geminiKey = it },
                        label = { Text("Gemini API Key (khi tắt PC)") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(
                            onClick = {
                                onUpdateSettings { it.copy(geminiApiKey = geminiKey.trim()) }
                                onCopiedLogs("Đã lưu Gemini API Key.")
                            },
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.weight(1f),
                            contentPadding = PaddingValues(vertical = 8.dp)
                        ) {
                            Text("Lưu Key", fontSize = 12.5.sp)
                        }
                        OutlinedButton(
                            onClick = onRefreshModels,
                            enabled = !isRefreshingModels,
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                        ) {
                            Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(if (isRefreshingModels) "Đang tải…" else "Cập nhật", fontSize = 12.5.sp)
                        }
                    }
                }

                HorizontalDivider(color = cs.outline.copy(alpha = 0.5f), modifier = Modifier.padding(horizontal = 12.dp))

                // 3.3 Storage & Cloud-First Cache
                val usageRatio = (usedMb / limitMb.toDouble()).toFloat().coerceIn(0f, 1f)
                AccordionRow(
                    icon = Icons.Outlined.Storage,
                    iconTint = if (usageRatio > 0.85f) AgyColors.NeedsYouOrange else cs.onSurfaceVariant,
                    title = "Bộ nhớ & Cache cục bộ",
                    subtitle = "${"%.1f".format(usedMb)} / $limitMb MB · ${storageStats.totalCloudFileCount} tệp Drive",
                    expanded = expandedPanel == SettingsPanel.STORAGE,
                    onClick = { togglePanel(SettingsPanel.STORAGE) }
                ) {
                    LinearProgressIndicator(progress = { usageRatio }, modifier = Modifier.fillMaxWidth())
                    Text(
                        text = "Cache: ${storageStats.cachedFileCount} tệp" +
                            (if (storageStats.dirtyFileCount > 0) " · ${storageStats.dirtyFileCount} đang sửa" else "") +
                            (if (storageStats.apkCacheBytes > 0L) " · APK cũ: ${formatMb(storageStats.apkCacheBytes)}" else ""),
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant
                    )
                    CompactSwitchRow(
                        title = "Cloud-First siêu nhẹ (tải theo yêu cầu)",
                        checked = settings.cloudFirstMinimalStorage,
                        onCheckedChange = { v -> onUpdateSettings { it.copy(cloudFirstMinimalStorage = v) } },
                        horizontalPadding = 0.dp
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Giới hạn cache", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                        CompactSegmentRow(
                            options = listOf("10" to "10M", "15" to "15M", "30" to "30M", "50" to "50M"),
                            selected = settings.maxLocalCacheMb.toString(),
                            onSelect = { it.toIntOrNull()?.let(onUpdateCacheBudget) }
                        )
                    }
                    OutlinedButton(
                        onClick = onClearLocalCache,
                        enabled = !isCleaningCache,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(vertical = 8.dp)
                    ) {
                        Icon(Icons.Outlined.Delete, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(if (isCleaningCache) "Đang dọn…" else "Dọn sạch cache (giữ file đang sửa)", fontSize = 12.5.sp)
                    }
                }

                HorizontalDivider(color = cs.outline.copy(alpha = 0.5f), modifier = Modifier.padding(horizontal = 12.dp))

                // 3.4 In-App Updates
                AccordionRow(
                    icon = Icons.Outlined.SystemUpdate,
                    iconTint = if (hasUpdateReady) AgyColors.ConnectedGreen else cs.onSurfaceVariant,
                    title = "Cập nhật ứng dụng",
                    subtitle = when {
                        updateState.status == UpdateStatus.DOWNLOADING -> "Đang tải ${(updateState.downloadProgress * 100).toInt()}%…"
                        hasUpdateReady -> "Có bản mới ${updateState.latestRelease?.tagName}"
                        !updateState.message.isNullOrBlank() -> updateState.message
                        else -> "Phiên bản v${updateState.currentVersion}"
                    },
                    subtitleColor = when {
                        hasUpdateReady -> AgyColors.ConnectedGreen
                        updateState.status == UpdateStatus.ERROR -> AgyColors.NeedsYouOrange
                        else -> cs.onSurfaceVariant
                    },
                    expanded = expandedPanel == SettingsPanel.UPDATES,
                    onClick = { togglePanel(SettingsPanel.UPDATES) }
                ) {
                    if (updateState.status == UpdateStatus.DOWNLOADING) {
                        LinearProgressIndicator(progress = { updateState.downloadProgress }, modifier = Modifier.fillMaxWidth())
                        Text(
                            text = "${(updateState.downloadProgress * 100).toInt()}% (${formatMb(updateState.downloadedBytes)} / ${formatMb(updateState.totalBytes)})",
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.primary
                        )
                    }

                    CompactSwitchRow(
                        title = "Tự kiểm tra khi mở app",
                        checked = settings.autoCheckUpdates,
                        onCheckedChange = { v -> onUpdateSettings { it.copy(autoCheckUpdates = v) } },
                        horizontalPadding = 0.dp
                    )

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
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(vertical = 8.dp)
                        ) {
                            Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(5.dp))
                            Text(if (updateState.status == UpdateStatus.CHECKING) "Đang kiểm tra…" else "Kiểm tra", fontSize = 12.5.sp)
                        }

                        if (hasUpdateReady) {
                            OutlinedButton(
                                onClick = onOpenUpdateDialog,
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                            ) {
                                Icon(Icons.Outlined.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Cập nhật", fontSize = 12.5.sp)
                            }
                        }
                    }

                    Text(
                        text = if (showGithubAdvanced) "Ẩn cấu hình GitHub Repo" else "Cấu hình GitHub Repo / Token…",
                        style = MaterialTheme.typography.labelMedium,
                        color = cs.primary,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable { showGithubAdvanced = !showGithubAdvanced }
                            .padding(vertical = 3.dp)
                    )

                    AnimatedVisibility(visible = showGithubAdvanced) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
                                label = { Text("GitHub Token (repo Private)") },
                                visualTransformation = PasswordVisualTransformation(),
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                }

                HorizontalDivider(color = cs.outline.copy(alpha = 0.5f), modifier = Modifier.padding(horizontal = 12.dp))

                // 3.5 Diagnostic Logs & Telegram Error Reporter
                AccordionRow(
                    icon = Icons.Outlined.BugReport,
                    iconTint = if (errCount > 0) AgyColors.NeedsYouOrange else cs.onSurfaceVariant,
                    title = "Nhật ký & Báo lỗi Telegram",
                    subtitle = if (errCount > 0) "$errCount lỗi · $warnCount cảnh báo · ${logEntries.size} dòng" else "Không có lỗi · ${logEntries.size} dòng",
                    subtitleColor = if (errCount > 0) AgyColors.NeedsYouOrange else cs.onSurfaceVariant,
                    expanded = expandedPanel == SettingsPanel.LOGS,
                    onClick = { togglePanel(SettingsPanel.LOGS) }
                ) {
                    val displayedLogs = remember(logEntries, logErrorsOnly) {
                        val base = if (logErrorsOnly) {
                            logEntries.filter { it.level == "ERROR" || it.level == "CRASH" || it.level == "WARN" }
                        } else logEntries
                        base.takeLast(80).reversed()
                    }
                    val tsFmt = remember { SimpleDateFormat("HH:mm:ss", Locale.US) }

                    CompactSegmentRow(
                        options = listOf("err" to "Lỗi & Crash ($errCount)", "all" to "Tất cả (${logEntries.size})"),
                        selected = if (logErrorsOnly) "err" else "all",
                        onSelect = { logErrorsOnly = it == "err" }
                    )

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 90.dp, max = 160.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color(0xFF0A0C10))
                            .border(1.dp, cs.outline, RoundedCornerShape(10.dp))
                            .verticalScroll(rememberScrollState())
                            .padding(8.dp)
                    ) {
                        if (displayedLogs.isEmpty()) {
                            Text(
                                text = if (logErrorsOnly) "✓ Chưa ghi nhận lỗi hoặc crash nào." else "Chưa có dòng nhật ký nào.",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                color = cs.onSurfaceVariant
                            )
                        } else {
                            SelectionContainer {
                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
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
                                            fontSize = 10.5.sp,
                                            lineHeight = 14.sp,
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

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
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
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(vertical = 8.dp)
                        ) {
                            Icon(Icons.AutoMirrored.Outlined.Send, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(5.dp))
                            Text(if (isSendingLogsTelegram) "Đang gửi…" else "Gửi Telegram", fontSize = 12.5.sp)
                        }
                        OutlinedButton(
                            onClick = {
                                val (txt, _, _) = AppLogger.buildBundledText(logErrorsOnly)
                                clipboard.setText(AnnotatedString(txt))
                                onCopiedLogs("Đã sao chép toàn bộ log!")
                            },
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
                        ) {
                            Icon(Icons.Outlined.ContentCopy, contentDescription = "Copy", modifier = Modifier.size(15.dp))
                        }
                        OutlinedButton(
                            onClick = onClearAppLogs,
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
                        ) {
                            Icon(Icons.Outlined.Delete, contentDescription = "Xóa", modifier = Modifier.size(15.dp))
                        }
                    }

                    Text(
                        text = if (showTelegramAdvanced) "Ẩn Bot Token / Chat ID riêng" else "Cấu hình Telegram Bot riêng (khi tắt PC)…",
                        style = MaterialTheme.typography.labelMedium,
                        color = cs.primary,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable { showTelegramAdvanced = !showTelegramAdvanced }
                            .padding(vertical = 3.dp)
                    )

                    AnimatedVisibility(visible = showTelegramAdvanced) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = telegramBotToken,
                                onValueChange = { telegramBotToken = it },
                                label = { Text("Telegram Bot Token") },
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
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 7.dp)
                            ) {
                                Text("Lưu Telegram", fontSize = 12.5.sp)
                            }
                        }
                    }
                }
            }

            // 4. Compact Official Web Shortcut Row
            SettingsGroupBox {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(onClick = onOpenOfficialWeb)
                        .padding(horizontal = 12.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        Icons.Outlined.OpenInBrowser,
                        contentDescription = null,
                        tint = cs.onSurfaceVariant,
                        modifier = Modifier.size(19.dp)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Antigravity Web chính thức", style = MaterialTheme.typography.bodyMedium)
                        Text("antigravity.google.com", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                    }
                    Icon(
                        Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                        contentDescription = null,
                        tint = cs.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            Spacer(Modifier.height(16.dp))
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
private fun SettingsSectionLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 0.6.sp,
        modifier = Modifier.padding(start = 6.dp, top = 2.dp)
    )
}

@Composable
private fun SettingsGroupBox(content: @Composable () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(cs.surface)
            .border(1.dp, cs.outline, RoundedCornerShape(14.dp))
    ) {
        content()
    }
}

@Composable
private fun AccordionRow(
    icon: ImageVector,
    iconTint: Color,
    title: String,
    subtitle: String,
    subtitleColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    expanded: Boolean,
    onClick: () -> Unit,
    content: @Composable () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(icon, contentDescription = null, tint = iconTint, modifier = Modifier.size(19.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = subtitleColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Icon(
                imageVector = if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                contentDescription = null,
                tint = cs.onSurfaceVariant,
                modifier = Modifier.size(18.dp)
            )
        }
        AnimatedVisibility(visible = expanded) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                content()
            }
        }
    }
}

@Composable
private fun CompactSwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    horizontalPadding: androidx.compose.ui.unit.Dp = 12.dp
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(horizontal = horizontalPadding, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.scale(0.84f)
        )
    }
}

@Composable
private fun CompactSegmentRow(
    options: List<Pair<String, String>>,
    selected: String,
    onSelect: (String) -> Unit
) {
    val cs = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(cs.background)
            .border(1.dp, cs.outline, RoundedCornerShape(10.dp))
            .horizontalScroll(rememberScrollState())
            .padding(2.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        options.forEach { (value, label) ->
            val isSelected = selected == value
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (isSelected) cs.primary.copy(alpha = 0.2f) else Color.Transparent)
                    .clickable { onSelect(value) }
                    .padding(horizontal = 8.dp, vertical = 5.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (isSelected) cs.primary else cs.onSurfaceVariant,
                    maxLines = 1
                )
            }
        }
    }
}
