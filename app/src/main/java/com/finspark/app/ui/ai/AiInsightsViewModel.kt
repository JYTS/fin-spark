package com.finspark.app.ui.ai

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.finspark.app.ai.client.AiClientResult
import com.finspark.app.ai.client.OpenAiCompatibleClient
import com.finspark.app.ai.report.AiInsightsPeriod
import com.finspark.app.ai.report.AiReportPromptBuilder
import com.finspark.app.data.local.prefs.EncryptedSettingsStore
import com.finspark.app.data.repository.AiRepository
import com.finspark.app.data.repository.StoredAiReport
import com.finspark.app.data.repository.TransactionRepository
import com.finspark.app.domain.calculator.LedgerDateTimeHelper
import com.finspark.app.domain.calculator.LocalInsightsSnapshot
import com.finspark.app.domain.calculator.SpendingPatternAnalyzer
import com.finspark.app.domain.calculator.StatsPeriodCalculator
import java.time.Clock
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ResolvedInsightsPeriodWindow(
    val period: AiInsightsPeriod,
    val startDate: LocalDate,
    val endDateInclusive: LocalDate,
    val periodStartMillis: Long,
    val periodEndExclusiveMillis: Long,
    val prevStartMillis: Long,
    val prevEndExclusiveMillis: Long,
    val lookbackStartMillis: Long,
    val periodRangeLabel: String,
)

data class AiInsightsUiState(
    val selectedPeriod: AiInsightsPeriod = AiInsightsPeriod.THIS_MONTH,
    val periodRangeLabel: String = "",
    val hasTextProfile: Boolean = false,
    val activeModelName: String? = null,
    val localSnapshot: LocalInsightsSnapshot = LocalInsightsSnapshot(
        periodExpenseCents = 0L,
        periodIncomeCents = 0L,
        periodBalanceCents = 0L,
        periodTransactionCount = 0,
        previousExpenseCents = 0L,
        previousIncomeCents = 0L,
        expenseMomDeltaPermille = null,
        topExpenseCategories = emptyList(),
        latteFactors = emptyList(),
        suspectedSubscriptions = emptyList(),
        topSingleExpenses = emptyList(),
    ),
    val customFocusInput: String = "",
    val cachedReport: StoredAiReport? = null,
    val isGenerating: Boolean = false,
    val errorMessage: String? = null,
)

private data class AiInsightsLocalState(
    val selectedPeriod: AiInsightsPeriod = AiInsightsPeriod.THIS_MONTH,
    val customFocusInput: String = "",
    val isGenerating: Boolean = false,
    val errorMessage: String? = null,
)

