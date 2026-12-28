package com.finspark.app.capture

import com.finspark.app.ai.client.AiClientResult
import com.finspark.app.ai.client.OpenAiCompatibleClient
import com.finspark.app.ai.parser.AiParseResult
import com.finspark.app.ai.parser.AiRecordParser
import com.finspark.app.data.local.db.PendingCaptureEntity
import com.finspark.app.data.local.prefs.EncryptedSettingsStore
import com.finspark.app.data.repository.CategoryRepository
import com.finspark.app.data.repository.ConfirmCaptureResult
import com.finspark.app.data.repository.IngestCaptureResult
import com.finspark.app.data.repository.PendingCaptureRepository
import com.finspark.app.domain.model.Category
import com.finspark.app.domain.model.TransactionType
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull

sealed interface AutoCaptureProcessOutcome {
    data object IgnoredDisabled : AutoCaptureProcessOutcome
    data object IgnoredSource : AutoCaptureProcessOutcome
    data object IgnoredNoMatch : AutoCaptureProcessOutcome
    data class Staged(val entity: PendingCaptureEntity) : AutoCaptureProcessOutcome
    data class AutoCommitted(val transactionId: Long, val captureId: Long) : AutoCaptureProcessOutcome
    data class EnrichedPending(val entity: PendingCaptureEntity) : AutoCaptureProcessOutcome
    data class EnrichedTransaction(val transactionId: Long) : AutoCaptureProcessOutcome
    data class Deduplicated(val result: IngestCaptureResult) : AutoCaptureProcessOutcome
}

/**
 * Pure DI processor coordinating notification filtering, local regex parsing,
 * bounded optional AI fallback, dedup ingestion into `pending_captures`, and notification posting.
 *
 * Redline: NEVER writes raw notification text to Logcat, NEVER commits directly to `transactions`.
 */
