package com.antigravity.control.ui.screens

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.Computer
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material.icons.outlined.Widgets
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.TextButton
import androidx.compose.ui.platform.LocalClipboardManager
import com.antigravity.control.data.model.RemoteQuotaSwitchSession
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.antigravity.control.data.model.AppSettings
import com.antigravity.control.data.model.DiscoveredQuotaHost
import com.antigravity.control.data.model.QuotaAccount
import com.antigravity.control.data.model.QuotaBucket
import com.antigravity.control.data.quota.QuotaRepository
import com.antigravity.control.ui.theme.AgyColors

@Composable
fun QuotaScreen(
    accounts: List<QuotaAccount>,
    settings: AppSettings,
    isRefreshing: Boolean,
    switchingEmail: String? = null,
    remoteSwitchSession: RemoteQuotaSwitchSession? = null,
    isScanningLaptops: Boolean,
    discoveredHosts: List<DiscoveredQuotaHost>,
    onRefreshAll: () -> Unit,
    onSwitchAccount: (String) -> Unit = {},
    onOpenRemoteAuthUrl: (String) -> Unit = {},
    onSubmitRemoteAuthCode: (String) -> Unit = {},
    onCancelRemoteSwitch: () -> Unit = {},
    onChangeRefreshInterval: (Int) -> Unit = {},
    onScanLaptops: () -> Unit,
    onSyncFromHost: (host: String, port: Int) -> Unit,
    onSyncFromDrive: () -> Unit,
    onWebQuotaCaptured: (String) -> Unit,
    onRemoveAccount: (String) -> Unit,
    onTogglePinNotification: (Boolean) -> Unit,
    onToggleShowClaude: (Boolean) -> Unit,
    onBack: () -> Unit,
    showBackButton: Boolean = true
) {
    val cs = MaterialTheme.colorScheme
    var selectedTab by remember { mutableIntStateOf(0) }
    val tabs = listOf("Hạn mức (${accounts.size})", "Đồng bộ PC", "Đăng nhập Web")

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
            Column(modifier = Modifier.weight(1f)) {
                Text("⚡ Antigravity Quota", style = MaterialTheme.typography.titleMedium)
                Text(
                    text = "Theo dõi Gemini Weekly & 5h đa tài khoản · Widget & Ghim thông báo",
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            IconButton(onClick = onRefreshAll, enabled = !isRefreshing) {
                if (isRefreshing) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                } else {
                    Icon(Icons.Outlined.Refresh, contentDescription = "Làm mới", tint = cs.primary)
                }
            }
        }

        TabRow(
            selectedTabIndex = selectedTab,
            containerColor = cs.surface,
            contentColor = cs.primary
        ) {
            tabs.forEachIndexed { idx, title ->
                Tab(
                    selected = selectedTab == idx,
                    onClick = { selectedTab = idx },
                    text = { Text(title, maxLines = 1, fontSize = 12.5.sp) }
                )
            }
        }

        when (selectedTab) {
            0 -> QuotaAccountsTab(
                accounts = accounts,
                settings = settings,
                switchingEmail = switchingEmail,
                onRefreshAll = onRefreshAll,
                onSwitchAccount = onSwitchAccount,
                onChangeRefreshInterval = onChangeRefreshInterval,
                onSyncFromDrive = onSyncFromDrive,
                onGoToSyncTab = { selectedTab = 1 },
                onRemoveAccount = onRemoveAccount,
                onTogglePinNotification = onTogglePinNotification,
                onToggleShowClaude = onToggleShowClaude
            )
            1 -> QuotaSyncPcTab(
                settings = settings,
                isScanning = isScanningLaptops,
                discoveredHosts = discoveredHosts,
                onScanLaptops = onScanLaptops,
                onSyncFromHost = onSyncFromHost,
                onSyncFromDrive = onSyncFromDrive
            )
            2 -> QuotaStandaloneWebTab(onWebQuotaCaptured = onWebQuotaCaptured)
        }
    }

    if (remoteSwitchSession != null) {
        RemoteAccountSwitchDialog(
            session = remoteSwitchSession,
            onOpenBrowser = { onOpenRemoteAuthUrl(remoteSwitchSession.authUrl) },
            onSubmitCode = onSubmitRemoteAuthCode,
            onCancel = onCancelRemoteSwitch
        )
    }
}

