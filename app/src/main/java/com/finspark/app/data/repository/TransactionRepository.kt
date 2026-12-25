package com.finspark.app.data.repository

import android.database.sqlite.SQLiteConstraintException
import androidx.room.withTransaction
import com.finspark.app.data.local.db.FinSparkDatabase
import com.finspark.app.data.local.db.TransactionEntity
import com.finspark.app.data.local.db.TransactionTagEntity
import com.finspark.app.data.local.db.TransactionWithDetails
import com.finspark.app.domain.calculator.AmountExpressionEvaluator
import com.finspark.app.domain.model.LedgerTransaction
import com.finspark.app.domain.model.TransactionSource
import com.finspark.app.domain.model.TransactionType
import java.time.Clock
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

data class NewTransactionDraft(
    val amountCents: Long,
    val type: TransactionType,
    val categoryId: Long,
    val note: String,
    val occurredAt: Long,
    val tagIds: Set<Long> = emptySet(),
    val source: TransactionSource = TransactionSource.MANUAL,
    val rawContent: String? = null,
    val externalId: String? = null,
    val isPeriodicFixed: Boolean? = null,
)

sealed interface SaveTransactionResult {
    data class Success(val transactionId: Long) : SaveTransactionResult
    data object InvalidAmount : SaveTransactionResult
    data object CategoryNotFound : SaveTransactionResult
    data object CategoryTypeMismatch : SaveTransactionResult
    data object CategoryArchived : SaveTransactionResult
    data object TransactionNotFound : SaveTransactionResult
    data object DuplicateExternalId : SaveTransactionResult
}

sealed interface SaveBatchResult {
    data class Success(val transactionIds: List<Long>) : SaveBatchResult
    data object EmptyBatch : SaveBatchResult
    data class Failure(val failedIndex: Int, val reason: SaveTransactionResult) : SaveBatchResult
}

private class BatchRollbackException(
    val failedIndex: Int,
    val reason: SaveTransactionResult,
) : RuntimeException()

