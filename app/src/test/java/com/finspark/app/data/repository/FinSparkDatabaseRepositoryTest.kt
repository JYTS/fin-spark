package com.finspark.app.data.repository

import android.app.Application
import android.database.sqlite.SQLiteConstraintException
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.finspark.app.data.local.db.FinSparkDatabase
import com.finspark.app.data.local.db.PrepopulateCallback
import com.finspark.app.domain.calculator.AmountExpressionEvaluator
import com.finspark.app.domain.calculator.LedgerDateTimeHelper
import com.finspark.app.domain.model.TransactionSource
import com.finspark.app.domain.model.TransactionType
import java.time.Clock
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class FinSparkDatabaseRepositoryTest {

    private lateinit var database: FinSparkDatabase
    private lateinit var categoryRepo: CategoryRepository
    private lateinit var tagRepo: TagRepository
    private lateinit var txRepo: TransactionRepository

    private val zone = ZoneId.of("Asia/Shanghai")
    private var nowMillis: Long = Instant.parse("2026-12-22T02:00:00Z").toEpochMilli()
    private val mutableClock = object : Clock() {
        override fun getZone(): ZoneId = zone
        override fun withZone(zone: ZoneId): Clock = this
        override fun instant(): Instant = Instant.ofEpochMilli(nowMillis)
    }

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        database = Room.inMemoryDatabaseBuilder(context, FinSparkDatabase::class.java)
            .addCallback(PrepopulateCallback())
            .allowMainThreadQueries()
            .build()
        categoryRepo = CategoryRepository(database)
        tagRepo = TagRepository(database)
        txRepo = TransactionRepository(database, mutableClock)
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun prepopulate_seedsNineExpenseAndFourIncomeIdempotently() = runTest {
        val expenses = categoryRepo.observeActiveByType(TransactionType.EXPENSE).first()
        val incomes = categoryRepo.observeActiveByType(TransactionType.INCOME).first()
        assertEquals(9, expenses.size)
        assertEquals(4, incomes.size)
        assertEquals("餐饮", expenses.first().name)
        assertEquals("工资", incomes.first().name)

        // Calling seed again is idempotent via INSERT OR IGNORE
        PrepopulateCallback.seedDefaultCategories(database.openHelper.writableDatabase)
        assertEquals(9, categoryRepo.observeActiveByType(TransactionType.EXPENSE).first().size)
        assertEquals(4, categoryRepo.observeActiveByType(TransactionType.INCOME).first().size)
    }

    @Test
    fun categoryLifecycle_handlesCreateDuplicateArchiveConflictRestoreAndLastActiveGuard() = runTest {
        assertEquals(
            CreateCategoryResult.BlankName,
            categoryRepo.createCategory(TransactionType.EXPENSE, "   ", "food"),
        )

        val created = categoryRepo.createCategory(TransactionType.EXPENSE, "宠物", "pets")
        assertTrue(created is CreateCategoryResult.Success)
        val pet = (created as CreateCategoryResult.Success).category
        assertEquals(10, pet.sortOrder)

        // Active duplicate rejected
        assertTrue(
            categoryRepo.createCategory(TransactionType.EXPENSE, " 宠物 ", "pets") is CreateCategoryResult.AlreadyExists,
        )
        // Same name allowed in INCOME
        assertTrue(
            categoryRepo.createCategory(TransactionType.INCOME, "宠物", "pets") is CreateCategoryResult.Success,
        )

        // Archive then create/rename same name returns ArchivedConflict
        assertEquals(ArchiveCategoryResult.Success, categoryRepo.archiveCategory(pet.id))
        val archivedConflict = categoryRepo.createCategory(TransactionType.EXPENSE, "宠物", "pets")
        assertTrue(archivedConflict is CreateCategoryResult.ArchivedConflict)
        assertEquals(pet.id, (archivedConflict as CreateCategoryResult.ArchivedConflict).existing.id)

        val food = categoryRepo.observeActiveByType(TransactionType.EXPENSE).first().first()
        val renameConflict = categoryRepo.renameCategory(food.id, "宠物")
        assertTrue(renameConflict is RenameCategoryResult.ArchivedConflict)

        // Restore unarchives cleanly
        assertEquals(RestoreCategoryResult.Success, categoryRepo.restoreCategory(pet.id))
        assertTrue(categoryRepo.observeActiveByType(TransactionType.EXPENSE).first().any { it.id == pet.id })

        // Guard against archiving last active income category
        val incomes = categoryRepo.observeActiveByType(TransactionType.INCOME).first()
        for (cat in incomes.dropLast(1)) {
            assertEquals(ArchiveCategoryResult.Success, categoryRepo.archiveCategory(cat.id))
        }
        assertEquals(
            ArchiveCategoryResult.LastActiveCategory,
            categoryRepo.archiveCategory(incomes.last().id),
        )
    }

    @Test
    fun categoryDelete_blocksInUseAndEnforcesRestrictForeignKey() = runTest {
        val food = categoryRepo.observeActiveByType(TransactionType.EXPENSE).first().first()
        val unused = (categoryRepo.createCategory(TransactionType.EXPENSE, "临时", "other_expense") as CreateCategoryResult.Success).category

        val txResult = txRepo.createTransaction(
            amountCents = 2850L,
            type = TransactionType.EXPENSE,
            categoryId = food.id,
            note = "牛肉面",
            occurredAt = nowMillis,
        )
        assertTrue(txResult is SaveTransactionResult.Success)

        // Repository blocks deleting used category
        assertEquals(DeleteCategoryResult.InUseByTransactions, categoryRepo.deleteCategory(food.id))

        // Underlying SQLite FK RESTRICT also rejects raw DAO delete
        var fkFailed = false
        try {
            database.categoryDao().deleteById(food.id)
        } catch (_: SQLiteConstraintException) {
            fkFailed = true
        }
        assertTrue(fkFailed)

        // Unused category can be deleted cleanly
        assertEquals(DeleteCategoryResult.Success, categoryRepo.deleteCategory(unused.id))
    }

    @Test
    fun tags_enforceUniquenessAndCascadeDeleteWithoutDeletingTransactions() = runTest {
        assertEquals(TagMutationResult.BlankName, tagRepo.createTag("  "))
        val lunch = (tagRepo.createTag("午餐") as TagMutationResult.Success).tag
        assertTrue(tagRepo.createTag(" 午餐 ") is TagMutationResult.AlreadyExists)

        val food = categoryRepo.observeActiveByType(TransactionType.EXPENSE).first().first()
        val txId = (
            txRepo.createTransaction(
                amountCents = 2000L,
                type = TransactionType.EXPENSE,
                categoryId = food.id,
                note = "午饭",
                occurredAt = nowMillis,
                tagIds = setOf(lunch.id),
            ) as SaveTransactionResult.Success
            ).transactionId

        assertEquals(listOf("午餐"), txRepo.getById(txId)?.tags?.map { it.name })

        // Deleting tag removes association only, preserving transaction
        assertTrue(tagRepo.deleteTag(lunch.id))
        val afterDelete = txRepo.getById(txId)
        assertNotNull(afterDelete)
        assertTrue(afterDelete!!.tags.isEmpty())
    }

    @Test
    fun transactionRepository_enforcesInvariantsRangeAndMetadataPreservation() = runTest {
        val expenseCats = categoryRepo.observeActiveByType(TransactionType.EXPENSE).first()
        val food = expenseCats[0]
        val transport = expenseCats[1]
        val salary = categoryRepo.observeActiveByType(TransactionType.INCOME).first().first()

        // Invalid amount & type mismatch
        assertEquals(
            SaveTransactionResult.InvalidAmount,
            txRepo.createTransaction(0L, TransactionType.EXPENSE, food.id, "", nowMillis),
        )
        assertEquals(
            SaveTransactionResult.InvalidAmount,
            txRepo.createTransaction(AmountExpressionEvaluator.MAX_AMOUNT_CENTS + 1L, TransactionType.EXPENSE, food.id, "", nowMillis),
        )
        assertEquals(
            SaveTransactionResult.CategoryTypeMismatch,
            txRepo.createTransaction(100L, TransactionType.EXPENSE, salary.id, "", nowMillis),
        )

        // Blank externalId normalizes to null (multiple blank allowed); duplicate non-blank rejected
        val tx1 = (
            txRepo.createTransaction(
                amountCents = 1500L,
                type = TransactionType.EXPENSE,
                categoryId = food.id,
                note = "a",
                occurredAt = nowMillis,
                externalId = "   ",
            ) as SaveTransactionResult.Success
            ).transactionId
        val tx2 = (
            txRepo.createTransaction(
                amountCents = 1600L,
                type = TransactionType.EXPENSE,
                categoryId = food.id,
                note = "b",
                occurredAt = nowMillis,
                source = TransactionSource.AI_IMAGE,
                rawContent = "base64_must_be_stripped",
                externalId = "",
            ) as SaveTransactionResult.Success
            ).transactionId
        assertNull(txRepo.getById(tx1)?.externalId)
        assertNull(txRepo.getById(tx2)?.rawContent)

        val autoTxId = (
            txRepo.createTransaction(
                amountCents = 3200L,
                type = TransactionType.EXPENSE,
                categoryId = food.id,
                note = "微信支付",
                occurredAt = nowMillis,
                source = TransactionSource.AUTO_NOTIFICATION,
                rawContent = "微信支付收款32元",
                externalId = "wx_123",
            ) as SaveTransactionResult.Success
            ).transactionId
        assertEquals(
            SaveTransactionResult.DuplicateExternalId,
            txRepo.createTransaction(
                amountCents = 3200L,
                type = TransactionType.EXPENSE,
                categoryId = food.id,
                note = "重复",
                occurredAt = nowMillis,
                externalId = " wx_123 ",
            ),
        )

        // Archive food and transport; updating autoTx allows keeping its own archived food, forbids switching to archived transport
        assertEquals(ArchiveCategoryResult.Success, categoryRepo.archiveCategory(food.id))
        assertEquals(ArchiveCategoryResult.Success, categoryRepo.archiveCategory(transport.id))

        assertEquals(
            SaveTransactionResult.CategoryArchived,
            txRepo.createTransaction(1000L, TransactionType.EXPENSE, food.id, "", nowMillis),
        )
        assertEquals(
            SaveTransactionResult.CategoryArchived,
            txRepo.updateTransaction(autoTxId, 3500L, TransactionType.EXPENSE, transport.id, "改分类", nowMillis, emptySet()),
        )

        val originalCreatedAt = txRepo.getById(autoTxId)!!.createdAt
        nowMillis += 60_000L
        val updatedResult = txRepo.updateTransaction(
            id = autoTxId,
            amountCents = 3500L,
            type = TransactionType.EXPENSE,
            categoryId = food.id, // keeping own archived category is allowed
            note = "改备注",
            occurredAt = nowMillis,
            tagIds = emptySet(),
        )
        assertTrue(updatedResult is SaveTransactionResult.Success)
        val updated = txRepo.getById(autoTxId)!!
        assertEquals(3500L, updated.amountCents)
        assertEquals("改备注", updated.note)
        assertEquals(originalCreatedAt, updated.createdAt)
        assertEquals(nowMillis, updated.updatedAt)
        assertEquals(TransactionSource.AUTO_NOTIFICATION, updated.source)
        assertEquals("微信支付收款32元", updated.rawContent)
        assertEquals("wx_123", updated.externalId)

        // Half-open month range excludes exact endExclusive timestamp
        val (start, endExclusive) = LedgerDateTimeHelper.monthRangeMillis(YearMonth.of(2026, 12), zone)
        val shopping = categoryRepo.observeActiveByType(TransactionType.EXPENSE).first().first()
        txRepo.createTransaction(999L, TransactionType.EXPENSE, shopping.id, "下月首毫秒", endExclusive)
        val decList = txRepo.observeByRange(start, endExclusive).first()
        assertTrue(decList.none { it.occurredAt == endExclusive })
    }
}
