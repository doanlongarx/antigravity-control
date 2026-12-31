package com.antigravity.control.ui.components

import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AlternateEmail
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.CheckBox
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.Compress
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.Feedback
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.Gavel
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.RateReview
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material.icons.outlined.TrackChanges
import androidx.compose.material.icons.outlined.ViewList
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.antigravity.control.data.model.ComposerAttachment
import com.antigravity.control.data.model.ComposerLinkChip
import com.antigravity.control.data.model.ComposerStatusKind
import com.antigravity.control.data.model.ComposerStatusState
import com.antigravity.control.data.model.ConversationThread
import com.antigravity.control.data.model.DriveSearchItem
import com.antigravity.control.data.model.ModelCatalogSnapshot
import com.antigravity.control.data.model.PermissionPreset
import com.antigravity.control.data.model.ProjectInfo
import com.antigravity.control.data.model.QuotaAccount
import com.antigravity.control.data.model.RemoteDraftAttachment
import com.antigravity.control.data.models.ModelCatalogManager
import com.antigravity.control.ui.theme.AgyColors

private data class SlashActionDef(
    val cmd: String,
    val label: String,
    val desc: String,
    val icon: ImageVector,
    val isDrive: Boolean = false,
    val badge: String? = null
)

// Complete 1:1 official Google Antigravity Desktop `/` Actions & Skills catalog (matching bandicam 14-50-30)
private val SLASH_COMMANDS = listOf(
    SlashActionDef("/btw", "btw", "Ask a quick question without interrupting the main conversation.", Icons.Outlined.ChatBubbleOutline),
    SlashActionDef("/goal", "goal", "Run until the specified goal is completely finished.", Icons.Outlined.TrackChanges),
    SlashActionDef("/compact", "compact", "Compact the conversation now (summarize history to free up the context window).", Icons.Outlined.Compress),
    SlashActionDef("/schedule", "schedule", "Run an instruction on a recurring schedule or as a one-time timer.", Icons.Outlined.Schedule),
    SlashActionDef("/browser", "browser", "Invoke a browser agent for web tasks.", Icons.Outlined.Public),
    SlashActionDef("/plan", "plan", "Plan carefully before executing a task.", Icons.Outlined.ViewList),
    SlashActionDef("/grill-me", "grill-me", "Interview me to align on a plan.", Icons.Outlined.ChatBubbleOutline),
    SlashActionDef("/teamwork", "teamwork", "Invoke a team of agents to autonomously tackle large projects.", Icons.Outlined.Groups),
    SlashActionDef("/learn", "learn", "Reflect on recent successes or corrections to capture reusable skills or rules.", Icons.Outlined.Lightbulb),
    SlashActionDef("/boost", "boost", "Invoke the Boost multi-agent orchestrator for complex tasks.", Icons.Outlined.Bolt),
    SlashActionDef("/agy-customizations", "agy-customizations", "Comprehensive guide and reference for the Antigravity Customization System.", Icons.Outlined.Extension),
    SlashActionDef("/antigravity-guide", "antigravity-guide", "Guide and live docs workflow for Google Antigravity.", Icons.Outlined.AutoAwesome),
    SlashActionDef("/automation", "automation", "Interactive guide to design, create, verify, and troubleshoot scheduled automations.", Icons.Outlined.Schedule),
    SlashActionDef("/gdrive", "gdrive", "Browse, search, and manage Google Drive files and folders.", Icons.Outlined.Folder, isDrive = true, badge = "Google Drive"),
    SlashActionDef("/generative_ui", "generative_ui", "How to render rich interactive HTML widgets inline in the chat or as artifacts.", Icons.Outlined.AutoAwesome),
    SlashActionDef("/mcp-app-development", "mcp-app-development", "Build, package, and debug MCP Apps for Antigravity.", Icons.Outlined.Extension),
    SlashActionDef("/migrate-agent-settings", "migrate-agent-settings", "Migrates MCP servers, skills, slash commands, subagents from other agents.", Icons.Outlined.Extension),
    SlashActionDef("/migrate-workflows", "migrate-workflows", "Automatically migrate legacy workflows to modern skills.", Icons.Outlined.Extension),
    SlashActionDef("/plugin", "plugin", "How to manage and create plugins.", Icons.Outlined.Extension),
    SlashActionDef("/run-workflow", "run-workflow", "Write and run a dynamic Python workflow script.", Icons.Outlined.Extension),
    SlashActionDef("/swarm", "swarm", "(Preview & Quota Heavy) Run a swarm of parallel agents collaborating.", Icons.Outlined.Groups),
    SlashActionDef("/theme", "theme", "Create, customize, and package UI theme plugins.", Icons.Outlined.Palette),
    SlashActionDef("/feedback", "feedback", "Send feedback or report a problem.", Icons.Outlined.Feedback)
)

private val DRIVE_MENTION_MD_REGEX = Regex("@\\[([^\\]]+)\\]\\((https?://(?:drive|docs)\\.google\\.com/[^)]+)\\)")
private val RAW_DRIVE_URL_REGEX = Regex("https?://(?:drive|docs)\\.google\\.com/[^\\s<>()\\]]+")
private val DRIVE_ID_EXTRACT_REGEX = Regex("https?://drive\\.google\\.com/(?:file/d/|drive/(?:u/\\d+/)?folders/)([a-zA-Z0-9_-]{10,})")

private const val DRIVE_ICON_PLACEHOLDER = "\u3000\u2009"

private data class DriveSpanSegment(
    val origStart: Int,
    val origEnd: Int,
    val transStart: Int,
    val transEnd: Int,
    val isDriveToken: Boolean
)

/**
 * Renders @[label](https://drive.google.com/...) and raw drive.google.com URLs
 * INLINE inside BasicTextField with a reserved slot for the 3-color Google Drive logo
 * and bright blue label text — matching Antigravity Zin!
 */
