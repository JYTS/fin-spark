package com.finspark.app.data.repository

import androidx.room.withTransaction
import com.finspark.app.data.local.db.FinSparkDatabase
import com.finspark.app.data.local.db.TagEntity
import com.finspark.app.domain.model.Tag
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

sealed interface TagMutationResult {
    data class Success(val tag: Tag) : TagMutationResult
    data object BlankName : TagMutationResult
    data class AlreadyExists(val existing: Tag) : TagMutationResult
    data object NotFound : TagMutationResult
}

class TagRepository(
    private val database: FinSparkDatabase,
) {
    private val tagDao = database.tagDao()

    fun observeAll(): Flow<List<Tag>> =
        tagDao.observeAll().map { list -> list.map { it.toDomain() } }

    suspend fun createTag(rawName: String): TagMutationResult {
        val name = rawName.trim()
        if (name.isEmpty()) return TagMutationResult.BlankName

        return database.withTransaction {
            val existing = tagDao.getByName(name)
            if (existing != null) {
                return@withTransaction TagMutationResult.AlreadyExists(existing.toDomain())
            }
            val id = tagDao.insert(TagEntity(name = name))
            TagMutationResult.Success(Tag(id = id, name = name))
        }
    }

    suspend fun renameTag(id: Long, rawName: String): TagMutationResult {
        val name = rawName.trim()
        if (name.isEmpty()) return TagMutationResult.BlankName

        return database.withTransaction {
            val current = tagDao.getById(id) ?: return@withTransaction TagMutationResult.NotFound
            val conflict = tagDao.getByName(name)
            if (conflict != null && conflict.id != current.id) {
                return@withTransaction TagMutationResult.AlreadyExists(conflict.toDomain())
            }
            tagDao.updateName(id, name)
            TagMutationResult.Success(Tag(id = id, name = name))
        }
    }

    suspend fun deleteTag(id: Long): Boolean =
        tagDao.deleteById(id) > 0
}

internal fun TagEntity.toDomain(): Tag = Tag(
    id = id,
    name = name,
)
