package com.antigravity.control.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.antigravity.control.data.model.GroupByMode

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ViewOptionsBottomSheet(
    groupBy: GroupByMode,
    onlyNeedsYou: Boolean,
    showArchived: Boolean,
    needsYouCount: Int,
    onChangeGroupBy: (GroupByMode) -> Unit,
    onToggleNeedsYou: (Boolean) -> Unit,
    onToggleArchived: (Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    val cs = MaterialTheme.colorScheme

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = cs.surface,
        contentColor = cs.onSurface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text("Tùy chọn hiển thị", style = MaterialTheme.typography.titleMedium)

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Nhóm theo", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    FilterChip(
                        selected = groupBy == GroupByMode.STATUS,
                        onClick = { onChangeGroupBy(GroupByMode.STATUS) },
                        label = { Text("Trạng thái") }
                    )
                    FilterChip(
                        selected = groupBy == GroupByMode.PROJECT,
                        onClick = { onChangeGroupBy(GroupByMode.PROJECT) },
                        label = { Text("Dự án") }
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column {
                    Text("Chỉ hiện \"Cần bạn duyệt\" ($needsYouCount)", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "Tập trung vào lệnh sửa file và câu hỏi chờ xác nhận",
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant
                    )
                }
                Switch(checked = onlyNeedsYou, onCheckedChange = onToggleNeedsYou)
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column {
                    Text("Hiển thị luồng đã lưu trữ", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "Bao gồm các tác vụ đã hoàn tất và cất gọn",
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant
                    )
                }
                Switch(checked = showArchived, onCheckedChange = onToggleArchived)
            }
        }
    }
}
