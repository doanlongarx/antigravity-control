package com.antigravity.control.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.antigravity.control.ui.theme.AgyColors
import kotlinx.coroutines.delay

internal sealed class MdBlock {
    data class Paragraph(val text: String) : MdBlock()
    data class Heading(val level: Int, val text: String) : MdBlock()
    data class Bullet(val indent: Int, val text: String) : MdBlock()
    data class OrderedItem(val number: String, val indent: Int, val text: String) : MdBlock()
    data class Blockquote(val text: String) : MdBlock()
    data object Divider : MdBlock()
    data class Table(val headers: List<String>, val rows: List<List<String>>) : MdBlock()
    data class CodeBlock(val lang: String, val code: String) : MdBlock()
}

internal data class ParsedMdBlock(
    val block: MdBlock,
    val hadBlankLineBefore: Boolean = false
)

private val ORDERED_REGEX = Regex("^(\\s*)(\\d+)\\.\\s+(.*)$")
private val BULLET_REGEX = Regex("^(\\s*)[-*+]\\s+(.*)$")
private val HEADING_REGEX = Regex("^#{1,6}\\s+.*$")
private val TABLE_SEP_REGEX = Regex("^\\|?\\s*:?-+:?\\s*(\\|\\s*:?-+:?\\s*)+\\|?$")

private fun isBlockBoundary(line: String, nextLine: String?): Boolean {
    val nt = line.trim()
    return nt.isEmpty() ||
        nt.startsWith("```") ||
        HEADING_REGEX.matches(nt) ||
        nt.startsWith(">") ||
        nt == "---" || nt == "***" || nt == "___" ||
        BULLET_REGEX.matches(line) ||
        ORDERED_REGEX.matches(line) ||
        (nt.contains("|") && nextLine != null && TABLE_SEP_REGEX.matches(nextLine.trim()))
}

internal fun parseMarkdownBlocks(raw: String): List<ParsedMdBlock> {
    val lines = raw.replace("\r\n", "\n").replace('\r', '\n').split("\n")
    val blocks = mutableListOf<ParsedMdBlock>()
    var inCode = false
    var codeLang = ""
    val codeBuf = StringBuilder()
    var pendingBlankLine = false
    var i = 0

    fun pushBlock(block: MdBlock) {
        blocks.add(ParsedMdBlock(block = block, hadBlankLineBefore = blocks.isNotEmpty() && pendingBlankLine))
        pendingBlankLine = false
    }

    while (i < lines.size) {
        val line = lines[i]
        val trimStart = line.trimStart()

        if (trimStart.startsWith("```")) {
            if (!inCode) {
                inCode = true
                codeLang = trimStart.removePrefix("```").trim()
                codeBuf.clear()
            } else {
                pushBlock(MdBlock.CodeBlock(codeLang, codeBuf.toString().trimEnd()))
                inCode = false
            }
            i++
            continue
        }
        if (inCode) {
            codeBuf.append(line).append("\n")
            i++
            continue
        }

        val trimmed = line.trim()
        if (trimmed.isEmpty()) {
            pendingBlankLine = true
            i++
            continue
        }

        // Horizontal rule
        if (trimmed == "---" || trimmed == "***" || trimmed == "___") {
            pushBlock(MdBlock.Divider)
            i++
            continue
        }

        // Headings
        when {
            trimmed.startsWith("#### ") -> { pushBlock(MdBlock.Heading(4, trimmed.removePrefix("#### "))); i++; continue }
            trimmed.startsWith("### ") -> { pushBlock(MdBlock.Heading(3, trimmed.removePrefix("### "))); i++; continue }
            trimmed.startsWith("## ") -> { pushBlock(MdBlock.Heading(2, trimmed.removePrefix("## "))); i++; continue }
            trimmed.startsWith("# ") -> { pushBlock(MdBlock.Heading(1, trimmed.removePrefix("# "))); i++; continue }
        }

        // Markdown Table detection
        if (trimmed.contains("|") && i + 1 < lines.size && TABLE_SEP_REGEX.matches(lines[i + 1].trim())) {
            val headers = splitTableRow(trimmed)
            val rows = mutableListOf<List<String>>()
            i += 2
            while (i < lines.size && lines[i].trim().contains("|")) {
                rows.add(splitTableRow(lines[i].trim()))
                i++
            }
            pushBlock(MdBlock.Table(headers, rows))
            continue
        }

        // Blockquotes (group consecutive `>` lines)
        if (trimmed.startsWith(">")) {
            val qLines = mutableListOf<String>()
            while (i < lines.size && lines[i].trim().startsWith(">")) {
                qLines.add(lines[i].trim().removePrefix(">").trimStart())
                i++
            }
            pushBlock(MdBlock.Blockquote(qLines.joinToString("\n")))
            continue
        }

        // Ordered list item (1. / 2. / ... with indented continuation lines)
        val ord = ORDERED_REGEX.matchEntire(line)
        if (ord != null) {
            val indent = (ord.groupValues[1].length / 2).coerceIn(0, 3)
            val itemLines = mutableListOf(ord.groupValues[3])
            i++
            while (i < lines.size) {
                val next = lines[i]
                if (!next.startsWith("  ") && !next.startsWith("\t")) break
                if (isBlockBoundary(next, lines.getOrNull(i + 1))) break
                itemLines.add(next.trim())
                i++
            }
            pushBlock(MdBlock.OrderedItem(ord.groupValues[2], indent, itemLines.joinToString("\n")))
            continue
        }

        // Bullet list item (- / * / + with nesting & indented continuation support)
        val bul = BULLET_REGEX.matchEntire(line)
        if (bul != null) {
            val indent = (bul.groupValues[1].length / 2).coerceIn(0, 3)
            val itemLines = mutableListOf(bul.groupValues[2])
            i++
            while (i < lines.size) {
                val next = lines[i]
                if (!next.startsWith("  ") && !next.startsWith("\t")) break
                if (isBlockBoundary(next, lines.getOrNull(i + 1))) break
                itemLines.add(next.trim())
                i++
            }
            pushBlock(MdBlock.Bullet(indent, itemLines.joinToString("\n")))
            continue
        }

        // Paragraph (keep single newlines as crisp line breaks, just like Desktop chat Markdown)
        val pLines = mutableListOf(trimmed)
        i++
        while (i < lines.size) {
            val next = lines[i]
            if (isBlockBoundary(next, lines.getOrNull(i + 1))) break
            pLines.add(next.trim())
            i++
        }
        pushBlock(MdBlock.Paragraph(pLines.joinToString("\n")))
    }

    if (inCode && codeBuf.isNotEmpty()) {
        pushBlock(MdBlock.CodeBlock(codeLang, codeBuf.toString().trimEnd()))
    }
    return blocks
}

