package com.finspark.app.ui.stats

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.finspark.app.data.repository.TransactionRepository
import com.finspark.app.domain.calculator.CategoryBreakdownItem
import com.finspark.app.domain.calculator.LedgerDateTimeHelper
import com.finspark.app.domain.calculator.StatsPeriodCalculator
import com.finspark.app.domain.calculator.StatsPeriodMode
import com.finspark.app.domain.calculator.StatsReport
import com.finspark.app.domain.model.TransactionType
import java.time.Clock
import java.time.YearMonth
import java.time.ZoneId
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update

data class StatsUiState(
    val report: StatsReport,
    val drillDownCategory: CategoryBreakdownItem? = null,
    val isLoaded: Boolean = false,
)

private data class StatsQueryKey(
    val mode: StatsPeriodMode,
    val selectedMonth: YearMonth,
    val selectedYear: Int,
)

private data class StatsControlState(
    val mode: StatsPeriodMode = StatsPeriodMode.MONTH,
    val selectedMonth: YearMonth,
    val selectedYear: Int,
    val selectedType: TransactionType = TransactionType.EXPENSE,
    val drillDownCategoryId: Long? = null,
)

@OptIn(ExperimentalCoroutinesApi::class)
class StatsViewModel(
    private val transactionRepository: TransactionRepository,
    clock: Clock,
    private val zoneId: ZoneId,
) : ViewModel() {

    private val initialMonth = LedgerDateTimeHelper.epochMillisToYearMonth(clock.millis(), zoneId)

    private val controlState = MutableStateFlow(
        StatsControlState(
            selectedMonth = initialMonth,
            selectedYear = initialMonth.year,
        ),
    )

    private val transactionsFlow = controlState
        .map { StatsQueryKey(it.mode, it.selectedMonth, it.selectedYear) }
        .distinctUntilChanged()
        .flatMapLatest { key ->
            val (start, endExclusive) = StatsPeriodCalculator.periodRangeMillis(
                mode = key.mode,
                selectedMonth = key.selectedMonth,
                selectedYear = key.selectedYear,
                zoneId = zoneId,
            )
            transactionRepository.observeByRange(start, endExclusive)
        }

    val uiState: StateFlow<StatsUiState> = combine(
        controlState,
        transactionsFlow,
    ) { control, txs ->
        val report = StatsPeriodCalculator.buildStatsReport(
            mode = control.mode,
            selectedMonth = control.selectedMonth,
            selectedYear = control.selectedYear,
            type = control.selectedType,
            transactions = txs,
            zoneId = zoneId,
        )
        val drillDown = control.drillDownCategoryId?.let { targetId ->
            report.categoryBreakdown.firstOrNull { it.category.id == targetId }
        }
        StatsUiState(
            report = report,
            drillDownCategory = drillDown,
            isLoaded = true,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = StatsUiState(
            report = StatsPeriodCalculator.buildStatsReport(
                mode = StatsPeriodMode.MONTH,
                selectedMonth = initialMonth,
                selectedYear = initialMonth.year,
                type = TransactionType.EXPENSE,
                transactions = emptyList(),
                zoneId = zoneId,
            ),
            isLoaded = false,
        ),
    )

    fun selectMode(mode: StatsPeriodMode) {
        controlState.update { state ->
            if (state.mode == mode) {
                state
            } else {
                val syncedYear = if (mode == StatsPeriodMode.YEAR) state.selectedMonth.year else state.selectedYear
                state.copy(
                    mode = mode,
                    selectedYear = syncedYear,
                    drillDownCategoryId = null,
                )
            }
        }
    }

    fun selectType(type: TransactionType) {
        controlState.update {
            if (it.selectedType == type) it else it.copy(selectedType = type, drillDownCategoryId = null)
        }
    }

    fun previousPeriod() {
        controlState.update { state ->
            when (state.mode) {
                StatsPeriodMode.MONTH -> {
                    val prev = state.selectedMonth.minusMonths(1)
                    state.copy(selectedMonth = prev, selectedYear = prev.year, drillDownCategoryId = null)
                }
                StatsPeriodMode.YEAR -> state.copy(selectedYear = state.selectedYear - 1, drillDownCategoryId = null)
            }
        }
    }

    fun nextPeriod() {
        controlState.update { state ->
            when (state.mode) {
                StatsPeriodMode.MONTH -> {
                    val next = state.selectedMonth.plusMonths(1)
                    state.copy(selectedMonth = next, selectedYear = next.year, drillDownCategoryId = null)
                }
                StatsPeriodMode.YEAR -> state.copy(selectedYear = state.selectedYear + 1, drillDownCategoryId = null)
            }
        }
    }

    fun openCategoryDrillDown(categoryId: Long) {
        controlState.update { it.copy(drillDownCategoryId = categoryId) }
    }

    fun closeCategoryDrillDown() {
        controlState.update { it.copy(drillDownCategoryId = null) }
    }
}
