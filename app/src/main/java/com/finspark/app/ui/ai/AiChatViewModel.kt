package com.finspark.app.ui.ai

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.finspark.app.ai.client.AiChatMessage
import com.finspark.app.ai.client.AiClientResult
import com.finspark.app.ai.client.AiFailureKind
import com.finspark.app.ai.client.OpenAiCompatibleClient
import com.finspark.app.ai.tools.AiMutationEngine
import com.finspark.app.ai.tools.LedgerToolExecutor
import com.finspark.app.ai.tools.MutationExecutionResult
import com.finspark.app.ai.tools.PreparedProposal
import com.finspark.app.ai.tools.UndoExecutionResult
import com.finspark.app.ai.tools.UndoSnapshot
import com.finspark.app.data.local.prefs.AiChatMemoryConfig
import com.finspark.app.data.local.prefs.AiModelProfile
import com.finspark.app.data.local.prefs.EncryptedSettingsStore
import com.finspark.app.data.repository.AiRepository
import com.finspark.app.data.repository.StoredAiChatMessage
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class ProposalCardStatus {
    PENDING,
    EXECUTED,
    REJECTED,
    UNDONE,
}

data class ChatProposalCardState(
    val proposal: PreparedProposal,
    val selectedItemIds: Set<String>,
    val status: ProposalCardStatus = ProposalCardStatus.PENDING,
    val statusDetail: String? = null,
)

data class AiChatDisplayMessage(
    val id: Long,
    val role: String,
    val content: String,
    val toolSummary: String?,
    val createdAt: Long,
    val reasoningContent: String? = null,
    val proposalCard: ChatProposalCardState? = null,
)

data class AiChatUiState(
    val hasTextProfile: Boolean = false,
    val activeModelName: String? = null,
    val memoryConfig: AiChatMemoryConfig = AiChatMemoryConfig(),
    val messages: List<AiChatDisplayMessage> = emptyList(),
    val draftInput: String = "",
    val isSending: Boolean = false,
    val isMutating: Boolean = false,
    val activeStatusText: String? = null,
    val undoableProposalId: String? = null,
    val pendingHighRiskProposalId: String? = null,
    val errorMessage: String? = null,
    val inlineNotice: String? = null,
)

private data class AiChatLocalState(
    val draftInput: String = "",
    val isSending: Boolean = false,
    val isMutating: Boolean = false,
    val activeStatusText: String? = null,
    val reasoningByMessageId: Map<Long, String> = emptyMap(),
    val proposalsByMessageId: Map<Long, ChatProposalCardState> = emptyMap(),
    val undoStack: List<UndoSnapshot> = emptyList(),
    val pendingHighRiskProposalId: String? = null,
    val errorMessage: String? = null,
    val inlineNotice: String? = null,
)

