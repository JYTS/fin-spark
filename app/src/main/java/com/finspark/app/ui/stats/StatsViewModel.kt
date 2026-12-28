package com.finspark.app.ui.stats

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.finspark.app.data.repository.CategoryRepository
import com.finspark.app.data.repository.TransactionRepository
import com.finspark.app.domain.calculator.LedgerDateTimeHelper
import com.finspark.app.domain.calculator.StatsLedgerScope
import com.finspark.app.domain.calculator.StatsPeriodCalculator
import com.finspark.app.domain.calculator.StatsPeriodMode
import com.finspark.app.domain.calculator.StatsReport
import com.finspark.app.domain.calculator.StatsViewMode
import com.finspark.app.domain.model.Category
import com.finspark.app.domain.model.TransactionType
import java.time.Clock
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update

data class StatsUiState(
    val report: StatsReport,
    val commonCategories: List<Category> = emptyList(),
    val allCategories: List<Category> = emptyList(),
    val isLoaded: Boolean = false,
)

private data class StatsQueryKey(
    val mode: StatsPeriodMode,
    val selectedWeekStart: LocalDate,
    val selectedMonth: YearMonth,
    val selectedYear: Int,
)

private data class StatsControlState(
    val mode: StatsPeriodMode = StatsPeriodMode.MONTH,
    val viewMode: StatsViewMode = StatsViewMode.EXPENSE,
    val expenseScope: StatsLedgerScope = StatsLedgerScope.DAILY,
    val incomeScope: StatsLedgerScope = StatsLedgerScope.ALL,
    val selectedWeekStart: LocalDate,
    val selectedMonth: YearMonth,
    val selectedYear: Int,
    val selectedCategoryIds: Set<Long> = emptySet(),
    val selectedBucketIndex: Int? = null,
) {
    val activeScope: StatsLedgerScope
        get() = when (viewMode) {
            StatsViewMode.EXPENSE -> expenseScope
            StatsViewMode.INCOME -> incomeScope
            StatsViewMode.COMPARE -> StatsLedgerScope.ALL
        }
}

