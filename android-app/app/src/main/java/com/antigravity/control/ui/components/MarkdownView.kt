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
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ContentCopy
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
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.antigravity.control.ui.theme.AgyColors
import kotlinx.coroutines.delay

private sealed class MdBlock {
    data class Paragraph(val text: String) : MdBlock()
    data class Heading(val level: Int, val text: String) : MdBlock()
    data class Bullet(val indent: Int, val text: String) : MdBlock()
    data class OrderedItem(val number: String, val indent: Int, val text: String) : MdBlock()
    data class Blockquote(val text: String) : MdBlock()
    data object Divider : MdBlock()
    data class Table(val headers: List<String>, val rows: List<List<String>>) : MdBlock()
    data class CodeBlock(val lang: String, val code: String) : MdBlock()
}

private val ORDERED_REGEX = Regex("^(\\s*)(\\d+)\\.\\s+(.*)$")
private val BULLET_REGEX = Regex("^(\\s*)[-*+]\\s+(.*)$")
private val TABLE_SEP_REGEX = Regex("^\\|?\\s*:?-+:?\\s*(\\|\\s*:?-+:?\\s*)+\\|?$")

private fun parseMarkdownBlocks(raw: String): List<MdBlock> {
    val lines = raw.replace("\r\n", "\n").split("\n")
    val blocks = mutableListOf<MdBlock>()
    var inCode = false
    var codeLang = ""
    val codeBuf = StringBuilder()
    var i = 0

    while (i < lines.size) {
        val line = lines[i]
        val trimStart = line.trimStart()

        if (trimStart.startsWith("```")) {
            if (!inCode) {
                inCode = true
                codeLang = trimStart.removePrefix("```").trim()
                codeBuf.clear()
            } else {
                blocks.add(MdBlock.CodeBlock(codeLang, codeBuf.toString().trimEnd()))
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
            i++
            continue
        }

        // Horizontal rule
        if (trimmed == "---" || trimmed == "***" || trimmed == "___") {
            blocks.add(MdBlock.Divider)
            i++
            continue
        }

        // Headings
        when {
            trimmed.startsWith("#### ") -> { blocks.add(MdBlock.Heading(4, trimmed.removePrefix("#### "))); i++; continue }
            trimmed.startsWith("### ") -> { blocks.add(MdBlock.Heading(3, trimmed.removePrefix("### "))); i++; continue }
            trimmed.startsWith("## ") -> { blocks.add(MdBlock.Heading(2, trimmed.removePrefix("## "))); i++; continue }
            trimmed.startsWith("# ") -> { blocks.add(MdBlock.Heading(1, trimmed.removePrefix("# "))); i++; continue }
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
            blocks.add(MdBlock.Table(headers, rows))
            continue
        }

        // Blockquotes (group consecutive `>` lines)
        if (trimmed.startsWith(">")) {
            val qLines = mutableListOf<String>()
            while (i < lines.size && lines[i].trim().startsWith(">")) {
                qLines.add(lines[i].trim().removePrefix(">").trimStart())
                i++
            }
            blocks.add(MdBlock.Blockquote(qLines.joinToString("\n")))
            continue
        }

        // Ordered list item (1. / 2. / ...)
        val ord = ORDERED_REGEX.matchEntire(line)
        if (ord != null) {
            val indent = (ord.groupValues[1].length / 2).coerceIn(0, 3)
            blocks.add(MdBlock.OrderedItem(ord.groupValues[2], indent, ord.groupValues[3]))
            i++
            continue
        }

        // Bullet list item (- / * / + with nesting support)
        val bul = BULLET_REGEX.matchEntire(line)
        if (bul != null) {
            val indent = (bul.groupValues[1].length / 2).coerceIn(0, 3)
            blocks.add(MdBlock.Bullet(indent, bul.groupValues[2]))
            i++
            continue
        }

        // Paragraph (merge consecutive plain lines smoothly)
        val pLines = mutableListOf(trimmed)
        i++
        while (i < lines.size) {
            val next = lines[i]
            val nt = next.trim()
            if (nt.isEmpty() ||
                nt.startsWith("```") ||
                nt.startsWith("#") ||
                nt.startsWith(">") ||
                nt == "---" || nt == "***" ||
                BULLET_REGEX.matches(next) ||
                ORDERED_REGEX.matches(next) ||
                (nt.contains("|") && i + 1 < lines.size && TABLE_SEP_REGEX.matches(lines[i + 1].trim()))
            ) break
            pLines.add(nt)
            i++
        }
        blocks.add(MdBlock.Paragraph(pLines.joinToString("\n")))
    }

    if (inCode && codeBuf.isNotEmpty()) {
        blocks.add(MdBlock.CodeBlock(codeLang, codeBuf.toString().trimEnd()))
    }
    return blocks
}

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
    modifier: Modifier = Modifier
) {
    val cs = MaterialTheme.colorScheme
    val isDark = cs.background.luminance() < 0.5f
    val blocks = remember(markdown) { parseMarkdownBlocks(markdown) }

    val brightColor = if (isDark) AgyColors.DarkTextBright else cs.onSurface
    val proseColor = if (isDark) AgyColors.DarkTextPrimary else cs.onSurface
    val codeColor = if (isDark) AgyColors.InlineCodeAmber else Color(0xFFB45309)
    val codeBg = if (isDark) AgyColors.InlineCodeBgDark else Color(0xFFEAECEF)
    val linkColor = if (isDark) AgyColors.LinkBlue else Color(0xFF1D4ED8)
    val fileBadgeBg = if (isDark) AgyColors.FileBadgeBgDark else Color(0xFFE0ECFF)
    val bulletColor = cs.onSurfaceVariant.copy(alpha = 0.85f)

    SelectionContainer {
        Column(
            modifier = modifier,
            verticalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            for (block in blocks) {
                when (block) {
                    is MdBlock.Heading -> {
                        val size = when (block.level) {
                            1 -> 18.sp
                            2 -> 16.sp
                            3 -> 15.sp
                            else -> 14.sp
                        }
                        Text(
                            text = buildStyledInline(block.text, brightColor, brightColor, codeColor, codeBg, linkColor, fileBadgeBg),
                            fontSize = size,
                            lineHeight = (size.value + 7f).sp,
                            fontWeight = FontWeight.SemiBold,
                            color = brightColor,
                            modifier = Modifier.padding(top = 4.dp)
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
                                color = bulletColor,
                                fontSize = 14.sp,
                                lineHeight = 22.sp
                            )
                            Text(
                                text = buildStyledInline(block.text, proseColor, brightColor, codeColor, codeBg, linkColor, fileBadgeBg),
                                fontSize = 14.sp,
                                lineHeight = 22.sp,
                                color = proseColor,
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
                                color = bulletColor,
                                fontSize = 14.sp,
                                lineHeight = 22.sp,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = buildStyledInline(block.text, proseColor, brightColor, codeColor, codeBg, linkColor, fileBadgeBg),
                                fontSize = 14.sp,
                                lineHeight = 22.sp,
                                color = proseColor,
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
                                text = buildStyledInline(block.text, proseColor.copy(alpha = 0.92f), brightColor, codeColor, codeBg, linkColor, fileBadgeBg),
                                fontSize = 13.5.sp,
                                lineHeight = 20.sp,
                                color = proseColor.copy(alpha = 0.92f),
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }

                    is MdBlock.Divider -> {
                        HorizontalDivider(
                            color = cs.outline.copy(alpha = 0.55f),
                            modifier = Modifier.padding(vertical = 4.dp)
                        )
                    }

                    is MdBlock.Table -> {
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
                                block.headers.forEach { h ->
                                    Text(
                                        text = buildStyledInline(h, brightColor, brightColor, codeColor, codeBg, linkColor, fileBadgeBg),
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = brightColor,
                                        modifier = Modifier.width(120.dp)
                                    )
                                }
                            }
                            block.rows.forEach { r ->
                                HorizontalDivider(color = cs.outline.copy(alpha = 0.45f))
                                Row(
                                    modifier = Modifier
                                        .background(cs.surface.copy(alpha = 0.5f))
                                        .padding(horizontal = 10.dp, vertical = 6.dp),
                                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                                ) {
                                    r.forEach { cell ->
                                        Text(
                                            text = buildStyledInline(cell, proseColor, brightColor, codeColor, codeBg, linkColor, fileBadgeBg),
                                            fontSize = 12.5.sp,
                                            lineHeight = 18.sp,
                                            color = proseColor,
                                            modifier = Modifier.width(120.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    is MdBlock.Paragraph -> {
                        Text(
                            text = buildStyledInline(block.text, proseColor, brightColor, codeColor, codeBg, linkColor, fileBadgeBg),
                            fontSize = 14.sp,
                            lineHeight = 22.sp,
                            color = proseColor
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

private val BARE_URL_REGEX = Regex("https?://[^\\s<>()\\]]+")

private fun buildStyledInline(
    input: String,
    proseColor: Color,
    brightColor: Color,
    codeColor: Color,
    codeBg: Color,
    linkColor: Color,
    fileBadgeBg: Color
): AnnotatedString = buildAnnotatedString {
    appendStyledInline(input, proseColor, brightColor, codeColor, codeBg, linkColor, fileBadgeBg, isBold = false)
}

private fun AnnotatedString.Builder.appendStyledInline(
    input: String,
    proseColor: Color,
    brightColor: Color,
    codeColor: Color,
    codeBg: Color,
    linkColor: Color,
    fileBadgeBg: Color,
    isBold: Boolean
) {
    var i = 0
    while (i < input.length) {
        when {
            // Markdown Link: [label](url) -> file badge for file:///, clickable URL for https://
            input[i] == '[' -> {
                val closeBracket = input.indexOf(']', i + 1)
                if (closeBracket != -1 && closeBracket + 1 < input.length && input[closeBracket + 1] == '(') {
                    val closeParen = findMatchingParen(input, closeBracket + 1)
                    if (closeParen != -1) {
                        val label = input.substring(i + 1, closeBracket)
                        val target = input.substring(closeBracket + 2, closeParen).trim()
                        if (target.startsWith("file://", ignoreCase = true)) {
                            val cleanLabel = label.replace("`", "")
                            withStyle(
                                SpanStyle(
                                    color = linkColor,
                                    background = fileBadgeBg,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            ) {
                                append(" $cleanLabel ")
                            }
                        } else if (target.startsWith("http://", ignoreCase = true) || target.startsWith("https://", ignoreCase = true)) {
                            val linkStyle = TextLinkStyles(
                                style = SpanStyle(
                                    color = linkColor,
                                    fontWeight = if (isBold) FontWeight.SemiBold else FontWeight.Normal,
                                    textDecoration = TextDecoration.Underline
                                )
                            )
                            pushLink(LinkAnnotation.Url(url = target, styles = linkStyle))
                            append(label.replace("`", ""))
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
                            isBold = true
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

            // Inline Code: `code` -> Official Antigravity Desktop warm amber monospace pill!
            input[i] == '`' -> {
                val end = input.indexOf('`', i + 1)
                if (end != -1) {
                    withStyle(
                        SpanStyle(
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.8.sp,
                            background = codeBg,
                            color = codeColor,
                            fontWeight = if (isBold) FontWeight.SemiBold else FontWeight.Normal
                        )
                    ) {
                        append(" ${input.substring(i + 1, end)} ")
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

            // Bare URL: https://... or http://...
            input.startsWith("https://", i) || input.startsWith("http://", i) -> {
                val m = BARE_URL_REGEX.find(input, i)
                if (m != null && m.range.first == i) {
                    val rawUrl = m.value.trimEnd('.', ',', ';', ':', ')', ']')
                    val linkStyle = TextLinkStyles(
                        style = SpanStyle(
                            color = linkColor,
                            textDecoration = TextDecoration.Underline
                        )
                    )
                    pushLink(LinkAnnotation.Url(url = rawUrl, styles = linkStyle))
                    append(rawUrl)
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
