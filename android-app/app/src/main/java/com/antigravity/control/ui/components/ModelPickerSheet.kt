package com.antigravity.control.ui.components

import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.antigravity.control.data.model.AiModelOption
import com.antigravity.control.data.model.ModelCatalogSnapshot
import com.antigravity.control.data.model.QuotaAccount
import com.antigravity.control.data.models.ModelCatalogManager
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModelPickerSheet(
    catalog: ModelCatalogSnapshot,
    selectedModelId: String,
    selectedEffort: String,
    isRefreshing: Boolean,
    quotaAccounts: List<QuotaAccount> = emptyList(),
    onRefresh: () -> Unit,
    onSelect: (modelId: String, effort: String) -> Unit,
    onViewUsage: () -> Unit = {},
    onDismiss: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val models = remember(catalog.models) {
        (catalog.models.ifEmpty { ModelCatalogManager.builtinModels() })
            .distinctBy { it.id.lowercase() }
    }

    var pendingModelId by remember(selectedModelId) { mutableStateOf(selectedModelId) }
    var pendingEffort by remember(selectedEffort) { mutableStateOf(selectedEffort) }
    var showDirectApiModels by remember { mutableStateOf(false) }

    val activeModel = models.find {
        it.id.equals(pendingModelId, ignoreCase = true) ||
            it.variantIds.values.any { v -> v.equals(pendingModelId, ignoreCase = true) }
    }

    val sourceText = when {
        catalog.source.contains("pc_bridge") -> "PC Bridge (agy) + Google"
        catalog.source.contains("google_drive") -> "Google Drive + antigravity.google"
        catalog.source.contains("antigravity.google") -> "antigravity.google"
        else -> "Chuẩn Antigravity"
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = cs.surface,
        contentColor = cs.onSurface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 22.dp)
        ) {
            // Header row matching Antigravity's official Model menu ("Model" + ↻ Refresh button)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Model",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = cs.onSurface
                    )
                    Text(
                        text = "${models.size} mô hình · Tự động cập nhật ($sourceText)",
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(
                    onClick = onRefresh,
                    enabled = !isRefreshing,
                    modifier = Modifier.size(38.dp)
                ) {
                    if (isRefreshing) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(
                            Icons.Outlined.Refresh,
                            contentDescription = "Cập nhật danh sách mô hình mới từ Google",
                            tint = cs.onSurfaceVariant
                        )
                    }
                }
            }

            Spacer(Modifier.height(8.dp))

            // Scrollable list of current + auto-discovered Antigravity models
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 310.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                itemsIndexed(models, key = { idx, m -> "${m.id}_$idx" }) { _, model ->
                    val isSelected = activeModel?.id == model.id &&
                        !catalog.liveGeminiApiModels.any { it.equals(pendingModelId, ignoreCase = true) }
                    val effortDisplay = if (isSelected) {
                        ModelCatalogManager.effortLabel(pendingEffort)
                    } else {
                        ModelCatalogManager.effortLabel(model.defaultEffort)
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (isSelected) cs.surfaceVariant else Color.Transparent)
                            .clickable {
                                pendingModelId = model.id
                                val nextEffort = if (pendingEffort in model.supportedEfforts) {
                                    pendingEffort
                                } else {
                                    model.defaultEffort
                                }
                                pendingEffort = nextEffort
                                onSelect(model.id, nextEffort)
                                if (model.supportedEfforts.size <= 1) {
                                    onDismiss()
                                }
                            }
                            .padding(horizontal = 10.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        ModelProviderGlyph(provider = model.provider, size = 20.dp)
                        Spacer(Modifier.width(12.dp))

                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(7.dp)
                        ) {
                            Text(
                                text = model.displayName,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                                color = cs.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = effortDisplay,
                                style = MaterialTheme.typography.bodySmall,
                                color = cs.onSurfaceVariant,
                                maxLines = 1
                            )
                            if (model.isNew) {
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(999.dp))
                                        .background(cs.outline.copy(alpha = 0.45f))
                                        .padding(horizontal = 7.dp, vertical = 2.dp)
                                ) {
                                    Text(
                                        text = "New",
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = cs.onSurface
                                    )
                                }
                            }
                        }

                        if (isSelected) {
                            Icon(
                                Icons.Outlined.Check,
                                contentDescription = "Đang chọn",
                                tint = cs.onSurface,
                                modifier = Modifier.size(18.dp)
                            )
                        } else {
                            Icon(
                                Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                                contentDescription = null,
                                tint = cs.onSurfaceVariant.copy(alpha = 0.7f),
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }

            // Thinking effort card (matching the right submenu in Antigravity's official screenshot)
            val efforts = activeModel?.supportedEfforts ?: listOf("low", "medium", "high", "xhigh")
            if (efforts.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(cs.background)
                        .border(1.dp, cs.outline, RoundedCornerShape(14.dp))
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Thinking effort",
                            style = MaterialTheme.typography.labelLarge,
                            color = cs.onSurfaceVariant
                        )
                        Icon(
                            Icons.Outlined.Info,
                            contentDescription = null,
                            tint = cs.onSurfaceVariant,
                            modifier = Modifier.size(15.dp)
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        efforts.forEach { eff ->
                            val active = pendingEffort.equals(eff, ignoreCase = true)
                            Row(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (active) cs.primary.copy(alpha = 0.18f) else cs.surface)
                                    .border(
                                        1.dp,
                                        if (active) cs.primary else cs.outline,
                                        RoundedCornerShape(10.dp)
                                    )
                                    .clickable {
                                        pendingEffort = eff
                                        onSelect(pendingModelId, eff)
                                        onDismiss()
                                    }
                                    .padding(horizontal = 6.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center
                            ) {
                                Text(
                                    text = ModelCatalogManager.effortLabel(eff),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                                    color = if (active) cs.primary else cs.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (active) {
                                    Spacer(Modifier.width(3.dp))
                                    Icon(
                                        Icons.Outlined.Check,
                                        contentDescription = null,
                                        tint = cs.primary,
                                        modifier = Modifier.size(13.dp)
                                    )
                                }
                            }
                        }
                    }

                    // Show exact auto-resolved Cloud API & PC Bridge targets
                    val cliTarget = activeModel?.let { m ->
                        m.variantIds[pendingEffort.lowercase()] ?: m.variantIds[m.defaultEffort] ?: m.id
                    } ?: pendingModelId
                    val cloudTarget = ModelCatalogManager.pickBestLiveApiModel(
                        catalog.liveGeminiApiModels,
                        activeModel?.cloudApiTier ?: "pro"
                    )
                    Text(
                        text = "PC Bridge: $cliTarget  ·  Cloud API: $cloudTarget",
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            // Expandable Live Google Gemini Developer API models discovered directly from generativelanguage.googleapis.com
            if (catalog.liveGeminiApiModels.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                HorizontalDivider(color = cs.outline.copy(alpha = 0.5f))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { showDirectApiModels = !showDirectApiModels }
                        .padding(vertical = 8.dp, horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        Icons.Outlined.AutoAwesome,
                        contentDescription = null,
                        tint = cs.primary,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "Gemini API trực tiếp mới nhất (${catalog.liveGeminiApiModels.size})",
                        style = MaterialTheme.typography.labelMedium,
                        color = cs.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                    Icon(
                        if (showDirectApiModels) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                        contentDescription = null,
                        tint = cs.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }

                if (showDirectApiModels) {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 140.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        items(catalog.liveGeminiApiModels.take(15), key = { it }) { apiId ->
                            val picked = pendingModelId.equals(apiId, ignoreCase = true)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (picked) cs.primary.copy(alpha = 0.16f) else Color.Transparent)
                                    .clickable {
                                        pendingModelId = apiId
                                        onSelect(apiId, pendingEffort)
                                        onDismiss()
                                    }
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = apiId,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (picked) cs.primary else cs.onSurface,
                                    modifier = Modifier.weight(1f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (picked) {
                                    Icon(Icons.Outlined.Check, null, tint = cs.primary, modifier = Modifier.size(16.dp))
                                }
                            }
                        }
                    }
                }
            }

            // Official Antigravity Desktop footer: "View Usage >" + Plan & live Quota strip
            Spacer(Modifier.height(10.dp))
            HorizontalDivider(color = cs.outline.copy(alpha = 0.5f))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .clickable {
                        onDismiss()
                        onViewUsage()
                    }
                    .padding(horizontal = 8.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    Icons.Outlined.Speed,
                    contentDescription = null,
                    tint = cs.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    text = "View Usage",
                    style = MaterialTheme.typography.bodyMedium,
                    color = cs.onSurface,
                    modifier = Modifier.weight(1f)
                )
                Icon(
                    Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                    contentDescription = null,
                    tint = cs.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
            }

            val primaryQuota = quotaAccounts.firstOrNull()
            if (primaryQuota != null) {
                HorizontalDivider(color = cs.outline.copy(alpha = 0.35f))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = primaryQuota.plan?.takeIf { it.isNotBlank() } ?: "Google AI Account",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = cs.onSurface
                        )
                        val q5 = primaryQuota.gemini5h?.percentLeft
                        val qw = primaryQuota.geminiWeekly?.percentLeft
                        Text(
                            text = buildString {
                                if (q5 != null) append("5h: $q5%")
                                if (q5 != null && qw != null) append(" · ")
                                if (qw != null) append("Weekly: $qw%")
                                if (isEmpty()) append(primaryQuota.email)
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant
                        )
                    }
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(cs.surfaceVariant)
                            .border(1.dp, cs.outline, RoundedCornerShape(10.dp))
                            .clickable {
                                onDismiss()
                                onViewUsage()
                            }
                            .padding(horizontal = 12.dp, vertical = 7.dp)
                    ) {
                        Text(
                            text = "Antigravity Quota",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = cs.onSurface
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun ModelProviderGlyph(
    provider: String,
    size: Dp = 18.dp
) {
    when (provider.lowercase()) {
        "gemini" -> {
            // 4-point Gemini sparkle with official multi-color gradient
            Canvas(modifier = Modifier.size(size)) {
                val w = this.size.width
                val h = this.size.height
                val cx = w / 2f
                val cy = h / 2f
                val path = Path().apply {
                    moveTo(cx, 0f)
                    quadraticTo(cx, cy, w, cy)
                    quadraticTo(cx, cy, cx, h)
                    quadraticTo(cx, cy, 0f, cy)
                    quadraticTo(cx, cy, cx, 0f)
                    close()
                }
                drawPath(
                    path = path,
                    brush = Brush.linearGradient(
                        colors = listOf(
                            Color(0xFF4285F4),
                            Color(0xFF22D3EE),
                            Color(0xFF34A853),
                            Color(0xFFFBBC05)
                        ),
                        start = Offset(0f, 0f),
                        end = Offset(w, h)
                    )
                )
            }
        }
        "orchestrator" -> {
            // Tri-color overlapping orbs matching Orchestrator icon
            Canvas(modifier = Modifier.size(size)) {
                val r = this.size.minDimension * 0.28f
                val cx = this.size.width / 2f
                val cy = this.size.height / 2f
                drawCircle(Color(0xFFEA4335).copy(alpha = 0.88f), radius = r, center = Offset(cx, cy - r * 0.55f))
                drawCircle(Color(0xFF4285F4).copy(alpha = 0.88f), radius = r, center = Offset(cx - r * 0.62f, cy + r * 0.45f))
                drawCircle(Color(0xFF34A853).copy(alpha = 0.88f), radius = r, center = Offset(cx + r * 0.62f, cy + r * 0.45f))
            }
        }
        "claude" -> {
            // Warm terracotta sunburst matching Claude icon
            Canvas(modifier = Modifier.size(size)) {
                val cx = this.size.width / 2f
                val cy = this.size.height / 2f
                val outerR = this.size.minDimension * 0.46f
                val innerR = this.size.minDimension * 0.14f
                val stroke = this.size.minDimension * 0.11f
                val color = Color(0xFFD97757)
                for (i in 0 until 8) {
                    val angle = i * (PI / 4.0)
                    val sx = cx + (cos(angle) * innerR).toFloat()
                    val sy = cy + (sin(angle) * innerR).toFloat()
                    val ex = cx + (cos(angle) * outerR).toFloat()
                    val ey = cy + (sin(angle) * outerR).toFloat()
                    drawLine(
                        color = color,
                        start = Offset(sx, sy),
                        end = Offset(ex, ey),
                        strokeWidth = stroke,
                        cap = StrokeCap.Round
                    )
                }
            }
        }
        else -> {
            Canvas(modifier = Modifier.size(size)) {
                drawCircle(
                    color = Color(0xFF94A3B8),
                    radius = this.size.minDimension * 0.36f,
                    style = Stroke(width = this.size.minDimension * 0.14f)
                )
            }
        }
    }
}
