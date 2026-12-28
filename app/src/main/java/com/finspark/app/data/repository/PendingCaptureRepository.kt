package com.finspark.app.data.repository

import android.database.sqlite.SQLiteConstraintException
import androidx.room.withTransaction
import com.finspark.app.capture.ParsedDeepLinkRecord
import com.finspark.app.capture.PaymentSourceRegistry
import com.finspark.app.data.local.db.CategoryEntity
import com.finspark.app.data.local.db.FinSparkDatabase
import com.finspark.app.data.local.db.PendingCaptureEntity
import com.finspark.app.data.local.db.TransactionEntity
import com.finspark.app.domain.calculator.AmountExpressionEvaluator
import com.finspark.app.domain.model.TransactionSource
import com.finspark.app.domain.model.TransactionType
import java.security.MessageDigest
import java.util.UUID
import java.time.Clock
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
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

/**
 * Coordinates staged auto-captured records (`pending_captures`), dual-layer deduplication,
 * and explicit transactional confirmation into `transactions`.
 *
 * Redline: NEVER writes to `transactions` without an explicit confirmation call,
 * except for explicit user-initiated `RemoteInput` quick-reply submissions.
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
    private val mutex = Mutex()

    fun observePending(): Flow<List<PendingCaptureEntity>> =
        pendingCaptureDao.observePending()

    fun observePendingCount(): Flow<Int> =
        pendingCaptureDao.observePendingCount()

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
        val fingerprint = computeFingerprint(effectivePackage, normTitle, normContent)

        database.withTransaction {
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

            // Layer 2A: Configurable short cross-source auto-drop window (e.g. 10s/15s/30s)
            // When a richer merchant notification (WeChat/Alipay/UnionPay/E-commerce) arrives right after
            // a generic bank/SMS notification, enrich the existing note & category in-place.
            if (crossSourceAutoDropSeconds > 0) {
                val shortWindowMillis = crossSourceAutoDropSeconds * 1_000L
                val shortMin = occurredAt - shortWindowMillis
                val shortMax = occurredAt + shortWindowMillis

                val crossPendingShort = pendingCaptureDao.findCrossSourceDuplicateInPending(
                    type = type.dbValue,
                    amountCents = amountCents,
                    minOccurredAt = shortMin,
                    maxOccurredAt = shortMax,
                    excludeSourcePackage = effectivePackage,
                )
                if (crossPendingShort != null) {
                    val canEnrich = isRicherMerchantSource(effectivePackage) &&
                        crossPendingShort.sourceAppPackage in PaymentSourceRegistry.BANK_AND_SMS_PACKAGES
                    if (canEnrich) {
                        val enriched = computeEnrichment(
                            type = type,
                            existingNote = crossPendingShort.note,
                            existingCategoryId = crossPendingShort.suggestedCategoryId,
                            incomingNote = note.trim().take(MAX_NOTE_LENGTH),
                            incomingCategoryId = suggestedCategoryId,
                        )
                        if (enriched.improved) {
                            pendingCaptureDao.updateEnrichment(
                                id = crossPendingShort.id,
                                note = enriched.note,
                                suggestedCategoryId = enriched.categoryId,
                                sourceAppLabel = sourceAppLabel,
                            )
                            return@withTransaction IngestCaptureResult.EnrichedExistingPending(
                                crossPendingShort.copy(
                                    note = enriched.note,
                                    suggestedCategoryId = enriched.categoryId,
                                    sourceAppLabel = sourceAppLabel,
                                ),
                            )
                        }
                    }
                    return@withTransaction IngestCaptureResult.DroppedCrossSourceDuplicate
                }

                val crossTxShort = transactionDao.findCrossSourceDuplicateInTransactions(
                    type = type.dbValue,
                    amountCents = amountCents,
                    minOccurredAt = shortMin,
                    maxOccurredAt = shortMax,
                    excludeExternalIdPrefix = "auto:$effectivePackage:%",
                )
                if (crossTxShort != null) {
                    val canEnrich = crossTxShort.source == TransactionSource.AUTO_NOTIFICATION.dbValue &&
                        isBankAutoExternalId(crossTxShort.externalId) &&
                        isRicherMerchantSource(effectivePackage)
                    if (canEnrich) {
                        val enriched = computeEnrichment(
                            type = type,
                            existingNote = crossTxShort.note,
                            existingCategoryId = crossTxShort.categoryId,
                            incomingNote = note.trim().take(MAX_NOTE_LENGTH),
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
                            val catName = enrichedCategory?.name
                            return@withTransaction IngestCaptureResult.EnrichedExistingTransaction(
                                transactionId = crossTxShort.id,
                                sourceAppLabel = sourceAppLabel,
                                amountCents = crossTxShort.amountCents,
                                type = type,
                                categoryName = catName,
                                note = enriched.note,
                            )
                        }
                    }
                    return@withTransaction IngestCaptureResult.DroppedCrossSourceDuplicate
                }
            }

            // Layer 2B: 3-minute cross-source same-amount suspected duplicate check (manual review)
            val minOccurred = occurredAt - CROSS_SOURCE_DUP_WINDOW_MILLIS
            val maxOccurred = occurredAt + CROSS_SOURCE_DUP_WINDOW_MILLIS
            val crossPending = pendingCaptureDao.findCrossSourceDuplicateInPending(
                type = type.dbValue,
                amountCents = amountCents,
                minOccurredAt = minOccurred,
                maxOccurredAt = maxOccurred,
                excludeSourcePackage = effectivePackage,
            )
            val crossTx = if (crossPending == null) {
                transactionDao.findCrossSourceDuplicateInTransactions(
                    type = type.dbValue,
                    amountCents = amountCents,
                    minOccurredAt = minOccurred,
                    maxOccurredAt = maxOccurred,
                    excludeExternalIdPrefix = "auto:$effectivePackage:%",
                )
            } else {
                null
            }
            val isDuplicate = crossPending != null || crossTx != null
            val duplicateHint = when {
                crossPending != null -> "3 分钟内与「${crossPending.sourceAppLabel}」待确认记录同金额，请核对"
                crossTx != null -> "3 分钟内账本已有同金额记录，请核对是否重复"
                else -> null
            }

            val entity = PendingCaptureEntity(
                externalId = externalId,
                contentFingerprint = fingerprint,
                sourceAppPackage = effectivePackage,
                sourceAppLabel = sourceAppLabel,
                captureSource = TransactionSource.AUTO_NOTIFICATION.dbValue,
                amountCents = amountCents,
                type = type.dbValue,
                suggestedCategoryId = suggestedCategoryId,
                note = note.trim().take(MAX_NOTE_LENGTH),
                rawTitle = normTitle,
                rawContent = normContent,
                occurredAt = occurredAt,
                capturedAt = now,
                parseEngine = parseEngine,
                isSuspectedDuplicate = isDuplicate,
                duplicateHint = duplicateHint,
                status = PendingCaptureEntity.STATUS_PENDING,
            )
            val id = pendingCaptureDao.insert(entity)
            IngestCaptureResult.Created(entity.copy(id = id))
        }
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

            val activeCategories = categoryDao.getByTypeOnce(parsed.type.dbValue)
                .filter { !it.isArchived }
            val suggestedCategoryId = parsed.categoryName?.let { target ->
                activeCategories.firstOrNull { it.name.equals(target, ignoreCase = true) }?.id
            } ?: activeCategories.firstOrNull { it.name == "其他" }?.id
                ?: activeCategories.firstOrNull()?.id

            val minOccurred = parsed.occurredAt - CROSS_SOURCE_DUP_WINDOW_MILLIS
            val maxOccurred = parsed.occurredAt + CROSS_SOURCE_DUP_WINDOW_MILLIS
            val crossPending = pendingCaptureDao.findCrossSourceDuplicateInPending(
                type = parsed.type.dbValue,
                amountCents = parsed.amountCents,
                minOccurredAt = minOccurred,
                maxOccurredAt = maxOccurred,
                excludeSourcePackage = DEEPLINK_SOURCE_PACKAGE,
            )
            val crossTx = if (crossPending == null) {
                transactionDao.findCrossSourceDuplicateInTransactions(
                    type = parsed.type.dbValue,
                    amountCents = parsed.amountCents,
                    minOccurredAt = minOccurred,
                    maxOccurredAt = maxOccurred,
                    excludeExternalIdPrefix = "deeplink:%",
                )
            } else {
                null
            }
            val isDuplicate = crossPending != null || crossTx != null
            val duplicateHint = when {
                crossPending != null -> "3 分钟内与「${crossPending.sourceAppLabel}」待确认记录同金额，请核对"
                crossTx != null -> "3 分钟内账本已有同金额记录，请核对是否重复"
                else -> null
            }

            val entity = PendingCaptureEntity(
                externalId = externalId,
                contentFingerprint = fingerprint,
                sourceAppPackage = DEEPLINK_SOURCE_PACKAGE,
                sourceAppLabel = parsed.sourceLabel,
                captureSource = TransactionSource.DEEPLINK.dbValue,
                amountCents = parsed.amountCents,
                type = parsed.type.dbValue,
                suggestedCategoryId = suggestedCategoryId,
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
     * Atomically checks 3-minute bidirectional deduplication under the same [mutex] as
     * [ingestNotification], committing single non-duplicate user-initiated quick replies
     * directly to `transactions` or staging suspected duplicates in `pending_captures`.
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

            val minOccurred = occurredAt - CROSS_SOURCE_DUP_WINDOW_MILLIS
            val maxOccurred = occurredAt + CROSS_SOURCE_DUP_WINDOW_MILLIS

            // Do NOT self-exclude so both cross-source duplicates and rapid double-submissions are caught.
            val crossPending = pendingCaptureDao.findCrossSourceDuplicateInPending(
                type = type.dbValue,
                amountCents = amountCents,
                minOccurredAt = minOccurred,
                maxOccurredAt = maxOccurred,
                excludeSourcePackage = NEVER_MATCH_EXCLUDE,
            )
            val crossTx = if (crossPending == null) {
                transactionDao.findCrossSourceDuplicateInTransactions(
                    type = type.dbValue,
                    amountCents = amountCents,
                    minOccurredAt = minOccurred,
                    maxOccurredAt = maxOccurred,
                    excludeExternalIdPrefix = NEVER_MATCH_EXCLUDE,
                )
            } else {
                null
            }

            val uniqueSuffix = UUID.randomUUID().toString().take(8)
            val externalId = "$QUICK_REPLY_EXTERNAL_ID_PREFIX${fingerprint.take(16)}:$now:$uniqueSuffix"
            if (crossPending != null || crossTx != null) {
                val hint = if (crossPending != null) {
                    "3 分钟内与「${crossPending.sourceAppLabel}」待确认记录同金额，请核对"
                } else {
                    "3 分钟内账本已有同金额记录，请核对是否重复"
                }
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
                    duplicateHint = hint,
                )
                val id = pendingCaptureDao.insert(entity)
                return@withTransaction QuickReplyCommitResult.StagedDuplicate(entity.copy(id = id))
            }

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
            drafts.mapIndexedNotNull { index, draft ->
                if (draft.amountCents !in 1L..AmountExpressionEvaluator.MAX_AMOUNT_CENTS) {
                    return@mapIndexedNotNull null
                }
                val resolvedCategoryId = resolveValidCategory(draft.type, draft.categoryId)?.id
                    ?: return@mapIndexedNotNull null
                val normContent = draft.rawContent.trim().take(MAX_RAW_CONTENT_LENGTH)
                val normNote = draft.note.trim().take(MAX_NOTE_LENGTH)
                val fingerprint = computeFingerprint(
                    SOURCE_PACKAGE_QUICK_REPLY,
                    "multi:$index",
                    "$normContent|${draft.type}|${draft.amountCents}",
                )
                val uniqueSuffix = UUID.randomUUID().toString().take(8)
                val externalId = "$QUICK_REPLY_EXTERNAL_ID_PREFIX${fingerprint.take(16)}:$now:$index:$uniqueSuffix"
                val minOccurred = draft.occurredAt - CROSS_SOURCE_DUP_WINDOW_MILLIS
                val maxOccurred = draft.occurredAt + CROSS_SOURCE_DUP_WINDOW_MILLIS
                val hasDup = pendingCaptureDao.findCrossSourceDuplicateInPending(
                    type = draft.type.dbValue,
                    amountCents = draft.amountCents,
                    minOccurredAt = minOccurred,
                    maxOccurredAt = maxOccurred,
                    excludeSourcePackage = NEVER_MATCH_EXCLUDE,
                ) != null || transactionDao.findCrossSourceDuplicateInTransactions(
                    type = draft.type.dbValue,
                    amountCents = draft.amountCents,
                    minOccurredAt = minOccurred,
                    maxOccurredAt = maxOccurred,
                    excludeExternalIdPrefix = NEVER_MATCH_EXCLUDE,
                ) != null
                val entity = PendingCaptureEntity(
                    externalId = externalId,
                    contentFingerprint = fingerprint,
                    sourceAppPackage = SOURCE_PACKAGE_QUICK_REPLY,
                    sourceAppLabel = QUICK_REPLY_SOURCE_LABEL,
                    captureSource = draft.source.dbValue,
                    amountCents = draft.amountCents,
                    type = draft.type.dbValue,
                    suggestedCategoryId = resolvedCategoryId,
                    note = normNote,
                    rawTitle = "",
                    rawContent = normContent,
                    occurredAt = draft.occurredAt,
                    capturedAt = now,
                    status = PendingCaptureEntity.STATUS_PENDING,
                    parseEngine = draft.parseEngine,
                    isSuspectedDuplicate = hasDup,
                    duplicateHint = if (hasDup) "3 分钟内已有同金额记录，请核对是否重复" else null,
                )
                val id = pendingCaptureDao.insert(entity)
                entity.copy(id = id)
            }
        }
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
    ): EnrichmentResult {
        var nextNote = existingNote
        var nextCategoryId = existingCategoryId
        var improved = false

        if (isGenericBankNote(existingNote) && incomingNote.isNotBlank() && !isGenericBankNote(incomingNote)) {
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

    private fun isGenericBankNote(note: String): Boolean {
        val trimmed = note.trim()
        return trimmed.isEmpty() ||
            trimmed.endsWith("银行消费") ||
            trimmed.endsWith("银行入账") ||
            trimmed.endsWith("银行与短信支出") ||
            trimmed.endsWith("银行与短信收款")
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

    companion object {
        const val DEEPLINK_SOURCE_PACKAGE: String = "deeplink"
        const val SOURCE_PACKAGE_QUICK_REPLY: String = "com.finspark.quick_reply"
        const val QUICK_REPLY_SOURCE_LABEL: String = "通知栏速记"
        const val QUICK_REPLY_EXTERNAL_ID_PREFIX: String = "quick_reply:"
        private const val NEVER_MATCH_EXCLUDE: String = "__NEVER_MATCH_EXCLUDE__"
        const val SAME_SOURCE_DEDUP_WINDOW_MILLIS: Long = 5 * 60_000L
        const val CROSS_SOURCE_DUP_WINDOW_MILLIS: Long = 3 * 60_000L
        const val TERMINAL_RETENTION_MILLIS: Long = 7 * 24 * 60 * 60_000L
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
