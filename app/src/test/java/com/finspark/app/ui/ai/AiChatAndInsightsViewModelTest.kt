package com.finspark.app.ui.ai

import android.app.Application
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.finspark.app.ai.client.OpenAiCompatibleClient
import com.finspark.app.ai.report.AiInsightsPeriod
import com.finspark.app.ai.report.AiReportPromptBuilder
import com.finspark.app.ai.tools.AiMutationEngine
import com.finspark.app.ai.tools.LedgerToolExecutor
import com.finspark.app.data.local.db.FinSparkDatabase
import com.finspark.app.data.local.db.PrepopulateCallback
import com.finspark.app.data.local.prefs.AiModelProfile
import com.finspark.app.data.local.prefs.EncryptedSettingsStore
import com.finspark.app.data.local.prefs.InMemoryTinkCryptoProvider
import com.finspark.app.data.repository.AiRepository
import com.finspark.app.data.repository.CategoryRepository
import com.finspark.app.data.repository.SaveTransactionResult
import com.finspark.app.data.repository.TagRepository
import com.finspark.app.data.repository.TransactionRepository
import com.finspark.app.domain.calculator.SpendingPatternAnalyzer
import com.finspark.app.domain.model.TransactionType
import com.finspark.app.ui.settings.AiModelSettingsViewModel
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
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
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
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

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class AiChatAndInsightsViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private val zone = ZoneId.of("Asia/Shanghai")
    private val fixedClock = Clock.fixed(Instant.parse("2026-12-22T06:00:00Z"), zone)

    private lateinit var server: MockWebServer
    private lateinit var database: FinSparkDatabase
    private lateinit var store: EncryptedSettingsStore
    private lateinit var aiRepo: AiRepository
    private lateinit var categoryRepo: CategoryRepository
    private lateinit var tagRepo: TagRepository
    private lateinit var txRepo: TransactionRepository
    private lateinit var client: OpenAiCompatibleClient
    private lateinit var analyzer: SpendingPatternAnalyzer
    private lateinit var toolExecutor: LedgerToolExecutor
    private lateinit var mutationEngine: AiMutationEngine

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
        aiRepo = AiRepository(database, store, fixedClock)
        categoryRepo = CategoryRepository(database)
        tagRepo = TagRepository(database)
        txRepo = TransactionRepository(database, fixedClock)
        val okHttp = OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .followRedirects(false)
            .build()
        client = OpenAiCompatibleClient(okHttp, allowInsecureHttpForTesting = true)
        analyzer = SpendingPatternAnalyzer()
        toolExecutor = LedgerToolExecutor(database, analyzer, fixedClock, zone)
        mutationEngine = AiMutationEngine(database, fixedClock)
    }

    @After
    fun tearDown() {
        database.close()
        server.shutdown()
        Dispatchers.resetMain()
    }

    private suspend fun seedDefaultProfile() {
        store.upsertAiProfile(
            AiModelProfile(
                id = "p1",
                name = "DeepSeek",
                baseUrl = server.url("/v1").toString(),
                apiKey = "sk-test-m4-key",
                modelName = "deepseek-flash",
                supportsVision = true,
            ),
        )
    }

    private fun newChatVm() = AiChatViewModel(
        aiRepository = aiRepo,
        encryptedSettingsStore = store,
        openAiCompatibleClient = client,
        ledgerToolExecutor = toolExecutor,
        aiMutationEngine = mutationEngine,
        clock = fixedClock,
        zoneId = zone,
    )

    @Test
    fun chatVm_runsMultiRoundToolsPreservesReasoningApprovesAndUndoesInStrictLifo() = runTest(testDispatcher) {
        seedDefaultProfile()
        val food = categoryRepo.observeActiveByType(TransactionType.EXPENSE).first().first { it.name == "餐饮" }
        val dec10 = LocalDate.of(2026, 12, 10).atTime(LocalTime.of(10, 0)).atZone(zone).toInstant().toEpochMilli()
        val txId = (txRepo.createTransaction(2_500L, TransactionType.EXPENSE, food.id, "瑞幸咖啡", dec10) as SaveTransactionResult.Success).transactionId

        val vm = newChatVm()
        advanceUntilIdle()

        // Round 1: search_transactions with reasoning_content
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """
                {
                  "choices": [{
                    "finish_reason": "tool_calls",
                    "message": {
                      "role": "assistant",
                      "content": null,
                      "reasoning_content": "Step 1: search coffee transactions first.",
                      "tool_calls": [{
                        "id": "call_search_1",
                        "type": "function",
                        "function": {
                          "name": "search_transactions",
                          "arguments": "{\"start_date\":\"2026-12-01\",\"end_date\":\"2026-12-22\",\"keyword\":\"咖啡\"}"
                        }
                      }]
                    }
                  }]
                }
                """.trimIndent(),
            ),
        )
        // Round 2: propose_ledger_changes (CREATE_TAG + UPDATE_TRANSACTION)
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """
                {
                  "choices": [{
                    "finish_reason": "tool_calls",
                    "message": {
                      "role": "assistant",
                      "content": null,
                      "reasoning_content": "Step 2: propose tag creation and tagging.",
                      "tool_calls": [{
                        "id": "call_propose_2",
                        "type": "function",
                        "function": {
                          "name": "propose_ledger_changes",
                          "arguments": "{\"summary\":\"为咖啡流水打上 #咖啡 标签\",\"operations\":[{\"op\":\"CREATE_TAG\",\"tag_name\":\"咖啡\"},{\"op\":\"UPDATE_TRANSACTION\",\"transaction_id\":$txId,\"add_tags\":[\"咖啡\"]}]}"
                        }
                      }]
                    }
                  }]
                }
                """.trimIndent(),
            ),
        )
        // Round 3: blank final content -> ViewModel synthesizes fallback text from proposal summary
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """
                {
                  "choices": [{
                    "finish_reason": "stop",
                    "message": {
                      "role": "assistant",
                      "content": ""
                    }
                  }]
                }
                """.trimIndent(),
            ),
        )

        vm.sendQuickPrompt("把本月咖啡流水打上 #咖啡 标签")
        advanceUntilIdle()
        var waited = 0
        while (vm.uiState.value.isSending && waited < 80) {
            Thread.sleep(20)
            advanceUntilIdle()
            waited++
        }

        // Verify round 2 request forwarded reasoning_content from round 1!
        server.takeRequest() // req 1
        val req2Body = Json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject
        val req2Msgs = req2Body["messages"]!!.jsonArray
        val assistantMsgRound1 = req2Msgs.first { it.jsonObject["role"]!!.jsonPrimitive.content == "assistant" }.jsonObject
        assertEquals("Step 1: search coffee transactions first.", assistantMsgRound1["reasoning_content"]?.jsonPrimitive?.content)
        server.takeRequest() // req 3

        // DB is STILL untouched before user taps Approve!
        assertTrue(tagRepo.observeAll().first().isEmpty())

        val assistantMsg = vm.uiState.value.messages.last()
        assertNotNull(assistantMsg.reasoningContent)
        assertTrue(assistantMsg.content.contains("为咖啡流水打上 #咖啡 标签"))
        val card = assistantMsg.proposalCard!!
        assertEquals(ProposalCardStatus.PENDING, card.status)
        assertEquals(2, card.selectedItemIds.size)

        // Approve proposal -> atomic DB commit + undo snapshot pushed + summary persisted
        vm.requestApproveProposal(card.proposal.proposalId)
        advanceUntilIdle()
        assertEquals(listOf("咖啡"), txRepo.getById(txId)!!.tags.map { it.name })
        assertEquals(card.proposal.proposalId, vm.uiState.value.undoableProposalId)
        assertEquals(ProposalCardStatus.EXECUTED, vm.uiState.value.messages.first { it.proposalCard != null }.proposalCard!!.status)

        // Undo top-of-stack execution -> exact revert + summary synced
        vm.undoLatestExecution(card.proposal.proposalId)
        advanceUntilIdle()
        assertTrue(txRepo.getById(txId)!!.tags.isEmpty())
        assertTrue(tagRepo.observeAll().first().isEmpty())
        assertNull(vm.uiState.value.undoableProposalId)
        assertEquals(ProposalCardStatus.UNDONE, vm.uiState.value.messages.first { it.proposalCard != null }.proposalCard!!.status)
    }

    @Test
    fun chatVm_round4AppendsToolResultsBeforeWrapUpAndRound1BadRequestFallsBack() = runTest(testDispatcher) {
        seedDefaultProfile()
        val vm = newChatVm()
        advanceUntilIdle()

        // 4 consecutive tool_calls rounds -> round 4 MUST append tool result before 5th wrap-up with tools=null
        repeat(4) { i ->
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """
                    {
                      "choices": [{
                        "finish_reason": "tool_calls",
                        "message": {
                          "role": "assistant",
                          "content": null,
                          "tool_calls": [{
                            "id": "call_r$i",
                            "type": "function",
                            "function": {
                              "name": "get_period_summary",
                              "arguments": "{\"start_date\":\"2026-12-01\",\"end_date\":\"2026-12-22\"}"
                            }
                          }]
                        }
                      }]
                    }
                    """.trimIndent(),
                ),
            )
        }
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"choices":[{"message":{"role":"assistant","content":"总结完成"}}]}""",
            ),
        )

        vm.sendQuickPrompt("查一下")
        advanceUntilIdle()
        var waited = 0
        while (vm.uiState.value.isSending && waited < 100) {
            Thread.sleep(20)
            advanceUntilIdle()
            waited++
        }
        assertEquals("总结完成", vm.uiState.value.messages.last().content)
        repeat(4) { server.takeRequest() }
        val wrapUpReq = Json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject
        assertFalse(wrapUpReq.containsKey("tools"))
        val lastMsgInWrapUp = wrapUpReq["messages"]!!.jsonArray.last().jsonObject
        assertEquals("tool", lastMsgInWrapUp["role"]!!.jsonPrimitive.content)
        assertEquals("call_r3", lastMsgInWrapUp["tool_call_id"]!!.jsonPrimitive.content)

        // Next turn: Round 1 HTTP 400 triggers automatic non-tool fallback
        server.enqueue(MockResponse().setResponseCode(400).setBody("""{"error":{"message":"tools unsupported"}}"""))
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"choices":[{"message":{"role":"assistant","content":"降级模式回答成功"}}]}""",
            ),
        )
        vm.sendQuickPrompt("降级测试")
        advanceUntilIdle()
        waited = 0
        while (vm.uiState.value.isSending && waited < 80) {
            Thread.sleep(20)
            advanceUntilIdle()
            waited++
        }
        assertEquals("降级模式回答成功", vm.uiState.value.messages.last().content)
        assertEquals("摘要直传降级模式", vm.uiState.value.messages.last().toolSummary)
    }

    @Test
    fun chatVm_respectsContextWindowZeroAndImmediateTrimFromSettingsAndNewChat() = runTest(testDispatcher) {
        seedDefaultProfile()
        repeat(6) { idx ->
            aiRepo.appendChatMessage(
                role = if (idx % 2 == 0) AiRepository.ROLE_USER else AiRepository.ROLE_ASSISTANT,
                content = "old-$idx",
            )
        }

        // Lower maxSavedMessages via Settings ViewModel -> immediately trims Room & sets contextWindow=0
        val settingsVm = AiModelSettingsViewModel(store, client, fixedClock, aiRepo)
        advanceUntilIdle()
        settingsVm.updateChatMemoryConfig(maxSavedMessages = 4, contextWindowMessages = 0)
        advanceUntilIdle()
        assertEquals(4, aiRepo.observeChatMessages().first().size)

        // Chat with contextWindowMessages = 0 MUST send strictly [system, currentUser]
        val chatVm = newChatVm()
        advanceUntilIdle()
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"choices":[{"message":{"role":"assistant","content":"无记忆回复"}}]}""",
            ),
        )
        chatVm.sendQuickPrompt("单轮问题")
        advanceUntilIdle()
        var waited = 0
        while (chatVm.uiState.value.isSending && waited < 80) {
            Thread.sleep(20)
            advanceUntilIdle()
            waited++
        }
        val reqObj = Json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject
        val sentMsgs = reqObj["messages"]!!.jsonArray
        assertEquals(2, sentMsgs.size)
        assertEquals("system", sentMsgs[0].jsonObject["role"]!!.jsonPrimitive.content)
        assertEquals("单轮问题", sentMsgs[1].jsonObject["content"]!!.jsonPrimitive.content)

        // New chat cancels in-flight request and clears Room session
        server.enqueue(
            MockResponse()
                .setBodyDelay(500, TimeUnit.MILLISECONDS)
                .setResponseCode(200)
                .setBody("""{"choices":[{"message":{"role":"assistant","content":"STALE"}}]}"""),
        )
        chatVm.sendQuickPrompt("会被新对话取消")
        advanceUntilIdle()
        assertTrue(chatVm.uiState.value.isSending)
        chatVm.startNewChat()
        advanceUntilIdle()
        assertFalse(chatVm.uiState.value.isSending)
        assertTrue(chatVm.uiState.value.messages.isEmpty())
    }

    @Test
    fun insightsVm_detectsLookbackSubscriptionsGeneratesWithCustomFocusAndCachesWithStablePk() = runTest(testDispatcher) {
        seedDefaultProfile()
        val ent = categoryRepo.observeActiveByType(TransactionType.EXPENSE).first().first { it.name == "娱乐" }
        val oct10 = LocalDate.of(2026, 10, 10).atTime(LocalTime.of(12, 0)).atZone(zone).toInstant().toEpochMilli()
        val nov09 = LocalDate.of(2026, 11, 9).atTime(LocalTime.of(12, 0)).atZone(zone).toInstant().toEpochMilli()
        val dec09 = LocalDate.of(2026, 12, 9).atTime(LocalTime.of(12, 0)).atZone(zone).toInstant().toEpochMilli()
        txRepo.createTransaction(1_800L, TransactionType.EXPENSE, ent.id, "音乐会员", oct10)
        txRepo.createTransaction(1_800L, TransactionType.EXPENSE, ent.id, "音乐会员", nov09)
        txRepo.createTransaction(1_800L, TransactionType.EXPENSE, ent.id, "音乐会员", dec09)

        val vm = AiInsightsViewModel(
            transactionRepository = txRepo,
            aiRepository = aiRepo,
            encryptedSettingsStore = store,
            openAiCompatibleClient = client,
            spendingPatternAnalyzer = analyzer,
            reportPromptBuilder = AiReportPromptBuilder(),
            clock = fixedClock,
            zoneId = zone,
        )
        advanceUntilIdle()

        // THIS_MONTH sees only Dec expense (1800 cents), yet wider lookback detects multi-month subscription!
        assertEquals(AiInsightsPeriod.THIS_MONTH, vm.uiState.value.selectedPeriod)
        assertEquals(1_800L, vm.uiState.value.localSnapshot.periodExpenseCents)
        assertEquals(1, vm.uiState.value.localSnapshot.suspectedSubscriptions.size)
        assertEquals("音乐会员", vm.uiState.value.localSnapshot.suspectedSubscriptions.first().displayName)

        // Generate report with custom focus
        vm.updateCustomFocus("重点帮我评估会员订阅是否值得保留")
        advanceUntilIdle()
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"model":"deepseek-flash","choices":[{"message":{"role":"assistant","content":"# 12月消费报告\n建议核查音乐会员"}}]}""",
            ),
        )
        vm.generateReport()
        advanceUntilIdle()
        var waited = 0
        while (vm.uiState.value.isGenerating && waited < 80) {
            Thread.sleep(20)
            advanceUntilIdle()
            waited++
        }
        val sentPrompt = server.takeRequest().body.readUtf8()
        assertTrue(sentPrompt.contains("重点帮我评估会员订阅是否值得保留"))
        val firstReport = vm.uiState.value.cachedReport!!
        assertTrue(firstReport.markdownContent.contains("音乐会员"))

        // Regenerate overwrites same period keeping identical PK ID
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"model":"deepseek-flash","choices":[{"message":{"role":"assistant","content":"# 12月消费报告 v2"}}]}""",
            ),
        )
        vm.generateReport()
        advanceUntilIdle()
        waited = 0
        while (vm.uiState.value.isGenerating && waited < 80) {
            Thread.sleep(20)
            advanceUntilIdle()
            waited++
        }
        val secondReport = vm.uiState.value.cachedReport!!
        assertEquals(firstReport.id, secondReport.id)
        assertEquals("# 12月消费报告 v2", secondReport.markdownContent)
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
