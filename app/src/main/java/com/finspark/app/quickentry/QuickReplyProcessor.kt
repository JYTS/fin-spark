package com.finspark.app.quickentry

import com.finspark.app.ai.client.AiClientResult
import com.finspark.app.ai.client.OpenAiCompatibleClient
import com.finspark.app.ai.parser.AiParseResult
import com.finspark.app.ai.parser.AiRecordParser
import com.finspark.app.capture.AutoCaptureNotifier
import com.finspark.app.data.local.db.PendingCaptureEntity
import com.finspark.app.data.local.prefs.EncryptedSettingsStore
import com.finspark.app.data.repository.CategoryRepository
import com.finspark.app.data.repository.PendingCaptureRepository
import com.finspark.app.data.repository.QuickReplyCommitResult
import com.finspark.app.data.repository.QuickReplyDraftInput
import com.finspark.app.domain.calculator.LedgerDateTimeHelper
import com.finspark.app.domain.model.Category
import com.finspark.app.domain.model.TransactionSource
import com.finspark.app.domain.model.TransactionType
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull

sealed interface QuickReplyOutcome {
    data object IgnoredBlank : QuickReplyOutcome
    data class Committed(val transactionId: Long) : QuickReplyOutcome
    data class StagedDuplicate(val captureId: Long) : QuickReplyOutcome
    data class StagedMultiDraft(val count: Int) : QuickReplyOutcome
    data class FallbackNeeded(val hasAiProfile: Boolean) : QuickReplyOutcome
}

/**
 * Processes explicit user-initiated `RemoteInput` quick text entries from the notification shade.
 *
 * Security & ANR invariants:
 * - Local offline parser runs first (zero network latency).
 * - Optional AI fallback is strictly bounded to [AI_FALLBACK_TIMEOUT_MILLIS] (6.5s) to stay
 *   comfortably under BroadcastReceiver `goAsync()` ANR limits.
 * - Single non-duplicate entries commit atomically via [PendingCaptureRepository.commitOrStageQuickReply]
 *   and always post a receipt notification with `撤销` / `修改`.
 * - Suspected duplicates and multi-draft AI outputs NEVER silently auto-commit.
 * - Raw user text is NEVER written to Logcat.
 */
