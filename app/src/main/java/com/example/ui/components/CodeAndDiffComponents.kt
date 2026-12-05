package com.example.ui.components

import android.util.LruCache
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DriveFileMove
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Slideshow
import androidx.compose.material.icons.filled.StopCircle
import androidx.compose.material.icons.filled.TableChart
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import org.json.JSONObject
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.local.ArtifactEntity
import com.example.data.local.ToolCallEntity
import com.example.data.remote.WsConnectionState
import com.example.ui.theme.AmberBright
import com.example.ui.theme.AmberContainer
import com.example.ui.theme.AmberSecondary
import com.example.ui.theme.ChatGptOnPrimary
import com.example.ui.theme.ChatGptPrimary
import com.example.ui.theme.ChatGptSecondarySurface
import com.example.ui.theme.CodeCanvas
import com.example.ui.theme.CrimsonContainer
import com.example.ui.theme.CrimsonError
import com.example.ui.theme.CyanContainer
import com.example.ui.theme.CyanTertiary
import com.example.ui.theme.DiffAddBackground
import com.example.ui.theme.DiffAddText
import com.example.ui.theme.DiffHunkBackground
import com.example.ui.theme.DiffHunkText
import com.example.ui.theme.DiffRemoveBackground
import com.example.ui.theme.DiffRemoveText
import com.example.ui.theme.DocxBlue
import com.example.ui.theme.DocxContainer
import com.example.ui.theme.EmeraldBright
import com.example.ui.theme.EmeraldContainer
import com.example.ui.theme.EmeraldPrimary
import com.example.ui.theme.EnvoBranding
import com.example.ui.theme.InkMuted
import com.example.ui.theme.InkPrimary
import com.example.ui.theme.InkSecondary
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.ObsidianBorder
import com.example.ui.theme.ObsidianCanvas
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.ObsidianSurfaceElevated
import com.example.ui.theme.PdfContainer
import com.example.ui.theme.PdfRed
import com.example.ui.theme.SyntaxComment
import com.example.ui.theme.SyntaxKeyword
import com.example.ui.theme.SyntaxNumber
import com.example.ui.theme.SyntaxString
import com.example.ui.theme.SyntaxType

sealed interface MarkdownBlock {
    data class Prose(val text: String) : MarkdownBlock
    data class Heading(val level: Int, val text: String) : MarkdownBlock
    data class BulletList(val items: List<String>) : MarkdownBlock
    data class OrderedList(val items: List<Pair<String, String>>) : MarkdownBlock
    data class Quote(val text: String) : MarkdownBlock
    data object Divider : MarkdownBlock
    data class Table(val headers: List<String>, val rows: List<List<String>>) : MarkdownBlock
    data class Code(val language: String, val code: String) : MarkdownBlock
}

object MarkdownAndDiffParser {
    private val FENCE_REGEX = Regex("```([a-zA-Z0-9_+-]*)[^\\n]*\\n([\\s\\S]*?)(?:\\n```|```|$)")
    private val ORDERED_ITEM_REGEX = Regex("^(\\d+\\.)\\s+(.*)$")
    private val blockCache = LruCache<String, List<MarkdownBlock>>(64)
    private val inlineProseCache = LruCache<String, AnnotatedString>(256)
    private val codeHighlightCache = LruCache<String, AnnotatedString>(96)

    fun getCachedHighlight(code: String): AnnotatedString? = codeHighlightCache.get(code)

    fun parseBlocks(markdown: String, useCache: Boolean = true): List<MarkdownBlock> {
        if (markdown.isEmpty()) return emptyList()
        if (useCache) {
            blockCache.get(markdown)?.let { return it }
        }
        // Normalize Windows CRLF / CR line endings so fences and paragraphs always parse cleanly
        val normalized = markdown.replace("\r\n", "\n").replace("\r", "\n")
        val blocks = mutableListOf<MarkdownBlock>()
        var cursor = 0
        for (match in FENCE_REGEX.findAll(normalized)) {
            if (match.range.first > cursor) {
                parseProseChunk(normalized.substring(cursor, match.range.first), blocks)
            }
            val lang = match.groupValues[1].lowercase().ifBlank { "text" }
            val code = match.groupValues[2].trimEnd('\n')
            blocks.add(MarkdownBlock.Code(lang, code))
            cursor = match.range.last + 1
        }
        if (cursor < normalized.length) {
            parseProseChunk(normalized.substring(cursor), blocks)
        }
        if (useCache && markdown.length <= 40_000) {
            blockCache.put(markdown, blocks)
        }
        return blocks
    }

    private fun parseProseChunk(chunk: String, out: MutableList<MarkdownBlock>) {
        val proseBuf = StringBuilder()
        val bulletBuf = mutableListOf<String>()
        val orderedBuf = mutableListOf<Pair<String, String>>()

        fun flushProse() {
            val t = proseBuf.toString().trim('\n')
            if (t.isNotBlank()) out.add(MarkdownBlock.Prose(t))
            proseBuf.clear()
        }

        fun flushBullets() {
            if (bulletBuf.isNotEmpty()) {
                out.add(MarkdownBlock.BulletList(bulletBuf.toList()))
                bulletBuf.clear()
            }
        }

        fun flushOrdered() {
            if (orderedBuf.isNotEmpty()) {
                out.add(MarkdownBlock.OrderedList(orderedBuf.toList()))
                orderedBuf.clear()
            }
        }

        val tableBuf = mutableListOf<String>()

        fun splitTableRow(line: String): List<String> {
            val trimmed = line.trim().removePrefix("|").removeSuffix("|")
            return trimmed.split('|').map { it.trim() }
        }

        fun isTableSeparator(line: String): Boolean {
            val cells = splitTableRow(line)
            return cells.isNotEmpty() && cells.all { cell ->
                val c = cell.replace(":", "").replace("-", "").trim()
                c.isEmpty() && cell.contains('-')
            }
        }

        fun flushTable() {
            if (tableBuf.size >= 2 && isTableSeparator(tableBuf[1])) {
                val headers = splitTableRow(tableBuf[0])
                val rows = tableBuf.drop(2).map { row ->
                    val parsed = splitTableRow(row)
                    if (parsed.size < headers.size) {
                        parsed + List(headers.size - parsed.size) { "" }
                    } else {
                        parsed.take(headers.size)
                    }
                }
                out.add(MarkdownBlock.Table(headers, rows))
            } else if (tableBuf.isNotEmpty()) {
                val fallback = tableBuf.joinToString("\n").trim()
                if (fallback.isNotBlank()) out.add(MarkdownBlock.Prose(fallback))
            }
            tableBuf.clear()
        }

        fun flushAll() {
            flushProse()
            flushBullets()
            flushOrdered()
            flushTable()
        }

        for (rawLine in chunk.split('\n')) {
            val line = rawLine.trimEnd()
            val trimmed = line.trimStart()
            val orderedMatch = ORDERED_ITEM_REGEX.matchEntire(trimmed)
            val looksLikeTableRow = trimmed.contains('|') && (trimmed.startsWith("|") || trimmed.count { it == '|' } >= 2)
            when {
                trimmed.isEmpty() -> {
                    // Blank line cleanly ends the current paragraph/list so paragraph spacing is respected
                    flushAll()
                }
                looksLikeTableRow -> {
                    flushProse()
                    flushBullets()
                    flushOrdered()
                    tableBuf.add(trimmed)
                }
                trimmed == "---" || trimmed == "***" || trimmed == "___" -> {
                    flushAll()
                    out.add(MarkdownBlock.Divider)
                }
                trimmed.startsWith("#### ") -> {
                    flushAll()
                    out.add(MarkdownBlock.Heading(4, trimmed.removePrefix("#### ").trim()))
                }
                trimmed.startsWith("### ") -> {
                    flushAll()
                    out.add(MarkdownBlock.Heading(3, trimmed.removePrefix("### ").trim()))
                }
                trimmed.startsWith("## ") -> {
                    flushAll()
                    out.add(MarkdownBlock.Heading(2, trimmed.removePrefix("## ").trim()))
                }
                trimmed.startsWith("# ") -> {
                    flushAll()
                    out.add(MarkdownBlock.Heading(1, trimmed.removePrefix("# ").trim()))
                }
                trimmed.startsWith("> ") -> {
                    flushAll()
                    out.add(MarkdownBlock.Quote(trimmed.removePrefix("> ").trim()))
                }
                trimmed.startsWith("- ") || trimmed.startsWith("* ") || trimmed.startsWith("• ") -> {
                    flushProse()
                    flushOrdered()
                    flushTable()
                    bulletBuf.add(trimmed.substring(2).trim())
                }
                orderedMatch != null -> {
                    flushProse()
                    flushBullets()
                    flushTable()
                    orderedBuf.add(orderedMatch.groupValues[1] to orderedMatch.groupValues[2].trim())
                }
                else -> {
                    flushBullets()
                    flushOrdered()
                    flushTable()
                    if (proseBuf.isNotEmpty()) proseBuf.append('\n')
                    proseBuf.append(line)
                }
            }
        }
        flushAll()
    }

    private val KEYWORDS = setOf(
        "fun", "val", "var", "class", "interface", "object", "data", "sealed", "suspend", "return",
        "if", "else", "when", "for", "while", "try", "catch", "import", "package", "private", "public",
        "def", "async", "await", "from", "with", "as", "raise", "except", "yield", "lambda", "pass",
        "const", "let", "function", "export", "default", "type", "enum", "true", "false", "null", "None",
    )