/**
 * Desktop-exact collapsed vertical margins between consecutive Markdown blocks
 * (matching Chromium / Antigravity Desktop prose CSS instead of uniform spacing).
 */
internal fun computeBlockGapDp(prev: MdBlock, curr: MdBlock, hadBlankLine: Boolean): Float {
    val prevIsList = prev is MdBlock.Bullet || prev is MdBlock.OrderedItem
    val currIsList = curr is MdBlock.Bullet || curr is MdBlock.OrderedItem
    val prevIndent = when (prev) {
        is MdBlock.Bullet -> prev.indent
        is MdBlock.OrderedItem -> prev.indent
        else -> 0
    }
    val currIndent = when (curr) {
        is MdBlock.Bullet -> curr.indent
        is MdBlock.OrderedItem -> curr.indent
        else -> 0
    }

    return when {
        // Heading -> content stays closely bound to the section heading
        prev is MdBlock.Heading -> when (prev.level) {
            1 -> 6f
            2 -> 5f
            else -> 4f
        }
        // Any block -> Heading gets clear desktop section separation
        curr is MdBlock.Heading -> when (curr.level) {
            1 -> if (hadBlankLine) 16f else 13f
            2 -> if (hadBlankLine) 15f else 12f
            3 -> if (hadBlankLine) 13f else 10f
            else -> if (hadBlankLine) 10f else 8f
        }
        // Horizontal rule breathing room
        prev is MdBlock.Divider || curr is MdBlock.Divider -> 12f
        // Heavy visual blocks (code, table, blockquote)
        prev is MdBlock.CodeBlock || curr is MdBlock.CodeBlock ||
            prev is MdBlock.Table || curr is MdBlock.Table ||
            prev is MdBlock.Blockquote || curr is MdBlock.Blockquote -> 10f
        // Consecutive list items: tight vs loose (blank-line separated)
        prevIsList && currIsList -> when {
            hadBlankLine -> 8f
            currIndent > prevIndent -> 2.5f
            else -> 3f
        }
        // Intro paragraph -> list directly underneath ("Gồm:\n- item")
        prev is MdBlock.Paragraph && currIsList -> if (hadBlankLine) 8f else 4f
        // End of list -> paragraph
        prevIsList && curr is MdBlock.Paragraph -> 10f
        // Paragraph -> paragraph
        else -> if (hadBlankLine) 10f else 6f
    }
}

private val DESKTOP_LINE_HEIGHT_STYLE = LineHeightStyle(
    alignment = LineHeightStyle.Alignment.Center,
    trim = LineHeightStyle.Trim.None
)

private val DESKTOP_PLATFORM_STYLE = PlatformTextStyle(includeFontPadding = false)

private fun desktopTextStyle(
    fontSizeSp: Float,
    lineHeightSp: Float,
    fontWeight: FontWeight = FontWeight.Normal,
    color: Color
): TextStyle = TextStyle(
    fontSize = fontSizeSp.sp,
    lineHeight = lineHeightSp.sp,
    fontWeight = fontWeight,
    color = color,
    lineHeightStyle = DESKTOP_LINE_HEIGHT_STYLE,
    platformStyle = DESKTOP_PLATFORM_STYLE
)

private fun splitTableRow(row: String): List<String> {
    return row.trim().removePrefix("|").removeSuffix("|").split("|").map { it.trim() }
}

/**
 * Full-fidelity Antigravity Desktop Markdown Renderer:
 * - Warm amber inline code pills (`#E8A87C` on `#1C2029`), nested bold/italic/strikethrough/code
 * - Official Antigravity file links (`📄 filename.kt` in `#78B0FF`) and clickable `https://` URLs
 * - Nested bullets (`•` / `◦`), numbered lists, blockquotes, tables, horizontal rules
 * - Syntax-highlighted scrollable code blocks with 1-tap Copy feedback
 * - Wrapped in `SelectionContainer` for full finger long-press word-by-word selection!
 */
