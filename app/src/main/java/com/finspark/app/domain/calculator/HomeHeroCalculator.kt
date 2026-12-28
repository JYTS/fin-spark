package com.finspark.app.domain.calculator

import com.finspark.app.domain.model.TransactionType
import java.time.LocalDate
import java.time.YearMonth

data class HeroCategorySlice(
    val categoryId: Long?,
    val name: String,
    val iconKey: String,
    val amountCents: Long,
    val sharePermille: Int,
    val colorArgb: Long? = null,
)

data class HomeHeroSummary(
    val expenseTransactionCount: Int = 0,
    val topCategorySlices: List<HeroCategorySlice> = emptyList(),
    val dailyExpenseCentsByDay: Map<Int, Long> = emptyMap(),
    val heatmapLevelByDay: Map<Int, Int> = emptyMap(),
    val activeExpenseDays: Int = 0,
    val elapsedDaysInMonth: Int = 0,
    val dailyAverageExpenseCents: Long = 0L,
    val peakExpenseDay: Int? = null,
    val peakExpenseCents: Long = 0L,
)

/**
 * Computes monthly Home Hero card data (category donut & calendar heatmap)
 * using integer Long cents arithmetic only (no floating point currency math).
 */
object HomeHeroCalculator {
    private const val MAX_PRIMARY_SLICES = 4
    private const val MIN_STANDALONE_PERMILLE = 50

