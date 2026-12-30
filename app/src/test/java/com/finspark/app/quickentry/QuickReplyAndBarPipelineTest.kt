package com.finspark.app.quickentry

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.finspark.app.ai.client.OpenAiCompatibleClient
import com.finspark.app.ai.parser.AiRecordParser
import com.finspark.app.capture.AutoCaptureNotifier
import com.finspark.app.capture.PaymentSourceRegistry
import com.finspark.app.data.local.db.CategoryEntity
import com.finspark.app.data.local.db.FinSparkDatabase
import com.finspark.app.data.local.db.PendingCaptureEntity
import com.finspark.app.data.local.db.TransactionEntity
import com.finspark.app.data.local.prefs.AiModelProfile
import com.finspark.app.data.local.prefs.CryptoProvider
import com.finspark.app.data.local.prefs.EncryptedSettingsStore
import com.finspark.app.data.local.prefs.QuickEntryConfig
import com.finspark.app.data.repository.CategoryRepository
import com.finspark.app.data.repository.IngestCaptureResult
import com.finspark.app.data.repository.PendingCaptureRepository
import com.finspark.app.domain.model.TransactionSource
import com.finspark.app.domain.model.TransactionType
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.util.Base64
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class QuickReplyAndBarPipelineTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val zoneId = ZoneId.of("Asia/Shanghai")
    private val fixedInstant = Instant.parse("2026-12-25T04:00:00Z") // 2026-12-25 12:00 CST
    private val clock = Clock.fixed(fixedInstant, zoneId)

    private lateinit var context: Context
    private lateinit var db: FinSparkDatabase
    private lateinit var dataStoreScope: CoroutineScope
    private lateinit var settingsStore: EncryptedSettingsStore
    private lateinit var categoryRepository: CategoryRepository
    private lateinit var pendingCaptureRepository: PendingCaptureRepository
    private lateinit var summaryProvider: QuickEntrySummaryProvider
    private lateinit var mockWebServer: MockWebServer
    private lateinit var openAiClient: OpenAiCompatibleClient
    private lateinit var fakeNotifier: FakeNotifier
    private lateinit var fakeFallback: FakeFallbackNotifier
    private lateinit var processor: QuickReplyProcessor
    private var ledgerChangeHits: Int = 0

    @Before
    fun setUp() = runBlocking {
        context = ApplicationProvider.getApplicationContext()
        ledgerChangeHits = 0
        db = Room.inMemoryDatabaseBuilder(context, FinSparkDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        db.categoryDao().insert(
            CategoryEntity(name = "餐饮", type = "EXPENSE", iconKey = "food", colorArgb = 0xFF0F766E, sortOrder = 1),
        )
        db.categoryDao().insert(
            CategoryEntity(name = "交通", type = "EXPENSE", iconKey = "transport", colorArgb = 0xFF0F766E, sortOrder = 2),
        )
        db.categoryDao().insert(
            CategoryEntity(name = "其他", type = "EXPENSE", iconKey = "other_expense", colorArgb = 0xFF64748B, sortOrder = 9),
        )
        db.categoryDao().insert(
            CategoryEntity(name = "工资", type = "INCOME", iconKey = "salary", colorArgb = 0xFF059669, sortOrder = 1),
        )

        dataStoreScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val dsFile = File(tempFolder.newFolder(), "quick_entry_test.preferences_pb")
        val dataStore: DataStore<Preferences> = PreferenceDataStoreFactory.create(
            scope = dataStoreScope,
            produceFile = { dsFile },
        )
        settingsStore = EncryptedSettingsStore(dataStore, FakeCryptoProvider())
        categoryRepository = CategoryRepository(db)
        pendingCaptureRepository = PendingCaptureRepository(
            database = db,
            clock = clock,
            zoneId = zoneId,
            onLedgerChanged = { ledgerChangeHits++ },
        )
        summaryProvider = QuickEntrySummaryProvider(db, clock, zoneId)
        mockWebServer = MockWebServer()
        mockWebServer.start()
        openAiClient = OpenAiCompatibleClient(OkHttpClient(), allowInsecureHttpForTesting = true)
        fakeNotifier = FakeNotifier()
        fakeFallback = FakeFallbackNotifier()
        processor = QuickReplyProcessor(
            encryptedSettingsStore = settingsStore,
            categoryRepository = categoryRepository,
            pendingCaptureRepository = pendingCaptureRepository,
            quickTextRecordParser = QuickTextRecordParser(),
            openAiCompatibleClient = openAiClient,
            aiRecordParser = AiRecordParser(),
            notifier = fakeNotifier,
            fallbackNotifier = fakeFallback,
            clock = clock,
            zoneId = zoneId,
        )
    }

    @After
    fun tearDown() {
        mockWebServer.shutdown()
        db.close()
        dataStoreScope.cancel()
    }

    @Test
    fun `QuickEntryConfig normalizes hour and minute bounds`() = runTest {
        val saved = settingsStore.saveQuickEntryConfig(
            QuickEntryConfig(
                enableQuickRecordBar = true,
                enableEveningReminder = true,
                eveningReminderHour = 99,
                eveningReminderMinute = -5,
                enableQuickScreenshot = true,
            ),
        )
        assertEquals(23, saved.eveningReminderHour)
        assertEquals(0, saved.eveningReminderMinute)
        assertEquals(saved, settingsStore.getQuickEntryConfig())
    }

    @Test
    fun `local quick reply commits directly, updates summary, and supports undo`() = runTest {
        val outcome = processor.process("美团午饭32.5")
        assertTrue(outcome is QuickReplyOutcome.Committed)
        val txId = (outcome as QuickReplyOutcome.Committed).transactionId
        assertEquals(listOf(txId), fakeNotifier.committedIds)
        assertEquals(1, ledgerChangeHits)

        val summary = summaryProvider.loadSummary()
        assertEquals(3250L, summary.todayExpenseCents)
        assertEquals(1, summary.todayRecordCount)
        assertEquals(3250L, summary.monthExpenseCents)

        // Undo MUST succeed for quick_reply: transaction
        val undone = pendingCaptureRepository.undoAutoCommittedTransaction(txId)
        assertTrue(undone)
        assertEquals(2, ledgerChangeHits)
        assertEquals(0L, summaryProvider.loadSummary().todayExpenseCents)
    }

    @Test
    fun `undo refuses normal manual transactions without quick_reply prefix`() = runTest {
        val foodCatId = db.categoryDao().getByTypeAndName("EXPENSE", "餐饮")!!.id
        val normalManualId = db.transactionDao().insert(
            TransactionEntity(
                amountCents = 5000L,
                type = "EXPENSE",
                categoryId = foodCatId,
                note = "手动记账",
                occurredAt = fixedInstant.toEpochMilli(),
                createdAt = fixedInstant.toEpochMilli(),
                updatedAt = fixedInstant.toEpochMilli(),
                source = TransactionSource.MANUAL.dbValue,
                rawContent = null,
                externalId = null,
            ),
        )
        assertFalse(pendingCaptureRepository.undoAutoCommittedTransaction(normalManualId))
        assertEquals(5000L, db.transactionDao().getEntityById(normalManualId)!!.amountCents)
    }

    @Test
    fun `bidirectional 3-minute dedup catches both double-reply and late bank notification`() = runTest {
        val first = processor.process("美团午饭 32.5")
        assertTrue(first is QuickReplyOutcome.Committed)

        // 1. Rapid duplicate RemoteInput is blocked and staged as suspected duplicate
        val second = processor.process("午饭 32.5")
        assertTrue(second is QuickReplyOutcome.StagedDuplicate)
        assertEquals(1, fakeNotifier.pendingIds.size)
        assertTrue(db.pendingCaptureDao().getById((second as QuickReplyOutcome.StagedDuplicate).captureId)!!.isSuspectedDuplicate)

        // 2. Late bank SMS arriving 30s later silently drops against user quick_reply tx (A1, BANK_SMS slot)
        val lateBank = pendingCaptureRepository.ingestNotification(
            effectivePackage = PaymentSourceRegistry.PKG_ANDROID_MMS,
            sourceAppLabel = "招商银行",
            amountCents = 3250L,
            type = TransactionType.EXPENSE,
            suggestedCategoryId = null,
            note = "银行消费",
            rawTitle = "招商银行",
            rawContent = "您尾号8848卡消费32.50元",
            occurredAt = fixedInstant.toEpochMilli() + 30_000L,
            parseEngine = PendingCaptureEntity.ENGINE_LOCAL_RULE,
            crossSourceAutoDropSeconds = 10,
        )
        assertEquals(IngestCaptureResult.DroppedCrossSourceDuplicate, lateBank)

        // 2b. Second distinct bank SMS for the same BANK_SMS slot is NOT swallowed -> staged suspected duplicate
        val secondBank = pendingCaptureRepository.ingestNotification(
            effectivePackage = PaymentSourceRegistry.PKG_ANDROID_MMS,
            sourceAppLabel = "招商银行",
            amountCents = 3250L,
            type = TransactionType.EXPENSE,
            suggestedCategoryId = null,
            note = "银行消费",
            rawTitle = "招商银行",
            rawContent = "您尾号8848卡消费32.50元(第二笔)",
            occurredAt = fixedInstant.toEpochMilli() + 45_000L,
            parseEngine = PendingCaptureEntity.ENGINE_LOCAL_RULE,
            crossSourceAutoDropSeconds = 10,
        )
        assertTrue(secondBank is IngestCaptureResult.Created)
        assertTrue((secondBank as IngestCaptureResult.Created).entity.isSuspectedDuplicate)

        // 3. PRIMARY slot (Alipay) for the same tx is still available within 3 min -> silently drops cleanly
        val alipayPrimary = pendingCaptureRepository.ingestNotification(
            effectivePackage = PaymentSourceRegistry.PKG_ALIPAY,
            sourceAppLabel = "支付宝",
            amountCents = 3250L,
            type = TransactionType.EXPENSE,
            suggestedCategoryId = null,
            note = "支付宝付款",
            rawTitle = "支付宝",
            rawContent = "付款32.50元",
            occurredAt = fixedInstant.toEpochMilli() + 5_000L,
            parseEngine = PendingCaptureEntity.ENGINE_LOCAL_RULE,
            crossSourceAutoDropSeconds = 10,
        )
        assertEquals(IngestCaptureResult.DroppedCrossSourceDuplicate, alipayPrimary)
    }

    @Test
    fun `quick reply commits directly and dismisses matching pending capture notification`() = runTest {
        val bankPending = pendingCaptureRepository.ingestNotification(
            effectivePackage = PaymentSourceRegistry.PKG_ANDROID_MMS,
            sourceAppLabel = "招商银行",
            amountCents = 2800L,
            type = TransactionType.EXPENSE,
            suggestedCategoryId = null,
            note = "招商银行 · 银行消费",
            rawTitle = "招商银行",
            rawContent = "您尾号8848卡消费28.00元",
            occurredAt = fixedInstant.toEpochMilli() - 20_000L,
            parseEngine = PendingCaptureEntity.ENGINE_LOCAL_RULE,
        ) as IngestCaptureResult.Created

        val outcome = processor.process("午饭 28")
        assertTrue(outcome is QuickReplyOutcome.Committed)
        assertEquals(
            PendingCaptureEntity.STATUS_DISMISSED,
            db.pendingCaptureDao().getById(bankPending.entity.id)!!.status,
        )
        assertEquals(listOf(bankPending.entity.id), fakeNotifier.cancelledCaptureIds)
    }

    @Test
    fun `AI multi-draft quick reply stages pending captures instead of bulk committing`() = runBlocking {
        settingsStore.upsertAiProfile(
            AiModelProfile(
                id = "p1",
                name = "Test",
                baseUrl = mockWebServer.url("/v1").toString(),
                apiKey = "sk-test-key",
                modelName = "gpt-test",
            ),
        )
        mockWebServer.enqueue(
            MockResponse().setBody(
                """
                {
                  "choices": [{
                    "message": {
                      "content": "{\"items\":[{\"type\":\"EXPENSE\",\"amount\":\"32.00\",\"category\":\"餐饮\",\"note\":\"午饭\",\"date\":\"2026-12-25\"},{\"type\":\"EXPENSE\",\"amount\":\"18.00\",\"category\":\"交通\",\"note\":\"打车\",\"date\":\"2026-12-25\"}]}"
                    }
                  }]
                }
                """.trimIndent(),
            ),
        )

        val outcome = processor.process("午饭32，打车18")
        assertTrue(outcome is QuickReplyOutcome.StagedMultiDraft)
        assertEquals(2, (outcome as QuickReplyOutcome.StagedMultiDraft).count)
        assertEquals(2, fakeFallback.multiDraftCount)
        assertEquals(0, summaryProvider.loadSummary().todayRecordCount)
        assertEquals(2, db.pendingCaptureDao().getPendingOnce().size)
    }

    @Test
    fun `stageQuickReplyDrafts flags matching committed tx as suspected duplicate while keeping same-amount distinct merchants clean`() = runTest {
        val foodCatId = db.categoryDao().getByTypeAndName("EXPENSE", "餐饮")!!.id
        val transportCatId = db.categoryDao().getByTypeAndName("EXPENSE", "交通")!!.id
        val now = fixedInstant.toEpochMilli()

        // Existing committed lunch ¥32.00
        db.transactionDao().insert(
            TransactionEntity(
                amountCents = 3200L,
                type = "EXPENSE",
                categoryId = foodCatId,
                note = "老乡鸡",
                occurredAt = now - 30_000L,
                createdAt = now - 30_000L,
                updatedAt = now - 30_000L,
                source = TransactionSource.AUTO_NOTIFICATION.dbValue,
            ),
        )

        val staged = pendingCaptureRepository.stageQuickReplyDrafts(
            listOf(
                com.finspark.app.data.repository.QuickReplyDraftInput(
                    amountCents = 3200L,
                    type = TransactionType.EXPENSE,
                    categoryId = foodCatId,
                    note = "午饭",
                    occurredAt = now,
                    source = TransactionSource.AI_TEXT,
                    parseEngine = PendingCaptureEntity.ENGINE_AI_FALLBACK,
                    rawContent = "午饭32，打车32",
                ),
                com.finspark.app.data.repository.QuickReplyDraftInput(
                    amountCents = 3200L,
                    type = TransactionType.EXPENSE,
                    categoryId = transportCatId,
                    note = "打车",
                    occurredAt = now,
                    source = TransactionSource.AI_TEXT,
                    parseEngine = PendingCaptureEntity.ENGINE_AI_FALLBACK,
                    rawContent = "午饭32，打车32",
                ),
            ),
        )
        assertEquals(2, staged.size)
        val lunch = staged.first { it.note == "午饭" }
        val taxi = staged.first { it.note == "打车" }
        assertTrue(lunch.isSuspectedDuplicate)
        assertFalse(taxi.isSuspectedDuplicate)
    }

    @Test
    fun `unparseable text without AI triggers fallback notification with prefill`() = runTest {
        val outcome = processor.process("昨天和朋友聚餐")
        assertTrue(outcome is QuickReplyOutcome.FallbackNeeded)
        assertFalse((outcome as QuickReplyOutcome.FallbackNeeded).hasAiProfile)
        assertEquals("昨天和朋友聚餐", fakeFallback.lastPrefill)
    }

    private class FakeNotifier : AutoCaptureNotifier {
        val committedIds = mutableListOf<Long>()
        val pendingIds = mutableListOf<Long>()
        val cancelledCaptureIds = mutableListOf<Long>()

        override fun notifyPendingCapture(capture: PendingCaptureEntity, showQuickActions: Boolean) {
            pendingIds.add(capture.id)
        }

        override fun cancelCaptureNotification(captureId: Long) {
            cancelledCaptureIds.add(captureId)
        }

        override fun notifyAutoCommitted(
            transactionId: Long,
            sourceLabel: String,
            amountCents: Long,
            type: TransactionType,
            categoryName: String?,
            note: String,
        ) {
            committedIds.add(transactionId)
        }

        override fun cancelCommittedNotification(transactionId: Long) = Unit
    }

    private class FakeFallbackNotifier : QuickEntryFallbackNotifier {
        var lastPrefill: String? = null
        var multiDraftCount: Int = 0

        override fun notifyParseFallback(prefillText: String, hasAiProfile: Boolean) {
            lastPrefill = prefillText
        }

        override fun notifyMultiDraftStaged(count: Int) {
            multiDraftCount = count
        }

        override fun notifyScreenshotNotice(title: String, body: String, screenshotToken: String?) = Unit
    }

    private class FakeCryptoProvider : CryptoProvider {
        override fun encrypt(plaintext: String, associatedData: String): String =
            Base64.getEncoder().encodeToString("$associatedData|$plaintext".toByteArray(Charsets.UTF_8))

        override fun decrypt(ciphertextBase64: String, associatedData: String): String {
            val decoded = String(Base64.getDecoder().decode(ciphertextBase64), Charsets.UTF_8)
            val prefix = "$associatedData|"
            require(decoded.startsWith(prefix)) { "AAD mismatch" }
            return decoded.removePrefix(prefix)
        }
    }
}
