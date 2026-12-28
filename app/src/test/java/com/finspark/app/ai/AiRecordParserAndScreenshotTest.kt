package com.finspark.app.ai

import android.app.Application
import android.graphics.Bitmap
import androidx.test.core.app.ApplicationProvider
import com.finspark.app.ai.image.ScreenshotFailureKind
import com.finspark.app.ai.image.ScreenshotProcessResult
import com.finspark.app.ai.image.ScreenshotProcessor
import com.finspark.app.ai.parser.AiParseResult
import com.finspark.app.ai.parser.AiRecordParser
import com.finspark.app.ai.parser.CategorySuggestion
import com.finspark.app.data.local.prefs.AiCustomRule
import com.finspark.app.domain.model.Category
import com.finspark.app.domain.model.Tag
import com.finspark.app.domain.model.TransactionType
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.time.LocalDate
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AiRecordParserAndScreenshotTest {

    private val parser = AiRecordParser()
    private val today = LocalDate.of(2026, 12, 22)

    private val activeExpenses = listOf(
        Category(1L, "餐饮", TransactionType.EXPENSE, "food", 0xFF0F766E, 1, false),
        Category(2L, "交通", TransactionType.EXPENSE, "transport", 0xFF3B82A6, 2, false),
        Category(9L, "其他", TransactionType.EXPENSE, "other_expense", 0xFF647D79, 9, false),
    )
    private val archivedExpenses = listOf(
        Category(20L, "咖啡", TransactionType.EXPENSE, "food", 0xFF0F766E, 10, true),
    )
    private val activeIncomes = listOf(
        Category(10L, "工资", TransactionType.INCOME, "salary", 0xFF059669, 1, false),
        Category(11L, "其他", TransactionType.INCOME, "other_income", 0xFF647D79, 2, false),
    )

    @Test
    fun parser_handlesThinkTagsMarkdownMultiItemsAndCategorySuggestions() {
        val rawReply = """
            <think>
            用户买了羽毛球拍 380，还有喝咖啡 28.5，另外发了工资 12800。
            </think>
            ```json
            {
              "items": [
                {
                  "type": "EXPENSE",
                  "amount": "¥380.00",
                  "categoryName": "其他",
                  "suggestedNewCategory": "运动",
                  "date": "2026-12-21",
                  "time": "18:30",
                  "note": "尤尼克斯羽毛球拍",
                  "tags": ["#羽毛球", "装备"]
                },
                {
                  "type": "EXPENSE",
                  "amount": 28.5,
                  "categoryName": "咖啡",
                  "date": "2026-12-22",
                  "note": "瑞幸生椰拿铁"
                },
                {
                  "type": "INCOME",
                  "amount": "12,800",
                  "categoryName": "工资",
                  "note": "12月薪资"
                }
              ]
            }
            ```
        """.trimIndent()

        val result = parser.parse(
            rawResponseText = rawReply,
            allExpenseCategories = activeExpenses + archivedExpenses,
            allIncomeCategories = activeIncomes,
            today = today,
        )
        assertTrue(result is AiParseResult.Success)
        val drafts = (result as AiParseResult.Success).drafts
        assertEquals(3, drafts.size)

        // Item 1: matched fallback "其他" + opt-in CreateNew("运动")
        val d1 = drafts[0]
        assertEquals(38_000L, d1.amountCents)
        assertEquals(9L, d1.categoryId)
        assertEquals(CategorySuggestion.CreateNew("运动"), d1.categorySuggestion)
        assertEquals(LocalDate.of(2026, 12, 21), d1.date)
        assertEquals(LocalTime.of(18, 30), d1.time)
        assertEquals(listOf("羽毛球", "装备"), d1.suggestedTags)

        // Item 2: matched archived "咖啡" -> fallback "其他" + RestoreArchived(咖啡)
        val d2 = drafts[1]
        assertEquals(2_850L, d2.amountCents)
        assertEquals(9L, d2.categoryId)
        assertEquals(CategorySuggestion.RestoreArchived(archivedExpenses[0]), d2.categorySuggestion)

        // Item 3: exact active INCOME match, no suggestion
        val d3 = drafts[2]
        assertEquals(TransactionType.INCOME, d3.type)
        assertEquals(1_280_000L, d3.amountCents)
        assertEquals(10L, d3.categoryId)
        assertNull(d3.categorySuggestion)
        assertEquals(today, d3.date)

        // Prompt includes existing user tags when provided
        val promptMsgs = parser.buildTextMessages(
            userText = "打车 20",
            activeExpenseCategories = activeExpenses,
            activeIncomeCategories = activeIncomes,
            today = today,
            existingTags = listOf(Tag(1L, "报销"), Tag(2L, "出差")),
        )
        assertTrue(promptMsgs.first().content.orEmpty().contains("用户当前已有标签：[报销、出差]"))
    }

    @Test
    fun parser_rejectsInvalidAmountsDosExponentsAndOverPrecision() {
        assertEquals(1L, AiRecordParser.parseAmountCentsStrict("0.01"))
        assertEquals(3_250L, AiRecordParser.parseAmountCentsStrict("¥32.50"))
        assertEquals(128_000L, AiRecordParser.parseAmountCentsStrict("1,280.00"))
        assertNull(AiRecordParser.parseAmountCentsStrict("0"))
        assertNull(AiRecordParser.parseAmountCentsStrict("-12.50"))
        assertNull(AiRecordParser.parseAmountCentsStrict("12.345"))
        assertNull(AiRecordParser.parseAmountCentsStrict("1e1000000"))
        assertNull(AiRecordParser.parseAmountCentsStrict("NaN"))
        assertNull(AiRecordParser.parseAmountCentsStrict("999999999999999"))
    }

    @Test
    fun screenshotProcessor_enforcesMathBoundsStreamingCapAndCompressesToBase64DataUri() {
        // Pure dimension math: tall receipt 1080 x 6000 -> total pixels <= 4M AND short side <= 1024
        val (tw, th) = ScreenshotProcessor.computeTargetDimensions(1080, 6000)
        assertTrue(minOf(tw, th) <= ScreenshotProcessor.MAX_SHORT_SIDE_PX)
        assertTrue(tw.toLong() * th.toLong() <= ScreenshotProcessor.MAX_TOTAL_PIXELS.toLong())

        // 4096 x 4096 targets 1024 x 1024 -> exact inSampleSize = 4 (16x RAM reduction)
        val sample = ScreenshotProcessor.computeInSampleSize(4096, 4096)
        assertEquals(4, sample)

        // Tall scrolling screenshot (1080 x 25000) downsamples during decode (inSampleSize = 2)
        val tallSample = ScreenshotProcessor.computeInSampleSize(1080, 25000)
        assertEquals(2, tallSample)

        // Streaming cap distinguishes ExceededLimit from empty stream
        val overCap = ScreenshotProcessor.readBoundedBytes(ByteArrayInputStream(ByteArray(1024)), maxBytes = 512)
        assertEquals(ScreenshotProcessor.Companion.BoundedReadResult.ExceededLimit, overCap)
        val emptyStream = ScreenshotProcessor.readBoundedBytes(ByteArrayInputStream(ByteArray(0)), maxBytes = 512)
        assertTrue(emptyStream is ScreenshotProcessor.Companion.BoundedReadResult.Success)
        assertEquals(0, (emptyStream as ScreenshotProcessor.Companion.BoundedReadResult.Success).bytes.size)

        // Robolectric end-to-end compression produces <= 1.5 MiB JPEG data URI with NO_WRAP base64
        val context = ApplicationProvider.getApplicationContext<Application>()
        val processor = ScreenshotProcessor(context.contentResolver)

        val bmp = Bitmap.createBitmap(1600, 2400, Bitmap.Config.ARGB_8888)
        val rawPng = ByteArrayOutputStream().use { baos ->
            bmp.compress(Bitmap.CompressFormat.PNG, 100, baos)
            baos.toByteArray()
        }
        bmp.recycle()

        val result = processor.processRawBytes(rawPng)
        assertTrue(result is ScreenshotProcessResult.Success)
        val ok = (result as ScreenshotProcessResult.Success).screenshot
        assertTrue(minOf(ok.width, ok.height) <= ScreenshotProcessor.MAX_SHORT_SIDE_PX)
        assertTrue(ok.width.toLong() * ok.height.toLong() <= ScreenshotProcessor.MAX_TOTAL_PIXELS.toLong())
        assertTrue(ok.sizeBytes <= ScreenshotProcessor.MAX_OUTPUT_JPEG_BYTES)
        assertTrue(ok.base64DataUri.startsWith("data:image/jpeg;base64,"))
        assertFalse(ok.base64DataUri.contains("\n"))
        assertFalse(ok.base64DataUri.contains("\r"))

        // Invalid image bytes return DECODE_FAILED cleanly
        val bad = processor.processRawBytes("not an image".toByteArray())
        assertTrue(bad is ScreenshotProcessResult.Failure)
        assertEquals(ScreenshotFailureKind.DECODE_FAILED, (bad as ScreenshotProcessResult.Failure).kind)
    }

    @Test
    fun prompts_includeOnlyEnabledCustomRules() {
        val rules = listOf(
            AiCustomRule(id = "1", content = "吃饭的支出截图备注固定写「午饭」", enabled = true),
            AiCustomRule(id = "2", content = "这条已禁用不要出现", enabled = false),
        )

        val textMsgs = parser.buildTextMessages(
            userText = "牛肉面 28",
            activeExpenseCategories = activeExpenses,
            activeIncomeCategories = activeIncomes,
            today = today,
            existingTags = listOf(Tag(1L, "午餐")),
            customRules = rules,
        )
        val textSystem = textMsgs.first().content.orEmpty()
        assertTrue(textSystem.contains("吃饭的支出截图备注固定写「午饭」"))
        assertFalse(textSystem.contains("这条已禁用不要出现"))

        val imageMsgs = parser.buildImageMessages(
            imageDataUri = "data:image/jpeg;base64,AAAA",
            optionalHint = "",
            activeExpenseCategories = activeExpenses,
            activeIncomeCategories = activeIncomes,
            today = today,
            customRules = rules,
        )
        val imageSystem = imageMsgs.first().content.orEmpty()
        assertTrue(imageSystem.contains("吃饭的支出截图备注固定写「午饭」"))
        assertFalse(imageSystem.contains("这条已禁用不要出现"))
    }
}
