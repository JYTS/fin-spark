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

sealed interface SaveTransactionResult {
    data class Success(val transactionId: Long) : SaveTransactionResult
    data object InvalidAmount : SaveTransactionResult
    data object CategoryNotFound : SaveTransactionResult
    data object CategoryTypeMismatch : SaveTransactionResult
    data object CategoryArchived : SaveTransactionResult
    data object TransactionNotFound : SaveTransactionResult
    data object DuplicateExternalId : SaveTransactionResult
}

class TransactionRepository(
    private val database: FinSparkDatabase,
    private val clock: Clock,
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
    ): SaveTransactionResult {
        if (amountCents !in 1L..AmountExpressionEvaluator.MAX_AMOUNT_CENTS) {
            return SaveTransactionResult.InvalidAmount
        }
        val normalizedExternalId = externalId?.trim()?.ifBlank { null }
        val normalizedRawContent = if (source == TransactionSource.AI_IMAGE) null else rawContent

        return try {
            database.withTransaction {
                val category = categoryDao.getById(categoryId)
                    ?: return@withTransaction SaveTransactionResult.CategoryNotFound
                if (category.type != type.dbValue) {
                    return@withTransaction SaveTransactionResult.CategoryTypeMismatch
                }
                if (category.isArchived) {
                    return@withTransaction SaveTransactionResult.CategoryArchived
                }

                val now = clock.millis()
                val txId = transactionDao.insert(
                    TransactionEntity(
                        amountCents = amountCents,
                        type = type.dbValue,
                        categoryId = categoryId,
                        note = note.trim(),
                        occurredAt = occurredAt,
                        createdAt = now,
                        updatedAt = now,
                        source = source.dbValue,
                        rawContent = normalizedRawContent,
                        externalId = normalizedExternalId,
                    ),
                )
                replaceTagsInTransaction(txId, tagIds)
                SaveTransactionResult.Success(txId)
            }
        } catch (_: SQLiteConstraintException) {
            SaveTransactionResult.DuplicateExternalId
        }
    }

    suspend fun updateTransaction(
        id: Long,
        amountCents: Long,
        type: TransactionType,
        categoryId: Long,
        note: String,
        occurredAt: Long,
        tagIds: Set<Long>,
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
                ),
            )
            replaceTagsInTransaction(id, tagIds)
            SaveTransactionResult.Success(id)
        }
    }

    suspend fun deleteTransaction(id: Long): Boolean =
        transactionDao.deleteById(id) > 0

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
)