@Composable
private fun RemoteAccountSwitchDialog(
    session: RemoteQuotaSwitchSession,
    onOpenBrowser: () -> Unit,
    onSubmitCode: (String) -> Unit,
    onCancel: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val clipboard = LocalClipboardManager.current
    var codeText by remember(session.sessionId) { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = { if (!session.isSubmittingCode) onCancel() },
        title = {
            Text(
                text = "Đổi tài khoản từ xa (không cần RDP)",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Tài khoản đích: ${session.targetEmail}",
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.SemiBold,
                    color = cs.primary
                )
                Text(
                    text = "1. Trên trình duyệt Chrome điện thoại, chọn đúng tài khoản và bấm Đăng nhập.\n2. Copy mã xác nhận Google hiển thị.\n3. Dán mã vào ô bên dưới để PC hoàn tất đổi tài khoản.",
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onOpenBrowser, modifier = Modifier.weight(1f)) {
                        Text("Mở lại Chrome", maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = {
                            val clip = clipboard.getText()?.text?.trim().orEmpty()
                            if (clip.isNotBlank()) codeText = clip
                        }
                    ) {
                        Text("Dán nhanh", maxLines = 1)
                    }
                }
                OutlinedTextField(
                    value = codeText,
                    onValueChange = { codeText = it },
                    label = { Text("Mã xác nhận từ Google") },
                    singleLine = true,
                    enabled = !session.isSubmittingCode,
                    modifier = Modifier.fillMaxWidth()
                )
                if (!session.errorMessage.isNullOrBlank()) {
                    Text(
                        text = "⚠ ${session.errorMessage}",
                        style = MaterialTheme.typography.bodySmall,
                        color = AgyColors.DangerRed
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onSubmitCode(codeText) },
                enabled = codeText.isNotBlank() && !session.isSubmittingCode
            ) {
                if (session.isSubmittingCode) {
                    CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = Color.White)
                    Spacer(Modifier.width(6.dp))
                }
                Text(if (session.isSubmittingCode) "Đang xác nhận…" else "Hoàn tất đổi")
            }
        },
        dismissButton = {
            TextButton(onClick = onCancel, enabled = !session.isSubmittingCode) {
                Text("Hủy")
            }
        }
    )
}

