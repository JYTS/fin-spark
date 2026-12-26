package com.finspark.app.data.repository

import android.database.sqlite.SQLiteConstraintException
import androidx.room.withTransaction
import com.finspark.app.data.local.db.CategoryEntity
import com.finspark.app.data.local.db.FinSparkDatabase
import com.finspark.app.domain.model.Category
import com.finspark.app.domain.model.TransactionType
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

data class CategoryWithUsage(
    val category: Category,
    val transactionCount: Int,
)

sealed interface CreateCategoryResult {
    data class Success(val category: Category) : CreateCategoryResult
    data object BlankName : CreateCategoryResult
    data class AlreadyExists(val existing: Category) : CreateCategoryResult
    data class ArchivedConflict(val existing: Category) : CreateCategoryResult
}

sealed interface RenameCategoryResult {
    data object Success : RenameCategoryResult
    data object BlankName : RenameCategoryResult
    data object NotFound : RenameCategoryResult
    data class AlreadyExists(val existing: Category) : RenameCategoryResult
    data class ArchivedConflict(val existing: Category) : RenameCategoryResult
}

sealed interface ArchiveCategoryResult {
    data object Success : ArchiveCategoryResult
    data object NotFound : ArchiveCategoryResult
    data object LastActiveCategory : ArchiveCategoryResult
}

sealed interface RestoreCategoryResult {
    data object Success : RestoreCategoryResult
    data object NotFound : RestoreCategoryResult
}

sealed interface DeleteCategoryResult {
    data object Success : DeleteCategoryResult
    data object NotFound : DeleteCategoryResult
    data object InUseByTransactions : DeleteCategoryResult
    data object LastActiveCategory : DeleteCategoryResult
}

class CategoryRepository(
    private val database: FinSparkDatabase,
) {
    private val categoryDao = database.categoryDao()
    private val transactionDao = database.transactionDao()

    fun observeActiveByType(type: TransactionType): Flow<List<Category>> =
        categoryDao.observeActiveByType(type.dbValue).map { list ->
            list.map { it.toDomain() }
        }

    fun observeAllByType(type: TransactionType): Flow<List<Category>> =
        categoryDao.observeAllByType(type.dbValue).map { list ->
            list.map { it.toDomain() }
        }

    fun observeAllWithUsageByType(type: TransactionType): Flow<List<CategoryWithUsage>> =
        categoryDao.observeAllWithUsageByType(type.dbValue).map { list ->
            list.map { tuple ->
                CategoryWithUsage(
                    category = tuple.category.toDomain(),
                    transactionCount = tuple.transactionCount,
                )
            }
        }

    suspend fun getById(id: Long): Category? =
        categoryDao.getById(id)?.toDomain()

    suspend fun createCategory(
        type: TransactionType,
        rawName: String,
        iconKey: String,
        colorArgb: Long = DEFAULT_CATEGORY_COLOR_ARGB,
        isPeriodicFixedDefault: Boolean = false,
    ): CreateCategoryResult {
        val name = rawName.trim()
        if (name.isEmpty()) return CreateCategoryResult.BlankName

        return database.withTransaction {
            val existing = categoryDao.getByTypeAndName(type.dbValue, name)
            if (existing != null) {
                return@withTransaction if (existing.isArchived) {
                    CreateCategoryResult.ArchivedConflict(existing.toDomain())
                } else {
                    CreateCategoryResult.AlreadyExists(existing.toDomain())
                }
            }

            val nextOrder = categoryDao.getMaxSortOrder(type.dbValue) + 1
            val entity = CategoryEntity(
                name = name,
                type = type.dbValue,
                iconKey = iconKey,
                colorArgb = colorArgb,
                sortOrder = nextOrder,
                isArchived = false,
                isPeriodicFixedDefault = isPeriodicFixedDefault,
            )
            val id = categoryDao.insert(entity)
            CreateCategoryResult.Success(entity.copy(id = id).toDomain())
        }
    }

    suspend fun renameCategory(
        id: Long,
        rawName: String,
        iconKey: String? = null,
        isPeriodicFixedDefault: Boolean? = null,
        colorArgb: Long? = null,
    ): RenameCategoryResult {
        val name = rawName.trim()
        if (name.isEmpty()) return RenameCategoryResult.BlankName

        return database.withTransaction {
            val current = categoryDao.getById(id) ?: return@withTransaction RenameCategoryResult.NotFound
            val conflict = categoryDao.getByTypeAndName(current.type, name)
            if (conflict != null && conflict.id != current.id) {
                return@withTransaction if (conflict.isArchived) {
                    RenameCategoryResult.ArchivedConflict(conflict.toDomain())
                } else {
                    RenameCategoryResult.AlreadyExists(conflict.toDomain())
                }
            }

            categoryDao.update(
                current.copy(
                    name = name,
                    iconKey = iconKey ?: current.iconKey,
                    isPeriodicFixedDefault = isPeriodicFixedDefault ?: current.isPeriodicFixedDefault,
                    colorArgb = colorArgb ?: current.colorArgb,
                ),
            )
            RenameCategoryResult.Success
        }
    }

    suspend fun archiveCategory(id: Long): ArchiveCategoryResult =
        database.withTransaction {
            val current = categoryDao.getById(id) ?: return@withTransaction ArchiveCategoryResult.NotFound
            if (current.isArchived) return@withTransaction ArchiveCategoryResult.Success

            val activeCount = categoryDao.countActiveByType(current.type)
            if (activeCount <= 1) {
                return@withTransaction ArchiveCategoryResult.LastActiveCategory
            }

            categoryDao.setArchived(id, archived = true)
            ArchiveCategoryResult.Success
        }

    suspend fun restoreCategory(id: Long): RestoreCategoryResult =
        database.withTransaction {
            categoryDao.getById(id) ?: return@withTransaction RestoreCategoryResult.NotFound
            categoryDao.setArchived(id, archived = false)
            RestoreCategoryResult.Success
        }

    suspend fun deleteCategory(id: Long): DeleteCategoryResult =
        try {
            database.withTransaction {
                val current = categoryDao.getById(id) ?: return@withTransaction DeleteCategoryResult.NotFound
                if (!current.isArchived && categoryDao.countActiveByType(current.type) <= 1) {
                    return@withTransaction DeleteCategoryResult.LastActiveCategory
                }
                if (transactionDao.countByCategoryId(id) > 0) {
                    return@withTransaction DeleteCategoryResult.InUseByTransactions
                }
                categoryDao.deleteById(id)
                DeleteCategoryResult.Success
            }
        } catch (_: SQLiteConstraintException) {
            DeleteCategoryResult.InUseByTransactions
        }

    companion object {
        const val DEFAULT_CATEGORY_COLOR_ARGB: Long = 0xFF0F766E
    }
}

internal fun CategoryEntity.toDomain(): Category = Category(
    id = id,
    name = name,
    type = TransactionType.fromDbValue(type),
    iconKey = iconKey,
    colorArgb = colorArgb,
    sortOrder = sortOrder,
    isArchived = isArchived,
    isPeriodicFixedDefault = isPeriodicFixedDefault,
)
