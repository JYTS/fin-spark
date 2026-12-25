package com.finspark.app.domain.calculator

import com.finspark.app.domain.model.Category
import com.finspark.app.domain.model.LedgerTransaction
import com.finspark.app.domain.model.TransactionSource
import com.finspark.app.domain.model.TransactionType
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeHeroCalculatorTest {

    private val zoneId = ZoneId.of("Asia/Shanghai")

    private fun expenseCat(id: Long, name: String, iconKey: String = "other_expense") = Category(
        id = id,
        name = name,
        type = TransactionType.EXPENSE,
        iconKey = iconKey,
        colorArgb = 0xFF0D7A6F,
        sortOrder = id.toInt(),
        isArchived = false,
    )

    private fun incomeCat(id: Long, name: String, iconKey: String = "salary") = Category(
        id = id,
        name = name,
        type = TransactionType.INCOME,
        iconKey = iconKey,
        colorArgb = 0xFF059669,
        sortOrder = id.toInt(),
        isArchived = false,
    )

    private fun tx(
        id: Long,
        date: LocalDate,
        type: TransactionType,
        amountCents: Long,
        category: Category,
    ): LedgerTransaction {
        val ts = date.atTime(12, 0).atZone(zoneId).toInstant().toEpochMilli()
        return LedgerTransaction(
            id = id,
            amountCents = amountCents,
            type = type,
            category = category,
            note = "",
            occurredAt = ts,
            createdAt = ts,
            updatedAt = ts,
            source = TransactionSource.MANUAL,
            rawContent = null,
            externalId = null,
            tags = emptyList(),
        )
    }

    @Test
    fun emptyMonth_returnsZeroedSummaryAndEmptySlices() {
        val month = YearMonth.of(2026, 12)
        val summary = LedgerPeriodCalculator.buildMonthSummary(month, emptyList(), zoneId)
        val hero = HomeHeroCalculator.build(summary, today = LocalDate.of(2026, 12, 26))

        assertEquals(0, hero.expenseTransactionCount)
        assertTrue(hero.topCategorySlices.isEmpty())
        assertEquals(0, hero.activeExpenseDays)
        assertEquals(26, hero.elapsedDaysInMonth)
        assertEquals(0L, hero.dailyAverageExpenseCents)
        assertNull(hero.peakExpenseDay)
        assertEquals(0L, hero.peakExpenseCents)
        assertEquals(31, hero.heatmapLevelByDay.size)
        assertTrue(hero.heatmapLevelByDay.values.all { it == 0 })
    }

    @Test
    fun moreThanFourCategories_mergesRemainingIntoOtherAndIgnoresIncome() {
        val month = YearMonth.of(2026, 11)
        val food = expenseCat(1, "餐饮", "food")
        val shopping = expenseCat(2, "购物", "shopping")
        val transport = expenseCat(3, "交通", "transport")
        val funCat = expenseCat(4, "娱乐", "entertainment")
        val pets = expenseCat(5, "宠物", "pets")
        val study = expenseCat(6, "学习", "study")
        val salary = incomeCat(10, "工资")

        val txs = listOf(
            tx(1, LocalDate.of(2026, 11, 2), TransactionType.EXPENSE, 40_000L, food),
            tx(2, LocalDate.of(2026, 11, 5), TransactionType.EXPENSE, 25_000L, shopping),
            tx(3, LocalDate.of(2026, 11, 6), TransactionType.EXPENSE, 15_000L, transport),
            tx(4, LocalDate.of(2026, 11, 8), TransactionType.EXPENSE, 10_000L, funCat),
            tx(5, LocalDate.of(2026, 11, 9), TransactionType.EXPENSE, 6_000L, pets),
            tx(6, LocalDate.of(2026, 11, 10), TransactionType.EXPENSE, 4_000L, study),
            tx(7, LocalDate.of(2026, 11, 15), TransactionType.INCOME, 1_000_000L, salary),
        )
        val summary = LedgerPeriodCalculator.buildMonthSummary(month, txs, zoneId)
        val hero = HomeHeroCalculator.build(summary, today = LocalDate.of(2026, 12, 26))

        assertEquals(6, hero.expenseTransactionCount)
        assertEquals(5, hero.topCategorySlices.size)
        assertEquals("餐饮", hero.topCategorySlices[0].name)
        assertEquals(400, hero.topCategorySlices[0].sharePermille)
        assertEquals("其他", hero.topCategorySlices[4].name)
        assertNull(hero.topCategorySlices[4].categoryId)
        assertEquals(10_000L, hero.topCategorySlices[4].amountCents)
        assertEquals(100, hero.topCategorySlices[4].sharePermille)
        assertEquals(30, hero.elapsedDaysInMonth)
        assertEquals(100_000L / 30L, hero.dailyAverageExpenseCents)
    }

    @Test
    fun singleExpenseDay_getsLevelTwoAndPeakDay() {
        val month = YearMonth.of(2026, 12)
        val food = expenseCat(1, "餐饮", "food")
        val txs = listOf(
            tx(1, LocalDate.of(2026, 12, 10), TransactionType.EXPENSE, 5_000L, food),
        )
        val summary = LedgerPeriodCalculator.buildMonthSummary(month, txs, zoneId)
        val hero = HomeHeroCalculator.build(summary, today = LocalDate.of(2026, 12, 26))

        assertEquals(1, hero.activeExpenseDays)
        assertEquals(10, hero.peakExpenseDay)
        assertEquals(5_000L, hero.peakExpenseCents)
        assertEquals(2, hero.heatmapLevelByDay[10])
        assertEquals(0, hero.heatmapLevelByDay[9])
        assertEquals(0, hero.heatmapLevelByDay[31])
    }

    @Test
    fun multipleExpenseDays_computesDynamicLevelsAndFutureMonthElapsedZero() {
        val month = YearMonth.of(2026, 12)
        val food = expenseCat(1, "餐饮", "food")
        val txs = listOf(
            tx(1, LocalDate.of(2026, 12, 1), TransactionType.EXPENSE, 1_000L, food),
            tx(2, LocalDate.of(2026, 12, 2), TransactionType.EXPENSE, 5_000L, food),
            tx(3, LocalDate.of(2026, 12, 3), TransactionType.EXPENSE, 10_000L, food),
            tx(4, LocalDate.of(2026, 12, 4), TransactionType.EXPENSE, 20_000L, food),
            tx(5, LocalDate.of(2026, 12, 10), TransactionType.EXPENSE, 20_000L, food),
        )
        val summary = LedgerPeriodCalculator.buildMonthSummary(month, txs, zoneId)
        val hero = HomeHeroCalculator.build(summary, today = LocalDate.of(2026, 12, 10))

        // Total = 56_000, elapsed = 10, avg = 5_600
        assertEquals(10, hero.elapsedDaysInMonth)
        assertEquals(5_600L, hero.dailyAverageExpenseCents)
        assertEquals(1, hero.heatmapLevelByDay[1]) // 17% < 65%
        assertEquals(2, hero.heatmapLevelByDay[2]) // 89% < 130%
        assertEquals(3, hero.heatmapLevelByDay[3]) // 178% < 210%
        assertEquals(4, hero.heatmapLevelByDay[4]) // 357% >= 210%
        assertEquals(10, hero.peakExpenseDay) // tie -> later day wins

        val futureHero = HomeHeroCalculator.build(summary, today = LocalDate.of(2026, 11, 15))
        assertEquals(0, futureHero.elapsedDaysInMonth)
        assertEquals(0, futureHero.activeExpenseDays)
        assertNull(futureHero.peakExpenseDay)
        assertEquals(0L, futureHero.dailyAverageExpenseCents)
        assertTrue(futureHero.heatmapLevelByDay.values.all { it == 0 })
    }

    @Test
    fun currentMonthWithFutureDatedTransaction_excludesFutureDayFromActiveDaysAndPeak() {
        val month = YearMonth.of(2026, 12)
        val food = expenseCat(1, "餐饮", "food")
        val txs = listOf(
            tx(1, LocalDate.of(2026, 12, 5), TransactionType.EXPENSE, 5_000L, food),
            tx(2, LocalDate.of(2026, 12, 28), TransactionType.EXPENSE, 99_000L, food),
        )
        val summary = LedgerPeriodCalculator.buildMonthSummary(month, txs, zoneId)
        val hero = HomeHeroCalculator.build(summary, today = LocalDate.of(2026, 12, 10))

        assertEquals(10, hero.elapsedDaysInMonth)
        assertEquals(1, hero.activeExpenseDays)
        assertEquals(5, hero.peakExpenseDay)
        assertEquals(5_000L, hero.peakExpenseCents)
        assertEquals(500L, hero.dailyAverageExpenseCents)
        assertEquals(0, hero.heatmapLevelByDay[28])
        assertEquals(2, hero.heatmapLevelByDay[5])
    }
}