private fun transformTextWithInlineDrive(
    raw: String,
    resolvedDriveLabels: Map<String, String>,
    linkColor: Color
): Pair<TransformedText, List<Int>> {
    val combinedRegex = Regex(
        "@\\[([^\\]]+)\\]\\((https?://(?:drive|docs)\\.google\\.com/[^)]+)\\)|https?://(?:drive|docs)\\.google\\.com/[^\\s<>()\\]]+"
    )
    val segments = mutableListOf<DriveSpanSegment>()
    val iconAnchors = mutableListOf<Int>()
    val out = AnnotatedString.Builder()

    var origPos = 0
    var transPos = 0
    for (m in combinedRegex.findAll(raw)) {
        val mStart = m.range.first
        val mEnd = m.range.last + 1
        if (mStart < origPos) continue
        if (mStart > origPos) {
            val plain = raw.substring(origPos, mStart)
            out.append(plain)
            segments.add(DriveSpanSegment(origPos, mStart, transPos, transPos + plain.length, false))
            transPos += plain.length
        }

        val mdLabel = m.groups[1]?.value
        val displayLabel = if (!mdLabel.isNullOrBlank()) {
            mdLabel
        } else {
            val url = m.value.trimEnd('.', ',', ';', ')', ']')
            val fid = DRIVE_ID_EXTRACT_REGEX.find(url)?.groupValues?.getOrNull(1)
            fid?.let { resolvedDriveLabels[it] } ?: fid?.let { "Google Drive (${it.take(8)}…)" } ?: "Google Drive"
        }

        val actualEnd = if (!mdLabel.isNullOrBlank()) mEnd else mStart + m.value.trimEnd('.', ',', ';', ')', ']').length
        iconAnchors.add(transPos)
        val tokenStr = DRIVE_ICON_PLACEHOLDER + displayLabel
        out.pushStyle(SpanStyle(color = linkColor, fontWeight = FontWeight.SemiBold))
        out.append(tokenStr)
        out.pop()
        segments.add(DriveSpanSegment(mStart, actualEnd, transPos, transPos + tokenStr.length, true))
        transPos += tokenStr.length
        origPos = actualEnd
    }

    if (origPos < raw.length) {
        val tail = raw.substring(origPos)
        out.append(tail)
        segments.add(DriveSpanSegment(origPos, raw.length, transPos, transPos + tail.length, false))
        transPos += tail.length
    }

    val origLenTotal = raw.length
    val transLenTotal = transPos
    val offsetMapping = object : OffsetMapping {
        override fun originalToTransformed(offset: Int): Int {
            val o = offset.coerceIn(0, origLenTotal)
            for (seg in segments) {
                if (o <= seg.origEnd) {
                    if (!seg.isDriveToken) {
                        return (seg.transStart + (o - seg.origStart)).coerceIn(0, transLenTotal)
                    }
                    val origLen = (seg.origEnd - seg.origStart).coerceAtLeast(1)
                    val transLen = seg.transEnd - seg.transStart
                    val rel = ((o - seg.origStart).toLong() * transLen / origLen).toInt()
                    return (seg.transStart + rel).coerceIn(seg.transStart, seg.transEnd)
                }
            }
            return transLenTotal
        }

        override fun transformedToOriginal(offset: Int): Int {
            val t = offset.coerceIn(0, transLenTotal)
            for (seg in segments) {
                if (t <= seg.transEnd) {
                    if (!seg.isDriveToken) {
                        return (seg.origStart + (t - seg.transStart)).coerceIn(0, origLenTotal)
                    }
                    val transLen = (seg.transEnd - seg.transStart).coerceAtLeast(1)
                    val origLen = seg.origEnd - seg.origStart
                    val rel = ((t - seg.transStart).toLong() * origLen / transLen).toInt()
                    return (seg.origStart + rel).coerceIn(seg.origStart, seg.origEnd)
                }
            }
            return origLenTotal
        }
    }

    return TransformedText(out.toAnnotatedString(), offsetMapping) to iconAnchors
}

private fun formatDriveModifiedDate(iso: String): String {
    if (iso.length < 10) return ""
    val y = iso.substring(0, 4)
    val m = iso.substring(5, 7).toIntOrNull() ?: return ""
    val d = iso.substring(8, 10).toIntOrNull() ?: return ""
    val months = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")
    val mon = months.getOrNull(m - 1) ?: return ""
    return "Modified $mon $d, $y"
}

/**
 * Official Antigravity Desktop-faithful unified Composer Box:
 * - Single dark rounded card with subtle border
 * - Top inside card: attached image thumbnails (with × remove badge) + active project/context pills
 * - Middle: multi-line editable prompt box (supports full finger text selection & paste)
 * - Bottom toolbar inside card:
 *     Left:  [+] Add Context menu (Files / Folder / Mentions / Actions / Browser / Drive)  ·  [✦ Model Effort ⌄]
 *     Right: [🛡 Turbo / Review ⌄]  ·  [🎤]  ·  [→] Blue circle send button (or Red Stop when running)
 */
