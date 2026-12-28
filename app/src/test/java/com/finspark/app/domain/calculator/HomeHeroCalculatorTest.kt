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
    fun tinyCategoriesBelowFivePercent_mergeIntoSingleOtherSlice() {
        val month = YearMonth.of(2026, 12)
        val medical = expenseCat(1, "医疗", "medical")
        val shopping = expenseCat(2, "购物", "shopping")
        val funCat = expenseCat(3, "娱乐", "entertainment")
        val food = expenseCat(4, "餐饮", "food")
        val transport = expenseCat(5, "交通", "transport")

        val txs = listOf(
            tx(1, LocalDate.of(2026, 12, 25), TransactionType.EXPENSE, 892_000L, medical),
            tx(2, LocalDate.of(2026, 12, 25), TransactionType.EXPENSE, 15_800L, shopping),
            tx(3, LocalDate.of(2026, 12, 25), TransactionType.EXPENSE, 8_500L, funCat),
            tx(4, LocalDate.of(2026, 12, 25), TransactionType.EXPENSE, 4_800L, food),
            tx(5, LocalDate.of(2026, 12, 25), TransactionType.EXPENSE, 1_600L, transport),
        )
        val summary = LedgerPeriodCalculator.buildMonthSummary(month, txs, zoneId)
        val hero = HomeHeroCalculator.build(summary, today = LocalDate.of(2026, 12, 25))

        assertEquals(2, hero.topCategorySlices.size)
        assertEquals("医疗", hero.topCategorySlices[0].name)
        assertEquals(967, hero.topCategorySlices[0].sharePermille)
        assertEquals("其他", hero.topCategorySlices[1].name)
        assertEquals(30_700L, hero.topCategorySlices[1].amountCents)
        assertEquals(33, hero.topCategorySlices[1].sharePermille)
    }

    @Test
    fun singleSmallCategoryBelowFivePercent_keepsOriginalNameAndMergesWithExistingOtherWhenMultiple() {
        val month = YearMonth.of(2026, 12)
        val medical = expenseCat(1, "医疗", "medical")
        val food = expenseCat(2, "餐饮", "food")
        val existingOther = expenseCat(3, "其他", "other_expense")
        val transport = expenseCat(4, "交通", "transport")

        val twoCatSummary = LedgerPeriodCalculator.buildMonthSummary(
            month,
            listOf(
                tx(1, LocalDate.of(2026, 12, 10), TransactionType.EXPENSE, 98_000L, medical),
                tx(2, LocalDate.of(2026, 12, 10), TransactionType.EXPENSE, 2_000L, food),
            ),
            zoneId,
        )
        val twoCatHero = HomeHeroCalculator.build(twoCatSummary, today = LocalDate.of(2026, 12, 25))
        assertEquals(2, twoCatHero.topCategorySlices.size)
        assertEquals("餐饮", twoCatHero.topCategorySlices[1].name)

        val dedupSummary = LedgerPeriodCalculator.buildMonthSummary(
            month,
            listOf(
                tx(1, LocalDate.of(2026, 12, 10), TransactionType.EXPENSE, 85_000L, medical),
                tx(2, LocalDate.of(2026, 12, 10), TransactionType.EXPENSE, 10_000L, existingOther),
                tx(3, LocalDate.of(2026, 12, 10), TransactionType.EXPENSE, 3_000L, food),
                tx(4, LocalDate.of(2026, 12, 10), TransactionType.EXPENSE, 2_000L, transport),
            ),
            zoneId,
        )
        val dedupHero = HomeHeroCalculator.build(dedupSummary, today = LocalDate.of(2026, 12, 25))
        assertEquals(2, dedupHero.topCategorySlices.size)
        assertEquals("医疗", dedupHero.topCategorySlices[0].name)
        assertEquals("其他", dedupHero.topCategorySlices[1].name)
        assertEquals(15_000L, dedupHero.topCategorySlices[1].amountCents)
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

    @Test
    fun fixedExpenseAndAggregatedOther_preserveCustomColorArgb() {
        val month = YearMonth.of(2026, 12)
        val rentColor = 0xFF336699L
        val otherColor = 0xFF112233L
        val fixedRent = Category(
            id = 10,
            name = "房贷",
            type = TransactionType.EXPENSE,
            iconKey = "housing",
            colorArgb = rentColor,
            sortOrder = 0,
            isArchived = false,
            isPeriodicFixedDefault = true,
        )
        val existingOther = Category(
            id = 11,
            name = "其他",
            type = TransactionType.EXPENSE,
            iconKey = "other_expense",
            colorArgb = otherColor,
            sortOrder = 1,
            isArchived = false,
        )
        val smallA = expenseCat(12, "饮料", "food").copy(colorArgb = 0xFF445566L)
        val smallB = expenseCat(13, "文具", "daily").copy(colorArgb = 0xFF778899L)

        val summary = LedgerPeriodCalculator.buildMonthSummary(
            month,
            listOf(
                tx(1, LocalDate.of(2026, 12, 1), TransactionType.EXPENSE, 85_000L, fixedRent).copy(isPeriodicFixed = true),
                tx(2, LocalDate.of(2026, 12, 5), TransactionType.EXPENSE, 10_000L, existingOther),
                tx(3, LocalDate.of(2026, 12, 6), TransactionType.EXPENSE, 3_000L, smallA),
                tx(4, LocalDate.of(2026, 12, 7), TransactionType.EXPENSE, 2_000L, smallB),
            ),
            zoneId,
        )
        val hero = HomeHeroCalculator.build(summary, today = LocalDate.of(2026, 12, 20))
        assertEquals(2, hero.topCategorySlices.size)
        assertEquals(rentColor, hero.topCategorySlices[0].colorArgb)
        assertEquals(otherColor, hero.topCategorySlices[1].colorArgb)
    }
}
