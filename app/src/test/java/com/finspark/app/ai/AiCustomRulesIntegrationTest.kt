package com.finspark.app.ai

import android.app.Application
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.finspark.app.ai.client.AiToolCall
import com.finspark.app.ai.report.AiReportPromptBuilder
import com.finspark.app.ai.tools.AiMutationEngine
import com.finspark.app.ai.tools.LedgerToolExecutor
import com.finspark.app.ai.tools.MutationExecutionResult
import com.finspark.app.ai.tools.ProposalOperationKind
import com.finspark.app.ai.tools.UndoExecutionResult
import com.finspark.app.data.local.db.FinSparkDatabase
import com.finspark.app.data.local.db.PrepopulateCallback
import com.finspark.app.data.local.prefs.AiCustomRule
import com.finspark.app.data.local.prefs.AiCustomRulesConfig
import com.finspark.app.data.local.prefs.EncryptedSettingsStore
import com.finspark.app.data.local.prefs.InMemoryTinkCryptoProvider
import com.finspark.app.domain.calculator.LocalInsightsSnapshot
import com.finspark.app.domain.calculator.SpendingPatternAnalyzer
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class AiCustomRulesIntegrationTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val zone = ZoneId.of("Asia/Shanghai")
    private val fixedClock = Clock.fixed(Instant.parse("2026-12-28T04:00:00Z"), zone)

    private lateinit var database: FinSparkDatabase

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        database = Room.inMemoryDatabaseBuilder(context, FinSparkDatabase::class.java)
            .addCallback(PrepopulateCallback())
            .setQueryExecutor { it.run() }
            .setTransactionExecutor { it.run() }
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun addAiRuleProposal_preparesExecutesUndoesAndDetectsConflicts() = runTest {
        val dsFile = File(tempFolder.root, "ai_rule_prop.preferences_pb")
        val dataStore = PreferenceDataStoreFactory.create(scope = backgroundScope) { dsFile }
        val store = EncryptedSettingsStore(dataStore, InMemoryTinkCryptoProvider())

        val executor = LedgerToolExecutor(
            database = database,
            spendingPatternAnalyzer = SpendingPatternAnalyzer(),
            clock = fixedClock,
            zoneId = zone,
            encryptedSettingsStore = store,
        )
        val engine = AiMutationEngine(
            database = database,
            clock = fixedClock,
            encryptedSettingsStore = store,
        )

        // Prepare ADD_AI_RULE using alias op="ADD_RULE" and alias field "rule"
        val out = executor.executeToolCall(
            AiToolCall(
                id = "call_1",
                name = LedgerToolExecutor.TOOL_PROPOSE_LEDGER_CHANGES,
                argumentsJson = """
                    {
                      "summary": "新增午饭备注规则",
                      "operations": [
                        { "op": "ADD_RULE", "rule": "吃饭的支出截图备注固定写「午饭」" }
                      ]
                    }
                """.trimIndent(),
            ),
        )
        val proposal = out.preparedProposal
        assertNotNull(proposal)
        assertEquals(1, proposal!!.items.size)
        assertEquals(ProposalOperationKind.ADD_AI_RULE, proposal.items.first().kind)
        assertTrue(store.getAiCustomRules().rules.isEmpty())

        // Execute proposal -> rule persisted & enabled
        val exec = engine.executeProposal(proposal, proposal.items.map { it.itemId }.toSet())
        assertTrue(exec is MutationExecutionResult.Success)
        val savedRules = store.getAiCustomRules().rules
        assertEquals(1, savedRules.size)
        assertEquals("吃饭的支出截图备注固定写「午饭」", savedRules.first().content)
        assertTrue(savedRules.first().enabled)

        // Duplicate proposal rejected
        val dupOut = executor.executeToolCall(
            AiToolCall(
                id = "call_2",
                name = LedgerToolExecutor.TOOL_PROPOSE_LEDGER_CHANGES,
                argumentsJson = """
                    {
                      "summary": "重复规则",
                      "operations": [
                        { "op": "ADD_AI_RULE", "rule_content": "吃饭的支出截图备注固定写「午饭」" }
                      ]
                    }
                """.trimIndent(),
            ),
        )
        assertNull(dupOut.preparedProposal)
        assertTrue(dupOut.toolResultJson.contains("REJECTED"))

        // Undo cleanly deletes the added rule
        val undoRes = engine.undoExecution((exec as MutationExecutionResult.Success).undoSnapshot)
        assertTrue(undoRes is UndoExecutionResult.Success)
        assertTrue(store.getAiCustomRules().rules.isEmpty())

        // Re-apply and manually mutate -> undo detects conflict safely
        val exec2 = engine.executeProposal(proposal, proposal.items.map { it.itemId }.toSet()) as MutationExecutionResult.Success
        val ruleId = store.getAiCustomRules().rules.first().id
        store.updateAiCustomRuleContent(ruleId, "已手动修改为晚饭")
        val conflictUndo = engine.undoExecution(exec2.undoSnapshot)
        assertTrue(conflictUndo is UndoExecutionResult.Conflict)
        assertEquals("已手动修改为晚饭", store.getAiCustomRules().rules.first().content)
    }

    @Test
    fun reportPromptAndFormatter_injectEnabledRulesOnlyAndRespectEmpty() {
        assertEquals("", AiCustomRulePromptFormatter.formatForChat(emptyList()))
        assertEquals(
            "",
            AiCustomRulePromptFormatter.formatForRecordParser(
                listOf(AiCustomRule("1", "关闭规则", enabled = false)),
            ),
        )

        val builder = AiReportPromptBuilder()
        val snapshot = LocalInsightsSnapshot(
            periodExpenseCents = 10_000L,
            periodIncomeCents = 0L,
            periodBalanceCents = -10_000L,
            periodTransactionCount = 2,
            previousExpenseCents = 8_000L,
            previousIncomeCents = 0L,
            expenseMomDeltaPermille = 250,
            topExpenseCategories = emptyList(),
            latteFactors = emptyList(),
            suspectedSubscriptions = emptyList(),
            topSingleExpenses = emptyList(),
        )
        val messages = builder.buildReportMessages(
            periodLabel = "本月",
            startDate = LocalDate.of(2026, 12, 1),
            endDateInclusive = LocalDate.of(2026, 12, 31),
            snapshot = snapshot,
            customFocus = "",
            customRules = listOf(
                AiCustomRule("1", "分析时重点关注餐饮和咖啡支出", enabled = true),
                AiCustomRule("2", "不要出现的禁用规则", enabled = false),
            ),
        )
        val system = messages.first().content.orEmpty()
        assertTrue(system.contains("分析时重点关注餐饮和咖啡支出"))
        assertFalse(system.contains("不要出现的禁用规则"))
    }
}