@Composable
private fun QuotaAccountsTab(
    accounts: List<QuotaAccount>,
    settings: AppSettings,
    switchingEmail: String?,
    onRefreshAll: () -> Unit,
    onSwitchAccount: (String) -> Unit,
    onChangeRefreshInterval: (Int) -> Unit,
    onSyncFromDrive: () -> Unit,
    onGoToSyncTab: () -> Unit,
    onRemoveAccount: (String) -> Unit,
    onTogglePinNotification: (Boolean) -> Unit,
    onToggleShowClaude: (Boolean) -> Unit
) {
    val cs = MaterialTheme.colorScheme
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1000L)
            nowMs = System.currentTimeMillis()
        }
    }
    val intervalOptions = listOf(
        30 to "30s",
        60 to "1p",
        120 to "2p",
        300 to "5p",
        600 to "10p",
        900 to "15p",
        1800 to "30p"
    )

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Controls card: Refresh Interval + Pinned Notification + Show Claude
        item(key = "quota_controls_card") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(cs.surface)
                    .border(1.dp, cs.outline, RoundedCornerShape(16.dp))
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // Configurable Quota refresh interval (2-way synced with PC!)
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Outlined.Schedule, contentDescription = null, tint = cs.primary, modifier = Modifier.size(17.dp))
                        Text("Thời gian tự làm mới Quota (PC ↔ Android)", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                    }
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        intervalOptions.forEach { (sec, label) ->
                            val selected = settings.quotaRefreshIntervalSeconds == sec
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(9.dp))
                                    .background(if (selected) cs.primary else cs.surfaceVariant)
                                    .border(1.dp, if (selected) cs.primary else cs.outline, RoundedCornerShape(9.dp))
                                    .clickable { onChangeRefreshInterval(sec) }
                                    .padding(horizontal = 11.dp, vertical = 6.dp)
                            ) {
                                Text(
                                    text = label,
                                    fontSize = 12.sp,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                    color = if (selected) Color.White else cs.onSurface
                                )
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.weight(1f)) {
                        Icon(Icons.Outlined.NotificationsActive, contentDescription = null, tint = cs.primary, modifier = Modifier.size(19.dp))
                        Column {
                            Text("Ghim thanh thông báo", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                            Text("Hiển thị liên tục Gemini 5h & Weekly kèm nút Làm mới", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                        }
                    }
                    Switch(checked = settings.pinQuotaNotification, onCheckedChange = onTogglePinNotification)
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Hiển thị thêm Claude / GPT", style = MaterialTheme.typography.bodyMedium)
                    Switch(checked = settings.showClaudeQuota, onCheckedChange = onToggleShowClaude)
                }

                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Outlined.Widgets, contentDescription = null, tint = AgyColors.ConnectedGreen, modifier = Modifier.size(17.dp))
                    Text(
                        text = "Widget màn hình chính: Nhấn giữ màn hình chính → Tiện ích → Antigravity Quota.",
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant
                    )
                }
            }
        }

        if (accounts.isEmpty()) {
            item(key = "quota_empty_card") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(cs.surface)
                        .border(1.dp, cs.outline, RoundedCornerShape(16.dp))
                        .padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("Chưa có tài khoản Quota nào", style = MaterialTheme.typography.titleMedium)
                    Text(
                        text = "Lấy toàn bộ tài khoản từ Antigravity Control Support trên Windows qua Wi-Fi, kéo từ Google Drive khi tắt PC, hoặc đăng nhập trực tiếp tại tab Đăng nhập Web.",
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = onGoToSyncTab, shape = RoundedCornerShape(12.dp)) {
                            Text("Đồng bộ PC / Tự tìm Laptop")
                        }
                        OutlinedButton(onClick = onSyncFromDrive, shape = RoundedCornerShape(12.dp)) {
                            Text("Tải từ Drive")
                        }
                    }
                }
            }
        } else {
            itemsIndexed(accounts, key = { idx, acc -> "quota_${acc.id}_$idx" }) { _, acc ->
                QuotaAccountCard(
                    account = acc,
                    nowMs = nowMs,
                    showClaude = settings.showClaudeQuota,
                    isSwitchingThis = switchingEmail != null && switchingEmail.equals(acc.email, ignoreCase = true),
                    isAnySwitching = switchingEmail != null,
                    onSwitch = { onSwitchAccount(acc.email) },
                    onRemove = { onRemoveAccount(acc.id) }
                )
            }

            item(key = "quota_actions_footer") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(onClick = onRefreshAll, modifier = Modifier.weight(1f), shape = RoundedCornerShape(12.dp)) {
                        Icon(Icons.Outlined.Refresh, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("Làm mới hạn mức")
                    }
                    OutlinedButton(onClick = onSyncFromDrive, shape = RoundedCornerShape(12.dp)) {
                        Icon(Icons.Outlined.CloudDownload, contentDescription = null)
                        Spacer(Modifier.width(4.dp))
                        Text("Drive")
                    }
                }
            }
        }
    }
}