    fun highlightLine(line: String): AnnotatedString = buildAnnotatedString {
        appendHighlightedLine(line)
    }

    private fun AnnotatedString.Builder.appendHighlightedLine(line: String) {
        val trimmed = line.trimStart()
        when {
            trimmed.startsWith("//") || trimmed.startsWith("#") || trimmed.startsWith("--") -> {
                withStyle(SpanStyle(color = SyntaxComment)) { append(line) }
            }
            else -> {
                var i = 0
                while (i < line.length) {
                    val ch = line[i]
                    when {
                        ch == '"' || ch == '\'' || ch == '`' -> {
                            val quote = ch
                            var end = i + 1
                            while (end < line.length && line[end] != quote) {
                                if (line[end] == '\\' && end + 1 < line.length) end++
                                end++
                            }
                            if (end < line.length) end++
                            withStyle(SpanStyle(color = SyntaxString)) {
                                append(line.substring(i, end))
                            }
                            i = end
                        }
                        ch.isDigit() -> {
                            var end = i + 1
                            while (end < line.length && (line[end].isDigit() || line[end] == '.')) end++
                            withStyle(SpanStyle(color = SyntaxNumber)) {
                                append(line.substring(i, end))
                            }
                            i = end
                        }
                        ch.isLetter() || ch == '_' -> {
                            var end = i + 1
                            while (end < line.length && (line[end].isLetterOrDigit() || line[end] == '_')) end++
                            val word = line.substring(i, end)
                            val style = when {
                                word in KEYWORDS -> SpanStyle(color = SyntaxKeyword, fontWeight = FontWeight.SemiBold)
                                word.first().isUpperCase() -> SpanStyle(color = SyntaxType)
                                else -> SpanStyle(color = InkPrimary)
                            }
                            withStyle(style) { append(word) }
                            i = end
                        }
                        else -> {
                            withStyle(SpanStyle(color = InkSecondary)) { append(ch) }
                            i++
                        }
                    }
                }
            }
        }
    }

    fun highlightCode(code: String): AnnotatedString {
        codeHighlightCache.get(code)?.let { return it }
        val result = buildAnnotatedString {
            val lines = code.lines()
            lines.forEachIndexed { idx, line ->
                appendHighlightedLine(line)
                if (idx < lines.lastIndex) append('\n')
            }
        }
        if (code.length <= 24_000) {
            codeHighlightCache.put(code, result)
        }
        return result
    }

    fun styleInlineProse(text: String): AnnotatedString {
        if (text.isEmpty()) return AnnotatedString("")
        inlineProseCache.get(text)?.let { return it }
        // Fast path: plain text with no markdown inline markers needs zero span building
        if (!text.contains('*') && !text.contains('`')) {
            val plain = AnnotatedString(text)
            if (text.length <= 4_000) inlineProseCache.put(text, plain)
            return plain
        }
        val result = buildAnnotatedString {
            var i = 0
            while (i < text.length) {
                if (text.startsWith("**", i)) {
                    val end = text.indexOf("**", i + 2)
                    if (end > i + 2 && !text.substring(i + 2, end).contains('\n')) {
                        withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = InkPrimary)) {
                            append(text.substring(i + 2, end))
                        }
                        i = end + 2
                        continue
                    }
                }
                if (text[i] == '`') {
                    val end = text.indexOf('`', i + 1)
                    if (end > i + 1 && !text.substring(i + 1, end).contains('\n')) {
                        withStyle(
                            SpanStyle(
                                fontFamily = JetBrainsMonoFontFamily,
                                fontSize = 13.sp,
                                color = EmeraldBright,
                                background = ObsidianSurfaceElevated,
                            ),
                        ) {
                            append(" ${text.substring(i + 1, end)} ")
                        }
                        i = end + 1
                        continue
                    }
                }
                if (text[i] == '*' && (i + 1 < text.length && text[i + 1] != '*' && !text[i + 1].isWhitespace())) {
                    val end = text.indexOf('*', i + 1)
                    if (end > i + 1 && !text.substring(i + 1, end).contains('\n')) {
                        withStyle(SpanStyle(fontStyle = FontStyle.Italic, color = InkPrimary)) {
                            append(text.substring(i + 1, end))
                        }
                        i = end + 1
                        continue
                    }
                }
                append(text[i])
                i++
            }
        }
        if (text.length <= 4_000) {
            inlineProseCache.put(text, result)
        }
        return result
    }
}

@Composable
fun StreamingMarkdownContent(
    markdown: String,
    isStreaming: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val blocks = remember(markdown, isStreaming) {
        MarkdownAndDiffParser.parseBlocks(markdown, useCache = !isStreaming)
    }
    val renderBody: @Composable () -> Unit = {
        Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            blocks.forEachIndexed { blockIndex, block ->
                val isTrailingLiveBlock = isStreaming && blockIndex == blocks.lastIndex
                when (block) {
                    is MarkdownBlock.Prose -> {
                        Text(
                            text = remember(block.text) { MarkdownAndDiffParser.styleInlineProse(block.text) },
                            style = MaterialTheme.typography.bodyLarge.copy(lineHeight = 23.sp),
                            color = InkPrimary,
                        )
                    }
                    is MarkdownBlock.Heading -> {
                        Text(
                            text = remember(block.text) { MarkdownAndDiffParser.styleInlineProse(block.text) },
                            style = when (block.level) {
                                1 -> MaterialTheme.typography.headlineSmall
                                2 -> MaterialTheme.typography.titleMedium
                                3 -> MaterialTheme.typography.titleSmall
                                else -> MaterialTheme.typography.labelLarge
                            },
                            color = if (block.level <= 2) EmeraldBright else InkPrimary,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                    is MarkdownBlock.BulletList -> {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            block.items.forEach { item ->
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.Top,
                                ) {
                                    Text(
                                        text = "•",
                                        color = EmeraldBright,
                                        fontWeight = FontWeight.Bold,
                                        style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 22.sp),
                                    )
                                    Text(
                                        text = remember(item) { MarkdownAndDiffParser.styleInlineProse(item) },
                                        style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 22.sp),
                                        color = InkPrimary,
                                    )
                                }
                            }
                        }
                    }
                    is MarkdownBlock.OrderedList -> {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            block.items.forEach { (num, item) ->
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.Top,
                                ) {
                                    Text(
                                        text = num,
                                        color = CyanTertiary,
                                        fontFamily = JetBrainsMonoFontFamily,
                                        fontWeight = FontWeight.SemiBold,
                                        style = MaterialTheme.typography.bodySmall.copy(lineHeight = 22.sp),
                                    )
                                    Text(
                                        text = remember(item) { MarkdownAndDiffParser.styleInlineProse(item) },
                                        style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 22.sp),
                                        color = InkPrimary,
                                    )
                                }
                            }
                        }
                    }
                    is MarkdownBlock.Quote -> {
                        // Draw accent bar via drawBehind to avoid IntrinsicSize.Min double measurement
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(ObsidianSurface, RoundedCornerShape(10.dp))
                                .drawBehind {
                                    val barW = 3.dp.toPx()
                                    val padY = 9.dp.toPx()
                                    val padX = 12.dp.toPx()
                                    drawRoundRect(
                                        color = EmeraldPrimary,
                                        topLeft = Offset(padX, padY),
                                        size = Size(barW, (size.height - padY * 2).coerceAtLeast(0f)),
                                        cornerRadius = CornerRadius(barW / 2f, barW / 2f),
                                    )
                                }
                                .padding(start = 25.dp, end = 12.dp, top = 9.dp, bottom = 9.dp),
                        ) {
                            Text(
                                text = remember(block.text) { MarkdownAndDiffParser.styleInlineProse(block.text) },
                                style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 21.sp),
                                fontStyle = FontStyle.Italic,
                                color = InkSecondary,
                            )
                        }
                    }
                    MarkdownBlock.Divider -> {
                        HorizontalDivider(color = ObsidianBorder)
                    }
                    is MarkdownBlock.Table -> {
                        MarkdownTableCard(headers = block.headers, rows = block.rows)
                    }
                    is MarkdownBlock.Code -> {
                        if (block.language == "diff") {
                            UnifiedDiffViewer(diffText = block.code)
                        } else {
                            CodeBlockCard(
                                language = block.language,
                                code = block.code,
                                lightweightStreaming = isTrailingLiveBlock,
                            )
                        }
                    }
                }
            }
        }
    }
    // Single outer SelectionContainer for completed replies; skip during active streaming to prevent selection churn
    if (isStreaming) {
        renderBody()
    } else {
        SelectionContainer {
            renderBody()
        }
    }
}

@Composable
private fun MarkdownTableCard(
    headers: List<String>,
    rows: List<List<String>>,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = ObsidianSurface,
        border = BorderStroke(1.dp, ObsidianBorder),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
        ) {
            Row(
                modifier = Modifier
                    .background(ObsidianSurfaceElevated)
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                headers.forEach { header ->
                    Text(
                        text = remember(header) { MarkdownAndDiffParser.styleInlineProse(header) },
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = InkPrimary,
                        modifier = Modifier.width(140.dp),
                    )
                }
            }
            rows.forEachIndexed { idx, row ->
                HorizontalDivider(color = ObsidianBorder.copy(alpha = 0.55f))
                Row(
                    modifier = Modifier
                        .background(if (idx % 2 == 1) ObsidianCanvas.copy(alpha = 0.35f) else Color.Transparent)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    row.forEach { cell ->
                        Text(
                            text = remember(cell) { MarkdownAndDiffParser.styleInlineProse(cell) },
                            style = MaterialTheme.typography.bodySmall.copy(lineHeight = 18.sp),
                            color = InkSecondary,
                            modifier = Modifier.width(140.dp),
                        )
                    }
                }
            }
        }
    }
}

