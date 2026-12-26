package com.ninedroid.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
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
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ninedroid.app.ui.theme.CodeStyle
import com.ninedroid.app.ui.theme.NineColors
import com.ninedroid.app.ui.theme.NineIcons
import com.ninedroid.app.ui.theme.Radius
import com.ninedroid.app.ui.theme.SyntaxColors
import kotlinx.coroutines.delay

// =====================================================================
// Model & parser blok Markdown
// =====================================================================

sealed interface MdBlock {
    data class Heading(val level: Int, val text: String) : MdBlock
    data class Paragraph(val text: String) : MdBlock
    data class Code(val lang: String, val code: String) : MdBlock
    data class ListBlock(val ordered: Boolean, val items: List<MdListItem>) : MdBlock
    data class Quote(val text: String) : MdBlock
    data class Table(val header: List<String>, val rows: List<List<String>>) : MdBlock
    data object Rule : MdBlock
}

data class MdListItem(val indent: Int, val marker: String, val text: String, val checked: Boolean?)

object MarkdownParser {
    private val headingRe = Regex("^(#{1,6})\\s+(.*?)\\s*#*\\s*$")
    private val ruleRe = Regex("^(\\*\\s*){3,}$|^(-\\s*){3,}$|^(_\\s*){3,}$")
    private val listRe = Regex("^(\\s*)([-*+]|\\d{1,3}[.)])\\s+(.*)$")
    private val tableSepRe = Regex("^\\|?\\s*:?-{2,}:?\\s*(\\|\\s*:?-{2,}:?\\s*)*\\|?\\s*$")

    /**
     * Cache hasil parse (LRU): membuka ulang chat panjang atau menggulir kembali ke pesan lama tidak perlu
     * mengurai Markdown dari awal. Teks pendek tidak di-cache (murah diurai, dan tiap token stream berbeda).
     */
    private val cache = android.util.LruCache<String, List<MdBlock>>(160)

    fun parse(source: String): List<MdBlock> {
        if (source.length < 160) return parseRaw(source)
        cache.get(source)?.let { return it }
        return parseRaw(source).also { cache.put(source, it) }
    }