@Composable
private fun QuotaAccountCard(
    account: QuotaAccount,
    nowMs: Long,
    showClaude: Boolean,
    isSwitchingThis: Boolean,
    isAnySwitching: Boolean,
    onSwitch: () -> Unit,
    onRemove: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(if (account.isActive) AgyColors.ConnectedGreen.copy(alpha = 0.08f) else cs.surface)
            .border(
                width = if (account.isActive) 1.4.dp else 1.dp,
                color = if (account.isActive) AgyColors.ConnectedGreen.copy(alpha = 0.7f) else cs.outline,
                shape = RoundedCornerShape(16.dp)
            )
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(9.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(modifier = Modifier.weight(1f)) {
                Text(account.email, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 3.dp)) {
                    if (account.isActive) {
                        SmallTag("● LIVE · Đang dùng", AgyColors.ConnectedGreen)
                    }
                    if (!account.plan.isNullOrBlank()) {
                        SmallTag(account.plan, cs.primary)
                    }
                    if (account.needsRelogin) {
                        SmallTag("Cần đăng nhập lại trên PC", AgyColors.NeedsYouOrange)
                    }
                }
            }

            if (!account.isActive) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (isAnySwitching) cs.surfaceVariant else cs.primary)
                        .clickable(enabled = !isAnySwitching, onClick = onSwitch)
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (isSwitchingThis) {
                        CircularProgressIndicator(modifier = Modifier.size(13.dp), strokeWidth = 2.dp, color = Color.White)
                        Text("Đang đổi…", color = Color.White, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                    } else {
                        Icon(Icons.Outlined.SwapHoriz, contentDescription = "Đổi nhanh tài khoản", tint = Color.White, modifier = Modifier.size(15.dp))
                        Text("Đổi nhanh", color = Color.White, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }

            IconButton(onClick = onRemove, modifier = Modifier.size(32.dp)) {
                Icon(Icons.Outlined.Delete, contentDescription = "Xóa", tint = cs.onSurfaceVariant, modifier = Modifier.size(18.dp))
            }
        }

        account.geminiWeekly?.let { QuotaMetricBar("Gemini Weekly Limit", it, nowMs) }
        account.gemini5h?.let { QuotaMetricBar("Gemini 5-Hour Limit", it, nowMs) }
        if (showClaude) {
            account.claudeWeekly?.let { QuotaMetricBar("Claude / GPT Weekly", it, nowMs) }
            account.claude5h?.let { QuotaMetricBar("Claude / GPT 5h", it, nowMs) }
        }
    }
}

@Composable
private fun QuotaMetricBar(label: String, bucket: QuotaBucket, nowMs: Long) {
    val cs = MaterialTheme.colorScheme
    val color = when {
        bucket.percentLeft >= 50 -> AgyColors.ConnectedGreen
        bucket.percentLeft >= 20 -> AgyColors.NeedsYouOrange
        else -> AgyColors.DangerRed
    }
    val countdown = QuotaRepository.formatLiveCountdown(bucket.resetIso, bucket.resetText, nowMs)

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("${bucket.percentLeft}%", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold, color = color)
                if (countdown.isNotBlank()) {
                    Text("($countdown)", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                }
            }
        }
        LinearProgressIndicator(
            progress = { bucket.percentLeft / 100f },
            color = color,
            trackColor = cs.background,
            modifier = Modifier
                .fillMaxWidth()
                .height(7.dp)
                .clip(RoundedCornerShape(99.dp))
        )
    }
}

