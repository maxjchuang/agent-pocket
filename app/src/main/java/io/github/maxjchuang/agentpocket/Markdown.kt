package io.github.maxjchuang.agentpocket

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/* ───────────────────────── Markdown：覆盖回复里常见的写法 ─────────────────────────
   标题 / 段落 / 列表 / 引用 / 围栏代码（语言 + 复制 + 轻量高亮）/ 表格 / 行内样式 / 链接 */

sealed interface MdBlock {
    data class Heading(val level: Int, val text: String) : MdBlock
    data class Paragraph(val text: String) : MdBlock
    data class Code(val lang: String, val code: String) : MdBlock
    data class ListItem(val marker: String, val text: String, val indent: Int) : MdBlock
    data class Quote(val text: String) : MdBlock
    data class Table(val rows: List<List<String>>) : MdBlock
    data class Image(val alt: String, val url: String) : MdBlock
    data class Directive(val name: String, val attrs: String) : MdBlock
    data object Rule : MdBlock
}

private val HEADING = Regex("^(#{1,6})\\s+(.*)$")
private val LIST = Regex("^(\\s*)([-*+]|\\d+[.)])\\s+(.*)$")
private val RULE = Regex("^\\s*([-*_])(\\s*\\1){2,}\\s*$")
private val TABLE_SEP = Regex("^\\s*\\|?\\s*:?-{2,}:?\\s*(\\|\\s*:?-{2,}:?\\s*)*\\|?\\s*$")
private val DIRECTIVE = Regex("^::([A-Za-z0-9_-]+)\\{(.*)\\}$")
private val IMAGE_LINE = Regex("^!\\[([^\\]]*)\\]\\(([^)]+)\\)$")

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
        val fence = when {
            trimmed.startsWith("```") -> "```"
            trimmed.startsWith("~~~") -> "~~~"
            else -> ""
        }
        if (fence.isNotEmpty()) {
            flushPara()
            val lang = trimmed.removePrefix(fence).trim()
            val code = StringBuilder()
            i++
            while (i < lines.size && !lines[i].trim().startsWith(fence)) {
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
        val im = IMAGE_LINE.matchEntire(trimmed)
        if (im != null) {
            flushPara()
            out.add(MdBlock.Image(im.groupValues[1], im.groupValues[2].trim()))
            i++
            continue
        }
        val dm = DIRECTIVE.matchEntire(trimmed)
        if (dm != null) {
            flushPara()
            out.add(MdBlock.Directive(dm.groupValues[1], dm.groupValues[2]))
            i++
            continue
        }
        if (trimmed.startsWith(">")) {
            flushPara()
            val quote = StringBuilder()
            while (i < lines.size && lines[i].trim().startsWith(">")) {
                if (quote.isNotEmpty()) quote.append("\n")
                quote.append(lines[i].trim().removePrefix(">").trim())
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
        while (i < n) {
            // ![alt](url) — 先于普通链接判断，避免被当成 [alt](url)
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
            // **bold** / __bold__
            if (text.startsWith("**", i) || text.startsWith("__", i)) {
                val mark = text.substring(i, i + 2)
                val end = text.indexOf(mark, i + 2)
                if (end > i + 2) {
                    withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = color)) {
                        append(text.substring(i + 2, end))
                    }
                    i = end + 2
                    continue
                }
            }
            // ~~strike~~
            if (text.startsWith("~~", i)) {
                val end = text.indexOf("~~", i + 2)
                if (end > i + 2) {
                    withStyle(SpanStyle(textDecoration = TextDecoration.LineThrough, color = color)) {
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
            // *italic* / _italic_
            if ((text[i] == '*' || text[i] == '_') && (i + 1 >= n || text[i + 1] != text[i])) {
                val mark = text[i]
                val end = text.indexOf(mark, i + 1)
                if (end > i + 1) {
                    withStyle(SpanStyle(fontStyle = FontStyle.Italic, color = color)) {
                        append(text.substring(i + 1, end))
                    }
                    i = end + 1
                    continue
                }
            }
            append(text[i].toString())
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

/** 小号复制按钮；用于整条消息、代码块等。 */
@Composable
fun CopyButton(text: String, label: String = "复制", modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(1200)
            copied = false
        }
    }
    val cs = MaterialTheme.colorScheme
    Text(
        if (copied) "已复制" else label,
        fontSize = 11.sp,
        fontWeight = FontWeight.Medium,
        color = if (copied) StateColors.done else cs.onSurfaceVariant,
        modifier = modifier.clip(RoundedCornerShape(6.dp)).clickable {
            val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.setPrimaryClip(ClipData.newPlainText("agent-pocket", text))
            copied = true
        }.padding(horizontal = 6.dp, vertical = 4.dp),
    )
}

private val CODE_TOKEN = Regex(
    """(?m)(//[^\n]*|#[^\n]*|"(?:\\.|[^"\\])*"|'(?:\\.|[^'\\])*'|\b\d+(?:\.\d+)?\b|\b(?:fun|val|var|if|else|when|for|while|return|class|object|import|package|try|catch|finally|throw|new|const|let|async|await|function|def|from|True|False|None|null|true|false|public|private|static|void|int|string|bool)\b)"""
)

private fun highlightCode(code: String): AnnotatedString {
    return buildAnnotatedString {
        var last = 0
        for (m in CODE_TOKEN.findAll(code)) {
            append(code.substring(last, m.range.first))
            val tok = m.value
            val c = when {
                tok.startsWith("//") || tok.startsWith("#") -> Color(0xFF7A818C)
                tok.startsWith("\"") || tok.startsWith("'") -> Color(0xFF6AAB73)
                tok[0].isDigit() -> Color(0xFFB180D7)
                else -> Color(0xFF7EA6F5)
            }
            withStyle(SpanStyle(color = c)) { append(tok) }
            last = m.range.last + 1
        }
        append(code.substring(last))
    }
}

@Composable
fun CodeBlock(code: String, lang: String = "", compact: Boolean = false, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    Surface(shape = RoundedCornerShape(10.dp), color = cs.surfaceVariant, modifier = modifier.fillMaxWidth()) {
        Column {
            Row(
                Modifier.fillMaxWidth().padding(start = 10.dp, end = 4.dp, top = 5.dp, bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    lang.ifBlank { "code" },
                    fontSize = 10.5.sp,
                    fontFamily = FontFamily.Monospace,
                    color = cs.onSurfaceVariant.copy(alpha = 0.75f),
                    modifier = Modifier.weight(1f),
                )
                CopyButton(code, label = "复制")
            }
            SelectionContainer {
                Text(
                    highlightCode(code),
                    fontFamily = FontFamily.Monospace,
                    fontSize = if (compact) 11.5.sp else 12.sp,
                    lineHeight = 18.sp,
                    color = cs.onSurface,
                    modifier = Modifier.horizontalScroll(rememberScrollState()).padding(start = 10.dp, end = 10.dp, top = 2.dp, bottom = 10.dp),
                )
            }
        }
    }
}

@Composable
private fun MarkdownTable(rows: List<List<String>>, compact: Boolean) {
    val cs = MaterialTheme.colorScheme
    val cols = rows.maxOfOrNull { it.size } ?: 0
    if (cols == 0) return
    val cellWidth = if (compact) 128.dp else 144.dp
    Surface(shape = RoundedCornerShape(10.dp), color = cs.surfaceVariant, modifier = Modifier.fillMaxWidth()) {
        Box(Modifier.horizontalScroll(rememberScrollState())) {
            Column {
                rows.forEachIndexed { ri, row ->
                    Row(Modifier.background(if (ri == 0) cs.surface else Color.Transparent)) {
                        for (ci in 0 until cols) {
                            Text(
                                inlineString(row.getOrElse(ci) { "" }, cs.onSurface, cs.surfaceVariant, cs.primary),
                                fontSize = if (compact) 12.sp else 13.sp,
                                lineHeight = 18.sp,
                                fontWeight = if (ri == 0) FontWeight.Bold else FontWeight.Normal,
                                color = cs.onSurface,
                                modifier = Modifier.width(cellWidth).padding(horizontal = 9.dp, vertical = 7.dp),
                            )
                        }
                    }
                    if (ri < rows.lastIndex) {
                        Box(Modifier.fillMaxWidth().height(1.dp).background(cs.outlineVariant.copy(alpha = 0.6f)))
                    }
                }
            }
        }
    }
}

private val IMAGE_CLIENT = OkHttpClient.Builder()
    .connectTimeout(8, TimeUnit.SECONDS)
    .readTimeout(15, TimeUnit.SECONDS)
    .build()

@Composable
fun MarkdownImage(url: String, alt: String, compact: Boolean) {
    val cs = MaterialTheme.colorScheme
    var bmp by remember(url) { mutableStateOf<android.graphics.Bitmap?>(null) }
    var failed by remember(url) { mutableStateOf(false) }
    LaunchedEffect(url) {
        try {
            bmp = withContext(Dispatchers.IO) {
                if (url.startsWith("data:image/") && url.contains(";base64,")) {
                    val raw = url.substringAfter(";base64,")
                    val bytes = Base64.decode(raw, Base64.DEFAULT)
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                } else {
                    val req = Request.Builder().url(url).build()
                    IMAGE_CLIENT.newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful) null
                        else resp.body?.bytes()?.let { bytes -> BitmapFactory.decodeByteArray(bytes, 0, bytes.size) }
                    }
                }
            }
            if (bmp == null) failed = true
        } catch (_: Exception) {
            failed = true
        }
    }
    Surface(shape = RoundedCornerShape(10.dp), color = cs.surfaceVariant, modifier = Modifier.fillMaxWidth()) {
        val bitmap = bmp
        when {
            bitmap != null -> Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = alt.ifBlank { "图片" },
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxWidth().heightIn(max = if (compact) 240.dp else 360.dp),
            )
            failed -> Text(
                if (alt.isBlank()) "［图片加载失败］" else "［图片：$alt］",
                fontSize = 12.sp,
                color = cs.onSurfaceVariant,
                modifier = Modifier.padding(10.dp),
            )
            else -> Box(Modifier.fillMaxWidth().height(110.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = cs.onSurfaceVariant)
            }
        }
    }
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
                is MdBlock.Heading -> SelectionContainer {
                    Text(
                        inlineString(block.text, cs.onSurface, cs.surfaceVariant, cs.primary),
                        fontSize = when (block.level) { 1 -> 21.sp; 2 -> 19.sp; 3 -> 17.sp; else -> 16.sp },
                        fontWeight = FontWeight.Bold,
                        lineHeight = 26.sp,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
                is MdBlock.Paragraph -> SelectionContainer {
                    Text(
                        inlineString(block.text, cs.onSurface, cs.surfaceVariant, cs.primary),
                        fontSize = bodySize,
                        lineHeight = lineHeight,
                        color = cs.onSurface,
                    )
                }
                is MdBlock.Code -> CodeBlock(block.code, block.lang, compact = compact)
                is MdBlock.ListItem -> SelectionContainer {
                    Row(Modifier.padding(start = (block.indent * 14).dp)) {
                        Text(block.marker, fontSize = bodySize, lineHeight = lineHeight, color = cs.onSurfaceVariant, modifier = Modifier.width(22.dp))
                        Text(
                            inlineString(block.text, cs.onSurface, cs.surfaceVariant, cs.primary),
                            fontSize = bodySize,
                            lineHeight = lineHeight,
                            color = cs.onSurface,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                is MdBlock.Quote -> SelectionContainer {
                    Row {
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
                }
                is MdBlock.Table -> SelectionContainer { MarkdownTable(block.rows, compact) }
                is MdBlock.Image -> MarkdownImage(block.url, block.alt, compact)
                is MdBlock.Directive -> {
                    val title = Regex("title=\"([^\"]*)\"").find(block.attrs)?.groupValues?.get(1)?.trim().orEmpty()
                    val label = when (block.name) {
                        "browser-complete" -> "浏览器"
                        else -> block.name
                    }
                    SelectionContainer {
                        Surface(shape = RoundedCornerShape(999.dp), color = cs.surfaceVariant, modifier = Modifier) {
                            Row(
                                Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(Modifier.size(6.dp).clip(CircleShape).background(StateColors.done))
                                Spacer(Modifier.width(6.dp))
                                Text(label, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = cs.onSurfaceVariant)
                                if (title.isNotBlank()) {
                                    Text(" · $title", fontSize = 11.5.sp, color = cs.onSurface, maxLines = 2)
                                }
                            }
                        }
                    }
                }
                MdBlock.Rule -> Surface(Modifier.fillMaxWidth().padding(vertical = 4.dp), color = cs.outlineVariant) { Spacer(Modifier.fillMaxWidth().padding(top = 1.dp)) }
            }
        }
    }
}
