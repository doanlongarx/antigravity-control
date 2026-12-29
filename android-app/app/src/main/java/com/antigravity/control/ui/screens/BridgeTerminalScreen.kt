package com.antigravity.control.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.antigravity.control.data.model.PairedComputer
import com.antigravity.control.ui.theme.AgyColors

private val QUICK_BUILD_COMMANDS = listOf(
    "git status",
    "agy --version",
    "npm test",
    ".\\gradlew.bat assembleDebug",
    "flutter build apk --debug"
)

@Composable
fun BridgeTerminalScreen(
    onlinePc: PairedComputer?,
    selectedProject: String?,
    output: String,
    isRunning: Boolean,
    onRunCommand: (PairedComputer, String?, String) -> Unit,
    onStop: () -> Unit,
    onBack: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    var command by remember { mutableStateOf("") }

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
            Column(modifier = Modifier.weight(1f)) {
                Text("PC Bridge · Build & agy CLI", style = MaterialTheme.typography.titleMedium)
                Text(
                    text = if (onlinePc != null) {
                        "${onlinePc.name} (${if (onlinePc.isTailscaleActive) "Tailscale" else "LAN"}) · ${selectedProject ?: "Root"}"
                    } else {
                        "Không có PC trực tuyến — Hãy bật Windows Sync Agent"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (onlinePc != null) AgyColors.ConnectedGreen else AgyColors.NeedsYouOrange
                )
            }
        }

        // Quick preset command pills
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 14.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            QUICK_BUILD_COMMANDS.forEach { preset ->
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(cs.surface)
                        .border(1.dp, cs.outline, RoundedCornerShape(10.dp))
                        .clickable {
                            command = preset
                            if (onlinePc != null && !isRunning) {
                                onRunCommand(onlinePc, selectedProject, preset)
                            }
                        }
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    Text(preset, fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = cs.primary)
                }
            }
        }

        // Live streaming output box
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 6.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(Color(0xFF060709))
                .border(1.dp, cs.outline, RoundedCornerShape(14.dp))
                .verticalScroll(rememberScrollState())
                .horizontalScroll(rememberScrollState())
                .padding(12.dp)
        ) {
            Text(
                text = output.ifBlank { "Chọn lệnh nhanh ở trên hoặc nhập lệnh agy CLI / build để chạy trực tiếp trên PC của bạn." },
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp,
                lineHeight = 18.sp,
                color = Color(0xFFD1D5DB)
            )
        }

        // Command input bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = command,
                onValueChange = { command = it },
                placeholder = { Text("Nhập lệnh (vd: agy -p \"fix tests\" hoặc gradlew)…") },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.width(8.dp))
            if (isRunning) {
                Button(
                    onClick = onStop,
                    colors = ButtonDefaults.buttonColors(containerColor = AgyColors.DangerRed),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Icon(Icons.Outlined.Stop, contentDescription = "Dừng")
                }
            } else {
                Button(
                    onClick = {
                        if (onlinePc != null && command.isNotBlank()) {
                            onRunCommand(onlinePc, selectedProject, command.trim())
                        }
                    },
                    enabled = onlinePc != null && command.isNotBlank(),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Icon(Icons.Outlined.PlayArrow, contentDescription = "Chạy")
                }
            }
        }
    }
}
