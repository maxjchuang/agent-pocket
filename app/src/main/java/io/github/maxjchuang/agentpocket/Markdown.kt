package io.github.maxjchuang.agentpocket

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/* ───────────────────────── 轻量 Markdown：只覆盖 Codex 回复里常见的写法 ─────────────────────────
   标题 / 段落 / 列表 / 引用 / 围栏代码 / 表格 / 行内 **粗体** `代码` [链接](url)                */

sealed interface MdBlock {
    data class Heading(val level: Int, val text: String) : MdBlock
    data class Paragraph(val text: String) : MdBlock
    data class Code(val lang: String, val code: String) : MdBlock
    data class ListItem(val marker: String, val text: String, val indent: Int) : MdBlock
    data class Quote(val text: String) : MdBlock
    data class Table(val rows: List<List<String>>) : MdBlock
    data object Rule : MdBlock
}

private val HEADING = Regex("^(#{1,6})\\s+(.*)$")
private val LIST = Regex("^(\\s*)([-*+]|\\d+[.)])\\s+(.*)$")
private val RULE = Regex("^\\s*([-*_])(\\s*\\1){2,}\\s*$")
private val TABLE_SEP = Regex("^\\s*\\|?\\s*:?-{2,}:?\\s*(\\|\\s*:?-{2,}:?\\s*)*\\|?\\s*$")

fun parseMarkdown(src: String): List<MdBlock> {
    val lines = src.replace("\r\n", "\n").split("\n")
    val out = ArrayList<MdBlock>()
    val para = StringBuilder()
    fun flushPara() {
        if (para.isNotBlank()) out.add(MdBlock.Paragraph(para.toString().trim()))
        para.setLength(0)
    }
    var i = 0
    while (i < lines.size) {
        val line = lines[i]
        val trimmed = line.trim()
        if (trimmed.startsWith("```")) {
            flushPara()
            val lang = trimmed.removePrefix("```").trim()
            val code = StringBuilder()
            i++
            while (i < lines.size && !lines[i].trim().startsWith("```")) {
                code.append(lines[i]).append("\n")
                i++
            }
            out.add(MdBlock.Code(lang, code.toString().trimEnd('\n')))
            i++
            continue
        }
        if (trimmed.isEmpty()) {
            flushPara()
            i++
            continue
        }
        val h = HEADING.matchEntire(trimmed)
        if (h != null) {
            flushPara()
            out.add(MdBlock.Heading(h.groupValues[1].length, h.groupValues[2].trim()))
            i++
            continue
        }
        if (RULE.matches(trimmed) && para.isEmpty()) {
            out.add(MdBlock.Rule)
            i++
            continue
        }
        if (trimmed.startsWith(">")) {
            flushPara()
            val quote = StringBuilder()
            while (i < lines.size && lines[i].trim().startsWith(">")) {
                quote.append(lines[i].trim().removePrefix(">").trim()).append(" ")
                i++
            }
            out.add(MdBlock.Quote(quote.toString().trim()))
            continue
        }
        // 表格：当前行含 |，下一行是分隔行
        if (trimmed.contains("|") && i + 1 < lines.size && TABLE_SEP.matches(lines[i + 1].trim())) {
            flushPara()
            val rows = ArrayList<List<String>>()
            fun cells(l: String): List<String> = l.trim().trim('|').split("|").map { it.trim() }
            rows.add(cells(line))
            i += 2
            while (i < lines.size && lines[i].trim().contains("|") && lines[i].isNotBlank()) {
                rows.add(cells(lines[i]))
                i++
            }
            out.add(MdBlock.Table(rows))
            continue
        }
        val li = LIST.matchEntire(line)
        if (li != null) {
            flushPara()
            val indent = li.groupValues[1].length
            val marker = if (li.groupValues[2].first().isDigit()) li.groupValues[2] else "•"
            out.add(MdBlock.ListItem(marker, li.groupValues[3], indent / 2))
            i++
            continue
        }
        if (para.isNotEmpty()) para.append("\n")
        para.append(trimmed)
        i++
    }
    flushPara()
    return out
}