    private fun parseRaw(source: String): List<MdBlock> {
        val lines = source.replace("\r\n", "\n").split("\n")
        val blocks = mutableListOf<MdBlock>()
        val para = mutableListOf<String>()
        fun flushPara() {
            if (para.isNotEmpty()) {
                blocks += MdBlock.Paragraph(para.joinToString("\n").trim())
                para.clear()
            }
        }

        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            val trimmed = line.trim()

            // Code fence
            if (trimmed.startsWith("```") || trimmed.startsWith("~~~")) {
                flushPara()
                val fence = trimmed.take(3)
                val lang = trimmed.drop(3).trim().substringBefore(' ')
                val code = StringBuilder()
                i++
                while (i < lines.size && !lines[i].trim().startsWith(fence)) {
                    if (code.isNotEmpty()) code.append('\n')
                    code.append(lines[i])
                    i++
                }
                blocks += MdBlock.Code(lang, code.toString())
                i++ // lewati fence penutup (jika ada)
                continue
            }

            if (trimmed.isEmpty()) {
                flushPara(); i++; continue
            }

            val hm = headingRe.find(trimmed)
            if (hm != null) {
                flushPara()
                blocks += MdBlock.Heading(hm.groupValues[1].length, hm.groupValues[2])
                i++
                continue
            }

            if (ruleRe.matches(trimmed)) {
                flushPara(); blocks += MdBlock.Rule; i++; continue
            }

            // Table
            if (trimmed.contains('|') && i + 1 < lines.size && tableSepRe.matches(lines[i + 1].trim())) {
                flushPara()
                val header = splitRow(trimmed)
                i += 2
                val rows = mutableListOf<List<String>>()
                while (i < lines.size && lines[i].trim().contains('|') && lines[i].isNotBlank()) {
                    rows += splitRow(lines[i].trim())
                    i++
                }
                blocks += MdBlock.Table(header, rows)
                continue
            }

            // Blockquote
            if (trimmed.startsWith(">")) {
                flushPara()
                val sb = StringBuilder()
                while (i < lines.size && lines[i].trim().startsWith(">")) {
                    if (sb.isNotEmpty()) sb.append('\n')
                    sb.append(lines[i].trim().removePrefix(">").removePrefix(" "))
                    i++
                }
                blocks += MdBlock.Quote(sb.toString())
                continue
            }

            // List
            val lm = listRe.find(line)
            if (lm != null) {
                flushPara()
                val items = mutableListOf<MdListItem>()
                val ordered = lm.groupValues[2].first().isDigit()
                while (i < lines.size) {
                    val cur = lines[i]
                    val m = listRe.find(cur)
                    if (m != null) {
                        val indent = m.groupValues[1].replace("\t", "    ").length / 2
                        var text = m.groupValues[3]
                        var checked: Boolean? = null
                        when {
                            text.startsWith("[ ] ") -> { checked = false; text = text.drop(4) }
                            text.startsWith("[x] ", true) -> { checked = true; text = text.drop(4) }
                        }
                        items += MdListItem(indent, m.groupValues[2], text, checked)
                        i++
                    } else if (cur.isNotBlank() && cur.startsWith("  ") && items.isNotEmpty()) {
                        // Baris lanjutan item sebelumnya
                        val last = items.removeAt(items.lastIndex)
                        items += last.copy(text = last.text + " " + cur.trim())
                        i++
                    } else break
                }
                blocks += MdBlock.ListBlock(ordered, items)
                continue
            }

            para += line
            i++
        }
        flushPara()
        return blocks
    }

    private fun splitRow(row: String): List<String> {
        var r = row.trim()
        if (r.startsWith("|")) r = r.drop(1)
        if (r.endsWith("|") && !r.endsWith("\\|")) r = r.dropLast(1)
        val cells = mutableListOf<String>()
        val cur = StringBuilder()
        var k = 0
        while (k < r.length) {
            val c = r[k]
            if (c == '\\' && k + 1 < r.length && r[k + 1] == '|') {
                cur.append('|'); k += 2; continue
            }
            if (c == '|') {
                cells += cur.toString().trim(); cur.clear()
            } else cur.append(c)
            k++
        }
        cells += cur.toString().trim()
        return cells
    }
}

// =====================================================================
// Inline Markdown -> AnnotatedString
// =====================================================================

data class InlineStyles(
    val codeBg: Color,
    val codeFg: Color,
    val link: Color,
    /** Kata yang sedang dicari di chat (disorot); kosong = tidak ada. */
    val find: String = ""
)

/** Kata yang sedang dicari di chat ini. */
val LocalFindQuery = androidx.compose.runtime.compositionLocalOf { "" }

private val FindMark = androidx.compose.ui.text.SpanStyle(background = Color(0xFFFFD54A), color = Color(0xFF111111))

/** Sorot semua kemunculan [query] (tanpa membedakan huruf besar/kecil). */
fun AnnotatedString.markFound(query: String): AnnotatedString {
    val q = query.trim()
    if (q.length < 2 || !text.contains(q, ignoreCase = true)) return this
    val src = this
    return buildAnnotatedString {
        append(src)
        var i = src.text.indexOf(q, ignoreCase = true)
        while (i >= 0) {
            addStyle(FindMark, i, i + q.length)
            i = src.text.indexOf(q, i + q.length, ignoreCase = true)
        }
    }
}

object InlineMarkdown {

    private val cache = android.util.LruCache<Pair<String, InlineStyles>, AnnotatedString>(600)

    fun render(text: String, styles: InlineStyles): AnnotatedString {
        if (styles.find.isNotEmpty()) return render(text, styles.copy(find = "")).markFound(styles.find)
        if (text.length < 24) return buildAnnotatedString { appendInline(text, styles) }
        val key = text to styles
        cache.get(key)?.let { return it }
        return buildAnnotatedString { appendInline(text, styles) }.also { cache.put(key, it) }
    }