@Composable
private fun SmallTag(text: String, tint: Color) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(tint.copy(alpha = 0.16f))
            .padding(horizontal = 7.dp, vertical = 2.dp)
    ) {
        Text(text, color = tint, fontSize = 10.5.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun QuotaSyncPcTab(
    settings: AppSettings,
    isScanning: Boolean,
    discoveredHosts: List<DiscoveredQuotaHost>,
    onScanLaptops: () -> Unit,
    onSyncFromHost: (String, Int) -> Unit,
    onSyncFromDrive: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    var manualHost by remember(settings.lastQuotaPcHost) {
        mutableStateOf(settings.lastQuotaPcHost.ifBlank { settings.pairedComputers.firstOrNull()?.lanHost ?: "192.168.1." })
    }
    var manualPort by remember(settings.lastQuotaPcPort) { mutableStateOf(settings.lastQuotaPcPort.toString()) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(cs.surface)
                    .border(1.dp, cs.outline, RoundedCornerShape(16.dp))
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("Tự tìm Laptop trên Wi-Fi", style = MaterialTheme.typography.titleMedium, color = cs.primary)
                Text(
                    "Tự quét mạng nội bộ cả cổng 4810 (Antigravity Control Support) và cổng 47822 (Antigravity Quota cũ) để lấy toàn bộ tài khoản.",
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant
                )
                Button(
                    onClick = onScanLaptops,
                    enabled = !isScanning,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    if (isScanning) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = Color.White)
                        Spacer(Modifier.width(8.dp))
                        Text("Đang quét mạng Wi-Fi…")
                    } else {
                        Icon(Icons.Outlined.Search, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("Tự tìm Laptop")
                    }
                }

                OutlinedButton(
                    onClick = onSyncFromDrive,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(Icons.Outlined.CloudDownload, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("Đồng bộ Quota qua Google Drive (khi PC tắt / 4G)")
                }
            }
        }

        if (discoveredHosts.isNotEmpty()) {
            item {
                Text("Máy tính tìm thấy (${discoveredHosts.size})", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
            }
            items(discoveredHosts) { h ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(cs.surface)
                        .border(1.dp, cs.outline, RoundedCornerShape(14.dp))
                        .clickable { onSyncFromHost(h.host, h.port) }
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Outlined.Computer, contentDescription = null, tint = AgyColors.ConnectedGreen)
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(h.deviceName, fontWeight = FontWeight.SemiBold)
                        Text("${h.host}:${h.port} · ${h.accountCount} tài khoản", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                    }
                    Text("Đồng bộ", color = cs.primary, fontWeight = FontWeight.SemiBold)
                }
            }
        }

        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(cs.surface)
                    .border(1.dp, cs.outline, RoundedCornerShape(16.dp))
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("Kết nối IP thủ công (LAN / Tailscale)", style = MaterialTheme.typography.titleMedium)
                OutlinedTextField(
                    value = manualHost,
                    onValueChange = { manualHost = it },
                    label = { Text("Địa chỉ IP PC (LAN hoặc Tailscale 100.x.y.z)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = manualPort,
                    onValueChange = { manualPort = it },
                    label = { Text("Cổng (4810 hoặc 47822)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Button(
                    onClick = { onSyncFromHost(manualHost.trim(), manualPort.toIntOrNull() ?: 4810) },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("Lấy dữ liệu Quota từ IP này")
                }
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun QuotaStandaloneWebTab(
    onWebQuotaCaptured: (String) -> Unit
) {
    val cs = MaterialTheme.colorScheme
    var webViewRef by remember { mutableStateOf<WebView?>(null) }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(cs.surface)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "Mở View Usage trên antigravity.google.com rồi bấm Đọc Quota",
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
                modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.width(8.dp))
            Button(
                onClick = {
                    webViewRef?.evaluateJavascript(QuotaRepository.ANDROID_WEBVIEW_EXTRACTOR_JS) { raw ->
                        if (!raw.isNullOrBlank() && raw != "null") {
                            // WebView evaluateJavascript returns JSON-escaped string
                            val unescaped = raw.trim().removeSurrounding("\"")
                                .replace("\\\"", "\"")
                                .replace("\\\\", "\\")
                            onWebQuotaCaptured(unescaped)
                        }
                    }
                },
                shape = RoundedCornerShape(10.dp)
            ) {
                Text("Đọc Quota")
            }
        }

        AndroidView(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            factory = { ctx ->
                CookieManager.getInstance().setAcceptCookie(true)
                WebView(ctx).apply {
                    CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    webViewClient = object : WebViewClient() {
                        override fun onPageFinished(view: WebView?, url: String?) {
                            if (url != null && url.contains("antigravity.google")) {
                                view?.postDelayed({
                                    view.evaluateJavascript(QuotaRepository.ANDROID_WEBVIEW_EXTRACTOR_JS) { raw ->
                                        if (!raw.isNullOrBlank() && raw != "null") {
                                            val unescaped = raw.trim().removeSurrounding("\"")
                                                .replace("\\\"", "\"")
                                                .replace("\\\\", "\\")
                                            onWebQuotaCaptured(unescaped)
                                        }
                                    }
                                }, 3500)
                            }
                        }
                    }
                    loadUrl("https://antigravity.google.com/")
                    webViewRef = this
                }
            }
        )
    }
}