private val THOUGHT_HEADING_REGEX = Regex("(?:^|\\n)\\s*(?:\\*\\*([^\\n*]{3,84})\\*\\*|#{1,3}\\s+([^\\n]{3,84}))")
private val REASONING_BOLD_REGEX = Regex("\\*\\*([^\\n*]+)\\*\\*")
private val reasoningCache = LruCache<String, AnnotatedString>(64)

private fun extractLatestThoughtHeadline(thinking: String): String {
    if (thinking.isBlank()) return ""
    var latest = ""
    for (m in THOUGHT_HEADING_REGEX.findAll(thinking.takeLast(1800))) {
        val candidate = (m.groupValues[1].ifBlank { m.groupValues[2] }).trim().trimEnd(':', '.')
        if (candidate.length >= 3) latest = candidate
    }
    return latest.take(64)
}

private fun formatReasoningAnnotated(raw: String): AnnotatedString {
    reasoningCache.get(raw)?.let { return it }
    val clean = raw.replace("\r\n", "\n").trim()
    val result = if (!clean.contains("**")) {
        AnnotatedString(clean)
    } else {
        buildAnnotatedString {
            var cursor = 0
            for (match in REASONING_BOLD_REGEX.findAll(clean)) {
                if (match.range.first > cursor) {
                    append(clean.substring(cursor, match.range.first))
                }
                withStyle(SpanStyle(color = InkPrimary, fontWeight = FontWeight.SemiBold)) {
                    append(match.groupValues[1])
                }
                cursor = match.range.last + 1
            }
            if (cursor < clean.length) {
                append(clean.substring(cursor))
            }
        }
    }
    if (raw.length <= 6_000) {
        reasoningCache.put(raw, result)
    }
    return result
}

@Composable
fun ThinkingAccordion(
    thinking: String,
    isStreaming: Boolean = false,
    isPlanMode: Boolean = false,
    startedAtMs: Long? = null,
    durationSec: Int = 0,
    modifier: Modifier = Modifier,
) {
    var userToggled by remember { mutableStateOf(false) }
    var expanded by remember { mutableStateOf(isStreaming) }

    LaunchedEffect(isStreaming) {
        if (!userToggled) {
            expanded = isStreaming
        }
    }

    var liveElapsedSec by remember(startedAtMs, isStreaming) {
        mutableIntStateOf(
            if (isStreaming && startedAtMs != null) {
                ((System.currentTimeMillis() - startedAtMs) / 1000L).toInt().coerceAtLeast(0)
            } else {
                durationSec
            },
        )
    }

    LaunchedEffect(isStreaming, startedAtMs) {
        if (isStreaming && startedAtMs != null) {
            while (true) {
                liveElapsedSec = ((System.currentTimeMillis() - startedAtMs) / 1000L).toInt().coerceAtLeast(0)
                delay(1000L)
            }
        }
    }

    // Gate infinite shimmer animation strictly to active streaming so historical thoughts burn 0 GPU frames
    val pulseAlpha = if (isStreaming) {
        val infinite = rememberInfiniteTransition(label = "thinking_shimmer")
        val animated by infinite.animateFloat(
            initialValue = 0.42f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(900), RepeatMode.Reverse),
            label = "thinking_pulse_alpha",
        )
        animated
    } else {
        1f
    }

    val headlineBucket = if (isStreaming) thinking.length / 120 else thinking.length
    val headline = remember(headlineBucket, isStreaming) { extractLatestThoughtHeadline(thinking) }
    val shownSeconds = if (isStreaming) liveElapsedSec else durationSec
    val modeVerb = if (isPlanMode) "Planning" else "Thinking"
    val headerTitle = when {
        isStreaming && headline.isNotBlank() -> "$modeVerb · $headline"
        isStreaming -> "$modeVerb…"
        shownSeconds > 0 && headline.isNotBlank() -> "Thought for ${shownSeconds}s · $headline"
        shownSeconds > 0 -> "Thought for ${shownSeconds}s"
        headline.isNotBlank() -> "Thought · $headline"
        else -> "Thought"
    }
    val accentColor = if (isPlanMode) CyanTertiary else EmeraldBright

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("thinking_accordion"),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .clickable {
                    userToggled = true
                    expanded = !expanded
                }
                .padding(vertical = 4.dp, horizontal = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            if (isStreaming) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .alpha(pulseAlpha)
                        .clip(CircleShape)
                        .background(accentColor),
                )
            } else {
                Icon(
                    imageVector = Icons.Filled.Psychology,
                    contentDescription = null,
                    tint = if (isPlanMode) CyanTertiary.copy(alpha = 0.8f) else InkMuted,
                    modifier = Modifier.size(14.dp),
                )
            }
            Text(
                text = headerTitle,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = if (isStreaming) FontWeight.SemiBold else FontWeight.Medium,
                color = if (isStreaming) InkPrimary.copy(alpha = 0.72f + (pulseAlpha * 0.28f)) else InkMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (isStreaming && shownSeconds > 0) {
                Text(
                    text = "${shownSeconds}s",
                    fontFamily = JetBrainsMonoFontFamily,
                    fontSize = 10.5.sp,
                    color = InkMuted,
                )
            }
            Icon(
                imageVector = if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                contentDescription = if (expanded) "Hide thought process" else "Show thought process",
                tint = InkMuted,
                modifier = Modifier.size(15.dp),
            )
        }

        AnimatedVisibility(visible = expanded) {
            val vScroll = rememberScrollState()
            val clippedThinking = remember(thinking, isStreaming) {
                val maxChars = if (isStreaming) 2400 else 4500
                if (thinking.length > maxChars) thinking.takeLast(maxChars).trim() else thinking.trim()
            }
            // Skip regex styling during live streaming; apply cached bold formatting once complete
            val formattedThinking = remember(clippedThinking, isStreaming) {
                if (isStreaming) AnnotatedString(clippedThinking)
                else formatReasoningAnnotated(clippedThinking)
            }
            LaunchedEffect(clippedThinking.length, isStreaming) {
                if (isStreaming && !vScroll.isScrollInProgress) {
                    vScroll.scrollTo(vScroll.maxValue)
                }
            }
            val railColor = if (isStreaming) accentColor.copy(alpha = 0.55f) else ObsidianBorder
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 6.dp, top = 4.dp, bottom = 6.dp)
                    .drawBehind {
                        val barW = 2.dp.toPx()
                        drawRoundRect(
                            color = railColor,
                            topLeft = Offset.Zero,
                            size = Size(barW, size.height),
                            cornerRadius = CornerRadius(barW / 2f, barW / 2f),
                        )
                    }
                    .padding(start = 12.dp)
                    .then(
                        if (isStreaming) {
                            Modifier
                                .heightIn(max = 200.dp)
                                .verticalScroll(vScroll)
                        } else {
                            Modifier
                        },
                    ),
            ) {
                if (isStreaming) {
                    Text(
                        text = formattedThinking,
                        style = MaterialTheme.typography.bodySmall,
                        lineHeight = 19.sp,
                        color = InkSecondary.copy(alpha = 0.90f),
                        modifier = Modifier.padding(vertical = 2.dp),
                    )
                } else {
                    SelectionContainer {
                        Text(
                            text = formattedThinking,
                            style = MaterialTheme.typography.bodySmall,
                            lineHeight = 19.sp,
                            color = InkSecondary.copy(alpha = 0.90f),
                            modifier = Modifier.padding(vertical = 2.dp),
                        )
                    }
                }
            }
        }
    }
}

private fun languageAccentColor(language: String): Color = when (language.lowercase()) {
    "kt", "kotlin" -> Color(0xFFA78BFA)
    "py", "python" -> EmeraldBright
    "ts", "tsx", "typescript" -> CyanTertiary
    "js", "jsx", "javascript" -> AmberBright
    "json", "yaml", "yml", "toml" -> Color(0xFF67E8F9)
    "sh", "bash", "zsh", "ps1", "powershell" -> EmeraldPrimary
    "sql" -> Color(0xFFF472B6)
    "html", "xml", "css" -> Color(0xFFFB923C)
    else -> EmeraldBright
}

