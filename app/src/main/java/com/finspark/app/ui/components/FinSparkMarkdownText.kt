package com.finspark.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.finspark.app.ui.theme.FinSparkDesign
import com.finspark.app.ui.theme.tabularNums

internal sealed interface MarkdownBlock {
    data class Heading(val level: Int, val text: String) : MarkdownBlock
    data class Paragraph(val text: String) : MarkdownBlock
    data class BulletItem(val text: String, val indentLevel: Int = 0) : MarkdownBlock
    data class OrderedItem(val marker: String, val text: String, val indentLevel: Int = 0) : MarkdownBlock
    data class BlockQuote(val lines: List<String>) : MarkdownBlock
    data class CodeBlock(val language: String?, val code: String) : MarkdownBlock
    data class Table(val headers: List<String>, val rows: List<List<String>>) : MarkdownBlock
    data object Divider : MarkdownBlock
}

internal sealed interface InlineToken {
    data class Plain(val text: String) : InlineToken
    data class Bold(val text: String) : InlineToken
    data class Italic(val text: String) : InlineToken
    data class BoldItalic(val text: String) : InlineToken
    data class Strike(val text: String) : InlineToken
    data class Code(val text: String) : InlineToken
}

/**
 * Pure-Kotlin resilient Markdown parser tailored for LLM chat responses and financial reports.
 * Supports headings, paragraphs, bold/italic/strikethrough/inline code, nested bullet & ordered lists,
 * blockquotes, fenced code blocks, GFM tables, and horizontal rules without crashing on malformed input.
 */
internal object FinSparkMarkdownParser {

    private val HEADING_REGEX = Regex("^(#{1,4})\\s+(.+)$")
    private val ORDERED_REGEX = Regex("^(\\s*)(\\d+\\.)\\s+(.+)$")
    private val BULLET_REGEX = Regex("^(\\s*)[-*•]\\s+(.+)$")
    private val DIVIDER_REGEX = Regex("^([-*_]\\s*){3,}$")
    private val TABLE_SEP_CELL_REGEX = Regex("^:?-{2,}:?$")

