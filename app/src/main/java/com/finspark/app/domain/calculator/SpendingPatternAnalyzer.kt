package com.finspark.app.domain.calculator

import com.finspark.app.domain.model.Category
import com.finspark.app.domain.model.LedgerTransaction
import com.finspark.app.domain.model.TransactionType
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.temporal.ChronoUnit

data class LatteFactorItem(
    val normalizedName: String,
    val displayName: String,
    val count: Int,
    val totalAmountCents: Long,
    val averageAmountCents: Long,
    val categoryName: String,
)

data class SuspectedSubscriptionItem(
    val normalizedName: String,
    val displayName: String,
    val count: Int,
    val averageAmountCents: Long,
    val minAmountCents: Long,
    val maxAmountCents: Long,
    val averageIntervalDays: Int,
    val lastOccurredDate: LocalDate,
    val categoryName: String,
)

data class PeriodCategoryTotal(
    val category: Category,
    val amountCents: Long,
    val transactionCount: Int,
    val sharePermille: Int,
)

data class LocalInsightsSnapshot(
    val periodExpenseCents: Long,
    val periodIncomeCents: Long,
    val periodBalanceCents: Long,
    val periodTransactionCount: Int,
    val previousExpenseCents: Long,
    val previousIncomeCents: Long,
    val expenseMomDeltaPermille: Int?,
    val topExpenseCategories: List<PeriodCategoryTotal>,
    val latteFactors: List<LatteFactorItem>,
    val suspectedSubscriptions: List<SuspectedSubscriptionItem>,
    val topSingleExpenses: List<LedgerTransaction>,
    val periodDailyExpenseCents: Long = periodExpenseCents,
    val periodFixedExpenseCents: Long = 0L,
    val periodDailyIncomeCents: Long = periodIncomeCents,
    val periodFixedIncomeCents: Long = 0L,
)

/**
 * Pure-Long deterministic analyzer for hidden spending patterns (latte factor,
 * suspected recurring subscriptions, top single expenses, and period comparisons).
 */
class SpendingPatternAnalyzer {

    fun analyzePeriodInsights(
        periodTransactions: List<LedgerTransaction>,
        previousPeriodTransactions: List<LedgerTransaction>,
        subscriptionLookbackTransactions: List<LedgerTransaction>,
        zoneId: ZoneId,
    ): LocalInsightsSnapshot {
        val periodExpense = periodTransactions
            .asSequence()
            .filter { it.type == TransactionType.EXPENSE }
            .sumOf { it.amountCents }
        val periodIncome = periodTransactions
            .asSequence()
            .filter { it.type == TransactionType.INCOME }
            .sumOf { it.amountCents }
        val periodFixedExpense = periodTransactions
            .asSequence()
            .filter { it.type == TransactionType.EXPENSE && it.isPeriodicFixed }
            .sumOf { it.amountCents }
        val periodFixedIncome = periodTransactions
            .asSequence()
            .filter { it.type == TransactionType.INCOME && it.isPeriodicFixed }
            .sumOf { it.amountCents }

        val prevExpense = previousPeriodTransactions
            .asSequence()
            .filter { it.type == TransactionType.EXPENSE }
            .sumOf { it.amountCents }
        val prevIncome = previousPeriodTransactions
            .asSequence()
            .filter { it.type == TransactionType.INCOME }
            .sumOf { it.amountCents }

        val expenseMomDeltaPermille = computeDeltaPermilleSafe(periodExpense, prevExpense)

        val expenseByCategory = periodTransactions
            .filter { it.type == TransactionType.EXPENSE }
            .groupBy { it.category.id }
            .values
            .map { group ->
                val cat = group.first().category
                val sum = group.sumOf { it.amountCents }
                val share = if (periodExpense > 0L) ((sum * 1000L) / periodExpense).toInt() else 0
                PeriodCategoryTotal(
                    category = cat,
                    amountCents = sum,
                    transactionCount = group.size,
                    sharePermille = share,
                )
            }
            .sortedWith(compareByDescending<PeriodCategoryTotal> { it.amountCents }.thenBy { it.category.id })

        return LocalInsightsSnapshot(
            periodExpenseCents = periodExpense,
            periodIncomeCents = periodIncome,
            periodBalanceCents = periodIncome - periodExpense,
            periodTransactionCount = periodTransactions.size,
            previousExpenseCents = prevExpense,
            previousIncomeCents = prevIncome,
            expenseMomDeltaPermille = expenseMomDeltaPermille,
            topExpenseCategories = expenseByCategory,
            latteFactors = computeLatteFactors(periodTransactions),
            suspectedSubscriptions = computeSuspectedSubscriptions(subscriptionLookbackTransactions, zoneId),
            topSingleExpenses = computeTopSingleExpenses(periodTransactions, limit = TOP_EXPENSES_LIMIT),
            periodDailyExpenseCents = periodExpense - periodFixedExpense,
            periodFixedExpenseCents = periodFixedExpense,
            periodDailyIncomeCents = periodIncome - periodFixedIncome,
            periodFixedIncomeCents = periodFixedIncome,
        )
    }