@Composable
fun MarkdownText(
    markdown: String,
    modifier: Modifier = Modifier,
    resolvedDriveLabels: Map<String, String> = emptyMap()
) {
    val cs = MaterialTheme.colorScheme
    val isDark = cs.background.luminance() < 0.5f

    val brightColor = if (isDark) AgyColors.DarkTextBright else cs.onSurface
    val proseColor = if (isDark) AgyColors.DarkTextPrimary else cs.onSurface
    val codeColor = if (isDark) AgyColors.InlineCodeAmber else Color(0xFFB45309)
    val codeBg = Color.Transparent
    val linkColor = if (isDark) AgyColors.LinkBlue else Color(0xFF1D4ED8)
    val fileBadgeBg = Color.Transparent
    val bulletColor = cs.onSurfaceVariant.copy(alpha = 0.85f)

    // Pre-parse blocks AND pre-build all styled AnnotatedStrings ONCE per (markdown, isDark, resolvedDriveLabels) -> ZERO re-parsing on scroll/typing!
    val blocks = remember(markdown) { parseMarkdownBlocks(markdown) }
    val styledMap = remember(blocks, isDark, resolvedDriveLabels) {
        blocks.map { parsed ->
            when (val b = parsed.block) {
                is MdBlock.Heading -> buildStyledInline(b.text, brightColor, brightColor, codeColor, codeBg, linkColor, fileBadgeBg, resolvedDriveLabels)
                is MdBlock.Bullet -> buildStyledInline(b.text, proseColor, brightColor, codeColor, codeBg, linkColor, fileBadgeBg, resolvedDriveLabels)
                is MdBlock.OrderedItem -> buildStyledInline(b.text, proseColor, brightColor, codeColor, codeBg, linkColor, fileBadgeBg, resolvedDriveLabels)
                is MdBlock.Blockquote -> buildStyledInline(b.text, proseColor.copy(alpha = 0.92f), brightColor, codeColor, codeBg, linkColor, fileBadgeBg, resolvedDriveLabels)
                is MdBlock.Paragraph -> buildStyledInline(b.text, proseColor, brightColor, codeColor, codeBg, linkColor, fileBadgeBg, resolvedDriveLabels)
                else -> null
            }
        }
    }

    val proseStyle = remember(proseColor) { desktopTextStyle(14f, 21f, color = proseColor) }
    val bulletMarkerStyle = remember(bulletColor) { desktopTextStyle(14f, 21f, color = bulletColor) }
    val orderedMarkerStyle = remember(bulletColor) { desktopTextStyle(14f, 21f, fontWeight = FontWeight.Medium, color = bulletColor) }
    val blockquoteStyle = remember(proseColor) { desktopTextStyle(13.5f, 20f, color = proseColor.copy(alpha = 0.92f)) }
    val tableHeaderStyle = remember(brightColor) { desktopTextStyle(12.5f, 18f, fontWeight = FontWeight.SemiBold, color = brightColor) }
    val tableCellStyle = remember(proseColor) { desktopTextStyle(12.5f, 18f, color = proseColor) }
    val inlineLinkIcons = remember(linkColor) {
        mapOf(
            INLINE_GITHUB_ICON_ID to InlineTextContent(
                Placeholder(
                    width = 16.sp,
                    height = 14.sp,
                    placeholderVerticalAlign = PlaceholderVerticalAlign.TextCenter
                )
            ) {
                Box(modifier = Modifier.padding(end = 3.dp), contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = GitHubOctocatIcon,
                        contentDescription = "GitHub",
                        tint = linkColor,
                        modifier = Modifier.size(13.dp)
                    )
                }
            },
            INLINE_EXT_LINK_ICON_ID to InlineTextContent(
                Placeholder(
                    width = 15.sp,
                    height = 13.sp,
                    placeholderVerticalAlign = PlaceholderVerticalAlign.TextCenter
                )
            ) {
                Box(modifier = Modifier.padding(start = 2.dp), contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.OpenInNew,
                        contentDescription = "Mở liên kết ngoài",
                        tint = linkColor.copy(alpha = 0.85f),
                        modifier = Modifier.size(12.dp)
                    )
                }
            },
            INLINE_GDRIVE_ICON_ID to InlineTextContent(
                Placeholder(
                    width = 16.sp,
                    height = 14.sp,
                    placeholderVerticalAlign = PlaceholderVerticalAlign.TextCenter
                )
            ) {
                Box(modifier = Modifier.padding(end = 3.dp), contentAlignment = Alignment.Center) {
                    GoogleDriveTriangleIcon(size = 13.dp)
                }
            },
            INLINE_FILE_ICON_ID to InlineTextContent(
                Placeholder(
                    width = 16.sp,
                    height = 14.sp,
                    placeholderVerticalAlign = PlaceholderVerticalAlign.TextCenter
                )
            ) {
                Box(modifier = Modifier.fillMaxWidth().fillMaxHeight().padding(end = 3.dp), contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Outlined.Description,
                        contentDescription = "Tệp",
                        tint = linkColor.copy(alpha = 0.88f),
                        modifier = Modifier.size(13.dp)
                    )
                }
            },
            INLINE_FILE_JSON_ID to InlineTextContent(
                Placeholder(
                    width = 17.sp,
                    height = 14.sp,
                    placeholderVerticalAlign = PlaceholderVerticalAlign.TextCenter
                )
            ) {
                Box(modifier = Modifier.fillMaxWidth().fillMaxHeight().padding(end = 3.dp), contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = JsonBracesIcon,
                        contentDescription = "JSON",
                        tint = Color.Unspecified,
                        modifier = Modifier.size(13.5.dp)
                    )
                }
            },
            INLINE_FILE_NODE_ID to InlineTextContent(
                Placeholder(
                    width = 17.sp,
                    height = 14.sp,
                    placeholderVerticalAlign = PlaceholderVerticalAlign.TextCenter
                )
            ) {
                Box(modifier = Modifier.fillMaxWidth().fillMaxHeight().padding(end = 3.dp), contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = NodeHexIcon,
                        contentDescription = "Node",
                        tint = Color.Unspecified,
                        modifier = Modifier.size(14.dp)
                    )
                }
            },
            INLINE_FILE_KT_ID to InlineTextContent(
                Placeholder(
                    width = 16.sp,
                    height = 14.sp,
                    placeholderVerticalAlign = PlaceholderVerticalAlign.TextCenter
                )
            ) {
                Box(modifier = Modifier.fillMaxWidth().fillMaxHeight().padding(end = 3.dp), contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = KotlinEmblemIcon,
                        contentDescription = "Kotlin",
                        tint = Color.Unspecified,
                        modifier = Modifier.size(12.5.dp)
                    )
                }
            },
            INLINE_FILE_JS_ID to InlineTextContent(
                Placeholder(
                    width = 17.sp,
                    height = 14.sp,
                    placeholderVerticalAlign = PlaceholderVerticalAlign.TextCenter
                )
            ) {
                Box(modifier = Modifier.fillMaxWidth().fillMaxHeight().padding(end = 3.dp), contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = JsBadgeIcon,
                        contentDescription = "JavaScript",
                        tint = Color.Unspecified,
                        modifier = Modifier.size(13.5.dp)
                    )
                }
            },
            INLINE_FILE_TS_ID to InlineTextContent(
                Placeholder(
                    width = 17.sp,
                    height = 14.sp,
                    placeholderVerticalAlign = PlaceholderVerticalAlign.TextCenter
                )
            ) {
                Box(modifier = Modifier.fillMaxWidth().fillMaxHeight().padding(end = 3.dp), contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = TsBadgeIcon,
                        contentDescription = "TypeScript",
                        tint = Color.Unspecified,
                        modifier = Modifier.size(13.5.dp)
                    )
                }
            },
            INLINE_FILE_PY_ID to InlineTextContent(
                Placeholder(
                    width = 17.sp,
                    height = 14.sp,
                    placeholderVerticalAlign = PlaceholderVerticalAlign.TextCenter
                )
            ) {
                Box(modifier = Modifier.fillMaxWidth().fillMaxHeight().padding(end = 3.dp), contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = PyBadgeIcon,
                        contentDescription = "Python",
                        tint = Color.Unspecified,
                        modifier = Modifier.size(13.5.dp)
                    )
                }
            },
            INLINE_FILE_PS1_ID to InlineTextContent(
                Placeholder(
                    width = 17.sp,
                    height = 14.sp,
                    placeholderVerticalAlign = PlaceholderVerticalAlign.TextCenter
                )
            ) {
                Box(modifier = Modifier.fillMaxWidth().fillMaxHeight().padding(end = 3.dp), contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = ShellBadgeIcon,
                        contentDescription = "Shell",
                        tint = Color.Unspecified,
                        modifier = Modifier.size(13.5.dp)
                    )
                }
            },
            INLINE_FILE_MD_ID to InlineTextContent(
                Placeholder(
                    width = 17.sp,
                    height = 14.sp,
                    placeholderVerticalAlign = PlaceholderVerticalAlign.TextCenter
                )
            ) {
                Box(modifier = Modifier.fillMaxWidth().fillMaxHeight().padding(end = 3.dp), contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = MdBadgeIcon,
                        contentDescription = "Markdown",
                        tint = Color.Unspecified,
                        modifier = Modifier.size(13.5.dp)
                    )
                }
            }
        )
    }

    SelectionContainer {
        Column(modifier = modifier) {
            blocks.forEachIndexed { idx, parsed ->
                val block = parsed.block
                if (idx > 0) {
                    val gap: Dp = computeBlockGapDp(blocks[idx - 1].block, block, parsed.hadBlankLineBefore).dp
                    Spacer(modifier = Modifier.height(gap))
                }
                when (block) {
                    is MdBlock.Heading -> {
                        val (size, lh) = when (block.level) {
                            1 -> 18f to 24f
                            2 -> 16f to 22f
                            3 -> 15f to 21f
                            else -> 14f to 20f
                        }
                        Text(
                            text = styledMap[idx] ?: AnnotatedString(block.text),
                            inlineContent = inlineLinkIcons,
                            style = desktopTextStyle(size, lh, fontWeight = FontWeight.SemiBold, color = brightColor)
                        )
                    }

                    is MdBlock.Bullet -> {
                        val startPad = (block.indent * 14).dp
                        Row(
                            modifier = Modifier.padding(start = startPad),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.Top
                        ) {
                            Text(
                                text = if (block.indent == 0) "•" else "◦",
                                style = bulletMarkerStyle
                            )
                            Text(
                                text = styledMap[idx] ?: AnnotatedString(block.text),
                                inlineContent = inlineLinkIcons,
                                style = proseStyle,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }

                    is MdBlock.OrderedItem -> {
                        val startPad = (block.indent * 14).dp
                        Row(
                            modifier = Modifier.padding(start = startPad),
                            horizontalArrangement = Arrangement.spacedBy(7.dp),
                            verticalAlignment = Alignment.Top
                        ) {
                            Text(
                                text = "${block.number}.",
                                style = orderedMarkerStyle
                            )
                            Text(
                                text = styledMap[idx] ?: AnnotatedString(block.text),
                                inlineContent = inlineLinkIcons,
                                style = proseStyle,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }

                    is MdBlock.Blockquote -> {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(IntrinsicSize.Min)
                                .clip(RoundedCornerShape(8.dp))
                                .background(cs.surface.copy(alpha = 0.65f))
                                .padding(vertical = 7.dp, horizontal = 10.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .width(3.dp)
                                    .fillMaxHeight()
                                    .clip(RoundedCornerShape(2.dp))
                                    .background(cs.primary.copy(alpha = 0.75f))
                            )
                            Text(
                                text = styledMap[idx] ?: AnnotatedString(block.text),
                                inlineContent = inlineLinkIcons,
                                style = blockquoteStyle,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }

                    is MdBlock.Divider -> {
                        HorizontalDivider(color = cs.outline.copy(alpha = 0.55f))
                    }

                    is MdBlock.Table -> {
                        val styledHeaders = remember(block, isDark) {
                            block.headers.map { buildStyledInline(it, brightColor, brightColor, codeColor, codeBg, linkColor, fileBadgeBg) }
                        }
                        val styledRows = remember(block, isDark) {
                            block.rows.map { row -> row.map { buildStyledInline(it, proseColor, brightColor, codeColor, codeBg, linkColor, fileBadgeBg) } }
                        }
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .clip(RoundedCornerShape(10.dp))
                                .border(1.dp, cs.outline.copy(alpha = 0.7f), RoundedCornerShape(10.dp))
                        ) {
                            Row(
                                modifier = Modifier
                                    .background(cs.surfaceVariant.copy(alpha = 0.75f))
                                    .padding(horizontal = 10.dp, vertical = 7.dp),
                                horizontalArrangement = Arrangement.spacedBy(14.dp)
                            ) {
                                styledHeaders.forEach { h ->
                                    Text(
                                        text = h,
                                        inlineContent = inlineLinkIcons,
                                        style = tableHeaderStyle,
                                        modifier = Modifier.width(120.dp)
                                    )
                                }
                            }
                            styledRows.forEach { r ->
                                HorizontalDivider(color = cs.outline.copy(alpha = 0.45f))
                                Row(
                                    modifier = Modifier
                                        .background(cs.surface.copy(alpha = 0.5f))
                                        .padding(horizontal = 10.dp, vertical = 6.dp),
                                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                                ) {
                                    r.forEach { cell ->
                                        Text(
                                            text = cell,
                                            inlineContent = inlineLinkIcons,
                                            style = tableCellStyle,
                                            modifier = Modifier.width(120.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    is MdBlock.Paragraph -> {
                        Text(
                            text = styledMap[idx] ?: AnnotatedString(block.text),
                            inlineContent = inlineLinkIcons,
                            style = proseStyle
                        )
                    }

                    is MdBlock.CodeBlock -> {
                        DesktopCodeBlock(lang = block.lang, code = block.code, isDark = isDark)
                    }
                }
            }
        }
    }
}

@Composable
private fun DesktopCodeBlock(
    lang: String,
    code: String,
    isDark: Boolean
) {
    val cs = MaterialTheme.colorScheme
    val clipboard = LocalClipboardManager.current
    var copied by remember { mutableStateOf(false) }

    LaunchedEffect(copied) {
        if (copied) {
            delay(1800L)
            copied = false
        }
    }

    val highlighted = remember(code, isDark) { highlightCode(code, isDark) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(11.dp))
            .background(if (isDark) Color(0xFF111318) else Color(0xFFF6F8FA))
            .border(1.dp, cs.outline.copy(alpha = 0.75f), RoundedCornerShape(11.dp))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(if (isDark) Color(0xFF191C24) else Color(0xFFECEFF4))
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = lang.ifBlank { "code" },
                fontFamily = FontFamily.Monospace,
                fontSize = 11.5.sp,
                color = cs.onSurfaceVariant
            )
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .clickable {
                        clipboard.setText(AnnotatedString(code))
                        copied = true
                    }
                    .padding(horizontal = 6.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(
                    imageVector = if (copied) Icons.Outlined.Check else Icons.Outlined.ContentCopy,
                    contentDescription = "Sao chép mã",
                    tint = if (copied) AgyColors.ConnectedGreen else cs.onSurfaceVariant,
                    modifier = Modifier.size(13.dp)
                )
                Text(
                    text = if (copied) "Đã copy" else "Copy",
                    fontSize = 11.sp,
                    color = if (copied) AgyColors.ConnectedGreen else cs.onSurfaceVariant
                )
            }
        }
        Text(
            text = highlighted,
            fontFamily = FontFamily.Monospace,
            fontSize = 12.sp,
            lineHeight = 18.sp,
            modifier = Modifier
                .horizontalScroll(rememberScrollState())
                .padding(12.dp)
        )
    }
}

private val CODE_KEYWORDS = setOf(
    "fun", "val", "var", "class", "object", "interface", "data", "sealed", "enum", "override",
    "private", "public", "internal", "suspend", "return", "if", "else", "when", "for", "while",
    "try", "catch", "finally", "import", "package", "const", "let", "function", "async", "await",
    "export", "default", "from", "new", "true", "false", "null", "def", "lambda", "with", "as"
)

private fun highlightCode(code: String, isDark: Boolean): AnnotatedString {
    val baseColor = if (isDark) Color(0xFFD4D4D4) else Color(0xFF1F2328)
    val kwColor = if (isDark) Color(0xFFC586C0) else Color(0xFFCF222E)
    val strColor = if (isDark) Color(0xFFCE9178) else Color(0xFF0A3069)
    val cmtColor = if (isDark) Color(0xFF6A9955) else Color(0xFF6E7781)
    val numColor = if (isDark) Color(0xFFB5CEA8) else Color(0xFF0550AE)

    return buildAnnotatedString {
        val lines = code.split("\n")
        lines.forEachIndexed { idx, line ->
            val trimmed = line.trimStart()
            if (trimmed.startsWith("//") || trimmed.startsWith("#") || trimmed.startsWith("/*") || trimmed.startsWith("*")) {
                withStyle(SpanStyle(color = cmtColor)) { append(line) }
            } else {
                var i = 0
                while (i < line.length) {
                    val ch = line[i]
                    when {
                        ch == '"' || ch == '\'' -> {
                            var j = i + 1
                            while (j < line.length) {
                                if (line[j] == '\\' && j + 1 < line.length) {
                                    j += 2
                                } else if (line[j] == ch) {
                                    j++
                                    break
                                } else j++
                            }
                            withStyle(SpanStyle(color = strColor)) { append(line.substring(i, j)) }
                            i = j
                        }
                        ch.isDigit() && (i == 0 || !line[i - 1].isLetterOrDigit()) -> {
                            var j = i
                            while (j < line.length && (line[j].isDigit() || line[j] == '.')) j++
                            withStyle(SpanStyle(color = numColor)) { append(line.substring(i, j)) }
                            i = j
                        }
                        ch.isLetter() || ch == '_' -> {
                            var j = i
                            while (j < line.length && (line[j].isLetterOrDigit() || line[j] == '_')) j++
                            val word = line.substring(i, j)
                            val col = if (word in CODE_KEYWORDS) kwColor else baseColor
                            withStyle(SpanStyle(color = col)) { append(word) }
                            i = j
                        }
                        else -> {
                            withStyle(SpanStyle(color = baseColor)) { append(ch) }
                            i++
                        }
                    }
                }
            }
            if (idx < lines.lastIndex) append("\n")
        }
    }
}

private const val INLINE_GITHUB_ICON_ID = "gh_octocat"
private const val INLINE_EXT_LINK_ICON_ID = "ext_link"
private const val INLINE_GDRIVE_ICON_ID = "gdrive_tri"
private const val INLINE_FILE_ICON_ID = "file_doc"
private const val INLINE_FILE_JSON_ID = "file_json"
private const val INLINE_FILE_NODE_ID = "file_node"
private const val INLINE_FILE_KT_ID = "file_kt"
private const val INLINE_FILE_JS_ID = "file_js"
private const val INLINE_FILE_TS_ID = "file_ts"
private const val INLINE_FILE_PY_ID = "file_py"
private const val INLINE_FILE_PS1_ID = "file_ps1"
private const val INLINE_FILE_MD_ID = "file_md"

private fun resolveFileInlineIconId(label: String, targetUrl: String = ""): String {
    val clean = (if (targetUrl.isNotBlank()) targetUrl.substringBefore('#').substringBefore('?') else label)
        .replace("`", "")
        .substringAfterLast('/')
        .substringAfterLast('\\')
        .lowercase()
    return when {
        clean == "package.json" || clean == "package-lock.json" -> INLINE_FILE_NODE_ID
        clean.endsWith(".json") || clean.endsWith(".jsonc") -> INLINE_FILE_JSON_ID
        clean.endsWith(".kt") || clean.endsWith(".kts") -> INLINE_FILE_KT_ID
        clean.endsWith(".js") || clean.endsWith(".mjs") || clean.endsWith(".cjs") || clean.endsWith(".jsx") -> INLINE_FILE_JS_ID
        clean.endsWith(".ts") || clean.endsWith(".tsx") -> INLINE_FILE_TS_ID
        clean.endsWith(".py") -> INLINE_FILE_PY_ID
        clean.endsWith(".ps1") || clean.endsWith(".psm1") || clean.endsWith(".sh") || clean.endsWith(".bat") -> INLINE_FILE_PS1_ID
        clean.endsWith(".md") -> INLINE_FILE_MD_ID
        else -> INLINE_FILE_ICON_ID
    }
}

private val KotlinEmblemIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "KotlinEmblem",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        path(fill = SolidColor(Color(0xFFB388FF))) {
            moveTo(2f, 2f)
            lineTo(22f, 2f)
            lineTo(12f, 12f)
            lineTo(22f, 22f)
            lineTo(2f, 22f)
            close()
        }
    }.build()
}

private val JsonBracesIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "JsonBraces",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        val stroke = SolidColor(Color(0xFFF5A623))
        path(
            stroke = stroke,
            strokeLineWidth = 2.4f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        ) {
            // Left curly brace `{`
            moveTo(9.5f, 3.5f)
            lineTo(7.2f, 3.5f)
            quadTo(5.6f, 3.5f, 5.6f, 5.6f)
            lineTo(5.6f, 9.6f)
            quadTo(5.6f, 12f, 3.4f, 12f)
            quadTo(5.6f, 12f, 5.6f, 14.4f)
            lineTo(5.6f, 18.4f)
            quadTo(5.6f, 20.5f, 7.2f, 20.5f)
            lineTo(9.5f, 20.5f)
            // Right curly brace `}`
            moveTo(14.5f, 3.5f)
            lineTo(16.8f, 3.5f)
            quadTo(18.4f, 3.5f, 18.4f, 5.6f)
            lineTo(18.4f, 9.6f)
            quadTo(18.4f, 12f, 20.6f, 12f)
            quadTo(18.4f, 12f, 18.4f, 14.4f)
            lineTo(18.4f, 18.4f)
            quadTo(18.4f, 20.5f, 16.8f, 20.5f)
            lineTo(14.5f, 20.5f)
        }
    }.build()
}

private val NodeHexIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "NodeHex",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        // Outer green hexagon outline
        path(
            stroke = SolidColor(Color(0xFF4CAF50)),
            strokeLineWidth = 2.2f,
            strokeLineJoin = StrokeJoin.Round,
            fill = SolidColor(Color(0xFF0E1A12))
        ) {
            moveTo(12f, 2f)
            lineTo(20.6f, 7f)
            lineTo(20.6f, 17f)
            lineTo(12f, 22f)
            lineTo(3.4f, 17f)
            lineTo(3.4f, 7f)
            close()
        }
        // Crisp centered JS vector strokes inside hexagon
        path(
            stroke = SolidColor(Color(0xFF66BB6A)),
            strokeLineWidth = 1.9f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        ) {
            // `J`
            moveTo(10.1f, 8.6f)
            lineTo(10.1f, 14.1f)
            quadTo(10.1f, 15.8f, 8.4f, 15.8f)
            quadTo(7.4f, 15.8f, 7.1f, 15f)
            // `S`
            moveTo(16.6f, 9.7f)
            quadTo(16.2f, 8.5f, 14.6f, 8.5f)
            quadTo(12.8f, 8.5f, 12.8f, 10.1f)
            quadTo(12.8f, 11.4f, 14.6f, 11.9f)
            quadTo(16.7f, 12.4f, 16.7f, 13.9f)
            quadTo(16.7f, 15.7f, 14.6f, 15.7f)
            quadTo(13.1f, 15.7f, 12.6f, 14.4f)
        }
    }.build()
}

private val JsBadgeIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "JsBadge",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        path(
            stroke = SolidColor(Color(0xFFF7DF1E)),
            strokeLineWidth = 2.7f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        ) {
            // `J`
            moveTo(8.8f, 6.2f)
            lineTo(8.8f, 15.3f)
            quadTo(8.8f, 18.2f, 6.1f, 18.2f)
            quadTo(4.2f, 18.2f, 3.3f, 16.6f)
            // `S`
            moveTo(20.1f, 8.4f)
            quadTo(19.5f, 6.1f, 16.7f, 6.1f)
            quadTo(13.4f, 6.1f, 13.4f, 8.9f)
            quadTo(13.4f, 11.2f, 16.7f, 12.0f)
            quadTo(20.4f, 12.8f, 20.4f, 15.3f)
            quadTo(20.4f, 18.2f, 16.7f, 18.2f)
            quadTo(14.1f, 18.2f, 13.1f, 16.0f)
        }
    }.build()
}