@Composable
fun ComposerBar(
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    placeholder: String,
    isRunning: Boolean,
    projects: List<ProjectInfo>,
    selectedProject: String?,
    onSelectProject: (String?) -> Unit,
    modelCatalog: ModelCatalogSnapshot,
    selectedModel: String,
    selectedEffort: String,
    isRefreshingModels: Boolean,
    onRefreshModels: () -> Unit,
    onSelectModelAndEffort: (modelId: String, effort: String) -> Unit,
    permissionPreset: PermissionPreset,
    onSelectPermission: (PermissionPreset) -> Unit,
    mentionableFiles: List<String>,
    threadsForMention: List<ConversationThread> = emptyList(),
    driveSearchResults: List<DriveSearchItem> = emptyList(),
    isSearchingDriveFiles: Boolean = false,
    onSearchDriveFiles: (String) -> Unit = {},
    remoteDraftChips: List<ComposerLinkChip> = emptyList(),
    resolvedDriveLabels: Map<String, String> = emptyMap(),
    attachments: List<ComposerAttachment> = emptyList(),
    remoteDraftAttachments: List<RemoteDraftAttachment> = emptyList(),
    onPickAttachment: () -> Unit = {},
    onRemoveAttachment: (String) -> Unit = {},
    onRemoveRemoteAttachment: (id: String, index: Int) -> Unit = { _, _ -> },
    onOpenBrowser: () -> Unit = {},
    onOpenDrive: () -> Unit = {},
    onViewUsage: () -> Unit = {},
    quotaAccounts: List<QuotaAccount> = emptyList(),
    composerStatus: ComposerStatusState = ComposerStatusState(),
    onRetryFailedSend: () -> Unit = {},
    onVoiceInput: () -> Unit,
    onSend: () -> Unit,
    onStop: () -> Unit,
    modifier: Modifier = Modifier
) {
    val cs = MaterialTheme.colorScheme
    var showAddContextMenu by remember { mutableStateOf(false) }
    var showFolderDialog by remember { mutableStateOf(false) }
    var showModelPicker by remember { mutableStateOf(false) }
    var showPermissionMenu by remember { mutableStateOf(false) }

    val modelsList = modelCatalog.models.ifEmpty { ModelCatalogManager.builtinModels() }
    val matchedModel = modelsList.find {
        it.id.equals(selectedModel, ignoreCase = true) ||
            it.variantIds.values.any { v -> v.equals(selectedModel, ignoreCase = true) }
    }
    val modelDisplayName = matchedModel?.displayName ?: selectedModel
    val modelProvider = matchedModel?.provider ?: if (selectedModel.contains("claude", true)) "claude" else "gemini"
    val effortLabel = ModelCatalogManager.effortLabel(selectedEffort)

    val text = value.text
    val lastWord = text.substringAfterLast(' ').substringAfterLast('\n')
    val showSlashSuggestions = lastWord.startsWith("/") && lastWord.length <= 28
    val isDriveSearchMode = lastWord.startsWith("@drive:", ignoreCase = true) || lastWord.equals("@drive", ignoreCase = true)
    val isFileSearchMode = lastWord.startsWith("@file:", ignoreCase = true)
    val isDirSearchMode = lastWord.startsWith("@dir:", ignoreCase = true)
    val isConvSearchMode = lastWord.startsWith("@conv:", ignoreCase = true)
    val showAtRootBrowse = lastWord == "@"
    val showAtFileFallback = lastWord.startsWith("@") && !showAtRootBrowse && !isDriveSearchMode && !isFileSearchMode && !isDirSearchMode && !isConvSearchMode && mentionableFiles.isNotEmpty()

    val driveQuery = remember(lastWord, isDriveSearchMode) {
        if (!isDriveSearchMode) ""
        else lastWord.removePrefix("@drive:").removePrefix("@drive").trim()
    }

    LaunchedEffect(isDriveSearchMode, driveQuery) {
        if (isDriveSearchMode) {
            onSearchDriveFiles(driveQuery)
        }
    }

    val updateTextToEnd: (String) -> Unit = { next ->
        onValueChange(TextFieldValue(text = next, selection = TextRange(next.length)))
    }

    // Only show extra chip bar for active leading slash command OR remote PC chips not already rendered inline inside text!
    val externalLinkChips = remember(text, remoteDraftChips, resolvedDriveLabels) {
        val inlineLabels = mutableSetOf<String>()
        DRIVE_MENTION_MD_REGEX.findAll(text).forEach { inlineLabels.add(it.groupValues[1].lowercase()) }
        val textWithoutMd = DRIVE_MENTION_MD_REGEX.replace(text, "")
        RAW_DRIVE_URL_REGEX.findAll(textWithoutMd).forEach { m ->
            val url = m.value.trimEnd('.', ',', ';', ')', ']')
            val fid = DRIVE_ID_EXTRACT_REGEX.find(url)?.groupValues?.getOrNull(1)
            val resolved = fid?.let { resolvedDriveLabels[it] }
            if (resolved != null) inlineLabels.add(resolved.lowercase())
            inlineLabels.add(url.lowercase())
        }
        remoteDraftChips.filter { rc ->
            rc.provider != "drive" || (rc.label.lowercase() !in inlineLabels && rc.url.lowercase() !in inlineLabels)
        }
    }

    // Active leading slash command pill (like "🌐 browser" in Antigravity Zin!)
    val activeLeadingSlash = remember(text) {
        val firstToken = text.trimStart().substringBefore(' ').substringBefore('\n')
        if (firstToken.startsWith("/") && (text.trimStart().length > firstToken.length)) {
            SLASH_COMMANDS.find { it.cmd.equals(firstToken, ignoreCase = true) }
        } else null
    }

    // Active account low-quota warning gauge icon next to Model (matches Antigravity Zin!)
    val activeQuotaAccount = remember(quotaAccounts) {
        quotaAccounts.find { it.isActive } ?: quotaAccounts.firstOrNull()
    }
    val isQuotaLow = remember(activeQuotaAccount) {
        val g5 = activeQuotaAccount?.gemini5h?.percentLeft ?: 100
        val gw = activeQuotaAccount?.geminiWeekly?.percentLeft ?: 100
        g5 <= 25 || gw <= 25
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(cs.background)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        // 1. Official Antigravity Zin `/` Actions & Skills Popup (all 23 commands & skills!)
        if (showSlashSuggestions) {
            val q = lastWord.removePrefix("/")
            val matches = SLASH_COMMANDS.filter {
                q.isBlank() || it.label.contains(q, ignoreCase = true) || it.desc.contains(q, ignoreCase = true)
            }
            if (matches.isNotEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 260.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(cs.surface)
                        .border(1.dp, cs.outline, RoundedCornerShape(14.dp))
                        .verticalScroll(rememberScrollState())
                        .padding(6.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    matches.forEach { item ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(9.dp))
                                .clickable {
                                    val prefix = text.dropLast(lastWord.length)
                                    updateTextToEnd("$prefix${item.cmd} ")
                                }
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(9.dp)
                        ) {
                            if (item.isDrive) {
                                GoogleDriveTriangleIcon(size = 15.dp)
                            } else {
                                Icon(item.icon, contentDescription = null, tint = cs.onSurfaceVariant, modifier = Modifier.size(15.dp))
                            }
                            Text(
                                text = item.label,
                                color = cs.onSurface,
                                fontWeight = FontWeight.Medium,
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 1
                            )
                            Text(
                                text = item.desc,
                                color = cs.onSurfaceVariant,
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            if (item.badge != null) {
                                Text(
                                    text = item.badge,
                                    fontSize = 10.sp,
                                    color = cs.onSurfaceVariant.copy(alpha = 0.72f),
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
            }
        }

        // 2. Official Antigravity Zin `@` Browse & Plugins Menu (Frames 00:10-00:14)
        if (showAtRootBrowse) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 270.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(cs.surface)
                    .border(1.dp, cs.outline, RoundedCornerShape(14.dp))
                    .verticalScroll(rememberScrollState())
                    .padding(6.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = "Browse",
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant.copy(alpha = 0.75f),
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                )
                MentionCategoryRow(Icons.Outlined.Description, "Files", "Search workspace files") {
                    updateTextToEnd("${text.dropLast(1)}@file:")
                }
                MentionCategoryRow(Icons.Outlined.Folder, "Directories", "Search workspace folders") {
                    updateTextToEnd("${text.dropLast(1)}@dir:")
                }
                MentionCategoryRow(Icons.Outlined.Gavel, "Rules", "Browse rules") {
                    updateTextToEnd("${text.dropLast(1)}@.agents/rules/ ")
                }
                MentionCategoryRow(Icons.Outlined.ChatBubbleOutline, "Conversation", "Search conversations") {
                    updateTextToEnd("${text.dropLast(1)}@conv:")
                }
                MentionCategoryRow(Icons.Outlined.Terminal, "Terminal", "Reference terminal output") {
                    updateTextToEnd("${text.dropLast(1)}@terminal ")
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(9.dp))
                        .clickable { updateTextToEnd("${text.dropLast(1)}@drive:") }
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(9.dp)
                ) {
                    GoogleDriveTriangleIcon(size = 15.dp)
                    Text("Google Drive", color = cs.onSurface, fontWeight = FontWeight.Medium, style = MaterialTheme.typography.bodySmall)
                }

                HorizontalDivider(color = cs.outline.copy(alpha = 0.45f), modifier = Modifier.padding(vertical = 4.dp))
                Text(
                    text = "Plugins",
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant.copy(alpha = 0.75f),
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(9.dp))
                        .clickable { updateTextToEnd("${text.dropLast(1)}@drive:") }
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(9.dp)
                ) {
                    GoogleDriveTriangleIcon(size = 15.dp)
                    Text("Google Drive", color = cs.onSurface, fontWeight = FontWeight.Medium, style = MaterialTheme.typography.bodySmall)
                    Text(
                        "Search, upload, download, and share files.",
                        color = cs.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                }
                MentionCategoryRow(Icons.Outlined.Groups, "Swarm", "Unlock the power of agent swarms.") {
                    updateTextToEnd("${text.dropLast(1)}/swarm ")
                }
            }
        }

        // 3. Official Antigravity Zin Live `@drive:` Google Drive File & Folder Picker (Frames 00:36-00:44!)
        if (isDriveSearchMode) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 260.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(cs.surface)
                    .border(1.dp, cs.outline, RoundedCornerShape(14.dp))
                    .padding(6.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    driveSearchResults.forEach { item ->
                        val dateLabel = formatDriveModifiedDate(item.modifiedTime)
                        val subtitle = buildString {
                            if (item.isFolder) append("Folder")
                            else if (item.mimeType.contains("document")) append("Google Docs")
                            else if (item.mimeType.contains("spreadsheet")) append("Google Sheets")
                            if (dateLabel.isNotBlank()) {
                                if (isNotEmpty()) append(" · ")
                                append(dateLabel)
                            }
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(9.dp))
                                .clickable {
                                    val prefix = text.dropLast(lastWord.length)
                                    val mentionToken = "@[${item.name}](${item.webViewLink}) "
                                    updateTextToEnd("$prefix$mentionToken")
                                }
                                .padding(horizontal = 10.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            if (item.isFolder) {
                                Icon(Icons.Outlined.Folder, null, tint = Color(0xFF9AA4B2), modifier = Modifier.size(16.dp))
                            } else {
                                GoogleDriveTriangleIcon(size = 15.dp)
                            }
                            Text(
                                text = item.name,
                                color = cs.onSurface,
                                fontWeight = FontWeight.Medium,
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            if (subtitle.isNotBlank()) {
                                Text(
                                    text = subtitle,
                                    color = cs.onSurfaceVariant.copy(alpha = 0.72f),
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                    if (!isSearchingDriveFiles && driveSearchResults.isEmpty()) {
                        Text(
                            text = "Không tìm thấy tệp Google Drive phù hợp (hãy đăng nhập Google Drive).",
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                        )
                    }
                }
                if (isSearchingDriveFiles) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(13.dp), strokeWidth = 1.8.dp)
                        Text("Searching…", fontSize = 11.5.sp, color = cs.onSurfaceVariant)
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Chạm để gắn link Google Drive",
                        fontSize = 10.5.sp,
                        color = cs.onSurfaceVariant.copy(alpha = 0.65f)
                    )
                    Text(
                        text = "Đóng",
                        fontSize = 11.sp,
                        color = cs.primary,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable { updateTextToEnd(text.dropLast(lastWord.length)) }
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }
        }

        // 4. `@file:`, `@dir:`, `@conv:`, or inline `@path` workspace search
        if (isFileSearchMode || showAtFileFallback) {
            val q = if (isFileSearchMode) lastWord.removePrefix("@file:") else lastWord.removePrefix("@")
            val matches = mentionableFiles.filter { q.isBlank() || it.contains(q, ignoreCase = true) }.take(8)
            if (matches.isNotEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 220.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(cs.surface)
                        .border(1.dp, cs.outline, RoundedCornerShape(14.dp))
                        .verticalScroll(rememberScrollState())
                        .padding(6.dp)
                ) {
                    matches.forEach { path ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable {
                                    val prefix = text.dropLast(lastWord.length)
                                    updateTextToEnd("$prefix@$path ")
                                }
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Outlined.Description, contentDescription = null, tint = cs.primary, modifier = Modifier.size(15.dp))
                            Text(path, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }

        if (isDirSearchMode) {
            val q = lastWord.removePrefix("@dir:")
            val dirs = remember(mentionableFiles, q) {
                mentionableFiles
                    .mapNotNull { it.substringBeforeLast('/', "").takeIf { d -> d.isNotBlank() } }
                    .distinct()
                    .filter { q.isBlank() || it.contains(q, ignoreCase = true) }
                    .take(8)
            }
            if (dirs.isNotEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(cs.surface)
                        .border(1.dp, cs.outline, RoundedCornerShape(14.dp))
                        .padding(6.dp)
                ) {
                    dirs.forEach { dir ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable {
                                    val prefix = text.dropLast(lastWord.length)
                                    updateTextToEnd("$prefix@$dir/ ")
                                }
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Outlined.Folder, contentDescription = null, tint = cs.primary, modifier = Modifier.size(15.dp))
                            Text(dir, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }

        if (isConvSearchMode && threadsForMention.isNotEmpty()) {
            val q = lastWord.removePrefix("@conv:")
            val matches = threadsForMention.filter { q.isBlank() || it.title.contains(q, ignoreCase = true) }.take(8)
            if (matches.isNotEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(cs.surface)
                        .border(1.dp, cs.outline, RoundedCornerShape(14.dp))
                        .padding(6.dp)
                ) {
                    matches.forEach { conv ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable {
                                    val prefix = text.dropLast(lastWord.length)
                                    updateTextToEnd("$prefix@[${conv.title}](conversation://${conv.nativeConversationId ?: conv.id}) ")
                                }
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Outlined.ChatBubbleOutline, contentDescription = null, tint = cs.primary, modifier = Modifier.size(15.dp))
                            Text(conv.title, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }

        // Unified Antigravity Desktop Composer Card
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(cs.surface)
                .border(1.dp, cs.outline, RoundedCornerShape(18.dp))
                .padding(start = 12.dp, end = 10.dp, top = 10.dp, bottom = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Top context strip inside card: attached image thumbnails + active workspace folder chip + live agent/delivery status pill!
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(7.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                attachments.forEach { att ->
                    if (att.isImage) {
                        AttachmentImageThumb(
                            attachment = att,
                            onRemove = { onRemoveAttachment(att.id) }
                        )
                    } else {
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(cs.surfaceVariant)
                                .border(1.dp, cs.outline, RoundedCornerShape(10.dp))
                                .padding(horizontal = 8.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Icon(Icons.Outlined.AttachFile, null, tint = cs.primary, modifier = Modifier.size(14.dp))
                            Text(att.name, style = MaterialTheme.typography.labelSmall, color = cs.onSurface, maxLines = 1)
                            Icon(
                                Icons.Outlined.Close,
                                contentDescription = "Gỡ tệp",
                                tint = cs.onSurfaceVariant,
                                modifier = Modifier
                                    .size(14.dp)
                                    .clickable { onRemoveAttachment(att.id) }
                            )
                        }
                    }
                }

                // Live PC-originated draft attachments (images/files currently attached in Antigravity Zin composer!)
                val showRemoteAtts = if (attachments.isEmpty()) remoteDraftAttachments else remoteDraftAttachments.filter { r ->
                    attachments.none { it.stagedOnPc && it.name.equals(r.name, ignoreCase = true) }
                }
                showRemoteAtts.forEachIndexed { rIdx, ratt ->
                    if (ratt.isImage) {
                        RemoteDraftImageThumb(
                            attachment = ratt,
                            onRemove = { onRemoveRemoteAttachment(ratt.id, rIdx) }
                        )
                    } else {
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(cs.surfaceVariant)
                                .border(1.dp, cs.outline, RoundedCornerShape(10.dp))
                                .padding(horizontal = 8.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Icon(Icons.Outlined.AttachFile, null, tint = cs.primary, modifier = Modifier.size(14.dp))
                            Text(ratt.name, style = MaterialTheme.typography.labelSmall, color = cs.onSurface, maxLines = 1)
                            Icon(
                                Icons.Outlined.Close,
                                contentDescription = "Gỡ tệp",
                                tint = cs.onSurfaceVariant,
                                modifier = Modifier
                                    .size(14.dp)
                                    .clickable { onRemoveRemoteAttachment(ratt.id, rIdx) }
                            )
                        }
                    }
                }

                // Project selector pill (exact spot from user screenshot)
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(cs.surfaceVariant.copy(alpha = 0.7f))
                        .border(1.dp, cs.outline.copy(alpha = 0.8f), RoundedCornerShape(10.dp))
                        .clickable { showFolderDialog = true }
                        .padding(horizontal = 8.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Icon(Icons.Outlined.Folder, null, tint = cs.onSurfaceVariant, modifier = Modifier.size(13.dp))
                    Text(
                        text = selectedProject ?: "Chọn dự án",
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Icon(Icons.Outlined.KeyboardArrowDown, null, tint = cs.onSurfaceVariant, modifier = Modifier.size(13.dp))
                }

                // Live Agent & Delivery Status Pill right beside the project selector pill!
                ComposerStatusPill(
                    status = composerStatus,
                    onRetryFailedSend = onRetryFailedSend
                )
            }

            // Slash Action Chip or remote PC chips not already rendered inline inside the prompt text
            if (externalLinkChips.isNotEmpty() || activeLeadingSlash != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (activeLeadingSlash != null) {
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(cs.surfaceVariant.copy(alpha = 0.85f))
                                .border(1.dp, cs.outline.copy(alpha = 0.7f), RoundedCornerShape(8.dp))
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            if (activeLeadingSlash.isDrive) {
                                GoogleDriveTriangleIcon(size = 14.dp)
                            } else {
                                Icon(activeLeadingSlash.icon, null, tint = cs.onSurface, modifier = Modifier.size(14.dp))
                            }
                            Text(
                                text = activeLeadingSlash.label,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = cs.onSurface
                            )
                        }
                    }
                    externalLinkChips.forEach { chip ->
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(AgyColors.LinkBlue.copy(alpha = 0.12f))
                                .border(1.dp, AgyColors.LinkBlue.copy(alpha = 0.35f), RoundedCornerShape(8.dp))
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            if (chip.provider == "drive") {
                                GoogleDriveTriangleIcon(size = 14.dp)
                            } else {
                                Icon(Icons.Outlined.Public, null, tint = AgyColors.LinkBlue, modifier = Modifier.size(14.dp))
                            }
                            Text(
                                text = chip.label,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Medium,
                                color = AgyColors.LinkBlue,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (chip.url.isNotBlank() && text.contains(chip.url)) {
                                Icon(
                                    Icons.Outlined.Close,
                                    contentDescription = "Gỡ liên kết",
                                    tint = AgyColors.LinkBlue.copy(alpha = 0.75f),
                                    modifier = Modifier
                                        .size(13.dp)
                                        .clickable {
                                            val mdToken = "@[${chip.label}](${chip.url})"
                                            val cleaned = text
                                                .replace(mdToken, "")
                                                .replace(chip.url, "")
                                                .replace(Regex("  +"), " ")
                                                .trimStart()
                                            updateTextToEnd(cleaned)
                                        }
                                )
                            }
                        }
                    }
                }
            }

            // Multi-line Prompt Text Input with inline Google Drive logo + blue link rendering (exact match to Antigravity Zin!)
            val drivePainter = rememberVectorPainter(GoogleDriveLogoVector)
            var inputTextLayout by remember { mutableStateOf<TextLayoutResult?>(null) }
            val driveTransformResult = remember(text, resolvedDriveLabels) {
                transformTextWithInlineDrive(text, resolvedDriveLabels, AgyColors.LinkBlue)
            }
            val driveIconAnchors = driveTransformResult.second
            val inlineDriveVisualTransformation = remember(driveTransformResult) {
                VisualTransformation { driveTransformResult.first }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 42.dp, max = 140.dp)
                    .padding(horizontal = 2.dp),
                contentAlignment = Alignment.TopStart
            ) {
                if (text.isEmpty()) {
                    Text(
                        text = placeholder,
                        style = MaterialTheme.typography.bodyMedium,
                        color = cs.onSurfaceVariant.copy(alpha = 0.8f),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                BasicTextField(
                    value = value,
                    onValueChange = onValueChange,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(
                        color = cs.onSurface,
                        lineHeight = 21.sp
                    ),
                    visualTransformation = inlineDriveVisualTransformation,
                    onTextLayout = { inputTextLayout = it },
                    cursorBrush = SolidColor(cs.primary),
                    decorationBox = { innerTextField ->
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .drawWithContent {
                                    drawContent()
                                    val layout = inputTextLayout
                                    if (layout != null && driveIconAnchors.isNotEmpty()) {
                                        val maxIdx = layout.layoutInput.text.length
                                        val iconPx = 13.5.dp.toPx()
                                        val iconSize = androidx.compose.ui.geometry.Size(iconPx, iconPx)
                                        for (anchor in driveIconAnchors) {
                                            if (anchor in 0 until maxIdx) {
                                                val box = runCatching { layout.getBoundingBox(anchor) }.getOrNull() ?: continue
                                                val drawY = box.top + ((box.height - iconPx) / 2f)
                                                val drawX = box.left + 1.dp.toPx()
                                                translate(left = drawX, top = drawY) {
                                                    with(drivePainter) {
                                                        draw(size = iconSize)
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                        ) {
                            innerTextField()
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )
            }

            // Bottom Toolbar INSIDE the Composer Card — faithful to official Antigravity Desktop
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // [+] Add Context Menu Button
                Box {
                    IconButton(
                        onClick = { showAddContextMenu = true },
                        modifier = Modifier.size(30.dp)
                    ) {
                        Icon(
                            Icons.Outlined.Add,
                            contentDescription = "Add Context",
                            tint = cs.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    DropdownMenu(
                        expanded = showAddContextMenu,
                        onDismissRequest = { showAddContextMenu = false },
                        containerColor = cs.surfaceVariant
                    ) {
                        Text(
                            text = "Add Context",
                            style = MaterialTheme.typography.labelMedium,
                            color = cs.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                        )
                        HorizontalDivider(color = cs.outline.copy(alpha = 0.5f))
                        DropdownMenuItem(
                            leadingIcon = { Icon(Icons.Outlined.AttachFile, null, modifier = Modifier.size(18.dp)) },
                            text = { Text("Files (Ảnh / Tệp)") },
                            onClick = {
                                showAddContextMenu = false
                                onPickAttachment()
                            }
                        )
                        DropdownMenuItem(
                            leadingIcon = { Icon(Icons.Outlined.Folder, null, modifier = Modifier.size(18.dp)) },
                            text = { Text("Folder (Chọn dự án)") },
                            onClick = {
                                showAddContextMenu = false
                                showFolderDialog = true
                            }
                        )
                        DropdownMenuItem(
                            leadingIcon = { Icon(Icons.Outlined.AlternateEmail, null, modifier = Modifier.size(18.dp)) },
                            text = { Text("Mentions (@tệp)") },
                            onClick = {
                                showAddContextMenu = false
                                val sep = if (text.isNotEmpty() && !text.endsWith(" ") && !text.endsWith("\n")) " " else ""
                                updateTextToEnd("$text$sep@")
                            }
                        )
                        DropdownMenuItem(
                            leadingIcon = { Icon(Icons.Outlined.CheckBox, null, modifier = Modifier.size(18.dp)) },
                            text = { Text("Actions (/lệnh)") },
                            onClick = {
                                showAddContextMenu = false
                                val sep = if (text.isNotEmpty() && !text.endsWith(" ") && !text.endsWith("\n")) " " else ""
                                updateTextToEnd("$text$sep/")
                            }
                        )
                        DropdownMenuItem(
                            leadingIcon = { Icon(Icons.Outlined.Public, null, modifier = Modifier.size(18.dp)) },
                            text = { Text("Browser") },
                            onClick = {
                                showAddContextMenu = false
                                val sep = if (text.isNotEmpty() && !text.endsWith(" ") && !text.endsWith("\n")) " " else ""
                                updateTextToEnd("$text$sep/browser ")
                            }
                        )
                        DropdownMenuItem(
                            leadingIcon = { GoogleDriveTriangleIcon(size = 17.dp) },
                            text = { Text("Drive") },
                            onClick = {
                                showAddContextMenu = false
                                val sep = if (text.isNotEmpty() && !text.endsWith(" ") && !text.endsWith("\n")) " " else ""
                                updateTextToEnd("$text$sep@drive:")
                            }
                        )
                    }
                }

                // [✦ Gemini Neon Extra High ⌄] Model Picker Trigger — uses full available space without truncation
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { showModelPicker = true }
                        .padding(horizontal = 4.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    ModelProviderGlyph(provider = modelProvider, size = 15.dp)
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = buildAnnotatedString {
                            withStyle(SpanStyle(color = cs.onSurface, fontWeight = FontWeight.Medium)) {
                                append(modelDisplayName)
                            }
                            append(" ")
                            withStyle(SpanStyle(color = cs.onSurfaceVariant, fontWeight = FontWeight.Normal)) {
                                append(effortLabel)
                            }
                        },
                        fontSize = 12.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (isQuotaLow) {
                        Spacer(Modifier.width(4.dp))
                        Icon(
                            Icons.Outlined.Speed,
                            contentDescription = "Hạn mức thấp",
                            tint = Color(0xFFF59E0B),
                            modifier = Modifier.size(14.dp)
                        )
                    }
                    Icon(
                        Icons.Outlined.KeyboardArrowDown,
                        contentDescription = null,
                        tint = cs.onSurfaceVariant,
                        modifier = Modifier.size(15.dp)
                    )
                }

                // [🛡 Turbo / Review ⌄] Permission Selector
                Box {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { showPermissionMenu = true }
                            .padding(horizontal = 4.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Outlined.Shield,
                            contentDescription = null,
                            tint = if (permissionPreset == PermissionPreset.TURBO) cs.onSurfaceVariant else cs.primary,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(Modifier.width(3.dp))
                        Text(
                            text = if (permissionPreset == PermissionPreset.TURBO) "Turbo" else "Review",
                            fontSize = 12.sp,
                            color = cs.onSurfaceVariant,
                            maxLines = 1
                        )
                        Icon(
                            Icons.Outlined.KeyboardArrowDown,
                            contentDescription = null,
                            tint = cs.onSurfaceVariant,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                    DropdownMenu(
                        expanded = showPermissionMenu,
                        onDismissRequest = { showPermissionMenu = false },
                        containerColor = cs.surfaceVariant
                    ) {
                        DropdownMenuItem(
                            text = { Text("Turbo (Tự động thực thi)") },
                            onClick = {
                                onSelectPermission(PermissionPreset.TURBO)
                                showPermissionMenu = false
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Review (Hỏi duyệt trước khi sửa)") },
                            onClick = {
                                onSelectPermission(PermissionPreset.REQUEST_REVIEW)
                                showPermissionMenu = false
                            }
                        )
                    }
                }

                // Mic button
                IconButton(onClick = onVoiceInput, modifier = Modifier.size(30.dp)) {
                    Icon(
                        Icons.Outlined.Mic,
                        contentDescription = "Đọc giọng nói",
                        tint = cs.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }

                Spacer(Modifier.width(3.dp))

                // Blue circular ArrowForward Send/Queue button + Red Stop button when running
                val canSend = text.isNotBlank() || attachments.isNotEmpty()
                if (isRunning) {
                    if (canSend) {
                        Box(
                            modifier = Modifier
                                .size(32.dp)
                                .clip(CircleShape)
                                .background(cs.primary)
                                .clickable(onClick = onSend),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                Icons.AutoMirrored.Outlined.ArrowForward,
                                contentDescription = "Xếp hàng gửi sau khi xong",
                                tint = Color.White,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                        Spacer(Modifier.width(5.dp))
                    }
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(AgyColors.DangerRed)
                            .clickable(onClick = onStop),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Outlined.Stop, contentDescription = "Dừng", tint = Color.White, modifier = Modifier.size(17.dp))
                    }
                } else {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(if (canSend) cs.primary else cs.primary.copy(alpha = 0.42f))
                            .clickable(enabled = canSend, onClick = onSend),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.AutoMirrored.Outlined.ArrowForward,
                            contentDescription = "Gửi lệnh",
                            tint = if (canSend) Color.White else Color.White.copy(alpha = 0.78f),
                            modifier = Modifier.size(17.dp)
                        )
                    }
                }
            }
        }

        if (showModelPicker) {
            ModelPickerSheet(
                catalog = modelCatalog,
                selectedModelId = selectedModel,
                selectedEffort = selectedEffort,
                isRefreshing = isRefreshingModels,
                quotaAccounts = quotaAccounts,
                onRefresh = onRefreshModels,
                onSelect = onSelectModelAndEffort,
                onViewUsage = onViewUsage,
                onDismiss = { showModelPicker = false }
            )
        }

        if (showFolderDialog) {
            AlertDialog(
                onDismissRequest = { showFolderDialog = false },
                title = { Text("Chọn thư mục dự án (Workspace)") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (selectedProject == null) cs.primary.copy(alpha = 0.16f) else Color.Transparent)
                                .clickable { onSelectProject(null); showFolderDialog = false }
                                .padding(horizontal = 10.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Không chọn dự án (Hỏi đáp chung)", style = MaterialTheme.typography.bodyMedium)
                        }
                        projects.forEach { proj ->
                            val picked = proj.name == selectedProject
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (picked) cs.primary.copy(alpha = 0.16f) else Color.Transparent)
                                    .clickable { onSelectProject(proj.name); showFolderDialog = false }
                                    .padding(horizontal = 10.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(Icons.Outlined.Folder, null, tint = if (picked) cs.primary else cs.onSurfaceVariant, modifier = Modifier.size(18.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(proj.name, style = MaterialTheme.typography.bodyMedium, fontWeight = if (picked) FontWeight.SemiBold else FontWeight.Normal)
                                    Text("${proj.fileCount} tệp · ☁ Drive", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                                }
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { showFolderDialog = false }) { Text("Đóng") }
                }
            )
        }
    }
}

@Composable
private fun ComposerStatusPill(
    status: ComposerStatusState,
    onRetryFailedSend: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    var showDetail by remember { mutableStateOf(false) }

    val accentColor = when (status.kind) {
        ComposerStatusKind.READY -> Color(0xFF34D399)
        ComposerStatusKind.THINKING -> Color(0xFF818CF8)
        ComposerStatusKind.PLANNING -> Color(0xFF38BDF8)
        ComposerStatusKind.EXECUTING -> Color(0xFF60A5FA)
        ComposerStatusKind.REVIEW -> Color(0xFFFBBF24)
        ComposerStatusKind.FINISHED -> Color(0xFF22C55E)
        ComposerStatusKind.SENDING -> Color(0xFF3B82F6)
        ComposerStatusKind.SENT -> Color(0xFF34D399)
        ComposerStatusKind.FAILED_TO_SEND -> Color(0xFFEF4444)
        ComposerStatusKind.WAITING_APPROVAL -> Color(0xFFFB923C)
        ComposerStatusKind.QUEUED -> Color(0xFF93C5FD)
        ComposerStatusKind.STOPPING -> Color(0xFFF59E0B)
        ComposerStatusKind.STOPPED -> Color(0xFF9CA3AF)
        ComposerStatusKind.SYNCING -> Color(0xFF2DD4BF)
        ComposerStatusKind.RECONNECTING -> Color(0xFFF59E0B)
        ComposerStatusKind.OFFLINE -> Color(0xFFF87171)
        ComposerStatusKind.ERROR -> Color(0xFFEF4444)
    }

    Box {
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(10.dp))
                .background(accentColor.copy(alpha = 0.13f))
                .border(1.dp, accentColor.copy(alpha = 0.36f), RoundedCornerShape(10.dp))
                .clickable { showDetail = true }
                .padding(horizontal = 8.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            when (status.kind) {
                ComposerStatusKind.SENDING -> {
                    val frac = status.progressPercent?.let { (it.coerceIn(0, 100) / 100f) }
                    if (frac != null) {
                        CircularProgressIndicator(
                            progress = { frac },
                            modifier = Modifier.size(11.dp),
                            strokeWidth = 1.6.dp,
                            color = accentColor,
                            trackColor = accentColor.copy(alpha = 0.25f)
                        )
                    } else {
                        CircularProgressIndicator(
                            modifier = Modifier.size(11.dp),
                            strokeWidth = 1.6.dp,
                            color = accentColor
                        )
                    }
                }
                ComposerStatusKind.THINKING,
                ComposerStatusKind.EXECUTING,
                ComposerStatusKind.STOPPING,
                ComposerStatusKind.RECONNECTING,
                ComposerStatusKind.SYNCING -> {
                    CircularProgressIndicator(
                        modifier = Modifier.size(11.dp),
                        strokeWidth = 1.6.dp,
                        color = accentColor
                    )
                }
                ComposerStatusKind.FINISHED,
                ComposerStatusKind.SENT -> {
                    Icon(Icons.Outlined.CheckCircle, contentDescription = null, tint = accentColor, modifier = Modifier.size(12.dp))
                }
                ComposerStatusKind.FAILED_TO_SEND,
                ComposerStatusKind.ERROR -> {
                    Icon(Icons.Outlined.ErrorOutline, contentDescription = null, tint = accentColor, modifier = Modifier.size(12.dp))
                }
                ComposerStatusKind.REVIEW -> {
                    Icon(Icons.Outlined.RateReview, contentDescription = null, tint = accentColor, modifier = Modifier.size(12.dp))
                }
                ComposerStatusKind.PLANNING -> {
                    Icon(Icons.Outlined.ViewList, contentDescription = null, tint = accentColor, modifier = Modifier.size(12.dp))
                }
                ComposerStatusKind.QUEUED -> {
                    Icon(Icons.Outlined.Schedule, contentDescription = null, tint = accentColor, modifier = Modifier.size(12.dp))
                }
                ComposerStatusKind.OFFLINE -> {
                    Icon(Icons.Outlined.CloudOff, contentDescription = null, tint = accentColor, modifier = Modifier.size(12.dp))
                }
                ComposerStatusKind.READY,
                ComposerStatusKind.WAITING_APPROVAL,
                ComposerStatusKind.STOPPED -> {
                    Box(
                        modifier = Modifier
                            .size(6.5.dp)
                            .clip(CircleShape)
                            .background(accentColor)
                    )
                }
            }
            Text(
                text = status.shortLabel(),
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                color = accentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        DropdownMenu(
            expanded = showDetail,
            onDismissRequest = { showDetail = false },
            containerColor = cs.surfaceVariant
        ) {
            Column(
                modifier = Modifier
                    .padding(horizontal = 14.dp, vertical = 10.dp)
                    .width(230.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(accentColor)
                    )
                    Text(
                        text = status.bilingualTitle(),
                        style = MaterialTheme.typography.labelMedium,
                        color = accentColor,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                if (status.detail.isNotBlank()) {
                    Text(
                        text = status.detail,
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant
                    )
                }
                if (status.canRetry) {
                    Spacer(Modifier.size(2.dp))
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(cs.primary.copy(alpha = 0.16f))
                            .clickable {
                                showDetail = false
                                onRetryFailedSend()
                            }
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Icon(Icons.Outlined.Refresh, null, tint = cs.primary, modifier = Modifier.size(14.dp))
                        Text("Thử gửi lại", style = MaterialTheme.typography.labelSmall, color = cs.primary, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

@Composable
private fun MentionCategoryRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(9.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(9.dp)
    ) {
        Icon(icon, contentDescription = null, tint = cs.onSurfaceVariant, modifier = Modifier.size(15.dp))
        Text(
            text = title,
            color = cs.onSurface,
            fontWeight = FontWeight.Medium,
            style = MaterialTheme.typography.bodySmall,
            maxLines = 1
        )
        Text(
            text = subtitle,
            color = cs.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun AttachmentImageThumb(
    attachment: ComposerAttachment,
    onRemove: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val bitmap = remember(attachment.localPath) {
        runCatching {
            val opts = BitmapFactory.Options().apply { inSampleSize = 4 }
            BitmapFactory.decodeFile(attachment.localPath, opts)?.asImageBitmap()
        }.getOrNull()
    }
    Box(modifier = Modifier.size(48.dp)) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .align(Alignment.BottomStart)
                .clip(RoundedCornerShape(10.dp))
                .background(cs.surfaceVariant)
                .border(1.dp, cs.outline, RoundedCornerShape(10.dp)),
            contentAlignment = Alignment.Center
        ) {
            if (bitmap != null) {
                Image(
                    bitmap = bitmap,
                    contentDescription = attachment.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Icon(Icons.Outlined.AttachFile, null, tint = cs.primary, modifier = Modifier.size(18.dp))
            }
        }
        Box(
            modifier = Modifier
                .size(18.dp)
                .align(Alignment.TopEnd)
                .clip(CircleShape)
                .background(Color(0xFF1F232B))
                .border(1.dp, cs.outline, CircleShape)
                .clickable(onClick = onRemove),
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Outlined.Close, contentDescription = "Gỡ ảnh", tint = Color.White, modifier = Modifier.size(11.dp))
        }
    }
}

@Composable
private fun RemoteDraftImageThumb(
    attachment: RemoteDraftAttachment,
    onRemove: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val bitmap = remember(attachment.id, attachment.thumbBase64) {
        if (attachment.thumbBase64.isBlank()) null
        else runCatching {
            val bytes = Base64.decode(attachment.thumbBase64, Base64.DEFAULT)
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
        }.getOrNull()
    }
    Box(modifier = Modifier.size(48.dp)) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .align(Alignment.BottomStart)
                .clip(RoundedCornerShape(10.dp))
                .background(cs.surfaceVariant)
                .border(1.dp, cs.outline, RoundedCornerShape(10.dp)),
            contentAlignment = Alignment.Center
        ) {
            if (bitmap != null) {
                Image(
                    bitmap = bitmap,
                    contentDescription = attachment.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Icon(Icons.Outlined.AttachFile, null, tint = cs.primary, modifier = Modifier.size(18.dp))
            }
        }
        Box(
            modifier = Modifier
                .size(18.dp)
                .align(Alignment.TopEnd)
                .clip(CircleShape)
                .background(Color(0xFF1F232B))
                .border(1.dp, cs.outline, CircleShape)
                .clickable(onClick = onRemove),
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Outlined.Close, contentDescription = "Gỡ ảnh PC", tint = Color.White, modifier = Modifier.size(11.dp))
        }
    }
}
