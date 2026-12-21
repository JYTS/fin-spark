package com.finspark.app.domain.calculator

import com.finspark.app.domain.model.Category
import com.finspark.app.domain.model.LedgerTransaction
import com.finspark.app.domain.model.TransactionType
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

enum class StatsPeriodMode {
    MONTH,
    YEAR,
}

data class TrendBucketPoint(
    val index: Int, // 1..daysInMonth (MONTH) or 1..12 (YEAR)
    val label: String,
    val amountCents: Long,
)

data class CategoryBreakdownItem(
    val category: Category,
    val amountCents: Long,
    val transactionCount: Int,
    val sharePermille: Int, // 0..1000 (e.g. 342 -> 34.2%)
    val transactions: List<LedgerTransaction>,
)

data class StatsReport(
    val mode: StatsPeriodMode,
    val selectedMonth: YearMonth,
    val selectedYear: Int,
    val type: TransactionType,
    val totalExpenseCents: Long,
    val totalIncomeCents: Long,
    val balanceCents: Long,
    val activeTotalCents: Long,
    val trendPoints: List<TrendBucketPoint>,
    val categoryBreakdown: List<CategoryBreakdownItem>,
) {
    val peakBucket: TrendBucketPoint?
        get() = trendPoints.filter { it.amountCents > 0L }.maxByOrNull { it.amountCents }
}

object StatsPeriodCalculator {

    fun periodRangeMillis(
        mode: StatsPeriodMode,
        selectedMonth: YearMonth,
        selectedYear: Int,
        zoneId: ZoneId,
    ): Pair<Long, Long> = when (mode) {
        StatsPeriodMode.MONTH -> LedgerDateTimeHelper.monthRangeMillis(selectedMonth, zoneId)
        StatsPeriodMode.YEAR -> yearRangeMillis(selectedYear, zoneId)
    }

    fun yearRangeMillis(year: Int, zoneId: ZoneId): Pair<Long, Long> {
        val start = LocalDate.of(year, 1, 1).atStartOfDay(zoneId).toInstant().toEpochMilli()
        val endExclusive = LocalDate.of(year + 1, 1, 1).atStartOfDay(zoneId).toInstant().toEpochMilli()
        return start to endExclusive
    }

    fun buildStatsReport(
        mode: StatsPeriodMode,
        selectedMonth: YearMonth,
        selectedYear: Int,
        type: TransactionType,
        transactions: List<LedgerTransaction>,
        zoneId: ZoneId,
    ): StatsReport {
        val (startInclusive, endExclusive) = periodRangeMillis(mode, selectedMonth, selectedYear, zoneId)
        val inRange = transactions.filter { it.occurredAt in startInclusive until endExclusive }

        var totalExpense = 0L
        var totalIncome = 0L
        for (tx in inRange) {
            when (tx.type) {
                TransactionType.EXPENSE -> totalExpense += tx.amountCents
                TransactionType.INCOME -> totalIncome += tx.amountCents
            }
        }

        val matchingTypeTxs = inRange
            .filter { it.type == type }
            .sortedWith(
                compareByDescending<LedgerTransaction> { it.occurredAt }
                    .thenByDescending { it.id },
            )
        val activeTotal = if (type == TransactionType.EXPENSE) totalExpense else totalIncome

        val bucketCount = when (mode) {
            StatsPeriodMode.MONTH -> selectedMonth.lengthOfMonth()
            StatsPeriodMode.YEAR -> 12
        }
        val bucketTotals = LongArray(bucketCount)
        val byCategory = LinkedHashMap<Long, MutableList<LedgerTransaction>>()

        for (tx in matchingTypeTxs) {
            val localDate = LedgerDateTimeHelper.epochMillisToLocalDate(tx.occurredAt, zoneId)
            val bucketIdx = when (mode) {
                StatsPeriodMode.MONTH -> (localDate.dayOfMonth - 1).coerceIn(0, bucketCount - 1)
                StatsPeriodMode.YEAR -> (localDate.monthValue - 1).coerceIn(0, 11)
            }
            bucketTotals[bucketIdx] += tx.amountCents
            byCategory.getOrPut(tx.category.id) { mutableListOf() }.add(tx)
        }

        val trendPoints = (0 until bucketCount).map { idx ->
            val oneBased = idx + 1
            val label = when (mode) {
                StatsPeriodMode.MONTH -> "${oneBased}日"
                StatsPeriodMode.YEAR -> "${oneBased}月"
            }
            TrendBucketPoint(
                index = oneBased,
                label = label,
                amountCents = bucketTotals[idx],
            )
        }

        val breakdown = byCategory.values
            .map { groupTxs ->
                val cat = groupTxs.first().category
                var sumCents = 0L
                for (tx in groupTxs) sumCents += tx.amountCents
                val sharePermille = if (activeTotal > 0L) {
                    (((sumCents * 1000L) + (activeTotal / 2L)) / activeTotal)
                        .toInt()
                        .coerceIn(0, 1000)
                } else {
                    0
                }
                CategoryBreakdownItem(
                    category = cat,
                    amountCents = sumCents,
                    transactionCount = groupTxs.size,
                    sharePermille = sharePermille,
                    transactions = groupTxs,
                )
            }
            .sortedWith(
                compareByDescending<CategoryBreakdownItem> { it.amountCents }
                    .thenBy { it.category.sortOrder }
                    .thenBy { it.category.id },
            )

        return StatsReport(
            mode = mode,
            selectedMonth = selectedMonth,
            selectedYear = selectedYear,
            type = type,
            totalExpenseCents = totalExpense,
            totalIncomeCents = totalIncome,
            balanceCents = totalIncome - totalExpense,
            activeTotalCents = activeTotal,
            trendPoints = trendPoints,
            categoryBreakdown = breakdown,
        )
    }

    fun formatSharePermille(permille: Int): String {
        val clamped = permille.coerceIn(0, 1000)
        val whole = clamped / 10
        val tenth = clamped % 10
        return "$whole.$tenth%"
    }
}