@Composable
fun CodeBlockCard(
    language: String,
    code: String,
    showLineNumbers: Boolean = false,
    lightweightStreaming: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val clipboard = LocalClipboardManager.current
    val haptics = LocalHapticFeedback.current
    var copied by remember(code) { mutableStateOf(false) }
    var wrapLines by remember { mutableStateOf(false) }
    var lineNumbersOn by remember(showLineNumbers) { mutableStateOf(showLineNumbers) }
    val langAccent = remember(language) { languageAccentColor(language) }
    val lineCount = remember(code) { if (code.isEmpty()) 0 else code.count { it == '\n' } + 1 }

    val displayCode = remember(code, lineNumbersOn) {
        if (!lineNumbersOn) code
        else code.lines().mapIndexed { i, line -> "${(i + 1).toString().padStart(3)} │ $line" }.joinToString("\n")
    }

    // Instant O(1) LruCache hit on scroll; offload uncached >400-char syntax highlighting off Main thread
    val cachedHighlight = remember(displayCode, lightweightStreaming) {
        if (lightweightStreaming) null else MarkdownAndDiffParser.getCachedHighlight(displayCode)
    }
    val highlighted by produceState(
        initialValue = cachedHighlight ?: if (lightweightStreaming || displayCode.length > 400) {
            AnnotatedString(displayCode)
        } else {
            MarkdownAndDiffParser.highlightCode(displayCode)
        },
        key1 = displayCode,
        key2 = lightweightStreaming,
    ) {
        if (!lightweightStreaming && cachedHighlight == null && displayCode.length > 400) {
            value = withContext(Dispatchers.Default) {
                MarkdownAndDiffParser.highlightCode(displayCode)
            }
        }
    }

    LaunchedEffect(copied) {
        if (copied) {
            delay(1800L)
            copied = false
        }
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = CodeCanvas,
        border = BorderStroke(1.dp, ObsidianBorder),
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(ObsidianSurfaceElevated)
                    .padding(horizontal = 12.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(langAccent),
                    )
                    Text(
                        text = language.ifBlank { "CODE" }.uppercase(),
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = langAccent,
                    )
                    Text(
                        text = "· $lineCount ${if (lineCount == 1) "line" else "lines"}",
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 10.sp,
                        color = InkMuted,
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = if (wrapLines) EmeraldContainer else Color.Transparent,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable { wrapLines = !wrapLines }
                            .padding(horizontal = 6.dp, vertical = 4.dp),
                    ) {
                        Text(
                            text = "Wrap",
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 10.sp,
                            color = if (wrapLines) EmeraldBright else InkMuted,
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = if (lineNumbersOn) EmeraldContainer else Color.Transparent,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable { lineNumbersOn = !lineNumbersOn }
                            .padding(horizontal = 4.dp, vertical = 4.dp),
                    ) {
                        Text(
                            text = "#",
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (lineNumbersOn) EmeraldBright else InkMuted,
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (copied) EmeraldContainer else ObsidianSurface)
                            .clickable {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                clipboard.setText(AnnotatedString(code))
                                copied = true
                            }
                            .padding(horizontal = 8.dp, vertical = 5.dp)
                            .testTag("copy_code_button"),
                    ) {
                        Icon(
                            imageVector = if (copied) Icons.Filled.CheckCircle else Icons.Filled.ContentCopy,
                            contentDescription = "Copy code",
                            tint = if (copied) EmeraldBright else InkSecondary,
                            modifier = Modifier.size(13.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = if (copied) "Copied" else "Copy",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (copied) EmeraldBright else InkSecondary,
                        )
                    }
                }
            }

            HorizontalDivider(color = ObsidianBorder.copy(alpha = 0.7f))

            SelectionContainer {
                Text(
                    text = highlighted,
                    fontFamily = JetBrainsMonoFontFamily,
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                    softWrap = wrapLines,
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(if (wrapLines) Modifier else Modifier.horizontalScroll(rememberScrollState()))
                        .padding(12.dp),
                )
            }
        }
    }
}

/**
 * Virtualized full-file code viewer using LazyColumn so 1,000+ line workspace files open and scroll at 60/120fps.
 */
@Composable
fun VirtualizedCodeViewer(
    language: String,
    code: String,
    modifier: Modifier = Modifier,
) {
    val clipboard = LocalClipboardManager.current
    val haptics = LocalHapticFeedback.current
    var copied by remember(code) { mutableStateOf(false) }
    var wrapLines by remember { mutableStateOf(false) }
    val lines = remember(code) { code.replace("\r\n", "\n").lines() }
    val langAccent = remember(language) { languageAccentColor(language) }
    val gutterWidth = remember(lines.size) { lines.size.toString().length.coerceAtLeast(2) }

    LaunchedEffect(copied) {
        if (copied) {
            delay(1800L)
            copied = false
        }
    }

    Surface(
        modifier = modifier.fillMaxSize(),
        shape = RoundedCornerShape(14.dp),
        color = CodeCanvas,
        border = BorderStroke(1.dp, ObsidianBorder),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(ObsidianSurfaceElevated)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(Modifier.size(7.dp).clip(CircleShape).background(langAccent))
                    Text(
                        text = language.ifBlank { "TEXT" }.uppercase(),
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = langAccent,
                    )
                    Text(
                        text = "· ${lines.size} lines",
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 10.sp,
                        color = InkMuted,
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = if (wrapLines) EmeraldContainer else Color.Transparent,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable { wrapLines = !wrapLines },
                    ) {
                        Text(
                            text = if (wrapLines) "Wrapped" else "Wrap",
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 10.sp,
                            color = if (wrapLines) EmeraldBright else InkMuted,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp),
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (copied) EmeraldContainer else ObsidianSurface)
                            .clickable {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                clipboard.setText(AnnotatedString(code))
                                copied = true
                            }
                            .padding(horizontal = 8.dp, vertical = 5.dp),
                    ) {
                        Icon(
                            imageVector = if (copied) Icons.Filled.CheckCircle else Icons.Filled.ContentCopy,
                            contentDescription = "Copy file",
                            tint = if (copied) EmeraldBright else InkSecondary,
                            modifier = Modifier.size(13.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = if (copied) "Copied" else "Copy",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (copied) EmeraldBright else InkSecondary,
                        )
                    }
                }
            }
            HorizontalDivider(color = ObsidianBorder.copy(alpha = 0.7f))
            val hScroll = rememberScrollState()
            LazyColumn(
                contentPadding = PaddingValues(vertical = 8.dp),
                modifier = Modifier
                    .fillMaxSize()
                    .then(if (wrapLines) Modifier else Modifier.horizontalScroll(hScroll)),
            ) {
                itemsIndexed(lines, key = { idx, _ -> idx }) { idx, line ->
                    val styled = remember(line) { MarkdownAndDiffParser.highlightLine(line) }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 1.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Text(
                            text = (idx + 1).toString().padStart(gutterWidth),
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 11.sp,
                            lineHeight = 17.5.sp,
                            color = InkMuted.copy(alpha = 0.7f),
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = styled,
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 11.5.sp,
                            lineHeight = 17.5.sp,
                            softWrap = wrapLines,
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun UnifiedDiffViewer(
    diffText: String,
    modifier: Modifier = Modifier,
) {
    val allLines = remember(diffText) { diffText.replace("\r\n", "\n").lines() }
    var showAll by remember(diffText) { mutableStateOf(allLines.size <= 140) }
    val visibleLines = remember(allLines, showAll) {
        if (showAll) allLines else allLines.take(120)
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = CodeCanvas,
        border = BorderStroke(1.dp, ObsidianBorder),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(vertical = 8.dp),
            ) {
                visibleLines.forEach { line ->
                    val (bg, fg) = diffLineStyle(line)
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(bg)
                            .padding(horizontal = 10.dp, vertical = 2.dp),
                    ) {
                        Text(
                            text = line.ifEmpty { " " },
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 11.5.sp,
                            lineHeight = 16.sp,
                            color = fg,
                            softWrap = false,
                        )
                    }
                }
            }
            if (!showAll && allLines.size > visibleLines.size) {
                HorizontalDivider(color = ObsidianBorder.copy(alpha = 0.6f))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { showAll = true }
                        .padding(vertical = 10.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "Show remaining ${allLines.size - visibleLines.size} diff lines",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = EmeraldBright,
                    )
                }
            }
        }
    }
}

private fun diffLineStyle(line: String): Pair<Color, Color> = when {
    line.startsWith("diff --git") || line.startsWith("+++") || line.startsWith("---") ->
        ObsidianSurfaceElevated to InkSecondary
    line.startsWith("@@") -> DiffHunkBackground to DiffHunkText
    line.startsWith("+") -> DiffAddBackground to DiffAddText
    line.startsWith("-") -> DiffRemoveBackground to DiffRemoveText
    else -> Color.Transparent to InkPrimary
}

/**
 * Virtualized Git Diff viewer backed by LazyColumn for lag-free inspection of huge multi-file repository diffs.
 */
