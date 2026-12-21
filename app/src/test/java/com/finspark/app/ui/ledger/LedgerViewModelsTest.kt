package com.finspark.app.ui.ledger

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.finspark.app.data.local.db.FinSparkDatabase
import com.finspark.app.data.local.db.PrepopulateCallback
import com.finspark.app.data.repository.CategoryRepository
import com.finspark.app.data.repository.TagRepository
import com.finspark.app.data.repository.TransactionRepository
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
    }

    @After
    fun tearDown() {
        database.close()
        Dispatchers.resetMain()
    }

    @Test
    fun quickRecordAndHomeViewModels_saveExpressionKeepOpenAndEditDeleteFlow() = runTest(testDispatcher) {
        val homeVm = LedgerHomeViewModel(txRepo, fixedClock, zone)
        val quickVm = QuickRecordViewModel(categoryRepo, tagRepo, txRepo, fixedClock, zone)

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
}
