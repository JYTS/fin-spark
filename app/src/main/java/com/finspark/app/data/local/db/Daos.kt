package com.finspark.app.data.local.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

data class ExpenseRangeSummary(
    val expenseCents: Long,
    val recordCount: Int,
)

@Dao
interface CategoryDao {
    @Query(
        """
        SELECT * FROM categories
        WHERE type = :type AND isArchived = 0
        ORDER BY sortOrder ASC, id ASC
        """,
    )
    fun observeActiveByType(type: String): Flow<List<CategoryEntity>>

    @Query(
        """
        SELECT * FROM categories
        WHERE type = :type
        ORDER BY isArchived ASC, sortOrder ASC, id ASC
        """,
    )
    fun observeAllByType(type: String): Flow<List<CategoryEntity>>

    @Query(
        """
        SELECT c.*, COUNT(t.id) AS transactionCount
        FROM categories c
        LEFT JOIN transactions t ON t.categoryId = c.id
        WHERE c.type = :type
        GROUP BY c.id
        ORDER BY c.isArchived ASC, c.sortOrder ASC, c.id ASC
        """,
    )
    fun observeAllWithUsageByType(type: String): Flow<List<CategoryWithUsageTuple>>

    @Query("SELECT * FROM categories ORDER BY type ASC, isArchived ASC, sortOrder ASC, id ASC")
    suspend fun getAllOnce(): List<CategoryEntity>

    @Query("SELECT * FROM categories WHERE type = :type ORDER BY isArchived ASC, sortOrder ASC, id ASC")
    suspend fun getByTypeOnce(type: String): List<CategoryEntity>

    @Query("SELECT * FROM categories WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): CategoryEntity?

    @Query("SELECT * FROM categories WHERE type = :type AND name = :name LIMIT 1")
    suspend fun getByTypeAndName(type: String, name: String): CategoryEntity?

    @Query("SELECT COUNT(*) FROM categories WHERE type = :type AND isArchived = 0")
    suspend fun countActiveByType(type: String): Int

    @Query("SELECT COALESCE(MAX(sortOrder), 0) FROM categories WHERE type = :type")
    suspend fun getMaxSortOrder(type: String): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(entity: CategoryEntity): Long

    @Update
    suspend fun update(entity: CategoryEntity): Int

    @Query("UPDATE categories SET isArchived = :archived WHERE id = :id")
    suspend fun setArchived(id: Long, archived: Boolean): Int

    @Query("DELETE FROM categories WHERE id = :id")
    suspend fun deleteById(id: Long): Int
}

@Dao
interface TagDao {
    @Query("SELECT * FROM tags ORDER BY name COLLATE NOCASE ASC, id ASC")
    fun observeAll(): Flow<List<TagEntity>>

    @Query("SELECT * FROM tags ORDER BY name COLLATE NOCASE ASC, id ASC")
    suspend fun getAllOnce(): List<TagEntity>

    @Query("SELECT * FROM tags WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): TagEntity?

    @Query("SELECT * FROM tags WHERE name = :name LIMIT 1")
    suspend fun getByName(name: String): TagEntity?

    @Query(
        """
        SELECT * FROM tags
        WHERE LOWER(name) = LOWER(:name)
        ORDER BY CASE WHEN name = :name THEN 0 ELSE 1 END, id ASC
        LIMIT 1
        """,
    )
    suspend fun getByNameIgnoreCase(name: String): TagEntity?

    @Query("SELECT id FROM tags WHERE id IN (:ids)")
    suspend fun getExistingIds(ids: List<Long>): List<Long>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(entity: TagEntity): Long

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertWithExplicitId(entity: TagEntity): Long

    @Query("UPDATE tags SET name = :name WHERE id = :id")
    suspend fun updateName(id: Long, name: String): Int

    @Query("DELETE FROM tags WHERE id = :id")
    suspend fun deleteById(id: Long): Int
}

@Dao
interface TransactionDao {
    @Transaction
    @Query(
        """
        SELECT * FROM transactions
        WHERE occurredAt >= :startInclusive AND occurredAt < :endExclusive
        ORDER BY occurredAt DESC, id DESC
        """,
    )
    fun observeByOccurredAtRange(
        startInclusive: Long,
        endExclusive: Long,
    ): Flow<List<TransactionWithDetails>>

    @Transaction
    @Query(
        """
        SELECT * FROM transactions
        WHERE occurredAt >= :startInclusive AND occurredAt < :endExclusive
        ORDER BY occurredAt DESC, id DESC
        """,
    )
    suspend fun getByOccurredAtRangeOnce(
        startInclusive: Long,
        endExclusive: Long,
    ): List<TransactionWithDetails>

    @Transaction
    @Query("SELECT * FROM transactions WHERE id IN (:ids)")
    suspend fun getWithDetailsByIds(ids: List<Long>): List<TransactionWithDetails>