    private fun AnnotatedString.Builder.appendInline(text: String, st: InlineStyles) {
        var i = 0
        val n = text.length
        while (i < n) {
            val c = text[i]
            when {
                c == '\\' && i + 1 < n && text[i + 1] in "\\`*_{}[]()#+-.!|~>" -> {
                    append(text[i + 1]); i += 2
                }
                c == '`' -> {
                    val end = text.indexOf('`', i + 1)
                    if (end > i) {
                        withStyle(
                            SpanStyle(
                                fontFamily = FontFamily.Monospace,
                                background = st.codeBg,
                                color = st.codeFg,
                                fontSize = 13.5.sp
                            )
                        ) { append(" " + text.substring(i + 1, end) + " ") }
                        i = end + 1
                    } else { append(c); i++ }
                }
                (text.startsWith("**", i) || text.startsWith("__", i)) -> {
                    val marker = text.substring(i, i + 2)
                    val end = text.indexOf(marker, i + 2)
                    if (end > i + 2) {
                        withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
                            appendInline(text.substring(i + 2, end), st)
                        }
                        i = end + 2
                    } else { append(marker); i += 2 }
                }
                text.startsWith("~~", i) -> {
                    val end = text.indexOf("~~", i + 2)
                    if (end > i + 2) {
                        withStyle(SpanStyle(textDecoration = TextDecoration.LineThrough)) {
                            appendInline(text.substring(i + 2, end), st)
                        }
                        i = end + 2
                    } else { append("~~"); i += 2 }
                }
                (c == '*' || c == '_') && i + 1 < n && !text[i + 1].isWhitespace() &&
                    (c == '*' || i == 0 || !text[i - 1].isLetterOrDigit()) -> {
                    val end = findClosingEmphasis(text, i + 1, c)
                    if (end > i + 1) {
                        withStyle(SpanStyle(fontStyle = FontStyle.Italic)) {
                            appendInline(text.substring(i + 1, end), st)
                        }
                        i = end + 1
                    } else { append(c); i++ }
                }
                c == '[' -> {
                    val close = text.indexOf("](", i + 1)
                    val endParen = if (close > 0) text.indexOf(')', close + 2) else -1
                    if (close > i && endParen > close) {
                        val label = text.substring(i + 1, close)
                        val url = text.substring(close + 2, endParen).trim().substringBefore(' ')
                        appendLink(label, url, st)
                        i = endParen + 1
                    } else { append(c); i++ }
                }
                (text.startsWith("http://", i) || text.startsWith("https://", i)) &&
                    (i == 0 || !text[i - 1].isLetterOrDigit()) -> {
                    var end = i
                    while (end < n && !text[end].isWhitespace() && text[end] != ')' && text[end] != '>') end++
                    var url = text.substring(i, end)
                    while (url.isNotEmpty() && url.last() in ".,;:!?") { url = url.dropLast(1); end-- }
                    appendLink(url, url, st)
                    i = end
                }
                else -> { append(c); i++ }
            }
        }
    }

    private fun findClosingEmphasis(text: String, from: Int, marker: Char): Int {
        var k = from
        while (k < text.length) {
            if (text[k] == marker && !text[k - 1].isWhitespace() &&
                (k + 1 >= text.length || text[k + 1] != marker) &&
                (marker == '*' || k + 1 >= text.length || !text[k + 1].isLetterOrDigit())
            ) return k
            if (text[k] == '\n') return -1
            k++
        }
        return -1
    }

    private fun AnnotatedString.Builder.appendLink(label: String, url: String, st: InlineStyles) {
        if (!(url.startsWith("http://") || url.startsWith("https://") || url.startsWith("mailto:"))) {
            append(label); return
        }
        val citation = label.trim().matches(Regex("\\d{1,2}"))
        withLink(
            LinkAnnotation.Url(
                url = url,
                styles = TextLinkStyles(
                    style = if (citation) SpanStyle(color = st.link, fontSize = 11.sp, fontWeight = FontWeight.SemiBold,
                        baselineShift = androidx.compose.ui.text.style.BaselineShift.Superscript)
                    else SpanStyle(color = st.link, textDecoration = TextDecoration.Underline)
                )
            )
        ) { append(if (citation) "[${label.trim()}]" else label) }
    }
}

// =====================================================================
// Syntax highlighter sederhana (multi-bahasa)
// =====================================================================

object SyntaxHighlighter {
    private val keywordColor get() = SyntaxColors.Keyword
    private val stringColor get() = SyntaxColors.String
    private val commentColor get() = SyntaxColors.Comment
    private val numberColor get() = SyntaxColors.Number
    private val functionColor get() = SyntaxColors.Function
    private val typeColor get() = SyntaxColors.Type

