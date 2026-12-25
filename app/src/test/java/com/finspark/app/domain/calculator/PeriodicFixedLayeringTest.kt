package com.finspark.app.domain.calculator

import android.app.Application
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.finspark.app.data.local.backup.CsvExporter
import com.finspark.app.data.local.backup.JsonBackupManager
import com.finspark.app.data.local.backup.RestoreBackupResult
import com.finspark.app.data.local.db.FinSparkDatabase
import com.finspark.app.data.local.db.PrepopulateCallback
import com.finspark.app.data.repository.CategoryRepository
import com.finspark.app.data.repository.SaveTransactionResult
import com.finspark.app.data.repository.TransactionRepository
import com.finspark.app.domain.model.TransactionType
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class PeriodicFixedLayeringTest {

    private val zone = ZoneId.of("Asia/Shanghai")
    private val fixedClock = Clock.fixed(Instant.parse("2026-12-25T04:00:00Z"), zone)
    private val today = LocalDate.of(2026, 12, 25)

    private lateinit var database: FinSparkDatabase
    private lateinit var categoryRepo: CategoryRepository
    private lateinit var txRepo: TransactionRepository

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
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun migration2To3_addsColumnsAndMarksDefaultFixedCategoriesWithoutDataLoss() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val dbName = "migration_2_3_test.db"
        context.deleteDatabase(dbName)

        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(object : SupportSQLiteOpenHelper.Callback(2) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL(
                            """
                            CREATE TABLE `categories` (
                                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                                `name` TEXT NOT NULL,
                                `type` TEXT NOT NULL,
                                `iconKey` TEXT NOT NULL,
                                `colorArgb` INTEGER NOT NULL,
                                `sortOrder` INTEGER NOT NULL,
                                `isArchived` INTEGER NOT NULL
                            )
                            """.trimIndent(),
                        )
                        db.execSQL(
                            """
                            CREATE TABLE `transactions` (
                                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                                `amountCents` INTEGER NOT NULL,
                                `type` TEXT NOT NULL,
                                `categoryId` INTEGER NOT NULL,
                                `note` TEXT NOT NULL,
                                `occurredAt` INTEGER NOT NULL,
                                `createdAt` INTEGER NOT NULL,
                                `updatedAt` INTEGER NOT NULL,
                                `source` TEXT NOT NULL,
                                `rawContent` TEXT,
                                `externalId` TEXT
                            )
                            """.trimIndent(),
                        )
                        db.execSQL("INSERT INTO categories (id, name, type, iconKey, colorArgb, sortOrder, isArchived) VALUES (1, '餐饮', 'EXPENSE', 'food', 0, 1, 0)")
                        db.execSQL("INSERT INTO categories (id, name, type, iconKey, colorArgb, sortOrder, isArchived) VALUES (2, '居住', 'EXPENSE', 'housing', 0, 2, 0)")
                        db.execSQL("INSERT INTO categories (id, name, type, iconKey, colorArgb, sortOrder, isArchived) VALUES (3, '工资', 'INCOME', 'salary', 0, 1, 0)")
                        db.execSQL("INSERT INTO transactions (id, amountCents, type, categoryId, note, occurredAt, createdAt, updatedAt, source) VALUES (10, 4800, 'EXPENSE', 1, '午饭', 1000, 1000, 1000, 'MANUAL')")
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build(),
        )

        val rawDb = helper.writableDatabase
        FinSparkDatabase.MIGRATION_2_3.migrate(rawDb)

        rawDb.query("SELECT id, isPeriodicFixedDefault FROM categories ORDER BY id").use { cursor ->
            val map = mutableMapOf<Long, Int>()
            while (cursor.moveToNext()) {
                map[cursor.getLong(0)] = cursor.getInt(1)
            }
            assertEquals(0, map[1L]) // 餐饮
            assertEquals(1, map[2L]) // 居住
            assertEquals(1, map[3L]) // 工资
        }

        rawDb.query("SELECT id, amountCents, isPeriodicFixed FROM transactions WHERE id = 10").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(4800L, cursor.getLong(1))
            assertEquals(0, cursor.getInt(2))
        }

        helper.close()
        context.deleteDatabase(dbName)
    }

    @Test
    fun repository_inheritsCategoryDefaultAndSupportsExplicitOverride() = runBlocking {
        val expenseCats = categoryRepo.observeActiveByType(TransactionType.EXPENSE).first()
        val food = expenseCats.first { it.name == "餐饮" }
        val housing = expenseCats.first { it.name == "居住" }
        val salary = categoryRepo.observeActiveByType(TransactionType.INCOME).first().first { it.name == "工资" }

        assertFalse(food.isPeriodicFixedDefault)
        assertTrue(housing.isPeriodicFixedDefault)
        assertTrue(salary.isPeriodicFixedDefault)

        val dec1 = LocalDate.of(2026, 12, 1).atTime(10, 0).atZone(zone).toInstant().toEpochMilli()
        val rentId = (
            txRepo.createTransaction(320_000L, TransactionType.EXPENSE, housing.id, "房租", dec1) as
                SaveTransactionResult.Success
            ).transactionId
        val coffeeId = (
            txRepo.createTransaction(3_500L, TransactionType.EXPENSE, food.id, "咖啡", dec1) as
                SaveTransactionResult.Success
            ).transactionId
        val overrideId = (
            txRepo.createTransaction(
                amountCents = 8_000L,
                type = TransactionType.EXPENSE,
                categoryId = housing.id,
                note = "修灯泡",
                occurredAt = dec1,
                isPeriodicFixed = false,
            ) as SaveTransactionResult.Success
            ).transactionId

        assertTrue(txRepo.getById(rentId)!!.isPeriodicFixed)
        assertFalse(txRepo.getById(coffeeId)!!.isPeriodicFixed)
        assertFalse(txRepo.getById(overrideId)!!.isPeriodicFixed)

        // Updating without explicit flag keeps existing value
        txRepo.updateTransaction(rentId, 330_000L, TransactionType.EXPENSE, housing.id, "房租调整", dec1, emptySet())
        assertTrue(txRepo.getById(rentId)!!.isPeriodicFixed)
    }

    @Test
    fun ledgerHomeHeroAndStats_separateDailyAndFixedCorrectly() = runBlocking {
        val expenseCats = categoryRepo.observeActiveByType(TransactionType.EXPENSE).first()
        val food = expenseCats.first { it.name == "餐饮" }
        val housing = expenseCats.first { it.name == "居住" }
        val salary = categoryRepo.observeActiveByType(TransactionType.INCOME).first().first { it.name == "工资" }

        val dec1 = LocalDate.of(2026, 12, 1).atTime(10, 0).atZone(zone).toInstant().toEpochMilli()
        val dec10 = LocalDate.of(2026, 12, 10).atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
        val dec22 = LocalDate.of(2026, 12, 22).atTime(12, 0).atZone(zone).toInstant().toEpochMilli()

        txRepo.createTransaction(300_000L, TransactionType.EXPENSE, housing.id, "12月房租", dec1)
        txRepo.createTransaction(10_000L, TransactionType.EXPENSE, food.id, "聚餐", dec22)
        txRepo.createTransaction(1_500_000L, TransactionType.INCOME, salary.id, "12月工资", dec10)

        val (start, endEx) = LedgerDateTimeHelper.monthRangeMillis(YearMonth.of(2026, 12), zone)
        val txs = txRepo.observeByRange(start, endEx).first()
        val summary = LedgerPeriodCalculator.buildMonthSummary(YearMonth.of(2026, 12), txs, zone)

        assertEquals(310_000L, summary.totalExpenseCents)
        assertEquals(10_000L, summary.dailyExpenseCents)
        assertEquals(300_000L, summary.fixedExpenseCents)
        assertEquals(1_500_000L, summary.fixedIncomeCents)
        assertEquals(2, summary.fixedTransactions.size)
        assertEquals(1, summary.dayGroups.size)

        // Hero Donut includes fixed rent; Hero Heatmap tracks daily-only (dec22, not dec1!)
        val hero = HomeHeroCalculator.build(summary, today)
        assertEquals(2, hero.expenseTransactionCount)
        assertEquals(310_000L, hero.topCategorySlices.sumOf { it.amountCents })
        assertEquals(22, hero.peakExpenseDay)
        assertEquals(10_000L, hero.peakExpenseCents)
        assertEquals(0L, hero.dailyExpenseCentsByDay[1] ?: 0L)

        // Stats scopes: ALL vs DAILY vs FIXED
        val dailyReport = StatsPeriodCalculator.buildStatsReport(
            mode = StatsPeriodMode.MONTH,
            viewMode = StatsViewMode.EXPENSE,
            scope = StatsLedgerScope.DAILY,
            selectedWeekStart = today,
            selectedMonth = YearMonth.of(2026, 12),
            selectedYear = 2026,
            selectedCategoryIds = emptySet(),
            selectedBucketIndex = null,
            transactions = txs,
            zoneId = zone,
            today = today,
        )
        assertEquals(10_000L, dailyReport.activeTotalCents)
        assertEquals("本月日常支出", dailyReport.overview.title)

        val fixedReport = StatsPeriodCalculator.buildStatsReport(
            mode = StatsPeriodMode.MONTH,
            viewMode = StatsViewMode.EXPENSE,
            scope = StatsLedgerScope.FIXED,
            selectedWeekStart = today,
            selectedMonth = YearMonth.of(2026, 12),
            selectedYear = 2026,
            selectedCategoryIds = emptySet(),
            selectedBucketIndex = null,
            transactions = txs,
            zoneId = zone,
            today = today,
        )
        assertEquals(300_000L, fixedReport.activeTotalCents)
        assertEquals("本月固定支出", fixedReport.overview.title)

        // Coercion: COMPARE forces ALL
        val compareReport = StatsPeriodCalculator.buildStatsReport(
            mode = StatsPeriodMode.YEAR,
            viewMode = StatsViewMode.COMPARE,
            scope = StatsLedgerScope.DAILY,
            selectedWeekStart = today,
            selectedMonth = YearMonth.of(2026, 12),
            selectedYear = 2026,
            selectedCategoryIds = emptySet(),
            selectedBucketIndex = null,
            transactions = txs,
            zoneId = zone,
            today = today,
        )
        assertEquals(StatsLedgerScope.ALL, compareReport.scope)
        assertEquals(310_000L, compareReport.totalExpenseCents)
    }

    @Test
    fun backupAndCsv_preservePeriodicFixedFlags() = runBlocking {
        val housing = categoryRepo.observeActiveByType(TransactionType.EXPENSE).first().first { it.name == "居住" }
        val dec1 = LocalDate.of(2026, 12, 1).atTime(10, 0).atZone(zone).toInstant().toEpochMilli()
        txRepo.createTransaction(300_000L, TransactionType.EXPENSE, housing.id, "房租", dec1)

        val csv = CsvExporter(database, fixedClock, zone).exportCsv()
        assertTrue(csv.contentWithBom.contains("周期固定"))
        assertTrue(csv.contentWithBom.contains(",是\r\n"))

        val backupManager = JsonBackupManager(database, fixedClock, zone)
        val exported = backupManager.exportJson()
        val restore = backupManager.restoreFromJson(exported.json)
        assertTrue(restore is RestoreBackupResult.Success)

        val restoredHousing = categoryRepo.observeActiveByType(TransactionType.EXPENSE).first().first { it.name == "居住" }
        assertTrue(restoredHousing.isPeriodicFixedDefault)
        val restoredTxs = txRepo.observeByRange(0L, Long.MAX_VALUE).first()
        assertEquals(1, restoredTxs.size)
        assertTrue(restoredTxs.first().isPeriodicFixed)
    }
}
