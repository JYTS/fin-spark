package com.finspark.app.ui.ledger

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.finspark.app.data.repository.TransactionRepository
import com.finspark.app.domain.calculator.DayLedgerGroup
import com.finspark.app.domain.calculator.LedgerDateTimeHelper
import com.finspark.app.domain.calculator.LedgerPeriodCalculator
import java.time.Clock
import java.time.YearMonth
import java.time.ZoneId
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

data class LedgerHomeUiState(
    val selectedMonth: YearMonth,
    val totalExpenseCents: Long = 0L,
    val totalIncomeCents: Long = 0L,
    val balanceCents: Long = 0L,
    val dayGroups: List<DayLedgerGroup> = emptyList(),
    val isLoaded: Boolean = false,
)

@OptIn(ExperimentalCoroutinesApi::class)
class LedgerHomeViewModel(
    private val transactionRepository: TransactionRepository,
    private val clock: Clock,
    private val zoneId: ZoneId,
    computeDispatcher: CoroutineDispatcher = Dispatchers.Default,
) : ViewModel() {

    private val selectedMonth = MutableStateFlow(
        LedgerDateTimeHelper.epochMillisToYearMonth(clock.millis(), zoneId),
    )

    val uiState: StateFlow<LedgerHomeUiState> = selectedMonth
        .flatMapLatest { month ->
            val (startInclusive, endExclusive) = LedgerDateTimeHelper.monthRangeMillis(month, zoneId)
            transactionRepository.observeByRange(startInclusive, endExclusive).map { txs ->
                val summary = LedgerPeriodCalculator.buildMonthSummary(month, txs, zoneId)
                LedgerHomeUiState(
                    selectedMonth = month,
                    totalExpenseCents = summary.totalExpenseCents,
                    totalIncomeCents = summary.totalIncomeCents,
                    balanceCents = summary.balanceCents,
                    dayGroups = summary.dayGroups,
                    isLoaded = true,
                )
            }
        }
        .flowOn(computeDispatcher)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = LedgerHomeUiState(selectedMonth = selectedMonth.value),
        )

    fun previousMonth() {
        selectedMonth.value = selectedMonth.value.minusMonths(1)
    }

    fun nextMonth() {
        selectedMonth.value = selectedMonth.value.plusMonths(1)
    }

    fun selectMonth(yearMonth: YearMonth) {
        selectedMonth.value = yearMonth
    }
}
