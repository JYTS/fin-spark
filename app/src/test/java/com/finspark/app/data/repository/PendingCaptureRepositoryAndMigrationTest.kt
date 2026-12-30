package com.finspark.app.data.repository

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.finspark.app.capture.ParsedDeepLinkRecord
import com.finspark.app.capture.PaymentRuleParser
import com.finspark.app.capture.PaymentSourceRegistry
import com.finspark.app.data.local.backup.JsonBackupManager
import com.finspark.app.data.local.backup.RestoreBackupResult
import com.finspark.app.data.local.db.CategoryEntity
import com.finspark.app.data.local.db.FinSparkDatabase
import com.finspark.app.data.local.db.PendingCaptureEntity
import com.finspark.app.data.local.db.TransactionEntity
import com.finspark.app.domain.model.TransactionSource
import com.finspark.app.domain.model.TransactionType
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PendingCaptureRepositoryAndMigrationTest {

    private lateinit var context: Context
    private lateinit var db: FinSparkDatabase
    private val zoneId = ZoneId.of("Asia/Shanghai")
    private var currentMillis = Instant.parse("2026-12-23T08:00:00Z").toEpochMilli()
    private val mutableClock: Clock = object : Clock() {
        override fun getZone(): ZoneId = zoneId
        override fun withZone(zone: ZoneId): Clock = this
        override fun instant(): Instant = Instant.ofEpochMilli(currentMillis)
    }

    private lateinit var repository: PendingCaptureRepository
    private var foodCategoryId: Long = 0L
    private var otherExpenseCategoryId: Long = 0L

    @Before
    fun setUp() = runTest {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, FinSparkDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        foodCategoryId = db.categoryDao().insert(
            CategoryEntity(name = "餐饮", type = "EXPENSE", iconKey = "food", colorArgb = 0xFF0F766E, sortOrder = 1),
        )
        otherExpenseCategoryId = db.categoryDao().insert(
            CategoryEntity(name = "其他", type = "EXPENSE", iconKey = "other_expense", colorArgb = 0xFF64748B, sortOrder = 9),
        )
        db.categoryDao().insert(
            CategoryEntity(name = "工资", type = "INCOME", iconKey = "salary", colorArgb = 0xFF059669, sortOrder = 1),
        )
        repository = PendingCaptureRepository(db, mutableClock, zoneId)
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `migrates real SQLite v1 database to v2 and preserves existing rows`() = runTest {
        val dbFile = File(context.cacheDir, "migration_v1_test.db")
        if (dbFile.exists()) dbFile.delete()

        val v1Sqlite = SQLiteDatabase.openOrCreateDatabase(dbFile, null)
        try {
            v1Sqlite.execSQL(
                "CREATE TABLE IF NOT EXISTS `categories` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `type` TEXT NOT NULL, `iconKey` TEXT NOT NULL, `colorArgb` INTEGER NOT NULL, `sortOrder` INTEGER NOT NULL, `isArchived` INTEGER NOT NULL)",
            )
            v1Sqlite.execSQL(
                "CREATE UNIQUE INDEX IF NOT EXISTS `index_categories_type_name` ON `categories` (`type`, `name`)",
            )
            v1Sqlite.execSQL(
                "CREATE TABLE IF NOT EXISTS `transactions` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `amountCents` INTEGER NOT NULL, `type` TEXT NOT NULL, `categoryId` INTEGER NOT NULL, `note` TEXT NOT NULL, `occurredAt` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, `source` TEXT NOT NULL, `rawContent` TEXT, `externalId` TEXT, FOREIGN KEY(`categoryId`) REFERENCES `categories`(`id`) ON UPDATE NO ACTION ON DELETE RESTRICT )",
            )
            v1Sqlite.execSQL("CREATE INDEX IF NOT EXISTS `index_transactions_occurredAt` ON `transactions` (`occurredAt`)")
            v1Sqlite.execSQL("CREATE INDEX IF NOT EXISTS `index_transactions_categoryId_occurredAt` ON `transactions` (`categoryId`, `occurredAt`)")
            v1Sqlite.execSQL("CREATE INDEX IF NOT EXISTS `index_transactions_type_occurredAt` ON `transactions` (`type`, `occurredAt`)")
            v1Sqlite.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_transactions_externalId` ON `transactions` (`externalId`)")
            v1Sqlite.execSQL(
                "CREATE TABLE IF NOT EXISTS `tags` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL)",
            )
            v1Sqlite.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_tags_name` ON `tags` (`name`)")
            v1Sqlite.execSQL(
                "CREATE TABLE IF NOT EXISTS `transaction_tags` (`transactionId` INTEGER NOT NULL, `tagId` INTEGER NOT NULL, PRIMARY KEY(`transactionId`, `tagId`), FOREIGN KEY(`transactionId`) REFERENCES `transactions`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , FOREIGN KEY(`tagId`) REFERENCES `tags`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
            )
            v1Sqlite.execSQL("CREATE INDEX IF NOT EXISTS `index_transaction_tags_tagId` ON `transaction_tags` (`tagId`)")
            v1Sqlite.execSQL(
                "CREATE TABLE IF NOT EXISTS `ai_reports` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `reportType` TEXT NOT NULL, `periodStart` INTEGER NOT NULL, `periodEnd` INTEGER NOT NULL, `markdownContent` TEXT NOT NULL, `modelName` TEXT NOT NULL, `createdAt` INTEGER NOT NULL)",
            )
            v1Sqlite.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_ai_reports_reportType_periodStart_periodEnd` ON `ai_reports` (`reportType`, `periodStart`, `periodEnd`)")
            v1Sqlite.execSQL(
                "CREATE TABLE IF NOT EXISTS `ai_chat_messages` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `sessionId` TEXT NOT NULL, `role` TEXT NOT NULL, `content` TEXT NOT NULL, `toolSummary` TEXT, `createdAt` INTEGER NOT NULL)",
            )
            v1Sqlite.execSQL("CREATE INDEX IF NOT EXISTS `index_ai_chat_messages_sessionId_createdAt` ON `ai_chat_messages` (`sessionId`, `createdAt`)")
            v1Sqlite.execSQL("CREATE TABLE IF NOT EXISTS room_master_table (id INTEGER PRIMARY KEY,identity_hash TEXT)")
            v1Sqlite.execSQL("INSERT OR REPLACE INTO room_master_table (id,identity_hash) VALUES(42, 'ebffa157b2ddfbca062b80848a5bedec')")

            // Seed v1 row
            v1Sqlite.execSQL(
                "INSERT INTO categories (id, name, type, iconKey, colorArgb, sortOrder, isArchived) VALUES (1, '餐饮', 'EXPENSE', 'food', 4279203438, 1, 0)",
            )
            v1Sqlite.execSQL(
                "INSERT INTO transactions (id, amountCents, type, categoryId, note, occurredAt, createdAt, updatedAt, source) VALUES (1, 2500, 'EXPENSE', 1, '老账单', 1766476800000, 1766476800000, 1766476800000, 'MANUAL')",
            )
            v1Sqlite.version = 1
        } finally {
            v1Sqlite.close()
        }

        val migratedDb = Room.databaseBuilder(context, FinSparkDatabase::class.java, dbFile.absolutePath)
            .addMigrations(FinSparkDatabase.MIGRATION_1_2, FinSparkDatabase.MIGRATION_2_3)
            .allowMainThreadQueries()
            .build()
        try {
            val tx = migratedDb.transactionDao().getEntityById(1L)
            assertNotNull(tx)
            assertEquals("老账单", tx!!.note)
            assertEquals(2500L, tx.amountCents)
            assertEquals(0, migratedDb.pendingCaptureDao().getPendingOnce().size)
        } finally {
            migratedDb.close()
            dbFile.delete()
        }
    }

    @Test
    fun `enforces Layer 1 5-min same-source dedup and allows identical repeat after 5 minutes`() = runTest {
        val first = repository.ingestNotification(
            effectivePackage = PaymentSourceRegistry.PKG_WECHAT,
            sourceAppLabel = "微信支付",
            amountCents = 2850L,
            type = TransactionType.EXPENSE,
            suggestedCategoryId = foodCategoryId,
            note = "瑞幸咖啡",
            rawTitle = "微信支付",
            rawContent = "已向瑞幸咖啡付款¥28.50",
            occurredAt = currentMillis,
            parseEngine = PaymentRuleParser.ENGINE_LOCAL_RULE,
        )
        assertTrue(first is IngestCaptureResult.Created)

        // Same notification 2 minutes later -> dropped
        currentMillis += 2 * 60_000L
        val dup = repository.ingestNotification(
            effectivePackage = PaymentSourceRegistry.PKG_WECHAT,
            sourceAppLabel = "微信支付",
            amountCents = 2850L,
            type = TransactionType.EXPENSE,
            suggestedCategoryId = foodCategoryId,
            note = "瑞幸咖啡",
            rawTitle = "微信支付",
            rawContent = "已向瑞幸咖啡付款¥28.50",
            occurredAt = currentMillis,
            parseEngine = PaymentRuleParser.ENGINE_LOCAL_RULE,
        )
        assertEquals(IngestCaptureResult.DroppedSameSourceDuplicate, dup)

        // Same coffee 6 minutes after first -> legitimate new purchase
        currentMillis += 4 * 60_000L
        val second = repository.ingestNotification(
            effectivePackage = PaymentSourceRegistry.PKG_WECHAT,
            sourceAppLabel = "微信支付",
            amountCents = 2850L,
            type = TransactionType.EXPENSE,
            suggestedCategoryId = foodCategoryId,
            note = "瑞幸咖啡",
            rawTitle = "微信支付",
            rawContent = "已向瑞幸咖啡付款¥28.50",
            occurredAt = currentMillis,
            parseEngine = PaymentRuleParser.ENGINE_LOCAL_RULE,
        )
        assertTrue(second is IngestCaptureResult.Created)
        assertEquals(2, db.pendingCaptureDao().getPendingOnce().size)
    }

    @Test
    fun `flags Layer 2 cross-source duplicate and blocks quick confirm and batch confirm`() = runTest {
        val wx = repository.ingestNotification(
            effectivePackage = PaymentSourceRegistry.PKG_WECHAT,
            sourceAppLabel = "微信支付",
            amountCents = 2850L,
            type = TransactionType.EXPENSE,
            suggestedCategoryId = foodCategoryId,
            note = "瑞幸咖啡",
            rawTitle = "微信支付",
            rawContent = "付款¥28.50",
            occurredAt = currentMillis,
            parseEngine = PaymentRuleParser.ENGINE_LOCAL_RULE,
        ) as IngestCaptureResult.Created

        currentMillis += 60_000L
        val bank = repository.ingestNotification(
            effectivePackage = PaymentSourceRegistry.PKG_ANDROID_MMS,
            sourceAppLabel = "招商银行",
            amountCents = 2850L,
            type = TransactionType.EXPENSE,
            suggestedCategoryId = otherExpenseCategoryId,
            note = "银行消费",
            rawTitle = "招商银行",
            rawContent = "消费人民币28.50元",
            occurredAt = currentMillis,
            parseEngine = PaymentRuleParser.ENGINE_LOCAL_RULE,
        ) as IngestCaptureResult.Created

        assertFalse(wx.entity.isSuspectedDuplicate)
        assertTrue(bank.entity.isSuspectedDuplicate)
        assertNotNull(bank.entity.duplicateHint)

        // Quick-action confirm must refuse suspected duplicates
        val blocked = repository.confirmCapture(bank.entity.id, allowSuspectedDuplicate = false)
        assertEquals(ConfirmCaptureResult.RequiresInAppReview, blocked)

        // Batch confirm skips suspected duplicates and confirms non-duplicates
        val batch = repository.confirmAllNonDuplicatePending()
        assertEquals(1, batch.confirmedCount)
        assertEquals(1, batch.skippedDuplicateCount)
        assertEquals(0, batch.failedCount)
        assertEquals(1, db.pendingCaptureDao().getPendingOnce().size)
        assertEquals(bank.entity.id, db.pendingCaptureDao().getPendingOnce().single().id)
    }

    @Test
    fun `confirmCapture falls back from archived category and detects cross-source duplicate in transactions`() = runTest {
        // Seed an already-committed manual transaction
        db.transactionDao().insert(
            TransactionEntity(
                amountCents = 5000L,
                type = "EXPENSE",
                categoryId = foodCategoryId,
                note = "手动记账",
                occurredAt = currentMillis,
                createdAt = currentMillis,
                updatedAt = currentMillis,
                source = TransactionSource.MANUAL.dbValue,
            ),
        )

        val capture = repository.ingestDeepLink(
            ParsedDeepLinkRecord(
                type = TransactionType.EXPENSE,
                amountCents = 5000L,
                categoryName = "餐饮",
                note = "DeepLink 补录",
                occurredAt = currentMillis + 30_000L,
                sourceLabel = "AutoAccounting",
                explicitExternalId = "dl-001",
            ),
        ) as IngestCaptureResult.Created
        assertTrue(capture.entity.isSuspectedDuplicate)

        // Archive food category before confirming -> must fallback to "其他"
        db.categoryDao().setArchived(foodCategoryId, true)
        val confirmed = repository.confirmCapture(capture.entity.id, allowSuspectedDuplicate = true)
        assertTrue(confirmed is ConfirmCaptureResult.Confirmed)
        val committed = db.transactionDao().getEntityById((confirmed as ConfirmCaptureResult.Confirmed).transactionId)
        assertEquals(otherExpenseCategoryId, committed!!.categoryId)

        // Re-ingesting same explicit DeepLink externalId reports AlreadyCommitted
        val reIngest = repository.ingestDeepLink(
            ParsedDeepLinkRecord(
                type = TransactionType.EXPENSE,
                amountCents = 5000L,
                categoryName = "餐饮",
                note = "DeepLink 补录",
                occurredAt = currentMillis + 30_000L,
                sourceLabel = "AutoAccounting",
                explicitExternalId = "dl-001",
            ),
        )
        assertEquals(IngestCaptureResult.AlreadyCommitted, reIngest)
    }

    @Test
    fun `cross-source check ignores CONFIRMED pending rows so deleted transactions do not falsely flag duplicates`() = runTest {
        val wx = repository.ingestNotification(
            effectivePackage = PaymentSourceRegistry.PKG_WECHAT,
            sourceAppLabel = "微信支付",
            amountCents = 3300L,
            type = TransactionType.EXPENSE,
            suggestedCategoryId = foodCategoryId,
            note = "午餐",
            rawTitle = "微信支付",
            rawContent = "付款¥33.00",
            occurredAt = currentMillis,
            parseEngine = PaymentRuleParser.ENGINE_LOCAL_RULE,
        ) as IngestCaptureResult.Created
        val confirmed = repository.confirmCapture(wx.entity.id) as ConfirmCaptureResult.Confirmed

        // Source B arrives while tx still exists -> hints "账本已有同金额记录" (NOT "待确认记录")
        val bankWhileTxExists = repository.ingestNotification(
            effectivePackage = PaymentSourceRegistry.PKG_ANDROID_MMS,
            sourceAppLabel = "招商银行",
            amountCents = 3300L,
            type = TransactionType.EXPENSE,
            suggestedCategoryId = foodCategoryId,
            note = "银行消费",
            rawTitle = "招商银行",
            rawContent = "消费人民币33.00元",
            occurredAt = currentMillis + 30_000L,
            parseEngine = PaymentRuleParser.ENGINE_LOCAL_RULE,
        ) as IngestCaptureResult.Created
        assertTrue(bankWhileTxExists.entity.isSuspectedDuplicate)
        assertTrue(bankWhileTxExists.entity.duplicateHint!!.contains("账本已有"))

        // Dismiss bank PENDING and delete the committed transaction; new source C must NOT be flagged by stale CONFIRMED row
        repository.dismissCapture(bankWhileTxExists.entity.id)
        db.transactionDao().deleteById(confirmed.transactionId)
        val alipayAfterDelete = repository.ingestNotification(
            effectivePackage = PaymentSourceRegistry.PKG_ALIPAY,
            sourceAppLabel = "支付宝",
            amountCents = 3300L,
            type = TransactionType.EXPENSE,
            suggestedCategoryId = foodCategoryId,
            note = "重新支付",
            rawTitle = "支付宝",
            rawContent = "付款¥33.00",
            occurredAt = currentMillis + 45_000L,
            parseEngine = PaymentRuleParser.ENGINE_LOCAL_RULE,
        ) as IngestCaptureResult.Created
        assertFalse(alipayAfterDelete.entity.isSuspectedDuplicate)
    }

    @Test
    fun `JsonBackupManager excludes pending_captures and restores cleanly while PENDING rows exist`() = runTest {
        val backupManager = JsonBackupManager(db, mutableClock, zoneId)
        val exportResult = backupManager.exportJson()
        assertFalse(exportResult.json.contains("pending_captures"))

        val created = repository.ingestNotification(
            effectivePackage = PaymentSourceRegistry.PKG_ALIPAY,
            sourceAppLabel = "支付宝",
            amountCents = 1200L,
            type = TransactionType.EXPENSE,
            suggestedCategoryId = foodCategoryId,
            note = "早饭",
            rawTitle = "支付宝",
            rawContent = "付款¥12.00",
            occurredAt = currentMillis,
            parseEngine = PaymentRuleParser.ENGINE_LOCAL_RULE,
        ) as IngestCaptureResult.Created

        // Restore succeeds with no FK constraint failure even while PENDING row references suggestedCategoryId
        val restoreResult = backupManager.restoreFromJson(exportResult.json)
        assertTrue(restoreResult is RestoreBackupResult.Success)
        assertEquals(1, db.pendingCaptureDao().getPendingOnce().size)
        assertEquals(created.entity.id, db.pendingCaptureDao().getPendingOnce().single().id)
    }

    @Test
    fun `7-day pruning removes terminal rows only and keeps PENDING rows`() = runTest {
        val old = repository.ingestNotification(
            effectivePackage = PaymentSourceRegistry.PKG_WECHAT,
            sourceAppLabel = "微信支付",
            amountCents = 1000L,
            type = TransactionType.EXPENSE,
            suggestedCategoryId = foodCategoryId,
            note = "旧已忽略",
            rawTitle = "微信支付",
            rawContent = "付款¥10.00",
            occurredAt = currentMillis,
            parseEngine = PaymentRuleParser.ENGINE_LOCAL_RULE,
        ) as IngestCaptureResult.Created
        assertTrue(repository.dismissCapture(old.entity.id))

        val pending = repository.ingestNotification(
            effectivePackage = PaymentSourceRegistry.PKG_ALIPAY,
            sourceAppLabel = "支付宝",
            amountCents = 2000L,
            type = TransactionType.EXPENSE,
            suggestedCategoryId = foodCategoryId,
            note = "旧待确认",
            rawTitle = "支付宝",
            rawContent = "付款¥20.00",
            occurredAt = currentMillis,
            parseEngine = PaymentRuleParser.ENGINE_LOCAL_RULE,
        ) as IngestCaptureResult.Created

        // Advance 8 days and trigger ingestion -> prunes dismissed row, keeps PENDING row
        currentMillis += 8 * 24 * 60 * 60_000L
        repository.ingestNotification(
            effectivePackage = PaymentSourceRegistry.PKG_UNIONPAY,
            sourceAppLabel = "云闪付",
            amountCents = 3000L,
            type = TransactionType.EXPENSE,
            suggestedCategoryId = foodCategoryId,
            note = "新记录",
            rawTitle = "云闪付",
            rawContent = "消费¥30.00",
            occurredAt = currentMillis,
            parseEngine = PaymentRuleParser.ENGINE_LOCAL_RULE,
        )

        assertNull(db.pendingCaptureDao().getById(old.entity.id))
        assertEquals(PendingCaptureEntity.STATUS_PENDING, db.pendingCaptureDao().getById(pending.entity.id)!!.status)
    }

    @Test
    fun `cross-source 10s window auto-drops duplicate and enriches generic bank pending row`() = runTest {
        // Bank arrives first with generic note & "其他" category
        val bank = repository.ingestNotification(
            effectivePackage = PaymentSourceRegistry.PKG_ANDROID_MMS,
            sourceAppLabel = "短信/银行通知",
            amountCents = 2850L,
            type = TransactionType.EXPENSE,
            suggestedCategoryId = otherExpenseCategoryId,
            note = "招商银行 · 银行消费",
            rawTitle = "招商银行",
            rawContent = "消费人民币28.50元",
            occurredAt = currentMillis,
            parseEngine = PaymentRuleParser.ENGINE_LOCAL_RULE,
            crossSourceAutoDropSeconds = 10,
        ) as IngestCaptureResult.Created

        // WeChat arrives 4s later with richer merchant note & specific category -> enriches bank row
        currentMillis += 4_000L
        val enriched = repository.ingestNotification(
            effectivePackage = PaymentSourceRegistry.PKG_WECHAT,
            sourceAppLabel = "微信支付",
            amountCents = 2850L,
            type = TransactionType.EXPENSE,
            suggestedCategoryId = foodCategoryId,
            note = "瑞幸咖啡",
            rawTitle = "微信支付",
            rawContent = "已向瑞幸咖啡付款¥28.50",
            occurredAt = currentMillis,
            parseEngine = PaymentRuleParser.ENGINE_LOCAL_RULE,
            crossSourceAutoDropSeconds = 10,
        )
        assertTrue(enriched is IngestCaptureResult.EnrichedExistingPending)
        assertEquals(1, db.pendingCaptureDao().getPendingOnce().size)
        val updated = db.pendingCaptureDao().getById(bank.entity.id)!!
        assertEquals("瑞幸咖啡", updated.note)
        assertEquals(foodCategoryId, updated.suggestedCategoryId)
        assertEquals("微信支付", updated.sourceAppLabel)

        // Alipay arrives 2s later -> auto-dropped without creating a second row
        currentMillis += 2_000L
        val dropped = repository.ingestNotification(
            effectivePackage = PaymentSourceRegistry.PKG_ALIPAY,
            sourceAppLabel = "支付宝",
            amountCents = 2850L,
            type = TransactionType.EXPENSE,
            suggestedCategoryId = foodCategoryId,
            note = "支付宝支出",
            rawTitle = "支付宝",
            rawContent = "付款¥28.50",
            occurredAt = currentMillis,
            parseEngine = PaymentRuleParser.ENGINE_LOCAL_RULE,
            crossSourceAutoDropSeconds = 10,
        )
        assertEquals(IngestCaptureResult.DroppedCrossSourceDuplicate, dropped)
        assertEquals(1, db.pendingCaptureDao().getPendingOnce().size)

        // UnionPay arrives 20s later (> 10s, < 3 min) -> staged as suspected duplicate for manual check
        currentMillis += 20_000L
        val manualCheck = repository.ingestNotification(
            effectivePackage = PaymentSourceRegistry.PKG_UNIONPAY,
            sourceAppLabel = "云闪付",
            amountCents = 2850L,
            type = TransactionType.EXPENSE,
            suggestedCategoryId = foodCategoryId,
            note = "瑞幸咖啡",
            rawTitle = "云闪付",
            rawContent = "消费¥28.50",
            occurredAt = currentMillis,
            parseEngine = PaymentRuleParser.ENGINE_LOCAL_RULE,
            crossSourceAutoDropSeconds = 10,
        ) as IngestCaptureResult.Created
        assertTrue(manualCheck.entity.isSuspectedDuplicate)
    }

    @Test
    fun `enriches just-auto-committed bank transaction and undo refuses manual transactions`() = runTest {
        val bank = repository.ingestNotification(
            effectivePackage = PaymentSourceRegistry.PKG_ANDROID_MMS,
            sourceAppLabel = "短信/银行通知",
            amountCents = 3280L,
            type = TransactionType.EXPENSE,
            suggestedCategoryId = otherExpenseCategoryId,
            note = "招商银行 · 银行消费",
            rawTitle = "招商银行",
            rawContent = "消费人民币32.80元",
            occurredAt = currentMillis,
            parseEngine = PaymentRuleParser.ENGINE_LOCAL_RULE,
            crossSourceAutoDropSeconds = 10,
        ) as IngestCaptureResult.Created
        val confirmed = repository.confirmCapture(bank.entity.id) as ConfirmCaptureResult.Confirmed

        currentMillis += 5_000L
        val enrichTx = repository.ingestNotification(
            effectivePackage = PaymentSourceRegistry.PKG_MEITUAN,
            sourceAppLabel = "美团",
            amountCents = 3280L,
            type = TransactionType.EXPENSE,
            suggestedCategoryId = foodCategoryId,
            note = "老乡鸡",
            rawTitle = "美团",
            rawContent = "美团支付成功，已付款¥32.80，商户：老乡鸡",
            occurredAt = currentMillis,
            parseEngine = PaymentRuleParser.ENGINE_LOCAL_RULE,
            crossSourceAutoDropSeconds = 10,
        )
        assertTrue(enrichTx is IngestCaptureResult.EnrichedExistingTransaction)
        val txAfter = db.transactionDao().getEntityById(confirmed.transactionId)!!
        assertEquals("老乡鸡", txAfter.note)
        assertEquals(foodCategoryId, txAfter.categoryId)

        // Manual transaction must never be deleted by undoAutoCommittedTransaction
        val manualTxId = db.transactionDao().insert(
            TransactionEntity(
                amountCents = 1000L,
                type = "EXPENSE",
                categoryId = foodCategoryId,
                note = "手动",
                occurredAt = currentMillis,
                createdAt = currentMillis,
                updatedAt = currentMillis,
                source = TransactionSource.MANUAL.dbValue,
            ),
        )
        assertFalse(repository.undoAutoCommittedTransaction(manualTxId))
        assertNotNull(db.transactionDao().getEntityById(manualTxId))

        // Auto-committed transaction IS undone and its pending row is marked DISMISSED
        assertTrue(repository.undoAutoCommittedTransaction(confirmed.transactionId))
        assertNull(db.transactionDao().getEntityById(confirmed.transactionId))
        assertEquals(
            PendingCaptureEntity.STATUS_DISMISSED,
            db.pendingCaptureDao().getById(bank.entity.id)!!.status,
        )
    }

    @Test
    fun `confirmCapture and quickReply inherit isPeriodicFixedDefault and reject overflow amount`() = runTest {
        val fixedRentCategoryId = db.categoryDao().insert(
            com.finspark.app.data.local.db.CategoryEntity(
                name = "房租测试",
                type = TransactionType.EXPENSE.dbValue,
                iconKey = "housing",
                colorArgb = 0xFF336699L,
                sortOrder = 99,
                isArchived = false,
                isPeriodicFixedDefault = true,
            ),
        )

        val pending = repository.ingestNotification(
            effectivePackage = PaymentSourceRegistry.PKG_ALIPAY,
            sourceAppLabel = "支付宝",
            amountCents = 250_000L,
            type = TransactionType.EXPENSE,
            suggestedCategoryId = fixedRentCategoryId,
            note = "12月房租",
            rawTitle = "支付宝",
            rawContent = "付款¥2500.00",
            occurredAt = currentMillis,
            parseEngine = PaymentRuleParser.ENGINE_LOCAL_RULE,
        ) as IngestCaptureResult.Created

        // Amount overflow rejected at repository layer
        val overflowRes = repository.confirmCapture(
            captureId = pending.entity.id,
            amountCentsOverride = com.finspark.app.domain.calculator.AmountExpressionEvaluator.MAX_AMOUNT_CENTS + 1L,
        )
        assertTrue(overflowRes is ConfirmCaptureResult.Failed)

        val confirmed = repository.confirmCapture(captureId = pending.entity.id) as ConfirmCaptureResult.Confirmed
        val tx = db.transactionDao().getEntityById(confirmed.transactionId)!!
        assertTrue(tx.isPeriodicFixed)
        assertEquals("支付宝", confirmed.sourceAppLabel)
        assertEquals(250_000L, confirmed.amountCents)
        assertEquals("房租测试", confirmed.categoryName)

        val qr = repository.commitOrStageQuickReply(
            amountCents = 180_000L,
            type = TransactionType.EXPENSE,
            categoryId = fixedRentCategoryId,
            note = "物业费",
            occurredAt = currentMillis + 5 * 60_000L,
            source = TransactionSource.MANUAL,
            parseEngine = PendingCaptureEntity.ENGINE_LOCAL_RULE,
            rawContent = "物业费1800",
        ) as QuickReplyCommitResult.Committed
        val qrTx = db.transactionDao().getEntityById(qr.transactionId)!!
        assertTrue(qrTx.isPeriodicFixed)
    }

    @Test
    fun `A1 silent dedup handles minute-rounded AI_IMAGE, protects second purchase within 30s, preserves 6m replay idempotency, and backup restore clears tombstones`() = runTest {
        // AI_IMAGE stored at exact minute boundary (seconds == 0)
        val minuteBase = (currentMillis / 60_000L) * 60_000L
        currentMillis = minuteBase
        val aiTxId = db.transactionDao().insert(
            TransactionEntity(
                amountCents = 1850L,
                type = "EXPENSE",
                categoryId = foodCategoryId,
                note = "星巴克咖啡",
                occurredAt = minuteBase,
                createdAt = minuteBase,
                updatedAt = minuteBase,
                source = TransactionSource.AI_IMAGE.dbValue,
            ),
        )

        // 1. Delayed WeChat arrives 3m30s after :00 (2m30s after :59) -> silently dropped, writes tombstone reusing externalId
        val firstNotifTime = minuteBase + 210_000L
        currentMillis = firstNotifTime
        val firstDrop = repository.ingestNotification(
            effectivePackage = PaymentSourceRegistry.PKG_WECHAT,
            sourceAppLabel = "微信支付",
            amountCents = 1850L,
            type = TransactionType.EXPENSE,
            suggestedCategoryId = foodCategoryId,
            note = "星巴克",
            rawTitle = "微信支付",
            rawContent = "已向星巴克付款¥18.50 订单#1",
            occurredAt = firstNotifTime,
            parseEngine = PaymentRuleParser.ENGINE_LOCAL_RULE,
            crossSourceAutoDropSeconds = 0, // A1 active even when short window is OFF
        )
        assertEquals(IngestCaptureResult.DroppedCrossSourceDuplicate, firstDrop)
        assertTrue(db.pendingCaptureDao().getPendingOnce().isEmpty())

        // 2. Second WeChat coffee #2 within 20s (inside 30s short window!) MUST NOT be swallowed by Layer 2B
        val secondNotifTime = minuteBase + 20_000L
        currentMillis = firstNotifTime + 10_000L
        val secondCoffee = repository.ingestNotification(
            effectivePackage = PaymentSourceRegistry.PKG_WECHAT,
            sourceAppLabel = "微信支付",
            amountCents = 1850L,
            type = TransactionType.EXPENSE,
            suggestedCategoryId = foodCategoryId,
            note = "星巴克",
            rawTitle = "微信支付",
            rawContent = "已向星巴克付款¥18.50 订单#2",
            occurredAt = secondNotifTime,
            parseEngine = PaymentRuleParser.ENGINE_LOCAL_RULE,
            crossSourceAutoDropSeconds = 30,
        ) as IngestCaptureResult.Created
        assertTrue(secondCoffee.entity.isSuspectedDuplicate)

        // 3. Replaying the EXACT same first notification 6 minutes later (outside 5m fingerprint window)
        //    still hits DISMISSED tombstone externalId -> DroppedSameSourceDuplicate (NOT a new suspected pending!)
        currentMillis = firstNotifTime + 6 * 60_000L
        val replay = repository.ingestNotification(
            effectivePackage = PaymentSourceRegistry.PKG_WECHAT,
            sourceAppLabel = "微信支付",
            amountCents = 1850L,
            type = TransactionType.EXPENSE,
            suggestedCategoryId = foodCategoryId,
            note = "星巴克",
            rawTitle = "微信支付",
            rawContent = "已向星巴克付款¥18.50 订单#1",
            occurredAt = firstNotifTime,
            parseEngine = PaymentRuleParser.ENGINE_LOCAL_RULE,
            crossSourceAutoDropSeconds = 30,
        )
        assertEquals(IngestCaptureResult.DroppedSameSourceDuplicate, replay)

        // 4. JsonBackupManager.restoreFromJson clears dedup tombstones cleanly
        val backupManager = JsonBackupManager(db, mutableClock, zoneId)
        val exported = backupManager.exportJson()
        val key = com.finspark.app.domain.dedup.DuplicateMatcher.tombstoneKey(
            aiTxId,
            com.finspark.app.domain.dedup.DedupSlot.PRIMARY,
        )
        assertEquals(
            listOf(key),
            db.pendingCaptureDao().findConsumedTombstoneKeys(0L, listOf(key)),
        )
        assertTrue(backupManager.restoreFromJson(exported.json) is RestoreBackupResult.Success)
        assertTrue(db.pendingCaptureDao().findConsumedTombstoneKeys(0L, listOf(key)).isEmpty())
    }

    @Test
    fun `reconcile drafts updates existing preserving externalId and merging tags, skips cleanly, and auto-dismisses pending`() = runTest {
        val tagA = db.tagDao().insert(com.finspark.app.data.local.db.TagEntity(name = "工作餐"))
        val tagB = db.tagDao().insert(com.finspark.app.data.local.db.TagEntity(name = "报销"))
        val minuteBase = (currentMillis / 60_000L) * 60_000L
        currentMillis = minuteBase

        // Seed a rough bank auto-committed transaction with tagA and externalId
        val roughTxId = db.transactionDao().insert(
            TransactionEntity(
                amountCents = 2500L,
                type = "EXPENSE",
                categoryId = otherExpenseCategoryId,
                note = "招商银行 · 银行消费",
                occurredAt = minuteBase + 42_000L,
                createdAt = minuteBase + 42_000L,
                updatedAt = minuteBase + 42_000L,
                source = TransactionSource.AUTO_NOTIFICATION.dbValue,
                externalId = "auto:com.android.mms:bankhash:1",
            ),
        )
        db.transactionDao().insertTransactionTags(
            listOf(com.finspark.app.data.local.db.TransactionTagEntity(roughTxId, tagA)),
        )

        // Seed a pending notification for another purchase that screenshot will create & reconcile
        val pendingRow = repository.ingestNotification(
            effectivePackage = PaymentSourceRegistry.PKG_WECHAT,
            sourceAppLabel = "微信支付",
            amountCents = 1200L,
            type = TransactionType.EXPENSE,
            suggestedCategoryId = foodCategoryId,
            note = "微信支付支出",
            rawTitle = "微信支付",
            rawContent = "付款¥12.00",
            occurredAt = minuteBase + 15_000L,
            parseEngine = PaymentRuleParser.ENGINE_LOCAL_RULE,
        ) as IngestCaptureResult.Created

        val localDate = java.time.Instant.ofEpochMilli(minuteBase).atZone(zoneId).toLocalDate()
        val matches = repository.findMatchesForDrafts(
            listOf(
                ReconcileDraftQuery(
                    key = "d_update",
                    type = TransactionType.EXPENSE,
                    amountCents = 2500L,
                    occurredAt = minuteBase,
                    timePrecision = com.finspark.app.domain.dedup.DedupTimePrecision.MINUTE_ONLY,
                    localDate = localDate,
                    categoryName = "餐饮",
                    note = "老乡鸡午饭",
                    source = TransactionSource.AI_IMAGE,
                    hasTags = true,
                ),
                ReconcileDraftQuery(
                    key = "d_new",
                    type = TransactionType.EXPENSE,
                    amountCents = 1200L,
                    occurredAt = minuteBase,
                    timePrecision = com.finspark.app.domain.dedup.DedupTimePrecision.MINUTE_ONLY,
                    localDate = localDate,
                    categoryName = "餐饮",
                    note = "包子铺",
                    source = TransactionSource.AI_IMAGE,
                ),
            ),
        )
        assertEquals(roughTxId, matches["d_update"]?.matchedTransaction?.id)
        assertTrue(matches["d_update"]!!.canEnrichExisting)
        assertEquals(pendingRow.entity.id, matches["d_new"]?.matchedPending?.id)

        // All-SKIP short-circuits without touching DB
        val allSkip = repository.commitReconciledDrafts(
            listOf(
                ReconcileDraftAction(
                    key = "d_update",
                    resolution = com.finspark.app.domain.dedup.DraftDuplicateResolution.SKIP,
                    type = TransactionType.EXPENSE,
                    amountCents = 2500L,
                    categoryId = foodCategoryId,
                    note = "老乡鸡午饭",
                    occurredAt = minuteBase,
                    timePrecision = com.finspark.app.domain.dedup.DedupTimePrecision.MINUTE_ONLY,
                    localDate = localDate,
                    source = TransactionSource.AI_IMAGE,
                    targetTransactionId = roughTxId,
                ),
            ),
        ) as ReconcileCommitResult.Success
        assertEquals(0, allSkip.summary.totalMutatedCount)
        assertEquals(1, allSkip.summary.skippedCount)
        assertNull(allSkip.summary.latestMonth)

        // Commit mixed UPDATE_EXISTING + CREATE_NEW -> enriches roughTx (keeps externalId + unions tags) & dismisses pendingRow
        val committed = repository.commitReconciledDrafts(
            listOf(
                ReconcileDraftAction(
                    key = "d_update",
                    resolution = com.finspark.app.domain.dedup.DraftDuplicateResolution.UPDATE_EXISTING,
                    type = TransactionType.EXPENSE,
                    amountCents = 2500L,
                    categoryId = foodCategoryId,
                    note = "老乡鸡午饭",
                    occurredAt = minuteBase,
                    timePrecision = com.finspark.app.domain.dedup.DedupTimePrecision.MINUTE_ONLY,
                    localDate = localDate,
                    tagIds = setOf(tagB),
                    source = TransactionSource.AI_IMAGE,
                    targetTransactionId = roughTxId,
                ),
                ReconcileDraftAction(
                    key = "d_new",
                    resolution = com.finspark.app.domain.dedup.DraftDuplicateResolution.CREATE_NEW,
                    type = TransactionType.EXPENSE,
                    amountCents = 1200L,
                    categoryId = foodCategoryId,
                    note = "包子铺",
                    occurredAt = minuteBase,
                    timePrecision = com.finspark.app.domain.dedup.DedupTimePrecision.MINUTE_ONLY,
                    localDate = localDate,
                    source = TransactionSource.AI_IMAGE,
                    matchedPendingId = pendingRow.entity.id,
                ),
            ),
        ) as ReconcileCommitResult.Success

        assertEquals(1, committed.summary.createdCount)
        assertEquals(1, committed.summary.updatedCount)
        assertEquals(listOf(pendingRow.entity.id), committed.summary.dismissedPendingIds)

        val enrichedTx = db.transactionDao().getEntityById(roughTxId)!!
        assertEquals("老乡鸡午饭", enrichedTx.note)
        assertEquals(foodCategoryId, enrichedTx.categoryId)
        assertEquals("auto:com.android.mms:bankhash:1", enrichedTx.externalId)
        assertEquals(setOf(tagA, tagB), db.transactionDao().getTagIdsByTransactionId(roughTxId).toSet())
        assertEquals(PendingCaptureEntity.STATUS_DISMISSED, db.pendingCaptureDao().getById(pendingRow.entity.id)!!.status)
    }

    @Test
    fun `mergePendingIntoExistingTransaction enriches target and safely fails if target was deleted`() = runTest {
        val roughTxId = db.transactionDao().insert(
            TransactionEntity(
                amountCents = 4200L,
                type = "EXPENSE",
                categoryId = otherExpenseCategoryId,
                note = "招商银行 · 银行消费",
                occurredAt = currentMillis,
                createdAt = currentMillis,
                updatedAt = currentMillis,
                source = TransactionSource.AUTO_NOTIFICATION.dbValue,
                externalId = "auto:com.android.mms:tx42:1",
            ),
        )
        // Arrive 60s later (> 30s short window) -> staged as suspected duplicate
        val suspected = repository.ingestNotification(
            effectivePackage = PaymentSourceRegistry.PKG_WECHAT,
            sourceAppLabel = "微信支付",
            amountCents = 4200L,
            type = TransactionType.EXPENSE,
            suggestedCategoryId = foodCategoryId,
            note = "海底捞火锅",
            rawTitle = "微信支付",
            rawContent = "付款¥42.00 海底捞火锅",
            occurredAt = currentMillis + 60_000L,
            parseEngine = PaymentRuleParser.ENGINE_LOCAL_RULE,
            crossSourceAutoDropSeconds = 30,
        ) as IngestCaptureResult.Created
        assertTrue(suspected.entity.isSuspectedDuplicate)

        val conflicts = repository.resolveConflictsForPendingCaptures(listOf(suspected.entity))
        assertEquals(roughTxId, conflicts[suspected.entity.id]?.targetTransactionId)
        assertTrue(conflicts[suspected.entity.id]?.canMergeIntoTarget == true)

        // Delete target before merge -> must fail cleanly WITHOUT dismissing capture
        db.transactionDao().deleteById(roughTxId)
        assertEquals(
            MergePendingResult.TargetTransactionMissing,
            repository.mergePendingIntoExistingTransaction(suspected.entity.id, roughTxId),
        )
        assertEquals(
            PendingCaptureEntity.STATUS_PENDING,
            db.pendingCaptureDao().getById(suspected.entity.id)!!.status,
        )

        // Re-insert rough target and merge succeeds
        val newTargetId = db.transactionDao().insert(
            TransactionEntity(
                amountCents = 4200L,
                type = "EXPENSE",
                categoryId = otherExpenseCategoryId,
                note = "招商银行 · 银行消费",
                occurredAt = currentMillis,
                createdAt = currentMillis,
                updatedAt = currentMillis,
                source = TransactionSource.AUTO_NOTIFICATION.dbValue,
                externalId = "auto:com.android.mms:tx42:2",
            ),
        )
        val merged = repository.mergePendingIntoExistingTransaction(suspected.entity.id, newTargetId)
        assertTrue(merged is MergePendingResult.Merged)
        val after = db.transactionDao().getEntityById(newTargetId)!!
        assertEquals("海底捞火锅", after.note)
        assertEquals(foodCategoryId, after.categoryId)
        assertEquals(
            PendingCaptureEntity.STATUS_DISMISSED,
            db.pendingCaptureDao().getById(suspected.entity.id)!!.status,
        )
    }

    @Test
    fun `commitReconciledDrafts rolls back entire batch on failure and EnrichOrDropAutoPending stays idempotent after 5m`() = runTest {
        var ledgerChangedHits = 0
        val trackedRepo = PendingCaptureRepository(
            database = db,
            clock = mutableClock,
            zoneId = zoneId,
            onLedgerChanged = { ledgerChangedHits++ },
        )

        val pendingRow = trackedRepo.ingestNotification(
            effectivePackage = PaymentSourceRegistry.PKG_WECHAT,
            sourceAppLabel = "微信支付",
            amountCents = 1500L,
            type = TransactionType.EXPENSE,
            suggestedCategoryId = foodCategoryId,
            note = "微信支付支出",
            rawTitle = "微信支付",
            rawContent = "付款¥15.00",
            occurredAt = currentMillis,
            parseEngine = PaymentRuleParser.ENGINE_LOCAL_RULE,
        ) as IngestCaptureResult.Created

        val localDate = java.time.Instant.ofEpochMilli(currentMillis).atZone(zoneId).toLocalDate()
        val failed = trackedRepo.commitReconciledDrafts(
            listOf(
                ReconcileDraftAction(
                    key = "first_ok",
                    resolution = com.finspark.app.domain.dedup.DraftDuplicateResolution.CREATE_NEW,
                    type = TransactionType.EXPENSE,
                    amountCents = 1500L,
                    categoryId = foodCategoryId,
                    note = "瑞幸咖啡",
                    occurredAt = currentMillis,
                    timePrecision = com.finspark.app.domain.dedup.DedupTimePrecision.EXACT_SECOND,
                    localDate = localDate,
                    source = TransactionSource.AI_IMAGE,
                    matchedPendingId = pendingRow.entity.id,
                ),
                ReconcileDraftAction(
                    key = "second_missing_target",
                    resolution = com.finspark.app.domain.dedup.DraftDuplicateResolution.UPDATE_EXISTING,
                    type = TransactionType.EXPENSE,
                    amountCents = 2000L,
                    categoryId = foodCategoryId,
                    note = "已删原记录",
                    occurredAt = currentMillis,
                    timePrecision = com.finspark.app.domain.dedup.DedupTimePrecision.EXACT_SECOND,
                    localDate = localDate,
                    source = TransactionSource.AI_IMAGE,
                    targetTransactionId = 999_999L,
                ),
            ),
        )
        assertTrue(failed is ReconcileCommitResult.Failure)
        assertEquals(0, ledgerChangedHits)
        // First insert and pending dismissal must BOTH be rolled back atomically
        assertTrue(
            db.transactionDao().findWithDetailsByTypeAmountAndRange(
                type = "EXPENSE",
                amountCents = 1500L,
                minOccurredAt = currentMillis - 60_000L,
                maxOccurredAt = currentMillis + 60_000L,
            ).isEmpty(),
        )
        assertEquals(
            PendingCaptureEntity.STATUS_PENDING,
            db.pendingCaptureDao().getById(pendingRow.entity.id)!!.status,
        )

        // EnrichOrDropAutoPending writes tombstone so exact notification replay > 5m later is still idempotent
        val bankTime = currentMillis + 60_000L
        currentMillis = bankTime
        val bankPending = trackedRepo.ingestNotification(
            effectivePackage = PaymentSourceRegistry.PKG_ANDROID_MMS,
            sourceAppLabel = "招商银行",
            amountCents = 2900L,
            type = TransactionType.EXPENSE,
            suggestedCategoryId = otherExpenseCategoryId,
            note = "招商银行 · 银行消费",
            rawTitle = "招商银行",
            rawContent = "消费29.00元",
            occurredAt = bankTime,
            parseEngine = PaymentRuleParser.ENGINE_LOCAL_RULE,
            crossSourceAutoDropSeconds = 30,
        ) as IngestCaptureResult.Created

        val wxTime = bankTime + 5_000L
        currentMillis = wxTime
        val enriched = trackedRepo.ingestNotification(
            effectivePackage = PaymentSourceRegistry.PKG_WECHAT,
            sourceAppLabel = "微信支付",
            amountCents = 2900L,
            type = TransactionType.EXPENSE,
            suggestedCategoryId = foodCategoryId,
            note = "麦当劳",
            rawTitle = "微信支付",
            rawContent = "已向麦当劳付款¥29.00",
            occurredAt = wxTime,
            parseEngine = PaymentRuleParser.ENGINE_LOCAL_RULE,
            crossSourceAutoDropSeconds = 30,
        )
        assertTrue(enriched is IngestCaptureResult.EnrichedExistingPending)

        // Dismiss the enriched bank pending and replay the exact WeChat notification 6 minutes later
        assertTrue(trackedRepo.dismissCapture(bankPending.entity.id))
        currentMillis = wxTime + 6 * 60_000L
        val replayed = trackedRepo.ingestNotification(
            effectivePackage = PaymentSourceRegistry.PKG_WECHAT,
            sourceAppLabel = "微信支付",
            amountCents = 2900L,
            type = TransactionType.EXPENSE,
            suggestedCategoryId = foodCategoryId,
            note = "麦当劳",
            rawTitle = "微信支付",
            rawContent = "已向麦当劳付款¥29.00",
            occurredAt = wxTime,
            parseEngine = PaymentRuleParser.ENGINE_LOCAL_RULE,
            crossSourceAutoDropSeconds = 30,
        )
        assertEquals(IngestCaptureResult.DroppedSameSourceDuplicate, replayed)
    }
}
