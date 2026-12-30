package com.finspark.app.data.repository

import android.database.sqlite.SQLiteConstraintException
import androidx.room.withTransaction
import com.finspark.app.capture.ParsedDeepLinkRecord
import com.finspark.app.capture.PaymentSourceRegistry
import com.finspark.app.data.local.db.CategoryEntity
import com.finspark.app.data.local.db.FinSparkDatabase
import com.finspark.app.data.local.db.PendingCaptureEntity
import com.finspark.app.data.local.db.TransactionEntity
import com.finspark.app.data.local.db.TransactionTagEntity
import com.finspark.app.data.local.db.TransactionWithDetails
import com.finspark.app.domain.calculator.AmountExpressionEvaluator
import com.finspark.app.domain.dedup.DedupDraftInput
import com.finspark.app.domain.dedup.DedupPendingCandidate
import com.finspark.app.domain.dedup.DedupSlot
import com.finspark.app.domain.dedup.DedupTimePrecision
import com.finspark.app.domain.dedup.DedupTransactionCandidate
import com.finspark.app.domain.dedup.DraftDuplicateMatch
import com.finspark.app.domain.dedup.DraftDuplicateResolution
import com.finspark.app.domain.dedup.DuplicateConfidence
import com.finspark.app.domain.dedup.DuplicateMatcher
import com.finspark.app.domain.dedup.IncomingDeepLinkDecision
import com.finspark.app.domain.dedup.IncomingNotificationDecision
import com.finspark.app.domain.dedup.IncomingQuickReplyDecision
import com.finspark.app.domain.dedup.SemanticRelation
import com.finspark.app.domain.model.TransactionSource
import com.finspark.app.domain.model.TransactionType
import java.security.MessageDigest
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.util.UUID
import kotlin.math.abs
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

sealed interface IngestCaptureResult {
    data class Created(val entity: PendingCaptureEntity) : IngestCaptureResult
    data class AlreadyPending(val captureId: Long) : IngestCaptureResult
    data object AlreadyCommitted : IngestCaptureResult
    data object AlreadyDismissed : IngestCaptureResult
    data object DroppedSameSourceDuplicate : IngestCaptureResult
    data object DroppedCrossSourceDuplicate : IngestCaptureResult
    data class EnrichedExistingPending(val entity: PendingCaptureEntity) : IngestCaptureResult
    data class EnrichedExistingTransaction(
        val transactionId: Long,
        val sourceAppLabel: String,
        val amountCents: Long,
        val type: TransactionType,
        val categoryName: String?,
        val note: String,
    ) : IngestCaptureResult
}

sealed interface ConfirmCaptureResult {
    data class Confirmed(
        val transactionId: Long,
        val yearMonth: YearMonth,
        val sourceAppLabel: String = "",
        val amountCents: Long = 0L,
        val type: TransactionType = TransactionType.EXPENSE,
        val categoryName: String? = null,
        val note: String = "",
    ) : ConfirmCaptureResult

    data object AlreadyCommitted : ConfirmCaptureResult
    data object AlreadyHandled : ConfirmCaptureResult
    data object RequiresInAppReview : ConfirmCaptureResult
    data object NotFound : ConfirmCaptureResult
    data class Failed(val reason: String) : ConfirmCaptureResult
}

data class BatchConfirmResult(
    val confirmedCount: Int,
    val skippedDuplicateCount: Int,
    val failedCount: Int,
    val latestMonth: YearMonth?,
    val confirmedIds: List<Long> = emptyList(),
)

sealed interface QuickReplyCommitResult {
    data class Committed(
        val transactionId: Long,
        val amountCents: Long,
        val type: TransactionType,
        val categoryName: String?,
        val note: String,
        val dismissedPendingIds: List<Long> = emptyList(),
    ) : QuickReplyCommitResult

    data class StagedDuplicate(
        val entity: PendingCaptureEntity,
    ) : QuickReplyCommitResult

    data class Failed(
        val reason: String,
    ) : QuickReplyCommitResult
}

data class QuickReplyDraftInput(
    val amountCents: Long,
    val type: TransactionType,
    val categoryId: Long?,
    val note: String,
    val occurredAt: Long,
    val source: TransactionSource,
    val parseEngine: String,
    val rawContent: String,
)

data class ReconcileDraftQuery(
    val key: String,
    val type: TransactionType,
    val amountCents: Long,
    val occurredAt: Long,
    val timePrecision: DedupTimePrecision,
    val localDate: LocalDate,
    val categoryName: String?,
    val note: String,
    val source: TransactionSource,
    val hasTags: Boolean = false,
)

data class ReconcileDraftAction(
    val key: String,
    val resolution: DraftDuplicateResolution,
    val type: TransactionType,
    val amountCents: Long,
    val categoryId: Long,
    val note: String,
    val occurredAt: Long,
    val timePrecision: DedupTimePrecision,
    val localDate: LocalDate,
    val tagIds: Set<Long> = emptySet(),
    val source: TransactionSource,
    val rawContent: String? = null,
    val isPeriodicFixed: Boolean? = null,
    val targetTransactionId: Long? = null,
    val matchedPendingId: Long? = null,
)

data class ReconcileCommitSummary(
    val createdCount: Int,
    val updatedCount: Int,
    val skippedCount: Int,
    val dismissedPendingIds: List<Long> = emptyList(),
    val createdTransactionIds: List<Long> = emptyList(),
    val updatedTransactionIds: List<Long> = emptyList(),
    val latestMonth: YearMonth? = null,
) {
    val dismissedPendingCount: Int get() = dismissedPendingIds.size
    val totalMutatedCount: Int get() = createdCount + updatedCount
}

sealed interface ReconcileCommitResult {
    data class Success(val summary: ReconcileCommitSummary) : ReconcileCommitResult
    data class Failure(val reason: String) : ReconcileCommitResult
}

sealed interface MergePendingResult {
    data class Merged(
        val transactionId: Long,
        val yearMonth: YearMonth,
        val categoryName: String,
        val note: String,
    ) : MergePendingResult

    data object CaptureNotPending : MergePendingResult
    data object TargetTransactionMissing : MergePendingResult
    data class Failed(val reason: String) : MergePendingResult
}

data class PendingConflictInfo(
    val isCommittedTransaction: Boolean,
    val targetTransactionId: Long? = null,
    val targetPendingId: Long? = null,
    val sourceLabel: String,
    val amountCents: Long,
    val type: TransactionType,
    val categoryName: String,
    val note: String,
    val occurredAt: Long,
    val canMergeIntoTarget: Boolean = false,
)

private class ReconcileRollbackException(val userReason: String) : RuntimeException(userReason)

/**
 * Coordinates staged auto-captured records (`pending_captures`), unified cross-entry deduplication
 * ([DuplicateMatcher]), persistent per-slot dedup tombstones, and atomic reconciliation into `transactions`.
 *
 * Redline: NEVER writes to `transactions` without an explicit confirmation call,
 * except for explicit user-initiated `RemoteInput` quick-reply / AI-preview / manual submissions.
 */