@Composable
fun VirtualizedDiffViewer(
    diffText: String,
    modifier: Modifier = Modifier,
) {
    val lines = remember(diffText) { diffText.replace("\r\n", "\n").lines() }
    val stats = remember(lines) {
        var add = 0
        var del = 0
        var files = 0
        for (l in lines) {
            when {
                l.startsWith("diff --git") -> files++
                l.startsWith("+") && !l.startsWith("+++") -> add++
                l.startsWith("-") && !l.startsWith("---") -> del++
            }
        }
        Triple(files, add, del)
    }

    Surface(
        modifier = modifier.fillMaxSize(),
        shape = RoundedCornerShape(14.dp),
        color = CodeCanvas,
        border = BorderStroke(1.dp, ObsidianBorder),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            if (stats.second > 0 || stats.third > 0) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(ObsidianSurfaceElevated)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (stats.first > 0) {
                        Text(
                            text = "${stats.first} ${if (stats.first == 1) "file" else "files"}",
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = InkPrimary,
                        )
                    }
                    Text(
                        text = "+${stats.second}",
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = EmeraldBright,
                    )
                    Text(
                        text = "-${stats.third}",
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = CrimsonError,
                    )
                }
                HorizontalDivider(color = ObsidianBorder.copy(alpha = 0.7f))
            }
            val hScroll = rememberScrollState()
            LazyColumn(
                contentPadding = PaddingValues(vertical = 8.dp),
                modifier = Modifier
                    .fillMaxSize()
                    .horizontalScroll(hScroll),
            ) {
                itemsIndexed(lines, key = { idx, _ -> idx }) { _, line ->
                    val (bg, fg) = diffLineStyle(line)
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(bg)
                            .padding(horizontal = 10.dp, vertical = 2.dp),
                    ) {
                        Text(
                            text = line.ifEmpty { " " },
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 11.5.sp,
                            lineHeight = 16.5.sp,
                            color = fg,
                            softWrap = false,
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun ConnectionStatusPill(
    state: WsConnectionState,
    modifier: Modifier = Modifier,
) {
    // Only animate during active CONNECTING / RECONNECTING transitions; static when stable to save battery & frames
    val isTransitioning = state == WsConnectionState.CONNECTING || state == WsConnectionState.RECONNECTING
    val pulseAlpha = if (isTransitioning) {
        val infinite = rememberInfiniteTransition(label = "ws_pulse")
        val animated by infinite.animateFloat(
            initialValue = 0.45f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(800), RepeatMode.Reverse),
            label = "pulse_alpha",
        )
        animated
    } else {
        1f
    }

    val (dotColor, bgColor, label) = when (state) {
        WsConnectionState.CONNECTED -> Triple(EmeraldBright, EmeraldContainer, "LIVE")
        WsConnectionState.CONNECTING -> Triple(AmberBright, AmberContainer, "SYNC")
        WsConnectionState.RECONNECTING -> Triple(AmberSecondary, AmberContainer, "RETRY")
        WsConnectionState.DISCONNECTED -> Triple(CrimsonError, CrimsonContainer, "OFFLINE")
    }

    Surface(
        modifier = modifier.testTag("connection_status_pill"),
        shape = RoundedCornerShape(999.dp),
        color = bgColor,
        border = BorderStroke(1.dp, dotColor.copy(alpha = 0.4f)),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .alpha(pulseAlpha)
                    .clip(CircleShape)
                    .background(dotColor),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = dotColor,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

private data class ToolVisualMeta(
    val badge: String,
    val verb: String,
    val runningVerb: String,
    val target: String,
    val formattedInput: String,
    val icon: ImageVector,
    val accent: Color,
)

private fun shortenPathForStep(raw: String): String {
    val clean = raw.trim().replace("\\", "/")
    if (clean.length <= 42) return clean
    val parts = clean.split("/").filter { it.isNotBlank() }
    return if (parts.size >= 2) "…/${parts.takeLast(2).joinToString("/")}" else "…${clean.takeLast(38)}"
}

private fun parseToolVisualMeta(tool: ToolCallEntity): ToolVisualMeta {
    val json = runCatching { JSONObject(tool.argsSummary) }.getOrNull()
    val path = json?.optString("path", "").orEmpty().ifBlank { "." }
    val shortPath = shortenPathForStep(path)
    val command = json?.optString("command", "").orEmpty()
    val pattern = json?.optString("pattern", "").orEmpty()
    val url = json?.optString("url", "").orEmpty()
    val query = json?.optString("query", "").orEmpty()
    val action = json?.optString("action", "").orEmpty()

    return when (tool.name) {
        "run_command", "task_start" -> ToolVisualMeta(
            badge = if (tool.name == "task_start") "BG SHELL" else "SHELL",
            verb = if (tool.name == "task_start") "Started" else "Ran",
            runningVerb = if (tool.name == "task_start") "Starting" else "Running",
            target = if (command.isNotBlank()) command else tool.argsSummary,
            formattedInput = if (command.isNotBlank()) "$ $command" else tool.argsSummary,
            icon = Icons.Filled.Terminal,
            accent = CyanTertiary,
        )
        "task_output" -> {
            val taskId = json?.optString("id", "").orEmpty()
            ToolVisualMeta(
                badge = "LOGS",
                verb = "Checked logs",
                runningVerb = "Checking logs",
                target = taskId.ifBlank { "background task" },
                formattedInput = "Task ID: ${taskId.ifBlank { "active" }}",
                icon = Icons.Filled.Terminal,
                accent = InkSecondary,
            )
        }
        "task_kill" -> {
            val taskId = json?.optString("id", "").orEmpty()
            ToolVisualMeta(
                badge = "STOP",
                verb = "Stopped task",
                runningVerb = "Stopping task",
                target = taskId.ifBlank { "task" },
                formattedInput = "Task ID: $taskId",
                icon = Icons.Filled.StopCircle,
                accent = AmberSecondary,
            )
        }
        "todo_write" -> {
            val arr = json?.optJSONArray("items")
            val count = arr?.length() ?: 0
            val doneCount = if (arr != null) {
                (0 until arr.length()).count { idx ->
                    arr.optJSONObject(idx)?.optString("status") == "completed"
                }
            } else 0
            val lines = if (arr != null && count > 0) {
                (0 until arr.length()).mapNotNull { idx ->
                    val obj = arr.optJSONObject(idx) ?: return@mapNotNull null
                    val st = obj.optString("status", "pending")
                    val content = obj.optString("content", "")
                    val mark = when (st) {
                        "completed" -> "[x]"
                        "in_progress" -> "[~]"
                        else -> "[ ]"
                    }
                    "$mark $content"
                }.joinToString("\n")
            } else {
                "Updated task list"
            }
            val summary = if (count > 0) "$doneCount/$count tasks" else "task list"
            ToolVisualMeta(
                badge = "PLAN",
                verb = "Updated plan",
                runningVerb = "Updating plan",
                target = summary,
                formattedInput = lines,
                icon = Icons.Filled.CheckCircle,
                accent = EmeraldPrimary,
            )
        }
        "spawn_subagent" -> {
            val task = json?.optString("task", "").orEmpty()
            ToolVisualMeta(
                badge = "AGENT",
                verb = "Delegated",
                runningVerb = "Researching",
                target = task.ifBlank { "sub-task" },
                formattedInput = task.ifBlank { tool.argsSummary },
                icon = Icons.Filled.Psychology,
                accent = CyanTertiary,
            )
        }
        "write_file" -> {
            val contentLines = json?.optString("content", "")?.takeIf { it.isNotBlank() }?.lines()?.size ?: 0
            ToolVisualMeta(
                badge = "WRITE",
                verb = "Created",
                runningVerb = "Writing",
                target = if (contentLines > 0) "$shortPath · $contentLines lines" else shortPath,
                formattedInput = "Path: $path",
                icon = Icons.Filled.EditNote,
                accent = EmeraldPrimary,
            )
        }
        "edit_file", "multi_edit" -> ToolVisualMeta(
            badge = "EDIT",
            verb = "Edited",
            runningVerb = "Editing",
            target = shortPath,
            formattedInput = "Path: $path",
            icon = Icons.Filled.Edit,
            accent = AmberSecondary,
        )
        "apply_patch" -> {
            val rawPatch = json?.optString("patch", "").orEmpty()
            val touchedFiles = rawPatch.lines()
                .mapNotNull { l ->
                    when {
                        l.startsWith("*** Update File: ") -> l.removePrefix("*** Update File: ").trim()
                        l.startsWith("*** Add File: ") -> l.removePrefix("*** Add File: ").trim()
                        l.startsWith("*** Delete File: ") -> l.removePrefix("*** Delete File: ").trim()
                        else -> null
                    }
                }
                .distinct()
            val targetLabel = when {
                touchedFiles.size == 1 -> shortenPathForStep(touchedFiles.first())
                touchedFiles.size > 1 -> "${touchedFiles.size} files (${shortenPathForStep(touchedFiles.first())} +${touchedFiles.size - 1})"
                else -> "workspace patch"
            }
            ToolVisualMeta(
                badge = "PATCH",
                verb = "Patched",
                runningVerb = "Patching",
                target = targetLabel,
                formattedInput = if (touchedFiles.isNotEmpty()) {
                    touchedFiles.joinToString("\n") { "• $it" }
                } else {
                    rawPatch.take(400).ifBlank { "Multi-file patch" }
                },
                icon = Icons.Filled.EditNote,
                accent = EmeraldBright,
            )
        }
        "code_outline" -> ToolVisualMeta(
            badge = "OUTLINE",
            verb = "Outlined",
            runningVerb = "Outlining",
            target = shortPath,
            formattedInput = "Outline: $path",
            icon = Icons.Filled.Code,
            accent = CyanTertiary,
        )
        "delete_file" -> ToolVisualMeta(
            badge = "DELETE",
            verb = "Deleted",
            runningVerb = "Deleting",
            target = shortPath,
            formattedInput = "Path: $path",
            icon = Icons.Filled.Delete,
            accent = CrimsonError,
        )
        "move_file" -> {
            val src = json?.optString("source", "").orEmpty().ifBlank { path }
            val dst = json?.optString("destination", "").orEmpty()
            val label = if (dst.isNotBlank()) "${shortenPathForStep(src)} → ${shortenPathForStep(dst)}" else shortenPathForStep(src)
            ToolVisualMeta(
                badge = "MOVE",
                verb = "Moved",
                runningVerb = "Moving",
                target = label,
                formattedInput = "Source: $src\nDestination: $dst",
                icon = Icons.Filled.DriveFileMove,
                accent = AmberSecondary,
            )
        }
        "read_file" -> {
            val start = json?.optInt("start_line", 0) ?: 0
            val end = json?.optInt("end_line", 0) ?: 0
            val range = if (start > 0 && end > 0) ":$start-$end" else ""
            ToolVisualMeta(
                badge = "READ",
                verb = "Analyzed",
                runningVerb = "Reading",
                target = "$shortPath$range",
                formattedInput = "Path: $path$range",
                icon = Icons.Filled.Description,
                accent = InkSecondary,
            )
        }
        "read_symbol" -> {
            val sym = json?.optString("symbol", "").orEmpty()
            val label = if (sym.isNotBlank()) "$shortPath::$sym" else shortPath
            ToolVisualMeta(
                badge = "SYMBOL",
                verb = "Read symbol",
                runningVerb = "Reading symbol",
                target = label,
                formattedInput = "Symbol: ${sym.ifBlank { "(auto)" }}\nPath: $path",
                icon = Icons.Filled.Code,
                accent = CyanTertiary,
            )
        }
        "search_output" -> {
            val handle = json?.optString("handle", "").orEmpty()
            ToolVisualMeta(
                badge = "LOGS",
                verb = "Searched logs",
                runningVerb = "Searching logs",
                target = if (query.isNotBlank()) "\"$query\"" else handle.ifBlank { "stored output" },
                formattedInput = "Query: ${query.ifBlank { "(slice)" }}\nHandle: ${handle.ifBlank { "latest" }}",
                icon = Icons.Filled.Search,
                accent = CyanTertiary,
            )
        }
        "tool_search" -> ToolVisualMeta(
            badge = "TOOLS",
            verb = "Found tools",
            runningVerb = "Searching tools",
            target = if (query.isNotBlank()) "\"$query\"" else "catalog",
            formattedInput = "Query: ${query.ifBlank { "all" }}",
            icon = Icons.Filled.Search,
            accent = InkSecondary,
        )
        "call_tool" -> {
            val targetName = json?.optString("name", "").orEmpty().ifBlank { "tool" }
            ToolVisualMeta(
                badge = "TOOL",
                verb = "Ran tool",
                runningVerb = "Running tool",
                target = targetName,
                formattedInput = tool.argsSummary,
                icon = Icons.Filled.Build,
                accent = CyanTertiary,
            )
        }
        "search" -> ToolVisualMeta(
            badge = "SEARCH",
            verb = "Searched",
            runningVerb = "Searching",
            target = if (pattern.isNotBlank()) "\"$pattern\"" else shortPath,
            formattedInput = "Pattern: $pattern\nPath: $path",
            icon = Icons.Filled.Search,
            accent = CyanTertiary,
        )
        "glob" -> ToolVisualMeta(
            badge = "FILES",
            verb = "Found files",
            runningVerb = "Finding files",
            target = pattern.ifBlank { shortPath },
            formattedInput = "Pattern: ${pattern.ifBlank { "*" }}\nPath: $path",
            icon = Icons.Filled.FolderOpen,
            accent = InkSecondary,
        )
        "list_dir" -> ToolVisualMeta(
            badge = "FILES",
            verb = "Listed",
            runningVerb = "Listing",
            target = shortPath,
            formattedInput = "Directory: $path",
            icon = Icons.Filled.FolderOpen,
            accent = InkSecondary,
        )
        "repo_map" -> ToolVisualMeta(
            badge = "MAP",
            verb = "Mapped workspace",
            runningVerb = "Mapping workspace",
            target = query.ifBlank { shortPath },
            formattedInput = "Workspace map${if (query.isNotBlank()) " · Focus: $query" else ""}",
            icon = Icons.Filled.FolderOpen,
            accent = InkSecondary,
        )
        "git_helper" -> ToolVisualMeta(
            badge = "GIT",
            verb = "Git",
            runningVerb = "Running git",
            target = if (action.isNotBlank()) action else "status",
            formattedInput = if (action.isNotBlank()) "git $action" else tool.argsSummary,
            icon = Icons.Filled.Code,
            accent = AmberBright,
        )
        "web_search", "web_fetch" -> ToolVisualMeta(
            badge = "WEB",
            verb = if (tool.name == "web_search") "Searched web" else "Fetched",
            runningVerb = if (tool.name == "web_search") "Searching web" else "Fetching",
            target = query.ifBlank { url.ifBlank { "web" } },
            formattedInput = query.ifBlank { url.ifBlank { tool.argsSummary } },
            icon = Icons.Filled.Public,
            accent = CyanTertiary,
        )
        "read_document" -> ToolVisualMeta(
            badge = "DOC",
            verb = "Read document",
            runningVerb = "Reading document",
            target = shortPath,
            formattedInput = "Document: $path",
            icon = Icons.Filled.Description,
            accent = DocxBlue,
        )
        "inspect_image" -> ToolVisualMeta(
            badge = "VISION",
            verb = "Analyzed image",
            runningVerb = "Analyzing image",
            target = shortPath,
            formattedInput = "Image: $path",
            icon = Icons.Filled.Image,
            accent = CyanTertiary,
        )
        "generate_pdf" -> {
            val title = json?.optString("title", "").orEmpty()
            ToolVisualMeta(
                badge = "PDF",
                verb = "Generated PDF",
                runningVerb = "Generating PDF",
                target = title.ifBlank { shortPath },
                formattedInput = "Path: $path" + if (title.isNotBlank()) "\nTitle: $title" else "",
                icon = Icons.Filled.PictureAsPdf,
                accent = PdfRed,
            )
        }
        "generate_docx" -> {
            val title = json?.optString("title", "").orEmpty()
            ToolVisualMeta(
                badge = "DOCX",
                verb = "Generated DOCX",
                runningVerb = "Generating DOCX",
                target = title.ifBlank { shortPath },
                formattedInput = "Path: $path" + if (title.isNotBlank()) "\nTitle: $title" else "",
                icon = Icons.Filled.Description,
                accent = DocxBlue,
            )
        }
        "generate_xlsx" -> {
            val title = json?.optString("title", "").orEmpty()
            ToolVisualMeta(
                badge = "XLSX",
                verb = "Generated Excel",
                runningVerb = "Generating Excel",
                target = title.ifBlank { shortPath },
                formattedInput = "Path: $path" + if (title.isNotBlank()) "\nTitle: $title" else "",
                icon = Icons.Filled.TableChart,
                accent = EmeraldPrimary,
            )
        }
        "generate_pptx" -> {
            val title = json?.optString("title", "").orEmpty()
            ToolVisualMeta(
                badge = "PPTX",
                verb = "Generated slides",
                runningVerb = "Generating slides",
                target = title.ifBlank { shortPath },
                formattedInput = "Path: $path" + if (title.isNotBlank()) "\nTitle: $title" else "",
                icon = Icons.Filled.Slideshow,
                accent = AmberSecondary,
            )
        }
        "generate_csv" -> {
            val title = json?.optString("title", "").orEmpty()
            ToolVisualMeta(
                badge = "CSV",
                verb = "Exported CSV",
                runningVerb = "Exporting CSV",
                target = title.ifBlank { shortPath },
                formattedInput = "Path: $path",
                icon = Icons.Filled.TableChart,
                accent = EmeraldBright,
            )
        }
        "generate_html_report" -> {
            val title = json?.optString("title", "").orEmpty()
            ToolVisualMeta(
                badge = "HTML",
                verb = "Generated report",
                runningVerb = "Generating report",
                target = title.ifBlank { shortPath },
                formattedInput = "Path: $path" + if (title.isNotBlank()) "\nTitle: $title" else "",
                icon = Icons.Filled.Code,
                accent = CyanTertiary,
            )
        }
        "create_zip_archive" -> {
            val title = json?.optString("title", "").orEmpty()
            ToolVisualMeta(
                badge = "ZIP",
                verb = "Created archive",
                runningVerb = "Creating archive",
                target = title.ifBlank { shortPath },
                formattedInput = "Archive: $path",
                icon = Icons.Filled.FolderZip,
                accent = AmberBright,
            )
        }
        "export_artifact" -> {
            val title = json?.optString("title", "").orEmpty()
            ToolVisualMeta(
                badge = "EXPORT",
                verb = "Exported",
                runningVerb = "Exporting",
                target = title.ifBlank { shortPath },
                formattedInput = "File: $path",
                icon = Icons.Filled.Download,
                accent = InkPrimary,
            )
        }
        "open_preview", "web_preview_open" -> {
            val port = json?.optInt("port", 0) ?: 0
            val title = json?.optString("title", "").orEmpty()
            val label = when {
                title.isNotBlank() && port > 0 -> "$title (:$port)"
                port > 0 -> "localhost:$port"
                title.isNotBlank() -> title
                else -> shortPath
            }
            ToolVisualMeta(
                badge = "PREVIEW",
                verb = "Opened preview",
                runningVerb = "Opening preview",
                target = label,
                formattedInput = if (port > 0) "Port: $port" else "Static path: $path",
                icon = Icons.Filled.Public,
                accent = EmeraldBright,
            )
        }
        "inspect_preview_ui" -> {
            val viewport = json?.optString("viewport", "mobile").orEmpty().ifBlank { "mobile" }
            val caption = json?.optString("caption", "").orEmpty()
            val label = caption.ifBlank { url.ifBlank { "$viewport viewport" } }
            ToolVisualMeta(
                badge = "UI TEST",
                verb = "Inspected UI",
                runningVerb = "Inspecting UI",
                target = label,
                formattedInput = "URL: ${url.ifBlank { "active preview" }}\nViewport: $viewport",
                icon = Icons.Filled.Image,
                accent = CyanTertiary,
            )
        }
        else -> {
            if (tool.name.startsWith("mcp__")) {
                val parts = tool.name.removePrefix("mcp__").split("__", limit = 2)
                val server = parts.getOrNull(0).orEmpty()
                val fn = parts.getOrNull(1).orEmpty().ifBlank { tool.name }
                ToolVisualMeta(
                    badge = "MCP",
                    verb = "MCP · $server",
                    runningVerb = "Running MCP · $server",
                    target = fn,
                    formattedInput = tool.argsSummary,
                    icon = Icons.Filled.Build,
                    accent = CyanTertiary,
                )
            } else {
                val cleanName = tool.name.replace('_', ' ').replaceFirstChar { it.uppercase() }
                val safeSummary = if (tool.argsSummary.trimStart().startsWith("{")) {
                    path.takeIf { it != "." } ?: cleanName
                } else {
                    tool.argsSummary.take(48)
                }
                ToolVisualMeta(
                    badge = "STEP",
                    verb = cleanName,
                    runningVerb = cleanName,
                    target = safeSummary,
                    formattedInput = tool.argsSummary,
                    icon = Icons.Filled.Build,
                    accent = InkSecondary,
                )
            }
        }
    }
}

private val UNTRUSTED_OPEN_REGEX = Regex("^<untrusted_data[^>]*>\\n?")
private val UNTRUSTED_CLOSE_REGEX = Regex("\\n?</untrusted_data>$")

private fun cleanToolOutputForDisplay(raw: String): String {
    if (raw.isEmpty()) return ""
    if (!raw.contains('<') && !raw.contains('\r')) return raw.trim()
    return raw
        .replace("\r\n", "\n")
        .replace("\r", "\n")
        .replace(UNTRUSTED_OPEN_REGEX, "")
        .replace(UNTRUSTED_CLOSE_REGEX, "")
        .trim()
}

private fun extractDiffCounts(cleanOutput: String): Pair<Int, Int>? {
    if (!cleanOutput.contains("@@ ")) return null
    var added = 0
    var removed = 0
    for (line in cleanOutput.lines()) {
        when {
            line.startsWith("+") && !line.startsWith("+++") -> added++
            line.startsWith("-") && !line.startsWith("---") -> removed++
        }
    }
    return if (added > 0 || removed > 0) added to removed else null
}

private fun formatStepDuration(ms: Int): String {
    return when {
        ms <= 0 -> ""
        ms < 1000 -> "${ms}ms"
        else -> "${"%.1f".format(ms / 1000.0)}s"
    }
}

@Composable
fun CollapsibleToolCard(
    tool: ToolCallEntity,
    modifier: Modifier = Modifier,
    @Suppress("UNUSED_PARAMETER") onStop: (() -> Unit)? = null,
) {
    val clipboard = LocalClipboardManager.current
    var expanded by remember(tool.id) { mutableStateOf(false) }
    var copiedOut by remember(tool.id) { mutableStateOf(false) }

    val meta = remember(tool.name, tool.argsSummary) { parseToolVisualMeta(tool) }
    val cleanOutput = remember(tool.output) { cleanToolOutputForDisplay(tool.output) }
    val diffStats = remember(cleanOutput) { extractDiffCounts(cleanOutput) }

    val isRunning = tool.status == "running"
    val isError = tool.status == "error" || tool.status == "denied"

    var runningElapsedSec by remember(tool.id, isRunning) {
        mutableIntStateOf(
            if (isRunning && tool.createdAt > 0L) {
                ((System.currentTimeMillis() - tool.createdAt) / 1000L).toInt().coerceAtLeast(0)
            } else {
                0
            },
        )
    }
    LaunchedEffect(tool.id, isRunning) {
        if (isRunning) {
            val anchor = if (tool.createdAt > 0L) tool.createdAt else System.currentTimeMillis()
            while (true) {
                runningElapsedSec = ((System.currentTimeMillis() - anchor) / 1000L).toInt().coerceAtLeast(0)
                delay(1000L)
            }
        }
    }

    val durationLabel = remember(tool.durationMs, tool.status, runningElapsedSec) {
        when (tool.status) {
            "running" -> if (runningElapsedSec > 0) "${runningElapsedSec}s" else ""
            "ok" -> formatStepDuration(tool.durationMs)
            "stopped" -> "Stopped"
            "denied" -> "Denied"
            "error" -> "Error"
            else -> ""
        }
    }

    val iconTint = when {
        isError -> CrimsonError
        tool.status == "stopped" -> InkMuted
        tool.status == "ok" -> meta.accent.copy(alpha = 0.85f)
        else -> meta.accent
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("tool_card_${tool.name}"),
    ) {
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = when {
                isError -> CrimsonError.copy(alpha = 0.08f)
                expanded -> ObsidianSurface.copy(alpha = 0.7f)
                else -> Color.Transparent
            },
            border = if (isError) BorderStroke(1.dp, CrimsonError.copy(alpha = 0.28f)) else null,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .clickable { expanded = !expanded }
                    .padding(horizontal = 4.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (isRunning) {
                    CircularProgressIndicator(
                        strokeWidth = 1.8.dp,
                        color = meta.accent,
                        modifier = Modifier.size(14.dp),
                    )
                } else {
                    Icon(
                        imageVector = if (isError) Icons.Filled.Error else meta.icon,
                        contentDescription = "Tool ${tool.name} ${tool.status}",
                        tint = iconTint,
                        modifier = Modifier.size(15.dp),
                    )
                }

                // Antigravity two-tone inline step line: verb + sleek monospace target pill + diff stats
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = if (isRunning) meta.runningVerb else meta.verb,
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        color = when {
                            isError -> CrimsonError
                            isRunning -> InkPrimary
                            else -> InkSecondary
                        },
                        maxLines = 1,
                    )
                    if (meta.target.isNotBlank()) {
                        val isProseTarget = tool.name == "todo_write" || tool.name == "spawn_subagent"
                        if (isProseTarget) {
                            Text(
                                text = meta.target,
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Medium,
                                color = InkPrimary.copy(alpha = 0.92f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                        } else {
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = ObsidianSurface.copy(alpha = 0.72f),
                                border = BorderStroke(1.dp, ObsidianBorder.copy(alpha = 0.7f)),
                                modifier = Modifier.weight(1f, fill = false),
                            ) {
                                Text(
                                    text = meta.target,
                                    fontFamily = JetBrainsMonoFontFamily,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = if (isError) InkPrimary else InkPrimary.copy(alpha = 0.94f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                )
                            }
                        }
                    }
                    if (diffStats != null) {
                        val (add, del) = diffStats
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            if (add > 0) {
                                Text(
                                    text = "+$add",
                                    fontFamily = JetBrainsMonoFontFamily,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = EmeraldBright,
                                )
                            }
                            if (del > 0) {
                                Text(
                                    text = "-$del",
                                    fontFamily = JetBrainsMonoFontFamily,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = CrimsonError,
                                )
                            }
                        }
                    }
                }

                if (durationLabel.isNotBlank()) {
                    Text(
                        text = durationLabel,
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 10.5.sp,
                        color = if (isError) CrimsonError else InkMuted,
                    )
                }

                Icon(
                    imageVector = if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                    contentDescription = if (expanded) "Collapse step details" else "Expand step details",
                    tint = InkMuted,
                    modifier = Modifier.size(15.dp),
                )
            }
        }

        AnimatedVisibility(visible = expanded) {
            val railColor = if (isError) CrimsonError.copy(alpha = 0.5f) else ObsidianBorder
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 10.dp, top = 4.dp, bottom = 6.dp)
                    .drawBehind {
                        val barW = 2.dp.toPx()
                        drawRoundRect(
                            color = railColor,
                            topLeft = Offset.Zero,
                            size = Size(barW, size.height),
                            cornerRadius = CornerRadius(barW / 2f, barW / 2f),
                        )
                    }
                    .padding(start = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                    if (tool.warnings.isNotBlank()) {
                        Surface(
                            color = AmberContainer,
                            shape = RoundedCornerShape(8.dp),
                        ) {
                            Row(
                                modifier = Modifier.padding(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Icon(Icons.Filled.Warning, contentDescription = "Security warning", tint = AmberBright, modifier = Modifier.size(15.dp))
                                Text(tool.warnings, style = MaterialTheme.typography.labelSmall, color = AmberBright)
                            }
                        }
                    }

                    // Clean inset input / command / checklist block
                    Surface(
                        color = ObsidianSurface.copy(alpha = 0.65f),
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, ObsidianBorder),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        SelectionContainer {
                            Text(
                                text = meta.formattedInput,
                                fontFamily = JetBrainsMonoFontFamily,
                                fontSize = 11.5.sp,
                                lineHeight = 16.sp,
                                color = if (tool.name == "todo_write") InkPrimary else CyanTertiary,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            )
                        }
                    }

                    if (cleanOutput.isNotBlank() && tool.name != "todo_write") {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = if (cleanOutput.contains("@@ ")) "DIFF" else "OUTPUT",
                                fontFamily = JetBrainsMonoFontFamily,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = InkMuted,
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .clickable {
                                            clipboard.setText(AnnotatedString(cleanOutput))
                                            copiedOut = true
                                        }
                                        .padding(horizontal = 6.dp, vertical = 2.dp),
                                ) {
                                    Icon(
                                        imageVector = if (copiedOut) Icons.Filled.CheckCircle else Icons.Filled.ContentCopy,
                                        contentDescription = "Copy tool output",
                                        tint = if (copiedOut) EmeraldBright else InkMuted,
                                        modifier = Modifier.size(13.dp),
                                    )
                                    Spacer(Modifier.width(4.dp))
                                    Text(
                                        text = if (copiedOut) "Copied" else "Copy",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (copiedOut) EmeraldBright else InkMuted,
                                    )
                                }
                            }

                            if (cleanOutput.contains("@@ ") && (cleanOutput.contains("\n+") || cleanOutput.contains("\n-"))) {
                                UnifiedDiffViewer(diffText = cleanOutput)
                            } else {
                                Surface(
                                    color = ObsidianCanvas,
                                    shape = RoundedCornerShape(8.dp),
                                    border = BorderStroke(1.dp, ObsidianBorder),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    SelectionContainer {
                                        Text(
                                            text = cleanOutput.take(6000),
                                            fontFamily = JetBrainsMonoFontFamily,
                                            fontSize = 11.5.sp,
                                            lineHeight = 17.sp,
                                            color = if (tool.status == "error") CrimsonError else InkPrimary,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .horizontalScroll(rememberScrollState())
                                                .padding(10.dp),
                                        )
                                    }
                                }
                            }
                        } else if (tool.status == "running") {
                            Text(
                                text = "Waiting for output…",
                                fontFamily = JetBrainsMonoFontFamily,
                                fontSize = 11.sp,
                                color = InkMuted,
                            )
                        }
                    }
                }
            }
        }