private val TsBadgeIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "TsBadge",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        path(
            stroke = SolidColor(Color(0xFF3B82F6)),
            strokeLineWidth = 2.7f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        ) {
            // `T`
            moveTo(2.8f, 6.5f)
            lineTo(10.8f, 6.5f)
            moveTo(6.8f, 6.5f)
            lineTo(6.8f, 18f)
            // `S`
            moveTo(20.4f, 8.4f)
            quadTo(19.8f, 6.2f, 17f, 6.2f)
            quadTo(13.8f, 6.2f, 13.8f, 9f)
            quadTo(13.8f, 11.2f, 17f, 12f)
            quadTo(20.6f, 12.8f, 20.6f, 15.3f)
            quadTo(20.6f, 18.1f, 17f, 18.1f)
            quadTo(14.4f, 18.1f, 13.4f, 16f)
        }
    }.build()
}

private val PyBadgeIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "PyBadge",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        path(
            stroke = SolidColor(Color(0xFF60A5FA)),
            strokeLineWidth = 2.5f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        ) {
            // `P`
            moveTo(3.5f, 18f)
            lineTo(3.5f, 6.5f)
            lineTo(8f, 6.5f)
            quadTo(10.4f, 6.5f, 10.4f, 9.4f)
            quadTo(10.4f, 12.2f, 8f, 12.2f)
            lineTo(3.5f, 12.2f)
            // `Y`
            moveTo(13.2f, 6.5f)
            lineTo(16.8f, 12.2f)
            lineTo(20.4f, 6.5f)
            moveTo(16.8f, 12.2f)
            lineTo(16.8f, 18f)
        }
    }.build()
}