    fun parseBlocks(raw: String): List<MarkdownBlock> {
        val lines = raw.replace("\r\n", "\n").replace('\r', '\n').lines()
        val blocks = mutableListOf<MarkdownBlock>()
        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            val trimmed = line.trim()

            if (trimmed.isEmpty()) {
                i++
                continue
            }

            // 1. Fenced code block ```
            if (trimmed.startsWith("```")) {
                val lang = trimmed.removePrefix("```").trim().ifEmpty { null }
                val codeLines = mutableListOf<String>()
                i++
                while (i < lines.size && !lines[i].trim().startsWith("```")) {
                    codeLines.add(lines[i])
                    i++
                }
                if (i < lines.size) i++ // consume closing fence
                blocks.add(MarkdownBlock.CodeBlock(language = lang, code = codeLines.joinToString("\n")))
                continue
            }

            // 2. Horizontal divider
            if (DIVIDER_REGEX.matches(trimmed)) {
                blocks.add(MarkdownBlock.Divider)
                i++
                continue
            }

            // 3. Heading # .. ####
            val headingMatch = HEADING_REGEX.matchEntire(trimmed)
            if (headingMatch != null) {
                blocks.add(
                    MarkdownBlock.Heading(
                        level = headingMatch.groupValues[1].length,
                        text = headingMatch.groupValues[2].trim(),
                    ),
                )
                i++
                continue
            }

            // 4. GFM Table (header row + separator row)
            if (trimmed.contains('|') && i + 1 < lines.size && isTableSeparatorLine(trimmed, lines[i + 1])) {
                val headers = splitTableRow(trimmed)
                i += 2
                val rows = mutableListOf<List<String>>()
                while (i < lines.size) {
                    val rowTrimmed = lines[i].trim()
                    if (rowTrimmed.isEmpty() || !rowTrimmed.contains('|')) break
                    val cells = splitTableRow(rowTrimmed)
                    val normalized = List(headers.size) { col -> cells.getOrElse(col) { "" } }
                    rows.add(normalized)
                    i++
                }
                if (headers.isNotEmpty()) {
                    blocks.add(MarkdownBlock.Table(headers = headers, rows = rows))
                    continue
                }
            }

            // 5. Blockquote (> ...)
            if (trimmed.startsWith(">")) {
                val quoteLines = mutableListOf<String>()
                while (i < lines.size && lines[i].trim().startsWith(">")) {
                    quoteLines.add(lines[i].trim().removePrefix(">").trim())
                    i++
                }
                blocks.add(MarkdownBlock.BlockQuote(quoteLines))
                continue
            }

            // 6. Ordered list item
            val orderedMatch = ORDERED_REGEX.matchEntire(line)
            if (orderedMatch != null) {
                val indent = (orderedMatch.groupValues[1].length / 2).coerceAtMost(3)
                blocks.add(
                    MarkdownBlock.OrderedItem(
                        marker = orderedMatch.groupValues[2],
                        text = orderedMatch.groupValues[3].trim(),
                        indentLevel = indent,
                    ),
                )
                i++
                continue
            }

            // 7. Bullet list item
            val bulletMatch = BULLET_REGEX.matchEntire(line)
            if (bulletMatch != null) {
                val indent = (bulletMatch.groupValues[1].length / 2).coerceAtMost(3)
                blocks.add(
                    MarkdownBlock.BulletItem(
                        text = bulletMatch.groupValues[2].trim(),
                        indentLevel = indent,
                    ),
                )
                i++
                continue
            }

            // 8. Paragraph (coalesce contiguous plain lines)
            val paraLines = mutableListOf(trimmed)
            i++
            while (i < lines.size) {
                val next = lines[i]
                val nextTrimmed = next.trim()
                if (nextTrimmed.isEmpty() ||
                    nextTrimmed.startsWith("```") ||
                    nextTrimmed.startsWith(">") ||
                    DIVIDER_REGEX.matches(nextTrimmed) ||
                    HEADING_REGEX.matches(nextTrimmed) ||
                    ORDERED_REGEX.matches(next) ||
                    BULLET_REGEX.matches(next) ||
                    (nextTrimmed.contains('|') && i + 1 < lines.size && isTableSeparatorLine(nextTrimmed, lines[i + 1]))
                ) {
                    break
                }
                paraLines.add(nextTrimmed)
                i++
            }
            blocks.add(MarkdownBlock.Paragraph(paraLines.joinToString("\n")))
        }
        return blocks
    }

    fun parseInline(text: String): List<InlineToken> {
        if (text.isEmpty()) return emptyList()
        val tokens = mutableListOf<InlineToken>()
        val plain = StringBuilder()
        var i = 0

        fun flushPlain() {
            if (plain.isNotEmpty()) {
                tokens.add(InlineToken.Plain(plain.toString()))
                plain.clear()
            }
        }

        while (i < text.length) {
            when {
                // Inline code `...`
                text[i] == '`' -> {
                    val end = text.indexOf('`', i + 1)
                    if (end > i + 1) {
                        flushPlain()
                        tokens.add(InlineToken.Code(text.substring(i + 1, end)))
                        i = end + 1
                    } else {
                        plain.append(text[i])
                        i++
                    }
                }
                // Bold + italic ***...***
                text.startsWith("***", i) -> {
                    val end = text.indexOf("***", i + 3)
                    if (end > i + 3) {
                        flushPlain()
                        tokens.add(InlineToken.BoldItalic(text.substring(i + 3, end)))
                        i = end + 3
                    } else {
                        plain.append("***")
                        i += 3
                    }
                }
                // Bold **...** or __...__
                text.startsWith("**", i) || text.startsWith("__", i) -> {
                    val delim = text.substring(i, i + 2)
                    val end = text.indexOf(delim, i + 2)
                    if (end > i + 2) {
                        flushPlain()
                        tokens.add(InlineToken.Bold(text.substring(i + 2, end)))
                        i = end + 2
                    } else {
                        plain.append(delim)
                        i += 2
                    }
                }
                // Strikethrough ~~...~~
                text.startsWith("~~", i) -> {
                    val end = text.indexOf("~~", i + 2)
                    if (end > i + 2) {
                        flushPlain()
                        tokens.add(InlineToken.Strike(text.substring(i + 2, end)))
                        i = end + 2
                    } else {
                        plain.append("~~")
                        i += 2
                    }
                }
                // Italic *...* (only when not surrounded by spaces like `3 * 4`)
                text[i] == '*' && i + 1 < text.length && !text[i + 1].isWhitespace() -> {
                    val end = text.indexOf('*', i + 1)
                    if (end > i + 1 && !text[end - 1].isWhitespace()) {
                        flushPlain()
                        tokens.add(InlineToken.Italic(text.substring(i + 1, end)))
                        i = end + 1
                    } else {
                        plain.append('*')
                        i++
                    }
                }
                // Markdown link [label](url) -> render clean label
                text[i] == '[' -> {
                    val closeBracket = text.indexOf(']', i + 1)
                    if (closeBracket > i + 1 && closeBracket + 1 < text.length && text[closeBracket + 1] == '(') {
                        val closeParen = text.indexOf(')', closeBracket + 2)
                        if (closeParen > closeBracket + 2) {
                            flushPlain()
                            tokens.add(InlineToken.Bold(text.substring(i + 1, closeBracket)))
                            i = closeParen + 1
                            continue
                        }
                    }
                    plain.append('[')
                    i++
                }
                else -> {
                    plain.append(text[i])
                    i++
                }
            }
        }
        flushPlain()
        return tokens
    }

    private fun isTableSeparatorLine(headerLine: String, rawLine: String): Boolean {
        val trimmed = rawLine.trim()
        if (!trimmed.contains('|')) return false
        val headerCols = splitTableRow(headerLine).size
        val sepCells = splitTableRow(trimmed)
        return headerCols >= 2 &&
            sepCells.size == headerCols &&
            sepCells.all { TABLE_SEP_CELL_REGEX.matches(it) }
    }

    private fun splitTableRow(trimmedLine: String): List<String> {
        val body = trimmedLine.removePrefix("|").removeSuffix("|")
        if (body.isBlank()) return emptyList()
        return body.split('|').map { it.trim() }
    }
}