    private val keywords = setOf(
        // umum
        "if", "else", "for", "while", "do", "return", "break", "continue", "switch", "case", "default",
        "try", "catch", "finally", "throw", "throws", "new", "delete", "in", "is", "as", "of",
        "true", "false", "null", "nil", "none", "None", "True", "False", "undefined", "this", "self", "super",
        // deklarasi
        "class", "interface", "object", "enum", "struct", "trait", "impl", "fn", "fun", "func", "function", "def",
        "val", "var", "let", "const", "static", "final", "public", "private", "protected", "internal", "open",
        "abstract", "override", "data", "sealed", "suspend", "inline", "companion", "lateinit", "async", "await",
        "import", "package", "from", "export", "module", "use", "mod", "pub", "mut", "where", "when", "match",
        "yield", "lambda", "pass", "with", "and", "or", "not", "elif", "except", "raise", "global", "type",
        "typeof", "instanceof", "void", "int", "long", "float", "double", "boolean", "bool", "char", "string",
        "extends", "implements", "go", "defer", "chan", "select", "echo", "fi", "then", "done", "esac",
        "SELECT", "FROM", "WHERE", "INSERT", "UPDATE", "DELETE", "JOIN", "LEFT", "RIGHT", "ON", "GROUP", "BY",
        "ORDER", "LIMIT", "AND", "OR", "NOT", "NULL", "CREATE", "TABLE", "INTO", "VALUES", "AS"
    )

    private val hashCommentLangs = setOf(
        "python", "py", "bash", "sh", "shell", "zsh", "yaml", "yml", "ruby", "rb", "toml", "r",
        "perl", "dockerfile", "makefile", "properties", "ini", "conf", "powershell", "ps1"
    )

    fun highlight(code: String, lang: String): AnnotatedString = buildAnnotatedString {
        val l = lang.lowercase()
        val hashComments = l in hashCommentLangs
        val slashComments = !hashComments || l == "php"
        val sqlComments = l == "sql" || l == "lua"
        val n = code.length
        var i = 0
        while (i < n) {
            val c = code[i]
            when {
                slashComments && code.startsWith("//", i) -> {
                    val end = code.indexOf('\n', i).let { if (it == -1) n else it }
                    withStyle(SpanStyle(color = commentColor, fontStyle = FontStyle.Italic)) { append(code.substring(i, end)) }
                    i = end
                }
                slashComments && code.startsWith("/*", i) -> {
                    val endIdx = code.indexOf("*/", i + 2)
                    val end = if (endIdx == -1) n else endIdx + 2
                    withStyle(SpanStyle(color = commentColor, fontStyle = FontStyle.Italic)) { append(code.substring(i, end)) }
                    i = end
                }
                code.startsWith("<!--", i) -> {
                    val endIdx = code.indexOf("-->", i + 4)
                    val end = if (endIdx == -1) n else endIdx + 3
                    withStyle(SpanStyle(color = commentColor, fontStyle = FontStyle.Italic)) { append(code.substring(i, end)) }
                    i = end
                }
                (hashComments && c == '#') || (sqlComments && code.startsWith("--", i)) -> {
                    val end = code.indexOf('\n', i).let { if (it == -1) n else it }
                    withStyle(SpanStyle(color = commentColor, fontStyle = FontStyle.Italic)) { append(code.substring(i, end)) }
                    i = end
                }
                c == '"' || c == '\'' || c == '`' -> {
                    var j = i + 1
                    while (j < n && code[j] != c) {
                        if (code[j] == '\\') j++
                        if (c != '`' && j < n && code[j] == '\n') break
                        j++
                    }
                    val end = (j + 1).coerceAtMost(n)
                    withStyle(SpanStyle(color = stringColor)) { append(code.substring(i, end)) }
                    i = end
                }
                c == '@' && i + 1 < n && code[i + 1].isLetter() -> {
                    var j = i + 1
                    while (j < n && (code[j].isLetterOrDigit() || code[j] == '_' || code[j] == '.')) j++
                    withStyle(SpanStyle(color = typeColor)) { append(code.substring(i, j)) }
                    i = j
                }
                c.isDigit() && (i == 0 || !(code[i - 1].isLetterOrDigit() || code[i - 1] == '_')) -> {
                    var j = i
                    while (j < n && (code[j].isLetterOrDigit() || code[j] == '.' || code[j] == '_')) j++
                    withStyle(SpanStyle(color = numberColor)) { append(code.substring(i, j)) }
                    i = j
                }
                c.isLetter() || c == '_' || c == '$' -> {
                    var j = i
                    while (j < n && (code[j].isLetterOrDigit() || code[j] == '_' || code[j] == '$')) j++
                    val word = code.substring(i, j)
                    var k = j
                    while (k < n && code[k] == ' ') k++
                    val style = when {
                        word in keywords -> SpanStyle(color = keywordColor, fontWeight = FontWeight.Medium)
                        k < n && code[k] == '(' -> SpanStyle(color = functionColor)
                        word.first().isUpperCase() && word.length > 1 -> SpanStyle(color = typeColor)
                        else -> null
                    }
                    if (style != null) withStyle(style) { append(word) } else append(word)
                    i = j
                }
                else -> { append(c); i++ }
            }
        }
    }
}


