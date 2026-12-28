package com.finspark.app.domain.calculator

import com.finspark.app.domain.model.Category
import com.finspark.app.domain.model.LedgerTransaction
import com.finspark.app.domain.model.TransactionSource
import com.finspark.app.domain.model.TransactionType
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpendingPatternAnalyzerTest {

    private val analyzer = SpendingPatternAnalyzer()
    private val zone = ZoneId.of("Asia/Shanghai")

    private val foodCat = Category(1L, "餐饮", TransactionType.EXPENSE, "food", 0xFF0F766E, 1, false)
    private val subCat = Category(2L, "娱乐", TransactionType.EXPENSE, "entertainment", 0xFF3B82A6, 2, false)
    private val salaryCat = Category(10L, "工资", TransactionType.INCOME, "salary", 0xFF059669, 1, false)

    private fun tx(
        id: Long,
        amountCents: Long,
        note: String,
        date: LocalDate,
        type: TransactionType = TransactionType.EXPENSE,
        category: Category = if (type == TransactionType.INCOME) salaryCat else foodCat,
    ): LedgerTransaction {
        val ts = date.atTime(LocalTime.of(12, 0)).atZone(zone).toInstant().toEpochMilli()
        return LedgerTransaction(
            id = id,
            amountCents = amountCents,
            type = type,
            category = category,
            note = note,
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
    fun latteFactor_enforcesAmountCountNormalizationAndExcludesBlankNotes() {
        val base = LocalDate.of(2026, 12, 1)
        val txs = listOf(
            // Qualified: <= ¥50.00 (5000 cents), 4 occurrences with trailing noise normalized
            tx(1, 1_900L, "瑞幸咖啡 01", base),
            tx(2, 2_100L, "瑞幸咖啡#2", base.plusDays(2)),
            tx(3, 5_000L, " 瑞幸咖啡(3) ", base.plusDays(4)), // exact ¥50.00 boundary included
            tx(4, 1_800L, "瑞幸咖啡", base.plusDays(6)),
            // Disqualified: ¥50.01 (5001 cents) -> only 3 qualified occurrences remaining for "轻食"
            tx(5, 3_000L, "轻食", base),
            tx(6, 3_000L, "轻食", base.plusDays(1)),
            tx(7, 3_000L, "轻食", base.plusDays(2)),
            tx(8, 5_001L, "轻食", base.plusDays(3)),
            // Disqualified: blank or punctuation-only notes (even >= 4 times) must NEVER clump
            tx(9, 1_000L, "", base),
            tx(10, 1_000L, "   ", base.plusDays(1)),
            tx(11, 1_000L, "1234", base.plusDays(2)),
            tx(12, 1_000L, "###", base.plusDays(3)),
        )

        val latte = analyzer.computeLatteFactors(txs)
        assertEquals(1, latte.size)
        assertEquals("瑞幸咖啡", latte[0].normalizedName)
        assertEquals(4, latte[0].count)
        assertEquals(10_800L, latte[0].totalAmountCents)
        assertEquals(2_700L, latte[0].averageAmountCents)
    }

    @Test
    fun suspectedSubscriptions_enforcesCrossMonthIntervalPureLong5PercentAndMinAmount() {
        val txs = listOf(
            // Qualified: exact 5% fluctuation (1000 -> 1050: (50 * 20) == 1000 <= 1000), 30-day gap across 3 months
            tx(1, 1_000L, "iCloud 订阅", LocalDate.of(2026, 10, 5), category = subCat),
            tx(2, 1_050L, "iCloud 订阅 11", LocalDate.of(2026, 11, 4), category = subCat),
            tx(3, 1_000L, "iCloud 订阅 12", LocalDate.of(2026, 12, 4), category = subCat),
            // Disqualified: 5.1% fluctuation (1000 -> 1051: 51 * 20 = 1020 > 1000)
            tx(4, 1_000L, "波动过大会员", LocalDate.of(2026, 10, 1), category = subCat),
            tx(5, 1_051L, "波动过大会员", LocalDate.of(2026, 11, 1), category = subCat),
            // Disqualified: below ¥5.00 (499 cents)
            tx(6, 499L, "超小额扣费", LocalDate.of(2026, 10, 10), category = subCat),
            tx(7, 499L, "超小额扣费", LocalDate.of(2026, 11, 10), category = subCat),
            // Disqualified: gap outside 25..35 days (20 days)
            tx(8, 2_000L, "不规律扣费", LocalDate.of(2026, 10, 20), category = subCat),
            tx(9, 2_000L, "不规律扣费", LocalDate.of(2026, 11, 9), category = subCat),
            // Disqualified: blank note
            tx(10, 3_000L, "   ", LocalDate.of(2026, 10, 15), category = subCat),
            tx(11, 3_000L, "", LocalDate.of(2026, 11, 15), category = subCat),
        )

        val subs = analyzer.computeSuspectedSubscriptions(txs, zone)
        assertEquals(1, subs.size)
        assertEquals("icloud 订阅", subs[0].normalizedName)
        assertEquals(3, subs[0].count)
        assertEquals(1_016L, subs[0].averageAmountCents)
        assertEquals(30, subs[0].averageIntervalDays)
        assertEquals(LocalDate.of(2026, 12, 4), subs[0].lastOccurredDate)
    }

    @Test
    fun analyzePeriodInsights_separatesPeriodMetricsFromMultiMonthSubscriptionLookback() {
        val currentMonthTxs = listOf(
            tx(1, 2_500L, "网易云音乐", LocalDate.of(2026, 12, 10), category = subCat),
            tx(2, 12_000L, "聚餐", LocalDate.of(2026, 12, 12)),
            tx(3, 1_000_000L, "工资", LocalDate.of(2026, 12, 15), type = TransactionType.INCOME),
        )
        val prevMonthTxs = listOf(
            tx(4, 2_500L, "网易云音乐", LocalDate.of(2026, 11, 10), category = subCat),
            tx(5, 7_500L, "聚餐", LocalDate.of(2026, 11, 12)),
        )
        val lookbackTxs = prevMonthTxs + currentMonthTxs

        val snapshot = analyzer.analyzePeriodInsights(
            periodTransactions = currentMonthTxs,
            previousPeriodTransactions = prevMonthTxs,
            subscriptionLookbackTransactions = lookbackTxs,
            zoneId = zone,
        )

        assertEquals(14_500L, snapshot.periodExpenseCents)
        assertEquals(1_000_000L, snapshot.periodIncomeCents)
        assertEquals(985_500L, snapshot.periodBalanceCents)
        assertEquals(450, snapshot.expenseMomDeltaPermille) // (14500 - 10000) / 10000 = +45.0%
        assertEquals(1, snapshot.suspectedSubscriptions.size)
        assertEquals("网易云音乐", snapshot.suspectedSubscriptions.first().displayName)
        assertEquals(2, snapshot.topSingleExpenses.size)
        assertEquals(12_000L, snapshot.topSingleExpenses.first().amountCents)

        // When previous expense is 0, mom delta is null
        val zeroPrev = analyzer.analyzePeriodInsights(
            periodTransactions = currentMonthTxs,
            previousPeriodTransactions = emptyList(),
            subscriptionLookbackTransactions = currentMonthTxs,
            zoneId = zone,
        )
        assertNull(zeroPrev.expenseMomDeltaPermille)
        assertTrue(zeroPrev.suspectedSubscriptions.isEmpty())

        // Verify Top 10 truncation cap when > 10 expenses exist
        val twelveExpenses = (1..12).map { i ->
            tx(id = 100L + i, amountCents = i * 1_000L, note = "item-$i", date = LocalDate.of(2026, 12, i))
        }
        val top10 = analyzer.computeTopSingleExpenses(twelveExpenses)
        assertEquals(SpendingPatternAnalyzer.TOP_EXPENSES_LIMIT, top10.size)
        assertEquals(12_000L, top10.first().amountCents)
        assertEquals(3_000L, top10.last().amountCents)
    }

    @Test
    fun expenseMomDeltaPermille_clampsExtremeIncreaseWithoutOverflow() {
        val prev = listOf(tx(id = 1L, amountCents = 1L, note = "验证", date = LocalDate.of(2026, 11, 1)))
        val current = listOf(tx(id = 2L, amountCents = 2_500_000L, note = "大额", date = LocalDate.of(2026, 12, 1)))

        val snapshot = analyzer.analyzePeriodInsights(
            periodTransactions = current,
            previousPeriodTransactions = prev,
            subscriptionLookbackTransactions = prev + current,
            zoneId = zone,
        )
        assertEquals(SpendingPatternAnalyzer.MAX_MOM_DELTA_PERMILLE, snapshot.expenseMomDeltaPermille)
        assertEquals(1000, SpendingPatternAnalyzer.computeDeltaPermilleSafe(200L, 100L))
        assertEquals(-500, SpendingPatternAnalyzer.computeDeltaPermilleSafe(50L, 100L))
    }
}
