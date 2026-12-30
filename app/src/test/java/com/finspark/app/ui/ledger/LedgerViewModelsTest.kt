package com.finspark.app.ui.ledger

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.finspark.app.capture.AutoCaptureNotifier
import com.finspark.app.capture.PaymentRuleParser
import com.finspark.app.capture.PaymentSourceRegistry
import com.finspark.app.data.local.db.FinSparkDatabase
import com.finspark.app.data.local.db.PendingCaptureEntity
import com.finspark.app.data.local.db.PrepopulateCallback
import com.finspark.app.data.local.db.TransactionEntity
import com.finspark.app.data.repository.CategoryRepository
import com.finspark.app.data.repository.IngestCaptureResult
import com.finspark.app.data.repository.PendingCaptureRepository
import com.finspark.app.data.repository.TagRepository
import com.finspark.app.data.repository.TransactionRepository
import com.finspark.app.domain.dedup.DraftDuplicateResolution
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class LedgerViewModelsTest {

    private val testDispatcher = StandardTestDispatcher()
    private val zone = ZoneId.of("Asia/Shanghai")
    private val fixedClock = Clock.fixed(Instant.parse("2026-12-22T04:30:00Z"), zone)

    private lateinit var database: FinSparkDatabase
    private lateinit var categoryRepo: CategoryRepository
    private lateinit var tagRepo: TagRepository
    private lateinit var txRepo: TransactionRepository
    private lateinit var pendingRepo: PendingCaptureRepository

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
        tagRepo = TagRepository(database)
        txRepo = TransactionRepository(database, fixedClock)
        pendingRepo = PendingCaptureRepository(database, fixedClock, zone)
    }

    @After
    fun tearDown() {
        database.close()
        Dispatchers.resetMain()
    }

    @Test
    fun quickRecordAndHomeViewModels_saveExpressionKeepOpenAndEditDeleteFlow() = runTest(testDispatcher) {
        val homeVm = LedgerHomeViewModel(txRepo, fixedClock, zone, testDispatcher)
        val quickVm = QuickRecordViewModel(categoryRepo, tagRepo, txRepo, pendingRepo, fixedClock, zone)

        val homeCollector = backgroundScope.launch { homeVm.uiState.collect {} }
        val quickCollector = backgroundScope.launch { quickVm.uiState.collect {} }
        advanceUntilIdle()

        // Create tag inline and enter expression "18.5+6" -> ¥24.50
        quickVm.openForCreate()
        advanceUntilIdle()
        var tagCreated = false
        quickVm.createAndSelectTag("午餐", onError = {}, onCreated = { tagCreated = true })
        advanceUntilIdle()
        assertTrue(tagCreated)
        assertEquals(1, quickVm.uiState.value.selectedTagIds.size)

        "18.5".forEach { ch -> if (ch == '.') quickVm.onDot() else quickVm.onDigit(ch) }
        quickVm.onOperator('+')
        quickVm.onDigit('6')
        quickVm.updateNote("牛肉面+可乐")
        advanceUntilIdle()

        // Save with keepOpen=true ("再记一笔")
        var callbackMonth: YearMonth? = null
        var callbackKeepOpen: Boolean? = null
        quickVm.save(
            keepOpen = true,
            currentHomeMonth = homeVm.uiState.value.selectedMonth,
            onSaved = { month, keepOpen ->
                callbackMonth = month
                callbackKeepOpen = keepOpen
            },
        )
        advanceUntilIdle()

        assertEquals(YearMonth.of(2026, 12), callbackMonth)
        assertEquals(true, callbackKeepOpen)
        assertEquals("", quickVm.uiState.value.expression)
        assertEquals("", quickVm.uiState.value.note)
        assertTrue(quickVm.uiState.value.selectedTagIds.isEmpty())
        assertNotNull(quickVm.uiState.value.inlineNotice)

        // Verify Home reactively reflects the new transaction
        assertEquals(2450L, homeVm.uiState.value.totalExpenseCents)
        assertEquals(1, homeVm.uiState.value.dayGroups.size)
        val savedTx = homeVm.uiState.value.dayGroups.first().transactions.first()
        assertEquals(listOf("午餐"), savedTx.tags.map { it.name })

        // Archive that category, then open tx for edit — archived category remains visible & selected
        val origCatId = savedTx.category.id
        categoryRepo.archiveCategory(origCatId)
        advanceUntilIdle()
        val refreshedTx = txRepo.getById(savedTx.id)!!
        quickVm.openForEdit(refreshedTx)
        advanceUntilIdle()

        assertTrue(quickVm.uiState.value.isEditMode)
        assertEquals(origCatId, quickVm.uiState.value.selectedCategoryId)
        assertTrue(quickVm.uiState.value.categories.any { it.id == origCatId && it.isArchived })

        // Cross-month edit: move to 2026-11-15 and save
        quickVm.selectDate(LocalDate.of(2026, 11, 15))
        var editedMonth: YearMonth? = null
        quickVm.save(
            keepOpen = false,
            currentHomeMonth = homeVm.uiState.value.selectedMonth,
            onSaved = { month, _ -> editedMonth = month },
        )
        advanceUntilIdle()
        assertEquals(YearMonth.of(2026, 11), editedMonth)

        // Switching Home month shows it in November, not December
        assertEquals(0L, homeVm.uiState.value.totalExpenseCents)
        homeVm.selectMonth(YearMonth.of(2026, 11))
        advanceUntilIdle()
        assertEquals(2450L, homeVm.uiState.value.totalExpenseCents)

        // Delete editing transaction removes it
        var deleted = false
        quickVm.deleteEditingTransaction { deleted = true }
        advanceUntilIdle()
        assertTrue(deleted)
        assertEquals(0L, homeVm.uiState.value.totalExpenseCents)

        // Income switch updates available categories
        quickVm.openForCreate()
        quickVm.selectType(TransactionType.INCOME)
        advanceUntilIdle()
        assertFalse(quickVm.uiState.value.isEditMode)
        assertEquals(4, quickVm.uiState.value.categories.size)
        assertEquals(4, categoryRepo.observeActiveByType(TransactionType.INCOME).first().size)

        homeCollector.cancel()
        quickCollector.cancel()
    }

    @Test
    fun quickRecordViewModel_immediateTypeSwitchAndSaveUsesIncomeCategoryWithoutRace() = runTest(testDispatcher) {
        val quickVm = QuickRecordViewModel(categoryRepo, tagRepo, txRepo, pendingRepo, fixedClock, zone)
        val homeVm = LedgerHomeViewModel(txRepo, fixedClock, zone, testDispatcher)
        val homeCollector = backgroundScope.launch { homeVm.uiState.collect {} }

        // Do NOT call advanceUntilIdle() between selectType(INCOME) and save()
        quickVm.openForCreate()
        quickVm.selectType(TransactionType.INCOME)
        "5000".forEach { quickVm.onDigit(it) }
        var savedMonth: YearMonth? = null
        quickVm.save(
            keepOpen = false,
            currentHomeMonth = YearMonth.of(2026, 12),
            onSaved = { month, _ -> savedMonth = month },
        )
        advanceUntilIdle()

        assertEquals(YearMonth.of(2026, 12), savedMonth)
        assertEquals(500_000L, homeVm.uiState.value.totalIncomeCents)
        assertEquals(0L, homeVm.uiState.value.totalExpenseCents)
        homeCollector.cancel()
    }

    @Test
    fun viewModels_handleValidationErrorsDateShortcutsMonthSteppingAndTagToggle() = runTest(testDispatcher) {
        val homeVm = LedgerHomeViewModel(txRepo, fixedClock, zone, testDispatcher)
        val quickVm = QuickRecordViewModel(categoryRepo, tagRepo, txRepo, pendingRepo, fixedClock, zone)
        val homeCollector = backgroundScope.launch { homeVm.uiState.collect {} }
        advanceUntilIdle()

        // Month stepping
        assertEquals(YearMonth.of(2026, 12), homeVm.uiState.value.selectedMonth)
        homeVm.previousMonth()
        advanceUntilIdle()
        assertEquals(YearMonth.of(2026, 11), homeVm.uiState.value.selectedMonth)
        homeVm.nextMonth()
        advanceUntilIdle()
        assertEquals(YearMonth.of(2026, 12), homeVm.uiState.value.selectedMonth)

        // Validation errors: Empty, NonPositive ("5-5"), Overflow ("99999999.99+1")
        quickVm.openForCreate()
        quickVm.save(false, YearMonth.of(2026, 12)) { _, _ -> }
        advanceUntilIdle()
        assertEquals("请输入金额", quickVm.uiState.value.errorMessage)

        quickVm.onDigit('5')
        quickVm.onOperator('-')
        quickVm.onDigit('5')
        quickVm.save(false, YearMonth.of(2026, 12)) { _, _ -> }
        advanceUntilIdle()
        assertEquals("金额必须大于 ¥0.00", quickVm.uiState.value.errorMessage)

        quickVm.openForCreate()
        "99999999.99".forEach { if (it == '.') quickVm.onDot() else quickVm.onDigit(it) }
        quickVm.onOperator('+')
        quickVm.onDigit('1')
        quickVm.save(false, YearMonth.of(2026, 12)) { _, _ -> }
        advanceUntilIdle()
        assertEquals("金额超出上限", quickVm.uiState.value.errorMessage)

        // Date shortcuts & tag error / toggle
        quickVm.selectYesterday()
        advanceUntilIdle()
        assertEquals(LocalDate.of(2026, 12, 21), quickVm.uiState.value.selectedDate)
        quickVm.selectToday()
        advanceUntilIdle()
        assertEquals(LocalDate.of(2026, 12, 22), quickVm.uiState.value.selectedDate)

        var blankErr: String? = null
        quickVm.createAndSelectTag("   ", onError = { blankErr = it }, onCreated = {})
        advanceUntilIdle()
        assertEquals("标签名称不能为空", blankErr)

        quickVm.createAndSelectTag("报销", onError = {}, onCreated = {})
        advanceUntilIdle()
        val tagId = quickVm.uiState.value.selectedTagIds.single()
        quickVm.toggleTag(tagId)
        advanceUntilIdle()
        assertTrue(quickVm.uiState.value.selectedTagIds.isEmpty())
        quickVm.toggleTag(tagId)
        advanceUntilIdle()
        assertEquals(setOf(tagId), quickVm.uiState.value.selectedTagIds)

        homeCollector.cancel()
    }

    @Test
    fun quickRecordViewModel_rapidSaveTriggers3MinDuplicateDialogPreservingKeepOpenAndPeriodicFixed_andDismissesPending() = runTest(testDispatcher) {
        val foodCat = categoryRepo.observeActiveByType(TransactionType.EXPENSE).first().first { it.name == "餐饮" }
        val otherCat = categoryRepo.observeActiveByType(TransactionType.EXPENSE).first().first { it.name == "其他" }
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

        // Seed a rough bank auto-committed tx 40 seconds ago
        val existingTxId = database.transactionDao().insert(
            TransactionEntity(
                amountCents = 2500L,
                type = "EXPENSE",
                categoryId = otherCat.id,
                note = "招商银行 · 银行消费",
                occurredAt = fixedClock.millis() - 40_000L,
                createdAt = fixedClock.millis() - 40_000L,
                updatedAt = fixedClock.millis() - 40_000L,
                source = TransactionSource.AUTO_NOTIFICATION.dbValue,
                externalId = "auto:com.android.mms:manual25:1",
            ),
        )

        val quickVm = QuickRecordViewModel(
            categoryRepository = categoryRepo,
            tagRepository = tagRepo,
            transactionRepository = txRepo,
            pendingCaptureRepository = pendingRepo,
            clock = fixedClock,
            zoneId = zone,
            autoCaptureNotifier = fakeNotifier,
        )
        val collector = backgroundScope.launch { quickVm.uiState.collect {} }
        advanceUntilIdle()

        // Rapid save WITHOUT waiting for debounce -> must still catch 3-minute duplicate and show dialog with isSaving=false
        quickVm.openForCreate()
        quickVm.selectCategory(foodCat.id)
        quickVm.togglePeriodicFixed() // explicitly set true to verify preservation
        "25".forEach { quickVm.onDigit(it) }
        quickVm.updateNote("老乡鸡")
        var savedKeepOpen: Boolean? = null
        quickVm.save(
            keepOpen = true,
            currentHomeMonth = YearMonth.of(2026, 12),
            onSaved = { _, keepOpen -> savedKeepOpen = keepOpen },
        )
        advanceUntilIdle()

        assertFalse(quickVm.uiState.value.isSaving)
        assertNotNull(quickVm.uiState.value.duplicateConfirmDialog)
        assertEquals(existingTxId, quickVm.uiState.value.duplicateConfirmDialog!!.matchedTransaction.id)
        assertEquals(true, quickVm.uiState.value.duplicateConfirmDialog!!.keepOpen)
        assertEquals(null, savedKeepOpen)

        // Choose UPDATE_EXISTING -> enriches existing tx preserving externalId & isPeriodicFixed, honors keepOpen=true
        quickVm.resolveDuplicateAndSave(DraftDuplicateResolution.UPDATE_EXISTING) { _, keepOpen ->
            savedKeepOpen = keepOpen
        }
        advanceUntilIdle()

        assertEquals(true, savedKeepOpen)
        assertEquals("", quickVm.uiState.value.expression)
        assertEquals(null, quickVm.uiState.value.duplicateConfirmDialog)
        assertEquals(null, quickVm.uiState.value.duplicateMatch)
        val updatedTx = database.transactionDao().getEntityById(existingTxId)!!
        assertEquals("老乡鸡", updatedTx.note)
        assertEquals(foodCat.id, updatedTx.categoryId)
        assertEquals("auto:com.android.mms:manual25:1", updatedTx.externalId)
        assertTrue(updatedTx.isPeriodicFixed)

        // Pending capture reconciliation on normal manual save
        val pendingRow = pendingRepo.ingestNotification(
            effectivePackage = PaymentSourceRegistry.PKG_WECHAT,
            sourceAppLabel = "微信支付",
            amountCents = 1600L,
            type = TransactionType.EXPENSE,
            suggestedCategoryId = foodCat.id,
            note = "微信支付支出",
            rawTitle = "微信支付",
            rawContent = "付款¥16.00",
            occurredAt = fixedClock.millis() - 15_000L,
            parseEngine = PaymentRuleParser.ENGINE_LOCAL_RULE,
        ) as IngestCaptureResult.Created

        quickVm.openForCreate()
        "16".forEach { quickVm.onDigit(it) }
        quickVm.updateNote("面条")
        quickVm.save(false, YearMonth.of(2026, 12)) { _, _ -> }
        advanceUntilIdle()

        assertEquals(
            PendingCaptureEntity.STATUS_DISMISSED,
            database.pendingCaptureDao().getById(pendingRow.entity.id)!!.status,
        )
        assertEquals(listOf(pendingRow.entity.id), cancelledPendingIds)

        // Direct inline updateMatchedTransactionDirectly refuses stale target after rapid amount edit
        quickVm.openForCreate()
        "25".forEach { quickVm.onDigit(it) }
        quickVm.updateNote("老乡鸡")
        advanceUntilIdle() // let debounce populate duplicateMatch against existingTxId (¥25)
        assertEquals(existingTxId, quickVm.uiState.value.duplicateMatch?.matchedTransaction?.id)
        // Rapidly append '9' (becomes ¥259) and immediately tap inline "更新原笔" before debounce runs
        quickVm.onDigit('9')
        var directUpdated = false
        quickVm.updateMatchedTransactionDirectly(YearMonth.of(2026, 12)) { _, _ -> directUpdated = true }
        advanceUntilIdle()
        assertFalse(directUpdated)
        assertNotNull(quickVm.uiState.value.errorMessage)
        assertEquals(2500L, database.transactionDao().getEntityById(existingTxId)!!.amountCents)

        // resolveDuplicateAndSave(CREATE_NEW) creates a distinct second transaction
        quickVm.openForCreate()
        "25".forEach { quickVm.onDigit(it) }
        quickVm.updateNote("老乡鸡")
        quickVm.save(false, YearMonth.of(2026, 12)) { _, _ -> }
        advanceUntilIdle()
        assertNotNull(quickVm.uiState.value.duplicateConfirmDialog)
        var createdSecond = false
        quickVm.resolveDuplicateAndSave(DraftDuplicateResolution.CREATE_NEW) { _, _ -> createdSecond = true }
        advanceUntilIdle()
        assertTrue(createdSecond)
        assertEquals(
            2,
            database.transactionDao().findWithDetailsByTypeAmountAndRange(
                type = "EXPENSE",
                amountCents = 2500L,
                minOccurredAt = fixedClock.millis() - 120_000L,
                maxOccurredAt = fixedClock.millis() + 120_000L,
            ).size,
        )

        // Edit mode MUST NEVER trigger create-mode duplicate dialog or dismiss pending captures
        val pendingEdit25 = pendingRepo.ingestNotification(
            effectivePackage = PaymentSourceRegistry.PKG_ALIPAY,
            sourceAppLabel = "支付宝",
            amountCents = 2500L,
            type = TransactionType.EXPENSE,
            suggestedCategoryId = foodCat.id,
            note = "老乡鸡",
            rawTitle = "支付宝",
            rawContent = "付款¥25.00",
            occurredAt = fixedClock.millis() - 5_000L,
            parseEngine = PaymentRuleParser.ENGINE_LOCAL_RULE,
            crossSourceAutoDropSeconds = 0,
        )
        val editTarget = txRepo.getById(existingTxId)!!
        quickVm.openForEdit(editTarget)
        quickVm.updateNote("老乡鸡(已修改)")
        var editSaved = false
        quickVm.save(false, YearMonth.of(2026, 12)) { _, _ -> editSaved = true }
        advanceUntilIdle()
        assertTrue(editSaved)
        assertEquals(null, quickVm.uiState.value.duplicateConfirmDialog)
        if (pendingEdit25 is IngestCaptureResult.Created) {
            assertEquals(
                PendingCaptureEntity.STATUS_PENDING,
                database.pendingCaptureDao().getById(pendingEdit25.entity.id)!!.status,
            )
        }

        collector.cancel()
    }
}