@Composable
private fun rememberInlineAnnotated(
    text: String,
    codeBg: Color,
    codeFg: Color,
    boldColor: Color,
): AnnotatedString = remember(text, codeBg, codeFg, boldColor) {
    buildInlineAnnotatedString(
        text = text,
        codeBg = codeBg,
        codeFg = codeFg,
        boldColor = boldColor,
    )
}

@Composable
fun FinSparkMarkdownText(
    markdown: String,
    modifier: Modifier = Modifier,
    textColor: Color = MaterialTheme.colorScheme.onSurface,
    baseTextStyle: TextStyle = MaterialTheme.typography.bodyMedium,
) {
    val blocks = remember(markdown) { FinSparkMarkdownParser.parseBlocks(markdown) }
    val primaryColor = MaterialTheme.colorScheme.primary
    val secondaryText = MaterialTheme.colorScheme.onSurfaceVariant
    val codeBg = MaterialTheme.colorScheme.surfaceVariant
    val codeFg = MaterialTheme.colorScheme.primary
    val dividerColor = MaterialTheme.colorScheme.outlineVariant

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        blocks.forEach { block ->
            when (block) {
                is MarkdownBlock.Heading -> {
                    val headingStyle = when (block.level) {
                        1 -> MaterialTheme.typography.titleMedium
                        2 -> MaterialTheme.typography.titleSmall
                        else -> MaterialTheme.typography.labelLarge
                    }
                    Text(
                        text = rememberInlineAnnotated(
                            text = block.text,
                            codeBg = codeBg,
                            codeFg = codeFg,
                            boldColor = primaryColor,
                        ),
                        style = headingStyle.tabularNums(),
                        fontWeight = FontWeight.Bold,
                        color = if (block.level <= 2) primaryColor else textColor,
                        modifier = Modifier.padding(top = if (block.level <= 2) 4.dp else 2.dp),
                    )
                }

                is MarkdownBlock.Paragraph -> {
                    Text(
                        text = rememberInlineAnnotated(
                            text = block.text,
                            codeBg = codeBg,
                            codeFg = codeFg,
                            boldColor = textColor,
                        ),
                        style = baseTextStyle.tabularNums(),
                        color = textColor,
                    )
                }

                is MarkdownBlock.BulletItem -> {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = (block.indentLevel * 12).dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = if (block.indentLevel == 0) "•" else "◦",
                            style = baseTextStyle,
                            fontWeight = FontWeight.Bold,
                            color = primaryColor,
                        )
                        Text(
                            text = rememberInlineAnnotated(
                                text = block.text,
                                codeBg = codeBg,
                                codeFg = codeFg,
                                boldColor = textColor,
                            ),
                            style = baseTextStyle.tabularNums(),
                            color = textColor,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                is MarkdownBlock.OrderedItem -> {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = (block.indentLevel * 12).dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = block.marker,
                            style = baseTextStyle.tabularNums(),
                            fontWeight = FontWeight.SemiBold,
                            color = primaryColor,
                        )
                        Text(
                            text = rememberInlineAnnotated(
                                text = block.text,
                                codeBg = codeBg,
                                codeFg = codeFg,
                                boldColor = textColor,
                            ),
                            style = baseTextStyle.tabularNums(),
                            color = textColor,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                is MarkdownBlock.BlockQuote -> {
                    Surface(
                        shape = RoundedCornerShape(FinSparkDesign.ControlCorner),
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(IntrinsicSize.Min),
                        ) {
                            Box(
                                modifier = Modifier
                                    .width(3.dp)
                                    .fillMaxHeight()
                                    .background(primaryColor),
                            )
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                block.lines.forEach { qLine ->
                                    Text(
                                        text = rememberInlineAnnotated(
                                            text = qLine,
                                            codeBg = codeBg,
                                            codeFg = codeFg,
                                            boldColor = textColor,
                                        ),
                                        style = MaterialTheme.typography.bodySmall.tabularNums(),
                                        color = secondaryText,
                                    )
                                }
                            }
                        }
                    }
                }

                is MarkdownBlock.CodeBlock -> {
                    Surface(
                        shape = RoundedCornerShape(FinSparkDesign.ControlCorner),
                        color = codeBg,
                        border = BorderStroke(FinSparkDesign.BorderWidth, dividerColor),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = block.code,
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            color = textColor,
                            modifier = Modifier
                                .horizontalScroll(rememberScrollState())
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                        )
                    }
                }

                is MarkdownBlock.Table -> {
                    val colCount = block.headers.size
                    val colWidthsDp = remember(block) {
                        List(colCount) { col ->
                            val maxWeightedLen = buildList {
                                add(block.headers[col])
                                block.rows.forEach { add(it.getOrElse(col) { "" }) }
                            }.maxOfOrNull { cell ->
                                cell.sumOf { ch -> if (ch.code > 0x7F) 2 else 1 }
                            } ?: 4
                            (maxWeightedLen * 8 + 20).coerceIn(72, 168).dp
                        }
                    }
                    Surface(
                        shape = RoundedCornerShape(FinSparkDesign.ControlCorner),
                        color = MaterialTheme.colorScheme.background,
                        border = BorderStroke(FinSparkDesign.BorderWidth, dividerColor),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(FinSparkDesign.ControlCorner)),
                    ) {
                        Column(
                            modifier = Modifier
                                .horizontalScroll(rememberScrollState())
                                .width(IntrinsicSize.Max),
                        ) {
                            // Header row
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f))
                                    .padding(horizontal = 8.dp, vertical = 7.dp),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                block.headers.forEachIndexed { colIdx, header ->
                                    Text(
                                        text = rememberInlineAnnotated(
                                            text = header,
                                            codeBg = codeBg,
                                            codeFg = codeFg,
                                            boldColor = textColor,
                                        ),
                                        style = MaterialTheme.typography.labelMedium.tabularNums(),
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                        modifier = Modifier.width(colWidthsDp[colIdx]),
                                    )
                                }
                            }
                            block.rows.forEachIndexed { rowIdx, cells ->
                                HorizontalDivider(
                                    modifier = Modifier.fillMaxWidth(),
                                    thickness = FinSparkDesign.BorderWidth,
                                    color = dividerColor,
                                )
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(
                                            if (rowIdx % 2 == 1) {
                                                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
                                            } else {
                                                Color.Transparent
                                            },
                                        )
                                        .padding(horizontal = 8.dp, vertical = 6.dp),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    cells.forEachIndexed { colIdx, cell ->
                                        Text(
                                            text = rememberInlineAnnotated(
                                                text = cell,
                                                codeBg = codeBg,
                                                codeFg = codeFg,
                                                boldColor = textColor,
                                            ),
                                            style = MaterialTheme.typography.bodySmall.tabularNums(),
                                            color = textColor,
                                            modifier = Modifier.width(colWidthsDp[colIdx]),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                MarkdownBlock.Divider -> {
                    HorizontalDivider(
                        thickness = FinSparkDesign.BorderWidth,
                        color = dividerColor,
                        modifier = Modifier.padding(vertical = 2.dp),
                    )
                }
            }
        }
    }
}