    /**
     * Latte factor rule: EXPENSE with non-blank normalized note, amount <= ¥50.00 (5_000 cents),
     * appearing >= 4 times within the window.
     */
    fun computeLatteFactors(transactions: List<LedgerTransaction>): List<LatteFactorItem> {
        val grouped = transactions
            .asSequence()
            .filter { it.type == TransactionType.EXPENSE && it.amountCents in 1L..LATTE_MAX_AMOUNT_CENTS }
            .mapNotNull { tx ->
                val key = normalizeNoteKey(tx.note)
                if (key.isEmpty()) null else key to tx
            }
            .groupBy(keySelector = { it.first }, valueTransform = { it.second })

        return grouped.mapNotNull { (key, list) ->
            if (list.size < LATTE_MIN_COUNT) return@mapNotNull null
            val total = list.sumOf { it.amountCents }
            val avg = total / list.size.toLong()
            val display = list.groupingBy { it.note.trim() }
                .eachCount()
                .maxByOrNull { it.value }
                ?.key
                ?.ifBlank { key }
                ?: key
            val topCategory = list.groupingBy { it.category.name }
                .eachCount()
                .maxByOrNull { it.value }
                ?.key
                .orEmpty()
            LatteFactorItem(
                normalizedName = key,
                displayName = display,
                count = list.size,
                totalAmountCents = total,
                averageAmountCents = avg,
                categoryName = topCategory,
            )
        }.sortedWith(
            compareByDescending<LatteFactorItem> { it.totalAmountCents }
                .thenByDescending { it.count }
                .thenBy { it.normalizedName },
        )
    }

