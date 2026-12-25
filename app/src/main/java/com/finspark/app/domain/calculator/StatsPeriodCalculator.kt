package com.finspark.app.domain.calculator

import com.finspark.app.domain.model.Category
import com.finspark.app.domain.model.LedgerTransaction
import com.finspark.app.domain.model.TransactionType
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters

enum class StatsPeriodMode {
    WEEK,
    MONTH,
    YEAR,
}

enum class StatsViewMode {
    EXPENSE,
    INCOME,
    COMPARE,
}

enum class StatsLedgerScope(val shortLabel: String) {
    ALL("全部"),
    DAILY("仅日常"),
    FIXED("仅固定"),
}

data class StatsBucketSpec(
    val index: Int,
    val shortLabel: String,
    val fullLabel: String,
    val startDate: LocalDate,
    val endDateInclusive: LocalDate,
)

data class TrendBucketPoint(
    val index: Int,
    val shortLabel: String,
    val fullLabel: String,
    val startDate: LocalDate,
    val endDateInclusive: LocalDate,
    val expenseCents: Long,
    val incomeCents: Long,
    val activeAmountCents: Long,
    val categoryAmountsCents: Map<Long, Long>,
    val transactionCount: Int,
) {
    // Kept for readability in call sites that read single-metric labels
    val label: String get() = shortLabel
    val amountCents: Long get() = activeAmountCents
}

data class CategoryBreakdownItem(
    val category: Category,
    val amountCents: Long,
    val transactionCount: Int,
    val sharePermille: Int, // 0..1000 (e.g. 342 -> 34.2%)
    val transactions: List<LedgerTransaction>,
)

data class StatsOverviewSummary(
    val title: String,
    val isBucketFocused: Boolean,
    val primaryAmountCents: Long,
    val incomeCents: Long,
    val expenseCents: Long,
    val balanceCents: Long,
    val dailyAverageCents: Long,
    val transactionCount: Int,
    val elapsedDays: Int,
    val momLabel: String,
    val momDeltaPermille: Int?, // null when previous comparison baseline is 0 or unavailable
    val savingsRatePermille: Int?, // non-null when incomeCents > 0
    val shareOfTypePermille: Int?, // non-null when filtering by categories in single mode
)

data class StatsAxisScale(
    val maxCents: Long,
    val ticksCents: List<Long>,
)

data class StatsReport(
    val mode: StatsPeriodMode,
    val viewMode: StatsViewMode,
    val scope: StatsLedgerScope = StatsLedgerScope.ALL,
    val selectedWeekStart: LocalDate,
    val selectedMonth: YearMonth,
    val selectedYear: Int,
    val periodLabel: String,
    val selectedCategoryIds: Set<Long>,
    val selectedBucketIndex: Int?,
    val totalExpenseCents: Long,
    val totalIncomeCents: Long,
    val balanceCents: Long,
    val activeTotalCents: Long,
    val trendPoints: List<TrendBucketPoint>,
    val categoryBreakdown: List<CategoryBreakdownItem>,
    val detailTransactions: List<LedgerTransaction>,
    val overview: StatsOverviewSummary,
    val axisScale: StatsAxisScale,
) {
    val activeType: TransactionType
        get() = if (viewMode == StatsViewMode.INCOME) TransactionType.INCOME else TransactionType.EXPENSE

    val isStackedCategories: Boolean
        get() = viewMode != StatsViewMode.COMPARE && selectedCategoryIds.size >= 2

    val showInlineDetails: Boolean
        get() = viewMode == StatsViewMode.COMPARE ||
            selectedCategoryIds.isNotEmpty() ||
            selectedBucketIndex != null

    val peakBucket: TrendBucketPoint?
        get() = trendPoints.filter { it.activeAmountCents > 0L }.maxByOrNull { it.activeAmountCents }
}

object StatsPeriodCalculator {