@Composable
private fun inlineString(
    text: String,
    color: Color,
    codeBg: Color,
    linkColor: Color,
): AnnotatedString {
    return buildAnnotatedString {
        var i = 0
        val n = text.length
        fun appendPlain(s: String) { append(s) }
        while (i < n) {
            // **bold**
            if (text.startsWith("**", i)) {
                val end = text.indexOf("**", i + 2)
                if (end > i + 2) {
                    withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = color)) {
                        append(text.substring(i + 2, end))
                    }
                    i = end + 2
                    continue
                }
            }
            // `code`
            if (text[i] == '`') {
                val end = text.indexOf('`', i + 1)
                if (end > i + 1) {
                    withStyle(SpanStyle(fontFamily = FontFamily.Monospace, fontSize = 12.5.sp, background = codeBg, color = color)) {
                        append(" " + text.substring(i + 1, end) + " ")
                    }
                    i = end + 1
                    continue
                }
            }
            // [label](url)
            if (text[i] == '[') {
                val close = text.indexOf("](", i)
                if (close > i) {
                    val end = text.indexOf(')', close + 2)
                    if (end > close) {
                        val label = text.substring(i + 1, close)
                        val url = text.substring(close + 2, end).trim()
                        try {
                            withLink(LinkAnnotation.Url(url, TextLinkStyles(SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline)))) {
                                append(label)
                            }
                        } catch (_: Exception) {
                            append(label)
                        }
                        i = end + 1
                        continue
                    }
                }
            }
            // 图片 ![alt](url) → 只显示 alt，避免在手机里拉远程图
            if (text.startsWith("![", i)) {
                val close = text.indexOf("](", i)
                if (close > i) {
                    val end = text.indexOf(')', close + 2)
                    if (end > close) {
                        val alt = text.substring(i + 2, close)
                        append(if (alt.isBlank()) "［图片］" else "［图片：$alt］")
                        i = end + 1
                        continue
                    }
                }
            }
            appendPlain(text[i].toString())
            i++
        }
    }
}

@Composable
fun InlineMarkdown(text: String, style: TextStyle, color: Color = MaterialTheme.colorScheme.onSurface, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    Text(
        text = inlineString(text, color, cs.surfaceVariant, cs.primary),
        style = style,
        color = color,
        modifier = modifier,
    )
}

@Composable
fun MarkdownView(text: String, modifier: Modifier = Modifier, compact: Boolean = false) {
    val cs = MaterialTheme.colorScheme
    val blocks = parseMarkdown(text)
    val bodySize = if (compact) 13.sp else 14.5.sp
    val lineHeight = if (compact) 20.sp else 23.5.sp
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 8.dp)) {
        blocks.forEach { block ->
            when (block) {
                is MdBlock.Heading -> Text(
                    inlineString(block.text, cs.onSurface, cs.surfaceVariant, cs.primary),
                    fontSize = when (block.level) { 1 -> 21.sp; 2 -> 19.sp; 3 -> 17.sp; else -> 16.sp },
                    fontWeight = FontWeight.Bold,
                    lineHeight = 26.sp,
                    modifier = Modifier.padding(top = 6.dp),
                )
                is MdBlock.Paragraph -> SelectionContainer {
                    Text(
                        inlineString(block.text, cs.onSurface, cs.surfaceVariant, cs.primary),
                        fontSize = bodySize,
                        lineHeight = lineHeight,
                        color = cs.onSurface,
                    )
                }
                is MdBlock.Code -> Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = cs.surfaceVariant,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    SelectionContainer {
                        Text(
                            block.code,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp,
                            lineHeight = 18.sp,
                            color = cs.onSurface,
                            modifier = Modifier.horizontalScroll(rememberScrollState()).padding(10.dp),
                        )
                    }
                }
                is MdBlock.ListItem -> Row(Modifier.padding(start = (block.indent * 14).dp)) {
                    Text(block.marker, fontSize = bodySize, lineHeight = lineHeight, color = cs.onSurfaceVariant, modifier = Modifier.width(22.dp))
                    Text(
                        inlineString(block.text, cs.onSurface, cs.surfaceVariant, cs.primary),
                        fontSize = bodySize,
                        lineHeight = lineHeight,
                        color = cs.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                }
                is MdBlock.Quote -> Row {
                    Surface(Modifier.width(3.dp).padding(vertical = 2.dp), color = cs.outlineVariant) { Spacer(Modifier.width(3.dp)) }
                    Spacer(Modifier.width(8.dp))
                    Text(
                        inlineString(block.text, cs.onSurfaceVariant, cs.surfaceVariant, cs.primary),
                        fontSize = bodySize,
                        lineHeight = lineHeight,
                        fontStyle = FontStyle.Italic,
                        color = cs.onSurfaceVariant,
                    )
                }
                is MdBlock.Table -> Surface(shape = RoundedCornerShape(10.dp), color = cs.surfaceVariant, modifier = Modifier.fillMaxWidth()) {
                    SelectionContainer {
                        Text(
                            block.rows.joinToString("\n") { row -> row.joinToString("  │  ") },
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            lineHeight = 17.sp,
                            color = cs.onSurface,
                            modifier = Modifier.horizontalScroll(rememberScrollState()).padding(10.dp),
                        )
                    }
                }
                MdBlock.Rule -> Surface(Modifier.fillMaxWidth().padding(vertical = 4.dp), color = cs.outlineVariant) { Spacer(Modifier.fillMaxWidth().padding(top = 1.dp)) }
            }
        }
    }
}