private val ShellBadgeIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "ShellBadge",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        path(
            stroke = SolidColor(Color(0xFF60A5FA)),
            strokeLineWidth = 2.6f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        ) {
            moveTo(4f, 6.5f)
            lineTo(10.5f, 12f)
            lineTo(4f, 17.5f)
            moveTo(12.2f, 17.5f)
            lineTo(20f, 17.5f)
        }
    }.build()
}

private val MdBadgeIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "MdBadge",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        path(
            stroke = SolidColor(Color(0xFF93C5FD)),
            strokeLineWidth = 2.3f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        ) {
            // `M`
            moveTo(2.5f, 17.5f)
            lineTo(2.5f, 6.8f)
            lineTo(7f, 12.2f)
            lineTo(11.5f, 6.8f)
            lineTo(11.5f, 17.5f)
            // `↓`
            moveTo(17.8f, 6.8f)
            lineTo(17.8f, 17.2f)
            moveTo(14.5f, 13.8f)
            lineTo(17.8f, 17.3f)
            lineTo(21.1f, 13.8f)
        }
    }.build()
}

private fun isGitHubUrl(url: String): Boolean {
    val low = url.lowercase()
    return low.startsWith("https://github.com") ||
        low.startsWith("http://github.com") ||
        low.startsWith("https://www.github.com") ||
        low.startsWith("https://gist.github.com")
}

