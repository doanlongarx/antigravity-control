package com.antigravity.control.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.InstallMobile
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.antigravity.control.data.model.UpdateState
import com.antigravity.control.data.model.UpdateStatus
import com.antigravity.control.ui.theme.AgyColors

@Composable
fun UpdateDialog(
    state: UpdateState,
    onDownloadAndInstall: () -> Unit,
    onInstallDownloaded: () -> Unit,
    onCancelDownload: () -> Unit,
    onDismiss: () -> Unit
) {
    val release = state.latestRelease ?: return
    val cs = MaterialTheme.colorScheme

    AlertDialog(
        onDismissRequest = {
            if (state.status != UpdateStatus.DOWNLOADING) onDismiss()
        },
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Outlined.InstallMobile, contentDescription = null, tint = cs.primary)
                Text("Cập nhật ${release.tagName}", style = MaterialTheme.typography.titleMedium)
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Phiên bản hiện tại: v${state.currentVersion} → Mới: ${release.tagName}",
                    style = MaterialTheme.typography.bodySmall,
                    color = AgyColors.ConnectedGreen,
                    fontWeight = FontWeight.Medium
                )
                if (release.apkSizeBytes > 0) {
                    Text(
                        text = "Tệp cài đặt: ${release.apkName} (${formatMb(release.apkSizeBytes)})",
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant
                    )
                }

                if (release.changelog.isNotBlank()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 180.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(cs.background)
                            .border(1.dp, cs.outline, RoundedCornerShape(12.dp))
                            .verticalScroll(rememberScrollState())
                            .padding(10.dp)
                    ) {
                        Text(release.changelog, style = MaterialTheme.typography.bodySmall, color = cs.onSurface)
                    }
                }

                when (state.status) {
                    UpdateStatus.DOWNLOADING -> {
                        val pct = (state.downloadProgress * 100).toInt()
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            LinearProgressIndicator(
                                progress = { state.downloadProgress },
                                modifier = Modifier.fillMaxWidth()
                            )
                            Text(
                                text = "Đang tải $pct% (${formatMb(state.downloadedBytes)} / ${formatMb(state.totalBytes)})",
                                style = MaterialTheme.typography.bodySmall,
                                color = cs.primary
                            )
                        }
                    }

                    UpdateStatus.NEEDS_INSTALL_PERMISSION -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Outlined.Security, contentDescription = null, tint = AgyColors.NeedsYouOrange)
                            Text(
                                text = "Hãy bật \"Cho phép từ nguồn này\" trong Cài đặt Android rồi quay lại bấm Cài đặt ngay.",
                                style = MaterialTheme.typography.bodySmall,
                                color = AgyColors.NeedsYouOrange
                            )
                        }
                    }

                    UpdateStatus.ERROR -> {
                        Text(
                            text = state.message ?: "Đã xảy ra lỗi khi cập nhật.",
                            style = MaterialTheme.typography.bodySmall,
                            color = AgyColors.DangerRed
                        )
                    }

                    else -> Unit
                }
            }
        },
        confirmButton = {
            when (state.status) {
                UpdateStatus.DOWNLOADING -> {
                    TextButton(onClick = onCancelDownload) { Text("Hủy tải") }
                }
                UpdateStatus.NEEDS_INSTALL_PERMISSION, UpdateStatus.READY_TO_INSTALL -> {
                    Button(onClick = onInstallDownloaded) {
                        Icon(Icons.Outlined.InstallMobile, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("Cài đặt ngay")
                    }
                }
                else -> {
                    Button(onClick = onDownloadAndInstall) {
                        Icon(Icons.Outlined.Download, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("Tải & Cài đặt")
                    }
                }
            }
        },
        dismissButton = {
            if (state.status != UpdateStatus.DOWNLOADING) {
                TextButton(onClick = onDismiss) { Text("Để sau") }
            }
        }
    )
}

fun formatMb(bytes: Long): String {
    if (bytes <= 0L) return "0 MB"
    val mb = bytes.toDouble() / (1024.0 * 1024.0)
    return "%.1f MB".format(mb)
}