class AiChatViewModel(
    private val aiRepository: AiRepository,
    private val encryptedSettingsStore: EncryptedSettingsStore,
    private val openAiCompatibleClient: OpenAiCompatibleClient,
    private val ledgerToolExecutor: LedgerToolExecutor,
    private val aiMutationEngine: AiMutationEngine,
    private val clock: Clock,
    private val zoneId: ZoneId,
    computeDispatcher: CoroutineDispatcher = Dispatchers.Default,
) : ViewModel() {

    private val localState = MutableStateFlow(AiChatLocalState())
    var draftInputState by mutableStateOf("")
        private set
    private var activeSendJob: Job? = null
    private var chatSeq: Long = 0L

    private val storedMessagesFlow = aiRepository.observeChatMessages().stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = emptyList(),
    )
    private val memoryConfigFlow = aiRepository.observeChatMemoryConfig().stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = AiChatMemoryConfig(),
    )
    private val profilesFlow = encryptedSettingsStore.observeAiProfiles().stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = com.finspark.app.data.local.prefs.AiProfilesState(),
    )

    val uiState: StateFlow<AiChatUiState> = combine(
        storedMessagesFlow,
        memoryConfigFlow,
        profilesFlow,
        localState,
    ) { storedList, memCfg, profilesState, local ->
        val textProfile = profilesState.config.resolveTextProfile()
        val displayMessages = storedList.map { msg ->
            AiChatDisplayMessage(
                id = msg.id,
                role = msg.role,
                content = msg.content,
                toolSummary = msg.toolSummary,
                createdAt = msg.createdAt,
                reasoningContent = local.reasoningByMessageId[msg.id],
                proposalCard = local.proposalsByMessageId[msg.id],
            )
        }
        AiChatUiState(
            hasTextProfile = textProfile != null,
            activeModelName = textProfile?.let { "${it.name} (${it.modelName})" },
            memoryConfig = memCfg,
            messages = displayMessages,
            draftInput = local.draftInput,
            isSending = local.isSending,
            isMutating = local.isMutating,
            activeStatusText = local.activeStatusText,
            undoableProposalId = local.undoStack.lastOrNull()?.proposalId,
            pendingHighRiskProposalId = local.pendingHighRiskProposalId,
            errorMessage = local.errorMessage,
            inlineNotice = local.inlineNotice,
        )
    }.flowOn(computeDispatcher).stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = AiChatUiState(),
    )

    fun updateDraftInput(value: String) {
        val sanitized = value.take(600)
        draftInputState = sanitized
        localState.update { it.copy(draftInput = sanitized, errorMessage = null) }
    }

    fun clearFeedback() {
        localState.update { it.copy(errorMessage = null, inlineNotice = null) }
    }

    fun updateMemoryConfig(maxSavedMessages: Int, contextWindowMessages: Int) {
        viewModelScope.launch {
            val saved = aiRepository.updateChatMemoryConfig(
                maxSavedMessages = maxSavedMessages,
                contextWindowMessages = contextWindowMessages,
            )
            localState.update {
                it.copy(
                    inlineNotice = "记忆配置已更新：本地保留 ${saved.maxSavedMessages} 条，携带上下文 ${saved.contextWindowMessages} 条",
                    errorMessage = null,
                )
            }
        }
    }

    fun sendQuickPrompt(prompt: String) {
        draftInputState = prompt
        localState.update { it.copy(draftInput = prompt, errorMessage = null) }
        sendCurrentMessage()
    }

    fun sendCurrentMessage() {
        val rawPrompt = localState.value.draftInput.trim()
        if (rawPrompt.isEmpty()) return

        val profile = profilesFlow.value.config.resolveTextProfile()
        if (profile == null) {
            localState.update {
                it.copy(errorMessage = "尚未配置 AI 模型，请先前往「设置 → AI 模型配置」添加模型")
            }
            return
        }

        var acquired = false
        localState.update { state ->
            if (state.isSending || state.isMutating) {
                state
            } else {
                acquired = true
                state.copy(
                    draftInput = "",
                    isSending = true,
                    activeStatusText = "正在思考…",
                    errorMessage = null,
                    inlineNotice = null,
                )
            }
        }
        if (!acquired) return
        draftInputState = ""
        val mySeq = ++chatSeq

        activeSendJob = viewModelScope.launch {
            try {
                // Capture prior history BEFORE appending current user turn so contextWindowMessages=0 is strictly stateless
                val memConfig = aiRepository.getChatMemoryConfig()
                val priorHistory = if (memConfig.contextWindowMessages > 0) {
                    aiRepository.getRecentChatMessages(limit = memConfig.contextWindowMessages)
                } else {
                    emptyList()
                }
                aiRepository.appendChatMessage(
                    role = AiRepository.ROLE_USER,
                    content = rawPrompt,
                )
                if (chatSeq != mySeq) return@launch

                runChatOrchestration(
                    mySeq = mySeq,
                    profile = profile,
                    priorHistory = priorHistory,
                    currentUserPrompt = rawPrompt,
                )
            } catch (e: CancellationException) {
                if (chatSeq == mySeq) {
                    localState.update { it.copy(isSending = false, activeStatusText = null) }
                }
                throw e
            } catch (_: Throwable) {
                if (chatSeq == mySeq) {
                    localState.update {
                        it.copy(
                            isSending = false,
                            activeStatusText = null,
                            errorMessage = "AI 对话发生异常，请重试",
                        )
                    }
                }
            } finally {
                if (chatSeq == mySeq) {
                    activeSendJob = null
                }
            }
        }
    }

    fun cancelSending() {
        chatSeq++
        activeSendJob?.cancel()
        activeSendJob = null
        localState.update {
            it.copy(
                isSending = false,
                activeStatusText = null,
                inlineNotice = "已取消本次 AI 回复",
            )
        }
    }

    fun startNewChat() {
        var acquired = false
        localState.update { state ->
            if (state.isMutating) {
                state
            } else {
                acquired = true
                state.copy(
                    isSending = false,
                    isMutating = true,
                    activeStatusText = null,
                    pendingHighRiskProposalId = null,
                    errorMessage = null,
                    inlineNotice = null,
                )
            }
        }
        if (!acquired) return
        chatSeq++
        activeSendJob?.cancel()
        activeSendJob = null
        viewModelScope.launch {
            try {
                aiRepository.clearChatSession()
                localState.update {
                    AiChatLocalState(
                        isMutating = false,
                        inlineNotice = "已开启新对话",
                    )
                }
            } catch (e: CancellationException) {
                localState.update { it.copy(isMutating = false) }
                throw e
            } catch (_: Throwable) {
                localState.update {
                    it.copy(
                        isMutating = false,
                        errorMessage = "清空对话失败，请重试",
                    )
                }
            }
        }
    }

    fun toggleProposalItem(proposalId: String, itemId: String) {
        val cur = localState.value
        if (cur.isMutating || cur.isSending || cur.pendingHighRiskProposalId != null) return
        localState.update { state ->
            if (state.isMutating || state.isSending || state.pendingHighRiskProposalId != null) return@update state
            val entry = state.proposalsByMessageId.entries
                .firstOrNull { it.value.proposal.proposalId == proposalId }
                ?: return@update state
            if (entry.value.status != ProposalCardStatus.PENDING) return@update state
            val nextSelected = entry.value.proposal.toggleSelectionWithDependencies(
                currentSelectedIds = entry.value.selectedItemIds,
                targetItemId = itemId,
            )
            state.copy(
                proposalsByMessageId = state.proposalsByMessageId + (
                    entry.key to entry.value.copy(selectedItemIds = nextSelected)
                    ),
                errorMessage = null,
            )
        }
    }

    fun requestApproveProposal(proposalId: String) {
        val state = localState.value
        if (state.isMutating || state.isSending) return
        val card = state.proposalsByMessageId.values
            .firstOrNull { it.proposal.proposalId == proposalId && it.status == ProposalCardStatus.PENDING }
            ?: return
        if (card.selectedItemIds.isEmpty()) {
            localState.update { it.copy(errorMessage = "请至少勾选 1 项变更后再批准") }
            return
        }
        if (card.proposal.requiresSecondaryConfirm(card.selectedItemIds)) {
            localState.update { it.copy(pendingHighRiskProposalId = proposalId, errorMessage = null) }
        } else {
            executeApprovedProposal(proposalId)
        }
    }

    fun dismissHighRiskConfirm() {
        localState.update { it.copy(pendingHighRiskProposalId = null) }
    }

    fun confirmHighRiskApprove() {
        val cur = localState.value
        if (cur.isMutating || cur.isSending) return
        val targetId = cur.pendingHighRiskProposalId ?: return
        localState.update { it.copy(pendingHighRiskProposalId = null) }
        executeApprovedProposal(targetId)
    }

    private fun executeApprovedProposal(proposalId: String) {
        var cardEntry: Pair<Long, ChatProposalCardState>? = null
        localState.update { state ->
            if (state.isMutating || state.isSending) return@update state
            val found = state.proposalsByMessageId.entries
                .firstOrNull { it.value.proposal.proposalId == proposalId && it.value.status == ProposalCardStatus.PENDING }
                ?: return@update state
            cardEntry = found.key to found.value
            state.copy(isMutating = true, errorMessage = null, inlineNotice = null)
        }
        val (msgId, card) = cardEntry ?: return

        viewModelScope.launch {
            try {
                when (val res = aiMutationEngine.executeProposal(card.proposal, card.selectedItemIds)) {
                    is MutationExecutionResult.Success -> {
                        // Commit undoStack & EXECUTED status IMMEDIATELY after DB commit so post-commit log failures never desync UI/undo
                        localState.update { state ->
                            val updatedStack = (state.undoStack + res.undoSnapshot).takeLast(MAX_UNDO_STACK_SIZE)
                            val updatedCard = card.copy(
                                status = ProposalCardStatus.EXECUTED,
                                statusDetail = res.summaryText,
                            )
                            state.copy(
                                isMutating = false,
                                proposalsByMessageId = state.proposalsByMessageId + (msgId to updatedCard),
                                undoStack = updatedStack,
                                inlineNotice = res.summaryText,
                                errorMessage = null,
                            )
                        }
                        // Best-effort context sync into rolling chat history
                        try {
                            aiRepository.appendChatMessage(
                                role = AiRepository.ROLE_ASSISTANT,
                                content = "${res.summaryText}。",
                                toolSummary = "用户批准执行（${res.appliedCount} 项）",
                            )
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Throwable) {
                            // Ledger mutation already committed cleanly; ignore auxiliary chat-log error
                        }
                    }
                    is MutationExecutionResult.Failure -> {
                        localState.update { state ->
                            state.copy(
                                isMutating = false,
                                errorMessage = res.userMessage,
                            )
                        }
                    }
                }
            } catch (e: CancellationException) {
                localState.update { it.copy(isMutating = false) }
                throw e
            } catch (_: Throwable) {
                localState.update { it.copy(isMutating = false, errorMessage = "执行变更时发生异常，已安全回滚") }
            }
        }
    }

    fun rejectProposal(proposalId: String) {
        var cardEntry: Pair<Long, ChatProposalCardState>? = null
        localState.update { state ->
            if (state.isMutating || state.isSending) return@update state
            val found = state.proposalsByMessageId.entries
                .firstOrNull { it.value.proposal.proposalId == proposalId && it.value.status == ProposalCardStatus.PENDING }
                ?: return@update state
            cardEntry = found.key to found.value
            state.copy(
                isMutating = true,
                pendingHighRiskProposalId = if (state.pendingHighRiskProposalId == proposalId) null else state.pendingHighRiskProposalId,
                errorMessage = null,
            )
        }
        val (msgId, card) = cardEntry ?: return

        viewModelScope.launch {
            localState.update { state ->
                state.copy(
                    isMutating = false,
                    proposalsByMessageId = state.proposalsByMessageId + (
                        msgId to card.copy(
                            status = ProposalCardStatus.REJECTED,
                            statusDetail = "已拒绝，未改动数据",
                        )
                        ),
                    inlineNotice = "已拒绝该变更提案",
                )
            }
            try {
                aiRepository.appendChatMessage(
                    role = AiRepository.ROLE_ASSISTANT,
                    content = "已取消该次变更提案（${card.proposal.summary}），未改动任何账本数据。",
                    toolSummary = "用户已拒绝提案",
                )
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                // Best-effort chat log sync
            }
        }
    }

    /**
     * Strict LIFO Undo: only the top-of-stack (most recent un-undone) execution snapshot may be reverted.
     */
    fun undoLatestExecution(proposalId: String) {
        var targetSnapshot: UndoSnapshot? = null
        localState.update { state ->
            if (state.isMutating || state.isSending) return@update state
            val top = state.undoStack.lastOrNull()
            if (top == null || top.proposalId != proposalId) {
                return@update state.copy(errorMessage = "仅支持按顺序撤销最近一次未撤销的变更")
            }
            targetSnapshot = top
            state.copy(isMutating = true, errorMessage = null, inlineNotice = null)
        }
        val snapshot = targetSnapshot ?: return

        viewModelScope.launch {
            try {
                when (val res = aiMutationEngine.undoExecution(snapshot)) {
                    is UndoExecutionResult.Success -> {
                        // Pop undoStack & mark UNDONE immediately upon DB rollback commit
                        localState.update { state ->
                            val updatedMap = state.proposalsByMessageId.mapValues { (_, card) ->
                                if (card.proposal.proposalId == proposalId) {
                                    card.copy(
                                        status = ProposalCardStatus.UNDONE,
                                        statusDetail = "已撤销，数据已恢复",
                                    )
                                } else {
                                    card
                                }
                            }
                            state.copy(
                                isMutating = false,
                                proposalsByMessageId = updatedMap,
                                undoStack = state.undoStack.dropLast(1),
                                inlineNotice = res.summaryText,
                                errorMessage = null,
                            )
                        }
                        try {
                            aiRepository.appendChatMessage(
                                role = AiRepository.ROLE_ASSISTANT,
                                content = "${res.summaryText}，账本已恢复至变更前状态。",
                                toolSummary = "用户撤销变更（${res.revertedCount} 项）",
                            )
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Throwable) {
                            // Best-effort chat log sync
                        }
                    }
                    is UndoExecutionResult.Conflict -> {
                        localState.update {
                            it.copy(
                                isMutating = false,
                                errorMessage = res.userMessage,
                            )
                        }
                    }
                }
            } catch (e: CancellationException) {
                localState.update { it.copy(isMutating = false) }
                throw e
            } catch (_: Throwable) {
                localState.update { it.copy(isMutating = false, errorMessage = "撤销执行时发生异常，未改动任何数据") }
            }
        }
    }

    private suspend fun runChatOrchestration(
        mySeq: Long,
        profile: AiModelProfile,
        priorHistory: List<StoredAiChatMessage>,
        currentUserPrompt: String,
    ) {
        val today = LocalDate.now(clock.withZone(zoneId))
        val tools = ledgerToolExecutor.toolDefinitions()
        val normalizedHistory = normalizeHistoryForModel(priorHistory)

        val messages = mutableListOf<AiChatMessage>()
        messages.add(AiChatMessage(role = "system", content = buildToolSystemPrompt(today)))
        messages.addAll(normalizedHistory)
        messages.add(AiChatMessage(role = "user", content = currentUserPrompt))

        val traceLabels = mutableListOf<String>()
        val collectedReasonings = mutableListOf<String>()
        var latestProposal: PreparedProposal? = null

        var round = 1
        while (round <= MAX_TOOL_ROUNDS) {
            if (chatSeq != mySeq) return
            localState.update {
                it.copy(activeStatusText = if (round == 1) "正在思考…" else "正在整理查询结果（第 $round 轮）…")
            }

            when (val result = openAiCompatibleClient.chatCompletion(profile, messages, tools)) {
                is AiClientResult.Failure -> {
                    if (chatSeq != mySeq) return
                    // Automatic non-tool fallback strictly on Round 1 BAD_REQUEST (HTTP 400/422)
                    if (round == 1 && result.kind == AiFailureKind.BAD_REQUEST) {
                        runNonToolFallback(
                            mySeq = mySeq,
                            profile = profile,
                            normalizedHistory = normalizedHistory,
                            currentUserPrompt = currentUserPrompt,
                            today = today,
                        )
                        return
                    }
                    localState.update {
                        it.copy(
                            isSending = false,
                            activeStatusText = null,
                            errorMessage = result.userMessage,
                        )
                    }
                    return
                }

                is AiClientResult.Success -> {
                    if (chatSeq != mySeq) return
                    result.reasoningContent?.trim()?.takeIf { it.isNotEmpty() }?.let {
                        collectedReasonings.add(it)
                    }

                    if (result.toolCalls.isEmpty()) {
                        finishAssistantTurn(
                            mySeq = mySeq,
                            rawContent = result.content,
                            traceLabels = traceLabels,
                            reasonings = collectedReasonings,
                            latestProposal = latestProposal,
                        )
                        return
                    }

                    // Append assistant message preserving reasoning_content & tool_calls per protocol
                    messages.add(
                        AiChatMessage(
                            role = "assistant",
                            content = result.content.ifEmpty { null },
                            reasoningContent = result.reasoningContent,
                            toolCalls = result.toolCalls,
                        ),
                    )

                    // Execute EVERY tool call and append matching role="tool" message for every tool_call_id
                    for (call in result.toolCalls) {
                        if (chatSeq != mySeq) return
                        if (call.name == LedgerToolExecutor.TOOL_PROPOSE_LEDGER_CHANGES && latestProposal != null) {
                            // Prevent parallel/repeated proposal calls in the same turn from silently dropping earlier accepted ops
                            messages.add(
                                AiChatMessage(
                                    role = "tool",
                                    content = """{"status":"ALREADY_PROPOSED","note":"本轮已生成有效待审批提案，请勿重复调用 propose_ledger_changes，直接向用户说明即可。"}""",
                                    toolCallId = call.id,
                                ),
                            )
                            continue
                        }
                        localState.update { it.copy(activeStatusText = toolProgressLabel(call.name)) }
                        val output = ledgerToolExecutor.executeToolCall(call)
                        traceLabels.add(output.traceLabel)
                        if (output.preparedProposal != null) {
                            latestProposal = output.preparedProposal
                        }
                        messages.add(
                            AiChatMessage(
                                role = "tool",
                                content = output.toolResultJson,
                                toolCallId = call.id,
                            ),
                        )
                    }
                    round++
                }
            }
        }

        // Round 4 still had tool_calls: we ALREADY appended all role="tool" results above,
        // so now execute ONE final wrap-up request with tools = null (guaranteed protocol-valid!).
        if (chatSeq != mySeq) return
        localState.update { it.copy(activeStatusText = "正在生成最终回复…") }
        when (val wrapUp = openAiCompatibleClient.chatCompletion(profile, messages, tools = null)) {
            is AiClientResult.Success -> {
                if (chatSeq != mySeq) return
                wrapUp.reasoningContent?.trim()?.takeIf { it.isNotEmpty() }?.let {
                    collectedReasonings.add(it)
                }
                finishAssistantTurn(
                    mySeq = mySeq,
                    rawContent = wrapUp.content,
                    traceLabels = traceLabels,
                    reasonings = collectedReasonings,
                    latestProposal = latestProposal,
                )
            }
            is AiClientResult.Failure -> {
                if (chatSeq != mySeq) return
                if (latestProposal != null) {
                    finishAssistantTurn(
                        mySeq = mySeq,
                        rawContent = "",
                        traceLabels = traceLabels,
                        reasonings = collectedReasonings,
                        latestProposal = latestProposal,
                    )
                } else {
                    localState.update {
                        it.copy(
                            isSending = false,
                            activeStatusText = null,
                            errorMessage = wrapUp.userMessage,
                        )
                    }
                }
            }
        }
    }

    private suspend fun runNonToolFallback(
        mySeq: Long,
        profile: AiModelProfile,
        normalizedHistory: List<AiChatMessage>,
        currentUserPrompt: String,
        today: LocalDate,
    ) {
        localState.update { it.copy(activeStatusText = "当前模型不支持工具调用，切换至摘要直传模式…") }
        val summaryJson = ledgerToolExecutor.buildFallbackContextSummaryJson()
        val fallbackSystem = """
你是 FinSpark 的智能查账助手。当前本地日期：$today。
注意：当前模型接口不支持 Function Calling / Tools，因此已直接为你提供用户近 3 个月的账本汇总 JSON。
请严格基于该数据用简洁中文回答用户问题，绝不编造不存在的数据；如果用户要求批量修改/删除流水，请礼貌提示需要切换支持工具调用的模型。

【近 3 个月账本摘要 JSON】
$summaryJson
        """.trimIndent()

        val fallbackMessages = buildList {
            add(AiChatMessage(role = "system", content = fallbackSystem))
            addAll(normalizedHistory)
            add(AiChatMessage(role = "user", content = currentUserPrompt))
        }
        when (val res = openAiCompatibleClient.chatCompletion(profile, fallbackMessages, tools = null)) {
            is AiClientResult.Success -> {
                if (chatSeq != mySeq) return
                val reasonings = listOfNotNull(res.reasoningContent?.trim()?.takeIf { it.isNotEmpty() })
                finishAssistantTurn(
                    mySeq = mySeq,
                    rawContent = res.content,
                    traceLabels = listOf("摘要直传降级模式"),
                    reasonings = reasonings,
                    latestProposal = null,
                )
            }
            is AiClientResult.Failure -> {
                if (chatSeq != mySeq) return
                localState.update {
                    it.copy(
                        isSending = false,
                        activeStatusText = null,
                        errorMessage = res.userMessage,
                    )
                }
            }
        }
    }

    private suspend fun finishAssistantTurn(
        mySeq: Long,
        rawContent: String,
        traceLabels: List<String>,
        reasonings: List<String>,
        latestProposal: PreparedProposal?,
    ) {
        if (chatSeq != mySeq) return
        val finalContent = rawContent.trim().ifEmpty {
            if (latestProposal != null) {
                "已为你准备好变更提案「${latestProposal.summary}」（共 ${latestProposal.items.size} 项），请在下方卡片核对并勾选后点击「批准执行」。"
            } else {
                "已完成处理。"
            }
        }
        val summaryBadge = traceLabels.distinct().take(4).joinToString(" · ").ifBlank { null }
        val messageId = aiRepository.appendChatMessage(
            role = AiRepository.ROLE_ASSISTANT,
            content = finalContent,
            toolSummary = summaryBadge,
        )
        if (chatSeq != mySeq) return

        val combinedReasoning = reasonings.joinToString("\n\n").ifBlank { null }
        val maxInMemoryEntries = maxOf(memoryConfigFlow.value.maxSavedMessages, AiChatMemoryConfig.MAX_SAVED_MESSAGES)
        localState.update { state ->
            val rawReasonings = if (combinedReasoning != null) {
                state.reasoningByMessageId + (messageId to combinedReasoning)
            } else {
                state.reasoningByMessageId
            }
            val boundedReasonings = pruneByLatestIds(rawReasonings, maxInMemoryEntries)

            val rawProposals = if (latestProposal != null) {
                val card = ChatProposalCardState(
                    proposal = latestProposal,
                    selectedItemIds = latestProposal.items.map { it.itemId }.toSet(),
                )
                state.proposalsByMessageId + (messageId to card)
            } else {
                state.proposalsByMessageId
            }
            val protectedProposalIds = state.undoStack.map { it.proposalId }.toSet()
            val boundedProposals = pruneProposalsMap(rawProposals, maxInMemoryEntries, protectedProposalIds)
            state.copy(
                isSending = false,
                activeStatusText = null,
                reasoningByMessageId = boundedReasonings,
                proposalsByMessageId = boundedProposals,
                errorMessage = null,
            )
        }
    }

    private fun <V> pruneByLatestIds(map: Map<Long, V>, maxEntries: Int): Map<Long, V> {
        if (map.size <= maxEntries) return map
        val keepKeys = map.keys.sortedDescending().take(maxEntries).toSet()
        return map.filterKeys { it in keepKeys }
    }

    private fun pruneProposalsMap(
        map: Map<Long, ChatProposalCardState>,
        maxEntries: Int,
        protectedProposalIds: Set<String>,
    ): Map<Long, ChatProposalCardState> {
        if (map.size <= maxEntries) return map
        val recentKeys = map.keys.sortedDescending().take(maxEntries).toSet()
        return map.filter { (msgId, card) ->
            msgId in recentKeys ||
                card.status == ProposalCardStatus.PENDING ||
                card.proposal.proposalId in protectedProposalIds
        }
    }

    /**
     * Normalizes persisted history into strict API-valid `user`/`assistant` sequence:
     * - Drops leading `assistant` messages if the rolling window sliced mid-turn.
     * - Coalesces adjacent messages with the same role (e.g., assistant reply + execution summary)
     *   so strict providers (DeepSeek / Gemini) never reject consecutive assistant messages.
     */
    internal fun normalizeHistoryForModel(history: List<StoredAiChatMessage>): List<AiChatMessage> {
        val validOnly = history.filter {
            (it.role == AiRepository.ROLE_USER || it.role == AiRepository.ROLE_ASSISTANT) &&
                it.content.isNotBlank()
        }
        val startIndex = validOnly.indexOfFirst { it.role == AiRepository.ROLE_USER }
        if (startIndex < 0) return emptyList()

        val coalesced = mutableListOf<AiChatMessage>()
        for (msg in validOnly.drop(startIndex)) {
            val prev = coalesced.lastOrNull()
            if (prev != null && prev.role == msg.role) {
                coalesced[coalesced.lastIndex] = prev.copy(
                    content = "${prev.content.orEmpty()}\n${msg.content}",
                )
            } else {
                coalesced.add(AiChatMessage(role = msg.role, content = msg.content))
            }
        }
        // Ensure history ends on `assistant` before appending the new `user` prompt
        if (coalesced.lastOrNull()?.role == AiRepository.ROLE_USER) {
            coalesced.removeAt(coalesced.lastIndex)
        }
        return coalesced
    }

    private fun buildToolSystemPrompt(today: LocalDate): String = """
你是 FinSpark（本地优先个人记账 App）的智能账本助手「Spark AI」。
当前本地日期：$today（币种统一为人民币元 CNY）。

能力与严格规则：
1. 查账优先调用本地只读工具（get_period_summary / search_transactions / get_trend_series / get_spending_patterns），严禁凭空猜测或编造任何金额、笔数或交易记录。
2. 当用户希望修改、删除、补录流水或整理分类/标签时：
   - 修改/删除流水前，必须先调用 search_transactions 获取真实的 transaction_id，绝不编造 ID；
   - 通过调用 propose_ledger_changes 生成变更提案（绝不会静默写库，用户将在审批卡片中逐项勾选批准）；
   - 如需新增不存在的分类或标签并立即用于流水，请在同一次 propose_ledger_changes 的 operations 中包含 CREATE_CATEGORY / CREATE_TAG。
3. 金额参数统一使用不含货币符号的正数元字符串（如 "32.50"），日期使用 YYYY-MM-DD。
4. 回答保持简洁、清晰、结构化，用中文与用户交流。
    """.trimIndent()

    private fun toolProgressLabel(toolName: String): String = when (toolName) {
        LedgerToolExecutor.TOOL_GET_PERIOD_SUMMARY -> "正在统计周期收支…"
        LedgerToolExecutor.TOOL_SEARCH_TRANSACTIONS -> "正在检索相关流水…"
        LedgerToolExecutor.TOOL_GET_TREND_SERIES -> "正在计算趋势序列…"
        LedgerToolExecutor.TOOL_GET_SPENDING_PATTERNS -> "正在分析隐性消费模式…"
        LedgerToolExecutor.TOOL_PROPOSE_LEDGER_CHANGES -> "正在校验并生成变更审批卡…"
        else -> "正在调用本地工具…"
    }

    companion object {
        const val MAX_TOOL_ROUNDS: Int = 4
        const val MAX_UNDO_STACK_SIZE: Int = 5

        val QUICK_PROMPTS: List<String> = listOf(
            "本月花了多少？和上月比变化大吗？",
            "帮我找出最近的高频小额和疑似周期订阅",
            "把本月备注含「咖啡」的流水都打上 #咖啡 标签",
            "列出本月金额最大的 5 笔支出",
        )
    }
}
