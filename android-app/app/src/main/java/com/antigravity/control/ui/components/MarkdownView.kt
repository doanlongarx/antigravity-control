package com.antigravity.control.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private sealed class MdBlock {
    data class Paragraph(val text: String) : MdBlock()
    data class Heading(val level: Int, val text: String) : MdBlock()
    data class Bullet(val text: String) : MdBlock()
    data class CodeBlock(val lang: String, val code: String) : MdBlock()
}

private fun parseMarkdownBlocks(raw: String): List<MdBlock> {
    val lines = raw.replace("\r\n", "\n").split("\n")
    val blocks = mutableListOf<MdBlock>()
    var inCode = false
    var codeLang = ""
    val codeBuf = StringBuilder()

    for (line in lines) {
        if (line.trimStart().startsWith("```")) {
            if (!inCode) {
                inCode = true
                codeLang = line.trimStart().removePrefix("```").trim()
                codeBuf.clear()
            } else {
                blocks.add(MdBlock.CodeBlock(codeLang, codeBuf.toString().trimEnd()))
                inCode = false
            }
            continue
        }
        if (inCode) {
            codeBuf.append(line).append("\n")
            continue
        }
        val trimmed = line.trim()
        when {
            trimmed.isEmpty() -> Unit
            trimmed.startsWith("### ") -> blocks.add(MdBlock.Heading(3, trimmed.removePrefix("### ")))
            trimmed.startsWith("## ") -> blocks.add(MdBlock.Heading(2, trimmed.removePrefix("## ")))
            trimmed.startsWith("# ") -> blocks.add(MdBlock.Heading(1, trimmed.removePrefix("# ")))
            trimmed.startsWith("- ") || trimmed.startsWith("* ") ->
                blocks.add(MdBlock.Bullet(trimmed.drop(2)))
            else -> blocks.add(MdBlock.Paragraph(trimmed))
        }
    }
    if (inCode && codeBuf.isNotEmpty()) {
        blocks.add(MdBlock.CodeBlock(codeLang, codeBuf.toString().trimEnd()))
    }
    return blocks
}

@Composable
fun MarkdownText(
    markdown: String,
    modifier: Modifier = Modifier
) {
    val clipboard = LocalClipboardManager.current
    val blocks = parseMarkdownBlocks(markdown)
    val cs = MaterialTheme.colorScheme

    SelectionContainer {
        Column(
            modifier = modifier,
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            for (block in blocks) {
                when (block) {
                    is MdBlock.Heading -> {
                        val size = when (block.level) {
                            1 -> 18.sp
                            2 -> 16.sp
                            else -> 15.sp
                        }
                        Text(
                            text = styleInline(block.text),
                            fontSize = size,
                            fontWeight = FontWeight.SemiBold,
                            color = cs.onSurface
                        )
                    }
                    is MdBlock.Bullet -> {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("•", color = cs.primary, fontWeight = FontWeight.Bold)
                            Text(
                                text = styleInline(block.text),
                                style = MaterialTheme.typography.bodyMedium,
                                color = cs.onSurface
                            )
                        }
                    }
                    is MdBlock.Paragraph -> {
                        Text(
                            text = styleInline(block.text),
                            style = MaterialTheme.typography.bodyMedium,
                            color = cs.onSurface
                        )
                    }
                    is MdBlock.CodeBlock -> {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(cs.background)
                                .border(1.dp, cs.outline, RoundedCornerShape(12.dp))
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(cs.surfaceVariant.copy(alpha = 0.7f))
                                    .padding(horizontal = 12.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = block.lang.ifBlank { "code" },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = cs.onSurfaceVariant
                                )
                                IconButton(
                                    onClick = { clipboard.setText(AnnotatedString(block.code)) },
                                    modifier = Modifier.padding(0.dp)
                                ) {
                                    Icon(
                                        Icons.Outlined.ContentCopy,
                                        contentDescription = "Sao chép",
                                        tint = cs.onSurfaceVariant
                                    )
                                }
                            }
                            Text(
                                text = block.code,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 12.sp,
                                lineHeight = 17.sp,
                                color = cs.onSurface,
                                modifier = Modifier
                                    .horizontalScroll(rememberScrollState())
                                    .padding(12.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun styleInline(input: String): AnnotatedString {
    val cs = MaterialTheme.colorScheme
    return buildAnnotatedString {
        var i = 0
        while (i < input.length) {
            when {
                input.startsWith("**", i) -> {
                    val end = input.indexOf("**", i + 2)
                    if (end != -1) {
                        withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = cs.onSurface)) {
                            append(input.substring(i + 2, end))
                        }
                        i = end + 2
                    } else {
                        append(input[i])
                        i++
                    }
                }
                input[i] == '`' -> {
                    val end = input.indexOf('`', i + 1)
                    if (end != -1) {
                        withStyle(
                            SpanStyle(
                                fontFamily = FontFamily.Monospace,
                                background = cs.surfaceVariant,
                                color = cs.secondary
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
                else -> {
                    append(input[i])
                    i++
                }
            }
        }
    }
}