    @Transaction
    @Query("SELECT * FROM transactions WHERE id = :id LIMIT 1")
    suspend fun getWithDetailsById(id: Long): TransactionWithDetails?

    @Query("SELECT * FROM transactions WHERE id = :id LIMIT 1")
    suspend fun getEntityById(id: Long): TransactionEntity?

    @Query("SELECT * FROM transactions WHERE externalId = :externalId LIMIT 1")
    suspend fun getEntityByExternalId(externalId: String): TransactionEntity?

    @Transaction
    @Query(
        """
        SELECT * FROM transactions
        WHERE type = :type
          AND amountCents = :amountCents
          AND occurredAt BETWEEN :minOccurredAt AND :maxOccurredAt
        ORDER BY occurredAt DESC, id DESC
        """,
    )
    suspend fun findWithDetailsByTypeAmountAndRange(
        type: String,
        amountCents: Long,
        minOccurredAt: Long,
        maxOccurredAt: Long,
    ): List<TransactionWithDetails>

    @Query("SELECT COALESCE(MAX(updatedAt), 0) || ':' || COUNT(*) FROM transactions")
    fun observeLedgerChangeToken(): Flow<String>

    @Query(
        """
        SELECT * FROM transactions
        WHERE type = :type
          AND amountCents = :amountCents
          AND occurredAt BETWEEN :minOccurredAt AND :maxOccurredAt
          AND (externalId IS NULL OR externalId NOT LIKE :excludeExternalIdPrefix)
        LIMIT 1
        """,
    )
    suspend fun findCrossSourceDuplicateInTransactions(
        type: String,
        amountCents: Long,
        minOccurredAt: Long,
        maxOccurredAt: Long,
        excludeExternalIdPrefix: String,
    ): TransactionEntity?

    @Query("SELECT COUNT(*) FROM transactions WHERE categoryId = :categoryId")
    suspend fun countByCategoryId(categoryId: Long): Int

    @Query(
        """
        SELECT COALESCE(SUM(CASE WHEN type = 'EXPENSE' THEN amountCents ELSE 0 END), 0) AS expenseCents,
               COUNT(*) AS recordCount
        FROM transactions
        WHERE occurredAt >= :startInclusive AND occurredAt < :endExclusive
        """,
    )
    suspend fun getExpenseRangeSummary(
        startInclusive: Long,
        endExclusive: Long,
    ): ExpenseRangeSummary

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(entity: TransactionEntity): Long

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertWithExplicitId(entity: TransactionEntity): Long

    @Update
    suspend fun update(entity: TransactionEntity): Int

    @Query("DELETE FROM transactions WHERE id = :id")
    suspend fun deleteById(id: Long): Int

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertTransactionTags(refs: List<TransactionTagEntity>)

    @Query("DELETE FROM transaction_tags WHERE transactionId = :transactionId")
    suspend fun deleteTransactionTags(transactionId: Long)

    @Query("DELETE FROM transaction_tags WHERE tagId = :tagId AND transactionId IN (:transactionIds)")
    suspend fun deleteTransactionTagForTransactions(
        transactionIds: List<Long>,
        tagId: Long,
    )

    @Query("SELECT transactionId FROM transaction_tags WHERE tagId = :tagId ORDER BY transactionId ASC")
    suspend fun getTransactionIdsByTagId(tagId: Long): List<Long>

    @Query("SELECT tagId FROM transaction_tags WHERE transactionId = :transactionId ORDER BY tagId ASC")
    suspend fun getTagIdsByTransactionId(transactionId: Long): List<Long>
}

@Dao
interface AiChatDao {
    @Query(
        """
        SELECT * FROM ai_chat_messages
        WHERE sessionId = :sessionId
        ORDER BY createdAt ASC, id ASC
        """,
    )
    fun observeSessionMessages(sessionId: String): Flow<List<AiChatMessageEntity>>

    @Query(
        """
        SELECT * FROM ai_chat_messages
        WHERE sessionId = :sessionId
        ORDER BY createdAt DESC, id DESC
        LIMIT :limit
        """,
    )
    suspend fun getRecentMessagesDesc(sessionId: String, limit: Int): List<AiChatMessageEntity>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(entity: AiChatMessageEntity): Long

    @Query(
        """
        DELETE FROM ai_chat_messages
        WHERE sessionId = :sessionId
          AND id NOT IN (
              SELECT id FROM ai_chat_messages
              WHERE sessionId = :sessionId
              ORDER BY createdAt DESC, id DESC
              LIMIT :keepCount
          )
        """,
    )
    suspend fun deleteOlderThanLatest(sessionId: String, keepCount: Int): Int

