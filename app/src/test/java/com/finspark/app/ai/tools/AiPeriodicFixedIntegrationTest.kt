package com.finspark.app.ai.tools

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.finspark.app.ai.client.AiToolCall
import com.finspark.app.ai.report.AiReportPromptBuilder
import com.finspark.app.data.local.db.FinSparkDatabase
import com.finspark.app.data.local.db.PrepopulateCallback
import com.finspark.app.data.repository.CategoryRepository
import com.finspark.app.data.repository.SaveTransactionResult
import com.finspark.app.data.repository.TransactionRepository
import com.finspark.app.domain.calculator.SpendingPatternAnalyzer
import com.finspark.app.domain.model.TransactionType
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class AiPeriodicFixedIntegrationTest {

    private val zone = ZoneId.of("Asia/Shanghai")
    private val fixedClock = Clock.fixed(Instant.parse("2026-12-26T04:00:00Z"), zone)
    private val json = Json { ignoreUnknownKeys = true }

    private lateinit var database: FinSparkDatabase
    private lateinit var categoryRepo: CategoryRepository
    private lateinit var txRepo: TransactionRepository
    private lateinit var analyzer: SpendingPatternAnalyzer
    private lateinit var toolExecutor: LedgerToolExecutor
    private lateinit var mutationEngine: AiMutationEngine

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        database = Room.inMemoryDatabaseBuilder(context, FinSparkDatabase::class.java)
            .addCallback(PrepopulateCallback())
            .setQueryExecutor { it.run() }
            .setTransactionExecutor { it.run() }
            .allowMainThreadQueries()
            .build()
        categoryRepo = CategoryRepository(database)
        txRepo = TransactionRepository(database, fixedClock)
        analyzer = SpendingPatternAnalyzer()
        toolExecutor = LedgerToolExecutor(database, analyzer, fixedClock, zone)
        mutationEngine = AiMutationEngine(database, fixedClock)
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun readOnlyTools_filterByScopeAndExposePeriodicFixedFields() = runBlocking {
        val expenseCats = categoryRepo.observeActiveByType(TransactionType.EXPENSE).first()
        val food = expenseCats.first { it.name == "餐饮" }
        val housing = expenseCats.first { it.name == "居住" }
        val salary = categoryRepo.observeActiveByType(TransactionType.INCOME).first().first { it.name == "工资" }

        val dec1 = LocalDate.of(2026, 12, 1).atTime(10, 0).atZone(zone).toInstant().toEpochMilli()
        val dec10 = LocalDate.of(2026, 12, 10).atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
        val dec20 = LocalDate.of(2026, 12, 20).atTime(12, 0).atZone(zone).toInstant().toEpochMilli()

        txRepo.createTransaction(320_000L, TransactionType.EXPENSE, housing.id, "12月房租", dec1)
        txRepo.createTransaction(4_800L, TransactionType.EXPENSE, food.id, "午饭", dec20)
        txRepo.createTransaction(1_500_000L, TransactionType.INCOME, salary.id, "12月工资", dec10)

        // get_period_summary: all includes split fields
        val allSummary = json.parseToJsonElement(
            toolExecutor.executeToolCall(
                AiToolCall("c1", LedgerToolExecutor.TOOL_GET_PERIOD_SUMMARY, """{"start_date":"2026-12-01","end_date":"2026-12-31"}"""),
            ).toolResultJson,
        ).jsonObject
        assertEquals("all", allSummary["scope"]!!.jsonPrimitive.content)
        assertEquals("3248.00", allSummary["total_expense_yuan"]!!.jsonPrimitive.content)
        assertEquals("48.00", allSummary["daily_expense_yuan"]!!.jsonPrimitive.content)
        assertEquals("3200.00", allSummary["fixed_expense_yuan"]!!.jsonPrimitive.content)
        assertEquals("15000.00", allSummary["fixed_income_yuan"]!!.jsonPrimitive.content)

        // get_period_summary: daily excludes rent & salary
        val dailySummary = json.parseToJsonElement(
            toolExecutor.executeToolCall(
                AiToolCall("c2", LedgerToolExecutor.TOOL_GET_PERIOD_SUMMARY, """{"start_date":"2026-12-01","end_date":"2026-12-31","scope":"daily"}"""),
            ).toolResultJson,
        ).jsonObject
        assertEquals("48.00", dailySummary["total_expense_yuan"]!!.jsonPrimitive.content)
        assertEquals("0.00", dailySummary["fixed_expense_yuan"]!!.jsonPrimitive.content)
        assertEquals("0.00", dailySummary["total_income_yuan"]!!.jsonPrimitive.content)

        // search_transactions: exposes is_periodic_fixed boolean & filters by fixed
        val fixedSearch = json.parseToJsonElement(
            toolExecutor.executeToolCall(
                AiToolCall("c3", LedgerToolExecutor.TOOL_SEARCH_TRANSACTIONS, """{"start_date":"2026-12-01","end_date":"2026-12-31","scope":"fixed"}"""),
            ).toolResultJson,
        ).jsonObject
        val fixedItems = fixedSearch["transactions"]!!.jsonArray
        assertEquals(2, fixedItems.size)
        assertTrue(fixedItems.all { it.jsonObject["is_periodic_fixed"]!!.jsonPrimitive.boolean })

        // get_trend_series & get_spending_patterns honor scope
        val dailyTrend = json.parseToJsonElement(
            toolExecutor.executeToolCall(
                AiToolCall("c4", LedgerToolExecutor.TOOL_GET_TREND_SERIES, """{"start_date":"2026-12-01","end_date":"2026-12-31","granularity":"MONTH","scope":"daily"}"""),
            ).toolResultJson,
        ).jsonObject
        assertEquals("daily", dailyTrend["scope"]!!.jsonPrimitive.content)
        assertEquals("48.00", dailyTrend["series"]!!.jsonArray.first().jsonObject["expense_yuan"]!!.jsonPrimitive.content)

        val fixedPatterns = json.parseToJsonElement(
            toolExecutor.executeToolCall(
                AiToolCall("c5", LedgerToolExecutor.TOOL_GET_SPENDING_PATTERNS, """{"start_date":"2026-12-01","end_date":"2026-12-31","scope":"fixed"}"""),
            ).toolResultJson,
        ).jsonObject
        assertEquals("fixed", fixedPatterns["scope"]!!.jsonPrimitive.content)
        assertEquals(1, fixedPatterns["top_single_expenses"]!!.jsonArray.size)
    }

    @Test
    fun proposeExecuteAndUndo_supportsPeriodicFixedOnCategoryAndTransactions() = runBlocking {
        val food = categoryRepo.observeActiveByType(TransactionType.EXPENSE).first().first { it.name == "餐饮" }
        val dec20 = LocalDate.of(2026, 12, 20).atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
        val foodTxId = (
            txRepo.createTransaction(5_000L, TransactionType.EXPENSE, food.id, "宽带", dec20) as
                SaveTransactionResult.Success
            ).transactionId
        assertFalse(txRepo.getById(foodTxId)!!.isPeriodicFixed)

        val args = """
            {
              "summary": "整理订阅与固定支出",
              "operations": [
                {
                  "op": "CREATE_CATEGORY",
                  "type": "EXPENSE",
                  "category_name": "云订阅",
                  "is_periodic_fixed_default": true
                },
                {
                  "op": "CREATE_TRANSACTION",
                  "type": "EXPENSE",
                  "amount": "68.00",
                  "category_name": "云订阅",
                  "date": "2026-12-21",
                  "note": "iCloud"
                },
                {
                  "op": "UPDATE_TRANSACTION",
                  "transaction_id": $foodTxId,
                  "is_periodic_fixed": true
                }
              ]
            }
        """.trimIndent()

        val output = toolExecutor.executeToolCall(
            AiToolCall("p1", LedgerToolExecutor.TOOL_PROPOSE_LEDGER_CHANGES, args),
        )
        val proposal = output.preparedProposal
        assertNotNull(proposal)
        assertEquals(3, proposal!!.items.size)

        val createCatItem = proposal.items.first { it.kind == ProposalOperationKind.CREATE_CATEGORY }
        assertTrue(createCatItem.afterSummary.contains("默认周期固定"))
        val createTxItem = proposal.items.first { it.kind == ProposalOperationKind.CREATE_TRANSACTION }
        assertTrue(createTxItem.afterSummary.contains("周期固定"))
        val updateTxItem = proposal.items.first { it.kind == ProposalOperationKind.UPDATE_TRANSACTION }
        assertTrue(updateTxItem.beforeSummary.contains("日常"))
        assertTrue(updateTxItem.afterSummary.contains("周期固定"))

        val execResult = mutationEngine.executeProposal(proposal, proposal.items.map { it.itemId }.toSet())
        assertTrue(execResult is MutationExecutionResult.Success)
        val success = execResult as MutationExecutionResult.Success

        // Verify persisted state
        val newCat = categoryRepo.observeActiveByType(TransactionType.EXPENSE).first().first { it.name == "云订阅" }
        assertTrue(newCat.isPeriodicFixedDefault)
        val createdTx = txRepo.observeByRange(0L, Long.MAX_VALUE).first().first { it.note == "iCloud" }
        assertTrue(createdTx.isPeriodicFixed)
        assertTrue(txRepo.getById(foodTxId)!!.isPeriodicFixed)

        // Undo reverts UPDATE_TRANSACTION isPeriodicFixed back to false and deletes created tx/category
        val undoResult = mutationEngine.undoExecution(success.undoSnapshot)
        assertTrue(undoResult is UndoExecutionResult.Success)
        assertFalse(txRepo.getById(foodTxId)!!.isPeriodicFixed)
        assertTrue(categoryRepo.observeActiveByType(TransactionType.EXPENSE).first().none { it.name == "云订阅" })
    }

    @Test
    fun insightsSnapshotAndReportPrompt_includeDailyVsFixedBreakdown() = runBlocking {
        val expenseCats = categoryRepo.observeActiveByType(TransactionType.EXPENSE).first()
        val food = expenseCats.first { it.name == "餐饮" }
        val housing = expenseCats.first { it.name == "居住" }
        val salary = categoryRepo.observeActiveByType(TransactionType.INCOME).first().first { it.name == "工资" }

        val dec1 = LocalDate.of(2026, 12, 1).atTime(10, 0).atZone(zone).toInstant().toEpochMilli()
        val dec10 = LocalDate.of(2026, 12, 10).atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
        val dec20 = LocalDate.of(2026, 12, 20).atTime(12, 0).atZone(zone).toInstant().toEpochMilli()

        txRepo.createTransaction(300_000L, TransactionType.EXPENSE, housing.id, "房租", dec1)
        txRepo.createTransaction(15_000L, TransactionType.EXPENSE, food.id, "聚餐", dec20)
        txRepo.createTransaction(1_200_000L, TransactionType.INCOME, salary.id, "工资", dec10)

        val txs = txRepo.observeByRange(0L, Long.MAX_VALUE).first()
        val snapshot = analyzer.analyzePeriodInsights(txs, emptyList(), txs, zone)
        assertEquals(315_000L, snapshot.periodExpenseCents)
        assertEquals(15_000L, snapshot.periodDailyExpenseCents)
        assertEquals(300_000L, snapshot.periodFixedExpenseCents)
        assertEquals(0L, snapshot.periodDailyIncomeCents)
        assertEquals(1_200_000L, snapshot.periodFixedIncomeCents)

        val prompt = AiReportPromptBuilder().buildReportMessages(
            periodLabel = "本月",
            startDate = LocalDate.of(2026, 12, 1),
            endDateInclusive = LocalDate.of(2026, 12, 31),
            snapshot = snapshot,
            customFocus = "",
        ).last().content.orEmpty()
        assertTrue(prompt.contains("支出拆解：日常 ¥150.00 / 周期固定 ¥3000.00"))
        assertTrue(prompt.contains("收入拆解：日常 ¥0.00 / 周期固定 ¥12000.00"))
    }
}