// =====================================================================
// Composable — Markdown bergaya Architectural Monochrome
// =====================================================================

@Composable
fun MarkdownText(
    markdown: String,
    modifier: Modifier = Modifier,
    color: Color = NineColors.PrimaryText
) {
    // Teks sangat panjang (log, dump file) dirender sebagian saja: satu Text yang terlalu tinggi bisa membuat
    // Compose crash ("Can't represent a size … in Constraints") dan regex pewarnaan bisa kehabisan stack.
    val (shownMd, hiddenChars) = remember(markdown) { LongText.head(markdown, LongText.MAX_CHARS) }
    var showAll by remember { mutableStateOf(false) }
    if (showAll) LongTextDialog(markdown, onDismiss = { showAll = false })
    val blocks = remember(shownMd) { MarkdownParser.parse(com.ninedroid.app.system.VoiceTags.strip(shownMd)) }
    val inlineStyles = InlineStyles(
        codeBg = NineColors.Elevated,
        codeFg = NineColors.SecondaryText,
        link = NineColors.PrimaryText,
        find = LocalFindQuery.current
    )
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        blocks.forEach { block ->
            when (block) {
                is MdBlock.Heading -> {
                    val style = when (block.level) {
                        1 -> MaterialTheme.typography.headlineSmall
                        2 -> MaterialTheme.typography.titleLarge
                        3 -> MaterialTheme.typography.titleMedium
                        else -> MaterialTheme.typography.titleSmall
                    }
                    Text(
                        InlineMarkdown.render(block.text, inlineStyles),
                        style = style,
                        color = color,
                        modifier = Modifier.padding(top = if (block.level <= 2) 6.dp else 2.dp)
                    )
                }
                is MdBlock.Paragraph -> Text(
                    InlineMarkdown.render(block.text, inlineStyles),
                    style = MaterialTheme.typography.bodyLarge,
                    color = color
                )
                is MdBlock.Code -> if (block.lang.equals("mermaid", true) || block.lang.equals("chart", true)) VisualBlock(block.lang, block.code)
                    else CodeBlock(block.lang, block.code)
                is MdBlock.ListBlock -> MdList(block, inlineStyles, color)
                is MdBlock.Quote -> MdQuote(block.text, inlineStyles)
                is MdBlock.Table -> MdTable(block, inlineStyles, color)
                MdBlock.Rule -> Divider(Modifier.padding(vertical = 6.dp))
            }
        }
        if (hiddenChars > 0) LongTextMore("Teks panjang · ${"%,d".format(hiddenChars).replace(',', '.')} karakter lagi disembunyikan") { showAll = true }
    }
}

