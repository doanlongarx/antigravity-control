package com.antigravity.control.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccountCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CloudDone
import androidx.compose.material.icons.outlined.CloudSync
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Logout
import androidx.compose.material.icons.outlined.OpenInBrowser
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.antigravity.control.data.model.AppSettings
import com.antigravity.control.data.model.LogoStyle
import com.antigravity.control.ui.components.AccountInitialAvatar
import com.antigravity.control.ui.components.AntigravityLogoMark
import com.antigravity.control.ui.components.GoogleGMark
import com.antigravity.control.ui.components.GoogleSignInPillButton
import com.antigravity.control.ui.theme.AgyColors

@Composable
fun GoogleSignInScreen(
    settings: AppSettings,
    isSigningIn: Boolean,
    onSignInWithGoogle: () -> Unit,
    onOpenGoogleAccountChooserWeb: () -> Unit,
    onPickDeviceGoogleAccount: () -> Unit,
    onSaveOAuthConfigAndSignIn: (clientId: String, clientSecret: String, redirectMode: String) -> Unit,
    onOpenCloudConsole: () -> Unit,
    onScanQrFromPc: () -> Unit,
    onSyncDriveNow: () -> Unit,
    onSignOut: () -> Unit,
    onClose: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val logoStyle = runCatching { LogoStyle.valueOf(settings.logoStyle) }.getOrDefault(LogoStyle.FULL_COLOR)

    var showOAuthConfig by remember { mutableStateOf(false) }
    var clientId by remember(settings.googleClientId) { mutableStateOf(settings.googleClientId) }
    var clientSecret by remember(settings.googleClientSecret) { mutableStateOf(settings.googleClientSecret) }
    var redirectMode by remember(settings.oauthRedirectMode) { mutableStateOf(settings.oauthRedirectMode) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(cs.background)
            .padding(horizontal = 20.dp)
            .verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // Top Close / Skip Row (matching clean dark sign-in dialog UX)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 12.dp),
            horizontalArrangement = Arrangement.End
        ) {
            IconButton(onClick = onClose) {
                Icon(Icons.Outlined.Close, contentDescription = "Đóng", tint = cs.onSurfaceVariant)
            }
        }

        Spacer(Modifier.height(10.dp))

        AntigravityLogoMark(style = logoStyle, size = 56.dp)
        Spacer(Modifier.height(14.dp))

        Text(
            text = "Antigravity Control",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = "Đăng nhập bằng tài khoản Google để chọn tài khoản, đồng bộ Google Drive 2 chiều và điều khiển AI mọi lúc (kể cả khi tắt PC).",
            style = MaterialTheme.typography.bodySmall,
            color = cs.onSurfaceVariant,
            textAlign = TextAlign.Center
        )

        Spacer(Modifier.height(22.dp))

        if (settings.hasGoogleAccount()) {
            // Signed-in Google Profile Card
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(cs.surface)
                    .border(1.dp, cs.outline, RoundedCornerShape(18.dp))
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    AccountInitialAvatar(
                        label = settings.driveAccountName.ifBlank { settings.driveAccountEmail },
                        size = 44.dp
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = settings.driveAccountName.ifBlank { "Tài khoản Google" },
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            text = settings.driveAccountEmail.ifBlank { "Đã kết nối" },
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant
                        )
                    }
                    if (settings.isDriveSignedIn()) {
                        Icon(Icons.Outlined.CloudDone, contentDescription = null, tint = AgyColors.ConnectedGreen)
                    }
                }

                Text(
                    text = if (settings.isDriveSignedIn()) {
                        "• Google Drive 2 chiều đang hoạt động (${settings.driveRootFolderName}/)"
                    } else {
                        "• Đã chọn tài khoản cục bộ. Kết nối Google OAuth bên dưới để đồng bộ tệp Drive tự động."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (settings.isDriveSignedIn()) AgyColors.ConnectedGreen else AgyColors.NeedsYouOrange
                )

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    if (settings.isDriveSignedIn()) {
                        Button(
                            onClick = onSyncDriveNow,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Icon(Icons.Outlined.CloudSync, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text("Đồng bộ Drive")
                        }
                    }
                    OutlinedButton(
                        onClick = onSignOut,
                        shape = RoundedCornerShape(12.dp),
                        modifier = if (settings.isDriveSignedIn()) Modifier else Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Outlined.Logout, contentDescription = null, tint = AgyColors.DangerRed)
                        Spacer(Modifier.width(6.dp))
                        Text("Đăng xuất", color = AgyColors.DangerRed)
                    }
                }
            }

            Spacer(Modifier.height(16.dp))
        }

        // Prominent "Đăng nhập với tài khoản Google" section matching the uploaded reference!
        Text(
            text = "Đăng nhập với tài khoản",
            style = MaterialTheme.typography.bodyMedium,
            color = cs.onSurfaceVariant
        )
        Spacer(Modifier.height(12.dp))

        // Circular Google G icon badge (matches Screenshot 1) + full pill CTA
        Box(
            modifier = Modifier
                .size(64.dp)
                .clip(CircleShape)
                .background(cs.surfaceVariant)
                .border(1.dp, cs.outline, CircleShape)
                .clickable(enabled = !isSigningIn, onClick = onSignInWithGoogle),
            contentAlignment = Alignment.Center
        ) {
            GoogleGMark(size = 34.dp)
        }

        Spacer(Modifier.height(16.dp))

        GoogleSignInPillButton(
            text = if (settings.hasGoogleAccount()) {
                "Chuyển tài khoản Google khác"
            } else {
                "Đăng nhập với tài khoản Google"
            },
            loading = isSigningIn,
            onClick = onSignInWithGoogle
        )

        Spacer(Modifier.height(10.dp))

        Text(
            text = if (settings.googleClientId.isNotBlank()) {
                "Mở trực tiếp accounts.google.com → Chọn tài khoản & cấp quyền Google Drive rồi tự quay về app."
            } else {
                "Mở trực tiếp trang Chọn tài khoản Google (accounts.google.com) vào Antigravity — không cần nhập mật khẩu nếu đã đăng nhập trên trình duyệt."
            },
            style = MaterialTheme.typography.bodySmall,
            color = cs.onSurfaceVariant,
            textAlign = TextAlign.Center
        )

        Spacer(Modifier.height(18.dp))
        HorizontalDivider(color = cs.outline.copy(alpha = 0.7f))
        Spacer(Modifier.height(14.dp))

        // Quick secondary options
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(
                onClick = onOpenGoogleAccountChooserWeb,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp)
            ) {
                Icon(Icons.Outlined.OpenInBrowser, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("Mở đường dẫn đăng nhập Google (Web)")
            }

            OutlinedButton(
                onClick = onPickDeviceGoogleAccount,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp)
            ) {
                Icon(Icons.Outlined.AccountCircle, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("Chọn nhanh tài khoản Google trên máy")
            }

            OutlinedButton(
                onClick = onScanQrFromPc,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp)
            ) {
                Icon(Icons.Outlined.QrCodeScanner, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("Quét QR từ PC để tự nhập Google Drive OAuth")
            }
        }

        Spacer(Modifier.height(14.dp))

        // Expandable inline OAuth Client ID setup for full 2-way Google Drive Sync
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(cs.surface)
                .border(1.dp, cs.outline, RoundedCornerShape(16.dp))
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { showOAuthConfig = !showOAuthConfig }
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Cấu hình Google Drive OAuth (Đồng bộ file)",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        text = if (settings.googleClientId.isNotBlank()) {
                            "Đã lưu Client ID (${settings.oauthRedirectMode})"
                        } else {
                            "Dán Desktop OAuth Client ID để tự đồng bộ Drive 2 chiều"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant
                    )
                }
                Icon(
                    if (showOAuthConfig) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                    contentDescription = null,
                    tint = cs.onSurfaceVariant
                )
            }

            if (showOAuthConfig) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp)
                        .padding(bottom = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Dùng chung 1 Google OAuth Client ID loại \"Desktop app\" cho cả Windows PC Sync Agent và Android 8+ (không cần SHA-1).",
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant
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
                        label = { Text("Client Secret (nếu dùng Desktop Client)") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = redirectMode == "LOOPBACK",
                            onClick = { redirectMode = "LOOPBACK" },
                            label = { Text("Desktop Client (Khuyên dùng)") }
                        )
                        FilterChip(
                            selected = redirectMode == "CUSTOM_SCHEME",
                            onClick = { redirectMode = "CUSTOM_SCHEME" },
                            label = { Text("Android Client") }
                        )
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(
                            onClick = {
                                onSaveOAuthConfigAndSignIn(clientId.trim(), clientSecret.trim(), redirectMode)
                            },
                            enabled = clientId.isNotBlank() && !isSigningIn,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text("Lưu & Đăng nhập Google")
                        }
                        TextButton(onClick = onOpenCloudConsole) {
                            Text("Lấy Client ID")
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(12.dp))
        TextButton(onClick = onClose) {
            Text(
                text = if (settings.hasGoogleAccount()) "Tiếp tục vào Antigravity Control" else "Bỏ qua, dùng chế độ cục bộ",
                color = cs.onSurfaceVariant
            )
        }
        Spacer(Modifier.height(24.dp))
    }
}