    @Query("DELETE FROM ai_chat_messages WHERE sessionId = :sessionId")
    suspend fun clearSession(sessionId: String): Int
}

@Dao
interface AiReportDao {
    @Query(
        """
        SELECT * FROM ai_reports
        WHERE reportType = :reportType AND periodStart = :periodStart AND periodEnd = :periodEnd
        LIMIT 1
        """,
    )
    fun observeReport(
        reportType: String,
        periodStart: Long,
        periodEnd: Long,
    ): Flow<AiReportEntity?>

    @Query(
        """
        SELECT * FROM ai_reports
        WHERE reportType = :reportType AND periodStart = :periodStart AND periodEnd = :periodEnd
        LIMIT 1
        """,
    )
    suspend fun getReport(
        reportType: String,
        periodStart: Long,
        periodEnd: Long,
    ): AiReportEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(entity: AiReportEntity): Long

    @Update
    suspend fun update(entity: AiReportEntity): Int
}

@Dao
interface PendingCaptureDao {
    @Query(
        """
        SELECT * FROM pending_captures
        WHERE status = 'PENDING'
        ORDER BY capturedAt DESC, id DESC
        """,
    )
    fun observePending(): Flow<List<PendingCaptureEntity>>

    @Query("SELECT COUNT(*) FROM pending_captures WHERE status = 'PENDING'")
    fun observePendingCount(): Flow<Int>

    @Query("SELECT * FROM pending_captures WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): PendingCaptureEntity?

    @Query("SELECT * FROM pending_captures WHERE externalId = :externalId LIMIT 1")
    suspend fun getByExternalId(externalId: String): PendingCaptureEntity?

    @Query(
        """
        SELECT * FROM pending_captures
        WHERE status = 'PENDING'
        ORDER BY capturedAt DESC, id DESC
        """,
    )
    suspend fun getPendingOnce(): List<PendingCaptureEntity>

    @Query(
        """
        SELECT COUNT(*) FROM pending_captures
        WHERE contentFingerprint = :fingerprint AND capturedAt >= :sinceCapturedAt
        """,
    )
    suspend fun countRecentByFingerprint(
        fingerprint: String,
        sinceCapturedAt: Long,
    ): Int

    @Query(
        """
        SELECT * FROM pending_captures
        WHERE status = 'PENDING'
          AND type = :type
          AND amountCents = :amountCents
          AND occurredAt BETWEEN :minOccurredAt AND :maxOccurredAt
        ORDER BY occurredAt DESC, id DESC
        """,
    )
    suspend fun findPendingByTypeAmountAndRange(
        type: String,
        amountCents: Long,
        minOccurredAt: Long,
        maxOccurredAt: Long,
    ): List<PendingCaptureEntity>

    @Query(
        """
        SELECT duplicateHint FROM pending_captures
        WHERE status = 'DISMISSED'
          AND capturedAt >= :sinceCapturedAt
          AND duplicateHint IN (:tombstoneKeys)
        """,
    )
    suspend fun findConsumedTombstoneKeys(
        sinceCapturedAt: Long,
        tombstoneKeys: List<String>,
    ): List<String>

    @Query(
        """
        DELETE FROM pending_captures
        WHERE status = 'DISMISSED'
          AND duplicateHint LIKE :prefixPattern ESCAPE '\'
        """,
    )
    suspend fun deleteTombstonesByHintPrefix(prefixPattern: String): Int

    @Query(
        """
        SELECT * FROM pending_captures
        WHERE status = 'PENDING'
          AND type = :type
          AND amountCents = :amountCents
          AND occurredAt BETWEEN :minOccurredAt AND :maxOccurredAt
          AND sourceAppPackage != :excludeSourcePackage
        LIMIT 1
        """,
    )
    suspend fun findCrossSourceDuplicateInPending(
        type: String,
        amountCents: Long,
        minOccurredAt: Long,
        maxOccurredAt: Long,
        excludeSourcePackage: String,
    ): PendingCaptureEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(entity: PendingCaptureEntity): Long

    @Query("UPDATE pending_captures SET status = :status WHERE id = :id")
    suspend fun updateStatus(id: Long, status: String): Int

    @Query(
        """
        UPDATE pending_captures
        SET note = :note,
            suggestedCategoryId = :suggestedCategoryId,
            sourceAppLabel = :sourceAppLabel
        WHERE id = :id AND status = 'PENDING'
        """,
    )
    suspend fun updateEnrichment(
        id: Long,
        note: String,
        suggestedCategoryId: Long?,
        sourceAppLabel: String,
    ): Int

    @Query(
        """
        DELETE FROM pending_captures
        WHERE status IN ('CONFIRMED', 'DISMISSED') AND capturedAt < :cutoffMillis
        """,
    )
    suspend fun deleteTerminalOlderThan(cutoffMillis: Long): Int
}
