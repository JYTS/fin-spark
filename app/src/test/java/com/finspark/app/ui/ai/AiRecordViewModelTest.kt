package com.finspark.app.ui.ai

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import java.io.File
import java.io.FileOutputStream
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.finspark.app.ai.client.OpenAiCompatibleClient
import com.finspark.app.ai.image.ScreenshotProcessor
import com.finspark.app.ai.parser.AiRecordParser
import com.finspark.app.ai.parser.CategorySuggestion
import com.finspark.app.capture.AutoCaptureNotifier
import com.finspark.app.capture.PaymentRuleParser
import com.finspark.app.capture.PaymentSourceRegistry
import com.finspark.app.data.local.db.FinSparkDatabase
import com.finspark.app.data.local.db.PendingCaptureEntity
import com.finspark.app.data.local.db.PrepopulateCallback
import com.finspark.app.data.local.db.TransactionEntity
import com.finspark.app.data.local.prefs.AiModelProfile
import com.finspark.app.data.local.prefs.EncryptedSettingsStore
import com.finspark.app.data.local.prefs.InMemoryTinkCryptoProvider
import com.finspark.app.data.repository.CategoryRepository
import com.finspark.app.data.repository.IngestCaptureResult
import com.finspark.app.data.repository.PendingCaptureRepository
import com.finspark.app.data.repository.ReconcileCommitSummary
import com.finspark.app.data.repository.TagRepository
import com.finspark.app.data.repository.TransactionRepository
import com.finspark.app.domain.dedup.DraftDuplicateResolution
import com.finspark.app.domain.model.TransactionSource
import com.finspark.app.domain.model.TransactionType
import java.time.Clock
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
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
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AiRecordViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private val zone = ZoneId.of("Asia/Shanghai")
    private val fixedClock = Clock.fixed(Instant.parse("2026-12-22T04:00:00Z"), zone)

    private lateinit var server: MockWebServer
    private lateinit var database: FinSparkDatabase
    private lateinit var store: EncryptedSettingsStore
    private lateinit var client: OpenAiCompatibleClient
    private lateinit var screenshotProcessor: ScreenshotProcessor
    private lateinit var categoryRepo: CategoryRepository
    private lateinit var tagRepo: TagRepository
    private lateinit var txRepo: TransactionRepository
    private lateinit var pendingRepo: PendingCaptureRepository

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        server = MockWebServer()
        server.start()
        val context = ApplicationProvider.getApplicationContext<Application>()
        database = Room.inMemoryDatabaseBuilder(context, FinSparkDatabase::class.java)
            .addCallback(PrepopulateCallback())
            .setQueryExecutor { it.run() }
            .setTransactionExecutor { it.run() }
            .allowMainThreadQueries()
            .build()
        store = EncryptedSettingsStore(InMemoryPrefsDataStore(), InMemoryTinkCryptoProvider())
        val okHttp = OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .followRedirects(false)
            .build()
        client = OpenAiCompatibleClient(okHttp, allowInsecureHttpForTesting = true)
        screenshotProcessor = ScreenshotProcessor(context.contentResolver)
        categoryRepo = CategoryRepository(database)
        tagRepo = TagRepository(database)
        txRepo = TransactionRepository(database, fixedClock)
        pendingRepo = PendingCaptureRepository(database, fixedClock, zone)
    }

    @After
    fun tearDown() {
        database.close()
        server.shutdown()
        Dispatchers.resetMain()
    }

    @Test
    fun textParseAdoptSuggestedCategorySwitchTypeAndCommitAtomically() = runTest(testDispatcher) {
        store.upsertAiProfile(
            AiModelProfile(
                id = "ds",
                name = "DeepSeek",
                baseUrl = server.url("/").toString(),
                apiKey = "sk-test-text-only",
                modelName = "deepseek-chat",
                supportsVision = false,
            ),
        )

        // Pre-create an existing tag so AI prompt includes it
        tagRepo.createTag("报销")

        val vm = AiRecordViewModel(
            encryptedSettingsStore = store,
            openAiCompatibleClient = client,
            screenshotProcessor = screenshotProcessor,
            aiRecordParser = AiRecordParser(),
            categoryRepository = categoryRepo,
            tagRepository = tagRepo,
            transactionRepository = txRepo,
            pendingCaptureRepository = pendingRepo,
            clock = fixedClock,
            zoneId = zone,
        )
        advanceUntilIdle()

        // Non-vision default blocks screenshot parsing with clear guidance
        vm.setInputMode(AiRecordInputMode.IMAGE)
        vm.selectScreenshotUri(Uri.parse("content://test/receipt.jpg"))
        advanceUntilIdle()
        vm.parseScreenshot()
        advanceUntilIdle()
        assertNotNull(vm.uiState.value.errorMessage)
        assertTrue(vm.uiState.value.errorMessage!!.contains("识图"))

        // Switch to TEXT and parse multi-item response with suggestedNewCategory
        vm.setInputMode(AiRecordInputMode.TEXT)
        vm.updateTextInput("买羽毛球拍 380，下午打车 18")
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """
                    {
                      "choices": [
                        {
                          "message": {
                            "role": "assistant",
                            "content": "{\"items\":[{\"type\":\"EXPENSE\",\"amount\":\"380.00\",\"categoryName\":\"其他\",\"suggestedNewCategory\":\"运动\",\"date\":\"2026-12-21\",\"note\":\"羽毛球拍\",\"tags\":[\"球拍\",\"多余标签\"]},{\"type\":\"EXPENSE\",\"amount\":\"18.00\",\"categoryName\":\"交通\",\"date\":\"2026-12-22\",\"note\":\"打车\"}]}"
                          }
                        }
                      ]
                    }
                    """.trimIndent(),
                ),
        )

        vm.parseText()
        advanceUntilIdle()
        var waited = 0
        while (vm.uiState.value.isParsing && waited < 60) {
            Thread.sleep(20)
            advanceUntilIdle()
            waited++
        }

        // Verify existing user tags were passed to AI prompt
        val sentBody = server.takeRequest().body.readUtf8()
        assertTrue(sentBody.contains("报销"))

        // Drafts are NEVER committed silently before user taps commit
        assertEquals(0, txRepo.observeByRange(0L, Long.MAX_VALUE).first().size)
        assertEquals(2, vm.uiState.value.drafts.size)
        val firstDraft = vm.uiState.value.drafts[0]
        assertEquals(CategorySuggestion.CreateNew("运动"), firstDraft.categorySuggestion)
        assertEquals(listOf("球拍", "多余标签"), firstDraft.suggestedNewTagNames)

        // User removes unwanted AI-suggested new tag before commit -> never created in DB
        vm.removeSuggestedTag(firstDraft.draftKey, "多余标签")
        advanceUntilIdle()
        assertEquals(listOf("球拍"), vm.uiState.value.drafts[0].suggestedNewTagNames)

        // Adopt opt-in suggested category "运动" -> creates category & selects it on draft
        vm.adoptCategorySuggestion(firstDraft.draftKey)
        advanceUntilIdle()
        val updatedFirst = vm.uiState.value.drafts[0]
        assertNull(updatedFirst.categorySuggestion)
        val sportsCat = categoryRepo.observeActiveByType(TransactionType.EXPENSE).first().firstOrNull { it.name == "运动" }
        assertNotNull(sportsCat)
        assertEquals(sportsCat!!.id, updatedFirst.categoryId)

        // Switching 2nd draft type EXPENSE -> INCOME resets categoryId to valid INCOME category
        val secondDraft = vm.uiState.value.drafts[1]
        vm.updateDraftType(secondDraft.draftKey, TransactionType.INCOME)
        advanceUntilIdle()
        val incomeCatIds = categoryRepo.observeActiveByType(TransactionType.INCOME).first().map { it.id }.toSet()
        assertTrue(vm.uiState.value.drafts[1].categoryId in incomeCatIds)
        // Switch back to EXPENSE for final commit
        vm.updateDraftType(secondDraft.draftKey, TransactionType.EXPENSE)
        advanceUntilIdle()

        // Commit batch atomically
        var committedCount = 0
        var committedMonth: YearMonth? = null
        vm.commitAllDrafts { summary ->
            committedCount = summary.createdCount
            committedMonth = summary.latestMonth
        }
        advanceUntilIdle()

        assertEquals(2, committedCount)
        assertEquals(YearMonth.of(2026, 12), committedMonth)
        assertTrue(vm.uiState.value.drafts.isEmpty())

        val persisted = txRepo.observeByRange(0L, Long.MAX_VALUE).first()
        assertEquals(2, persisted.size)
        assertTrue(persisted.all { it.source == TransactionSource.AI_TEXT })
        val racketTx = persisted.first { it.note == "羽毛球拍" }
        assertEquals(38_000L, racketTx.amountCents)
        assertEquals("运动", racketTx.category.name)
        assertEquals(listOf("球拍"), racketTx.tags.map { it.name })
        // Removed suggested tag was never persisted to tags table
        assertFalse(tagRepo.observeAll().first().any { it.name == "多余标签" })
    }

    @Test
    fun cancelParsing_abortsInFlightCallAndLeavesDraftsEmpty() = runTest(testDispatcher) {
        store.upsertAiProfile(
            AiModelProfile(
                id = "gem",
                name = "Gemini Vision",
                baseUrl = server.url("/v1").toString(),
                apiKey = "sk-vision-key-123",
                modelName = "gemini-2.5-flash",
                supportsVision = true,
            ),
        )
        // Pre-create an existing tag so AI prompt includes it
        tagRepo.createTag("报销")

        val vm = AiRecordViewModel(
            encryptedSettingsStore = store,
            openAiCompatibleClient = client,
            screenshotProcessor = screenshotProcessor,
            aiRecordParser = AiRecordParser(),
            categoryRepository = categoryRepo,
            tagRepository = tagRepo,
            transactionRepository = txRepo,
            pendingCaptureRepository = pendingRepo,
            clock = fixedClock,
            zoneId = zone,
        )
        advanceUntilIdle()

        vm.setInputMode(AiRecordInputMode.TEXT)
        vm.updateTextInput("晚饭 50")
        server.enqueue(
            MockResponse()
                .setBodyDelay(500, TimeUnit.MILLISECONDS)
                .setResponseCode(200)
                .setBody("""{"choices":[{"message":{"content":"{\"items\":[{\"type\":\"EXPENSE\",\"amount\":\"50\",\"categoryName\":\"餐饮\",\"note\":\"晚饭\"}]}"}}]}"""),
        )
        vm.parseText()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.isParsing)
        vm.cancelParsing()
        advanceUntilIdle()
        assertFalse(vm.uiState.value.isParsing)
        assertTrue(vm.uiState.value.drafts.isEmpty())
    }

    @Test
    fun screenshotParse_restoresArchivedRollsBackAndStripsRawContent() = runTest(testDispatcher) {
        val context = ApplicationProvider.getApplicationContext<Application>()
        store.upsertAiProfile(
            AiModelProfile(
                id = "gem",
                name = "Gemini Vision",
                baseUrl = server.url("/v1").toString(),
                apiKey = "sk-vision-key-123",
                modelName = "gemini-2.5-flash",
                supportsVision = true,
            ),
        )

        // Archive an expense category so AI can propose RestoreArchived
        val transit = categoryRepo.observeActiveByType(TransactionType.EXPENSE).first().first { it.name == "交通" }
        categoryRepo.archiveCategory(transit.id)

        // Pre-create an existing tag so AI prompt includes it
        tagRepo.createTag("报销")

        val vm = AiRecordViewModel(
            encryptedSettingsStore = store,
            openAiCompatibleClient = client,
            screenshotProcessor = screenshotProcessor,
            aiRecordParser = AiRecordParser(),
            categoryRepository = categoryRepo,
            tagRepository = tagRepo,
            transactionRepository = txRepo,
            pendingCaptureRepository = pendingRepo,
            clock = fixedClock,
            zoneId = zone,
        )
        advanceUntilIdle()

        // Screenshot parse with real PNG temp file -> AI_IMAGE, RestoreArchived suggestion, rawContent == null
        val pngFile = File(context.cacheDir, "test_receipt.png")
        val bmp = Bitmap.createBitmap(400, 600, Bitmap.Config.ARGB_8888)
        FileOutputStream(pngFile).use { fos ->
            bmp.compress(Bitmap.CompressFormat.PNG, 100, fos)
        }
        bmp.recycle()

        vm.setInputMode(AiRecordInputMode.IMAGE)
        vm.selectScreenshotUri(Uri.fromFile(pngFile))
        advanceUntilIdle()

        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """
                    {
                      "choices": [
                        {
                          "message": {
                            "content": "{\"items\":[{\"type\":\"EXPENSE\",\"amount\":\"26.50\",\"categoryName\":\"交通\",\"date\":\"2026-12-22\",\"note\":\"网约车发票\"}]}"
                          }
                        }
                      ]
                    }
                    """.trimIndent(),
                ),
        )
        vm.parseScreenshot()
        advanceUntilIdle()
        var waited = 0
        while (vm.uiState.value.isParsing && waited < 80) {
            Thread.sleep(20)
            advanceUntilIdle()
            waited++
        }
        assertEquals(1, vm.uiState.value.drafts.size)
        val imgDraft = vm.uiState.value.drafts.single()
        assertEquals(TransactionSource.AI_IMAGE, imgDraft.source)
        assertNull(imgDraft.rawContent)
        assertTrue(imgDraft.categorySuggestion is CategorySuggestion.RestoreArchived)

        // Adopt RestoreArchived -> restores "交通" and assigns it
        vm.adoptCategorySuggestion(imgDraft.draftKey)
        advanceUntilIdle()
        assertEquals(transit.id, vm.uiState.value.drafts.single().categoryId)
        assertNull(vm.uiState.value.drafts.single().categorySuggestion)

        // Archive "交通" again right before commit -> batch commit rolls back cleanly with error message
        categoryRepo.archiveCategory(transit.id)
        var committed = 0
        vm.commitAllDrafts { summary -> committed = summary.createdCount }
        advanceUntilIdle()
        assertEquals(0, committed)
        assertNotNull(vm.uiState.value.errorMessage)
        assertTrue(txRepo.observeByRange(0L, Long.MAX_VALUE).first().isEmpty())

        // Restore "交通" and commit successfully -> persisted AI_IMAGE has rawContent == null
        categoryRepo.restoreCategory(transit.id)
        vm.commitAllDrafts { summary -> committed = summary.createdCount }
        advanceUntilIdle()
        assertEquals(1, committed)
        val saved = txRepo.observeByRange(0L, Long.MAX_VALUE).first().single()
        assertEquals(TransactionSource.AI_IMAGE, saved.source)
        assertNull(saved.rawContent)
        assertEquals(2_650L, saved.amountCents)
        assertNull(vm.uiState.value.selectedImageUri)
        pngFile.delete()
    }

    @Test
    fun dedupReconciliation_singleEnrich_multiOneToOneAndAllSkip() = runTest(testDispatcher) {
        store.upsertAiProfile(
            AiModelProfile(
                id = "ds",
                name = "DeepSeek",
                baseUrl = server.url("/").toString(),
                apiKey = "sk-test",
                modelName = "deepseek-chat",
                supportsVision = false,
            ),
        )
        val otherExpenseId = categoryRepo.observeActiveByType(TransactionType.EXPENSE).first().first { it.name == "其他" }.id
        val foodId = categoryRepo.observeActiveByType(TransactionType.EXPENSE).first().first { it.name == "餐饮" }.id
        val cancelledPendingIds = mutableListOf<Long>()
        val fakeNotifier = object : AutoCaptureNotifier {
            override fun notifyPendingCapture(capture: PendingCaptureEntity, showQuickActions: Boolean) = Unit
            override fun cancelCaptureNotification(captureId: Long) { cancelledPendingIds.add(captureId) }
            override fun notifyAutoCommitted(
                transactionId: Long,
                sourceLabel: String,
                amountCents: Long,
                type: TransactionType,
                categoryName: String?,
                note: String,
            ) = Unit
            override fun cancelCommittedNotification(transactionId: Long) = Unit
        }

        // Seed rough bank auto-captured tx at 12:00:35 Asia/Shanghai (fixedClock = 2026-12-22 12:00:00+08:00)
        val roughTxId = database.transactionDao().insert(
            TransactionEntity(
                amountCents = 1800L,
                type = "EXPENSE",
                categoryId = otherExpenseId,
                note = "招商银行 · 银行消费",
                occurredAt = fixedClock.millis() + 35_000L,
                createdAt = fixedClock.millis() + 35_000L,
                updatedAt = fixedClock.millis() + 35_000L,
                source = TransactionSource.AUTO_NOTIFICATION.dbValue,
                externalId = "auto:com.android.mms:rough18:1",
            ),
        )
        // Seed a pending notification for ¥12.00 that multi-draft commit should auto-dismiss
        val pending12 = pendingRepo.ingestNotification(
            effectivePackage = PaymentSourceRegistry.PKG_WECHAT,
            sourceAppLabel = "微信支付",
            amountCents = 1200L,
            type = TransactionType.EXPENSE,
            suggestedCategoryId = foodId,
            note = "微信支付支出",
            rawTitle = "微信支付",
            rawContent = "付款¥12.00",
            occurredAt = fixedClock.millis() + 10_000L,
            parseEngine = PaymentRuleParser.ENGINE_LOCAL_RULE,
        ) as IngestCaptureResult.Created

        val vm = AiRecordViewModel(
            encryptedSettingsStore = store,
            openAiCompatibleClient = client,
            screenshotProcessor = screenshotProcessor,
            aiRecordParser = AiRecordParser(),
            categoryRepository = categoryRepo,
            tagRepository = tagRepo,
            transactionRepository = txRepo,
            pendingCaptureRepository = pendingRepo,
            clock = fixedClock,
            zoneId = zone,
            autoCaptureNotifier = fakeNotifier,
        )
        advanceUntilIdle()

        // 1. Multi-draft: two ¥18 coffees + one ¥12 snack -> 1-to-1 claims only first ¥18 as SKIP, keeps second ¥18 & ¥12 as CREATE_NEW
        vm.updateTextInput("瑞幸18，瑞幸18，包子12")
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """
                {"choices":[{"message":{"content":"{\"items\":[{\"type\":\"EXPENSE\",\"amount\":\"18.00\",\"categoryName\":\"餐饮\",\"date\":\"2026-12-22\",\"time\":\"12:00\",\"note\":\"瑞幸咖啡\"},{\"type\":\"EXPENSE\",\"amount\":\"18.00\",\"categoryName\":\"餐饮\",\"date\":\"2026-12-22\",\"time\":\"12:00\",\"note\":\"瑞幸咖啡\"},{\"type\":\"EXPENSE\",\"amount\":\"12.00\",\"categoryName\":\"餐饮\",\"date\":\"2026-12-22\",\"time\":\"12:00\",\"note\":\"包子铺\"}]}"}}]}
                """.trimIndent(),
            ),
        )
        vm.parseText()
        advanceUntilIdle()
        var waited = 0
        while (vm.uiState.value.isParsing && waited < 60) {
            Thread.sleep(20)
            advanceUntilIdle()
            waited++
        }

        val drafts = vm.uiState.value.drafts
        assertEquals(3, drafts.size)
        assertEquals(DraftDuplicateResolution.SKIP, drafts[0].resolution)
        assertEquals(roughTxId, drafts[0].duplicateMatch?.matchedTransaction?.id)
        assertEquals(DraftDuplicateResolution.CREATE_NEW, drafts[1].resolution)
        assertNull(drafts[1].duplicateMatch?.matchedTransaction)
        assertEquals(DraftDuplicateResolution.CREATE_NEW, drafts[2].resolution)
        assertEquals(pending12.entity.id, drafts[2].duplicateMatch?.matchedPending?.id)

        // User switches first draft from SKIP -> UPDATE_EXISTING; editing note preserves userOverrodeAction
        vm.updateDraftResolution(drafts[0].draftKey, DraftDuplicateResolution.UPDATE_EXISTING)
        vm.updateDraftNote(drafts[0].draftKey, "瑞幸生椰拿铁")
        advanceUntilIdle()
        assertEquals(DraftDuplicateResolution.UPDATE_EXISTING, vm.uiState.value.drafts[0].resolution)

        var multiSummary: ReconcileCommitSummary? = null
        vm.commitAllDrafts { multiSummary = it }
        advanceUntilIdle()
        assertNotNull(multiSummary)
        assertEquals(2, multiSummary!!.createdCount)
        assertEquals(1, multiSummary!!.updatedCount)
        assertEquals(listOf(pending12.entity.id), cancelledPendingIds)
        assertEquals("瑞幸生椰拿铁", database.transactionDao().getEntityById(roughTxId)!!.note)
        assertEquals("auto:com.android.mms:rough18:1", database.transactionDao().getEntityById(roughTxId)!!.externalId)

        // 2. Single-draft hitting already rich tx with extra suggested tag -> recommends UPDATE_EXISTING;
        //    if user switches to SKIP -> allDraftsSkipped == true and does NOT write DB or create suggested tags
        val txCountBeforeSkip = txRepo.observeByRange(0L, Long.MAX_VALUE).first().size
        vm.updateTextInput("瑞幸生椰拿铁 18")
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """
                {"choices":[{"message":{"content":"{\"items\":[{\"type\":\"EXPENSE\",\"amount\":\"18.00\",\"categoryName\":\"餐饮\",\"date\":\"2026-12-22\",\"time\":\"12:00\",\"note\":\"瑞幸生椰拿铁\",\"tags\":[\"不应新建标签\"]}]}"}}]}
                """.trimIndent(),
            ),
        )
        vm.parseText()
        advanceUntilIdle()
        waited = 0
        while (vm.uiState.value.isParsing && waited < 60) {
            Thread.sleep(20)
            advanceUntilIdle()
            waited++
        }
        assertEquals(DraftDuplicateResolution.UPDATE_EXISTING, vm.uiState.value.drafts.single().resolution)
        vm.updateDraftResolution(vm.uiState.value.drafts.single().draftKey, DraftDuplicateResolution.SKIP)
        advanceUntilIdle()
        assertTrue(vm.uiState.value.allDraftsSkipped)
        assertTrue(vm.uiState.value.allDraftsValid)

        var skipSummary: ReconcileCommitSummary? = null
        vm.commitAllDrafts { skipSummary = it }
        advanceUntilIdle()
        assertEquals(0, skipSummary!!.totalMutatedCount)
        assertEquals(1, skipSummary!!.skippedCount)
        assertNull(skipSummary!!.latestMonth)
        assertEquals(txCountBeforeSkip, txRepo.observeByRange(0L, Long.MAX_VALUE).first().size)
        assertFalse(tagRepo.observeAll().first().any { it.name == "不应新建标签" })

        // 3. Single-draft hitting already rich tx WITHOUT extra info -> defaults directly to SKIP
        vm.updateTextInput("瑞幸生椰拿铁 18")
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """
                {"choices":[{"message":{"content":"{\"items\":[{\"type\":\"EXPENSE\",\"amount\":\"18.00\",\"categoryName\":\"餐饮\",\"date\":\"2026-12-22\",\"time\":\"12:00\",\"note\":\"瑞幸生椰拿铁\"}]}"}}]}
                """.trimIndent(),
            ),
        )
        vm.parseText()
        advanceUntilIdle()
        waited = 0
        while (vm.uiState.value.isParsing && waited < 60) {
            Thread.sleep(20)
            advanceUntilIdle()
            waited++
        }
        assertTrue(vm.uiState.value.allDraftsSkipped)
        assertEquals(DraftDuplicateResolution.SKIP, vm.uiState.value.drafts.single().resolution)

        // 4. Rapid edit-then-commit guard: user switches to UPDATE_EXISTING, edits amount to 99.00,
        //    and IMMEDIATELY taps commit before debounce finishes -> must abort & refresh to CREATE_NEW (never overwrite ¥18 tx)
        val singleKey = vm.uiState.value.drafts.single().draftKey
        vm.updateDraftResolution(singleKey, DraftDuplicateResolution.UPDATE_EXISTING)
        vm.updateDraftAmount(singleKey, "99.00")
        var blockedCommitCalled = false
        vm.commitAllDrafts { blockedCommitCalled = true }
        advanceUntilIdle()
        assertFalse(blockedCommitCalled)
        assertFalse(vm.uiState.value.isCommitting)
        assertEquals(DraftDuplicateResolution.CREATE_NEW, vm.uiState.value.drafts.single().resolution)
        assertNull(vm.uiState.value.drafts.single().duplicateMatch)
        assertEquals(1800L, database.transactionDao().getEntityById(roughTxId)!!.amountCents)

        // 5. Debounced refresh when SKIP match disappears resets SKIP -> CREATE_NEW (never traps card collapsed)
        vm.updateDraftAmount(singleKey, "18.00")
        advanceUntilIdle()
        assertEquals(DraftDuplicateResolution.SKIP, vm.uiState.value.drafts.single().resolution)
        vm.updateDraftResolution(singleKey, DraftDuplicateResolution.SKIP) // mark userOverrodeAction = true
        vm.updateDraftAmount(singleKey, "77.00")
        advanceUntilIdle()
        assertEquals(DraftDuplicateResolution.CREATE_NEW, vm.uiState.value.drafts.single().resolution)
        assertNull(vm.uiState.value.drafts.single().duplicateMatch)
    }

    private class InMemoryPrefsDataStore : DataStore<Preferences> {
        private val mutex = Mutex()
        private val state = MutableStateFlow<Preferences>(emptyPreferences())
        override val data: Flow<Preferences> = state
        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
            mutex.withLock {
                val updated = transform(state.value)
                state.value = updated
                updated
            }
    }
}
