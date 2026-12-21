package com.finspark.app.data.local.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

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

    @Query("SELECT * FROM tags WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): TagEntity?

    @Query("SELECT * FROM tags WHERE name = :name LIMIT 1")
    suspend fun getByName(name: String): TagEntity?

    @Query("SELECT id FROM tags WHERE id IN (:ids)")
    suspend fun getExistingIds(ids: List<Long>): List<Long>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(entity: TagEntity): Long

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
    @Query("SELECT * FROM transactions WHERE id = :id LIMIT 1")
    suspend fun getWithDetailsById(id: Long): TransactionWithDetails?

    @Query("SELECT * FROM transactions WHERE id = :id LIMIT 1")
    suspend fun getEntityById(id: Long): TransactionEntity?

    @Query("SELECT COUNT(*) FROM transactions WHERE categoryId = :categoryId")
    suspend fun countByCategoryId(categoryId: Long): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(entity: TransactionEntity): Long

    @Update
    suspend fun update(entity: TransactionEntity): Int

    @Query("DELETE FROM transactions WHERE id = :id")
    suspend fun deleteById(id: Long): Int

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertTransactionTags(refs: List<TransactionTagEntity>)

    @Query("DELETE FROM transaction_tags WHERE transactionId = :transactionId")
    suspend fun deleteTransactionTags(transactionId: Long)
}