private fun isGoogleDriveUrl(url: String): Boolean {
    val low = url.lowercase()
    return low.startsWith("https://drive.google.com") ||
        low.startsWith("http://drive.google.com") ||
        low.startsWith("https://docs.google.com") ||
        low.startsWith("http://docs.google.com")
}

val GoogleDriveLogoVector: ImageVector by lazy {
    ImageVector.Builder(
        name = "GoogleDriveLogo",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 87.3f,
        viewportHeight = 78f
    ).apply {
        // Left Green Ribbon
        path(fill = SolidColor(Color(0xFF00AC47))) {
            moveTo(6.6f, 66.85f)
            lineTo(10.45f, 73.5f)
            curveTo(11.25f, 74.9f, 12.4f, 76f, 13.75f, 76.8f)
            lineTo(27.5f, 53f)
            lineTo(0f, 53f)
            curveTo(0f, 54.55f, 0.4f, 56.1f, 1.2f, 57.5f)
            close()
        }
        // Top-Right Yellow Ribbon
        path(fill = SolidColor(Color(0xFFFFBA00))) {
            moveTo(59.8f, 53f)
            lineTo(87.3f, 53f)
            curveTo(87.3f, 51.45f, 86.9f, 49.9f, 86.1f, 48.5f)
            lineTo(59.25f, 2f)
            curveTo(58.45f, 0.6f, 57.3f, -0.5f, 55.95f, -1.3f)
            lineTo(43.65f, 25f)
            close()
        }
        // Top-Left Green-Teal Ribbon
        path(fill = SolidColor(Color(0xFF00832D))) {
            moveTo(43.65f, 25f)
            lineTo(29.9f, 1.2f)
            curveTo(28.55f, 2f, 27.4f, 3.1f, 26.6f, 4.5f)
            lineTo(1.2f, 48.5f)
            curveTo(0.4f, 49.9f, 0f, 51.45f, 0f, 53f)
            lineTo(27.5f, 53f)
            close()
        }
        // Bottom Blue Ribbon
        path(fill = SolidColor(Color(0xFF2684FC))) {
            moveTo(73.55f, 76.8f)
            curveTo(74.9f, 76f, 76.05f, 74.9f, 76.85f, 73.5f)
            lineTo(86.1f, 57.5f)
            curveTo(86.9f, 56.1f, 87.3f, 54.55f, 87.3f, 53f)
            lineTo(27.5f, 53f)
            lineTo(13.75f, 76.8f)
            curveTo(15.1f, 77.6f, 16.65f, 78f, 18.25f, 78f)
            lineTo(69.05f, 78f)
            curveTo(70.65f, 78f, 72.2f, 77.6f, 73.55f, 76.8f)
            close()
        }
        // Top Blue Accent
        path(fill = SolidColor(Color(0xFF0066DA))) {
            moveTo(55.95f, 1.2f)
            curveTo(54.6f, 0.4f, 53.05f, 0f, 51.45f, 0f)
            lineTo(35.85f, 0f)
            curveTo(34.25f, 0f, 32.7f, 0.4f, 31.35f, 1.2f)
            lineTo(43.65f, 25f)
            close()
        }
    }.build()
}