    /**
     * Suspected subscription rule: EXPENSE with non-blank normalized note,
     * spanning >= 2 distinct natural months, all consecutive day intervals in 25..35 days,
     * min amount >= ¥5.00 (500 cents), and pure-Long fluctuation <= 5%:
     * `(maxCents - minCents) * 20L <= minCents`.
     */
    fun computeSuspectedSubscriptions(
        transactions: List<LedgerTransaction>,
        zoneId: ZoneId,
    ): List<SuspectedSubscriptionItem> {
        val grouped = transactions
            .asSequence()
            .filter { it.type == TransactionType.EXPENSE && it.amountCents >= SUBSCRIPTION_MIN_AMOUNT_CENTS }
            .mapNotNull { tx ->
                val key = normalizeNoteKey(tx.note)
                if (key.isEmpty()) null else key to tx
            }
            .groupBy(keySelector = { it.first }, valueTransform = { it.second })

        return grouped.mapNotNull { (key, rawList) ->
            if (rawList.size < 2) return@mapNotNull null
            val sorted = rawList.sortedWith(compareBy<LedgerTransaction> { it.occurredAt }.thenBy { it.id })
            val dates = sorted.map { Instant.ofEpochMilli(it.occurredAt).atZone(zoneId).toLocalDate() }
            val distinctMonths = dates.map { YearMonth.from(it) }.distinct()
            if (distinctMonths.size < 2) return@mapNotNull null

            val intervals = mutableListOf<Long>()
            for (i in 1 until dates.size) {
                val gap = ChronoUnit.DAYS.between(dates[i - 1], dates[i])
                if (gap !in SUBSCRIPTION_MIN_INTERVAL_DAYS..SUBSCRIPTION_MAX_INTERVAL_DAYS) {
                    return@mapNotNull null
                }
                intervals.add(gap)
            }
            if (intervals.isEmpty()) return@mapNotNull null

            val minCents = sorted.minOf { it.amountCents }
            val maxCents = sorted.maxOf { it.amountCents }
            // Pure-Long 5% bound: (max - min) / min <= 5/100  <=>  (max - min) * 20 <= min
            if ((maxCents - minCents) * 20L > minCents) return@mapNotNull null

            val avgCents = sorted.sumOf { it.amountCents } / sorted.size.toLong()
            val avgInterval = (intervals.sum() / intervals.size.toLong()).toInt()
            val display = sorted.last().note.trim().ifBlank { key }
            val topCategory = sorted.groupingBy { it.category.name }
                .eachCount()
                .maxByOrNull { it.value }
                ?.key
                .orEmpty()

            SuspectedSubscriptionItem(
                normalizedName = key,
                displayName = display,
                count = sorted.size,
                averageAmountCents = avgCents,
                minAmountCents = minCents,
                maxAmountCents = maxCents,
                averageIntervalDays = avgInterval,
                lastOccurredDate = dates.last(),
                categoryName = topCategory,
            )
        }.sortedWith(
            compareByDescending<SuspectedSubscriptionItem> { it.averageAmountCents }
                .thenByDescending { it.count }
                .thenBy { it.normalizedName },
        )
    }

    fun computeTopSingleExpenses(
        transactions: List<LedgerTransaction>,
        limit: Int = TOP_EXPENSES_LIMIT,
    ): List<LedgerTransaction> = transactions
        .asSequence()
        .filter { it.type == TransactionType.EXPENSE }
        .sortedWith(compareByDescending<LedgerTransaction> { it.amountCents }.thenByDescending { it.occurredAt })
        .take(limit)
        .toList()

    companion object {
        const val LATTE_MAX_AMOUNT_CENTS: Long = 5_000L // ¥50.00
        const val LATTE_MIN_COUNT: Int = 4
        const val SUBSCRIPTION_MIN_AMOUNT_CENTS: Long = 500L // ¥5.00
        const val SUBSCRIPTION_MIN_INTERVAL_DAYS: Long = 25L
        const val SUBSCRIPTION_MAX_INTERVAL_DAYS: Long = 35L
        const val TOP_EXPENSES_LIMIT: Int = 10

        const val MAX_MOM_DELTA_PERMILLE: Int = 999_999

        /**
         * Overflow-safe MoM permille delta clamped to [-999_999, 999_999] (matching StatsPeriodCalculator).
         */
        internal fun computeDeltaPermilleSafe(currentCents: Long, previousCents: Long): Int? {
            if (previousCents <= 0L) return null
            val diff = BigDecimal.valueOf(currentCents).subtract(BigDecimal.valueOf(previousCents))
            val scaled = diff.multiply(BigDecimal.valueOf(1000L))
                .divide(BigDecimal.valueOf(previousCents), 0, RoundingMode.HALF_UP)
            val clamped = scaled
                .max(BigDecimal.valueOf(-MAX_MOM_DELTA_PERMILLE.toLong()))
                .min(BigDecimal.valueOf(MAX_MOM_DELTA_PERMILLE.toLong()))
            return clamped.intValueExact()
        }

        private val TRAILING_NOISE_REGEX = Regex("[\\s\\d#_\\-()（）【】\\[\\].。，,、!！?？:：;；]+$")

        /**
         * Normalizes transaction note for deterministic pattern grouping:
         * `trim().lowercase()` + stripping trailing digits & punctuation.
         * Returns empty string for blank or punctuation-only notes (excluded from grouping).
         */
        fun normalizeNoteKey(rawNote: String): String {
            val trimmed = rawNote.trim().lowercase()
            if (trimmed.isEmpty()) return ""
            val stripped = TRAILING_NOISE_REGEX.replace(trimmed, "").trim()
            return stripped
        }
    }
}