@OptIn(ExperimentalCoroutinesApi::class)
class AiInsightsViewModel(
    private val transactionRepository: TransactionRepository,
    private val aiRepository: AiRepository,
    private val encryptedSettingsStore: EncryptedSettingsStore,
    private val openAiCompatibleClient: OpenAiCompatibleClient,
    private val spendingPatternAnalyzer: SpendingPatternAnalyzer,
    private val reportPromptBuilder: AiReportPromptBuilder,
    private val clock: Clock,
    private val zoneId: ZoneId,
    computeDispatcher: CoroutineDispatcher = Dispatchers.Default,
) : ViewModel() {

    private val localState = MutableStateFlow(AiInsightsLocalState())
    var customFocusInputState by mutableStateOf("")
        private set
    private var activeGenJob: Job? = null
    private var genSeq: Long = 0L

    private val selectedPeriodFlow = localState
        .map { it.selectedPeriod }
        .distinctUntilChanged()

    private val windowRefreshTrigger = MutableStateFlow(0L)

    private val periodWindowFlow = combine(
        selectedPeriodFlow,
        windowRefreshTrigger,
    ) { period, _ ->
        resolvePeriodWindow(period, LocalDate.now(clock.withZone(zoneId)), zoneId)
    }

    private val localSnapshotFlow = periodWindowFlow.flatMapLatest { window ->
        // Single wider Room observation covering both previous period and 4-month subscription lookback
        transactionRepository.observeByRange(window.lookbackStartMillis, window.periodEndExclusiveMillis)
            .map { allLookbackTxs ->
                val currentTxs = allLookbackTxs.filter {
                    it.occurredAt >= window.periodStartMillis && it.occurredAt < window.periodEndExclusiveMillis
                }
                val prevTxs = allLookbackTxs.filter {
                    it.occurredAt >= window.prevStartMillis && it.occurredAt < window.prevEndExclusiveMillis
                }
                window to spendingPatternAnalyzer.analyzePeriodInsights(
                    periodTransactions = currentTxs,
                    previousPeriodTransactions = prevTxs,
                    subscriptionLookbackTransactions = allLookbackTxs,
                    zoneId = zoneId,
                )
            }
    }.flowOn(computeDispatcher)

    private val cachedReportFlow = periodWindowFlow.flatMapLatest { window ->
        aiRepository.observeReport(
            reportType = window.period.reportType,
            periodStart = window.periodStartMillis,
            periodEnd = window.periodEndExclusiveMillis,
        ).map { report -> window.period to report }
    }

    private val profilesFlow = encryptedSettingsStore.observeAiProfiles()

    val uiState: StateFlow<AiInsightsUiState> = combine(
        localSnapshotFlow,
        cachedReportFlow,
        profilesFlow,
        localState,
    ) { (window, snapshot), (reportPeriod, cachedReport), profilesState, local ->
        if (window.period != local.selectedPeriod || reportPeriod != local.selectedPeriod) {
            return@combine null
        }
        val textProfile = profilesState.config.resolveTextProfile()
        AiInsightsUiState(
            selectedPeriod = local.selectedPeriod,
            periodRangeLabel = window.periodRangeLabel,
            hasTextProfile = textProfile != null,
            activeModelName = textProfile?.let { "${it.name} (${it.modelName})" },
            localSnapshot = snapshot,
            customFocusInput = local.customFocusInput,
            cachedReport = cachedReport,
            isGenerating = local.isGenerating,
            errorMessage = local.errorMessage,
        )
    }.filterNotNull().flowOn(computeDispatcher).stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = AiInsightsUiState(),
    )

    fun selectPeriod(period: AiInsightsPeriod) {
        if (localState.value.selectedPeriod == period) return
        cancelGeneration()
        localState.update { it.copy(selectedPeriod = period, errorMessage = null) }
    }

    fun updateCustomFocus(value: String) {
        val sanitized = value.take(AiReportPromptBuilder.MAX_CUSTOM_FOCUS_LENGTH)
        customFocusInputState = sanitized
        localState.update {
            it.copy(
                customFocusInput = sanitized,
                errorMessage = null,
            )
        }
    }

    fun generateReport() {
        var acquired = false
        localState.update { state ->
            if (state.isGenerating) {
                state
            } else {
                acquired = true
                state.copy(isGenerating = true, errorMessage = null)
            }
        }
        if (!acquired) return
        val mySeq = ++genSeq

        activeGenJob = viewModelScope.launch {
            try {
                val activeProfile = encryptedSettingsStore.getAiProfiles().config.resolveTextProfile()
                if (activeProfile == null) {
                    if (genSeq == mySeq) {
                        localState.update {
                            it.copy(
                                isGenerating = false,
                                errorMessage = "尚未配置 AI 模型，请先前往「设置 → AI 模型配置」添加模型",
                            )
                        }
                    }
                    return@launch
                }

                windowRefreshTrigger.value += 1L
                val window = resolvePeriodWindow(
                    period = localState.value.selectedPeriod,
                    today = LocalDate.now(clock.withZone(zoneId)),
                    zoneId = zoneId,
                )
                // Always await the snapshot matching exact window bounds so date rollovers or rapid switches never send stale data
                val snapshot = localSnapshotFlow.first { (w, _) ->
                    w.period == window.period &&
                        w.periodStartMillis == window.periodStartMillis &&
                        w.periodEndExclusiveMillis == window.periodEndExclusiveMillis
                }.second
                val focus = localState.value.customFocusInput.trim()
                val customRules = encryptedSettingsStore.getAiCustomRules().enabledRules

                val messages = reportPromptBuilder.buildReportMessages(
                    periodLabel = window.period.displayLabel,
                    startDate = window.startDate,
                    endDateInclusive = window.endDateInclusive,
                    snapshot = snapshot,
                    customFocus = focus,
                    customRules = customRules,
                )

                when (val result = openAiCompatibleClient.chatCompletion(activeProfile, messages, tools = null)) {
                    is AiClientResult.Success -> {
                        if (genSeq != mySeq) return@launch
                        val content = result.content.trim()
                        if (content.isEmpty()) {
                            localState.update {
                                it.copy(isGenerating = false, errorMessage = "AI 返回的报告内容为空，请重试")
                            }
                            return@launch
                        }
                        aiRepository.upsertReport(
                            reportType = window.period.reportType,
                            periodStart = window.periodStartMillis,
                            periodEnd = window.periodEndExclusiveMillis,
                            markdownContent = content,
                            modelName = result.model?.ifBlank { null } ?: activeProfile.modelName,
                        )
                        if (genSeq == mySeq) {
                            localState.update { it.copy(isGenerating = false, errorMessage = null) }
                        }
                    }
                    is AiClientResult.Failure -> {
                        if (genSeq == mySeq) {
                            localState.update { it.copy(isGenerating = false, errorMessage = result.userMessage) }
                        }
                    }
                }
            } catch (e: CancellationException) {
                if (genSeq == mySeq) {
                    localState.update { it.copy(isGenerating = false) }
                }
                throw e
            } catch (_: Throwable) {
                if (genSeq == mySeq) {
                    localState.update { it.copy(isGenerating = false, errorMessage = "生成报告时发生异常，请重试") }
                }
            } finally {
                if (genSeq == mySeq) {
                    activeGenJob = null
                }
            }
        }
    }

    fun cancelGeneration() {
        genSeq++
        activeGenJob?.cancel()
        activeGenJob = null
        localState.update { it.copy(isGenerating = false) }
    }

    companion object {
        val QUICK_FOCUS_SUGGESTIONS: List<String> = listOf(
            "重点分析餐饮和外卖开销，给出下月控制建议",
            "帮我排查不必要的小额高频与订阅开销",
            "根据收支结余给出下月预算分配建议",
        )

        fun resolvePeriodWindow(
            period: AiInsightsPeriod,
            today: LocalDate,
            zoneId: ZoneId,
        ): ResolvedInsightsPeriodWindow {
            return when (period) {
                AiInsightsPeriod.THIS_WEEK -> {
                    val monday = StatsPeriodCalculator.weekStartMonday(today)
                    val sunday = monday.plusDays(6)
                    val (startMillis, endExMillis) = StatsPeriodCalculator.weekRangeMillis(monday, zoneId)
                    val (prevStart, prevEndEx) = StatsPeriodCalculator.weekRangeMillis(monday.minusWeeks(1), zoneId)
                    val subStartDate = sunday.minusMonths(4).withDayOfMonth(1)
                    val lookbackStart = minOf(prevStart, subStartDate.atStartOfDay(zoneId).toInstant().toEpochMilli())
                    ResolvedInsightsPeriodWindow(
                        period = period,
                        startDate = monday,
                        endDateInclusive = sunday,
                        periodStartMillis = startMillis,
                        periodEndExclusiveMillis = endExMillis,
                        prevStartMillis = prevStart,
                        prevEndExclusiveMillis = prevEndEx,
                        lookbackStartMillis = lookbackStart,
                        periodRangeLabel = "${monday.monthValue}/${monday.dayOfMonth} - ${sunday.monthValue}/${sunday.dayOfMonth}",
                    )
                }

                AiInsightsPeriod.THIS_MONTH -> {
                    val ym = YearMonth.from(today)
                    val prevYm = ym.minusMonths(1)
                    val (startMillis, endExMillis) = LedgerDateTimeHelper.monthRangeMillis(ym, zoneId)
                    val (prevStart, prevEndEx) = LedgerDateTimeHelper.monthRangeMillis(prevYm, zoneId)
                    val subStart = ym.minusMonths(3).atDay(1).atStartOfDay(zoneId).toInstant().toEpochMilli()
                    ResolvedInsightsPeriodWindow(
                        period = period,
                        startDate = ym.atDay(1),
                        endDateInclusive = ym.atEndOfMonth(),
                        periodStartMillis = startMillis,
                        periodEndExclusiveMillis = endExMillis,
                        prevStartMillis = prevStart,
                        prevEndExclusiveMillis = prevEndEx,
                        lookbackStartMillis = minOf(prevStart, subStart),
                        periodRangeLabel = "${ym.year}年${ym.monthValue}月",
                    )
                }

                AiInsightsPeriod.LAST_MONTH -> {
                    val ym = YearMonth.from(today).minusMonths(1)
                    val prevYm = ym.minusMonths(1)
                    val (startMillis, endExMillis) = LedgerDateTimeHelper.monthRangeMillis(ym, zoneId)
                    val (prevStart, prevEndEx) = LedgerDateTimeHelper.monthRangeMillis(prevYm, zoneId)
                    val subStart = ym.minusMonths(3).atDay(1).atStartOfDay(zoneId).toInstant().toEpochMilli()
                    ResolvedInsightsPeriodWindow(
                        period = period,
                        startDate = ym.atDay(1),
                        endDateInclusive = ym.atEndOfMonth(),
                        periodStartMillis = startMillis,
                        periodEndExclusiveMillis = endExMillis,
                        prevStartMillis = prevStart,
                        prevEndExclusiveMillis = prevEndEx,
                        lookbackStartMillis = minOf(prevStart, subStart),
                        periodRangeLabel = "${ym.year}年${ym.monthValue}月",
                    )
                }
            }
        }
    }
}