    fun weekStartMonday(date: LocalDate): LocalDate =
        date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))

    fun weekRangeMillis(weekStart: LocalDate, zoneId: ZoneId): Pair<Long, Long> {
        val monday = weekStartMonday(weekStart)
        val start = monday.atStartOfDay(zoneId).toInstant().toEpochMilli()
        val endExclusive = monday.plusDays(7).atStartOfDay(zoneId).toInstant().toEpochMilli()
        return start to endExclusive
    }

    fun yearRangeMillis(year: Int, zoneId: ZoneId): Pair<Long, Long> {
        val start = LocalDate.of(year, 1, 1).atStartOfDay(zoneId).toInstant().toEpochMilli()
        val endExclusive = LocalDate.of(year + 1, 1, 1).atStartOfDay(zoneId).toInstant().toEpochMilli()
        return start to endExclusive
    }

    fun periodRangeMillis(
        mode: StatsPeriodMode,
        selectedWeekStart: LocalDate,
        selectedMonth: YearMonth,
        selectedYear: Int,
        zoneId: ZoneId,
    ): Pair<Long, Long> = when (mode) {
        StatsPeriodMode.WEEK -> weekRangeMillis(selectedWeekStart, zoneId)
        StatsPeriodMode.MONTH -> LedgerDateTimeHelper.monthRangeMillis(selectedMonth, zoneId)
        StatsPeriodMode.YEAR -> yearRangeMillis(selectedYear, zoneId)
    }

    fun previousPeriodRangeMillis(
        mode: StatsPeriodMode,
        selectedWeekStart: LocalDate,
        selectedMonth: YearMonth,
        selectedYear: Int,
        zoneId: ZoneId,
    ): Pair<Long, Long> = when (mode) {
        StatsPeriodMode.WEEK -> weekRangeMillis(weekStartMonday(selectedWeekStart).minusWeeks(1), zoneId)
        StatsPeriodMode.MONTH -> LedgerDateTimeHelper.monthRangeMillis(selectedMonth.minusMonths(1), zoneId)
        StatsPeriodMode.YEAR -> yearRangeMillis(selectedYear - 1, zoneId)
    }

    /**
     * Contiguous `[prevStart, currentEndExclusive)` range allowing a single Room observation
     * to supply both the previous comparison baseline and the active period.
     */
    fun combinedQueryRangeMillis(
        mode: StatsPeriodMode,
        selectedWeekStart: LocalDate,
        selectedMonth: YearMonth,
        selectedYear: Int,
        zoneId: ZoneId,
    ): Pair<Long, Long> {
        val (prevStart, _) = previousPeriodRangeMillis(mode, selectedWeekStart, selectedMonth, selectedYear, zoneId)
        val (_, currentEndExclusive) = periodRangeMillis(mode, selectedWeekStart, selectedMonth, selectedYear, zoneId)
        return prevStart to currentEndExclusive
    }

    fun buildBucketSpecs(
        mode: StatsPeriodMode,
        selectedWeekStart: LocalDate,
        selectedMonth: YearMonth,
        selectedYear: Int,
    ): List<StatsBucketSpec> = when (mode) {
        StatsPeriodMode.WEEK -> {
            val monday = weekStartMonday(selectedWeekStart)
            (0 until 7).map { offset ->
                val day = monday.plusDays(offset.toLong())
                StatsBucketSpec(
                    index = offset,
                    shortLabel = "${day.monthValue}/${day.dayOfMonth}",
                    fullLabel = "${day.monthValue}月${day.dayOfMonth}日",
                    startDate = day,
                    endDateInclusive = day,
                )
            }
        }
        StatsPeriodMode.MONTH -> {
            val monthEnd = selectedMonth.atEndOfMonth()
            val specs = mutableListOf<StatsBucketSpec>()
            var cursor = selectedMonth.atDay(1)
            var idx = 0
            while (!cursor.isAfter(monthEnd)) {
                val isoSunday = cursor.with(TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY))
                val segEnd = if (isoSunday.isAfter(monthEnd)) monthEnd else isoSunday
                val shortLabel = if (cursor.dayOfMonth == segEnd.dayOfMonth) {
                    "${cursor.dayOfMonth}日"
                } else {
                    "${cursor.dayOfMonth}-${segEnd.dayOfMonth}日"
                }
                val fullLabel = if (cursor == segEnd) {
                    "${selectedMonth.monthValue}月${cursor.dayOfMonth}日"
                } else {
                    "${selectedMonth.monthValue}月${cursor.dayOfMonth}日-${segEnd.dayOfMonth}日"
                }
                specs.add(
                    StatsBucketSpec(
                        index = idx++,
                        shortLabel = shortLabel,
                        fullLabel = fullLabel,
                        startDate = cursor,
                        endDateInclusive = segEnd,
                    ),
                )
                cursor = segEnd.plusDays(1)
            }
            specs
        }
        StatsPeriodMode.YEAR -> {
            (1..12).map { monthNum ->
                val ym = YearMonth.of(selectedYear, monthNum)
                StatsBucketSpec(
                    index = monthNum - 1,
                    shortLabel = "${monthNum}月",
                    fullLabel = "${selectedYear}年${monthNum}月",
                    startDate = ym.atDay(1),
                    endDateInclusive = ym.atEndOfMonth(),
                )
            }
        }
    }

    fun formatPeriodLabel(
        mode: StatsPeriodMode,
        selectedWeekStart: LocalDate,
        selectedMonth: YearMonth,
        selectedYear: Int,
        today: LocalDate,
    ): String = when (mode) {
        StatsPeriodMode.WEEK -> {
            val start = weekStartMonday(selectedWeekStart)
            val end = start.plusDays(6)
            when {
                start.year != end.year ->
                    "${start.year % 100}/${start.monthValue}/${start.dayOfMonth}-${end.year % 100}/${end.monthValue}/${end.dayOfMonth}"
                start.year != today.year ->
                    "${start.year}年${start.monthValue}/${start.dayOfMonth}-${end.monthValue}/${end.dayOfMonth}"
                else ->
                    "${start.monthValue}/${start.dayOfMonth} - ${end.monthValue}/${end.dayOfMonth}"
            }
        }
        StatsPeriodMode.MONTH -> "${selectedMonth.year}年${selectedMonth.monthValue}月"
        StatsPeriodMode.YEAR -> "${selectedYear}年"
    }

    fun elapsedDays(
        startDate: LocalDate,
        endDateInclusive: LocalDate,
        today: LocalDate,
    ): Int = when {
        today.isBefore(startDate) -> 0
        !today.isAfter(endDateInclusive) ->
            (ChronoUnit.DAYS.between(startDate, today) + 1L).toInt().coerceAtLeast(1)
        else ->
            (ChronoUnit.DAYS.between(startDate, endDateInclusive) + 1L).toInt().coerceAtLeast(1)
    }

    fun computeAxisScale(rawMaxCents: Long): StatsAxisScale {
        if (rawMaxCents <= 0L) {
            return StatsAxisScale(
                maxCents = 10_000L,
                ticksCents = listOf(0L, 2_500L, 5_000L, 7_500L, 10_000L),
            )
        }
        // Choose clean 4-interval step in pure Long cents (min step 100 cents = ¥1)
        val roughStep = ((rawMaxCents + 3L) / 4L).coerceAtLeast(100L)
        var mag = 100L
        while (mag <= Long.MAX_VALUE / 10L && mag * 10L <= roughStep) {
            mag *= 10L
        }
        val step = when {
            roughStep <= mag -> mag
            roughStep <= mag * 2L -> mag * 2L
            roughStep <= (mag * 5L) / 2L -> (mag * 5L) / 2L
            roughStep <= mag * 5L -> mag * 5L
            else -> mag * 10L
        }
        val bucketSteps = ((rawMaxCents + step - 1L) / step).coerceIn(1L, 5L)
        val niceMax = step * bucketSteps
        val ticks = (0L..bucketSteps).map { it * step }
        return StatsAxisScale(maxCents = niceMax, ticksCents = ticks)
    }

    fun formatCompactAxisCents(cents: Long): String {
        if (cents <= 0L) return "¥0"
        val yuan = cents / 100L
        return when {
            yuan >= 10_000L -> {
                val tenths = (yuan * 10L + 5_000L) / 10_000L
                val whole = tenths / 10L
                val frac = tenths % 10L
                if (frac == 0L) "¥${whole}w" else "¥$whole.${frac}w"
            }
            yuan >= 1_000L -> {
                val tenths = (yuan * 10L + 500L) / 1_000L
                val whole = tenths / 10L
                val frac = tenths % 10L
                if (frac == 0L) "¥${whole}k" else "¥$whole.${frac}k"
            }
            else -> "¥$yuan"
        }
    }

    fun formatCompactBarValueCents(cents: Long): String {
        if (cents <= 0L) return "¥0"
        val yuan = cents / 100L
        val remCents = cents % 100L
        return when {
            yuan >= 1_000L -> formatCompactAxisCents(cents)
            remCents == 0L -> "¥$yuan"
            yuan < 100L -> "¥$yuan.${remCents.toString().padStart(2, '0')}"
            else -> {
                val roundedYuan = (cents + 50L) / 100L
                "¥$roundedYuan"
            }
        }
    }

    fun formatSharePermille(permille: Int): String {
        val clamped = permille.coerceIn(0, 1000)
        val whole = clamped / 10
        val tenth = clamped % 10
        return "$whole.$tenth%"
    }

    fun formatSignedDeltaPermille(permille: Int): String {
        val sign = if (permille > 0) "+" else if (permille < 0) "-" else ""
        val absVal = kotlin.math.abs(permille)
        val whole = absVal / 10
        val tenth = absVal % 10
        return "$sign$whole.$tenth%"
    }

    fun buildStatsReport(
        mode: StatsPeriodMode,
        viewMode: StatsViewMode,
        selectedWeekStart: LocalDate,
        selectedMonth: YearMonth,
        selectedYear: Int,
        selectedCategoryIds: Set<Long>,
        selectedBucketIndex: Int?,
        transactions: List<LedgerTransaction>,
        zoneId: ZoneId,
        today: LocalDate,
        categoryNameById: Map<Long, String> = emptyMap(),
        scope: StatsLedgerScope = StatsLedgerScope.ALL,
    ): StatsReport {
        val normalizedWeekStart = weekStartMonday(selectedWeekStart)
        val (currentStart, currentEndExclusive) = periodRangeMillis(
            mode, normalizedWeekStart, selectedMonth, selectedYear, zoneId,
        )
        val (prevStart, prevEndExclusive) = previousPeriodRangeMillis(
            mode, normalizedWeekStart, selectedMonth, selectedYear, zoneId,
        )
        val effectiveScope = when {
            viewMode == StatsViewMode.COMPARE -> StatsLedgerScope.ALL
            mode == StatsPeriodMode.WEEK && scope == StatsLedgerScope.FIXED -> StatsLedgerScope.ALL
            else -> scope
        }

        val currentInRange = transactions
            .filter { it.occurredAt in currentStart until currentEndExclusive }
            .filter { matchesScope(it, effectiveScope) }
            .sortedWith(
                compareByDescending<LedgerTransaction> { it.occurredAt }
                    .thenByDescending { it.id },
            )
        val prevInRange = transactions
            .filter { it.occurredAt in prevStart until prevEndExclusive }
            .filter { matchesScope(it, effectiveScope) }

        var totalExpense = 0L
        var totalIncome = 0L
        for (tx in currentInRange) {
            when (tx.type) {
                TransactionType.EXPENSE -> totalExpense += tx.amountCents
                TransactionType.INCOME -> totalIncome += tx.amountCents
            }
        }

        val activeType = if (viewMode == StatsViewMode.INCOME) TransactionType.INCOME else TransactionType.EXPENSE
        val effectiveFilterIds = if (viewMode == StatsViewMode.COMPARE) emptySet() else selectedCategoryIds

        val allOfActiveType = currentInRange.filter { it.type == activeType }
        val filteredOfActiveType = if (effectiveFilterIds.isEmpty()) {
            allOfActiveType
        } else {
            allOfActiveType.filter { it.category.id in effectiveFilterIds }
        }

        val grandTypeTotal = if (activeType == TransactionType.EXPENSE) totalExpense else totalIncome
        var activeTotal = 0L
        if (viewMode == StatsViewMode.COMPARE) {
            activeTotal = totalIncome - totalExpense
        } else {
            for (tx in filteredOfActiveType) activeTotal += tx.amountCents
        }

        val bucketSpecs = buildBucketSpecs(mode, normalizedWeekStart, selectedMonth, selectedYear)
        val bucketCount = bucketSpecs.size
        val bucketExpense = LongArray(bucketCount)
        val bucketIncome = LongArray(bucketCount)
        val bucketActive = LongArray(bucketCount)
        val bucketTxCount = IntArray(bucketCount)
        val bucketCatMaps = Array(bucketCount) { LinkedHashMap<Long, Long>() }
        val bucketDetailTxs = Array(bucketCount) { mutableListOf<LedgerTransaction>() }

        fun findBucketIndex(tx: LedgerTransaction): Int {
            val localDate = LedgerDateTimeHelper.epochMillisToLocalDate(tx.occurredAt, zoneId)
            return when (mode) {
                StatsPeriodMode.WEEK ->
                    ChronoUnit.DAYS.between(normalizedWeekStart, localDate).toInt().coerceIn(0, bucketCount - 1)
                StatsPeriodMode.YEAR ->
                    (localDate.monthValue - 1).coerceIn(0, 11)
                StatsPeriodMode.MONTH -> {
                    val found = bucketSpecs.indexOfFirst {
                        !localDate.isBefore(it.startDate) && !localDate.isAfter(it.endDateInclusive)
                    }
                    if (found >= 0) found else 0
                }
            }
        }

        for (tx in currentInRange) {
            val idx = findBucketIndex(tx)
            when (tx.type) {
                TransactionType.EXPENSE -> bucketExpense[idx] += tx.amountCents
                TransactionType.INCOME -> bucketIncome[idx] += tx.amountCents
            }
            if (viewMode == StatsViewMode.COMPARE) {
                bucketTxCount[idx] += 1
                bucketDetailTxs[idx].add(tx)
            }
        }

        if (viewMode != StatsViewMode.COMPARE) {
            for (tx in filteredOfActiveType) {
                val idx = findBucketIndex(tx)
                bucketActive[idx] += tx.amountCents
                bucketTxCount[idx] += 1
                val catMap = bucketCatMaps[idx]
                catMap[tx.category.id] = (catMap[tx.category.id] ?: 0L) + tx.amountCents
                bucketDetailTxs[idx].add(tx)
            }
        } else {
            for (i in 0 until bucketCount) {
                bucketActive[i] = maxOf(bucketExpense[i], bucketIncome[i])
            }
        }

        val trendPoints = bucketSpecs.map { spec ->
            TrendBucketPoint(
                index = spec.index,
                shortLabel = spec.shortLabel,
                fullLabel = spec.fullLabel,
                startDate = spec.startDate,
                endDateInclusive = spec.endDateInclusive,
                expenseCents = bucketExpense[spec.index],
                incomeCents = bucketIncome[spec.index],
                activeAmountCents = bucketActive[spec.index],
                categoryAmountsCents = bucketCatMaps[spec.index].toMap(),
                transactionCount = bucketTxCount[spec.index],
            )
        }

        // Category breakdown always reflects the full activeType in period (for ALL view)
        val byCategory = LinkedHashMap<Long, MutableList<LedgerTransaction>>()
        for (tx in allOfActiveType) {
            byCategory.getOrPut(tx.category.id) { mutableListOf() }.add(tx)
        }
        val breakdown = byCategory.values
            .map { groupTxs ->
                val cat = groupTxs.first().category
                var sumCents = 0L
                for (tx in groupTxs) sumCents += tx.amountCents
                val sharePermille = computePermille(sumCents, grandTypeTotal)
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

        val validBucketIdx = selectedBucketIndex?.takeIf { it in 0 until bucketCount }
        val detailTxs = when {
            validBucketIdx != null -> bucketDetailTxs[validBucketIdx].toList()
            viewMode == StatsViewMode.COMPARE -> currentInRange
            else -> filteredOfActiveType
        }

        // Previous period comparison baseline (respecting activeType & effectiveFilterIds)
        var prevPeriodExpense = 0L
        var prevPeriodIncome = 0L
        var prevPeriodFilteredSingle = 0L
        for (tx in prevInRange) {
            when (tx.type) {
                TransactionType.EXPENSE -> prevPeriodExpense += tx.amountCents
                TransactionType.INCOME -> prevPeriodIncome += tx.amountCents
            }
            if (tx.type == activeType && (effectiveFilterIds.isEmpty() || tx.category.id in effectiveFilterIds)) {
                prevPeriodFilteredSingle += tx.amountCents
            }
        }

        val periodStartDate = bucketSpecs.first().startDate
        val periodEndDate = bucketSpecs.last().endDateInclusive
        val shortPeriodName = when (mode) {
            StatsPeriodMode.WEEK -> "本周"
            StatsPeriodMode.MONTH -> "本月"
            StatsPeriodMode.YEAR -> "本年"
        }
        val prevPeriodName = when (mode) {
            StatsPeriodMode.WEEK -> "上周"
            StatsPeriodMode.MONTH -> "上月"
            StatsPeriodMode.YEAR -> "去年"
        }

        val overview = buildOverviewSummary(
            viewMode = viewMode,
            scope = effectiveScope,
            activeType = activeType,
            shortPeriodName = shortPeriodName,
            prevPeriodName = prevPeriodName,
            periodStartDate = periodStartDate,
            periodEndDate = periodEndDate,
            today = today,
            totalIncome = totalIncome,
            totalExpense = totalExpense,
            grandTypeTotal = grandTypeTotal,
            activeSingleTotal = activeTotal,
            filteredSingleTxCount = filteredOfActiveType.size,
            allPeriodTxCount = currentInRange.size,
            prevPeriodExpense = prevPeriodExpense,
            prevPeriodFilteredSingle = prevPeriodFilteredSingle,
            selectedCategoryIds = effectiveFilterIds,
            breakdown = breakdown,
            categoryNameById = categoryNameById,
            trendPoints = trendPoints,
            selectedBucketIndex = validBucketIdx,
        )

        val rawChartMax = if (viewMode == StatsViewMode.COMPARE) {
            trendPoints.maxOfOrNull { maxOf(it.expenseCents, it.incomeCents) } ?: 0L
        } else {
            trendPoints.maxOfOrNull { it.activeAmountCents } ?: 0L
        }

        return StatsReport(
            mode = mode,
            viewMode = viewMode,
            scope = effectiveScope,
            selectedWeekStart = normalizedWeekStart,
            selectedMonth = selectedMonth,
            selectedYear = selectedYear,
            periodLabel = formatPeriodLabel(mode, normalizedWeekStart, selectedMonth, selectedYear, today),
            selectedCategoryIds = effectiveFilterIds,
            selectedBucketIndex = validBucketIdx,
            totalExpenseCents = totalExpense,
            totalIncomeCents = totalIncome,
            balanceCents = totalIncome - totalExpense,
            activeTotalCents = activeTotal,
            trendPoints = trendPoints,
            categoryBreakdown = breakdown,
            detailTransactions = detailTxs,
            overview = overview,
            axisScale = computeAxisScale(rawChartMax),
        )
    }

    private fun matchesScope(tx: LedgerTransaction, scope: StatsLedgerScope): Boolean = when (scope) {
        StatsLedgerScope.ALL -> true
        StatsLedgerScope.DAILY -> !tx.isPeriodicFixed
        StatsLedgerScope.FIXED -> tx.isPeriodicFixed
    }

    private fun buildOverviewSummary(
        viewMode: StatsViewMode,
        scope: StatsLedgerScope,
        activeType: TransactionType,
        shortPeriodName: String,
        prevPeriodName: String,
        periodStartDate: LocalDate,
        periodEndDate: LocalDate,
        today: LocalDate,
        totalIncome: Long,
        totalExpense: Long,
        grandTypeTotal: Long,
        activeSingleTotal: Long,
        filteredSingleTxCount: Int,
        allPeriodTxCount: Int,
        prevPeriodExpense: Long,
        prevPeriodFilteredSingle: Long,
        selectedCategoryIds: Set<Long>,
        breakdown: List<CategoryBreakdownItem>,
        categoryNameById: Map<Long, String>,
        trendPoints: List<TrendBucketPoint>,
        selectedBucketIndex: Int?,
    ): StatsOverviewSummary {
        val focusedBucket = selectedBucketIndex?.let { trendPoints[it] }
        val isFocused = focusedBucket != null
        val days = if (focusedBucket != null) {
            elapsedDays(focusedBucket.startDate, focusedBucket.endDateInclusive, today)
        } else {
            elapsedDays(periodStartDate, periodEndDate, today)
        }

        if (viewMode == StatsViewMode.COMPARE) {
            val inc = focusedBucket?.incomeCents ?: totalIncome
            val exp = focusedBucket?.expenseCents ?: totalExpense
            val bal = inc - exp
            val txCount = focusedBucket?.transactionCount ?: allPeriodTxCount
            val prevExpBaseline = if (focusedBucket != null) {
                if (focusedBucket.index > 0) trendPoints[focusedBucket.index - 1].expenseCents else 0L
            } else {
                prevPeriodExpense
            }
            val momLabel = if (isFocused) "支出较上期" else "支出较$prevPeriodName"
            val savingsRate = if (inc > 0L) computeSignedPermille(bal, inc) else null
            val title = if (focusedBucket != null) {
                "${focusedBucket.fullLabel} · 收支详情"
            } else {
                "${shortPeriodName}收支对比"
            }
            return StatsOverviewSummary(
                title = title,
                isBucketFocused = isFocused,
                primaryAmountCents = bal,
                incomeCents = inc,
                expenseCents = exp,
                balanceCents = bal,
                dailyAverageCents = if (days > 0) (exp + days / 2L) / days else 0L,
                transactionCount = txCount,
                elapsedDays = days,
                momLabel = momLabel,
                momDeltaPermille = computeDeltaPermille(exp, prevExpBaseline),
                savingsRatePermille = savingsRate,
                shareOfTypePermille = null,
            )
        }

        val typeLabel = if (activeType == TransactionType.INCOME) "收入" else "支出"
        val singleAmount = focusedBucket?.activeAmountCents ?: activeSingleTotal
        val txCount = focusedBucket?.transactionCount ?: filteredSingleTxCount
        val prevBaseline = if (focusedBucket != null) {
            if (focusedBucket.index > 0) trendPoints[focusedBucket.index - 1].activeAmountCents else 0L
        } else {
            prevPeriodFilteredSingle
        }
        val catSuffix = when {
            selectedCategoryIds.isEmpty() -> ""
            selectedCategoryIds.size == 1 -> {
                val catId = selectedCategoryIds.first()
                val name = breakdown.firstOrNull { it.category.id == catId }?.category?.name
                    ?: categoryNameById[catId]
                if (name != null) " · $name" else ""
            }
            else -> " · 已选${selectedCategoryIds.size}分类"
        }
        val title = if (focusedBucket != null) {
            val scopeTag = when (scope) {
                StatsLedgerScope.ALL -> ""
                StatsLedgerScope.DAILY -> "日常"
                StatsLedgerScope.FIXED -> "固定"
            }
            "${focusedBucket.fullLabel}$catSuffix$scopeTag$typeLabel"
        } else {
            val prefix = when {
                selectedCategoryIds.isNotEmpty() -> ""
                scope == StatsLedgerScope.DAILY -> "日常"
                scope == StatsLedgerScope.FIXED -> "固定"
                else -> "总"
            }
            "$shortPeriodName$prefix$typeLabel$catSuffix"
        }
        val shareDenominator = if (focusedBucket != null) {
            if (activeType == TransactionType.INCOME) focusedBucket.incomeCents else focusedBucket.expenseCents
        } else {
            grandTypeTotal
        }
        val sharePermille = if (selectedCategoryIds.isNotEmpty() && shareDenominator > 0L) {
            computePermille(singleAmount, shareDenominator)
        } else {
            null
        }
        return StatsOverviewSummary(
            title = title,
            isBucketFocused = isFocused,
            primaryAmountCents = singleAmount,
            incomeCents = focusedBucket?.incomeCents ?: totalIncome,
            expenseCents = focusedBucket?.expenseCents ?: totalExpense,
            balanceCents = (focusedBucket?.incomeCents ?: totalIncome) - (focusedBucket?.expenseCents ?: totalExpense),
            dailyAverageCents = if (days > 0) (singleAmount + days / 2L) / days else 0L,
            transactionCount = txCount,
            elapsedDays = days,
            momLabel = if (isFocused) "较上期" else "较$prevPeriodName",
            momDeltaPermille = computeDeltaPermille(singleAmount, prevBaseline),
            savingsRatePermille = null,
            shareOfTypePermille = sharePermille,
        )
    }

    private fun computePermille(partCents: Long, totalCents: Long): Int {
        if (totalCents <= 0L || partCents <= 0L) return 0
        return (((partCents * 1000L) + (totalCents / 2L)) / totalCents)
            .toInt()
            .coerceIn(0, 1000)
    }

    private fun computeSignedPermille(partCents: Long, totalCents: Long): Int {
        if (totalCents <= 0L) return 0
        val half = if (partCents >= 0L) totalCents / 2L else -(totalCents / 2L)
        return (((partCents * 1000L) + half) / totalCents)
            .toInt()
            .coerceIn(-999_999, 999_999)
    }

    private fun computeDeltaPermille(currentCents: Long, previousCents: Long): Int? {
        if (previousCents <= 0L) return null
        val diff = currentCents - previousCents
        val half = if (diff >= 0L) previousCents / 2L else -(previousCents / 2L)
        return (((diff * 1000L) + half) / previousCents)
            .toInt()
            .coerceIn(-999_999, 999_999)
    }
}
