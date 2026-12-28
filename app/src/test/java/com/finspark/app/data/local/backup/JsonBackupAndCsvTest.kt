package com.finspark.app.data.local.backup

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.finspark.app.data.local.db.FinSparkDatabase
import com.finspark.app.data.local.db.PrepopulateCallback
import com.finspark.app.data.repository.CategoryRepository
import com.finspark.app.data.repository.CreateCategoryResult
import com.finspark.app.data.repository.SaveTransactionResult
import com.finspark.app.data.repository.TagMutationResult
import com.finspark.app.data.repository.TagRepository
import com.finspark.app.data.repository.TransactionRepository
import com.finspark.app.domain.model.TransactionSource
import com.finspark.app.domain.model.TransactionType
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class JsonBackupAndCsvTest {

    private val zone = ZoneId.of("Asia/Shanghai")
    private val fixedInstant = Instant.parse("2026-12-22T04:15:30Z") // 2026-12-22 12:15:30 +08:00
    private val fixedClock = Clock.fixed(fixedInstant, zone)

    private lateinit var database: FinSparkDatabase
    private lateinit var categoryRepo: CategoryRepository
    private lateinit var tagRepo: TagRepository
    private lateinit var txRepo: TransactionRepository
    private lateinit var backupManager: JsonBackupManager
    private lateinit var csvExporter: CsvExporter

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        database = Room.inMemoryDatabaseBuilder(context, FinSparkDatabase::class.java)
            .addCallback(PrepopulateCallback())
            .allowMainThreadQueries()
            .build()
        categoryRepo = CategoryRepository(database)
        tagRepo = TagRepository(database)
        txRepo = TransactionRepository(database, fixedClock)
        backupManager = JsonBackupManager(database, fixedClock, zone)
        csvExporter = CsvExporter(database, fixedClock, zone)
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun jsonBackup_roundTripsPreservingIdsTagsAndArchivedCategories() = runTest {
        val customCat = (
            categoryRepo.createCategory(TransactionType.EXPENSE, "宠物", "pets") as CreateCategoryResult.Success
            ).category
        val tag1 = (tagRepo.createTag("猫粮") as TagMutationResult.Success).tag
        val tag2 = (tagRepo.createTag("月度必买") as TagMutationResult.Success).tag

        val txId = (
            txRepo.createTransaction(
                amountCents = 12850L,
                type = TransactionType.EXPENSE,
                categoryId = customCat.id,
                note = "进口猫粮, \"大袋\"",
                occurredAt = fixedInstant.toEpochMilli(),
                tagIds = setOf(tag1.id, tag2.id),
                source = TransactionSource.MANUAL,
                externalId = "ext_001",
            ) as SaveTransactionResult.Success
            ).transactionId

        categoryRepo.archiveCategory(customCat.id)

        val exported = backupManager.exportJson()
        assertEquals("finspark_backup_20261222_121530.json", exported.fileName)
        assertEquals(1, exported.transactionCount)
        assertEquals(14, exported.categoryCount)
        assertEquals(2, exported.tagCount)
        assertFalse(exported.json.contains("password"))

        // Mutate database heavily before restoring
        txRepo.deleteTransaction(txId)
        tagRepo.deleteTag(tag1.id)
        assertEquals(0, backupManager.countTransactions())

        // Restore must bring back exact IDs, tags, externalId, and archived status
        val restored = backupManager.restoreFromJson(exported.json)
        assertTrue(restored is RestoreBackupResult.Success)
        val tx = txRepo.getById(txId)!!
        assertEquals(12850L, tx.amountCents)
        assertEquals(customCat.id, tx.category.id)
        assertTrue(tx.category.isArchived)
        assertEquals("ext_001", tx.externalId)
        assertEquals(listOf("月度必买", "猫粮").sorted(), tx.tags.map { it.name }.sorted())
    }

    @Test
    fun jsonRestore_rejectsInvalidPayloadsAndPreservesExistingData() = runTest {
        val food = categoryRepo.observeActiveByType(TransactionType.EXPENSE).first().first()
        txRepo.createTransaction(2500L, TransactionType.EXPENSE, food.id, "保留数据", fixedInstant.toEpochMilli())

        assertTrue(backupManager.restoreFromJson("not json") is RestoreBackupResult.ValidationFailed)

        val wrongVersion = """{"schemaVersion":99,"currency":"CNY","exportedAt":1,"categories":[],"tags":[],"transactions":[],"transactionTags":[]}"""
        assertTrue(backupManager.restoreFromJson(wrongVersion) is RestoreBackupResult.ValidationFailed)

        val wrongCurrency = """{"schemaVersion":1,"currency":"USD","exportedAt":1,"categories":[{"id":1,"name":"餐饮","type":"EXPENSE","iconKey":"food","colorArgb":1,"sortOrder":1,"isArchived":false},{"id":2,"name":"工资","type":"INCOME","iconKey":"salary","colorArgb":1,"sortOrder":1,"isArchived":false}],"tags":[],"transactions":[],"transactionTags":[]}"""
        assertTrue(backupManager.restoreFromJson(wrongCurrency) is RestoreBackupResult.ValidationFailed)

        val missingCategoryRef = """{"schemaVersion":1,"currency":"CNY","exportedAt":1,"categories":[{"id":1,"name":"餐饮","type":"EXPENSE","iconKey":"food","colorArgb":1,"sortOrder":1,"isArchived":false},{"id":2,"name":"工资","type":"INCOME","iconKey":"salary","colorArgb":1,"sortOrder":1,"isArchived":false}],"tags":[],"transactions":[{"id":1,"amountCents":100,"type":"EXPENSE","categoryId":999,"note":"","occurredAt":1,"createdAt":1,"updatedAt":1,"source":"MANUAL"}],"transactionTags":[]}"""
        assertTrue(backupManager.restoreFromJson(missingCategoryRef) is RestoreBackupResult.ValidationFailed)

        val typeMismatch = """{"schemaVersion":1,"currency":"CNY","exportedAt":1,"categories":[{"id":1,"name":"餐饮","type":"EXPENSE","iconKey":"food","colorArgb":1,"sortOrder":1,"isArchived":false},{"id":2,"name":"工资","type":"INCOME","iconKey":"salary","colorArgb":1,"sortOrder":1,"isArchived":false}],"tags":[],"transactions":[{"id":1,"amountCents":100,"type":"INCOME","categoryId":1,"note":"","occurredAt":1,"createdAt":1,"updatedAt":1,"source":"MANUAL"}],"transactionTags":[]}"""
        assertTrue(backupManager.restoreFromJson(typeMismatch) is RestoreBackupResult.ValidationFailed)

        val allArchivedIncome = """{"schemaVersion":1,"currency":"CNY","exportedAt":1,"categories":[{"id":1,"name":"餐饮","type":"EXPENSE","iconKey":"food","colorArgb":1,"sortOrder":1,"isArchived":false},{"id":2,"name":"工资","type":"INCOME","iconKey":"salary","colorArgb":1,"sortOrder":1,"isArchived":true}],"tags":[],"transactions":[],"transactionTags":[]}"""
        assertTrue(backupManager.restoreFromJson(allArchivedIncome) is RestoreBackupResult.ValidationFailed)

        val duplicateExternalId = """{"schemaVersion":1,"currency":"CNY","exportedAt":1,"categories":[{"id":1,"name":"餐饮","type":"EXPENSE","iconKey":"food","colorArgb":1,"sortOrder":1,"isArchived":false},{"id":2,"name":"工资","type":"INCOME","iconKey":"salary","colorArgb":1,"sortOrder":1,"isArchived":false}],"tags":[],"transactions":[{"id":1,"amountCents":100,"type":"EXPENSE","categoryId":1,"note":"","occurredAt":1,"createdAt":1,"updatedAt":1,"source":"MANUAL","externalId":"dup"},{"id":2,"amountCents":200,"type":"EXPENSE","categoryId":1,"note":"","occurredAt":2,"createdAt":2,"updatedAt":2,"source":"MANUAL","externalId":" dup "}],"transactionTags":[]}"""
        assertTrue(backupManager.restoreFromJson(duplicateExternalId) is RestoreBackupResult.ValidationFailed)

        val zeroAmount = """{"schemaVersion":1,"currency":"CNY","exportedAt":1,"categories":[{"id":1,"name":"餐饮","type":"EXPENSE","iconKey":"food","colorArgb":1,"sortOrder":1,"isArchived":false},{"id":2,"name":"工资","type":"INCOME","iconKey":"salary","colorArgb":1,"sortOrder":1,"isArchived":false}],"tags":[],"transactions":[{"id":1,"amountCents":0,"type":"EXPENSE","categoryId":1,"note":"","occurredAt":1,"createdAt":1,"updatedAt":1,"source":"MANUAL"}],"transactionTags":[]}"""
        assertTrue(backupManager.restoreFromJson(zeroAmount) is RestoreBackupResult.ValidationFailed)

        val badTagRef = """{"schemaVersion":1,"currency":"CNY","exportedAt":1,"categories":[{"id":1,"name":"餐饮","type":"EXPENSE","iconKey":"food","colorArgb":1,"sortOrder":1,"isArchived":false},{"id":2,"name":"工资","type":"INCOME","iconKey":"salary","colorArgb":1,"sortOrder":1,"isArchived":false}],"tags":[{"id":1,"name":"午餐"}],"transactions":[{"id":1,"amountCents":100,"type":"EXPENSE","categoryId":1,"note":"","occurredAt":1,"createdAt":1,"updatedAt":1,"source":"MANUAL"}],"transactionTags":[{"transactionId":1,"tagId":999}]}"""
        assertTrue(backupManager.restoreFromJson(badTagRef) is RestoreBackupResult.ValidationFailed)

        // Original DB data must remain intact after all rejected restores
        assertEquals(1, backupManager.countTransactions())
    }

    @Test
    fun csvExporter_writesUtf8BomAndEscapesCommasQuotesAndNewlines() = runTest {
        val food = categoryRepo.observeActiveByType(TransactionType.EXPENSE).first().first()
        val tagA = (tagRepo.createTag("午餐") as TagMutationResult.Success).tag
        val tagB = (tagRepo.createTag("咖啡") as TagMutationResult.Success).tag

        txRepo.createTransaction(
            amountCents = 2850L,
            type = TransactionType.EXPENSE,
            categoryId = food.id,
            note = "牛肉面, \"加蛋\"\n打包",
            occurredAt = fixedInstant.toEpochMilli(),
            tagIds = setOf(tagA.id, tagB.id),
        )

        val csv = csvExporter.exportCsv()
        assertEquals("finspark_ledger_20261222_121530.csv", csv.fileName)
        assertEquals(1, csv.rowCount)
        assertEquals(CsvExporter.UTF8_BOM, csv.contentWithBom.first())
        assertTrue(csv.contentWithBom.contains("日期,时间,类型,分类,金额(元),币种,标签,备注,来源"))
        assertTrue(csv.contentWithBom.contains("2026-12-22,12:15:30,支出,餐饮,28.50,CNY,"))
        assertTrue(csv.contentWithBom.contains("\"牛肉面, \"\"加蛋\"\"\n打包\""))

        // Also ensure AI_IMAGE rawContent is stripped on restore
        val aiPayload = """{"schemaVersion":1,"currency":"CNY","exportedAt":1,"categories":[{"id":1,"name":"餐饮","type":"EXPENSE","iconKey":"food","colorArgb":1,"sortOrder":1,"isArchived":false},{"id":2,"name":"工资","type":"INCOME","iconKey":"salary","colorArgb":1,"sortOrder":1,"isArchived":false}],"tags":[],"transactions":[{"id":10,"amountCents":500,"type":"EXPENSE","categoryId":1,"note":"截图","occurredAt":1000,"createdAt":1000,"updatedAt":1000,"source":"AI_IMAGE","rawContent":"base64_leak"}],"transactionTags":[]}"""
        assertTrue(backupManager.restoreFromJson(aiPayload) is RestoreBackupResult.Success)
        assertNull(txRepo.getById(10L)?.rawContent)
    }

    @Test
    fun csvExporter_neutralizesFormulaInjectionWhileKeepingNumbersPlain() {
        assertEquals("'=SUM(A1:A2)", CsvExporter.escapeCsvField("=SUM(A1:A2)"))
        assertEquals("'+cmd|' /C calc'!A0", CsvExporter.escapeCsvField("+cmd|' /C calc'!A0"))
        assertEquals("\"'@HYPERLINK(\"\"https://evil.example\"\")\"", CsvExporter.escapeCsvField("@HYPERLINK(\"https://evil.example\")"))
        assertEquals("'-cmd", CsvExporter.escapeCsvField("-cmd"))
        assertEquals("'=1+1", CsvExporter.escapeCsvField("=1+1"))
        assertEquals("' =1+1", CsvExporter.escapeCsvField(" =1+1"))
        assertEquals("' -cmd", CsvExporter.escapeCsvField(" -cmd"))
        assertEquals(" -28.50", CsvExporter.escapeCsvField(" -28.50"))
        assertEquals("'\t=1+1", CsvExporter.escapeCsvField("\t=1+1"))
        assertEquals("\"'\r=1+1\"", CsvExporter.escapeCsvField("\r=1+1"))
        assertEquals("\"'=HYPERLINK(\"\"https://evil.example\"\",\"\"x\"\")\"", CsvExporter.escapeCsvField("=HYPERLINK(\"https://evil.example\",\"x\")"))
        assertEquals("28.50", CsvExporter.escapeCsvField("28.50"))
        assertEquals("-28.50", CsvExporter.escapeCsvField("-28.50"))
        assertEquals("牛肉面", CsvExporter.escapeCsvField("牛肉面"))
    }
}
