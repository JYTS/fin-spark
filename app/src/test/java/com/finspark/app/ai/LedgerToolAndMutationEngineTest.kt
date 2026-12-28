package com.finspark.app.ai

import android.app.Application
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.finspark.app.ai.client.AiToolCall
import com.finspark.app.ai.tools.AiMutationEngine
import com.finspark.app.ai.tools.LedgerToolExecutor
import com.finspark.app.ai.tools.MutationExecutionResult
import com.finspark.app.ai.tools.ProposalOperationKind
import com.finspark.app.ai.tools.UndoExecutionResult
import com.finspark.app.data.local.db.FinSparkDatabase
import com.finspark.app.data.local.db.PrepopulateCallback
import com.finspark.app.data.local.prefs.AiChatMemoryConfig
import com.finspark.app.data.local.prefs.EncryptedSettingsStore
import com.finspark.app.data.local.prefs.InMemoryTinkCryptoProvider
import com.finspark.app.data.repository.AiRepository
import com.finspark.app.data.repository.CategoryRepository
import com.finspark.app.data.repository.SaveTransactionResult
import com.finspark.app.data.repository.TagMutationResult
import com.finspark.app.data.repository.TagRepository
import com.finspark.app.data.repository.TransactionRepository
import com.finspark.app.domain.calculator.LedgerDateTimeHelper
import com.finspark.app.domain.calculator.SpendingPatternAnalyzer
import com.finspark.app.domain.model.TransactionType
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class LedgerToolAndMutationEngineTest {

    private val zone = ZoneId.of("Asia/Shanghai")
    private val fixedClock = Clock.fixed(Instant.parse("2026-12-22T06:30:00Z"), zone) // 14:30 CST

    private lateinit var database: FinSparkDatabase
    private lateinit var store: EncryptedSettingsStore
    private lateinit var aiRepo: AiRepository
    private lateinit var categoryRepo: CategoryRepository
    private lateinit var tagRepo: TagRepository
    private lateinit var txRepo: TransactionRepository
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
        store = EncryptedSettingsStore(InMemoryPrefsDataStore(), InMemoryTinkCryptoProvider())
        aiRepo = AiRepository(database, store, fixedClock)
        categoryRepo = CategoryRepository(database)
        tagRepo = TagRepository(database)
        txRepo = TransactionRepository(database, fixedClock)
        toolExecutor = LedgerToolExecutor(database, SpendingPatternAnalyzer(), fixedClock, zone)
        mutationEngine = AiMutationEngine(database, fixedClock)
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun aiRepository_rollsMessagesByConfigurableLimitTrimsImmediatelyAndUpsertsReportsWithStablePk() = runTest {
        assertEquals(AiChatMemoryConfig(20, 10), aiRepo.getChatMemoryConfig())

        // Insert 8 messages under fixed clock (identical createdAt -> id tie-break must hold)
        repeat(8) { idx ->
            aiRepo.appendChatMessage(
                role = if (idx % 2 == 0) AiRepository.ROLE_USER else AiRepository.ROLE_ASSISTANT,
                content = "msg-$idx",
            )
        }
        assertEquals((0..7).map { "msg-$it" }, aiRepo.observeChatMessages().first().map { it.content })

        // Lower maxSavedMessages to 4 -> trims Room immediately and clamps contextWindowMessages <= 4
        val updatedCfg = aiRepo.updateChatMemoryConfig(maxSavedMessages = 4, contextWindowMessages = 10)
        assertEquals(4, updatedCfg.maxSavedMessages)
        assertEquals(4, updatedCfg.contextWindowMessages)
        assertEquals(listOf("msg-4", "msg-5", "msg-6", "msg-7"), aiRepo.observeChatMessages().first().map { it.content })

        // Appending 1 more rolls oldest out cleanly
        aiRepo.appendChatMessage(AiRepository.ROLE_USER, "msg-8")
        assertEquals(listOf("msg-5", "msg-6", "msg-7", "msg-8"), aiRepo.observeChatMessages().first().map { it.content })
        assertEquals(listOf("msg-7", "msg-8"), aiRepo.getRecentChatMessages(2).map { it.content })

        // Report upsert preserves primary key ID when regenerating same period
        val r1 = aiRepo.upsertReport(AiRepository.REPORT_TYPE_MONTH, 1000L, 2000L, "v1", "gpt-5.6-luna")
        val r2 = aiRepo.upsertReport(AiRepository.REPORT_TYPE_MONTH, 1000L, 2000L, "v2", "gemini-3.8-flash")
        assertEquals(r1.id, r2.id)
        assertEquals("v2", aiRepo.getReport(AiRepository.REPORT_TYPE_MONTH, 1000L, 2000L)?.markdownContent)
    }

    @Test
    fun readOnlyTools_convertInclusiveDatesToHalfOpenEnforce366DayCapAndReturnExactYuanStrings() = runTest {
        val food = categoryRepo.observeActiveByType(TransactionType.EXPENSE).first().first { it.name == "餐饮" }
        val coffeeTag = (tagRepo.createTag("咖啡") as TagMutationResult.Success).tag

        val dec10 = LocalDate.of(2026, 12, 10).atTime(LocalTime.of(9, 15)).atZone(zone).toInstant().toEpochMilli()
        val dec22 = LocalDate.of(2026, 12, 22).atTime(LocalTime.of(18, 45)).atZone(zone).toInstant().toEpochMilli()
        txRepo.createTransaction(3_250L, TransactionType.EXPENSE, food.id, "瑞幸拿铁", dec10, setOf(coffeeTag.id))
        txRepo.createTransaction(4_800L, TransactionType.EXPENSE, food.id, "牛肉面", dec22)

        // Inclusive end_date 2026-12-22 MUST include 18:45 on 2026-12-22
        val summaryOut = toolExecutor.executeToolCall(
            AiToolCall("c1", LedgerToolExecutor.TOOL_GET_PERIOD_SUMMARY, """{"start_date":"2026-12-01","end_date":"2026-12-22"}"""),
        )
        val summaryJson = Json.parseToJsonElement(summaryOut.toolResultJson).jsonObject
        assertEquals("80.50", summaryJson["total_expense_yuan"]?.jsonPrimitive?.content)
        assertEquals("2", summaryJson["transaction_count"]?.jsonPrimitive?.content)

        // Search by keyword + tag
        val searchOut = toolExecutor.executeToolCall(
            AiToolCall(
                "c2",
                LedgerToolExecutor.TOOL_SEARCH_TRANSACTIONS,
                """{"start_date":"2026-12-01","end_date":"2026-12-22","tag_name":"咖啡","keyword":"拿铁"}""",
            ),
        )
        val searchJson = Json.parseToJsonElement(searchOut.toolResultJson).jsonObject
        assertEquals("1", searchJson["total_matched"]?.jsonPrimitive?.content)
        assertEquals("32.50", searchJson["transactions"]!!.jsonArray[0].jsonObject["amount_yuan"]!!.jsonPrimitive.content)

        // Trend series WEEK
        val trendOut = toolExecutor.executeToolCall(
            AiToolCall(
                "c3",
                LedgerToolExecutor.TOOL_GET_TREND_SERIES,
                """{"start_date":"2026-12-01","end_date":"2026-12-22","granularity":"WEEK"}""",
            ),
        )
        assertTrue(Json.parseToJsonElement(trendOut.toolResultJson).jsonObject["series"]!!.jsonArray.isNotEmpty())

        // > 366 days rejected cleanly
        val tooLong = toolExecutor.executeToolCall(
            AiToolCall("c4", LedgerToolExecutor.TOOL_GET_SPENDING_PATTERNS, """{"start_date":"2025-01-01","end_date":"2026-12-31"}"""),
        )
        assertTrue(tooLong.toolResultJson.contains("error"))
    }

    @Test
    fun proposalDependenciesExecutionAtomicRollbackAndFullUndoWithConflictGuards() = runTest {
        val expenses = categoryRepo.observeActiveByType(TransactionType.EXPENSE).first()
        val food = expenses.first { it.name == "餐饮" }
        val transit = expenses.first { it.name == "交通" }
        val tagOld = (tagRepo.createTag("旧茶饮") as TagMutationResult.Success).tag
        val tagTarget = (tagRepo.createTag("饮品") as TagMutationResult.Success).tag

        val tx1Time = LocalDate.of(2026, 12, 10).atTime(LocalTime.of(8, 25)).atZone(zone).toInstant().toEpochMilli()
        val tx2Time = LocalDate.of(2026, 12, 11).atTime(LocalTime.of(13, 40)).atZone(zone).toInstant().toEpochMilli()
        val tx3Time = LocalDate.of(2026, 12, 12).atTime(LocalTime.of(20, 10)).atZone(zone).toInstant().toEpochMilli()

        val tx1Id = (txRepo.createTransaction(1_900L, TransactionType.EXPENSE, food.id, "瑞幸", tx1Time, setOf(tagOld.id)) as SaveTransactionResult.Success).transactionId
        val tx2Id = (txRepo.createTransaction(2_200L, TransactionType.EXPENSE, transit.id, "地铁", tx2Time, setOf(tagOld.id, tagTarget.id)) as SaveTransactionResult.Success).transactionId
        val tx3Id = (txRepo.createTransaction(5_500L, TransactionType.EXPENSE, food.id, "重复记账", tx3Time, setOf(tagTarget.id)) as SaveTransactionResult.Success).transactionId

        // Archive transit AFTER tx2 exists so we can verify unchanged archived category updates succeed
        categoryRepo.archiveCategory(transit.id)

        // Proposal combining: CREATE_CATEGORY ("宠物") + CREATE_TAG ("报销") + CREATE_TRANSACTION using both
        // + UPDATE_TRANSACTION (date-only preserving 08:25 local time + adding pending tag)
        // + UPDATE_TRANSACTION on unchanged archived category ("地铁")
        // + DELETE_TRANSACTION (#tx3) + MERGE_TAG (#旧茶饮 -> #饮品)
        // + duplicate target on #tx1 (must be rejected cleanly by validator without breaking valid items)
        val argsJson = """
            {
              "summary": "综合批量整理测试",
              "operations": [
                {"op": "CREATE_CATEGORY", "type": "EXPENSE", "category_name": "宠物"},
                {"op": "CREATE_TAG", "tag_name": "报销"},
                {"op": "CREATE_TRANSACTION", "type": "EXPENSE", "amount": "88.50", "category_name": "宠物", "date": "2026-12-20", "note": "猫粮", "set_tags": ["报销"]},
                {"op": "UPDATE_TRANSACTION", "transaction_id": $tx1Id, "date": "2026-12-15", "add_tags": ["报销"]},
                {"op": "UPDATE_TRANSACTION", "transaction_id": $tx1Id, "note": "重复目标应被拒绝"},
                {"op": "UPDATE_TRANSACTION", "transaction_id": $tx2Id, "note": "地铁通勤"},
                {"op": "DELETE_TRANSACTION", "transaction_id": $tx3Id},
                {"op": "MERGE_TAG", "source_tag_name": "旧茶饮", "target_tag_name": "饮品"}
              ]
            }
        """.trimIndent()

        val toolOut = toolExecutor.executeToolCall(
            AiToolCall("p1", LedgerToolExecutor.TOOL_PROPOSE_LEDGER_CHANGES, argsJson),
        )
        // Tool execution MUST NOT touch DB!
        assertNotNull(txRepo.getById(tx3Id))
        assertNull(categoryRepo.observeActiveByType(TransactionType.EXPENSE).first().firstOrNull { it.name == "宠物" })

        val proposal = toolOut.preparedProposal!!
        assertEquals(7, proposal.items.size) // 1 duplicate rejected, 7 valid
        assertTrue(proposal.requiresSecondaryConfirm(proposal.items.map { it.itemId }.toSet())) // has DELETE_TRANSACTION

        // Dependency coupling check: unchecking CREATE_TAG auto-unchecks CREATE_TRANSACTION & UPDATE_TRANSACTION that depend on it
        val createTagItem = proposal.items.first { it.kind == ProposalOperationKind.CREATE_TAG }
        val allIds = proposal.items.map { it.itemId }.toSet()
        val afterUncheckTag = proposal.toggleSelectionWithDependencies(allIds, createTagItem.itemId)
        assertFalse(createTagItem.itemId in afterUncheckTag)
        assertFalse(proposal.items.first { it.kind == ProposalOperationKind.CREATE_TRANSACTION }.itemId in afterUncheckTag)

        // Execute full batch atomically
        val execRes = mutationEngine.executeProposal(proposal, allIds)
        assertTrue("Expected success but got $execRes", execRes is MutationExecutionResult.Success)
        val success = execRes as MutationExecutionResult.Success
        assertEquals(7, success.appliedCount)

        // Verify post-execution DB state
        assertNull(txRepo.getById(tx3Id)) // deleted
        val updatedTx1 = txRepo.getById(tx1Id)!!
        assertEquals(LocalDate.of(2026, 12, 15), LedgerDateTimeHelper.epochMillisToLocalDate(updatedTx1.occurredAt, zone))
        assertEquals(LocalTime.of(8, 25), Instant.ofEpochMilli(updatedTx1.occurredAt).atZone(zone).toLocalTime())
        assertEquals(setOf("饮品", "报销"), updatedTx1.tags.map { it.name }.toSet()) // merged 旧茶饮 -> 饮品 + added 报销
        val updatedTx2 = txRepo.getById(tx2Id)!!
        assertEquals("地铁通勤", updatedTx2.note) // archived category preserved cleanly!
        assertEquals(setOf("饮品"), updatedTx2.tags.map { it.name }.toSet())
        assertFalse(tagRepo.observeAll().first().any { it.name == "旧茶饮" })

        // Undo entire batch atomically in reverse order -> EXACT original state restored!
        val undoRes = mutationEngine.undoExecution(success.undoSnapshot)
        assertTrue("Expected undo success but got $undoRes", undoRes is UndoExecutionResult.Success)

        val restoredTx1 = txRepo.getById(tx1Id)!!
        assertEquals(tx1Time, restoredTx1.occurredAt)
        assertEquals(setOf("旧茶饮"), restoredTx1.tags.map { it.name }.toSet()) // target tag 饮品 removed from sourceOnly tx1!
        val restoredTx2 = txRepo.getById(tx2Id)!!
        assertEquals("地铁", restoredTx2.note)
        assertEquals(setOf("旧茶饮", "饮品"), restoredTx2.tags.map { it.name }.toSet()) // bothTx2 PRESERVED 饮品 AND restored 旧茶饮!
        val restoredTx3 = txRepo.getById(tx3Id)!!
        assertEquals(5_500L, restoredTx3.amountCents)
        assertEquals(setOf("饮品"), restoredTx3.tags.map { it.name }.toSet())
        assertNull(categoryRepo.observeActiveByType(TransactionType.EXPENSE).first().firstOrNull { it.name == "宠物" })
        assertFalse(tagRepo.observeAll().first().any { it.name == "报销" })
    }

    @Test
    fun mutationEngine_detectsTagCascadeConflictAndManualReuseBeforeUndo() = runTest {
        val food = categoryRepo.observeActiveByType(TransactionType.EXPENSE).first().first { it.name == "餐饮" }
        val tagA = (tagRepo.createTag("临时标签") as TagMutationResult.Success).tag
        val ts = fixedClock.millis()
        val txId = (txRepo.createTransaction(3_000L, TransactionType.EXPENSE, food.id, "午饭", ts, setOf(tagA.id)) as SaveTransactionResult.Success).transactionId

        // Prepare update proposal while tx has tagA
        val prop = toolExecutor.executeToolCall(
            AiToolCall(
                "p2",
                LedgerToolExecutor.TOOL_PROPOSE_LEDGER_CHANGES,
                """{"summary":"改备注","operations":[{"op":"UPDATE_TRANSACTION","transaction_id":$txId,"note":"新午饭"}]}""",
            ),
        ).preparedProposal!!

        // Before user approves, user deletes tagA in Settings -> ON DELETE CASCADE removes tag link WITHOUT changing transactions.updatedAt!
        tagRepo.deleteTag(tagA.id)

        // Engine MUST detect tagIds mismatch and roll back cleanly
        val conflictRes = mutationEngine.executeProposal(prop, prop.items.map { it.itemId }.toSet())
        assertTrue(conflictRes is MutationExecutionResult.Failure)
        assertEquals("午饭", txRepo.getById(txId)!!.note)

        // Create a tag via proposal, then manually attach it to a tx -> Undo MUST refuse to cascade-delete it
        val createTagProp = toolExecutor.executeToolCall(
            AiToolCall(
                "p3",
                LedgerToolExecutor.TOOL_PROPOSE_LEDGER_CHANGES,
                """{"summary":"建标签","operations":[{"op":"CREATE_TAG","tag_name":"旅行"}]}""",
            ),
        ).preparedProposal!!
        val createdRes = mutationEngine.executeProposal(createTagProp, createTagProp.items.map { it.itemId }.toSet()) as MutationExecutionResult.Success
        val createdTag = tagRepo.observeAll().first().first { it.name == "旅行" }
        txRepo.updateTransaction(txId, 3_000L, TransactionType.EXPENSE, food.id, "午饭", ts, setOf(createdTag.id))

        val undoBlocked = mutationEngine.undoExecution(createdRes.undoSnapshot)
        assertTrue(undoBlocked is UndoExecutionResult.Conflict)
        assertTrue(tagRepo.observeAll().first().any { it.name == "旅行" })
    }

    @Test
    fun mutationEngine_handlesNullOptionalJsonInvalidCreateFieldsMidBatchRollbackAndRestoreRenameDeleteTagUndo() = runTest {
        val food = categoryRepo.observeActiveByType(TransactionType.EXPENSE).first().first { it.name == "餐饮" }
        val transit = categoryRepo.observeActiveByType(TransactionType.EXPENSE).first().first { it.name == "交通" }
        val tagA = (tagRepo.createTag("旧标A") as TagMutationResult.Success).tag
        val tagB = (tagRepo.createTag("旧标B") as TagMutationResult.Success).tag
        val tagKeep = (tagRepo.createTag("常驻") as TagMutationResult.Success).tag
        val ts = fixedClock.millis()
        val txId = (txRepo.createTransaction(3_500L, TransactionType.EXPENSE, food.id, "保留备注", ts, setOf(tagA.id, tagKeep.id)) as SaveTransactionResult.Success).transactionId

        // 1. UPDATE_TRANSACTION with `"note": null` and `"set_tags": null` MUST preserve note & existing tags while applying add_tags
        val nullFieldsOut = toolExecutor.executeToolCall(
            AiToolCall(
                "n1",
                LedgerToolExecutor.TOOL_PROPOSE_LEDGER_CHANGES,
                """{"summary":"空字段保底","operations":[{"op":"UPDATE_TRANSACTION","transaction_id":$txId,"note":null,"set_tags":null,"add_tags":["旧标B"]}]}""",
            ),
        )
        val nullProp = nullFieldsOut.preparedProposal!!
        val nullExec = mutationEngine.executeProposal(nullProp, nullProp.items.map { it.itemId }.toSet()) as MutationExecutionResult.Success
        val updated = txRepo.getById(txId)!!
        assertEquals("保留备注", updated.note)
        assertEquals(setOf("旧标A", "旧标B", "常驻"), updated.tags.map { it.name }.toSet())
        assertTrue(mutationEngine.undoExecution(nullExec.undoSnapshot) is UndoExecutionResult.Success)
        assertEquals(setOf("旧标A", "常驻"), txRepo.getById(txId)!!.tags.map { it.name }.toSet())

        // 2. CREATE_TRANSACTION rejects invalid date & invalid type (does NOT silently default)
        val badCreate = toolExecutor.executeToolCall(
            AiToolCall(
                "n2",
                LedgerToolExecutor.TOOL_PROPOSE_LEDGER_CHANGES,
                """{"summary":"非法参数","operations":[
                    {"op":"CREATE_TRANSACTION","type":"EXPENSE","amount":"10","category_name":"餐饮","date":"2026-02-30"},
                    {"op":"CREATE_TRANSACTION","type":"TRANSFER","amount":"10","category_name":"餐饮","date":"2026-12-22"}
                ]}""",
            ),
        )
        assertNull(badCreate.preparedProposal)

        // 3. RESTORE_CATEGORY + RENAME_TAG + DELETE_TAG + duplicate rename target rejection + full Undo & conflict checks
        categoryRepo.archiveCategory(transit.id)
        val multiOp = toolExecutor.executeToolCall(
            AiToolCall(
                "n3",
                LedgerToolExecutor.TOOL_PROPOSE_LEDGER_CHANGES,
                """{"summary":"恢复与标签整理","operations":[
                    {"op":"CREATE_CATEGORY","type":"EXPENSE","category_name":"交通"},
                    {"op":"RENAME_TAG","tag_name":"旧标A","new_tag_name":"统一名"},
                    {"op":"RENAME_TAG","tag_name":"旧标B","new_tag_name":"统一名"},
                    {"op":"DELETE_TAG","tag_name":"常驻"}
                ]}""",
            ),
        )
        val multiProp = multiOp.preparedProposal!!
        // Duplicate rename target "统一名" rejected during preparation -> 3 valid items (RESTORE_CATEGORY + RENAME_TAG + DELETE_TAG)
        assertEquals(3, multiProp.items.size)
        assertTrue(multiProp.items.any { it.kind == ProposalOperationKind.RESTORE_CATEGORY })
        val multiExec = mutationEngine.executeProposal(multiProp, multiProp.items.map { it.itemId }.toSet()) as MutationExecutionResult.Success
        assertFalse(categoryRepo.getById(transit.id)!!.isArchived)
        assertEquals("统一名", tagRepo.observeAll().first().first { it.id == tagA.id }.name)
        assertFalse(tagRepo.observeAll().first().any { it.id == tagKeep.id })

        // Undo restores archived category, reverts tag name, and restores deleted tag + tx link
        assertTrue(mutationEngine.undoExecution(multiExec.undoSnapshot) is UndoExecutionResult.Success)
        assertTrue(categoryRepo.getById(transit.id)!!.isArchived)
        assertEquals("旧标A", tagRepo.observeAll().first().first { it.id == tagA.id }.name)
        assertEquals(setOf("旧标A", "常驻"), txRepo.getById(txId)!!.tags.map { it.name }.toSet())

        // 4. Mid-batch rollback: item 1 (CREATE_CATEGORY) rolls back completely when item 2 (UPDATE_TRANSACTION) hits stale snapshot
        val rollbackProp = toolExecutor.executeToolCall(
            AiToolCall(
                "n4",
                LedgerToolExecutor.TOOL_PROPOSE_LEDGER_CHANGES,
                """{"summary":"中段失败回滚","operations":[
                    {"op":"CREATE_CATEGORY","type":"EXPENSE","category_name":"应回滚分类"},
                    {"op":"UPDATE_TRANSACTION","transaction_id":$txId,"note":"更新备注"}
                ]}""",
            ),
        ).preparedProposal!!
        // Tamper with txId before Approve -> item 1 succeeds first, item 2 throws MutationRollbackException -> Room rolls back item 1!
        txRepo.updateTransaction(txId, 3_500L, TransactionType.EXPENSE, food.id, "手动改过了", ts, setOf(tagA.id, tagKeep.id))
        val rolledBack = mutationEngine.executeProposal(rollbackProp, rollbackProp.items.map { it.itemId }.toSet())
        assertTrue(rolledBack is MutationExecutionResult.Failure)
        assertNull(categoryRepo.observeActiveByType(TransactionType.EXPENSE).first().firstOrNull { it.name == "应回滚分类" })
    }

    @Test
    fun proposalBuilder_acceptsAliasesAutoSynthesizesMissingTagsBuildsMetadataAndRejectsInvalidOps() = runTest {
        val food = categoryRepo.observeActiveByType(TransactionType.EXPENSE).first().first { it.name == "餐饮" }
        val transit = categoryRepo.observeActiveByType(TransactionType.EXPENSE).first().first { it.name == "交通" }
        categoryRepo.archiveCategory(transit.id)
        tagRepo.createTag("已有")
        val ts = fixedClock.millis()
        val txId = (txRepo.createTransaction(2_000L, TransactionType.EXPENSE, food.id, "瑞幸", ts) as SaveTransactionResult.Success).transactionId

        // Metadata prompt block lists active, archived, and existing tags
        val metadata = toolExecutor.buildLedgerMetadataPromptBlock()
        assertTrue(metadata.contains("餐饮"))
        assertTrue(metadata.contains("交通(支出)"))
        assertTrue(metadata.contains("#已有"))

        // Double-encoded operations string + aliases: id, "#txId", amount_yuan with "元", category, tags (auto-synthesizing #新咖啡)
        val innerOps = """[
            {"op":"UPDATE_TRANSACTION","id":"#$txId","amount_yuan":"32.50元","category":"餐饮","tags":["已有","新咖啡"]},
            {"op":"CREATE_TRANSACTION","type":"EXPENSE","amount":"15元","category":"餐饮","date":"2026-12-22","note":"豆浆","tags":"早餐"}
        ]""".replace("\"", "\\\"").replace("\n", "")
        val aliasOut = toolExecutor.executeToolCall(
            AiToolCall(
                "alias1",
                LedgerToolExecutor.TOOL_PROPOSE_LEDGER_CHANGES,
                """{"summary":"别名与自动建标签测试","operations":"$innerOps"}""",
            ),
        )
        val proposal = aliasOut.preparedProposal
        assertNotNull("Expected proposal but got ${aliasOut.toolResultJson}", proposal)
        // 2 transaction ops + 2 auto-synthesized CREATE_TAG items (#新咖啡, #早餐)
        assertEquals(4, proposal!!.items.size)
        val autoTagCoffee = proposal.items.first { it.kind == ProposalOperationKind.CREATE_TAG && it.title.contains("新咖啡") }
        val updateTxItem = proposal.items.first { it.kind == ProposalOperationKind.UPDATE_TRANSACTION }
        assertTrue(autoTagCoffee.itemId in updateTxItem.dependsOnItemIds)

        // Execute and undo end-to-end
        val allIds = proposal.items.map { it.itemId }.toSet()
        val exec = mutationEngine.executeProposal(proposal, allIds) as MutationExecutionResult.Success
        val updated = txRepo.getById(txId)!!
        assertEquals(3_250L, updated.amountCents)
        assertEquals(setOf("已有", "新咖啡"), updated.tags.map { it.name }.toSet())

        val undo = mutationEngine.undoExecution(exec.undoSnapshot)
        assertTrue(undo is UndoExecutionResult.Success)
        assertEquals(2_000L, txRepo.getById(txId)!!.amountCents)
        assertTrue(txRepo.getById(txId)!!.tags.isEmpty())
        assertFalse(tagRepo.observeAll().first().any { it.name == "新咖啡" })

        // Negative cases: missing txId / invalid category / invalid type / invalid date still strictly rejected with rejectionErrors
        val rejectedOut = toolExecutor.executeToolCall(
            AiToolCall(
                "rej1",
                LedgerToolExecutor.TOOL_PROPOSE_LEDGER_CHANGES,
                """{"summary":"非法集合","operations":[
                    {"op":"UPDATE_TRANSACTION","transaction_id":99999,"note":"不存在"},
                    {"op":"CREATE_TRANSACTION","type":"EXPENSE","amount":"10","category_name":"火星分类"}
                ]}""",
            ),
        )
        assertNull(rejectedOut.preparedProposal)
        assertEquals(2, rejectedOut.rejectionErrors.size)
        assertTrue(rejectedOut.toolResultJson.contains("REJECTED"))
    }

    @Test
    fun proposeLedgerChanges_preventsOrphanTagsHandlesRenameReuseAndRejectsInvalidUpdateType() = runTest {
        val food = categoryRepo.observeActiveByType(TransactionType.EXPENSE).first().first()
        val oldTag = (tagRepo.createTag("咖啡饮品") as TagMutationResult.Success).tag
        val txId = (txRepo.createTransaction(2_000L, TransactionType.EXPENSE, food.id, "拿铁", fixedClock.millis()) as SaveTransactionResult.Success).transactionId

        // 1. P1-5: Invalid second tag must NOT leave orphan CREATE_TAG #旅行
        val orphanRejected = toolExecutor.executeToolCall(
            AiToolCall(
                "orphan1",
                LedgerToolExecutor.TOOL_PROPOSE_LEDGER_CHANGES,
                """{"summary":"混合非法标签","operations":[
                    {"op":"CREATE_TRANSACTION","type":"EXPENSE","amount":"15","category_name":"${food.name}","tags":["旅行","超长标签名超过十六个字符的测试内容"]}
                ]}""",
            ),
        )
        assertNull(orphanRejected.preparedProposal)
        assertTrue(orphanRejected.toolResultJson.contains("REJECTED"))

        // 2. P3-3: Invalid non-blank type in UPDATE_TRANSACTION must be rejected instead of falling back
        val badTypeRejected = toolExecutor.executeToolCall(
            AiToolCall(
                "badtype1",
                LedgerToolExecutor.TOOL_PROPOSE_LEDGER_CHANGES,
                """{"summary":"非法类型","operations":[
                    {"op":"UPDATE_TRANSACTION","transaction_id":$txId,"type":"TRANSFER","note":"改备注"}
                ]}""",
            ),
        )
        assertNull(badTypeRejected.preparedProposal)
        assertTrue(badTypeRejected.rejectionErrors.any { it.contains("TRANSFER") })

        // 3. P2-7: RENAME_TAG + subsequent CREATE_TRANSACTION referencing new tag name reuses original tag ID
        val renameAndCreate = toolExecutor.executeToolCall(
            AiToolCall(
                "ren1",
                LedgerToolExecutor.TOOL_PROPOSE_LEDGER_CHANGES,
                """{"summary":"重命名并关联","operations":[
                    {"op":"CREATE_TRANSACTION","type":"EXPENSE","amount":"18","category_name":"${food.name}","tags":["咖啡"]},
                    {"op":"RENAME_TAG","tag_name":"咖啡饮品","new_tag_name":"咖啡"}
                ]}""",
            ),
        )
        val proposal = renameAndCreate.preparedProposal!!
        assertEquals(2, proposal.items.size)
        assertFalse(proposal.items.any { it.kind == ProposalOperationKind.CREATE_TAG })
        val createItem = proposal.items.first { it.kind == ProposalOperationKind.CREATE_TRANSACTION }
        val renameItem = proposal.items.first { it.kind == ProposalOperationKind.RENAME_TAG }
        assertTrue(renameItem.itemId in createItem.dependsOnItemIds)

        val exec = mutationEngine.executeProposal(proposal, proposal.items.map { it.itemId }.toSet())
        assertTrue(exec is MutationExecutionResult.Success)
        val allTags = tagRepo.observeAll().first()
        assertEquals(1, allTags.count { it.name == "咖啡" })
        assertEquals(oldTag.id, allTags.first { it.name == "咖啡" }.id)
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
