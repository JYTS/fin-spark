package com.finspark.app.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownParserTest {

    @Test
    fun parseBlocks_handlesHeadingsListsQuotesTablesCodeBlocksAndDividers() {
        val md = """
            # 本月消费简报
            本月总支出 **¥3,250.00**，整体控制良好。

            ## 分类明细
            | 分类 | 金额 | 占比 |
            | :--- | :---: | ---: |
            | 餐饮 | ¥1,200.00 | 36.9% |
            | 交通 | ¥450.00 | 13.8% |

            > 提醒：瑞幸咖啡高频出现 6 次。

            - 保持当前节奏
              - 优先复用 `#咖啡` 标签
            1. 核查固定订阅
            2. 设定下月餐饮预算

            ---

            ```json
            {"status": "ok"}
            ```
        """.trimIndent()

        val blocks = FinSparkMarkdownParser.parseBlocks(md)
        assertTrue(blocks[0] is MarkdownBlock.Heading)
        assertEquals(1, (blocks[0] as MarkdownBlock.Heading).level)
        assertEquals("本月消费简报", (blocks[0] as MarkdownBlock.Heading).text)

        assertTrue(blocks[1] is MarkdownBlock.Paragraph)
        assertTrue(blocks[2] is MarkdownBlock.Heading)
        assertEquals(2, (blocks[2] as MarkdownBlock.Heading).level)

        val table = blocks[3] as MarkdownBlock.Table
        assertEquals(listOf("分类", "金额", "占比"), table.headers)
        assertEquals(2, table.rows.size)
        assertEquals(listOf("餐饮", "¥1,200.00", "36.9%"), table.rows[0])

        val quote = blocks[4] as MarkdownBlock.BlockQuote
        assertEquals(listOf("提醒：瑞幸咖啡高频出现 6 次。"), quote.lines)

        val b1 = blocks[5] as MarkdownBlock.BulletItem
        assertEquals(0, b1.indentLevel)
        val b2 = blocks[6] as MarkdownBlock.BulletItem
        assertEquals(1, b2.indentLevel)

        val o1 = blocks[7] as MarkdownBlock.OrderedItem
        assertEquals("1.", o1.marker)
        val o2 = blocks[8] as MarkdownBlock.OrderedItem
        assertEquals("2.", o2.marker)

        assertEquals(MarkdownBlock.Divider, blocks[9])

        val code = blocks[10] as MarkdownBlock.CodeBlock
        assertEquals("json", code.language)
        assertEquals("""{"status": "ok"}""", code.code)
    }

    @Test
    fun parseInline_handlesBoldItalicCodeStrikeLinksAndMalformedMarkersSafely() {
        val tokens = FinSparkMarkdownParser.parseInline(
            "共花费 **¥128.50**（*含配送*，~~原价 150~~），标签 `#咖啡`，算式 3 * 4，未闭合 **保留原样",
        )
        assertTrue(tokens.any { it == InlineToken.Bold("¥128.50") })
        assertTrue(tokens.any { it == InlineToken.Italic("含配送") })
        assertTrue(tokens.any { it == InlineToken.Strike("原价 150") })
        assertTrue(tokens.any { it == InlineToken.Code("#咖啡") })
        // Spaces around `*` must NOT trigger accidental italics; unclosed `**` degrades gracefully
        val joined = tokens.joinToString("") { token ->
            when (token) {
                is InlineToken.Plain -> token.text
                is InlineToken.Bold -> token.text
                is InlineToken.Italic -> token.text
                is InlineToken.BoldItalic -> token.text
                is InlineToken.Strike -> token.text
                is InlineToken.Code -> token.text
            }
        }
        assertTrue(joined.contains("3 * 4"))
        assertTrue(joined.contains("**保留原样"))
    }

    @Test
    fun parseBlocks_doesNotMisparsePipeParagraphFollowedByDividerAsTable() {
        val md = """
            收入 | 支出说明
            ---
            下一段正文
        """.trimIndent()

        val blocks = FinSparkMarkdownParser.parseBlocks(md)
        assertEquals(3, blocks.size)
        assertTrue(blocks[0] is MarkdownBlock.Paragraph)
        assertEquals("收入 | 支出说明", (blocks[0] as MarkdownBlock.Paragraph).text)
        assertEquals(MarkdownBlock.Divider, blocks[1])
        assertTrue(blocks[2] is MarkdownBlock.Paragraph)
    }
}