@Composable
private fun MdList(block: MdBlock.ListBlock, styles: InlineStyles, color: Color) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        var counter = 0
        block.items.forEach { item ->
            if (item.indent == 0) counter++
            Row(modifier = Modifier.padding(start = (item.indent * 18).dp)) {
                val marker = when {
                    item.checked == true -> "[x]"
                    item.checked == false -> "[ ]"
                    item.marker.first().isDigit() ->
                        (item.marker.dropLast(1).toIntOrNull() ?: counter).toString().padStart(2, '0')
                    item.indent > 0 -> "◦"
                    else -> "•"
                }
                Text(
                    marker,
                    style = if (block.ordered) MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum")
                    else MaterialTheme.typography.bodyLarge,
                    color = NineColors.TertiaryText,
                    modifier = Modifier
                        .width(if (block.ordered || item.checked != null) 30.dp else 18.dp)
                        .padding(top = if (block.ordered) 3.dp else 0.dp)
                )
                Text(
                    InlineMarkdown.render(item.text, styles),
                    style = MaterialTheme.typography.bodyLarge,
                    color = color
                )
            }
        }
    }
}

@Composable
private fun MdQuote(text: String, styles: InlineStyles) {
    Row(modifier = Modifier.height(IntrinsicSize.Min)) {
        Box(
            modifier = Modifier
                .width(2.dp)
                .fillMaxHeight()
                .background(NineColors.FaintText, Radius.Pill)
        )
        Spacer(Modifier.width(14.dp))
        Text(
            InlineMarkdown.render(text, styles),
            style = MaterialTheme.typography.bodyLarge,
            color = NineColors.TertiaryText
        )
    }
}

@Composable
private fun MdTable(table: MdBlock.Table, styles: InlineStyles, color: Color) {
    val cols = maxOf(table.header.size, table.rows.maxOfOrNull { it.size } ?: 0)
    if (cols == 0) return
    val all = listOf(table.header) + table.rows
    val widths = (0 until cols).map { c ->
        val maxLen = all.maxOf { (it.getOrNull(c) ?: "").length }
        (maxLen * 7.6f + 28f).coerceIn(76f, 260f).dp
    }
    val totalWidth = widths.fold(0.dp) { a, b -> a + b }
    Box(
        modifier = Modifier
            .background(NineColors.Surface, Radius.Field)
            .horizontalScroll(rememberScrollState())
            .padding(vertical = 4.dp)
    ) {
        Column {
            Row(modifier = Modifier.height(IntrinsicSize.Min)) {
                for (c in 0 until cols) {
                    Text(
                        InlineMarkdown.render(table.header.getOrNull(c) ?: "", styles),
                        modifier = Modifier
                            .width(widths[c])
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        style = MaterialTheme.typography.labelMedium,
                        color = NineColors.TertiaryText
                    )
                }
            }
            table.rows.forEach { row ->
                Divider(Modifier.width(totalWidth))
                Row(modifier = Modifier.height(IntrinsicSize.Min)) {
                    for (c in 0 until cols) {
                        Text(
                            InlineMarkdown.render(row.getOrNull(c) ?: "", styles),
                            modifier = Modifier
                                .width(widths[c])
                                .padding(horizontal = 12.dp, vertical = 9.dp),
                            style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                            color = NineColors.SecondaryText
                        )
                    }
                }
            }
        }
    }
}