class PendingCaptureRepository(
    private val database: FinSparkDatabase,
    private val clock: Clock,
    private val zoneId: ZoneId,
    private val onLedgerChanged: () -> Unit = {},
) {
    private val pendingCaptureDao = database.pendingCaptureDao()
    private val transactionDao = database.transactionDao()
    private val categoryDao = database.categoryDao()
    private val tagDao = database.tagDao()
    private val mutex = Mutex()

    fun observePending(): Flow<List<PendingCaptureEntity>> =
        pendingCaptureDao.observePending()

    fun observePendingCount(): Flow<Int> =
        pendingCaptureDao.observePendingCount()

    fun observeLedgerChangeToken(): Flow<String> =
        transactionDao.observeLedgerChangeToken()

    suspend fun getById(id: Long): PendingCaptureEntity? =
        pendingCaptureDao.getById(id)

    suspend fun ingestNotification(
        effectivePackage: String,
        sourceAppLabel: String,
        amountCents: Long,
        type: TransactionType,
        suggestedCategoryId: Long?,
        note: String,
        rawTitle: String,
        rawContent: String,
        occurredAt: Long,
        parseEngine: String,
        crossSourceAutoDropSeconds: Int = 0,
    ): IngestCaptureResult = mutex.withLock {
        val now = clock.millis()
        val normTitle = rawTitle.trim().take(MAX_RAW_TITLE_LENGTH)
        val normContent = rawContent.trim().take(MAX_RAW_CONTENT_LENGTH)
        val normNote = note.trim().take(MAX_NOTE_LENGTH)
        val fingerprint = computeFingerprint(effectivePackage, normTitle, normContent)
        val isBankSource = effectivePackage in PaymentSourceRegistry.BANK_AND_SMS_PACKAGES

        val result = database.withTransaction {
            pendingCaptureDao.deleteTerminalOlderThan(now - TERMINAL_RETENTION_MILLIS)

            // Layer 1: 5-minute same-source rolling window auto-drop across ALL statuses
            val recentCount = pendingCaptureDao.countRecentByFingerprint(
                fingerprint = fingerprint,
                sinceCapturedAt = now - SAME_SOURCE_DEDUP_WINDOW_MILLIS,
            )
            if (recentCount > 0) {
                return@withTransaction IngestCaptureResult.DroppedSameSourceDuplicate
            }

            val externalId = "auto:$effectivePackage:${fingerprint.take(16)}:$occurredAt"
            if (transactionDao.getEntityByExternalId(externalId) != null) {
                return@withTransaction IngestCaptureResult.AlreadyCommitted
            }
            val existingPending = pendingCaptureDao.getByExternalId(externalId)
            if (existingPending != null) {
                return@withTransaction when (existingPending.status) {
                    PendingCaptureEntity.STATUS_PENDING -> IngestCaptureResult.AlreadyPending(existingPending.id)
                    PendingCaptureEntity.STATUS_CONFIRMED -> IngestCaptureResult.AlreadyCommitted
                    else -> IngestCaptureResult.DroppedSameSourceDuplicate
                }
            }

            val categoriesById = categoryDao.getByTypeOnce(type.dbValue).associateBy { it.id }
            val incomingCategoryName = suggestedCategoryId?.let { categoriesById[it]?.name }

            val txMin = occurredAt - DuplicateMatcher.STRICT_WINDOW_MILLIS - DuplicateMatcher.MINUTE_TOLERANCE_MILLIS
            val txMax = occurredAt + DuplicateMatcher.STRICT_WINDOW_MILLIS
            val pendingMin = occurredAt - DuplicateMatcher.STRICT_WINDOW_MILLIS
            val pendingMax = occurredAt + DuplicateMatcher.STRICT_WINDOW_MILLIS

            val txEntities = transactionDao.findWithDetailsByTypeAmountAndRange(
                type = type.dbValue,
                amountCents = amountCents,
                minOccurredAt = txMin,
                maxOccurredAt = txMax,
            )
            val pendingEntities = pendingCaptureDao.findPendingByTypeAmountAndRange(
                type = type.dbValue,
                amountCents = amountCents,
                minOccurredAt = pendingMin,
                maxOccurredAt = pendingMax,
            )

            val txCandidates = txEntities.map { it.toDedupCandidate() }
            val pendingCandidates = pendingEntities.map { it.toDedupCandidate(categoriesById) }
            val consumedKeys = loadConsumedTombstones(now, txCandidates.map { it.id })

            when (
                val decision = DuplicateMatcher.evaluateIncomingNotification(
                    effectivePackage = effectivePackage,
                    isBankAndSmsSource = isBankSource,
                    type = type,
                    amountCents = amountCents,
                    occurredAt = occurredAt,
                    note = normNote,
                    categoryName = incomingCategoryName,
                    crossSourceAutoDropSeconds = crossSourceAutoDropSeconds,
                    pendingCandidates = pendingCandidates,
                    transactionCandidates = txCandidates,
                    consumedTombstoneKeys = consumedKeys,
                )
            ) {
                is IncomingNotificationDecision.DropAgainstUserTransaction -> {
                    insertDedupTombstone(
                        externalId = externalId,
                        fingerprint = fingerprint,
                        effectivePackage = effectivePackage,
                        sourceAppLabel = sourceAppLabel,
                        amountCents = amountCents,
                        type = type,
                        occurredAt = occurredAt,
                        capturedAt = now,
                        parseEngine = parseEngine,
                        tombstoneHint = DuplicateMatcher.tombstoneKey(decision.transaction.id, decision.slot),
                    )
                    IngestCaptureResult.DroppedCrossSourceDuplicate
                }

                is IncomingNotificationDecision.EnrichOrDropAutoPending -> {
                    val existingRow = pendingEntities.firstOrNull { it.id == decision.pending.id }
                    if (existingRow != null) {
                        val canEnrich = isRicherMerchantSource(effectivePackage) &&
                            existingRow.sourceAppPackage in PaymentSourceRegistry.BANK_AND_SMS_PACKAGES
                        if (canEnrich) {
                            val enriched = computeEnrichment(
                                type = type,
                                existingNote = existingRow.note,
                                existingCategoryId = existingRow.suggestedCategoryId,
                                incomingNote = normNote,
                                incomingCategoryId = suggestedCategoryId,
                            )
                            if (enriched.improved) {
                                pendingCaptureDao.updateEnrichment(
                                    id = existingRow.id,
                                    note = enriched.note,
                                    suggestedCategoryId = enriched.categoryId,
                                    sourceAppLabel = sourceAppLabel,
                                )
                                // Preserve replay idempotency beyond 5 minutes without consuming a tx tombstone slot
                                insertDedupTombstone(
                                    externalId = externalId,
                                    fingerprint = fingerprint,
                                    effectivePackage = effectivePackage,
                                    sourceAppLabel = sourceAppLabel,
                                    amountCents = amountCents,
                                    type = type,
                                    occurredAt = occurredAt,
                                    capturedAt = now,
                                    parseEngine = parseEngine,
                                    tombstoneHint = null,
                                )
                                return@withTransaction IngestCaptureResult.EnrichedExistingPending(
                                    existingRow.copy(
                                        note = enriched.note,
                                        suggestedCategoryId = enriched.categoryId,
                                        sourceAppLabel = sourceAppLabel,
                                    ),
                                )
                            }
                        }
                    }
                    // Preserve replay idempotency beyond 5 minutes without consuming a tx tombstone slot
                    insertDedupTombstone(
                        externalId = externalId,
                        fingerprint = fingerprint,
                        effectivePackage = effectivePackage,
                        sourceAppLabel = sourceAppLabel,
                        amountCents = amountCents,
                        type = type,
                        occurredAt = occurredAt,
                        capturedAt = now,
                        parseEngine = parseEngine,
                        tombstoneHint = null,
                    )
                    IngestCaptureResult.DroppedCrossSourceDuplicate
                }

                is IncomingNotificationDecision.EnrichOrDropAutoTransaction -> {
                    val targetWithDetails = txEntities.firstOrNull { it.transaction.id == decision.transaction.id }
                    val tombstoneHint = DuplicateMatcher.tombstoneKey(decision.transaction.id, decision.slot)
                    if (targetWithDetails != null) {
                        val crossTxShort = targetWithDetails.transaction
                        val canEnrich = crossTxShort.source == TransactionSource.AUTO_NOTIFICATION.dbValue &&
                            isBankAutoExternalId(crossTxShort.externalId) &&
                            isRicherMerchantSource(effectivePackage)
                        if (canEnrich) {
                            val enriched = computeEnrichment(
                                type = type,
                                existingNote = crossTxShort.note,
                                existingCategoryId = crossTxShort.categoryId,
                                incomingNote = normNote,
                                incomingCategoryId = suggestedCategoryId,
                            )
                            if (enriched.improved && enriched.categoryId != null) {
                                val enrichedCategory = categoryDao.getById(enriched.categoryId)
                                val updatedFixed = if (enriched.categoryId != crossTxShort.categoryId && enrichedCategory != null) {
                                    enrichedCategory.isPeriodicFixedDefault
                                } else {
                                    crossTxShort.isPeriodicFixed
                                }
                                transactionDao.update(
                                    crossTxShort.copy(
                                        note = enriched.note,
                                        categoryId = enriched.categoryId,
                                        isPeriodicFixed = updatedFixed,
                                        updatedAt = now,
                                    ),
                                )
                                insertDedupTombstone(
                                    externalId = externalId,
                                    fingerprint = fingerprint,
                                    effectivePackage = effectivePackage,
                                    sourceAppLabel = sourceAppLabel,
                                    amountCents = amountCents,
                                    type = type,
                                    occurredAt = occurredAt,
                                    capturedAt = now,
                                    parseEngine = parseEngine,
                                    tombstoneHint = tombstoneHint,
                                )
                                return@withTransaction IngestCaptureResult.EnrichedExistingTransaction(
                                    transactionId = crossTxShort.id,
                                    sourceAppLabel = sourceAppLabel,
                                    amountCents = crossTxShort.amountCents,
                                    type = type,
                                    categoryName = enrichedCategory?.name,
                                    note = enriched.note,
                                )
                            }
                        }
                    }
                    insertDedupTombstone(
                        externalId = externalId,
                        fingerprint = fingerprint,
                        effectivePackage = effectivePackage,
                        sourceAppLabel = sourceAppLabel,
                        amountCents = amountCents,
                        type = type,
                        occurredAt = occurredAt,
                        capturedAt = now,
                        parseEngine = parseEngine,
                        tombstoneHint = tombstoneHint,
                    )
                    IngestCaptureResult.DroppedCrossSourceDuplicate
                }

                is IncomingNotificationDecision.StageSuspectedDuplicate -> {
                    val entity = PendingCaptureEntity(
                        externalId = externalId,
                        contentFingerprint = fingerprint,
                        sourceAppPackage = effectivePackage,
                        sourceAppLabel = sourceAppLabel,
                        captureSource = TransactionSource.AUTO_NOTIFICATION.dbValue,
                        amountCents = amountCents,
                        type = type.dbValue,
                        suggestedCategoryId = suggestedCategoryId,
                        note = normNote,
                        rawTitle = normTitle,
                        rawContent = normContent,
                        occurredAt = occurredAt,
                        capturedAt = now,
                        parseEngine = parseEngine,
                        isSuspectedDuplicate = true,
                        duplicateHint = decision.hint,
                        status = PendingCaptureEntity.STATUS_PENDING,
                    )
                    val id = pendingCaptureDao.insert(entity)
                    IngestCaptureResult.Created(entity.copy(id = id))
                }

                IncomingNotificationDecision.StageClean -> {
                    val entity = PendingCaptureEntity(
                        externalId = externalId,
                        contentFingerprint = fingerprint,
                        sourceAppPackage = effectivePackage,
                        sourceAppLabel = sourceAppLabel,
                        captureSource = TransactionSource.AUTO_NOTIFICATION.dbValue,
                        amountCents = amountCents,
                        type = type.dbValue,
                        suggestedCategoryId = suggestedCategoryId,
                        note = normNote,
                        rawTitle = normTitle,
                        rawContent = normContent,
                        occurredAt = occurredAt,
                        capturedAt = now,
                        parseEngine = parseEngine,
                        isSuspectedDuplicate = false,
                        duplicateHint = null,
                        status = PendingCaptureEntity.STATUS_PENDING,
                    )
                    val id = pendingCaptureDao.insert(entity)
                    IngestCaptureResult.Created(entity.copy(id = id))
                }
            }
        }
        if (result is IngestCaptureResult.EnrichedExistingTransaction) {
            onLedgerChanged()
        }
        result
    }

    suspend fun ingestDeepLink(parsed: ParsedDeepLinkRecord): IngestCaptureResult = mutex.withLock {
        val now = clock.millis()
        val fingerprint = computeFingerprint(
            DEEPLINK_SOURCE_PACKAGE,
            parsed.sourceLabel,
            "${parsed.type.dbValue}|${parsed.amountCents}|${parsed.note}|${parsed.occurredAt}",
        )
        val externalId = if (!parsed.explicitExternalId.isNullOrBlank()) {
            "deeplink:${parsed.explicitExternalId}"
        } else {
            "deeplink:${fingerprint.take(16)}:$now"
        }

        database.withTransaction {
            pendingCaptureDao.deleteTerminalOlderThan(now - TERMINAL_RETENTION_MILLIS)

            if (transactionDao.getEntityByExternalId(externalId) != null) {
                return@withTransaction IngestCaptureResult.AlreadyCommitted
            }
            val existing = pendingCaptureDao.getByExternalId(externalId)
            if (existing != null) {
                return@withTransaction when (existing.status) {
                    PendingCaptureEntity.STATUS_PENDING -> IngestCaptureResult.AlreadyPending(existing.id)
                    PendingCaptureEntity.STATUS_CONFIRMED -> IngestCaptureResult.AlreadyCommitted
                    else -> IngestCaptureResult.AlreadyDismissed
                }
            }

            val allTypeCategories = categoryDao.getByTypeOnce(parsed.type.dbValue)
            val categoriesById = allTypeCategories.associateBy { it.id }
            val activeCategories = allTypeCategories.filter { !it.isArchived }
            val suggestedCategory = parsed.categoryName?.let { target ->
                activeCategories.firstOrNull { it.name.equals(target, ignoreCase = true) }
            } ?: activeCategories.firstOrNull { it.name == "其他" }
                ?: activeCategories.firstOrNull()

            val txCandidates = transactionDao.findWithDetailsByTypeAmountAndRange(
                type = parsed.type.dbValue,
                amountCents = parsed.amountCents,
                minOccurredAt = parsed.occurredAt - DuplicateMatcher.STRICT_WINDOW_MILLIS - DuplicateMatcher.MINUTE_TOLERANCE_MILLIS,
                maxOccurredAt = parsed.occurredAt + DuplicateMatcher.STRICT_WINDOW_MILLIS,
            ).map { it.toDedupCandidate() }

            val pendingCandidates = pendingCaptureDao.findPendingByTypeAmountAndRange(
                type = parsed.type.dbValue,
                amountCents = parsed.amountCents,
                minOccurredAt = parsed.occurredAt - DuplicateMatcher.STRICT_WINDOW_MILLIS,
                maxOccurredAt = parsed.occurredAt + DuplicateMatcher.STRICT_WINDOW_MILLIS,
            ).map { it.toDedupCandidate(categoriesById) }

            val decision = DuplicateMatcher.evaluateIncomingDeepLink(
                type = parsed.type,
                amountCents = parsed.amountCents,
                occurredAt = parsed.occurredAt,
                note = parsed.note.trim().take(MAX_NOTE_LENGTH),
                categoryName = suggestedCategory?.name,
                pendingCandidates = pendingCandidates,
                transactionCandidates = txCandidates,
            )

            val isDuplicate = decision is IncomingDeepLinkDecision.StageSuspectedDuplicate
            val duplicateHint = (decision as? IncomingDeepLinkDecision.StageSuspectedDuplicate)?.hint

            val entity = PendingCaptureEntity(
                externalId = externalId,
                contentFingerprint = fingerprint,
                sourceAppPackage = DEEPLINK_SOURCE_PACKAGE,
                sourceAppLabel = parsed.sourceLabel,
                captureSource = TransactionSource.DEEPLINK.dbValue,
                amountCents = parsed.amountCents,
                type = parsed.type.dbValue,
                suggestedCategoryId = suggestedCategory?.id,
                note = parsed.note.trim().take(MAX_NOTE_LENGTH),
                rawTitle = parsed.sourceLabel.take(MAX_RAW_TITLE_LENGTH),
                rawContent = "",
                occurredAt = parsed.occurredAt,
                capturedAt = now,
                parseEngine = PendingCaptureEntity.ENGINE_DEEPLINK,
                isSuspectedDuplicate = isDuplicate,
                duplicateHint = duplicateHint,
                status = PendingCaptureEntity.STATUS_PENDING,
            )
            val id = pendingCaptureDao.insert(entity)
            IngestCaptureResult.Created(entity.copy(id = id))
        }
    }

    suspend fun confirmCapture(
        captureId: Long,
        amountCentsOverride: Long? = null,
        typeOverride: TransactionType? = null,
        categoryIdOverride: Long? = null,
        noteOverride: String? = null,
        occurredAtOverride: Long? = null,
        allowSuspectedDuplicate: Boolean = true,
    ): ConfirmCaptureResult = mutex.withLock {
        val now = clock.millis()
        try {
            database.withTransaction {
                val capture = pendingCaptureDao.getById(captureId)
                    ?: return@withTransaction ConfirmCaptureResult.NotFound

                if (capture.status != PendingCaptureEntity.STATUS_PENDING) {
                    return@withTransaction if (capture.status == PendingCaptureEntity.STATUS_CONFIRMED) {
                        ConfirmCaptureResult.AlreadyCommitted
                    } else {
                        ConfirmCaptureResult.AlreadyHandled
                    }
                }

                if (!allowSuspectedDuplicate && capture.isSuspectedDuplicate) {
                    return@withTransaction ConfirmCaptureResult.RequiresInAppReview
                }

                val finalAmount = amountCentsOverride ?: capture.amountCents
                if (finalAmount !in 1L..AmountExpressionEvaluator.MAX_AMOUNT_CENTS) {
                    return@withTransaction ConfirmCaptureResult.Failed("金额超出有效范围")
                }

                val finalType = typeOverride ?: TransactionType.fromDbValue(capture.type)
                val finalOccurredAt = occurredAtOverride ?: capture.occurredAt
                val finalNote = (noteOverride ?: capture.note).trim().take(MAX_NOTE_LENGTH)

                val candidateCategoryId = categoryIdOverride ?: capture.suggestedCategoryId
                val validCategory = resolveValidCategory(finalType, candidateCategoryId)
                    ?: return@withTransaction ConfirmCaptureResult.Failed("未找到可用分类，请先在设置中添加")

                if (transactionDao.getEntityByExternalId(capture.externalId) != null) {
                    pendingCaptureDao.updateStatus(captureId, PendingCaptureEntity.STATUS_CONFIRMED)
                    return@withTransaction ConfirmCaptureResult.AlreadyCommitted
                }

                val txId = transactionDao.insert(
                    TransactionEntity(
                        amountCents = finalAmount,
                        type = finalType.dbValue,
                        categoryId = validCategory.id,
                        note = finalNote,
                        occurredAt = finalOccurredAt,
                        createdAt = now,
                        updatedAt = now,
                        source = capture.captureSource,
                        rawContent = capture.rawContent.takeIf { it.isNotBlank() },
                        externalId = capture.externalId,
                        isPeriodicFixed = validCategory.isPeriodicFixedDefault,
                    ),
                )
                pendingCaptureDao.updateStatus(captureId, PendingCaptureEntity.STATUS_CONFIRMED)

                val yearMonth = YearMonth.from(Instant.ofEpochMilli(finalOccurredAt).atZone(zoneId))
                ConfirmCaptureResult.Confirmed(
                    transactionId = txId,
                    yearMonth = yearMonth,
                    sourceAppLabel = capture.sourceAppLabel,
                    amountCents = finalAmount,
                    type = finalType,
                    categoryName = validCategory.name,
                    note = finalNote,
                )
            }.also { result ->
                if (result is ConfirmCaptureResult.Confirmed) {
                    onLedgerChanged()
                }
            }
        } catch (e: SQLiteConstraintException) {
            // Re-check idempotency so a concurrent externalId race never leaves a zombie PENDING row
            val capture = pendingCaptureDao.getById(captureId)
            if (capture != null && transactionDao.getEntityByExternalId(capture.externalId) != null) {
                pendingCaptureDao.updateStatus(captureId, PendingCaptureEntity.STATUS_CONFIRMED)
                ConfirmCaptureResult.AlreadyCommitted
            } else {
                ConfirmCaptureResult.Failed("保存失败：${e.message ?: "数据库约束冲突"}")
            }
        }
    }

    suspend fun dismissCapture(captureId: Long): Boolean = mutex.withLock {
        database.withTransaction {
            val capture = pendingCaptureDao.getById(captureId) ?: return@withTransaction false
            if (capture.status != PendingCaptureEntity.STATUS_PENDING) return@withTransaction false
            pendingCaptureDao.updateStatus(captureId, PendingCaptureEntity.STATUS_DISMISSED) > 0
        }
    }

    /**
     * Merges a suspected duplicate pending capture into an existing committed transaction
     * (enriching note and generic category when appropriate) and marks the capture DISMISSED.
     */
    suspend fun mergePendingIntoExistingTransaction(
        captureId: Long,
        targetTransactionId: Long,
    ): MergePendingResult = mutex.withLock {
        val now = clock.millis()
        val result = database.withTransaction {
            val capture = pendingCaptureDao.getById(captureId)
                ?: return@withTransaction MergePendingResult.CaptureNotPending
            if (capture.status != PendingCaptureEntity.STATUS_PENDING) {
                return@withTransaction MergePendingResult.CaptureNotPending
            }

            val existing = transactionDao.getEntityById(targetTransactionId)
                ?: return@withTransaction MergePendingResult.TargetTransactionMissing
            val existingType = TransactionType.fromDbValue(existing.type)

            val enriched = computeEnrichment(
                type = existingType,
                existingNote = existing.note,
                existingCategoryId = existing.categoryId,
                incomingNote = capture.note.trim().take(MAX_NOTE_LENGTH),
                incomingCategoryId = capture.suggestedCategoryId,
                allowLongerNoteUpgrade = true,
            )

            val targetCategoryId = enriched.categoryId ?: existing.categoryId
            val targetCategory = categoryDao.getById(targetCategoryId)
                ?: return@withTransaction MergePendingResult.Failed("原记录分类不可用")
            val updatedFixed = if (targetCategory.id != existing.categoryId) {
                targetCategory.isPeriodicFixedDefault
            } else {
                existing.isPeriodicFixed
            }

            if (enriched.improved) {
                transactionDao.update(
                    existing.copy(
                        note = enriched.note,
                        categoryId = targetCategory.id,
                        isPeriodicFixed = updatedFixed,
                        updatedAt = now,
                    ),
                )
            }
            pendingCaptureDao.updateStatus(captureId, PendingCaptureEntity.STATUS_DISMISSED)

            MergePendingResult.Merged(
                transactionId = existing.id,
                yearMonth = YearMonth.from(Instant.ofEpochMilli(existing.occurredAt).atZone(zoneId)),
                categoryName = targetCategory.name,
                note = enriched.note,
            )
        }
        if (result is MergePendingResult.Merged) {
            onLedgerChanged()
        }
        result
    }

    /**
     * Atomically checks 3-minute semantic-aware deduplication under the same [mutex] as
     * [ingestNotification]:
     * - If an existing committed transaction matches without conflict, stages in `pending_captures`.
     * - If only pending capture(s) match without conflict, commits directly and dismisses the
     *   matched pending capture so the user never deals with two duplicate items.
     */
    suspend fun commitOrStageQuickReply(
        amountCents: Long,
        type: TransactionType,
        categoryId: Long?,
        note: String,
        occurredAt: Long,
        source: TransactionSource,
        parseEngine: String,
        rawContent: String,
    ): QuickReplyCommitResult = mutex.withLock {
        if (amountCents !in 1L..AmountExpressionEvaluator.MAX_AMOUNT_CENTS) {
            return@withLock QuickReplyCommitResult.Failed("金额超出有效范围")
        }
        val now = clock.millis()
        val normContent = rawContent.trim().take(MAX_RAW_CONTENT_LENGTH)
        val normNote = note.trim().take(MAX_NOTE_LENGTH)
        val fingerprint = computeFingerprint(SOURCE_PACKAGE_QUICK_REPLY, "", "$normContent|$type|$amountCents")

        val outcome = database.withTransaction {
            pendingCaptureDao.deleteTerminalOlderThan(now - TERMINAL_RETENTION_MILLIS)

            val resolvedCategory = resolveValidCategory(type, categoryId)
                ?: return@withTransaction QuickReplyCommitResult.Failed("未找到可用的记账分类")
            val categoriesById = categoryDao.getByTypeOnce(type.dbValue).associateBy { it.id }

            val txCandidates = transactionDao.findWithDetailsByTypeAmountAndRange(
                type = type.dbValue,
                amountCents = amountCents,
                minOccurredAt = occurredAt - DuplicateMatcher.STRICT_WINDOW_MILLIS - DuplicateMatcher.MINUTE_TOLERANCE_MILLIS,
                maxOccurredAt = occurredAt + DuplicateMatcher.STRICT_WINDOW_MILLIS,
            ).map { it.toDedupCandidate() }

            val pendingCandidates = pendingCaptureDao.findPendingByTypeAmountAndRange(
                type = type.dbValue,
                amountCents = amountCents,
                minOccurredAt = occurredAt - DuplicateMatcher.STRICT_WINDOW_MILLIS,
                maxOccurredAt = occurredAt + DuplicateMatcher.STRICT_WINDOW_MILLIS,
            ).map { it.toDedupCandidate(categoriesById) }

            val uniqueSuffix = UUID.randomUUID().toString().take(8)
            val externalId = "$QUICK_REPLY_EXTERNAL_ID_PREFIX${fingerprint.take(16)}:$now:$uniqueSuffix"

            when (
                val decision = DuplicateMatcher.evaluateIncomingQuickReply(
                    type = type,
                    amountCents = amountCents,
                    occurredAt = occurredAt,
                    note = normNote,
                    categoryName = resolvedCategory.name,
                    pendingCandidates = pendingCandidates,
                    transactionCandidates = txCandidates,
                )
            ) {
                is IncomingQuickReplyDecision.StageSuspectedAgainstTransaction -> {
                    val entity = PendingCaptureEntity(
                        externalId = externalId,
                        contentFingerprint = fingerprint,
                        sourceAppPackage = SOURCE_PACKAGE_QUICK_REPLY,
                        sourceAppLabel = QUICK_REPLY_SOURCE_LABEL,
                        captureSource = source.dbValue,
                        amountCents = amountCents,
                        type = type.dbValue,
                        suggestedCategoryId = resolvedCategory.id,
                        note = normNote,
                        rawTitle = "",
                        rawContent = normContent,
                        occurredAt = occurredAt,
                        capturedAt = now,
                        status = PendingCaptureEntity.STATUS_PENDING,
                        parseEngine = parseEngine,
                        isSuspectedDuplicate = true,
                        duplicateHint = decision.hint,
                    )
                    val id = pendingCaptureDao.insert(entity)
                    QuickReplyCommitResult.StagedDuplicate(entity.copy(id = id))
                }

                is IncomingQuickReplyDecision.CommitAndDismissPending -> {
                    val txId = transactionDao.insert(
                        TransactionEntity(
                            amountCents = amountCents,
                            type = type.dbValue,
                            categoryId = resolvedCategory.id,
                            note = normNote,
                            occurredAt = occurredAt,
                            createdAt = now,
                            updatedAt = now,
                            source = source.dbValue,
                            rawContent = null,
                            externalId = externalId,
                            isPeriodicFixed = resolvedCategory.isPeriodicFixedDefault,
                        ),
                    )
                    val actuallyDismissed = mutableListOf<Long>()
                    for (pendingId in decision.pendingIds) {
                        val row = pendingCaptureDao.getById(pendingId)
                        if (row != null && row.status == PendingCaptureEntity.STATUS_PENDING) {
                            if (pendingCaptureDao.updateStatus(pendingId, PendingCaptureEntity.STATUS_DISMISSED) > 0) {
                                actuallyDismissed.add(pendingId)
                            }
                        }
                    }
                    QuickReplyCommitResult.Committed(
                        transactionId = txId,
                        amountCents = amountCents,
                        type = type,
                        categoryName = resolvedCategory.name,
                        note = normNote,
                        dismissedPendingIds = actuallyDismissed,
                    )
                }

                IncomingQuickReplyDecision.CommitClean -> {
                    val txId = transactionDao.insert(
                        TransactionEntity(
                            amountCents = amountCents,
                            type = type.dbValue,
                            categoryId = resolvedCategory.id,
                            note = normNote,
                            occurredAt = occurredAt,
                            createdAt = now,
                            updatedAt = now,
                            source = source.dbValue,
                            rawContent = null,
                            externalId = externalId,
                            isPeriodicFixed = resolvedCategory.isPeriodicFixedDefault,
                        ),
                    )
                    QuickReplyCommitResult.Committed(
                        transactionId = txId,
                        amountCents = amountCents,
                        type = type,
                        categoryName = resolvedCategory.name,
                        note = normNote,
                    )
                }
            }
        }
        if (outcome is QuickReplyCommitResult.Committed) {
            onLedgerChanged()
        }
        outcome
    }

    /**
     * Stages multi-draft AI quick-reply results into `pending_captures` for explicit review
     * instead of silently bulk-committing multiple records from a notification reply.
     */
    suspend fun stageQuickReplyDrafts(
        drafts: List<QuickReplyDraftInput>,
    ): List<PendingCaptureEntity> = mutex.withLock {
        if (drafts.isEmpty()) return@withLock emptyList()
        val now = clock.millis()
        database.withTransaction {
            val categoryCache = mutableMapOf<String, Map<Long, CategoryEntity>>()
            drafts.mapIndexedNotNull { index, draft ->
                if (draft.amountCents !in 1L..AmountExpressionEvaluator.MAX_AMOUNT_CENTS) {
                    return@mapIndexedNotNull null
                }
                val resolvedCategory = resolveValidCategory(draft.type, draft.categoryId)
                    ?: return@mapIndexedNotNull null
                val categoriesById = categoryCache.getOrPut(draft.type.dbValue) {
                    categoryDao.getByTypeOnce(draft.type.dbValue).associateBy { it.id }
                }

                val normContent = draft.rawContent.trim().take(MAX_RAW_CONTENT_LENGTH)
                val normNote = draft.note.trim().take(MAX_NOTE_LENGTH)
                val fingerprint = computeFingerprint(
                    SOURCE_PACKAGE_QUICK_REPLY,
                    "multi:$index",
                    "$normContent|${draft.type}|${draft.amountCents}",
                )
                val uniqueSuffix = UUID.randomUUID().toString().take(8)
                val externalId = "$QUICK_REPLY_EXTERNAL_ID_PREFIX${fingerprint.take(16)}:$now:$index:$uniqueSuffix"

                val txCandidates = transactionDao.findWithDetailsByTypeAmountAndRange(
                    type = draft.type.dbValue,
                    amountCents = draft.amountCents,
                    minOccurredAt = draft.occurredAt - DuplicateMatcher.STRICT_WINDOW_MILLIS - DuplicateMatcher.MINUTE_TOLERANCE_MILLIS,
                    maxOccurredAt = draft.occurredAt + DuplicateMatcher.STRICT_WINDOW_MILLIS,
                ).map { it.toDedupCandidate() }

                val pendingCandidates = pendingCaptureDao.findPendingByTypeAmountAndRange(
                    type = draft.type.dbValue,
                    amountCents = draft.amountCents,
                    minOccurredAt = draft.occurredAt - DuplicateMatcher.STRICT_WINDOW_MILLIS,
                    maxOccurredAt = draft.occurredAt + DuplicateMatcher.STRICT_WINDOW_MILLIS,
                ).map { it.toDedupCandidate(categoriesById) }

                val decision = DuplicateMatcher.evaluateIncomingQuickReply(
                    type = draft.type,
                    amountCents = draft.amountCents,
                    occurredAt = draft.occurredAt,
                    note = normNote,
                    categoryName = resolvedCategory.name,
                    pendingCandidates = pendingCandidates,
                    transactionCandidates = txCandidates,
                )

                val (hasDup, dupHint) = when (decision) {
                    is IncomingQuickReplyDecision.StageSuspectedAgainstTransaction -> true to decision.hint
                    is IncomingQuickReplyDecision.CommitAndDismissPending -> {
                        val target = pendingCandidates.firstOrNull { it.id == decision.pendingIds.firstOrNull() }
                        val hint = if (target != null) {
                            "3 分钟内与「${target.sourceAppLabel}」待确认记录同金额，请核对"
                        } else {
                            "3 分钟内已有同金额待确认记录，请核对"
                        }
                        true to hint
                    }
                    IncomingQuickReplyDecision.CommitClean -> false to null
                }

                val entity = PendingCaptureEntity(
                    externalId = externalId,
                    contentFingerprint = fingerprint,
                    sourceAppPackage = SOURCE_PACKAGE_QUICK_REPLY,
                    sourceAppLabel = QUICK_REPLY_SOURCE_LABEL,
                    captureSource = draft.source.dbValue,
                    amountCents = draft.amountCents,
                    type = draft.type.dbValue,
                    suggestedCategoryId = resolvedCategory.id,
                    note = normNote,
                    rawTitle = "",
                    rawContent = normContent,
                    occurredAt = draft.occurredAt,
                    capturedAt = now,
                    status = PendingCaptureEntity.STATUS_PENDING,
                    parseEngine = draft.parseEngine,
                    isSuspectedDuplicate = hasDup,
                    duplicateHint = dupHint,
                )
                val id = pendingCaptureDao.insert(entity)
                entity.copy(id = id)
            }
        }
    }

    /**
     * Read-only duplicate & pending-reconciliation scan for AI screenshot/text drafts or manual quick-record.
     * Uses batch 1-to-1 greedy claiming so multi-draft screenshots handle repeated amounts accurately.
     */
    suspend fun findMatchesForDrafts(
        queries: List<ReconcileDraftQuery>,
    ): Map<String, DraftDuplicateMatch> {
        if (queries.isEmpty()) return emptyMap()
        val now = clock.millis()
        val today = Instant.ofEpochMilli(now).atZone(zoneId).toLocalDate()

        val categoriesById = categoryDao.getAllOnce().associateBy { it.id }

        // Group queries by (type, amountCents) to coalesce DB scans
        val rangeByKey = mutableMapOf<Pair<String, Long>, Pair<Long, Long>>()
        val matcherInputs = queries.map { q ->
            val window = queryRangeForDraft(q)
            val groupKey = q.type.dbValue to q.amountCents
            val existingRange = rangeByKey[groupKey]
            rangeByKey[groupKey] = if (existingRange == null) {
                window.first to window.last
            } else {
                minOf(existingRange.first, window.first) to maxOf(existingRange.second, window.last)
            }
            DedupDraftInput(
                key = q.key,
                type = q.type,
                amountCents = q.amountCents,
                occurredAt = q.occurredAt,
                timePrecision = q.timePrecision,
                categoryName = q.categoryName,
                note = q.note,
                source = q.source,
                isToday = q.localDate == today,
                referenceNowMillis = now,
                hasTags = q.hasTags,
                dateWindowMillis = if (q.timePrecision == DedupTimePrecision.DATE_ONLY) window else null,
            )
        }

        val txById = LinkedHashMap<Long, DedupTransactionCandidate>()
        val pendingById = LinkedHashMap<Long, DedupPendingCandidate>()

        for ((groupKey, range) in rangeByKey) {
            val (typeDb, amountCents) = groupKey
            val txs = transactionDao.findWithDetailsByTypeAmountAndRange(
                type = typeDb,
                amountCents = amountCents,
                minOccurredAt = range.first,
                maxOccurredAt = range.second,
            )
            txs.forEach { txById[it.transaction.id] = it.toDedupCandidate() }

            val pendings = pendingCaptureDao.findPendingByTypeAmountAndRange(
                type = typeDb,
                amountCents = amountCents,
                minOccurredAt = range.first,
                maxOccurredAt = range.second,
            )
            pendings.forEach { pendingById[it.id] = it.toDedupCandidate(categoriesById) }
        }

        return DuplicateMatcher.matchDraftBatch(
            drafts = matcherInputs,
            transactionCandidates = txById.values.toList(),
            pendingCandidates = pendingById.values.toList(),
        )
    }

    /**
     * Atomically commits reconciled drafts (CREATE_NEW / UPDATE_EXISTING / SKIP) under the same [mutex]
     * as notification ingestion, automatically dismissing matched `PENDING` captures in the same transaction.
     */
    suspend fun commitReconciledDrafts(
        actions: List<ReconcileDraftAction>,
    ): ReconcileCommitResult {
        if (actions.isEmpty()) {
            return ReconcileCommitResult.Failure("没有可处理的草稿")
        }
        val activeActions = actions.filter { it.resolution != DraftDuplicateResolution.SKIP }
        val skippedCount = actions.size - activeActions.size
        if (activeActions.isEmpty()) {
            return ReconcileCommitResult.Success(
                ReconcileCommitSummary(
                    createdCount = 0,
                    updatedCount = 0,
                    skippedCount = skippedCount,
                    dismissedPendingIds = emptyList(),
                    createdTransactionIds = emptyList(),
                    updatedTransactionIds = emptyList(),
                    latestMonth = null,
                ),
            )
        }

        // Prevent two drafts in the same batch from updating the same existing transaction
        val updateTargets = activeActions
            .filter { it.resolution == DraftDuplicateResolution.UPDATE_EXISTING }
            .mapNotNull { it.targetTransactionId }
        if (updateTargets.size != updateTargets.distinct().size) {
            return ReconcileCommitResult.Failure("多笔草稿不能同时更新同一条账本记录，请调整后再试")
        }

        return mutex.withLock {
            val now = clock.millis()
            val today = Instant.ofEpochMilli(now).atZone(zoneId).toLocalDate()
            try {
                val summary = database.withTransaction {
                    val categoriesById = categoryDao.getAllOnce().associateBy { it.id }
                    val createdIds = mutableListOf<Long>()
                    val updatedIds = mutableListOf<Long>()
                    val dismissedPendingIds = mutableListOf<Long>()
                    val dismissedPendingSet = mutableSetOf<Long>()
                    var latestOccurredAt: Long? = null

                    for ((idx, action) in activeActions.withIndex()) {
                        if (action.amountCents !in 1L..AmountExpressionEvaluator.MAX_AMOUNT_CENTS) {
                            throw ReconcileRollbackException("第 ${idx + 1} 笔金额无效")
                        }
                        val category = categoryDao.getById(action.categoryId)
                            ?: throw ReconcileRollbackException("第 ${idx + 1} 笔所选分类不存在")
                        if (category.type != action.type.dbValue) {
                            throw ReconcileRollbackException("第 ${idx + 1} 笔分类与收支类型不匹配")
                        }

                        val normNote = action.note.trim().take(MAX_NOTE_LENGTH)

                        when (action.resolution) {
                            DraftDuplicateResolution.CREATE_NEW -> {
                                if (category.isArchived) {
                                    throw ReconcileRollbackException("第 ${idx + 1} 笔所选分类已归档，请改选其他分类")
                                }
                                val normalizedRawContent = if (action.source == TransactionSource.AI_IMAGE) {
                                    null
                                } else {
                                    action.rawContent
                                }
                                val txId = transactionDao.insert(
                                    TransactionEntity(
                                        amountCents = action.amountCents,
                                        type = action.type.dbValue,
                                        categoryId = category.id,
                                        note = normNote,
                                        occurredAt = action.occurredAt,
                                        createdAt = now,
                                        updatedAt = now,
                                        source = action.source.dbValue,
                                        rawContent = normalizedRawContent,
                                        externalId = null,
                                        isPeriodicFixed = action.isPeriodicFixed ?: category.isPeriodicFixedDefault,
                                    ),
                                )
                                replaceTagsInTransaction(txId, action.tagIds)
                                createdIds.add(txId)
                                latestOccurredAt = maxOfNullable(latestOccurredAt, action.occurredAt)
                            }

                            DraftDuplicateResolution.UPDATE_EXISTING -> {
                                val targetId = action.targetTransactionId
                                    ?: throw ReconcileRollbackException("第 ${idx + 1} 笔缺少待更新的原记录")
                                val existing = transactionDao.getEntityById(targetId)
                                    ?: throw ReconcileRollbackException("目标账本记录已被删除，请重新核对")
                                if (category.isArchived && category.id != existing.categoryId) {
                                    throw ReconcileRollbackException("第 ${idx + 1} 笔所选分类已归档，请改选其他分类")
                                }
                                val finalNote = normNote.ifBlank { existing.note }
                                val finalPeriodicFixed = action.isPeriodicFixed
                                    ?: if (category.id != existing.categoryId) {
                                        category.isPeriodicFixedDefault
                                    } else {
                                        existing.isPeriodicFixed
                                    }
                                // Preserve existing externalId so original notification replay stays idempotent
                                transactionDao.update(
                                    existing.copy(
                                        amountCents = action.amountCents,
                                        type = action.type.dbValue,
                                        categoryId = category.id,
                                        note = finalNote,
                                        updatedAt = now,
                                        isPeriodicFixed = finalPeriodicFixed,
                                    ),
                                )
                                // Union existing tags with incoming tags so user's prior tags are preserved
                                val existingTagIds = transactionDao.getTagIdsByTransactionId(existing.id).toSet()
                                val mergedTagIds = existingTagIds + action.tagIds
                                if (mergedTagIds != existingTagIds) {
                                    replaceTagsInTransaction(existing.id, mergedTagIds)
                                }
                                updatedIds.add(existing.id)
                                latestOccurredAt = maxOfNullable(latestOccurredAt, existing.occurredAt)
                            }

                            DraftDuplicateResolution.SKIP -> Unit
                        }

                        // Dismiss explicit matchedPendingId or fallback-scan 1 high-confidence pending item in-tx
                        val dismissedId = reconcilePendingForActionInTransaction(
                            action = action,
                            categoryName = category.name,
                            categoriesById = categoriesById,
                            alreadyDismissed = dismissedPendingSet,
                            now = now,
                            today = today,
                        )
                        if (dismissedId != null) {
                            dismissedPendingSet.add(dismissedId)
                            dismissedPendingIds.add(dismissedId)
                        }
                    }

                    ReconcileCommitSummary(
                        createdCount = createdIds.size,
                        updatedCount = updatedIds.size,
                        skippedCount = skippedCount,
                        dismissedPendingIds = dismissedPendingIds,
                        createdTransactionIds = createdIds,
                        updatedTransactionIds = updatedIds,
                        latestMonth = latestOccurredAt?.let {
                            YearMonth.from(Instant.ofEpochMilli(it).atZone(zoneId))
                        },
                    )
                }

                if (summary.totalMutatedCount > 0) {
                    onLedgerChanged()
                }
                ReconcileCommitResult.Success(summary)
            } catch (e: ReconcileRollbackException) {
                ReconcileCommitResult.Failure(e.userReason)
            } catch (e: SQLiteConstraintException) {
                ReconcileCommitResult.Failure("保存失败：${e.message ?: "数据库约束冲突"}")
            }
        }
    }

    /**
     * Resolves concrete conflict details for suspected-duplicate pending captures so the
     * Pending Capture inbox can display side-by-side comparison and a one-tap merge button.
     */
    suspend fun resolveConflictsForPendingCaptures(
        captures: List<PendingCaptureEntity>,
    ): Map<Long, PendingConflictInfo> {
        val suspected = captures.filter { it.isSuspectedDuplicate }
        if (suspected.isEmpty()) return emptyMap()

        val categoriesById = categoryDao.getAllOnce().associateBy { it.id }
        val result = LinkedHashMap<Long, PendingConflictInfo>()

        for (capture in suspected) {
            val type = runCatching { TransactionType.fromDbValue(capture.type) }.getOrNull() ?: continue
            val captureCatName = capture.suggestedCategoryId?.let { categoriesById[it]?.name }
            val isCaptureBank = capture.sourceAppPackage in PaymentSourceRegistry.BANK_AND_SMS_PACKAGES
            val incomingInterval = capture.occurredAt..capture.occurredAt

            val txCandidates = transactionDao.findWithDetailsByTypeAmountAndRange(
                type = capture.type,
                amountCents = capture.amountCents,
                minOccurredAt = capture.occurredAt - DuplicateMatcher.STRICT_WINDOW_MILLIS - DuplicateMatcher.MINUTE_TOLERANCE_MILLIS,
                maxOccurredAt = capture.occurredAt + DuplicateMatcher.STRICT_WINDOW_MILLIS,
            ).map { it.toDedupCandidate() }

            val bestTx = txCandidates
                .mapNotNull { tx ->
                    val dist = DuplicateMatcher.intervalDistanceMillis(
                        incomingInterval,
                        DuplicateMatcher.transactionTimeInterval(tx),
                    )
                    if (dist > DuplicateMatcher.STRICT_WINDOW_MILLIS) return@mapNotNull null
                    val relation = DuplicateMatcher.evaluateSemanticRelation(
                        noteA = capture.note,
                        categoryA = captureCatName,
                        isBankA = isCaptureBank,
                        noteB = tx.note,
                        categoryB = tx.categoryName,
                        isBankB = tx.isBankAutoSource,
                    )
                    if (relation == SemanticRelation.CONFLICT_DISTINCT) return@mapNotNull null
                    Triple(tx, dist, relation)
                }
                .sortedWith(compareBy({ it.third != SemanticRelation.STRONG_MATCH }, { it.second }))
                .firstOrNull()
                ?.first

            if (bestTx != null) {
                result[capture.id] = PendingConflictInfo(
                    isCommittedTransaction = true,
                    targetTransactionId = bestTx.id,
                    sourceLabel = bestTx.sourceLabel,
                    amountCents = bestTx.amountCents,
                    type = bestTx.type,
                    categoryName = bestTx.categoryName,
                    note = bestTx.note,
                    occurredAt = bestTx.occurredAt,
                    canMergeIntoTarget = true,
                )
                continue
            }

            val otherPending = pendingCaptureDao.findPendingByTypeAmountAndRange(
                type = capture.type,
                amountCents = capture.amountCents,
                minOccurredAt = capture.occurredAt - DuplicateMatcher.STRICT_WINDOW_MILLIS,
                maxOccurredAt = capture.occurredAt + DuplicateMatcher.STRICT_WINDOW_MILLIS,
            ).filter { it.id != capture.id }
                .map { it.toDedupCandidate(categoriesById) }

            val bestPending = otherPending
                .mapNotNull { other ->
                    val dist = abs(capture.occurredAt - other.occurredAt)
                    if (dist > DuplicateMatcher.STRICT_WINDOW_MILLIS) return@mapNotNull null
                    val relation = DuplicateMatcher.evaluateSemanticRelation(
                        noteA = capture.note,
                        categoryA = captureCatName,
                        isBankA = isCaptureBank,
                        noteB = other.note,
                        categoryB = other.categoryName,
                        isBankB = other.isBankAutoSource,
                    )
                    if (relation == SemanticRelation.CONFLICT_DISTINCT) return@mapNotNull null
                    Triple(other, dist, relation)
                }
                .sortedWith(compareBy({ it.third != SemanticRelation.STRONG_MATCH }, { it.second }))
                .firstOrNull()
                ?.first

            if (bestPending != null) {
                result[capture.id] = PendingConflictInfo(
                    isCommittedTransaction = false,
                    targetPendingId = bestPending.id,
                    sourceLabel = "${bestPending.sourceAppLabel}（待确认）",
                    amountCents = bestPending.amountCents,
                    type = bestPending.type,
                    categoryName = bestPending.categoryName ?: "未分类",
                    note = bestPending.note,
                    occurredAt = bestPending.occurredAt,
                    canMergeIntoTarget = false,
                )
            }
        }
        return result
    }

    /**
     * Deletes an auto-committed transaction triggered via notification `撤销` action.
     * Allows `AUTO_NOTIFICATION` records and user-initiated `quick_reply:` notification records;
     * strictly refuses regular manual/AI records.
     */
    suspend fun undoAutoCommittedTransaction(transactionId: Long): Boolean = mutex.withLock {
        val deleted = database.withTransaction {
            val tx = transactionDao.getEntityById(transactionId) ?: return@withTransaction false
            val isAutoNotification = tx.source == TransactionSource.AUTO_NOTIFICATION.dbValue
            val isQuickReply = tx.externalId?.startsWith(QUICK_REPLY_EXTERNAL_ID_PREFIX) == true
            if (!isAutoNotification && !isQuickReply) {
                return@withTransaction false
            }
            val removed = transactionDao.deleteById(transactionId) > 0
            if (removed && tx.externalId != null) {
                pendingCaptureDao.getByExternalId(tx.externalId)?.let { linked ->
                    pendingCaptureDao.updateStatus(linked.id, PendingCaptureEntity.STATUS_DISMISSED)
                }
            }
            removed
        }
        if (deleted) {
            onLedgerChanged()
        }
        deleted
    }

    suspend fun confirmAllNonDuplicatePending(): BatchConfirmResult {
        val pendingList = pendingCaptureDao.getPendingOnce()
        var confirmed = 0
        var skippedDuplicates = 0
        var failed = 0
        var latestMonth: YearMonth? = null
        val confirmedIds = mutableListOf<Long>()

        for (item in pendingList) {
            if (item.isSuspectedDuplicate) {
                skippedDuplicates++
                continue
            }
            when (val result = confirmCapture(captureId = item.id, allowSuspectedDuplicate = false)) {
                is ConfirmCaptureResult.Confirmed -> {
                    confirmed++
                    confirmedIds.add(item.id)
                    if (latestMonth == null || result.yearMonth.isAfter(latestMonth)) {
                        latestMonth = result.yearMonth
                    }
                }
                ConfirmCaptureResult.RequiresInAppReview -> skippedDuplicates++
                ConfirmCaptureResult.AlreadyCommitted -> confirmedIds.add(item.id)
                ConfirmCaptureResult.AlreadyHandled -> Unit
                ConfirmCaptureResult.NotFound,
                is ConfirmCaptureResult.Failed,
                -> failed++
            }
        }
        return BatchConfirmResult(
            confirmedCount = confirmed,
            skippedDuplicateCount = skippedDuplicates,
            failedCount = failed,
            latestMonth = latestMonth,
            confirmedIds = confirmedIds,
        )
    }

    private suspend fun reconcilePendingForActionInTransaction(
        action: ReconcileDraftAction,
        categoryName: String,
        categoriesById: Map<Long, CategoryEntity>,
        alreadyDismissed: Set<Long>,
        now: Long,
        today: LocalDate,
    ): Long? {
        val explicitId = action.matchedPendingId
        if (explicitId != null && explicitId !in alreadyDismissed) {
            val row = pendingCaptureDao.getById(explicitId)
            if (row != null &&
                row.status == PendingCaptureEntity.STATUS_PENDING &&
                row.type == action.type.dbValue
            ) {
                if (pendingCaptureDao.updateStatus(explicitId, PendingCaptureEntity.STATUS_DISMISSED) > 0) {
                    return explicitId
                }
            }
        }

        // Fallback in-tx scan to catch pending notifications that arrived between preview & commit
        val range = queryRangeForDraft(
            ReconcileDraftQuery(
                key = action.key,
                type = action.type,
                amountCents = action.amountCents,
                occurredAt = action.occurredAt,
                timePrecision = action.timePrecision,
                localDate = action.localDate,
                categoryName = categoryName,
                note = action.note,
                source = action.source,
                hasTags = action.tagIds.isNotEmpty(),
            ),
        )
        val pendingCandidates = pendingCaptureDao.findPendingByTypeAmountAndRange(
            type = action.type.dbValue,
            amountCents = action.amountCents,
            minOccurredAt = range.first,
            maxOccurredAt = range.last,
        ).filter { it.id !in alreadyDismissed }
            .map { it.toDedupCandidate(categoriesById) }

        if (pendingCandidates.isEmpty()) return null

        val draftInput = DedupDraftInput(
            key = action.key,
            type = action.type,
            amountCents = action.amountCents,
            occurredAt = action.occurredAt,
            timePrecision = action.timePrecision,
            categoryName = categoryName,
            note = action.note,
            source = action.source,
            isToday = action.localDate == today,
            referenceNowMillis = now,
            hasTags = action.tagIds.isNotEmpty(),
            dateWindowMillis = if (action.timePrecision == DedupTimePrecision.DATE_ONLY) range else null,
        )
        val match = DuplicateMatcher.matchDraftBatch(
            drafts = listOf(draftInput),
            transactionCandidates = emptyList(),
            pendingCandidates = pendingCandidates,
        )[action.key]

        val matchedPending = match?.matchedPending ?: return null
        if (match.confidence != DuplicateConfidence.HIGH) return null
        return if (pendingCaptureDao.updateStatus(matchedPending.id, PendingCaptureEntity.STATUS_DISMISSED) > 0) {
            matchedPending.id
        } else {
            null
        }
    }

    private suspend fun replaceTagsInTransaction(
        transactionId: Long,
        tagIds: Set<Long>,
    ) {
        transactionDao.deleteTransactionTags(transactionId)
        if (tagIds.isEmpty()) return
        val existingIds = tagDao.getExistingIds(tagIds.toList())
        if (existingIds.isEmpty()) return
        transactionDao.insertTransactionTags(
            existingIds.map { tagId ->
                TransactionTagEntity(
                    transactionId = transactionId,
                    tagId = tagId,
                )
            },
        )
    }

    private suspend fun loadConsumedTombstones(
        now: Long,
        txIds: List<Long>,
    ): Set<String> {
        if (txIds.isEmpty()) return emptySet()
        val keys = ArrayList<String>(txIds.size * 2)
        for (id in txIds) {
            keys.add(DuplicateMatcher.tombstoneKey(id, DedupSlot.PRIMARY))
            keys.add(DuplicateMatcher.tombstoneKey(id, DedupSlot.BANK_SMS))
        }
        val since = now - TERMINAL_RETENTION_MILLIS
        val consumed = HashSet<String>()
        for (chunk in keys.chunked(MAX_SQLITE_IN_CHUNK)) {
            consumed.addAll(pendingCaptureDao.findConsumedTombstoneKeys(since, chunk))
        }
        return consumed
    }

    private suspend fun insertDedupTombstone(
        externalId: String,
        fingerprint: String,
        effectivePackage: String,
        sourceAppLabel: String,
        amountCents: Long,
        type: TransactionType,
        occurredAt: Long,
        capturedAt: Long,
        parseEngine: String,
        tombstoneHint: String?,
    ) {
        pendingCaptureDao.insert(
            PendingCaptureEntity(
                externalId = externalId,
                contentFingerprint = fingerprint,
                sourceAppPackage = effectivePackage,
                sourceAppLabel = sourceAppLabel,
                captureSource = TransactionSource.AUTO_NOTIFICATION.dbValue,
                amountCents = amountCents,
                type = type.dbValue,
                suggestedCategoryId = null,
                note = "",
                rawTitle = "",
                rawContent = "",
                occurredAt = occurredAt,
                capturedAt = capturedAt,
                parseEngine = parseEngine,
                isSuspectedDuplicate = false,
                duplicateHint = tombstoneHint,
                status = PendingCaptureEntity.STATUS_DISMISSED,
            ),
        )
    }

    private fun queryRangeForDraft(q: ReconcileDraftQuery): LongRange = when (q.timePrecision) {
        DedupTimePrecision.EXACT_SECOND,
        DedupTimePrecision.MINUTE_ONLY,
        -> {
            val pad = DuplicateMatcher.DATE_ONLY_NEAR_WINDOW_MILLIS + DuplicateMatcher.MINUTE_TOLERANCE_MILLIS
            (q.occurredAt - pad)..(q.occurredAt + pad)
        }
        DedupTimePrecision.DATE_ONLY -> {
            val dayStart = q.localDate.atStartOfDay(zoneId).toInstant().toEpochMilli()
            val dayEnd = q.localDate.plusDays(1).atStartOfDay(zoneId).toInstant().toEpochMilli() - 1L
            (dayStart - DuplicateMatcher.DATE_BOUNDARY_PAD_MILLIS)..(dayEnd + DuplicateMatcher.DATE_BOUNDARY_PAD_MILLIS)
        }
    }

    private fun TransactionWithDetails.toDedupCandidate(): DedupTransactionCandidate {
        val tx = transaction
        val txSource = TransactionSource.fromDbValue(tx.source)
        val isBank = txSource == TransactionSource.AUTO_NOTIFICATION && isBankAutoExternalId(tx.externalId)
        return DedupTransactionCandidate(
            id = tx.id,
            type = TransactionType.fromDbValue(tx.type),
            amountCents = tx.amountCents,
            occurredAt = tx.occurredAt,
            source = txSource,
            sourceLabel = sourceDisplayLabel(txSource, tx.externalId),
            categoryId = tx.categoryId,
            categoryName = category.name,
            note = tx.note,
            externalId = tx.externalId,
            isBankAutoSource = isBank,
            isPeriodicFixed = tx.isPeriodicFixed,
            tagIds = tags.map { it.id }.toSet(),
        )
    }

    private fun PendingCaptureEntity.toDedupCandidate(
        categoriesById: Map<Long, CategoryEntity>,
    ): DedupPendingCandidate = DedupPendingCandidate(
        id = id,
        type = TransactionType.fromDbValue(type),
        amountCents = amountCents,
        occurredAt = occurredAt,
        sourceAppPackage = sourceAppPackage,
        sourceAppLabel = sourceAppLabel,
        captureSource = TransactionSource.fromDbValue(captureSource),
        suggestedCategoryId = suggestedCategoryId,
        categoryName = suggestedCategoryId?.let { categoriesById[it]?.name },
        note = note,
        isBankAutoSource = sourceAppPackage in PaymentSourceRegistry.BANK_AND_SMS_PACKAGES,
        isSuspectedDuplicate = isSuspectedDuplicate,
    )

    private fun sourceDisplayLabel(source: TransactionSource, externalId: String?): String = when {
        externalId?.startsWith(QUICK_REPLY_EXTERNAL_ID_PREFIX) == true -> QUICK_REPLY_SOURCE_LABEL
        source == TransactionSource.AUTO_NOTIFICATION && externalId?.startsWith("auto:") == true -> {
            val pkg = externalId.removePrefix("auto:").substringBefore(':')
            PaymentSourceRegistry.displayLabelFor(pkg)
        }
        source == TransactionSource.AUTO_NOTIFICATION -> "自动捕获"
        source == TransactionSource.AI_IMAGE -> "AI 截图"
        source == TransactionSource.AI_TEXT -> "AI 文字"
        source == TransactionSource.DEEPLINK -> "DeepLink"
        else -> "手动记账"
    }

    private data class EnrichmentResult(
        val note: String,
        val categoryId: Long?,
        val improved: Boolean,
    )

    private suspend fun computeEnrichment(
        type: TransactionType,
        existingNote: String,
        existingCategoryId: Long?,
        incomingNote: String,
        incomingCategoryId: Long?,
        allowLongerNoteUpgrade: Boolean = false,
    ): EnrichmentResult {
        var nextNote = existingNote
        var nextCategoryId = existingCategoryId
        var improved = false

        val existingGeneric = DuplicateMatcher.isGenericNote(existingNote)
        val incomingSpecific = incomingNote.isNotBlank() && !DuplicateMatcher.isGenericNote(incomingNote)
        if (incomingSpecific && (
                existingGeneric ||
                    (allowLongerNoteUpgrade &&
                        DuplicateMatcher.extractCoreText(incomingNote).length >
                        DuplicateMatcher.extractCoreText(existingNote).length + 2)
                )
        ) {
            nextNote = incomingNote
            improved = true
        }

        if (incomingCategoryId != null && incomingCategoryId != existingCategoryId) {
            val existingCat = existingCategoryId?.let { categoryDao.getById(it) }
            val incomingCat = categoryDao.getById(incomingCategoryId)
            val existingIsGeneric = existingCat == null || existingCat.name == "其他"
            val incomingIsSpecificValid = incomingCat != null &&
                !incomingCat.isArchived &&
                incomingCat.type == type.dbValue &&
                incomingCat.name != "其他"
            if (existingIsGeneric && incomingIsSpecificValid) {
                nextCategoryId = incomingCat.id
                improved = true
            }
        }

        return EnrichmentResult(
            note = nextNote,
            categoryId = nextCategoryId,
            improved = improved,
        )
    }

    private fun isRicherMerchantSource(effectivePackage: String): Boolean =
        effectivePackage == PaymentSourceRegistry.PKG_WECHAT ||
            effectivePackage == PaymentSourceRegistry.PKG_ALIPAY ||
            effectivePackage == PaymentSourceRegistry.PKG_UNIONPAY ||
            effectivePackage in PaymentSourceRegistry.ECOMMERCE_AND_LIFE_PACKAGES

    private fun isBankAutoExternalId(externalId: String?): Boolean {
        if (externalId.isNullOrBlank() || !externalId.startsWith("auto:")) return false
        val afterPrefix = externalId.removePrefix("auto:")
        val pkg = afterPrefix.substringBefore(':')
        return pkg in PaymentSourceRegistry.BANK_AND_SMS_PACKAGES
    }

    private suspend fun resolveValidCategory(
        type: TransactionType,
        candidateId: Long?,
    ): CategoryEntity? {
        if (candidateId != null) {
            val candidate = categoryDao.getById(candidateId)
            if (candidate != null && !candidate.isArchived && candidate.type == type.dbValue) {
                return candidate
            }
        }
        val active = categoryDao.getByTypeOnce(type.dbValue).filter { !it.isArchived }
        return active.firstOrNull { it.name == "其他" }
            ?: active.firstOrNull()
    }

    private fun maxOfNullable(current: Long?, candidate: Long): Long =
        if (current == null || candidate > current) candidate else current

    companion object {
        const val DEEPLINK_SOURCE_PACKAGE: String = "deeplink"
        const val SOURCE_PACKAGE_QUICK_REPLY: String = "com.finspark.quick_reply"
        const val QUICK_REPLY_SOURCE_LABEL: String = "通知栏速记"
        const val QUICK_REPLY_EXTERNAL_ID_PREFIX: String = "quick_reply:"
        const val SAME_SOURCE_DEDUP_WINDOW_MILLIS: Long = 5 * 60_000L
        const val CROSS_SOURCE_DUP_WINDOW_MILLIS: Long = DuplicateMatcher.STRICT_WINDOW_MILLIS
        const val TERMINAL_RETENTION_MILLIS: Long = 7 * 24 * 60 * 60_000L
        private const val MAX_SQLITE_IN_CHUNK: Int = 400
        private const val MAX_RAW_TITLE_LENGTH: Int = 120
        private const val MAX_RAW_CONTENT_LENGTH: Int = 300
        private const val MAX_NOTE_LENGTH: Int = 120

        internal fun computeFingerprint(
            effectivePackage: String,
            normTitle: String,
            normContent: String,
        ): String {
            val normalized = "$effectivePackage|${normTitle.trim().replace(Regex("\\s+"), " ")}|${normContent.trim().replace(Regex("\\s+"), " ")}"
            val digest = MessageDigest.getInstance("SHA-256").digest(normalized.toByteArray(Charsets.UTF_8))
            return buildString(digest.size * 2) {
                for (b in digest) {
                    val v = b.toInt() and 0xFF
                    append(HEX_CHARS[v ushr 4])
                    append(HEX_CHARS[v and 0x0F])
                }
            }
        }

        private val HEX_CHARS = "0123456789abcdef".toCharArray()
    }
}