private val DRIVE_ID_MD_REGEX = Regex("https?://drive\\.google\\.com/(?:file/d/|drive/(?:u/\\d+/)?folders/)([a-zA-Z0-9_-]{10,})")

@Composable
fun GoogleDriveTriangleIcon(size: Dp = 15.dp, modifier: Modifier = Modifier) {
    Icon(
        imageVector = GoogleDriveLogoVector,
        contentDescription = "Google Drive",
        tint = Color.Unspecified,
        modifier = modifier.size(size)
    )
}

private val GitHubOctocatIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "GitHubOctocat",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        path(
            fill = SolidColor(Color.White),
            pathFillType = PathFillType.EvenOdd
        ) {
            moveTo(12f, 0.3f)
            curveTo(5.37f, 0.3f, 0f, 5.67f, 0f, 12.3f)
            curveTo(0f, 17.6f, 3.44f, 22.1f, 8.21f, 23.69f)
            curveTo(8.81f, 23.8f, 9.03f, 23.43f, 9.03f, 23.11f)
            curveTo(9.03f, 22.83f, 9.02f, 22.07f, 9.01f, 21.07f)
            curveTo(5.67f, 21.79f, 4.97f, 19.46f, 4.97f, 19.46f)
            curveTo(4.42f, 18.07f, 3.63f, 17.7f, 3.63f, 17.7f)
            curveTo(2.55f, 16.96f, 3.72f, 16.97f, 3.72f, 16.97f)
            curveTo(4.92f, 17.06f, 5.56f, 18.21f, 5.56f, 18.21f)
            curveTo(6.63f, 20.04f, 8.36f, 19.51f, 9.05f, 19.2f)
            curveTo(9.16f, 18.43f, 9.47f, 17.9f, 9.81f, 17.6f)
            curveTo(7.15f, 17.3f, 4.34f, 16.27f, 4.34f, 11.67f)
            curveTo(4.34f, 10.36f, 4.81f, 9.29f, 5.58f, 8.45f)
            curveTo(5.46f, 8.15f, 5.04f, 6.92f, 5.7f, 5.27f)
            curveTo(5.7f, 5.27f, 6.71f, 4.95f, 9f, 6.5f)
            curveTo(9.96f, 6.23f, 10.98f, 6.1f, 12f, 6.09f)
            curveTo(13.02f, 6.1f, 14.05f, 6.23f, 15f, 6.5f)
            curveTo(17.29f, 4.95f, 18.3f, 5.27f, 18.3f, 5.27f)
            curveTo(18.96f, 6.92f, 18.54f, 8.15f, 18.42f, 8.45f)
            curveTo(19.19f, 9.29f, 19.66f, 10.36f, 19.66f, 11.67f)
            curveTo(19.66f, 16.28f, 16.85f, 17.29f, 14.18f, 17.59f)
            curveTo(14.61f, 17.96f, 14.99f, 18.69f, 14.99f, 19.81f)
            curveTo(14.99f, 21.41f, 14.98f, 22.71f, 14.98f, 23.11f)
            curveTo(14.98f, 23.43f, 15.2f, 23.81f, 15.8f, 23.69f)
            curveTo(20.57f, 22.1f, 24f, 17.6f, 24f, 12.3f)
            curveTo(24f, 5.67f, 18.63f, 0.3f, 12f, 0.3f)
            close()
        }
    }.build()
}

private val BARE_URL_REGEX = Regex("https?://[^\\s<>()\\]]+")

private fun buildStyledInline(
    input: String,
    proseColor: Color,
    brightColor: Color,
    codeColor: Color,
    codeBg: Color,
    linkColor: Color,
    fileBadgeBg: Color,
    resolvedDriveLabels: Map<String, String> = emptyMap()
): AnnotatedString = buildAnnotatedString {
    appendStyledInline(input, proseColor, brightColor, codeColor, codeBg, linkColor, fileBadgeBg, isBold = false, resolvedDriveLabels = resolvedDriveLabels)
}