class TransactionRepository(
    private val database: FinSparkDatabase,
    private val clock: Clock,
    private val onLedgerChanged: () -> Unit = {},
) {
    private val transactionDao = database.transactionDao()
    private val categoryDao = database.categoryDao()
    private val tagDao = database.tagDao()

    fun observeByRange(
        startInclusive: Long,
        endExclusive: Long,
    ): Flow<List<LedgerTransaction>> =
        transactionDao.observeByOccurredAtRange(startInclusive, endExclusive).map { list ->
            list.map { it.toDomain() }
        }

    suspend fun getById(id: Long): LedgerTransaction? =
        transactionDao.getWithDetailsById(id)?.toDomain()

    suspend fun createTransaction(
        amountCents: Long,
        type: TransactionType,
        categoryId: Long,
        note: String,
        occurredAt: Long,
        tagIds: Set<Long> = emptySet(),
        source: TransactionSource = TransactionSource.MANUAL,
        rawContent: String? = null,
        externalId: String? = null,
        isPeriodicFixed: Boolean? = null,
    ): SaveTransactionResult {
        val draft = NewTransactionDraft(
            amountCents = amountCents,
            type = type,
            categoryId = categoryId,
            note = note,
            occurredAt = occurredAt,
            tagIds = tagIds,
            source = source,
            rawContent = rawContent,
            externalId = externalId,
            isPeriodicFixed = isPeriodicFixed,
        )
        return when (val batch = createTransactionsBatch(listOf(draft))) {
            is SaveBatchResult.Success -> SaveTransactionResult.Success(batch.transactionIds.first())
            SaveBatchResult.EmptyBatch -> SaveTransactionResult.InvalidAmount
            is SaveBatchResult.Failure -> batch.reason
        }
    }

    /**
     * Atomically validates and inserts all [drafts] inside a single SQLite transaction.
     * Any validation error or constraint failure throws [BatchRollbackException] so Room rolls back
     * all prior inserts in the batch (zero partial commits).
     */
    suspend fun createTransactionsBatch(
        drafts: List<NewTransactionDraft>,
    ): SaveBatchResult {
        if (drafts.isEmpty()) return SaveBatchResult.EmptyBatch

        drafts.forEachIndexed { index, draft ->
            if (draft.amountCents !in 1L..AmountExpressionEvaluator.MAX_AMOUNT_CENTS) {
                return SaveBatchResult.Failure(index, SaveTransactionResult.InvalidAmount)
            }
        }

        return try {
            val insertedIds = database.withTransaction {
                val now = clock.millis()
                drafts.mapIndexed { index, draft ->
                    insertValidatedInTransaction(
                        index = index,
                        draft = draft,
                        nowMillis = now,
                    )
                }
            }
            onLedgerChanged()
            SaveBatchResult.Success(insertedIds)
        } catch (rollback: BatchRollbackException) {
            SaveBatchResult.Failure(rollback.failedIndex, rollback.reason)
        }
    }

    private suspend fun insertValidatedInTransaction(
        index: Int,
        draft: NewTransactionDraft,
        nowMillis: Long,
    ): Long {
        if (draft.amountCents !in 1L..AmountExpressionEvaluator.MAX_AMOUNT_CENTS) {
            throw BatchRollbackException(index, SaveTransactionResult.InvalidAmount)
        }
        val category = categoryDao.getById(draft.categoryId)
            ?: throw BatchRollbackException(index, SaveTransactionResult.CategoryNotFound)
        if (category.type != draft.type.dbValue) {
            throw BatchRollbackException(index, SaveTransactionResult.CategoryTypeMismatch)
        }
        if (category.isArchived) {
            throw BatchRollbackException(index, SaveTransactionResult.CategoryArchived)
        }

        val normalizedExternalId = draft.externalId?.trim()?.ifBlank { null }
        val normalizedRawContent = if (draft.source == TransactionSource.AI_IMAGE) null else draft.rawContent

        val txId = try {
            transactionDao.insert(
                TransactionEntity(
                    amountCents = draft.amountCents,
                    type = draft.type.dbValue,
                    categoryId = draft.categoryId,
                    note = draft.note.trim(),
                    occurredAt = draft.occurredAt,
                    createdAt = nowMillis,
                    updatedAt = nowMillis,
                    source = draft.source.dbValue,
                    rawContent = normalizedRawContent,
                    externalId = normalizedExternalId,
                    isPeriodicFixed = draft.isPeriodicFixed ?: category.isPeriodicFixedDefault,
                ),
            )
        } catch (_: SQLiteConstraintException) {
            throw BatchRollbackException(index, SaveTransactionResult.DuplicateExternalId)
        }
        replaceTagsInTransaction(txId, draft.tagIds)
        return txId
    }

    suspend fun updateTransaction(
        id: Long,
        amountCents: Long,
        type: TransactionType,
        categoryId: Long,
        note: String,
        occurredAt: Long,
        tagIds: Set<Long>,
        isPeriodicFixed: Boolean? = null,
    ): SaveTransactionResult {
        if (amountCents !in 1L..AmountExpressionEvaluator.MAX_AMOUNT_CENTS) {
            return SaveTransactionResult.InvalidAmount
        }

        return database.withTransaction {
            val existing = transactionDao.getEntityById(id)
                ?: return@withTransaction SaveTransactionResult.TransactionNotFound
            val category = categoryDao.getById(categoryId)
                ?: return@withTransaction SaveTransactionResult.CategoryNotFound
            if (category.type != type.dbValue) {
                return@withTransaction SaveTransactionResult.CategoryTypeMismatch
            }
            if (category.isArchived && categoryId != existing.categoryId) {
                return@withTransaction SaveTransactionResult.CategoryArchived
            }

            transactionDao.update(
                existing.copy(
                    amountCents = amountCents,
                    type = type.dbValue,
                    categoryId = categoryId,
                    note = note.trim(),
                    occurredAt = occurredAt,
                    updatedAt = clock.millis(),
                    isPeriodicFixed = isPeriodicFixed ?: existing.isPeriodicFixed,
                ),
            )
            replaceTagsInTransaction(id, tagIds)
            SaveTransactionResult.Success(id)
        }.also { result ->
            if (result is SaveTransactionResult.Success) {
                onLedgerChanged()
            }
        }
    }

    suspend fun deleteTransaction(id: Long): Boolean =
        (transactionDao.deleteById(id) > 0).also { deleted ->
            if (deleted) onLedgerChanged()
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
}

internal fun TransactionWithDetails.toDomain(): LedgerTransaction = LedgerTransaction(
    id = transaction.id,
    amountCents = transaction.amountCents,
    type = TransactionType.fromDbValue(transaction.type),
    category = category.toDomain(),
    note = transaction.note,
    occurredAt = transaction.occurredAt,
    createdAt = transaction.createdAt,
    updatedAt = transaction.updatedAt,
    source = TransactionSource.fromDbValue(transaction.source),
    rawContent = transaction.rawContent,
    externalId = transaction.externalId,
    tags = tags.sortedBy { it.name.lowercase() }.map { it.toDomain() },
    isPeriodicFixed = transaction.isPeriodicFixed,
)
