package com.finspark.app.ui.stats

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.finspark.app.data.local.db.FinSparkDatabase
import com.finspark.app.data.local.db.PrepopulateCallback
import com.finspark.app.data.repository.CategoryRepository
import com.finspark.app.data.repository.SaveTransactionResult
import com.finspark.app.data.repository.TransactionRepository
import com.finspark.app.domain.calculator.StatsLedgerScope
import com.finspark.app.domain.calculator.StatsPeriodCalculator
import com.finspark.app.domain.calculator.StatsPeriodMode
import com.finspark.app.domain.calculator.StatsViewMode
import com.finspark.app.domain.model.Category
import com.finspark.app.domain.model.LedgerTransaction
import com.finspark.app.domain.model.TransactionSource
import com.finspark.app.domain.model.TransactionType
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class StatsCalculatorAndViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private val zone = ZoneId.of("Asia/Shanghai")
    // 2026-12-22 is Tuesday (ISO week starts Mon 2026-12-21, ends Sun 2026-12-27)
    private val fixedToday = LocalDate.of(2026, 12, 22)
    private val fixedClock = Clock.fixed(Instant.parse("2026-12-22T04:00:00Z"), zone)

    private lateinit var database: FinSparkDatabase
    private lateinit var categoryRepo: CategoryRepository
    private lateinit var txRepo: TransactionRepository

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        val context = ApplicationProvider.getApplicationContext<Application>()
        database = Room.inMemoryDatabaseBuilder(context, FinSparkDatabase::class.java)
            .addCallback(PrepopulateCallback())
            .setQueryExecutor { it.run() }
            .setTransactionExecutor { it.run() }
            .allowMainThreadQueries()
            .build()
        categoryRepo = CategoryRepository(database)
        txRepo = TransactionRepository(database, fixedClock)
    }

    @After
    fun tearDown() {
        database.close()
        Dispatchers.resetMain()
    }

    @Test
    fun calculator_buildsWeekDailyMonthNaturalWeeksAndYearMonthlyBuckets() {
        val food = Category(1L, "餐饮", TransactionType.EXPENSE, "food", 0xFF0F766E, 1, false)
        val shop = Category(2L, "购物", TransactionType.EXPENSE, "shopping", 0xFF3B82A6, 2, false)
        val salary = Category(10L, "工资", TransactionType.INCOME, "salary", 0xFF059669, 1, false)

        // Leap year Feb 2024: 1-4, 5-11, 12-18, 19-25, 26-29 (5 natural ISO weeks)
        val feb29 = LocalDate.of(2024, 2, 29).atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
        val mar1 = LocalDate.of(2024, 3, 1).atTime(0, 0).atZone(zone).toInstant().toEpochMilli()
        val jan15 = LocalDate.of(2024, 1, 15).atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
        val txs = listOf(
            sampleTx(1L, 3_000L, TransactionType.EXPENSE, food, feb29),
            sampleTx(2L, 7_000L, TransactionType.EXPENSE, shop, feb29),
            sampleTx(3L, 50_000L, TransactionType.INCOME, salary, feb29),
            // Previous month (Jan 2024) for MoM comparison: 8_000 vs 10_000 -> +25.0%
            sampleTx(4L, 8_000L, TransactionType.EXPENSE, food, jan15),
            // Exact next-month boundary must be excluded from Feb 2024
            sampleTx(5L, 9_999L, TransactionType.EXPENSE, food, mar1),
        )

        val febReport = StatsPeriodCalculator.buildStatsReport(
            mode = StatsPeriodMode.MONTH,
            viewMode = StatsViewMode.EXPENSE,
            selectedWeekStart = LocalDate.of(2024, 2, 26),
            selectedMonth = YearMonth.of(2024, 2),
            selectedYear = 2024,
            selectedCategoryIds = emptySet(),
            selectedBucketIndex = null,
            transactions = txs,
            zoneId = zone,
            today = fixedToday,
        )
        assertEquals(
            listOf("1-4日", "5-11日", "12-18日", "19-25日", "26-29日"),
            febReport.trendPoints.map { it.shortLabel },
        )
        assertEquals(10_000L, febReport.totalExpenseCents)
        assertEquals(50_000L, febReport.totalIncomeCents)
        assertEquals(40_000L, febReport.balanceCents)
        assertEquals(10_000L, febReport.trendPoints[4].activeAmountCents)
        // MoM: (10000 - 8000) / 8000 = +25.0% -> +250 permille
        assertEquals(250, febReport.overview.momDeltaPermille)
        // Elapsed days for historical Feb 2024 = 29; daily avg = round(10000 / 29) = 345 cents
        assertEquals(29, febReport.overview.elapsedDays)
        assertEquals(345L, febReport.overview.dailyAverageCents)
        assertFalse(febReport.showInlineDetails)
        assertEquals(listOf(shop.id, food.id), febReport.categoryBreakdown.map { it.category.id })
        assertEquals(700, febReport.categoryBreakdown[0].sharePermille)
        assertEquals("70.0%", StatsPeriodCalculator.formatSharePermille(febReport.categoryBreakdown[0].sharePermille))

        // WEEK mode: 7 pure-date Monday-Sunday buckets (2026-12-21..2026-12-27)
        val dec21 = LocalDate.of(2026, 12, 21).atTime(10, 0).atZone(zone).toInstant().toEpochMilli()
        val dec22 = LocalDate.of(2026, 12, 22).atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
        val dec15 = LocalDate.of(2026, 12, 15).atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
        val weekReport = StatsPeriodCalculator.buildStatsReport(
            mode = StatsPeriodMode.WEEK,
            viewMode = StatsViewMode.EXPENSE,
            selectedWeekStart = fixedToday,
            selectedMonth = YearMonth.of(2026, 12),
            selectedYear = 2026,
            selectedCategoryIds = emptySet(),
            selectedBucketIndex = null,
            transactions = listOf(
                sampleTx(10L, 4_000L, TransactionType.EXPENSE, food, dec21),
                sampleTx(11L, 2_000L, TransactionType.EXPENSE, shop, dec22),
                sampleTx(12L, 3_000L, TransactionType.EXPENSE, food, dec15), // previous week
            ),
            zoneId = zone,
            today = fixedToday,
        )
        assertEquals(
            listOf("12/21", "12/22", "12/23", "12/24", "12/25", "12/26", "12/27"),
            weekReport.trendPoints.map { it.shortLabel },
        )
        assertEquals(4_000L, weekReport.trendPoints[0].activeAmountCents)
        assertEquals(2_000L, weekReport.trendPoints[1].activeAmountCents)
        // Ongoing week Mon+Tue = 2 elapsed days; 6000 / 2 = 3000 cents daily avg
        assertEquals(2, weekReport.overview.elapsedDays)
        assertEquals(3_000L, weekReport.overview.dailyAverageCents)
        // WoW: (6000 - 3000) / 3000 = +100.0% -> 1000 permille
        assertEquals(1000, weekReport.overview.momDeltaPermille)

        // YEAR mode + COMPARE dual-bar with focused month (Feb) updates overview to Feb balance
        val yearCompareFeb = StatsPeriodCalculator.buildStatsReport(
            mode = StatsPeriodMode.YEAR,
            viewMode = StatsViewMode.COMPARE,
            selectedWeekStart = LocalDate.of(2024, 2, 26),
            selectedMonth = YearMonth.of(2024, 2),
            selectedYear = 2024,
            selectedCategoryIds = emptySet(),
            selectedBucketIndex = 1, // Feb
            transactions = txs,
            zoneId = zone,
            today = fixedToday,
        )
        assertEquals(12, yearCompareFeb.trendPoints.size)
        assertTrue(yearCompareFeb.overview.isBucketFocused)
        assertEquals("2024年2月 · 收支详情", yearCompareFeb.overview.title)
        assertEquals(50_000L, yearCompareFeb.overview.incomeCents)
        assertEquals(10_000L, yearCompareFeb.overview.expenseCents)
        assertEquals(40_000L, yearCompareFeb.overview.balanceCents)
        assertEquals(800, yearCompareFeb.overview.savingsRatePermille) // 80.0%
        assertEquals(250, yearCompareFeb.overview.momDeltaPermille) // Feb exp 10000 vs Jan exp 8000
        assertEquals(3, yearCompareFeb.detailTransactions.size) // 2 expense + 1 income in Feb
    }

    @Test
    fun axisScaleCalculator_producesCleanLongTicks() {
        val zeroScale = StatsPeriodCalculator.computeAxisScale(0L)
        assertEquals(10_000L, zeroScale.maxCents)
        assertEquals(5, zeroScale.ticksCents.size)

        val smallScale = StatsPeriodCalculator.computeAxisScale(6_600L) // ¥66
        assertEquals(8_000L, smallScale.maxCents)
        assertEquals(listOf(0L, 2_000L, 4_000L, 6_000L, 8_000L), smallScale.ticksCents)
        assertEquals("¥80", StatsPeriodCalculator.formatCompactAxisCents(smallScale.maxCents))

        val largeScale = StatsPeriodCalculator.computeAxisScale(1_580_000L) // ¥15,800
        assertEquals(2_000_000L, largeScale.maxCents)
        assertEquals("¥2w", StatsPeriodCalculator.formatCompactAxisCents(largeScale.maxCents))

        // Bar value formatting preserves sub-yuan cents instead of printing "¥0"
        assertEquals("¥0.50", StatsPeriodCalculator.formatCompactBarValueCents(50L))
        assertEquals("¥1.99", StatsPeriodCalculator.formatCompactBarValueCents(199L))
        assertEquals("¥48", StatsPeriodCalculator.formatCompactBarValueCents(4_800L))
    }

    @Test
    fun focusedBucket_scopesCategorySharePermilleToBucketNotWholePeriod() {
        val food = Category(1L, "餐饮", TransactionType.EXPENSE, "food", 0xFF0F766E, 1, false)
        val shop = Category(2L, "购物", TransactionType.EXPENSE, "shopping", 0xFF3B82A6, 2, false)
        val dec21 = LocalDate.of(2026, 12, 21).atTime(10, 0).atZone(zone).toInstant().toEpochMilli()
        val dec22 = LocalDate.of(2026, 12, 22).atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
        val txs = listOf(
            sampleTx(1L, 1_000L, TransactionType.EXPENSE, food, dec21),
            sampleTx(2L, 3_000L, TransactionType.EXPENSE, shop, dec21),
            sampleTx(3L, 2_000L, TransactionType.EXPENSE, food, dec22),
        )

        // Focus Dec 21 with food selected -> food is 1000 / 4000 = 25.0% of Dec 21 (NOT 3000/6000 = 50.0% of week)
        val dec21Focused = StatsPeriodCalculator.buildStatsReport(
            mode = StatsPeriodMode.WEEK,
            viewMode = StatsViewMode.EXPENSE,
            selectedWeekStart = fixedToday,
            selectedMonth = YearMonth.of(2026, 12),
            selectedYear = 2026,
            selectedCategoryIds = setOf(food.id),
            selectedBucketIndex = 0, // Dec 21
            transactions = txs,
            zoneId = zone,
            today = fixedToday,
        )
        assertEquals(250, dec21Focused.overview.shareOfTypePermille)

        // Focus empty Dec 23 -> shareOfTypePermille must be null, not whole-period share
        val dec23Empty = StatsPeriodCalculator.buildStatsReport(
            mode = StatsPeriodMode.WEEK,
            viewMode = StatsViewMode.EXPENSE,
            selectedWeekStart = fixedToday,
            selectedMonth = YearMonth.of(2026, 12),
            selectedYear = 2026,
            selectedCategoryIds = setOf(food.id),
            selectedBucketIndex = 2, // Dec 23 (empty)
            transactions = txs,
            zoneId = zone,
            today = fixedToday,
        )
        assertNull(dec23Empty.overview.shareOfTypePermille)
    }

    @Test
    fun statsViewModel_supportsMultiSelectCategoriesBucketFocusCompareAndLiveDeletion() = runTest(testDispatcher) {
        val expenseCats = categoryRepo.observeActiveByType(TransactionType.EXPENSE).first()
        val food = expenseCats[0]
        val transit = expenseCats[1]
        val salary = categoryRepo.observeActiveByType(TransactionType.INCOME).first().first()

        val dec21 = LocalDate.of(2026, 12, 21).atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
        val dec22 = LocalDate.of(2026, 12, 22).atTime(14, 0).atZone(zone).toInstant().toEpochMilli()
        val nov10 = LocalDate.of(2026, 11, 10).atTime(12, 0).atZone(zone).toInstant().toEpochMilli()

        val foodTxId = (
            txRepo.createTransaction(4_800L, TransactionType.EXPENSE, food.id, "轻食", dec22) as
                SaveTransactionResult.Success
            ).transactionId
        txRepo.createTransaction(1_800L, TransactionType.EXPENSE, transit.id, "地铁", dec21)
        txRepo.createTransaction(1_200_000L, TransactionType.INCOME, salary.id, "工资", dec21)
        txRepo.createTransaction(2_400L, TransactionType.EXPENSE, food.id, "上月面条", nov10)

        val vm = StatsViewModel(txRepo, categoryRepo, fixedClock, zone, testDispatcher)
        val collector = backgroundScope.launch { vm.uiState.collect {} }
        advanceUntilIdle()

        // Default MONTH + EXPENSE + DAILY: breakdown visible, inline details off
        assertEquals(StatsLedgerScope.DAILY, vm.uiState.value.report.scope)
        assertEquals(6_600L, vm.uiState.value.report.totalExpenseCents)
        assertFalse(vm.uiState.value.report.showInlineDetails)
        assertEquals(2, vm.uiState.value.report.categoryBreakdown.size)
        assertTrue(vm.uiState.value.commonCategories.size >= 2)

        // Single-selecting a category switches bottom section directly to inline details
        vm.selectSingleCategory(food.id)
        advanceUntilIdle()
        assertTrue(vm.uiState.value.report.showInlineDetails)
        assertFalse(vm.uiState.value.report.isStackedCategories)
        assertEquals(4_800L, vm.uiState.value.report.activeTotalCents)
        assertEquals(listOf("轻食"), vm.uiState.value.report.detailTransactions.map { it.note })
        // Food MoM: 4800 vs Nov 2400 -> +100.0%
        assertEquals(1000, vm.uiState.value.report.overview.momDeltaPermille)

        // Multi-selecting a 2nd category activates stacked category bar mode
        vm.toggleCategoryFilter(transit.id)
        advanceUntilIdle()
        assertTrue(vm.uiState.value.report.isStackedCategories)
        assertEquals(6_600L, vm.uiState.value.report.activeTotalCents)
        assertEquals(2, vm.uiState.value.report.detailTransactions.size)

        // Switching to WEEK and tapping day bucket 1 (Dec 22) focuses overview + inline details to Dec 22
        vm.selectMode(StatsPeriodMode.WEEK)
        vm.clearCategoryFilters()
        vm.toggleBucketSelection(1) // 12/22
        advanceUntilIdle()
        assertTrue(vm.uiState.value.report.showInlineDetails)
        assertTrue(vm.uiState.value.report.overview.isBucketFocused)
        assertEquals(4_800L, vm.uiState.value.report.overview.primaryAmountCents)
        assertEquals(listOf("轻食"), vm.uiState.value.report.detailTransactions.map { it.note })

        // Tapping the same bucket again toggles it off back to whole week breakdown
        vm.toggleBucketSelection(1)
        advanceUntilIdle()
        assertNull(vm.uiState.value.report.selectedBucketIndex)
        assertFalse(vm.uiState.value.report.showInlineDetails)

        // Optional COMPARE mode in YEAR keeps INCOME usable and focuses individual months
        vm.selectMode(StatsPeriodMode.YEAR)
        vm.selectViewMode(StatsViewMode.INCOME)
        advanceUntilIdle()
        assertEquals(1_200_000L, vm.uiState.value.report.activeTotalCents)

        vm.selectViewMode(StatsViewMode.COMPARE)
        vm.toggleBucketSelection(11) // Dec
        advanceUntilIdle()
        assertEquals("2026年12月 · 收支详情", vm.uiState.value.report.overview.title)
        assertEquals(1_200_000L, vm.uiState.value.report.overview.incomeCents)
        assertEquals(6_600L, vm.uiState.value.report.overview.expenseCents)
        assertEquals(3, vm.uiState.value.report.detailTransactions.size)

        // Live Room deletion immediately reflects in focused inline details
        txRepo.deleteTransaction(foodTxId)
        advanceUntilIdle()
        assertEquals(1_800L, vm.uiState.value.report.overview.expenseCents)
        assertEquals(2, vm.uiState.value.report.detailTransactions.size)

        collector.cancel()
    }

    @Test
    fun statsViewModel_periodSwitchingNeverEmitsMismatchedStaleTotals() = runTest(testDispatcher) {
        val food = categoryRepo.observeActiveByType(TransactionType.EXPENSE).first().first()
        val jan10 = LocalDate.of(2026, 1, 10).atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
        val oct12 = LocalDate.of(2026, 10, 12).atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
        val nov15 = LocalDate.of(2026, 11, 15).atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
        val dec22 = LocalDate.of(2026, 12, 22).atTime(12, 0).atZone(zone).toInstant().toEpochMilli()

        txRepo.createTransaction(9_000L, TransactionType.EXPENSE, food.id, "一月开销", jan10)
        txRepo.createTransaction(1_500L, TransactionType.EXPENSE, food.id, "十月开销", oct12)
        txRepo.createTransaction(2_400L, TransactionType.EXPENSE, food.id, "十一月开销", nov15)
        txRepo.createTransaction(4_800L, TransactionType.EXPENSE, food.id, "十二月开销", dec22)

        val vm = StatsViewModel(txRepo, categoryRepo, fixedClock, zone, testDispatcher)
        val emissions = mutableListOf<StatsUiState>()
        val collector = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            vm.uiState.collect { emissions += it }
        }
        advanceUntilIdle()

        assertTrue(vm.uiState.value.isLoaded)
        assertEquals(4_800L, vm.uiState.value.report.totalExpenseCents)
        assertEquals(1000, vm.uiState.value.report.overview.momDeltaPermille)

        // Switch MONTH -> YEAR: must never emit stale partial/zero total (7_200L or 0L)
        emissions.clear()
        vm.selectMode(StatsPeriodMode.YEAR)
        advanceUntilIdle()
        val yearEmissions = emissions.filter { it.report.mode == StatsPeriodMode.YEAR }
        assertTrue(yearEmissions.isNotEmpty())
        yearEmissions.forEach { state ->
            assertEquals(17_700L, state.report.totalExpenseCents)
        }

        // Switch back to MONTH, then step Dec -> Nov: must never emit missing MoM or stale total
        vm.selectMode(StatsPeriodMode.MONTH)
        advanceUntilIdle()
        emissions.clear()
        vm.previousPeriod()
        advanceUntilIdle()
        val novEmissions = emissions.filter { it.report.periodLabel == "2026年11月" }
        assertTrue(novEmissions.isNotEmpty())
        novEmissions.forEach { state ->
            assertEquals(2_400L, state.report.totalExpenseCents)
            assertEquals(600, state.report.overview.momDeltaPermille)
        }

        // Step Nov -> Oct: must never emit 0L
        emissions.clear()
        vm.previousPeriod()
        advanceUntilIdle()
        val octEmissions = emissions.filter { it.report.periodLabel == "2026年10月" }
        assertTrue(octEmissions.isNotEmpty())
        octEmissions.forEach { state ->
            assertEquals(1_500L, state.report.totalExpenseCents)
        }

        collector.cancel()
    }

    @Test
    fun periodSwipeResolver_distinguishesDistanceFlickAndCancellation() {
        val distanceThreshold = 108f
        val flickMinDistance = 64f
        val flickVelocityThreshold = 950f

        assertEquals(
            PeriodSwipeAction.PREVIOUS,
            resolvePeriodSwipeAction(115f, 100f, distanceThreshold, flickMinDistance, flickVelocityThreshold),
        )
        assertEquals(
            PeriodSwipeAction.NEXT,
            resolvePeriodSwipeAction(-115f, -100f, distanceThreshold, flickMinDistance, flickVelocityThreshold),
        )
        // Short/slow drag and short modest flick must NOT trigger accidental switches
        assertEquals(
            PeriodSwipeAction.NONE,
            resolvePeriodSwipeAction(60f, 200f, distanceThreshold, flickMinDistance, flickVelocityThreshold),
        )
        assertEquals(
            PeriodSwipeAction.NONE,
            resolvePeriodSwipeAction(35f, 500f, distanceThreshold, flickMinDistance, flickVelocityThreshold),
        )
        // Intentional fast flick >= 64px & >= 950px/s triggers
        assertEquals(
            PeriodSwipeAction.PREVIOUS,
            resolvePeriodSwipeAction(70f, 1_000f, distanceThreshold, flickMinDistance, flickVelocityThreshold),
        )
        assertEquals(
            PeriodSwipeAction.NEXT,
            resolvePeriodSwipeAction(-70f, -1_000f, distanceThreshold, flickMinDistance, flickVelocityThreshold),
        )
        // Reversed velocity below distance threshold cancels
        assertEquals(
            PeriodSwipeAction.NONE,
            resolvePeriodSwipeAction(70f, -1_000f, distanceThreshold, flickMinDistance, flickVelocityThreshold),
        )

        // Rubber-band drag curve is symmetric, monotonic, and smoothly bounded
        val rightSmall = computeSwipeDragOffset(30f, 96f)
        val rightLarge = computeSwipeDragOffset(300f, 96f)
        assertTrue(rightSmall in 1f..rightLarge)
        assertTrue(rightLarge < 96f)
        assertEquals(-rightSmall, computeSwipeDragOffset(-30f, 96f), 0.001f)
    }

    @Test
    fun statsViewModel_defaultsExpenseToDailyAndIncomeToAllAndPreservesScopesAcrossTabs() = runTest(testDispatcher) {
        val expenseCats = categoryRepo.observeActiveByType(TransactionType.EXPENSE).first()
        val food = expenseCats.first { it.name == "餐饮" }
        val housing = expenseCats.first { it.name == "居住" }
        val salary = categoryRepo.observeActiveByType(TransactionType.INCOME).first().first { it.name == "工资" }

        val dec1 = LocalDate.of(2026, 12, 1).atTime(10, 0).atZone(zone).toInstant().toEpochMilli()
        val dec10 = LocalDate.of(2026, 12, 10).atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
        val dec22 = LocalDate.of(2026, 12, 22).atTime(12, 0).atZone(zone).toInstant().toEpochMilli()

        txRepo.createTransaction(300_000L, TransactionType.EXPENSE, housing.id, "房租", dec1) // fixed default
        txRepo.createTransaction(4_800L, TransactionType.EXPENSE, food.id, "午饭", dec22) // daily default
        txRepo.createTransaction(1_200_000L, TransactionType.INCOME, salary.id, "工资", dec10) // fixed default

        val vm = StatsViewModel(txRepo, categoryRepo, fixedClock, zone, testDispatcher)
        val collector = backgroundScope.launch { vm.uiState.collect {} }
        advanceUntilIdle()

        // Expense defaults to DAILY (excludes rent)
        assertEquals(StatsLedgerScope.DAILY, vm.uiState.value.report.scope)
        assertEquals(4_800L, vm.uiState.value.report.totalExpenseCents)
        assertEquals("本月日常支出", vm.uiState.value.report.overview.title)

        // Income defaults to ALL (includes salary)
        vm.selectViewMode(StatsViewMode.INCOME)
        advanceUntilIdle()
        assertEquals(StatsLedgerScope.ALL, vm.uiState.value.report.scope)
        assertEquals(1_200_000L, vm.uiState.value.report.totalIncomeCents)

        // Compare locks to ALL
        vm.selectViewMode(StatsViewMode.COMPARE)
        advanceUntilIdle()
        assertEquals(StatsLedgerScope.ALL, vm.uiState.value.report.scope)
        assertEquals(304_800L, vm.uiState.value.report.totalExpenseCents)
        assertEquals(1_200_000L, vm.uiState.value.report.totalIncomeCents)

        // Returning to Expense preserves DAILY
        vm.selectMode(StatsPeriodMode.MONTH)
        vm.selectViewMode(StatsViewMode.EXPENSE)
        advanceUntilIdle()
        assertEquals(StatsLedgerScope.DAILY, vm.uiState.value.report.scope)
        assertEquals(4_800L, vm.uiState.value.report.totalExpenseCents)

        // Manual switch to ALL and FIXED works
        vm.selectScope(StatsLedgerScope.ALL)
        advanceUntilIdle()
        assertEquals(StatsLedgerScope.ALL, vm.uiState.value.report.scope)
        assertEquals(304_800L, vm.uiState.value.report.totalExpenseCents)

        vm.selectScope(StatsLedgerScope.FIXED)
        advanceUntilIdle()
        assertEquals(StatsLedgerScope.FIXED, vm.uiState.value.report.scope)
        assertEquals(300_000L, vm.uiState.value.report.totalExpenseCents)

        // Switching to WEEK while Expense scope is FIXED coerces to DAILY
        vm.selectMode(StatsPeriodMode.WEEK)
        advanceUntilIdle()
        assertEquals(StatsLedgerScope.DAILY, vm.uiState.value.report.scope)

        // Switching to Income still remembers its own ALL scope
        vm.selectViewMode(StatsViewMode.INCOME)
        advanceUntilIdle()
        assertEquals(StatsLedgerScope.ALL, vm.uiState.value.report.scope)

        collector.cancel()
    }

    private fun sampleTx(
        id: Long,
        amountCents: Long,
        type: TransactionType,
        category: Category,
        occurredAt: Long,
    ): LedgerTransaction = LedgerTransaction(
        id = id,
        amountCents = amountCents,
        type = type,
        category = category,
        note = "",
        occurredAt = occurredAt,
        createdAt = occurredAt,
        updatedAt = occurredAt,
        source = TransactionSource.MANUAL,
        rawContent = null,
        externalId = null,
        tags = emptyList(),
    )
}
