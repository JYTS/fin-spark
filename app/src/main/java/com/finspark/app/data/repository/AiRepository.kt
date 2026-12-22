package com.finspark.app.data.repository

import androidx.room.withTransaction
import com.finspark.app.data.local.db.AiChatMessageEntity
import com.finspark.app.data.local.db.AiReportEntity
import com.finspark.app.data.local.db.FinSparkDatabase
import com.finspark.app.data.local.prefs.AiChatMemoryConfig
import com.finspark.app.data.local.prefs.EncryptedSettingsStore
import java.time.Clock
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

data class StoredAiChatMessage(
    val id: Long,
    val role: String, // strictly "user" or "assistant"
    val content: String,
    val toolSummary: String?,
    val createdAt: Long,
)

data class StoredAiReport(
    val id: Long,
    val reportType: String, // "WEEK" or "MONTH"
    val periodStart: Long,
    val periodEnd: Long,
    val markdownContent: String,
    val modelName: String,
    val createdAt: Long,
)

class AiRepository(
    private val database: FinSparkDatabase,
    private val encryptedSettingsStore: EncryptedSettingsStore,
    private val clock: Clock,
) {
    private val aiChatDao = database.aiChatDao()
    private val aiReportDao = database.aiReportDao()

    fun observeChatMemoryConfig(): Flow<AiChatMemoryConfig> =
        encryptedSettingsStore.observeAiChatMemoryConfig()

    suspend fun getChatMemoryConfig(): AiChatMemoryConfig =
        encryptedSettingsStore.getAiChatMemoryConfig()

    /**
     * Updates rolling chat memory config in DataStore and immediately trims stored
     * chat history in Room to match the new [maxSavedMessages] bound.
     */
    suspend fun updateChatMemoryConfig(
        maxSavedMessages: Int,
        contextWindowMessages: Int,
        sessionId: String = DEFAULT_SESSION_ID,
    ): AiChatMemoryConfig {
        val saved = encryptedSettingsStore.saveAiChatMemoryConfig(
            AiChatMemoryConfig(
                maxSavedMessages = maxSavedMessages,
                contextWindowMessages = contextWindowMessages,
            ),
        )
        aiChatDao.deleteOlderThanLatest(sessionId = sessionId, keepCount = saved.maxSavedMessages)
        return saved
    }

    fun observeChatMessages(sessionId: String = DEFAULT_SESSION_ID): Flow<List<StoredAiChatMessage>> =
        aiChatDao.observeSessionMessages(sessionId).map { list ->
            list.map { it.toDomain() }
        }

    suspend fun getRecentChatMessages(
        limit: Int,
        sessionId: String = DEFAULT_SESSION_ID,
    ): List<StoredAiChatMessage> {
        if (limit <= 0) return emptyList()
        return aiChatDao.getRecentMessagesDesc(sessionId = sessionId, limit = limit)
            .asReversed()
            .map { it.toDomain() }
    }

    /**
     * Persists a single chat message and atomically trims older rows beyond the configured
     * [AiChatMemoryConfig.maxSavedMessages] window inside one Room transaction.
     */
    suspend fun appendChatMessage(
        role: String,
        content: String,
        toolSummary: String? = null,
        sessionId: String = DEFAULT_SESSION_ID,
    ): Long {
        require(role == ROLE_USER || role == ROLE_ASSISTANT) {
            "Only 'user' or 'assistant' roles may be persisted to ai_chat_messages"
        }
        val keepCount = encryptedSettingsStore.getAiChatMemoryConfig().maxSavedMessages
        val now = clock.millis()
        return database.withTransaction {
            val insertedId = aiChatDao.insert(
                AiChatMessageEntity(
                    sessionId = sessionId,
                    role = role,
                    content = content,
                    toolSummary = toolSummary?.trim()?.ifBlank { null },
                    createdAt = now,
                ),
            )
            aiChatDao.deleteOlderThanLatest(sessionId = sessionId, keepCount = keepCount)
            insertedId
        }
    }

    suspend fun clearChatSession(sessionId: String = DEFAULT_SESSION_ID) {
        aiChatDao.clearSession(sessionId)
    }

    fun observeReport(
        reportType: String,
        periodStart: Long,
        periodEnd: Long,
    ): Flow<StoredAiReport?> =
        aiReportDao.observeReport(reportType, periodStart, periodEnd).map { it?.toDomain() }

    suspend fun getReport(
        reportType: String,
        periodStart: Long,
        periodEnd: Long,
    ): StoredAiReport? =
        aiReportDao.getReport(reportType, periodStart, periodEnd)?.toDomain()

    /**
     * Upserts a cached period report by its unique key `(reportType, periodStart, periodEnd)`
     * while preserving the existing row's primary key ID when regenerating.
     */
    suspend fun upsertReport(
        reportType: String,
        periodStart: Long,
        periodEnd: Long,
        markdownContent: String,
        modelName: String,
    ): StoredAiReport {
        val now = clock.millis()
        return database.withTransaction {
            val existing = aiReportDao.getReport(reportType, periodStart, periodEnd)
            if (existing != null) {
                val updated = existing.copy(
                    markdownContent = markdownContent,
                    modelName = modelName,
                    createdAt = now,
                )
                aiReportDao.update(updated)
                updated.toDomain()
            } else {
                val entity = AiReportEntity(
                    reportType = reportType,
                    periodStart = periodStart,
                    periodEnd = periodEnd,
                    markdownContent = markdownContent,
                    modelName = modelName,
                    createdAt = now,
                )
                val newId = aiReportDao.insert(entity)
                entity.copy(id = newId).toDomain()
            }
        }
    }

    companion object {
        const val DEFAULT_SESSION_ID: String = "default"
        const val ROLE_USER: String = "user"
        const val ROLE_ASSISTANT: String = "assistant"
        const val REPORT_TYPE_WEEK: String = "WEEK"
        const val REPORT_TYPE_MONTH: String = "MONTH"
    }
}

private fun AiChatMessageEntity.toDomain(): StoredAiChatMessage = StoredAiChatMessage(
    id = id,
    role = role,
    content = content,
    toolSummary = toolSummary,
    createdAt = createdAt,
)

private fun AiReportEntity.toDomain(): StoredAiReport = StoredAiReport(
    id = id,
    reportType = reportType,
    periodStart = periodStart,
    periodEnd = periodEnd,
    markdownContent = markdownContent,
    modelName = modelName,
    createdAt = createdAt,
)
