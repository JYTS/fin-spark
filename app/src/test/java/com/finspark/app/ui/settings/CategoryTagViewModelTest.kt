package com.finspark.app.ui.settings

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
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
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
class CategoryTagViewModelTest {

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
    fun categoryManagement_createArchiveRestoreConflictDeleteAndLastActiveGuard() = runTest(testDispatcher) {
        val vm = CategoryTagViewModel(categoryRepo, tagRepo)
        advanceUntilIdle()

        assertEquals(9, vm.uiState.value.expenseActiveCount)
        assertEquals(4, vm.uiState.value.incomeActiveCount)

        // Blank name error
        var err: String? = null
        vm.createCategory("  ", "pets", false, onSuccess = {}, onError = { err = it })
        advanceUntilIdle()
        assertEquals("分类名称不能为空", err)

        // Create new category "宠物"
        var created = false
        vm.createCategory("宠物", "pets", false, onSuccess = { created = true }, onError = {})
        advanceUntilIdle()
        assertTrue(created)
        assertEquals(10, vm.uiState.value.expenseActiveCount)
        val pet = vm.uiState.value.activeCategories.first { it.category.name == "宠物" }

        // Archive "宠物" then re-create triggers pendingArchivedConflict
        vm.archiveCategory(pet.category.id)
        advanceUntilIdle()
        assertEquals(9, vm.uiState.value.expenseActiveCount)
        assertEquals(1, vm.uiState.value.archivedCategories.size)

        vm.createCategory("宠物", "pets", false, onSuccess = {}, onError = {})
        advanceUntilIdle()
        assertNotNull(vm.uiState.value.pendingArchivedConflict)
        assertEquals(pet.category.id, vm.uiState.value.pendingArchivedConflict?.id)

        // Confirm restore clears conflict and returns it to active
        vm.confirmRestoreArchivedConflict()
        advanceUntilIdle()
        assertNull(vm.uiState.value.pendingArchivedConflict)
        assertEquals(10, vm.uiState.value.expenseActiveCount)

        // Delete unused category succeeds; deleting category with transactions is blocked
        var deletedUnused = false
        vm.deleteCategory(pet.category.id, onSuccess = { deletedUnused = true })
        advanceUntilIdle()
        assertTrue(deletedUnused)
        assertEquals(9, vm.uiState.value.expenseActiveCount)

        val food = vm.uiState.value.activeCategories.first()
        txRepo.createTransaction(1000L, TransactionType.EXPENSE, food.category.id, "餐", fixedClock.millis())
        advanceUntilIdle()
        var inUseErr: String? = null
        vm.deleteCategory(food.category.id, onSuccess = {}, onError = { inUseErr = it })
        advanceUntilIdle()
        assertEquals("该分类关联历史流水，仅可归档不可删除", inUseErr)

        // Rename category: success, AlreadyExists, ArchivedConflict + dismissArchivedConflict
        val transport = vm.uiState.value.activeCategories[1]
        var renamed = false
        vm.renameCategory(transport.category.id, "通勤", "transport", false, onSuccess = { renamed = true }, onError = {})
        advanceUntilIdle()
        assertTrue(renamed)
        assertTrue(vm.uiState.value.activeCategories.any { it.category.name == "通勤" })

        var dupRenameErr: String? = null
        vm.renameCategory(transport.category.id, "餐饮", "transport", false, onSuccess = {}, onError = { dupRenameErr = it })
        advanceUntilIdle()
        assertEquals("已存在同名分类「餐饮」", dupRenameErr)

        val shopping = vm.uiState.value.activeCategories.first { it.category.name == "购物" }
        vm.archiveCategory(shopping.category.id)
        advanceUntilIdle()
        vm.renameCategory(transport.category.id, "购物", "transport", false, onSuccess = {}, onError = {})
        advanceUntilIdle()
        assertEquals(shopping.category.id, vm.uiState.value.pendingArchivedConflict?.id)
        vm.dismissArchivedConflict()
        advanceUntilIdle()
        assertNull(vm.uiState.value.pendingArchivedConflict)

        // Switch to INCOME and archive all but last -> archiving or deleting last active category is blocked
        vm.selectType(TransactionType.INCOME)
        advanceUntilIdle()
        val incomes = vm.uiState.value.activeCategories
        for (inc in incomes.dropLast(1)) {
            vm.archiveCategory(inc.category.id)
            advanceUntilIdle()
        }
        vm.archiveCategory(incomes.last().category.id)
        advanceUntilIdle()
        assertEquals("每种收支类型至少保留 1 个活跃分类", vm.uiState.value.feedbackMessage)
        assertEquals(1, vm.uiState.value.incomeActiveCount)

        var lastDeleteErr: String? = null
        vm.deleteCategory(incomes.last().category.id, onSuccess = {}, onError = { lastDeleteErr = it })
        advanceUntilIdle()
        assertEquals("每种收支类型至少保留 1 个活跃分类", lastDeleteErr)
    }

    @Test
    fun tagManagement_createDuplicateRenameAndDeleteFlow() = runTest(testDispatcher) {
        val vm = CategoryTagViewModel(categoryRepo, tagRepo)
        advanceUntilIdle()

        var ok = false
        vm.createTag("咖啡", onSuccess = { ok = true }, onError = {})
        advanceUntilIdle()
        assertTrue(ok)
        assertEquals(listOf("咖啡"), vm.uiState.value.tags.map { it.name })

        var dupErr: String? = null
        vm.createTag(" 咖啡 ", onSuccess = {}, onError = { dupErr = it })
        advanceUntilIdle()
        assertEquals("已存在同名标签「#咖啡」", dupErr)

        vm.createTag("午餐", onSuccess = {}, onError = {})
        advanceUntilIdle()
        val coffeeId = vm.uiState.value.tags.first { it.name == "咖啡" }.id

        var renameDupErr: String? = null
        vm.renameTag(coffeeId, "午餐", onSuccess = {}, onError = { renameDupErr = it })
        advanceUntilIdle()
        assertEquals("已存在同名标签「#午餐」", renameDupErr)

        var renameBlankErr: String? = null
        vm.renameTag(coffeeId, "   ", onSuccess = {}, onError = { renameBlankErr = it })
        advanceUntilIdle()
        assertEquals("标签名称不能为空", renameBlankErr)

        vm.renameTag(coffeeId, "手冲咖啡", onSuccess = {}, onError = {})
        advanceUntilIdle()
        assertTrue(vm.uiState.value.tags.any { it.name == "手冲咖啡" })

        vm.deleteTag(coffeeId)
        advanceUntilIdle()
        assertEquals(listOf("午餐"), vm.uiState.value.tags.map { it.name })

        var missingDeleteErr: String? = null
        vm.deleteTag(999_999L, onSuccess = {}, onError = { missingDeleteErr = it })
        advanceUntilIdle()
        assertEquals("该标签不存在", missingDeleteErr)
    }
}