/**
 * Obsidian Graphite & Emerald Grouped Tool Timeline card collapsing 2+ consecutive exploration steps
 * (e.g., "Read 3 files · 2 searches") into a crisp interactive card with a vertical timeline rail when expanded.
 */
@Composable
fun CollapsibleToolGroupCard(
    tools: List<ToolCallEntity>,
    modifier: Modifier = Modifier,
) {
    var expanded by remember(tools.firstOrNull()?.id) { mutableStateOf(false) }
    val totalMs = remember(tools) { tools.sumOf { it.durationMs } }
    val hasError = remember(tools) { tools.any { it.status == "error" || it.status == "denied" } }
    val summaryText = remember(tools) {
        val reads = tools.count { it.name in setOf("read_file", "read_symbol", "read_document", "code_outline") }
        val searches = tools.count { it.name in setOf("search", "search_output", "tool_search", "glob") }
        val lists = tools.count { it.name in setOf("list_dir", "repo_map") }
        val parts = mutableListOf<String>()
        if (reads > 0) parts.add("Read $reads ${if (reads == 1) "file" else "files"}")
        if (searches > 0) parts.add("$searches ${if (searches == 1) "search" else "searches"}")
        if (lists > 0) parts.add("$lists ${if (lists == 1) "scan" else "scans"}")
        if (parts.isEmpty()) "Explored ${tools.size} steps" else parts.joinToString(" · ")
    }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (expanded) ObsidianSurface else ObsidianSurface.copy(alpha = 0.65f),
        border = BorderStroke(
            width = 1.dp,
            color = when {
                hasError -> CrimsonError.copy(alpha = 0.35f)
                expanded -> EmeraldPrimary.copy(alpha = 0.35f)
                else -> ObsidianBorder.copy(alpha = 0.7f)
            },
        ),
        modifier = modifier
            .fillMaxWidth()
            .testTag("tool_group_card_${tools.firstOrNull()?.id ?: "group"}"),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded }
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = if (hasError) CrimsonContainer else EmeraldContainer,
                ) {
                    Text(
                        text = "${tools.size}",
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (hasError) CrimsonError else EmeraldBright,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
                Text(
                    text = summaryText,
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                    color = InkPrimary.copy(alpha = 0.92f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (totalMs > 0) {
                    Text(
                        text = if (totalMs >= 1000) "${"%.1f".format(totalMs / 1000.0)}s" else "${totalMs}ms",
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 10.sp,
                        color = InkMuted,
                    )
                }
                Icon(
                    imageVector = if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                    contentDescription = if (expanded) "Collapse exploration steps" else "Expand exploration steps",
                    tint = if (expanded) EmeraldBright else InkMuted,
                    modifier = Modifier.size(16.dp),
                )
            }

            AnimatedVisibility(visible = expanded) {
                val railColor = EmeraldPrimary.copy(alpha = 0.45f)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 8.dp, top = 2.dp, bottom = 10.dp)
                        .drawBehind {
                            val barW = 2.dp.toPx()
                            drawRoundRect(
                                color = railColor,
                                topLeft = Offset.Zero,
                                size = Size(barW, size.height),
                                cornerRadius = CornerRadius(barW / 2f, barW / 2f),
                            )
                        }
                        .padding(start = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    tools.forEach { t ->
                        CollapsibleToolCard(tool = t)
                    }
                }
            }
        }
    }
}