private fun buildInlineAnnotatedString(
    text: String,
    codeBg: Color,
    codeFg: Color,
    boldColor: Color,
): AnnotatedString = buildAnnotatedString {
    val tokens = FinSparkMarkdownParser.parseInline(text)
    tokens.forEach { token ->
        when (token) {
            is InlineToken.Plain -> append(token.text)
            is InlineToken.Bold -> {
                pushStyle(SpanStyle(fontWeight = FontWeight.Bold, color = boldColor))
                append(token.text)
                pop()
            }
            is InlineToken.Italic -> {
                pushStyle(SpanStyle(fontStyle = FontStyle.Italic))
                append(token.text)
                pop()
            }
            is InlineToken.BoldItalic -> {
                pushStyle(SpanStyle(fontWeight = FontWeight.Bold, fontStyle = FontStyle.Italic, color = boldColor))
                append(token.text)
                pop()
            }
            is InlineToken.Strike -> {
                pushStyle(SpanStyle(textDecoration = TextDecoration.LineThrough))
                append(token.text)
                pop()
            }
            is InlineToken.Code -> {
                pushStyle(
                    SpanStyle(
                        fontFamily = FontFamily.Monospace,
                        background = codeBg,
                        color = codeFg,
                        fontWeight = FontWeight.Medium,
                    ),
                )
                append(" ${token.text} ")
                pop()
            }
        }
    }
}