    fun build(
        summary: MonthLedgerSummary,
        today: LocalDate,
    ): HomeHeroSummary {
        val month = summary.yearMonth
        val daysInMonth = month.lengthOfMonth()
        val currentMonth = YearMonth.from(today)

        val elapsedDays = when {
            month < currentMonth -> daysInMonth
            month == currentMonth -> today.dayOfMonth.coerceIn(1, daysInMonth)
            else -> 0
        }

        val dailyExpenseCents = LinkedHashMap<Int, Long>(daysInMonth)
        val categoryTotals = LinkedHashMap<Long, CategoryAccumulator>()
        var expenseCount = 0

        for (dayGroup in summary.dayGroups) {
            val dayOfMonth = dayGroup.date.dayOfMonth
            if (dayGroup.expenseCents > 0L && dayGroup.date.year == month.year && dayGroup.date.monthValue == month.monthValue) {
                dailyExpenseCents[dayOfMonth] = (dailyExpenseCents[dayOfMonth] ?: 0L) + dayGroup.expenseCents
            }
            for (tx in dayGroup.transactions) {
                if (tx.type == TransactionType.EXPENSE && tx.amountCents > 0L) {
                    expenseCount += 1
                    val acc = categoryTotals.getOrPut(tx.category.id) {
                        CategoryAccumulator(
                            categoryId = tx.category.id,
                            name = tx.category.name,
                            iconKey = tx.category.iconKey,
                            colorArgb = tx.category.colorArgb,
                        )
                    }
                    acc.amountCents += tx.amountCents
                }
            }
        }
        // Donut always reflects 100% of totalExpenseCents including periodic fixed items;
        // Heatmap remains daily-variable only so day-1 rent never flattens daily intensity.
        for (tx in summary.fixedTransactions) {
            if (tx.type == TransactionType.EXPENSE && tx.amountCents > 0L) {
                expenseCount += 1
                val acc = categoryTotals.getOrPut(tx.category.id) {
                    CategoryAccumulator(
                        categoryId = tx.category.id,
                        name = tx.category.name,
                        iconKey = tx.category.iconKey,
                        colorArgb = tx.category.colorArgb,
                    )
                }
                acc.amountCents += tx.amountCents
            }
        }

        val totalExpense = summary.totalExpenseCents
        val topSlices = if (totalExpense <= 0L || categoryTotals.isEmpty()) {
            emptyList()
        } else {
            val sorted = categoryTotals.values.sortedWith(
                compareByDescending<CategoryAccumulator> { it.amountCents }
                    .thenBy { it.categoryId },
            )
            if (sorted.size == 1) {
                listOf(
                    HeroCategorySlice(
                        categoryId = sorted[0].categoryId,
                        name = sorted[0].name,
                        iconKey = sorted[0].iconKey,
                        amountCents = sorted[0].amountCents,
                        sharePermille = computePermille(sorted[0].amountCents, totalExpense),
                        colorArgb = sorted[0].colorArgb,
                    ),
                )
            } else {
                val primaryCandidates = sorted.take(MAX_PRIMARY_SLICES)
                    .filter { computePermille(it.amountCents, totalExpense) >= MIN_STANDALONE_PERMILLE }
                    .ifEmpty { sorted.take(MAX_PRIMARY_SLICES) }
                val primaryIds = primaryCandidates.mapTo(HashSet()) { it.categoryId }
                val remainder = sorted.filterNot { it.categoryId in primaryIds }

                when {
                    remainder.isEmpty() -> primaryCandidates.map { acc ->
                        HeroCategorySlice(
                            categoryId = acc.categoryId,
                            name = acc.name,
                            iconKey = acc.iconKey,
                            amountCents = acc.amountCents,
                            sharePermille = computePermille(acc.amountCents, totalExpense),
                            colorArgb = acc.colorArgb,
                        )
                    }
                    remainder.size == 1 -> (primaryCandidates + remainder).map { acc ->
                        HeroCategorySlice(
                            categoryId = acc.categoryId,
                            name = acc.name,
                            iconKey = acc.iconKey,
                            amountCents = acc.amountCents,
                            sharePermille = computePermille(acc.amountCents, totalExpense),
                            colorArgb = acc.colorArgb,
                        )
                    }
                    else -> {
                        val existingOther = primaryCandidates.firstOrNull {
                            it.name == "其他" && it.iconKey == "other_expense"
                        }
                        val keptPrimary = if (existingOther != null) {
                            primaryCandidates.filterNot { it.categoryId == existingOther.categoryId }
                        } else {
                            primaryCandidates
                        }
                        val otherAmount = remainder.sumOf { it.amountCents } + (existingOther?.amountCents ?: 0L)
                        keptPrimary.map { acc ->
                            HeroCategorySlice(
                                categoryId = acc.categoryId,
                                name = acc.name,
                                iconKey = acc.iconKey,
                                amountCents = acc.amountCents,
                                sharePermille = computePermille(acc.amountCents, totalExpense),
                                colorArgb = acc.colorArgb,
                            )
                        } + HeroCategorySlice(
                            categoryId = existingOther?.categoryId,
                            name = "其他",
                            iconKey = "other_expense",
                            amountCents = otherAmount,
                            sharePermille = computePermille(otherAmount, totalExpense),
                            colorArgb = existingOther?.colorArgb,
                        )
                    }
                }
            }
        }

        val activeExpenseDays = (1..elapsedDays).count { day ->
            (dailyExpenseCents[day] ?: 0L) > 0L
        }
        val elapsedExpenseTotal = (1..elapsedDays).sumOf { day -> dailyExpenseCents[day] ?: 0L }
        val dailyAverage = if (elapsedDays > 0 && elapsedExpenseTotal > 0L) {
            elapsedExpenseTotal / elapsedDays
        } else {
            0L
        }

        var peakDay: Int? = null
        var peakCents = 0L
        for (day in 1..elapsedDays) {
            val amt = dailyExpenseCents[day] ?: 0L
            if (amt > 0L && (amt > peakCents || (amt == peakCents && day > (peakDay ?: 0)))) {
                peakCents = amt
                peakDay = day
            }
        }

        val heatmapLevels = LinkedHashMap<Int, Int>(daysInMonth)
        for (day in 1..daysInMonth) {
            val amt = dailyExpenseCents[day] ?: 0L
            val isFuture = month > currentMonth || (month == currentMonth && day > today.dayOfMonth)
            heatmapLevels[day] = when {
                isFuture || amt <= 0L -> 0
                activeExpenseDays == 1 -> 2
                else -> levelForAmount(amt, dailyAverage)
            }
        }

        return HomeHeroSummary(
            expenseTransactionCount = expenseCount,
            topCategorySlices = topSlices,
            dailyExpenseCentsByDay = dailyExpenseCents,
            heatmapLevelByDay = heatmapLevels,
            activeExpenseDays = activeExpenseDays,
            elapsedDaysInMonth = elapsedDays,
            dailyAverageExpenseCents = dailyAverage,
            peakExpenseDay = peakDay,
            peakExpenseCents = peakCents,
        )
    }

    private fun computePermille(partCents: Long, totalCents: Long): Int {
        if (totalCents <= 0L || partCents <= 0L) return 0
        return ((partCents * 1000L + totalCents / 2L) / totalCents).toInt().coerceIn(0, 1000)
    }

    private fun levelForAmount(amountCents: Long, averageCents: Long): Int {
        val ref = maxOf(averageCents, 1L)
        val ratioPercent = (amountCents * 100L) / ref
        return when {
            ratioPercent < 65L -> 1
            ratioPercent < 130L -> 2
            ratioPercent < 210L -> 3
            else -> 4
        }
    }

    private class CategoryAccumulator(
        val categoryId: Long,
        val name: String,
        val iconKey: String,
        val colorArgb: Long? = null,
        var amountCents: Long = 0L,
    )
}
