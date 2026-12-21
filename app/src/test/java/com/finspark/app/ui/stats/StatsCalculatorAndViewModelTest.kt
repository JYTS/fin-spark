package com.finspark.app.ui.stats

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.finspark.app.data.local.db.FinSparkDatabase
import com.finspark.app.data.local.db.PrepopulateCallback
import com.finspark.app.data.repository.CategoryRepository
import com.finspark.app.data.repository.TransactionRepository
import com.finspark.app.domain.calculator.StatsPeriodCalculator
import com.finspark.app.domain.calculator.StatsPeriodMode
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
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
    fun calculator_buildsDenseMonthAndYearBucketsAndFiltersOutOfRange() {
        val food = Category(1L, "餐饮", TransactionType.EXPENSE, "food", 0xFF0F766E, 1, false)
        val shop = Category(2L, "购物", TransactionType.EXPENSE, "shopping", 0xFF0284C7, 2, false)
        val salary = Category(10L, "工资", TransactionType.INCOME, "salary", 0xFF059669, 1, false)

        val feb29 = LocalDate.of(2024, 2, 29).atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
        val mar1 = LocalDate.of(2024, 3, 1).atTime(0, 0).atZone(zone).toInstant().toEpochMilli()
        val txs = listOf(
            sampleTx(1L, 3_000L, TransactionType.EXPENSE, food, feb29),
            sampleTx(2L, 7_000L, TransactionType.EXPENSE, shop, feb29),
            sampleTx(3L, 50_000L, TransactionType.INCOME, salary, feb29),
            // Exact next-month boundary must be excluded from Feb 2024
            sampleTx(4L, 9_999L, TransactionType.EXPENSE, food, mar1),
        )

        val febReport = StatsPeriodCalculator.buildStatsReport(
            mode = StatsPeriodMode.MONTH,
            selectedMonth = YearMonth.of(2024, 2),
            selectedYear = 2024,
            type = TransactionType.EXPENSE,
            transactions = txs,
            zoneId = zone,
        )
        assertEquals(29, febReport.trendPoints.size)
        assertEquals(10_000L, febReport.totalExpenseCents)
        assertEquals(50_000L, febReport.totalIncomeCents)
        assertEquals(40_000L, febReport.balanceCents)
        assertEquals(10_000L, febReport.trendPoints[28].amountCents)
        assertEquals(2, febReport.categoryBreakdown.size)
        assertEquals(shop.id, febReport.categoryBreakdown[0].category.id)
        assertEquals(700, febReport.categoryBreakdown[0].sharePermille)
        assertEquals("70.0%", StatsPeriodCalculator.formatSharePermille(febReport.categoryBreakdown[0].sharePermille))
        assertEquals(300, febReport.categoryBreakdown[1].sharePermille)

        val yearReport = StatsPeriodCalculator.buildStatsReport(
            mode = StatsPeriodMode.YEAR,
            selectedMonth = YearMonth.of(2024, 2),
            selectedYear = 2024,
            type = TransactionType.EXPENSE,
            transactions = txs,
            zoneId = zone,
        )
        assertEquals(12, yearReport.trendPoints.size)
        assertEquals(19_999L, yearReport.totalExpenseCents)
        assertEquals(10_000L, yearReport.trendPoints[1].amountCents) // Feb
        assertEquals(9_999L, yearReport.trendPoints[2].amountCents) // Mar

        // Empty period edge case
        val emptyReport = StatsPeriodCalculator.buildStatsReport(
            mode = StatsPeriodMode.MONTH,
            selectedMonth = YearMonth.of(2024, 6),
            selectedYear = 2024,
            type = TransactionType.EXPENSE,
            transactions = txs,
            zoneId = zone,
        )
        assertEquals(0L, emptyReport.activeTotalCents)
        assertNull(emptyReport.peakBucket)
        assertEquals(0, emptyReport.categoryBreakdown.size)

        // Category breakdown tie-breaking: equal amountCents orders by sortOrder ASC, then id ASC
        val tieReport = StatsPeriodCalculator.buildStatsReport(
            mode = StatsPeriodMode.MONTH,
            selectedMonth = YearMonth.of(2024, 2),
            selectedYear = 2024,
            type = TransactionType.EXPENSE,
            transactions = listOf(
                sampleTx(10L, 5_000L, TransactionType.EXPENSE, shop, feb29), // sortOrder = 2
                sampleTx(11L, 5_000L, TransactionType.EXPENSE, food, feb29), // sortOrder = 1
            ),
            zoneId = zone,
        )
        assertEquals(listOf(food.id, shop.id), tieReport.categoryBreakdown.map { it.category.id })
        assertEquals(listOf(500, 500), tieReport.categoryBreakdown.map { it.sharePermille })
    }

    @Test
    fun statsViewModel_switchesPeriodTypeAndDrillsDownIntoCategory() = runTest(testDispatcher) {
        val food = categoryRepo.observeActiveByType(TransactionType.EXPENSE).first().first()
        val salary = categoryRepo.observeActiveByType(TransactionType.INCOME).first().first()
        val dec10 = LocalDate.of(2026, 12, 10).atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
        val nov10 = LocalDate.of(2026, 11, 10).atTime(12, 0).atZone(zone).toInstant().toEpochMilli()

        val decTxId = (
            txRepo.createTransaction(4_500L, TransactionType.EXPENSE, food.id, "火锅", dec10) as
                com.finspark.app.data.repository.SaveTransactionResult.Success
            ).transactionId
        txRepo.createTransaction(100_000L, TransactionType.INCOME, salary.id, "工资", dec10)
        txRepo.createTransaction(2_000L, TransactionType.EXPENSE, food.id, "上月面条", nov10)

        val vm = StatsViewModel(txRepo, fixedClock, zone)
        val collector = backgroundScope.launch { vm.uiState.collect {} }
        advanceUntilIdle()

        assertEquals(4_500L, vm.uiState.value.report.totalExpenseCents)
        assertEquals(1, vm.uiState.value.report.categoryBreakdown.size)

        vm.openCategoryDrillDown(food.id)
        advanceUntilIdle()
        assertNotNull(vm.uiState.value.drillDownCategory)
        assertEquals(listOf("火锅"), vm.uiState.value.drillDownCategory!!.transactions.map { it.note })

        vm.closeCategoryDrillDown()
        advanceUntilIdle()
        assertNull(vm.uiState.value.drillDownCategory)

        // Month stepping forward (Dec 2026 -> Jan 2027) and backward (Jan 2027 -> Dec 2026 -> Nov 2026)
        vm.nextPeriod()
        advanceUntilIdle()
        assertEquals(YearMonth.of(2027, 1), vm.uiState.value.report.selectedMonth)
        assertEquals(0L, vm.uiState.value.report.totalExpenseCents)

        vm.previousPeriod()
        vm.previousPeriod()
        advanceUntilIdle()
        assertEquals(YearMonth.of(2026, 11), vm.uiState.value.report.selectedMonth)
        assertEquals(2_000L, vm.uiState.value.report.totalExpenseCents)
        vm.nextPeriod()
        advanceUntilIdle()

        // Live Room deletion while drilldown is open resolves drillDownCategory to null
        vm.openCategoryDrillDown(food.id)
        advanceUntilIdle()
        assertNotNull(vm.uiState.value.drillDownCategory)
        txRepo.deleteTransaction(decTxId)
        advanceUntilIdle()
        assertNull(vm.uiState.value.drillDownCategory)
        assertEquals(0L, vm.uiState.value.report.totalExpenseCents)

        // Switching to YEAR aggregates remaining Nov expense and supports year stepping
        vm.selectMode(StatsPeriodMode.YEAR)
        advanceUntilIdle()
        assertEquals(2026, vm.uiState.value.report.selectedYear)
        assertEquals(2_000L, vm.uiState.value.report.totalExpenseCents)

        vm.previousPeriod()
        advanceUntilIdle()
        assertEquals(2025, vm.uiState.value.report.selectedYear)
        assertEquals(0L, vm.uiState.value.report.totalExpenseCents)
        vm.nextPeriod()
        advanceUntilIdle()

        // Switching to INCOME shows salary
        vm.selectType(TransactionType.INCOME)
        advanceUntilIdle()
        assertEquals(100_000L, vm.uiState.value.report.activeTotalCents)
        assertEquals(salary.id, vm.uiState.value.report.categoryBreakdown.single().category.id)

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
