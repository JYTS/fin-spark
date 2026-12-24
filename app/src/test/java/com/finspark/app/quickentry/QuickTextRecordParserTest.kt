package com.finspark.app.quickentry

import com.finspark.app.domain.model.Category
import com.finspark.app.domain.model.TransactionType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class QuickTextRecordParserTest {

    private val parser = QuickTextRecordParser()

    private val expenseCats = listOf(
        Category(1L, "餐饮", TransactionType.EXPENSE, "food", 0xFF0F766E, 1, false),
        Category(2L, "交通", TransactionType.EXPENSE, "transport", 0xFF0F766E, 2, false),
        Category(3L, "购物", TransactionType.EXPENSE, "shopping", 0xFF0F766E, 3, false),
        Category(4L, "日用", TransactionType.EXPENSE, "daily", 0xFF0F766E, 4, false),
        Category(5L, "其他", TransactionType.EXPENSE, "other", 0xFF64748B, 9, false),
    )

    private val incomeCats = listOf(
        Category(10L, "工资", TransactionType.INCOME, "salary", 0xFF059669, 1, false),
        Category(11L, "退款", TransactionType.INCOME, "refund", 0xFF059669, 2, false),
        Category(12L, "红包", TransactionType.INCOME, "redpacket", 0xFF059669, 3, false),
        Category(13L, "其他", TransactionType.INCOME, "other_income", 0xFF64748B, 9, false),
    )

    @Test
    fun `parses common expense shorthand accurately in Long cents`() {
        val c1 = parser.parse("美团午饭32.5", expenseCats, incomeCats)
        assertNotNull(c1)
        assertEquals(3250L, c1!!.amountCents)
        assertEquals(TransactionType.EXPENSE, c1.type)
        assertEquals(1L, c1.suggestedCategoryId)
        assertEquals("美团午饭", c1.note)

        val c2 = parser.parse("32.55 瑞幸咖啡", expenseCats, incomeCats)
        assertNotNull(c2)
        assertEquals(3255L, c2!!.amountCents)
        assertEquals(1L, c2.suggestedCategoryId)
        assertEquals("瑞幸咖啡", c2.note)

        val c3 = parser.parse("打车 ¥25 元", expenseCats, incomeCats)
        assertNotNull(c3)
        assertEquals(2500L, c3!!.amountCents)
        assertEquals(2L, c3.suggestedCategoryId)
        assertEquals("打车", c3.note)
    }

    @Test
    fun `parses income shorthand via keyword or explicit plus`() {
        val salary = parser.parse("工资+8000", expenseCats, incomeCats)
        assertNotNull(salary)
        assertEquals(800_000L, salary!!.amountCents)
        assertEquals(TransactionType.INCOME, salary.type)
        assertEquals(10L, salary.suggestedCategoryId)

        val refund = parser.parse("退款 45.2 淘宝", expenseCats, incomeCats)
        assertNotNull(refund)
        assertEquals(4520L, refund!!.amountCents)
        assertEquals(TransactionType.INCOME, refund.type)
        assertEquals(11L, refund.suggestedCategoryId)

        val plusOnly = parser.parse("+120 朋友转账", expenseCats, incomeCats)
        assertNotNull(plusOnly)
        assertEquals(12_000L, plusOnly!!.amountCents)
        assertEquals(TransactionType.INCOME, plusOnly.type)
    }

    @Test
    fun `masks brand numbers so 12306 and 7-11 do not corrupt amount extraction`() {
        val train = parser.parse("12306高铁票245", expenseCats, incomeCats)
        assertNotNull(train)
        assertEquals(24_500L, train!!.amountCents)
        assertEquals(2L, train.suggestedCategoryId)
        assertEquals("12306高铁票", train.note)

        val store = parser.parse("7-11面包12.5", expenseCats, incomeCats)
        assertNotNull(store)
        assertEquals(1250L, store!!.amountCents)
        assertEquals(1L, store.suggestedCategoryId)
        assertEquals("7-11面包", store.note)

        val storeCompact = parser.parse("711矿泉水3", expenseCats, incomeCats)
        assertNotNull(storeCompact)
        assertEquals(300L, storeCompact!!.amountCents)
    }

    @Test
    fun `rejects multi-amount, past dates, blank, and zero inputs for safety`() {
        assertNull(parser.parse("", expenseCats, incomeCats))
        assertNull(parser.parse("   ", expenseCats, incomeCats))
        assertNull(parser.parse("午饭32，打车18", expenseCats, incomeCats))
        assertNull(parser.parse("昨天晚饭45", expenseCats, incomeCats))
        assertNull(parser.parse("前天打车20", expenseCats, incomeCats))
        assertNull(parser.parse("上周奶茶18", expenseCats, incomeCats))
        assertNull(parser.parse("12月24日午饭32.5", expenseCats, incomeCats))
        assertNull(parser.parse("2026-12-24午饭32.5", expenseCats, incomeCats))
        assertNull(parser.parse("午饭0", expenseCats, incomeCats))
        assertNull(parser.parse("今天吃饭了没记账", expenseCats, incomeCats))
    }
}
