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
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CloudDone
import androidx.compose.material.icons.outlined.CloudSync
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material.icons.outlined.VerifiedUser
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
import com.antigravity.control.data.drive.OidcTokenParser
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
    onSaveOAuthConfigAndSignIn: (clientId: String, clientSecret: String, redirectMode: String) -> Unit,
    onOpenCloudConsole: () -> Unit,
    onScanQrFromPc: () -> Unit,
    onSyncDriveNow: () -> Unit,
    onSignOut: () -> Unit,
    onClose: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val logoStyle = runCatching { LogoStyle.valueOf(settings.logoStyle) }.getOrDefault(LogoStyle.FULL_COLOR)

    var showAdvancedOAuth by remember { mutableStateOf(false) }
    var clientId by remember(settings.googleClientId) {
        mutableStateOf(settings.googleClientId.ifBlank { OidcTokenParser.DEFAULT_ANDROID_CLIENT_ID })
    }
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

        Spacer(Modifier.height(8.dp))
        AntigravityLogoMark(style = logoStyle, size = 56.dp)
        Spacer(Modifier.height(14.dp))

        Text(
            text = "Antigravity Control",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = "Đăng nhập bằng Google chuẩn OAuth 2.0 / OpenID Connect (OIDC) — tự động đăng nhập thẳng vào ứng dụng và đồng bộ Google Drive 2 chiều.",
            style = MaterialTheme.typography.bodySmall,
            color = cs.onSurfaceVariant,
            textAlign = TextAlign.Center
        )

        Spacer(Modifier.height(22.dp))

        if (settings.hasGoogleAccount()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(cs.surface)
                    .border(1.dp, cs.outline, RoundedCornerShape(18.dp))
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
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
                            text = settings.driveAccountEmail.ifBlank { "Đã xác thực" },
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant
                        )
                    }
                    Icon(
                        imageVector = if (settings.isOidcSignedIn()) Icons.Outlined.VerifiedUser else Icons.Outlined.CloudDone,
                        contentDescription = null,
                        tint = AgyColors.ConnectedGreen
                    )
                }

                Text(
                    text = buildString {
                        if (settings.isOidcSignedIn()) {
                            append("• Đã xác thực OpenID Connect (OIDC id_token · ID ${settings.oidcSub.take(10)}…)\n")
                        }
                        if (settings.isDriveSignedIn()) {
                            append("• Google Drive Sync 2 chiều đang hoạt động (${settings.driveRootFolderName}/)")
                        } else {
                            append("• Chưa có token Google Drive — bấm Đăng nhập bằng Google để cấp quyền.")
                        }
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
                        Icon(Icons.AutoMirrored.Outlined.Logout, contentDescription = null, tint = AgyColors.DangerRed)
                        Spacer(Modifier.width(6.dp))
                        Text("Đăng xuất", color = AgyColors.DangerRed)
                    }
                }
            }

            Spacer(Modifier.height(16.dp))
        }

        Text(
            text = "Sign in with Google · OAuth 2.0 / OIDC",
            style = MaterialTheme.typography.labelMedium,
            color = cs.primary
        )
        Spacer(Modifier.height(12.dp))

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
            text = if (settings.isDriveSignedIn()) {
                "Chuyển tài khoản Google khác"
            } else {
                "Đăng nhập bằng Google"
            },
            loading = isSigningIn,
            onClick = onSignInWithGoogle
        )

        Spacer(Modifier.height(10.dp))

        Text(
            text = "Mở trang Chọn tài khoản Google (PKCE S256 + OIDC id_token + Google Drive) và tự động quay về đăng nhập trong ứng dụng Antigravity Control.",
            style = MaterialTheme.typography.bodySmall,
            color = cs.onSurfaceVariant,
            textAlign = TextAlign.Center
        )

        Spacer(Modifier.height(18.dp))
        HorizontalDivider(color = cs.outline.copy(alpha = 0.7f))
        Spacer(Modifier.height(14.dp))

        OutlinedButton(
            onClick = onScanQrFromPc,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp)
        ) {
            Icon(Icons.Outlined.QrCodeScanner, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text("Quét QR ghép đôi PC Sync Agent / Bridge")
        }

        Spacer(Modifier.height(12.dp))

        // Expandable OAuth 2.0 / OIDC Technical Settings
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
                    .clickable { showAdvancedOAuth = !showAdvancedOAuth }
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Cấu hình OAuth 2.0 / OIDC nâng cao",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        text = "Client ID: ${clientId.take(22)}… · $redirectMode",
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant
                    )
                }
                Icon(
                    if (showAdvancedOAuth) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                    contentDescription = null,
                    tint = cs.onSurfaceVariant
                )
            }

            if (showAdvancedOAuth) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp)
                        .padding(bottom = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Redirect URI mặc định: ${OidcTokenParser.buildReversedClientRedirectUri(clientId)}\n(Hãy đảm bảo đã bật \"Enable custom URI scheme\" trong Google Cloud Console > Android OAuth Client).",
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = clientId,
                        onValueChange = { clientId = it },
                        label = { Text("Google OAuth 2.0 Client ID") },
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

                    if (redirectMode == "LOOPBACK") {
                        OutlinedTextField(
                            value = clientSecret,
                            onValueChange = { clientSecret = it },
                            label = { Text("Client Secret (chỉ dùng cho Desktop Client)") },
                            visualTransformation = PasswordVisualTransformation(),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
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
                            Text("Lưu & Đăng nhập OIDC")
                        }
                        TextButton(onClick = onOpenCloudConsole) {
                            Text("Cloud Console")
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(12.dp))
        TextButton(onClick = onClose) {
            Text(
                text = if (settings.isDriveSignedIn()) "Tiếp tục vào Antigravity Control" else "Để sau, dùng chế độ cục bộ",
                color = cs.onSurfaceVariant
            )
        }
        Spacer(Modifier.height(24.dp))
    }
}