@Composable
fun ArtifactDownloadCard(
    artifact: ArtifactEntity,
    isDownloading: Boolean,
    onDownload: () -> Unit,
    onOpen: () -> Unit,
    onShare: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val ext = artifact.filename.substringAfterLast('.', "").lowercase()
    val mime = artifact.mimeType.lowercase()
    val (typeLabel, badgeColor, badgeBg, iconVector) = when {
        mime.contains("pdf") || ext == "pdf" ->
            Quad("PDF", PdfRed, PdfContainer, Icons.Filled.PictureAsPdf)
        mime.contains("wordprocessingml") || ext == "docx" ->
            Quad("DOCX", DocxBlue, DocxContainer, Icons.Filled.Description)
        mime.contains("spreadsheetml") || ext in setOf("xlsx", "xlsm") ->
            Quad("XLSX", EmeraldBright, EmeraldContainer, Icons.Filled.TableChart)
        mime.contains("presentationml") || ext == "pptx" ->
            Quad("PPTX", AmberBright, AmberContainer, Icons.Filled.Slideshow)
        mime == "text/csv" || ext in setOf("csv", "tsv") ->
            Quad("CSV", EmeraldPrimary, EmeraldContainer, Icons.Filled.TableChart)
        mime == "text/html" || ext in setOf("html", "htm") ->
            Quad("HTML", CyanTertiary, CyanContainer, Icons.Filled.Code)
        mime.contains("zip") || ext == "zip" ->
            Quad("ZIP", AmberBright, AmberContainer, Icons.Filled.FolderZip)
        mime.startsWith("image/") || ext in setOf("png", "jpg", "jpeg", "webp") ->
            Quad(ext.uppercase().ifBlank { "IMG" }, CyanTertiary, CyanContainer, Icons.Filled.Image)
        else ->
            Quad(ext.uppercase().take(5).ifBlank { "FILE" }, InkPrimary, ChatGptSecondarySurface, Icons.Filled.InsertDriveFile)
    }
    val isDownloaded = artifact.localUri.isNotBlank()

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("artifact_card_${artifact.id}"),
        shape = RoundedCornerShape(16.dp),
        color = ObsidianSurfaceElevated,
        border = BorderStroke(1.dp, ObsidianBorder),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .background(badgeBg, RoundedCornerShape(12.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = iconVector,
                    contentDescription = "$typeLabel file",
                    tint = badgeColor,
                    modifier = Modifier.size(23.dp),
                )
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = artifact.title.ifBlank { artifact.filename },
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = InkPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Surface(
                        color = badgeBg,
                        shape = RoundedCornerShape(4.dp),
                    ) {
                        Text(
                            text = typeLabel,
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = badgeColor,
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                        )
                    }
                    Text(
                        text = "${artifact.filename} · ${EnvoBranding.formatFileSize(artifact.sizeBytes)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = InkSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            if (isDownloaded) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Surface(
                        shape = CircleShape,
                        color = ChatGptPrimary,
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable(onClick = onOpen)
                            .testTag("artifact_open_${artifact.id}"),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.OpenInNew,
                                contentDescription = "Open ${artifact.filename}",
                                tint = ChatGptOnPrimary,
                                modifier = Modifier.size(15.dp),
                            )
                            Text(
                                text = "Open",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = ChatGptOnPrimary,
                            )
                        }
                    }
                    Surface(
                        shape = CircleShape,
                        color = ChatGptSecondarySurface,
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .clickable(onClick = onShare)
                            .testTag("artifact_share_${artifact.id}"),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Filled.Share,
                                contentDescription = "Share ${artifact.filename}",
                                tint = InkPrimary,
                                modifier = Modifier.size(17.dp),
                            )
                        }
                    }
                }
            } else {
                Surface(
                    shape = CircleShape,
                    color = if (isDownloading) ChatGptSecondarySurface else ChatGptPrimary,
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable(enabled = !isDownloading, onClick = onDownload)
                        .testTag("artifact_download_${artifact.id}"),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 13.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (isDownloading) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(14.dp),
                                strokeWidth = 2.dp,
                                color = InkPrimary,
                            )
                            Text(
                                text = "Saving…",
                                style = MaterialTheme.typography.labelMedium,
                                color = InkPrimary,
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Filled.Download,
                                contentDescription = "Download ${artifact.filename}",
                                tint = ChatGptOnPrimary,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                text = "Download",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = ChatGptOnPrimary,
                            )
                        }
                    }
                }
            }
        }
    }
}

private data class Quad<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)