/** Code block berbingkai tajam dengan header bahasa & tombol Copy persegi. */
@Composable
fun CodeBlock(lang: String, code: String, modifier: Modifier = Modifier) {
    val clipboard = LocalClipboardManager.current
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(1500)
            copied = false
        }
    }
    // Kode sangat panjang: tampilkan awalnya saja (tombol salin tetap menyalin semuanya).
    val (shownCode, hiddenLines) = remember(code) { LongText.headLines(code, LongText.MAX_CODE_LINES) }
    var showAll by remember { mutableStateOf(false) }
    if (showAll) LongTextDialog(code, onDismiss = { showAll = false })
    val highlighted = remember(shownCode, lang) {
        if (shownCode.length > 30_000) AnnotatedString(shownCode)
        else runCatching { SyntaxHighlighter.highlight(shownCode, lang) }.getOrElse { AnnotatedString(shownCode) }
    }
    val react = remember(code, lang) { ArtifactHtml.isReact(lang, code) }
    val previewable = remember(code, lang) { react || isPreviewableHtml(lang, code) }
    var preview by remember { mutableStateOf(false) }
    if (preview) HtmlPreviewDialog(html = if (react) ArtifactHtml.react(code) else code, onDismiss = { preview = false })
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(NineColors.CodeGround, Radius.Field)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 4.dp, top = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                lang.ifBlank { "text" },
                style = MaterialTheme.typography.labelSmall,
                color = NineColors.FaintText,
                modifier = Modifier.weight(1f)
            )
            if (previewable) {
                GhostButton(text = "Pratinjau", onClick = { preview = true }, icon = NineIcons.Eye)
            }
            IconCircleButton(
                icon = if (copied) NineIcons.Check else NineIcons.Copy,
                contentDescription = "Salin kode",
                onClick = {
                    clipboard.setText(AnnotatedString(code))
                    copied = true
                },
                size = 36.dp,
                iconSize = 15.dp,
                tint = if (copied) NineColors.PrimaryText else NineColors.TertiaryText
            )
        }
        // Perintah satu baris (mis. curl … | sudo bash) dilipat agar terbaca utuh di layar sempit; kode multi-baris tetap digeser.
        val wrap = '\n' !in shownCode.trimEnd() && shownCode.length <= 400
        Box(
            modifier = (if (wrap) Modifier else Modifier.horizontalScroll(rememberScrollState()))
                .padding(start = 16.dp, end = 16.dp, bottom = 16.dp, top = 2.dp)
        ) {
            val find = LocalFindQuery.current
            Text(remember(highlighted, find) { highlighted.markFound(find) }, style = CodeStyle, softWrap = wrap)
        }
        if (hiddenLines > 0) Box(Modifier.padding(start = 8.dp, bottom = 8.dp)) {
            LongTextMore("${"%,d".format(hiddenLines).replace(',', '.')} baris lagi · lihat semua") { showAll = true }
        }
    }
}

/** Batas aman render teks panjang di chat. */
object LongText {
    const val MAX_CHARS = 24_000
    const val MAX_CODE_LINES = 400

    /** Potong di akhir baris sebelum [max]; kembalikan (teks tampil, jumlah karakter disembunyikan). */
    fun head(text: String, max: Int): Pair<String, Int> {
        if (text.length <= max) return text to 0
        var cut = text.lastIndexOf('\n', max).takeIf { it > max / 2 } ?: max
        // Jangan memotong di tengah blok kode yang terbuka: tutup sementara.
        var head = text.substring(0, cut)
        if (Regex("```").findAll(head).count() % 2 == 1) head += "\n```"
        return head to (text.length - cut)
    }

    fun headLines(text: String, maxLines: Int): Pair<String, Int> {
        var idx = -1
        var n = 0
        while (n < maxLines) {
            idx = text.indexOf('\n', idx + 1)
            if (idx < 0) return text to 0
            n++
        }
        val head = text.substring(0, idx)
        return head to text.count { it == '\n' } - n
    }
}

@Composable
fun LongTextMore(label: String, onClick: () -> Unit) {
    GhostButton(text = label, onClick = onClick, icon = NineIcons.ChevronDown, color = NineColors.TertiaryText)
}

/** Teks penuh dalam potongan-potongan (LazyColumn) — aman untuk ratusan ribu karakter. */
@Composable
fun LongTextDialog(text: String, onDismiss: () -> Unit) {
    val clipboard = LocalClipboardManager.current
    val chunks = remember(text) { text.lines().chunked(60).map { it.joinToString("\n") } }
    com.ninedroid.app.ui.components.FullScreenDialog(onDismiss) {
        Column(Modifier.fillMaxSize().background(NineColors.PageGround).systemBarsPadding().padding(top = 12.dp)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("${text.length} karakter · ${text.count { it == '\n' } + 1} baris",
                    style = MaterialTheme.typography.labelMedium, color = NineColors.TertiaryText, modifier = Modifier.weight(1f))
                IconCircleButton(icon = NineIcons.Copy, contentDescription = "Salin semua", onClick = { clipboard.setText(AnnotatedString(text)) }, size = 36.dp, iconSize = 15.dp)
                IconCircleButton(icon = NineIcons.Close, contentDescription = "Tutup", onClick = onDismiss, size = 36.dp, iconSize = 15.dp)
            }
            androidx.compose.foundation.lazy.LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp, vertical = 8.dp)
            ) {
                items(chunks.size) { i ->
                    androidx.compose.foundation.text.selection.SelectionContainer {
                        Text(chunks[i], style = CodeStyle, color = NineColors.SecondaryText)
                    }
                }
            }
        }
    }
}
