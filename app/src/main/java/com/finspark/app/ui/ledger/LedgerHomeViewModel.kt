package com.finspark.app.ui.ledger

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.finspark.app.data.local.prefs.EncryptedSettingsStore
import com.finspark.app.data.local.prefs.HomeHeroDisplayMode
import com.finspark.app.data.repository.TransactionRepository
import com.finspark.app.domain.calculator.DayLedgerGroup
import com.finspark.app.domain.calculator.HomeHeroCalculator
import com.finspark.app.domain.calculator.HomeHeroSummary
import com.finspark.app.domain.calculator.LedgerDateTimeHelper
import com.finspark.app.domain.calculator.LedgerPeriodCalculator
import com.finspark.app.domain.model.LedgerTransaction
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
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class LedgerHomeUiState(
    val selectedMonth: YearMonth,
    val totalExpenseCents: Long = 0L,
    val totalIncomeCents: Long = 0L,
    val balanceCents: Long = 0L,
    val dailyExpenseCents: Long = 0L,
    val fixedExpenseCents: Long = 0L,
    val fixedIncomeCents: Long = 0L,
    val fixedTransactions: List<LedgerTransaction> = emptyList(),
    val dayGroups: List<DayLedgerGroup> = emptyList(),
    val heroSummary: HomeHeroSummary = HomeHeroSummary(),
    val heroMode: HomeHeroDisplayMode = HomeHeroDisplayMode.DONUT,
    val today: LocalDate = LocalDate.now(),
    val isLoaded: Boolean = false,
)

@OptIn(ExperimentalCoroutinesApi::class)
class LedgerHomeViewModel(
    private val transactionRepository: TransactionRepository,
    private val clock: Clock,
    private val zoneId: ZoneId,
    computeDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val encryptedSettingsStore: EncryptedSettingsStore? = null,
) : ViewModel() {

    private val selectedMonth = MutableStateFlow(
        LedgerDateTimeHelper.epochMillisToYearMonth(clock.millis(), zoneId),
    )

    private val fallbackHeroMode = MutableStateFlow(HomeHeroDisplayMode.DONUT)

    private val heroModeFlow = encryptedSettingsStore?.observeHomeHeroMode() ?: fallbackHeroMode

    val uiState: StateFlow<LedgerHomeUiState> = combine(
        selectedMonth.flatMapLatest { month ->
            val (startInclusive, endExclusive) = LedgerDateTimeHelper.monthRangeMillis(month, zoneId)
            transactionRepository.observeByRange(startInclusive, endExclusive)
                .map { txs -> month to txs }
        },
        heroModeFlow,
    ) { (month, txs), heroMode ->
        val today = LedgerDateTimeHelper.epochMillisToLocalDate(clock.millis(), zoneId)
        val summary = LedgerPeriodCalculator.buildMonthSummary(month, txs, zoneId)
        val heroSummary = HomeHeroCalculator.build(summary, today)
        LedgerHomeUiState(
            selectedMonth = month,
            totalExpenseCents = summary.totalExpenseCents,
            totalIncomeCents = summary.totalIncomeCents,
            balanceCents = summary.balanceCents,
            dailyExpenseCents = summary.dailyExpenseCents,
            fixedExpenseCents = summary.fixedExpenseCents,
            fixedIncomeCents = summary.fixedIncomeCents,
            fixedTransactions = summary.fixedTransactions,
            dayGroups = summary.dayGroups,
            heroSummary = heroSummary,
            heroMode = heroMode,
            today = today,
            isLoaded = true,
        )
    }
        .flowOn(computeDispatcher)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = LedgerHomeUiState(
                selectedMonth = selectedMonth.value,
                today = LedgerDateTimeHelper.epochMillisToLocalDate(clock.millis(), zoneId),
            ),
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

    fun setHeroMode(mode: HomeHeroDisplayMode) {
        if (encryptedSettingsStore != null) {
            viewModelScope.launch {
                encryptedSettingsStore.setHomeHeroMode(mode)
            }
        } else {
            fallbackHeroMode.value = mode
        }
    }
}