class QuickReplyProcessor(
    private val encryptedSettingsStore: EncryptedSettingsStore,
    private val categoryRepository: CategoryRepository,
    private val pendingCaptureRepository: PendingCaptureRepository,
    private val quickTextRecordParser: QuickTextRecordParser,
    private val openAiCompatibleClient: OpenAiCompatibleClient,
    private val aiRecordParser: AiRecordParser,
    private val notifier: AutoCaptureNotifier,
    private val fallbackNotifier: QuickEntryFallbackNotifier,
    private val clock: Clock,
    private val zoneId: ZoneId,
) {
    private val aiSemaphore = Semaphore(MAX_CONCURRENT_AI_CALLS)

    suspend fun process(rawText: String): QuickReplyOutcome {
        val trimmed = rawText.trim()
        if (trimmed.isEmpty()) return QuickReplyOutcome.IgnoredBlank

        val activeExpense = categoryRepository.observeActiveByType(TransactionType.EXPENSE).first()
        val activeIncome = categoryRepository.observeActiveByType(TransactionType.INCOME).first()
        val now = clock.millis()

        val local = quickTextRecordParser.parse(
            rawText = trimmed,
            activeExpenseCategories = activeExpense,
            activeIncomeCategories = activeIncome,
        )

        if (local != null) {
            return handleSingleCandidate(
                amountCents = local.amountCents,
                type = local.type,
                categoryId = local.suggestedCategoryId,
                note = local.note,
                occurredAt = now,
                source = TransactionSource.MANUAL,
                parseEngine = PendingCaptureEntity.ENGINE_LOCAL_RULE,
                rawContent = trimmed,
            )
        }

        val textProfile = encryptedSettingsStore.getAiProfiles().config.resolveTextProfile()
            ?.takeIf { it.isConfigured }
        if (textProfile == null) {
            fallbackNotifier.notifyParseFallback(prefillText = trimmed, hasAiProfile = false)
            return QuickReplyOutcome.FallbackNeeded(hasAiProfile = false)
        }

        val today = Instant.ofEpochMilli(now).atZone(zoneId).toLocalDate()
        val customRules = encryptedSettingsStore.getAiCustomRules().enabledRules
        val messages = aiRecordParser.buildTextMessages(
            userText = trimmed.take(MAX_AI_INPUT_CHARS),
            activeExpenseCategories = activeExpense,
            activeIncomeCategories = activeIncome,
            today = today,
            customRules = customRules,
        )

        val aiResponse = aiSemaphore.withPermit {
            withTimeoutOrNull(AI_FALLBACK_TIMEOUT_MILLIS) {
                openAiCompatibleClient.chatCompletion(
                    profile = textProfile,
                    messages = messages,
                    tools = null,
                )
            }
        }

        if (aiResponse !is AiClientResult.Success) {
            fallbackNotifier.notifyParseFallback(prefillText = trimmed, hasAiProfile = true)
            return QuickReplyOutcome.FallbackNeeded(hasAiProfile = true)
        }

        val parsed = aiRecordParser.parse(
            rawResponseText = aiResponse.content,
            allExpenseCategories = activeExpense,
            allIncomeCategories = activeIncome,
            today = today,
        )
        if (parsed !is AiParseResult.Success || parsed.drafts.isEmpty()) {
            fallbackNotifier.notifyParseFallback(prefillText = trimmed, hasAiProfile = true)
            return QuickReplyOutcome.FallbackNeeded(hasAiProfile = true)
        }

        if (parsed.drafts.size == 1) {
            val draft = parsed.drafts.single()
            val occurredAt = LedgerDateTimeHelper.combineDateWithReferenceTime(
                date = draft.date,
                referenceInstant = Instant.ofEpochMilli(now),
                zoneId = zoneId,
            )
            return handleSingleCandidate(
                amountCents = draft.amountCents,
                type = draft.type,
                categoryId = draft.categoryId.takeIf { it > 0L },
                note = draft.note,
                occurredAt = occurredAt,
                source = TransactionSource.AI_TEXT,
                parseEngine = PendingCaptureEntity.ENGINE_AI_FALLBACK,
                rawContent = trimmed,
            )
        }

        val draftInputs = parsed.drafts.map { draft ->
            QuickReplyDraftInput(
                amountCents = draft.amountCents,
                type = draft.type,
                categoryId = draft.categoryId.takeIf { it > 0L },
                note = draft.note,
                occurredAt = LedgerDateTimeHelper.combineDateWithReferenceTime(
                    date = draft.date,
                    referenceInstant = Instant.ofEpochMilli(now),
                    zoneId = zoneId,
                ),
                source = TransactionSource.AI_TEXT,
                parseEngine = PendingCaptureEntity.ENGINE_AI_FALLBACK,
                rawContent = trimmed,
            )
        }
        val staged = pendingCaptureRepository.stageQuickReplyDrafts(draftInputs)
        if (staged.isEmpty()) {
            fallbackNotifier.notifyParseFallback(prefillText = trimmed, hasAiProfile = true)
            return QuickReplyOutcome.FallbackNeeded(hasAiProfile = true)
        }
        fallbackNotifier.notifyMultiDraftStaged(staged.size)
        return QuickReplyOutcome.StagedMultiDraft(staged.size)
    }

    private suspend fun handleSingleCandidate(
        amountCents: Long,
        type: TransactionType,
        categoryId: Long?,
        note: String,
        occurredAt: Long,
        source: TransactionSource,
        parseEngine: String,
        rawContent: String,
    ): QuickReplyOutcome {
        return when (
            val result = pendingCaptureRepository.commitOrStageQuickReply(
                amountCents = amountCents,
                type = type,
                categoryId = categoryId,
                note = note,
                occurredAt = occurredAt,
                source = source,
                parseEngine = parseEngine,
                rawContent = rawContent,
            )
        ) {
            is QuickReplyCommitResult.Committed -> {
                result.dismissedPendingIds.forEach { pendingId ->
                    notifier.cancelCaptureNotification(pendingId)
                }
                notifier.notifyAutoCommitted(
                    transactionId = result.transactionId,
                    sourceLabel = PendingCaptureRepository.QUICK_REPLY_SOURCE_LABEL,
                    amountCents = result.amountCents,
                    type = result.type,
                    categoryName = result.categoryName,
                    note = result.note,
                )
                QuickReplyOutcome.Committed(result.transactionId)
            }
            is QuickReplyCommitResult.StagedDuplicate -> {
                notifier.notifyPendingCapture(
                    capture = result.entity,
                    showQuickActions = false,
                )
                QuickReplyOutcome.StagedDuplicate(result.entity.id)
            }
            is QuickReplyCommitResult.Failed -> {
                val fromAi = parseEngine == PendingCaptureEntity.ENGINE_AI_FALLBACK
                fallbackNotifier.notifyParseFallback(prefillText = rawContent, hasAiProfile = fromAi)
                QuickReplyOutcome.FallbackNeeded(hasAiProfile = fromAi)
            }
        }
    }

    companion object {
        private const val MAX_CONCURRENT_AI_CALLS: Int = 2
        private const val AI_FALLBACK_TIMEOUT_MILLIS: Long = 6_500L
        private const val MAX_AI_INPUT_CHARS: Int = 200
    }
}

interface QuickEntryFallbackNotifier {
    fun notifyParseFallback(prefillText: String, hasAiProfile: Boolean)
    fun notifyMultiDraftStaged(count: Int)
    fun notifyScreenshotNotice(title: String, body: String, screenshotToken: String? = null)
}