class AutoCaptureProcessor(
    private val encryptedSettingsStore: EncryptedSettingsStore,
    private val categoryRepository: CategoryRepository,
    private val pendingCaptureRepository: PendingCaptureRepository,
    private val paymentRuleParser: PaymentRuleParser,
    private val openAiCompatibleClient: OpenAiCompatibleClient,
    private val aiRecordParser: AiRecordParser,
    private val notifier: AutoCaptureNotifier,
    private val clock: Clock,
    private val zoneId: ZoneId,
) {
    private val aiSemaphore = Semaphore(MAX_CONCURRENT_AI_FALLBACKS)

    suspend fun processNotification(
        rawPackage: String,
        tag: String?,
        title: String,
        content: String,
        postTimeMillis: Long,
        isDebuggable: Boolean,
    ): AutoCaptureProcessOutcome {
        val config = encryptedSettingsStore.getAutoCaptureConfig()
        if (!config.enabled) return AutoCaptureProcessOutcome.IgnoredDisabled

        val effectivePackage = PaymentSourceRegistry.resolveEffectivePackage(
            rawPackage = rawPackage,
            tag = tag,
            isDebuggable = isDebuggable,
            customPackages = config.customPackages,
        ) ?: return AutoCaptureProcessOutcome.IgnoredSource

        val sourceGroup = PaymentSourceRegistry.resolveSourceGroup(
            effectivePackage = effectivePackage,
            customPackages = config.customPackages,
        ) ?: return AutoCaptureProcessOutcome.IgnoredSource

        if (!PaymentSourceRegistry.isEnabled(sourceGroup, config)) {
            return AutoCaptureProcessOutcome.IgnoredDisabled
        }

        val activeExpenseCategories = categoryRepository.observeActiveByType(TransactionType.EXPENSE).first()
        val activeIncomeCategories = categoryRepository.observeActiveByType(TransactionType.INCOME).first()

        val localCandidate = paymentRuleParser.parse(
            sourceGroup = sourceGroup,
            title = title,
            content = content,
            activeExpenseCategories = activeExpenseCategories,
            activeIncomeCategories = activeIncomeCategories,
        )

        val candidate = localCandidate ?: if (
            config.enableAiFallback && paymentRuleParser.shouldAttemptAiFallback(title, content)
        ) {
            tryAiFallback(
                title = title,
                content = content,
                activeExpenseCategories = activeExpenseCategories,
                activeIncomeCategories = activeIncomeCategories,
            )
        } else {
            null
        } ?: return AutoCaptureProcessOutcome.IgnoredNoMatch

        val occurredAt = postTimeMillis.takeIf { it > 0L } ?: clock.millis()
        val sourceLabel = PaymentSourceRegistry.displayLabelFor(
            effectivePackage = effectivePackage,
            customPackages = config.customPackages,
        )

        val ingestResult = pendingCaptureRepository.ingestNotification(
            effectivePackage = effectivePackage,
            sourceAppLabel = sourceLabel,
            amountCents = candidate.amountCents,
            type = candidate.type,
            suggestedCategoryId = candidate.suggestedCategoryId,
            note = candidate.note,
            rawTitle = title,
            rawContent = content,
            occurredAt = occurredAt,
            parseEngine = candidate.parseEngine,
            crossSourceAutoDropSeconds = config.crossSourceAutoDropSeconds,
        )

        return when (ingestResult) {
            is IngestCaptureResult.Created -> {
                val created = ingestResult.entity
                val canAutoCommit = config.autoCommitLocalRule &&
                    created.parseEngine == PendingCaptureEntity.ENGINE_LOCAL_RULE &&
                    !created.isSuspectedDuplicate &&
                    notifier.canPostNotifications()
                if (canAutoCommit) {
                    val confirmResult = pendingCaptureRepository.confirmCapture(
                        captureId = created.id,
                        allowSuspectedDuplicate = false,
                    )
                    when (confirmResult) {
                        is ConfirmCaptureResult.Confirmed -> {
                            notifier.cancelCaptureNotification(created.id)
                            val categoryPool = if (candidate.type == TransactionType.EXPENSE) {
                                activeExpenseCategories
                            } else {
                                activeIncomeCategories
                            }
                            val fallbackCategoryName = created.suggestedCategoryId?.let { id ->
                                categoryPool.firstOrNull { it.id == id }?.name
                            }
                            notifier.notifyAutoCommitted(
                                transactionId = confirmResult.transactionId,
                                sourceLabel = confirmResult.sourceAppLabel.ifBlank { created.sourceAppLabel },
                                amountCents = confirmResult.amountCents.takeIf { it > 0L } ?: created.amountCents,
                                type = if (confirmResult.amountCents > 0L) confirmResult.type else candidate.type,
                                categoryName = confirmResult.categoryName ?: fallbackCategoryName,
                                note = confirmResult.note.ifBlank { created.note },
                            )
                            return AutoCaptureProcessOutcome.AutoCommitted(
                                transactionId = confirmResult.transactionId,
                                captureId = created.id,
                            )
                        }
                        ConfirmCaptureResult.AlreadyCommitted -> {
                            notifier.cancelCaptureNotification(created.id)
                            return AutoCaptureProcessOutcome.Deduplicated(
                                IngestCaptureResult.AlreadyCommitted,
                            )
                        }
                        ConfirmCaptureResult.AlreadyHandled,
                        ConfirmCaptureResult.NotFound,
                        -> {
                            notifier.cancelCaptureNotification(created.id)
                            return AutoCaptureProcessOutcome.Deduplicated(
                                IngestCaptureResult.AlreadyDismissed,
                            )
                        }
                        else -> Unit
                    }
                }
                notifier.notifyPendingCapture(
                    capture = created,
                    showQuickActions = config.showNotificationQuickActions,
                )
                AutoCaptureProcessOutcome.Staged(created)
            }
            is IngestCaptureResult.EnrichedExistingPending -> {
                notifier.notifyPendingCapture(
                    capture = ingestResult.entity,
                    showQuickActions = config.showNotificationQuickActions,
                )
                AutoCaptureProcessOutcome.EnrichedPending(ingestResult.entity)
            }
            is IngestCaptureResult.EnrichedExistingTransaction -> {
                notifier.notifyAutoCommitted(
                    transactionId = ingestResult.transactionId,
                    sourceLabel = ingestResult.sourceAppLabel,
                    amountCents = ingestResult.amountCents,
                    type = ingestResult.type,
                    categoryName = ingestResult.categoryName,
                    note = ingestResult.note,
                )
                AutoCaptureProcessOutcome.EnrichedTransaction(ingestResult.transactionId)
            }
            else -> AutoCaptureProcessOutcome.Deduplicated(ingestResult)
        }
    }

    private suspend fun tryAiFallback(
        title: String,
        content: String,
        activeExpenseCategories: List<Category>,
        activeIncomeCategories: List<Category>,
    ): ParsedPaymentCandidate? {
        val profile = encryptedSettingsStore.getAiProfiles().config.resolveTextProfile()
            ?.takeIf { it.isConfigured }
            ?: return null

        val combinedText = listOf(title.trim(), content.trim())
            .filter { it.isNotBlank() }
            .joinToString("\n")
            .take(MAX_AI_INPUT_CHARS)
        val today = Instant.ofEpochMilli(clock.millis()).atZone(zoneId).toLocalDate()
        val customRules = encryptedSettingsStore.getAiCustomRules().enabledRules
        val messages = aiRecordParser.buildTextMessages(
            userText = combinedText,
            activeExpenseCategories = activeExpenseCategories,
            activeIncomeCategories = activeIncomeCategories,
            today = today,
            customRules = customRules,
        )

        return aiSemaphore.withPermit {
            val response = withTimeoutOrNull(AI_FALLBACK_TIMEOUT_MILLIS) {
                openAiCompatibleClient.chatCompletion(
                    profile = profile,
                    messages = messages,
                    tools = null,
                )
            } ?: return@withPermit null

            if (response !is AiClientResult.Success) return@withPermit null
            val parsed = aiRecordParser.parse(
                rawResponseText = response.content,
                allExpenseCategories = activeExpenseCategories,
                allIncomeCategories = activeIncomeCategories,
                today = today,
            )
            if (parsed !is AiParseResult.Success || parsed.drafts.size != 1) return@withPermit null
            val draft = parsed.drafts.single()
            ParsedPaymentCandidate(
                amountCents = draft.amountCents,
                type = draft.type,
                suggestedCategoryId = draft.categoryId.takeIf { it > 0L },
                note = draft.note,
                parseEngine = PendingCaptureEntity.ENGINE_AI_FALLBACK,
            )
        }
    }

    companion object {
        private const val MAX_CONCURRENT_AI_FALLBACKS: Int = 2
        private const val AI_FALLBACK_TIMEOUT_MILLIS: Long = 15_000L
        private const val MAX_AI_INPUT_CHARS: Int = 400
    }
}
