package com.antigravity.control.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.antigravity.control.data.model.AiModelOption
import com.antigravity.control.data.model.ModelCatalogSnapshot
import com.antigravity.control.data.model.QuotaAccount
import com.antigravity.control.data.models.ModelCatalogManager
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private sealed interface ModelMenuPage {
    data object Root : ModelMenuPage
    data class Effort(val model: AiModelOption, val isOrchestratorChild: Boolean = false) : ModelMenuPage
    data object OrchestratorList : ModelMenuPage
}

private data class DisplayModelRow(
    val key: String,
    val primaryModel: AiModelOption,
    val isOrchestratorGroup: Boolean = false,
    val title: String,
    val subtitle: String,
    val isNew: Boolean,
    val hasInfo: Boolean,
    val provider: String,
    val isSelected: Boolean
)

/**
 * Antigravity Zin-faithful Model selector popover (matching bandicam 2026-12-31 09-05-28-083.mp4):
 * - Root menu: Gemini Neon, Gemini Carbon, Gemini Helium, Gemini Hydrogen, Orchestrator, Claude Opus 5.5, Claude Sonnet 5.5 (+ any future models)
 * - Drill-down submenu: "Thinking effort" (Low / Medium / High / Extra High)
 * - Orchestrator submenu: Gemini Neon / Gemini Carbon / Claude Opus 5.5 -> Thinking effort
 * - Excludes "View Usage" and Upgrade/Quota footer per user request.
 */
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
    val isDark = cs.background.luminance() < 0.5f
    val panelBg = if (isDark) Color(0xFF1F2024) else cs.surface
    val panelBorder = if (isDark) Color(0xFF34363D) else cs.outline
    val activeRowBg = if (isDark) Color(0xFF2C2E35) else cs.surfaceVariant
    val textPrimary = if (isDark) Color(0xFFECEDEF) else cs.onSurface
    val textMuted = if (isDark) Color(0xFF9196A1) else cs.onSurfaceVariant
    val badgeBg = if (isDark) Color(0xFF32343B) else cs.surfaceVariant

    val models = remember(catalog.models) {
        (catalog.models.ifEmpty { ModelCatalogManager.builtinModels() })
            .distinctBy { it.id.lowercase() }
    }

    val orchestratorModels = remember(models) {
        models.filter { it.provider.equals("orchestrator", ignoreCase = true) }
    }
    val nonOrchestratorModels = remember(models) {
        models.filterNot { it.provider.equals("orchestrator", ignoreCase = true) }
    }

    val activeModel = remember(models, selectedModelId) {
        models.find {
            it.id.equals(selectedModelId, ignoreCase = true) ||
                it.variantIds.values.any { v -> v.equals(selectedModelId, ignoreCase = true) }
        }
    }
    val isOrchestratorActive = activeModel?.provider.equals("orchestrator", ignoreCase = true)

    val orchestratorChoices = remember(models) {
        // Exact 3 Orchestrator child models shown in Antigravity Zin video (00:14-00:17)
        val wanted = listOf("gemini-4-neon", "gemini-4-carbon", "claude-opus-5-5")
        val resolved = wanted.mapNotNull { id ->
            models.find { it.id.equals(id, ignoreCase = true) }
                ?: ModelCatalogManager.builtinModels().find { it.id.equals(id, ignoreCase = true) }
        }
        resolved.ifEmpty {
            listOfNotNull(
                models.find { it.displayName.contains("Neon", ignoreCase = true) },
                models.find { it.displayName.contains("Carbon", ignoreCase = true) },
                models.find { it.displayName.contains("Opus", ignoreCase = true) }
            )
        }
    }

    val displayRows = remember(nonOrchestratorModels, orchestratorModels, activeModel, selectedEffort, isOrchestratorActive) {
        val result = mutableListOf<DisplayModelRow>()
        val preferredOrder = listOf(
            "gemini-4-neon",
            "gemini-4-carbon",
            "gemini-helium",
            "gemini-4-hydrogen",
            "__orchestrator__",
            "claude-opus-5-5",
            "claude-sonnet-5-5"
        )

        fun buildRegularRow(m: AiModelOption): DisplayModelRow {
            val selected = activeModel?.id == m.id
            val eff = if (selected) {
                ModelCatalogManager.effortLabel(selectedEffort)
            } else {
                ModelCatalogManager.effortLabel(m.defaultEffort)
            }
            val showInfo = m.provider.equals("gemini", ignoreCase = true)
            return DisplayModelRow(
                key = m.id,
                primaryModel = m,
                isOrchestratorGroup = false,
                title = m.displayName,
                subtitle = eff,
                isNew = m.isNew,
                hasInfo = showInfo,
                provider = m.provider,
                isSelected = selected
            )
        }

        val addedKeys = mutableSetOf<String>()
        for (slot in preferredOrder) {
            if (slot == "__orchestrator__" && orchestratorModels.isNotEmpty()) {
                val primaryOrch = if (isOrchestratorActive && activeModel != null) activeModel else orchestratorModels.first()
                val orchSub = when {
                    primaryOrch.id.contains("neon", ignoreCase = true) -> "Gemini Neon ${ModelCatalogManager.effortLabel(if (isOrchestratorActive) selectedEffort else "high")}"
                    primaryOrch.id.contains("carbon", ignoreCase = true) || primaryOrch.displayName.contains("Carbon", ignoreCase = true) -> "Gemini Carbon ${ModelCatalogManager.effortLabel(if (isOrchestratorActive) selectedEffort else "high")}"
                    primaryOrch.id.contains("opus", ignoreCase = true) -> "Claude Opus 5.5 ${ModelCatalogManager.effortLabel(if (isOrchestratorActive) selectedEffort else "high")}"
                    else -> primaryOrch.displayName.removePrefix("Orchestrator · ").trim()
                }
                result.add(
                    DisplayModelRow(
                        key = "__orchestrator__",
                        primaryModel = primaryOrch,
                        isOrchestratorGroup = true,
                        title = "Orchestrator",
                        subtitle = orchSub,
                        isNew = orchestratorModels.any { it.isNew },
                        hasInfo = true,
                        provider = "orchestrator",
                        isSelected = isOrchestratorActive
                    )
                )
                addedKeys.add("__orchestrator__")
            } else {
                val m = nonOrchestratorModels.find { it.id.equals(slot, ignoreCase = true) }
                if (m != null && addedKeys.add(m.id.lowercase())) {
                    result.add(buildRegularRow(m))
                }
            }
        }
        // Preserve any brand-new future models discovered from Google / agy CLI
        nonOrchestratorModels.forEach { m ->
            if (addedKeys.add(m.id.lowercase())) {
                result.add(buildRegularRow(m))
            }
        }
        result
    }

    var page by remember { mutableStateOf<ModelMenuPage>(ModelMenuPage.Root) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.36f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss
                )
                .padding(horizontal = 14.dp, vertical = 72.dp),
            contentAlignment = Alignment.BottomStart
        ) {
            Box(
                modifier = Modifier
                    .widthIn(min = 285.dp, max = 380.dp)
                    .fillMaxWidth(0.92f)
                    .clip(RoundedCornerShape(16.dp))
                    .background(panelBg)
                    .border(1.dp, panelBorder, RoundedCornerShape(16.dp))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {}
                    )
                    .padding(horizontal = 6.dp, vertical = 8.dp)
            ) {
                AnimatedContent(
                    targetState = page,
                    transitionSpec = {
                        val forward = targetState !is ModelMenuPage.Root && initialState is ModelMenuPage.Root
                        if (forward) {
                            (slideInHorizontally { it / 5 } + fadeIn()) togetherWith (slideOutHorizontally { -it / 5 } + fadeOut())
                        } else {
                            (slideInHorizontally { -it / 5 } + fadeIn()) togetherWith (slideOutHorizontally { it / 5 } + fadeOut())
                        }
                    },
                    label = "model_menu_page"
                ) { currentPage ->
                    when (currentPage) {
                        is ModelMenuPage.Root -> {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 420.dp)
                                    .verticalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.spacedBy(1.dp)
                            ) {
                                // Exact minimal header matching Antigravity Zin: "Model" (+ subtle refresh icon)
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = 10.dp, end = 4.dp, top = 2.dp, bottom = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "Model",
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = textMuted,
                                        modifier = Modifier.weight(1f)
                                    )
                                    IconButton(
                                        onClick = onRefresh,
                                        enabled = !isRefreshing,
                                        modifier = Modifier.size(26.dp)
                                    ) {
                                        if (isRefreshing) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(13.dp),
                                                strokeWidth = 1.6.dp,
                                                color = textMuted
                                            )
                                        } else {
                                            Icon(
                                                Icons.Outlined.Refresh,
                                                contentDescription = "Cập nhật danh sách mô hình",
                                                tint = textMuted.copy(alpha = 0.72f),
                                                modifier = Modifier.size(14.dp)
                                            )
                                        }
                                    }
                                }

                                displayRows.forEach { row ->
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(if (row.isSelected) activeRowBg else Color.Transparent)
                                            .clickable {
                                                if (row.isOrchestratorGroup) {
                                                    page = ModelMenuPage.OrchestratorList
                                                } else if (row.primaryModel.supportedEfforts.size <= 1) {
                                                    onSelect(row.primaryModel.id, row.primaryModel.defaultEffort)
                                                    onDismiss()
                                                } else {
                                                    page = ModelMenuPage.Effort(row.primaryModel, isOrchestratorChild = false)
                                                }
                                            }
                                            .padding(horizontal = 10.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        ModelProviderGlyph(provider = row.provider, size = 17.dp)
                                        Spacer(Modifier.width(10.dp))

                                        Row(
                                            modifier = Modifier.weight(1f),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Text(
                                                text = row.title,
                                                fontSize = 14.sp,
                                                fontWeight = FontWeight.Medium,
                                                color = textPrimary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = row.subtitle,
                                                fontSize = 13.sp,
                                                color = textMuted,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            if (row.isNew) {
                                                Box(
                                                    modifier = Modifier
                                                        .clip(RoundedCornerShape(999.dp))
                                                        .background(badgeBg)
                                                        .padding(horizontal = 6.dp, vertical = 1.dp)
                                                ) {
                                                    Text(
                                                        text = "New",
                                                        fontSize = 10.5.sp,
                                                        fontWeight = FontWeight.Medium,
                                                        color = textPrimary.copy(alpha = 0.88f)
                                                    )
                                                }
                                            }
                                            if (row.hasInfo) {
                                                Icon(
                                                    Icons.Outlined.Info,
                                                    contentDescription = null,
                                                    tint = textMuted.copy(alpha = 0.72f),
                                                    modifier = Modifier.size(13.dp)
                                                )
                                            }
                                        }

                                        if (row.isSelected) {
                                            Icon(
                                                Icons.Outlined.Check,
                                                contentDescription = "Đang chọn",
                                                tint = textPrimary,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        } else {
                                            Icon(
                                                Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                                                contentDescription = null,
                                                tint = textMuted.copy(alpha = 0.75f),
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        is ModelMenuPage.OrchestratorList -> {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable { page = ModelMenuPage.Root }
                                        .padding(horizontal = 6.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        Icons.AutoMirrored.Outlined.KeyboardArrowLeft,
                                        contentDescription = "Quay lại",
                                        tint = textMuted,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    ModelProviderGlyph(provider = "orchestrator", size = 15.dp)
                                    Spacer(Modifier.width(2.dp))
                                    Text(
                                        text = "Orchestrator",
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = textMuted
                                    )
                                }

                                orchestratorChoices.forEach { child ->
                                    val isChildActive = isOrchestratorActive && (
                                        (activeModel?.id?.contains("neon", ignoreCase = true) == true && child.id.contains("neon", ignoreCase = true)) ||
                                            (activeModel?.id?.contains("neon", ignoreCase = true) == false && child.id.contains("carbon", ignoreCase = true))
                                        )
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(if (isChildActive) activeRowBg else Color.Transparent)
                                            .clickable {
                                                page = ModelMenuPage.Effort(child, isOrchestratorChild = true)
                                            }
                                            .padding(horizontal = 10.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        ModelProviderGlyph(provider = child.provider, size = 17.dp)
                                        Spacer(Modifier.width(10.dp))
                                        Text(
                                            text = child.displayName,
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = textPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Spacer(Modifier.width(6.dp))
                                        Text(
                                            text = ModelCatalogManager.effortLabel(if (isChildActive) selectedEffort else "medium"),
                                            fontSize = 13.sp,
                                            color = textMuted,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Icon(
                                            Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                                            contentDescription = null,
                                            tint = textMuted.copy(alpha = 0.75f),
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                            }
                        }

                        is ModelMenuPage.Effort -> {
                            val targetModel = currentPage.model
                            val isCurrent = if (currentPage.isOrchestratorChild) {
                                isOrchestratorActive && (
                                    (activeModel?.id?.contains("neon", ignoreCase = true) == true && targetModel.id.contains("neon", ignoreCase = true)) ||
                                        (activeModel?.id?.contains("neon", ignoreCase = true) == false && targetModel.id.contains("carbon", ignoreCase = true))
                                    )
                            } else {
                                activeModel?.id == targetModel.id
                            }
                            val efforts = targetModel.supportedEfforts.ifEmpty { listOf("low", "medium", "high") }

                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable {
                                            page = if (currentPage.isOrchestratorChild) ModelMenuPage.OrchestratorList else ModelMenuPage.Root
                                        }
                                        .padding(horizontal = 6.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        Icons.AutoMirrored.Outlined.KeyboardArrowLeft,
                                        contentDescription = "Quay lại",
                                        tint = textMuted,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = "Thinking effort",
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = textMuted,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Icon(
                                        Icons.Outlined.Info,
                                        contentDescription = null,
                                        tint = textMuted.copy(alpha = 0.75f),
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Spacer(Modifier.width(4.dp))
                                }

                                efforts.forEach { eff ->
                                    val selected = isCurrent && selectedEffort.equals(eff, ignoreCase = true)
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(if (selected) activeRowBg else Color.Transparent)
                                            .clickable {
                                                val chosenId = if (currentPage.isOrchestratorChild) {
                                                    when {
                                                        targetModel.id.contains("neon", ignoreCase = true) ->
                                                            orchestratorModels.find { it.id.contains("neon", ignoreCase = true) }?.id
                                                                ?: "gemini-pro-orchestrator-neon"
                                                        else ->
                                                            orchestratorModels.find { !it.id.contains("neon", ignoreCase = true) }?.id
                                                                ?: "gemini-pro-orchestrator"
                                                    }
                                                } else {
                                                    targetModel.id
                                                }
                                                onSelect(chosenId, eff)
                                                onDismiss()
                                            }
                                            .padding(horizontal = 12.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = ModelCatalogManager.effortLabel(eff),
                                            fontSize = 14.sp,
                                            fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
                                            color = textPrimary,
                                            modifier = Modifier.weight(1f)
                                        )
                                        if (selected) {
                                            Icon(
                                                Icons.Outlined.Check,
                                                contentDescription = "Đang chọn",
                                                tint = textPrimary,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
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