private fun AnnotatedString.Builder.appendStyledInline(
    input: String,
    proseColor: Color,
    brightColor: Color,
    codeColor: Color,
    codeBg: Color,
    linkColor: Color,
    fileBadgeBg: Color,
    isBold: Boolean,
    resolvedDriveLabels: Map<String, String> = emptyMap()
) {
    var i = 0
    while (i < input.length) {
        when {
            // Antigravity Zin Dynamic Context Mention: @[label](https://drive.google.com/...)
            input.startsWith("@[", i) -> {
                val closeBracket = input.indexOf(']', i + 2)
                if (closeBracket != -1 && closeBracket + 1 < input.length && input[closeBracket + 1] == '(') {
                    val closeParen = findMatchingParen(input, closeBracket + 1)
                    if (closeParen != -1) {
                        val label = input.substring(i + 2, closeBracket).replace("`", "")
                        val target = input.substring(closeBracket + 2, closeParen).trim()
                        val linkStyle = TextLinkStyles(
                            style = SpanStyle(color = linkColor, fontWeight = FontWeight.Medium)
                        )
                        if (target.startsWith("http://", true) || target.startsWith("https://", true)) {
                            pushLink(LinkAnnotation.Url(url = target, styles = linkStyle))
                            when {
                                isGoogleDriveUrl(target) -> appendInlineContent(INLINE_GDRIVE_ICON_ID, "[Drive]")
                                isGitHubUrl(target) -> appendInlineContent(INLINE_GITHUB_ICON_ID, "[GitHub]")
                            }
                            append(label)
                            pop()
                        } else {
                            withStyle(SpanStyle(color = linkColor, fontWeight = FontWeight.Medium)) { append(label) }
                        }
                        i = closeParen + 1
                        continue
                    }
                }
                append(input[i])
                i++
            }

            // Markdown Link: [label](url) -> file icon badge for file:///, clickable URL for https://
            input[i] == '[' -> {
                val closeBracket = input.indexOf(']', i + 1)
                if (closeBracket != -1 && closeBracket + 1 < input.length && input[closeBracket + 1] == '(') {
                    val closeParen = findMatchingParen(input, closeBracket + 1)
                    if (closeParen != -1) {
                        val label = input.substring(i + 1, closeBracket)
                        val target = input.substring(closeBracket + 2, closeParen).trim()
                        if (target.startsWith("file://", ignoreCase = true)) {
                            val cleanLabel = label.replace("`", "")
                            val fileIconId = resolveFileInlineIconId(cleanLabel, target)
                            withStyle(
                                SpanStyle(
                                    color = linkColor,
                                    fontWeight = FontWeight.SemiBold
                                )
                            ) {
                                appendInlineContent(fileIconId, "📄")
                                append(cleanLabel)
                            }
                        } else if (target.startsWith("http://", ignoreCase = true) || target.startsWith("https://", ignoreCase = true)) {
                            val linkStyle = TextLinkStyles(
                                style = SpanStyle(
                                    color = linkColor,
                                    fontWeight = if (isBold) FontWeight.SemiBold else FontWeight.Normal
                                )
                            )
                            pushLink(LinkAnnotation.Url(url = target, styles = linkStyle))
                            when {
                                isGitHubUrl(target) -> appendInlineContent(INLINE_GITHUB_ICON_ID, "[GitHub]")
                                isGoogleDriveUrl(target) -> appendInlineContent(INLINE_GDRIVE_ICON_ID, "[Drive]")
                            }
                            append(label.replace("`", ""))
                            appendInlineContent(INLINE_EXT_LINK_ICON_ID, "↗")
                            pop()
                        } else {
                            withStyle(SpanStyle(color = linkColor)) { append(label) }
                        }
                        i = closeParen + 1
                        continue
                    }
                }
                append(input[i])
                i++
            }

            // Bold: **text** (recursively parses inner `code` and links!)
            input.startsWith("**", i) -> {
                val end = input.indexOf("**", i + 2)
                if (end != -1) {
                    withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = brightColor)) {
                        appendStyledInline(
                            input.substring(i + 2, end),
                            brightColor,
                            brightColor,
                            codeColor,
                            codeBg,
                            linkColor,
                            fileBadgeBg,
                            isBold = true,
                            resolvedDriveLabels = resolvedDriveLabels
                        )
                    }
                    i = end + 2
                } else {
                    append(input[i])
                    i++
                }
            }

            // Strikethrough: ~~text~~
            input.startsWith("~~", i) -> {
                val end = input.indexOf("~~", i + 2)
                if (end != -1) {
                    withStyle(SpanStyle(textDecoration = TextDecoration.LineThrough, color = proseColor.copy(alpha = 0.65f))) {
                        append(input.substring(i + 2, end))
                    }
                    i = end + 2
                } else {
                    append(input[i])
                    i++
                }
            }

            // Inline Code: `code` -> Clean warm amber monospace text without gray box
            input[i] == '`' -> {
                val end = input.indexOf('`', i + 1)
                if (end != -1) {
                    withStyle(
                        SpanStyle(
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.8.sp,
                            color = codeColor,
                            fontWeight = if (isBold) FontWeight.SemiBold else FontWeight.Normal
                        )
                    ) {
                        append(input.substring(i + 1, end))
                    }
                    i = end + 1
                } else {
                    append(input[i])
                    i++
                }
            }

            // Italic: *text* (avoid matching list stars or spaces)
            input[i] == '*' && i + 1 < input.length && input[i + 1] != ' ' && input[i + 1] != '*' -> {
                val end = input.indexOf('*', i + 1)
                if (end != -1 && input[end - 1] != ' ') {
                    withStyle(SpanStyle(fontStyle = FontStyle.Italic, color = proseColor.copy(alpha = 0.92f))) {
                        appendStyledInline(
                            input.substring(i + 1, end),
                            proseColor,
                            brightColor,
                            codeColor,
                            codeBg,
                            linkColor,
                            fileBadgeBg,
                            isBold = isBold
                        )
                    }
                    i = end + 1
                } else {
                    append(input[i])
                    i++
                }
            }

            // Bare URL: https://... or http://... (shows GitHub Octocat icon + external-link arrow like Antigravity Zin!)
            input.startsWith("https://", i) || input.startsWith("http://", i) -> {
                val m = BARE_URL_REGEX.find(input, i)
                if (m != null && m.range.first == i) {
                    val rawUrl = m.value.trimEnd('.', ',', ';', ':', ')', ']')
                    val isDrive = isGoogleDriveUrl(rawUrl)
                    val resolvedLabel = if (isDrive) {
                        DRIVE_ID_MD_REGEX.find(rawUrl)?.groupValues?.getOrNull(1)?.let { resolvedDriveLabels[it] }
                    } else null
                    val linkStyle = TextLinkStyles(
                        style = SpanStyle(
                            color = linkColor,
                            fontWeight = if (isDrive) FontWeight.Medium else FontWeight.Normal
                        )
                    )
                    pushLink(LinkAnnotation.Url(url = rawUrl, styles = linkStyle))
                    when {
                        isGitHubUrl(rawUrl) -> appendInlineContent(INLINE_GITHUB_ICON_ID, "[GitHub]")
                        isDrive -> appendInlineContent(INLINE_GDRIVE_ICON_ID, "[Drive]")
                    }
                    append(resolvedLabel ?: rawUrl)
                    if (!isDrive || resolvedLabel == null) {
                        appendInlineContent(INLINE_EXT_LINK_ICON_ID, "↗")
                    }
                    pop()
                    i += rawUrl.length
                } else {
                    append(input[i])
                    i++
                }
            }

            else -> {
                append(input[i])
                i++
            }
        }
    }
}

private fun findMatchingParen(s: String, openIdx: Int): Int {
    var depth = 0
    for (k in openIdx until s.length) {
        when (s[k]) {
            '(' -> depth++
            ')' -> {
                depth--
                if (depth == 0) return k
            }
        }
    }
    return -1
}