@OptIn(ExperimentalCoroutinesApi::class)
class StatsViewModel(
    private val transactionRepository: TransactionRepository,
    private val categoryRepository: CategoryRepository,
    private val clock: Clock,
    private val zoneId: ZoneId,
    computeDispatcher: CoroutineDispatcher = Dispatchers.Default,
) : ViewModel() {

    private val initialToday: LocalDate = LedgerDateTimeHelper.epochMillisToLocalDate(clock.millis(), zoneId)
    private val initialWeekStart: LocalDate = StatsPeriodCalculator.weekStartMonday(initialToday)
    private val initialMonth: YearMonth = YearMonth.from(initialToday)

    private val controlState = MutableStateFlow(
        StatsControlState(
            mode = StatsPeriodMode.MONTH,
            viewMode = StatsViewMode.EXPENSE,
            selectedWeekStart = initialWeekStart,
            selectedMonth = initialMonth,
            selectedYear = initialToday.year,
        ),
    )

    private val keyedTransactionsFlow = controlState
        .map { StatsQueryKey(it.mode, it.selectedWeekStart, it.selectedMonth, it.selectedYear) }
        .distinctUntilChanged()
        .flatMapLatest { key ->
            val (start, endExclusive) = StatsPeriodCalculator.combinedQueryRangeMillis(
                mode = key.mode,
                selectedWeekStart = key.selectedWeekStart,
                selectedMonth = key.selectedMonth,
                selectedYear = key.selectedYear,
                zoneId = zoneId,
            )
            transactionRepository.observeByRange(start, endExclusive).map { txs -> key to txs }
        }

    private val expenseCategoriesFlow = categoryRepository.observeAllByType(TransactionType.EXPENSE)
    private val incomeCategoriesFlow = categoryRepository.observeAllByType(TransactionType.INCOME)

    val uiState: StateFlow<StatsUiState> = combine(
        controlState,
        keyedTransactionsFlow,
        expenseCategoriesFlow,
        incomeCategoriesFlow,
    ) { control, (txKey, txs), expenseCats, incomeCats ->
        val expectedKey = StatsQueryKey(
            mode = control.mode,
            selectedWeekStart = control.selectedWeekStart,
            selectedMonth = control.selectedMonth,
            selectedYear = control.selectedYear,
        )
        if (txKey != expectedKey) return@combine null

        val today = LedgerDateTimeHelper.epochMillisToLocalDate(clock.millis(), zoneId)
        val typeCats = if (control.viewMode == StatsViewMode.INCOME) incomeCats else expenseCats
        val validCatIds = typeCats.mapTo(HashSet()) { it.id }
        val sanitizedSelectedIds = if (control.viewMode == StatsViewMode.COMPARE) {
            emptySet()
        } else {
            control.selectedCategoryIds.filterTo(LinkedHashSet()) { it in validCatIds }
        }

        val report = StatsPeriodCalculator.buildStatsReport(
            mode = control.mode,
            viewMode = control.viewMode,
            selectedWeekStart = control.selectedWeekStart,
            selectedMonth = control.selectedMonth,
            selectedYear = control.selectedYear,
            selectedCategoryIds = sanitizedSelectedIds,
            selectedBucketIndex = control.selectedBucketIndex,
            transactions = txs,
            zoneId = zoneId,
            today = today,
            categoryNameById = typeCats.associate { it.id to it.name },
            scope = control.activeScope,
        )

        // All selectable categories: active categories + any archived category present in this period's transactions
        val periodCategoryIds = report.categoryBreakdown.mapTo(HashSet()) { it.category.id }
        val selectableCategories = typeCats
            .filter { !it.isArchived || it.id in periodCategoryIds || it.id in sanitizedSelectedIds }
            .sortedWith(compareBy<Category> { it.isArchived }.thenBy { it.sortOrder }.thenBy { it.id })

        // Common strip categories: top used in period first, topped up to 4 from active sortOrder,
        // plus any actively selected category outside the top 4 so users always see their active chips.
        val commonOrdered = LinkedHashMap<Long, Category>()
        for (item in report.categoryBreakdown) {
            if (commonOrdered.size >= COMMON_STRIP_COUNT) break
            commonOrdered[item.category.id] = item.category
        }
        for (cat in selectableCategories) {
            if (commonOrdered.size >= COMMON_STRIP_COUNT) break
            if (!cat.isArchived) commonOrdered.putIfAbsent(cat.id, cat)
        }
        for (cat in selectableCategories) {
            if (cat.id in sanitizedSelectedIds) {
                commonOrdered.putIfAbsent(cat.id, cat)
            }
        }

        StatsUiState(
            report = report,
            commonCategories = commonOrdered.values.toList(),
            allCategories = selectableCategories,
            isLoaded = true,
        )
    }.filterNotNull().flowOn(computeDispatcher).stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = StatsUiState(
            report = StatsPeriodCalculator.buildStatsReport(
                mode = StatsPeriodMode.MONTH,
                viewMode = StatsViewMode.EXPENSE,
                selectedWeekStart = initialWeekStart,
                selectedMonth = initialMonth,
                selectedYear = initialToday.year,
                selectedCategoryIds = emptySet(),
                selectedBucketIndex = null,
                transactions = emptyList(),
                zoneId = zoneId,
                today = initialToday,
                scope = StatsLedgerScope.DAILY,
            ),
            isLoaded = false,
        ),
    )

    fun selectMode(mode: StatsPeriodMode) {
        controlState.update { state ->
            when {
                state.mode == mode -> state
                state.viewMode == StatsViewMode.COMPARE -> state
                mode == StatsPeriodMode.WEEK && state.viewMode != StatsViewMode.EXPENSE -> state
                else -> {
                    val syncedYear = when (mode) {
                        StatsPeriodMode.YEAR -> when (state.mode) {
                            StatsPeriodMode.WEEK -> state.selectedWeekStart.year
                            StatsPeriodMode.MONTH -> state.selectedMonth.year
                            StatsPeriodMode.YEAR -> state.selectedYear
                        }
                        else -> state.selectedYear
                    }
                    val syncedMonth = when {
                        mode == StatsPeriodMode.MONTH && state.mode == StatsPeriodMode.WEEK ->
                            YearMonth.from(state.selectedWeekStart)
                        mode == StatsPeriodMode.MONTH && state.mode == StatsPeriodMode.YEAR &&
                            state.selectedMonth.year != state.selectedYear ->
                            YearMonth.of(state.selectedYear, state.selectedMonth.monthValue)
                        else -> state.selectedMonth
                    }
                    val nextExpenseScope = if (
                        mode == StatsPeriodMode.WEEK &&
                        state.viewMode == StatsViewMode.EXPENSE &&
                        state.expenseScope == StatsLedgerScope.FIXED
                    ) {
                        StatsLedgerScope.DAILY
                    } else {
                        state.expenseScope
                    }
                    state.copy(
                        mode = mode,
                        expenseScope = nextExpenseScope,
                        selectedMonth = syncedMonth,
                        selectedYear = syncedYear,
                        selectedBucketIndex = null,
                    )
                }
            }
        }
    }

    fun selectViewMode(viewMode: StatsViewMode) {
        controlState.update { state ->
            if (state.viewMode == viewMode) {
                state
            } else {
                when (viewMode) {
                    StatsViewMode.COMPARE -> {
                        val syncedYear = when (state.mode) {
                            StatsPeriodMode.WEEK -> state.selectedWeekStart.year
                            StatsPeriodMode.MONTH -> state.selectedMonth.year
                            StatsPeriodMode.YEAR -> state.selectedYear
                        }
                        state.copy(
                            viewMode = viewMode,
                            mode = StatsPeriodMode.YEAR,
                            selectedYear = syncedYear,
                            selectedCategoryIds = emptySet(),
                            selectedBucketIndex = null,
                        )
                    }
                    StatsViewMode.INCOME -> {
                        val syncedMode = if (state.mode == StatsPeriodMode.WEEK) {
                            StatsPeriodMode.MONTH
                        } else {
                            state.mode
                        }
                        val syncedMonth = if (state.mode == StatsPeriodMode.WEEK) {
                            YearMonth.from(state.selectedWeekStart)
                        } else {
                            state.selectedMonth
                        }
                        state.copy(
                            viewMode = viewMode,
                            mode = syncedMode,
                            selectedMonth = syncedMonth,
                            selectedCategoryIds = emptySet(),
                            selectedBucketIndex = null,
                        )
                    }
                    StatsViewMode.EXPENSE -> {
                        val nextExpenseScope = if (
                            state.mode == StatsPeriodMode.WEEK &&
                            state.expenseScope == StatsLedgerScope.FIXED
                        ) {
                            StatsLedgerScope.DAILY
                        } else {
                            state.expenseScope
                        }
                        state.copy(
                            viewMode = viewMode,
                            expenseScope = nextExpenseScope,
                            selectedCategoryIds = emptySet(),
                            selectedBucketIndex = null,
                        )
                    }
                }
            }
        }
    }

    fun selectScope(scope: StatsLedgerScope) {
        controlState.update { state ->
            when (state.viewMode) {
                StatsViewMode.COMPARE -> state
                StatsViewMode.EXPENSE -> {
                    val effective = if (state.mode == StatsPeriodMode.WEEK && scope == StatsLedgerScope.FIXED) {
                        StatsLedgerScope.DAILY
                    } else {
                        scope
                    }
                    if (state.expenseScope == effective) {
                        state
                    } else {
                        state.copy(expenseScope = effective, selectedBucketIndex = null)
                    }
                }
                StatsViewMode.INCOME -> {
                    if (state.incomeScope == scope) {
                        state
                    } else {
                        state.copy(incomeScope = scope, selectedBucketIndex = null)
                    }
                }
            }
        }
    }

    fun previousPeriod() {
        controlState.update { state ->
            when (state.mode) {
                StatsPeriodMode.WEEK -> {
                    val prevWeek = state.selectedWeekStart.minusWeeks(1)
                    state.copy(
                        selectedWeekStart = prevWeek,
                        selectedMonth = YearMonth.from(prevWeek),
                        selectedYear = prevWeek.year,
                        selectedBucketIndex = null,
                    )
                }
                StatsPeriodMode.MONTH -> {
                    val prev = state.selectedMonth.minusMonths(1)
                    state.copy(
                        selectedMonth = prev,
                        selectedYear = prev.year,
                        selectedBucketIndex = null,
                    )
                }
                StatsPeriodMode.YEAR -> state.copy(
                    selectedYear = state.selectedYear - 1,
                    selectedBucketIndex = null,
                )
            }
        }
    }

    fun nextPeriod() {
        controlState.update { state ->
            when (state.mode) {
                StatsPeriodMode.WEEK -> {
                    val nextWeek = state.selectedWeekStart.plusWeeks(1)
                    state.copy(
                        selectedWeekStart = nextWeek,
                        selectedMonth = YearMonth.from(nextWeek),
                        selectedYear = nextWeek.year,
                        selectedBucketIndex = null,
                    )
                }
                StatsPeriodMode.MONTH -> {
                    val next = state.selectedMonth.plusMonths(1)
                    state.copy(
                        selectedMonth = next,
                        selectedYear = next.year,
                        selectedBucketIndex = null,
                    )
                }
                StatsPeriodMode.YEAR -> state.copy(
                    selectedYear = state.selectedYear + 1,
                    selectedBucketIndex = null,
                )
            }
        }
    }

    fun toggleCategoryFilter(categoryId: Long) {
        controlState.update { state ->
            if (state.viewMode == StatsViewMode.COMPARE) return@update state
            val updated = if (categoryId in state.selectedCategoryIds) {
                state.selectedCategoryIds - categoryId
            } else {
                state.selectedCategoryIds + categoryId
            }
            state.copy(selectedCategoryIds = updated)
        }
    }

    fun selectSingleCategory(categoryId: Long) {
        controlState.update { state ->
            if (state.viewMode == StatsViewMode.COMPARE) return@update state
            state.copy(
                selectedCategoryIds = setOf(categoryId),
                selectedBucketIndex = null,
            )
        }
    }

    fun clearCategoryFilters() {
        controlState.update { it.copy(selectedCategoryIds = emptySet()) }
    }

    fun toggleBucketSelection(bucketIndex: Int) {
        controlState.update { state ->
            val next = if (state.selectedBucketIndex == bucketIndex) null else bucketIndex
            state.copy(selectedBucketIndex = next)
        }
    }

    fun clearBucketSelection() {
        controlState.update { it.copy(selectedBucketIndex = null) }
    }

    companion object {
        private const val COMMON_STRIP_COUNT = 4
    }
}
