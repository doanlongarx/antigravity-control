package com.antigravity.control.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.Computer
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.antigravity.control.data.model.PairedComputer
import com.antigravity.control.ui.theme.AgyColors

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DevicesBottomSheet(
    selectedDeviceId: String, // "all", "cloud-drive", or PC id
    isDriveSignedIn: Boolean,
    driveEmail: String,
    pairedComputers: List<PairedComputer>,
    onSelectDevice: (String) -> Unit,
    onConnectComputer: () -> Unit,
    onRefreshDevices: () -> Unit,
    onDismiss: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    var query by remember { mutableStateOf("") }

    val filteredPcs = pairedComputers.filter {
        query.isBlank() || it.name.contains(query, ignoreCase = true) || it.lanHost.contains(query)
    }
    val onlinePcs = filteredPcs.filter { it.isOnline }
    val offlinePcs = filteredPcs.filter { !it.isOnline }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = cs.surface,
        contentColor = cs.onSurface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onRefreshDevices) {
                    Icon(Icons.Outlined.Refresh, contentDescription = "Làm mới", tint = cs.onSurfaceVariant)
                }
                Text(
                    text = "Thiết bị",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center
                )
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(cs.surfaceVariant)
                ) {
                    Icon(Icons.Outlined.Close, contentDescription = "Đóng", modifier = Modifier.size(18.dp))
                }
            }

            // Search bar
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("Tìm thiết bị…") },
                leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    unfocusedBorderColor = cs.outline,
                    focusedBorderColor = cs.primary,
                    unfocusedContainerColor = cs.background,
                    focusedContainerColor = cs.background
                ),
                modifier = Modifier.fillMaxWidth()
            )

            // Primary Group: All devices + Cloud Google Drive
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(cs.surfaceVariant.copy(alpha = 0.55f))
                    .border(1.dp, cs.outline, RoundedCornerShape(16.dp))
            ) {
                DeviceRow(
                    icon = Icons.Outlined.Devices,
                    title = "Tự động · Ưu tiên PC Online (Mặc định)",
                    subtitle = "LAN/Wi-Fi → Internet (DUO/RDP) → Dự phòng Cloud khi PC tắt",
                    statusColor = if (onlinePcs.isNotEmpty()) AgyColors.ConnectedGreen else null,
                    selected = selectedDeviceId == "all",
                    onClick = { onSelectDevice("all"); onDismiss() }
                )
                HorizontalDivider(color = cs.outline.copy(alpha = 0.6f))
                DeviceRow(
                    icon = Icons.Outlined.Cloud,
                    title = "Cloud · Backup (Chỉ dùng khi PC tắt)",
                    subtitle = if (isDriveSignedIn) {
                        "• Phương án cuối ($driveEmail) · Đẩy Drive / GitHub CI khi PC offline"
                    } else {
                        "• Chế độ cục bộ · Đăng nhập Drive để sao lưu khi PC tắt"
                    },
                    statusColor = if (isDriveSignedIn) AgyColors.NeedsYouOrange else cs.onSurfaceVariant,
                    selected = selectedDeviceId == "cloud-drive",
                    onClick = { onSelectDevice("cloud-drive"); onDismiss() }
                )
            }

            if (onlinePcs.isNotEmpty()) {
                Text(
                    text = "Trực tuyến (Desktop Bridge)",
                    style = MaterialTheme.typography.labelMedium,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.padding(start = 4.dp, top = 4.dp)
                )
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(cs.surfaceVariant.copy(alpha = 0.55f))
                        .border(1.dp, cs.outline, RoundedCornerShape(16.dp))
                ) {
                    onlinePcs.forEachIndexed { idx, pc ->
                        val transport = when {
                            pc.isInternetTunnelActive -> "Internet Tunnel (DUO/WSS)"
                            pc.isTailscaleActive -> "VPN (Tailscale)"
                            pc.isDuoRelayActive -> "DUO Internet Relay (AES-256)"
                            else -> "LAN / Wi-Fi Trực tiếp"
                        }
                        val ideTag = if (pc.nativeWindowOpen) " · Antigravity zin" else ""
                        val verNote = pc.windowsAppVersion?.let { " · Win v$it" } ?: ""
                        val needsWinUpdate = pc.protocolVersion < com.antigravity.control.BuildConfig.PROTOCOL_VERSION && !pc.isDuoRelayActive
                        DeviceRow(
                            icon = Icons.Outlined.Computer,
                            title = pc.name,
                            subtitle = if (needsWinUpdate) {
                                "• $transport · Cần cập nhật Antigravity Control Support trên Windows"
                            } else {
                                "• Trực tuyến · $transport$ideTag$verNote"
                            },
                            statusColor = if (needsWinUpdate) AgyColors.NeedsYouOrange else AgyColors.ConnectedGreen,
                            selected = selectedDeviceId == pc.id,
                            onClick = { onSelectDevice(pc.id); onDismiss() }
                        )
                        if (idx < onlinePcs.lastIndex) {
                            HorizontalDivider(color = cs.outline.copy(alpha = 0.6f))
                        }
                    }
                }
            }

            if (offlinePcs.isNotEmpty()) {
                Text(
                    text = "Ngoại tuyến (Dùng Cloud Drive khi PC tắt)",
                    style = MaterialTheme.typography.labelMedium,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.padding(start = 4.dp, top = 4.dp)
                )
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(cs.surfaceVariant.copy(alpha = 0.35f))
                        .border(1.dp, cs.outline.copy(alpha = 0.7f), RoundedCornerShape(16.dp))
                ) {
                    offlinePcs.forEachIndexed { idx, pc ->
                        DeviceRow(
                            icon = Icons.Outlined.Computer,
                            title = pc.name,
                            subtitle = "• Ngoại tuyến · ${pc.lanHost}:${pc.port}",
                            statusColor = cs.onSurfaceVariant,
                            selected = selectedDeviceId == pc.id,
                            onClick = { onSelectDevice(pc.id); onDismiss() }
                        )
                        if (idx < offlinePcs.lastIndex) {
                            HorizontalDivider(color = cs.outline.copy(alpha = 0.5f))
                        }
                    }
                }
            }

            // Connect a computer button (matches official Android screenshot!)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(cs.surfaceVariant.copy(alpha = 0.55f))
                    .border(1.dp, cs.outline, RoundedCornerShape(14.dp))
                    .clickable {
                        onDismiss()
                        onConnectComputer()
                    }
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Outlined.Add, contentDescription = null, tint = cs.primary)
                Spacer(Modifier.width(12.dp))
                Text(
                    text = "Kết nối máy tính (Quét QR / LAN / Tailscale)…",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = cs.primary
                )
            }
        }
    }
}

@Composable
private fun DeviceRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    statusColor: androidx.compose.ui.graphics.Color?,
    selected: Boolean,
    onClick: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(if (selected) cs.primary.copy(alpha = 0.18f) else cs.background),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                icon,
                contentDescription = null,
                tint = if (selected) cs.primary else cs.onSurfaceVariant,
                modifier = Modifier.size(20.dp)
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(2.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = statusColor ?: cs.onSurfaceVariant
            )
        }
        if (selected) {
            Icon(Icons.Outlined.Check, contentDescription = "Đã chọn", tint = cs.primary)
        }
    }
}
