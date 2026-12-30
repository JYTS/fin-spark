package com.finspark.app.data.local.backup

import androidx.room.withTransaction
import com.finspark.app.data.local.db.CategoryEntity
import com.finspark.app.data.local.db.FinSparkDatabase
import com.finspark.app.data.local.db.TagEntity
import com.finspark.app.data.local.db.TransactionEntity
import com.finspark.app.data.local.db.TransactionTagEntity
import com.finspark.app.domain.calculator.AmountExpressionEvaluator
import com.finspark.app.domain.dedup.DuplicateMatcher
import com.finspark.app.domain.model.LedgerCurrency
import com.finspark.app.domain.model.TransactionSource
import com.finspark.app.domain.model.TransactionType
import java.time.Clock
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class BackupCategoryDto(
    val id: Long,
    val name: String,
    val type: String,
    val iconKey: String,
    val colorArgb: Long,
    val sortOrder: Int,
    val isArchived: Boolean = false,
    val isPeriodicFixedDefault: Boolean = false,
)

@Serializable
data class BackupTagDto(
    val id: Long,
    val name: String,
)

@Serializable
data class BackupTransactionDto(
    val id: Long,
    val amountCents: Long,
    val type: String,
    val categoryId: Long,
    val note: String = "",
    val occurredAt: Long,
    val createdAt: Long,
    val updatedAt: Long,
    val source: String = TransactionSource.MANUAL.dbValue,
    val rawContent: String? = null,
    val externalId: String? = null,
    val isPeriodicFixed: Boolean = false,
)

@Serializable
data class BackupTransactionTagDto(
    val transactionId: Long,
    val tagId: Long,
)

@Serializable
data class LedgerBackupPayload(
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    val currency: String = LedgerCurrency.CODE,
    val exportedAt: Long,
    val categories: List<BackupCategoryDto>,
    val tags: List<BackupTagDto>,
    val transactions: List<BackupTransactionDto>,
    val transactionTags: List<BackupTransactionTagDto>,
) {
    companion object {
        const val CURRENT_SCHEMA_VERSION: Int = 1
    }
}

data class ExportBackupResult(
    val json: String,
    val fileName: String,
    val categoryCount: Int,
    val tagCount: Int,
    val transactionCount: Int,
)

sealed interface RestoreBackupResult {
    data class Success(
        val categoryCount: Int,
        val tagCount: Int,
        val transactionCount: Int,
    ) : RestoreBackupResult

    data class ValidationFailed(val reason: String) : RestoreBackupResult
    data class StorageFailed(val reason: String) : RestoreBackupResult
}

/**
 * Full ledger JSON export and atomic transactional restore.
 * Strictly includes core ledger business data only (never API keys, WebDAV passwords, or AI caches).
 */
class JsonBackupManager(
    private val database: FinSparkDatabase,
    private val clock: Clock,
    private val zoneId: ZoneId,
    private val onLedgerChanged: () -> Unit = {},
) {
    private val backupDao = database.backupDao()

    private val json = Json {
        prettyPrint = true
        encodeDefaults = true
        ignoreUnknownKeys = true
    }

    suspend fun countTransactions(): Int = backupDao.countTransactions()

    suspend fun exportJson(): ExportBackupResult {
        val nowInstant = clock.instant()
        val payload = database.withTransaction {
            LedgerBackupPayload(
                schemaVersion = LedgerBackupPayload.CURRENT_SCHEMA_VERSION,
                currency = LedgerCurrency.CODE,
                exportedAt = nowInstant.toEpochMilli(),
                categories = backupDao.getAllCategories().map {
                    BackupCategoryDto(
                        id = it.id,
                        name = it.name,
                        type = it.type,
                        iconKey = it.iconKey,
                        colorArgb = it.colorArgb,
                        sortOrder = it.sortOrder,
                        isArchived = it.isArchived,
                        isPeriodicFixedDefault = it.isPeriodicFixedDefault,
                    )
                },
                tags = backupDao.getAllTags().map {
                    BackupTagDto(id = it.id, name = it.name)
                },
                transactions = backupDao.getAllTransactions().map {
                    BackupTransactionDto(
                        id = it.id,
                        amountCents = it.amountCents,
                        type = it.type,
                        categoryId = it.categoryId,
                        note = it.note,
                        occurredAt = it.occurredAt,
                        createdAt = it.createdAt,
                        updatedAt = it.updatedAt,
                        source = it.source,
                        rawContent = if (it.source == TransactionSource.AI_IMAGE.dbValue) null else it.rawContent,
                        externalId = it.externalId,
                        isPeriodicFixed = it.isPeriodicFixed,
                    )
                },
                transactionTags = backupDao.getAllTransactionTags().map {
                    BackupTransactionTagDto(
                        transactionId = it.transactionId,
                        tagId = it.tagId,
                    )
                },
            )
        }

        val timestamp = nowInstant.atZone(zoneId).format(SNAPSHOT_TIMESTAMP_FORMAT)
        return ExportBackupResult(
            json = json.encodeToString(payload),
            fileName = "finspark_backup_$timestamp.json",
            categoryCount = payload.categories.size,
            tagCount = payload.tags.size,
            transactionCount = payload.transactions.size,
        )
    }

    suspend fun restoreFromJson(rawJson: String): RestoreBackupResult {
        val payload = try {
            json.decodeFromString<LedgerBackupPayload>(rawJson)
        } catch (_: Exception) {
            return RestoreBackupResult.ValidationFailed("备份文件格式无效，无法解析 JSON")
        }

        val validated = validateAndBuildEntities(payload)
            ?: return RestoreBackupResult.ValidationFailed("备份数据校验未通过")
        if (validated is ValidatedBackup.Invalid) {
            return RestoreBackupResult.ValidationFailed(validated.reason)
        }
        val entities = validated as ValidatedBackup.Valid

        return try {
            database.withTransaction {
                // Clear child-to-parent respecting RESTRICT/CASCADE FKs
                backupDao.deleteAllTransactionTags()
                backupDao.deleteAllTransactions()
                backupDao.deleteAllTags()
                backupDao.deleteAllCategories()
                database.pendingCaptureDao().deleteTombstonesByHintPrefix(
                    DuplicateMatcher.DEDUP_TOMBSTONE_LIKE_PATTERN,
                )

                // Re-insert parent-to-child preserving original primary keys
                backupDao.insertCategories(entities.categories)
                if (entities.tags.isNotEmpty()) {
                    backupDao.insertTags(entities.tags)
                }
                if (entities.transactions.isNotEmpty()) {
                    backupDao.insertTransactions(entities.transactions)
                }
                if (entities.transactionTags.isNotEmpty()) {
                    backupDao.insertTransactionTags(entities.transactionTags)
                }
            }
            onLedgerChanged()
            RestoreBackupResult.Success(
                categoryCount = entities.categories.size,
                tagCount = entities.tags.size,
                transactionCount = entities.transactions.size,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            RestoreBackupResult.StorageFailed("恢复写入数据库失败，已自动回滚保留原数据")
        }
    }

    private fun validateAndBuildEntities(payload: LedgerBackupPayload): ValidatedBackup? {
        if (payload.schemaVersion != LedgerBackupPayload.CURRENT_SCHEMA_VERSION) {
            return ValidatedBackup.Invalid("不支持的备份版本：v${payload.schemaVersion}")
        }
        if (payload.currency != LedgerCurrency.CODE) {
            return ValidatedBackup.Invalid("不支持的备份币种：${payload.currency}（当前仅支持 CNY）")
        }
        if (payload.categories.isEmpty()) {
            return ValidatedBackup.Invalid("备份缺少分类数据")
        }

        val categoryById = LinkedHashMap<Long, CategoryEntity>(payload.categories.size)
        val seenCategoryTypeNames = HashSet<Pair<String, String>>()
        var activeExpenseCount = 0
        var activeIncomeCount = 0

        for (dto in payload.categories) {
            if (dto.id <= 0L) return ValidatedBackup.Invalid("存在非法分类 ID")
            val trimmedName = dto.name.trim()
            if (trimmedName.isEmpty()) return ValidatedBackup.Invalid("存在空白分类名称")
            val type = runCatching { TransactionType.fromDbValue(dto.type) }.getOrNull()
                ?: return ValidatedBackup.Invalid("存在无效分类类型：${dto.type}")
            if (categoryById.containsKey(dto.id)) return ValidatedBackup.Invalid("存在重复分类 ID：${dto.id}")
            if (!seenCategoryTypeNames.add(type.dbValue to trimmedName)) {
                return ValidatedBackup.Invalid("存在同类型重名分类：$trimmedName")
            }
            if (!dto.isArchived) {
                if (type == TransactionType.EXPENSE) activeExpenseCount++ else activeIncomeCount++
            }
            categoryById[dto.id] = CategoryEntity(
                id = dto.id,
                name = trimmedName,
                type = type.dbValue,
                iconKey = dto.iconKey.ifBlank {
                    if (type == TransactionType.EXPENSE) "other_expense" else "other_income"
                },
                colorArgb = dto.colorArgb,
                sortOrder = dto.sortOrder,
                isArchived = dto.isArchived,
                isPeriodicFixedDefault = dto.isPeriodicFixedDefault,
            )
        }

        if (activeExpenseCount == 0 || activeIncomeCount == 0) {
            return ValidatedBackup.Invalid("备份中支出与收入均需至少包含 1 个活跃分类")
        }

        val tagById = LinkedHashMap<Long, TagEntity>(payload.tags.size)
        val seenTagNames = HashSet<String>()
        for (dto in payload.tags) {
            if (dto.id <= 0L) return ValidatedBackup.Invalid("存在非法标签 ID")
            val trimmedName = dto.name.trim()
            if (trimmedName.isEmpty()) return ValidatedBackup.Invalid("存在空白标签名称")
            if (tagById.containsKey(dto.id)) return ValidatedBackup.Invalid("存在重复标签 ID：${dto.id}")
            if (!seenTagNames.add(trimmedName)) return ValidatedBackup.Invalid("存在重复标签名：$trimmedName")
            tagById[dto.id] = TagEntity(id = dto.id, name = trimmedName)
        }

        val txById = LinkedHashMap<Long, TransactionEntity>(payload.transactions.size)
        val seenExternalIds = HashSet<String>()
        for (dto in payload.transactions) {
            if (dto.id <= 0L) return ValidatedBackup.Invalid("存在非法流水 ID")
            if (dto.amountCents !in 1L..AmountExpressionEvaluator.MAX_AMOUNT_CENTS) {
                return ValidatedBackup.Invalid("流水 #${dto.id} 金额超出合法范围")
            }
            val type = runCatching { TransactionType.fromDbValue(dto.type) }.getOrNull()
                ?: return ValidatedBackup.Invalid("流水 #${dto.id} 类型无效")
            val source = runCatching { TransactionSource.fromDbValue(dto.source) }.getOrNull()
                ?: return ValidatedBackup.Invalid("流水 #${dto.id} 来源无效")
            val category = categoryById[dto.categoryId]
                ?: return ValidatedBackup.Invalid("流水 #${dto.id} 引用了不存在的分类")
            if (category.type != type.dbValue) {
                return ValidatedBackup.Invalid("流水 #${dto.id} 收支类型与分类不匹配")
            }
            if (txById.containsKey(dto.id)) return ValidatedBackup.Invalid("存在重复流水 ID：${dto.id}")
            val normalizedExternalId = dto.externalId?.trim()?.ifBlank { null }
            if (normalizedExternalId != null && !seenExternalIds.add(normalizedExternalId)) {
                return ValidatedBackup.Invalid("存在重复的外部去重标识：$normalizedExternalId")
            }
            txById[dto.id] = TransactionEntity(
                id = dto.id,
                amountCents = dto.amountCents,
                type = type.dbValue,
                categoryId = dto.categoryId,
                note = dto.note.trim(),
                occurredAt = dto.occurredAt,
                createdAt = dto.createdAt,
                updatedAt = dto.updatedAt,
                source = source.dbValue,
                rawContent = if (source == TransactionSource.AI_IMAGE) null else dto.rawContent,
                externalId = normalizedExternalId,
                isPeriodicFixed = dto.isPeriodicFixed,
            )
        }

        val seenTxTags = LinkedHashSet<Pair<Long, Long>>()
        val txTagEntities = ArrayList<TransactionTagEntity>(payload.transactionTags.size)
        for (dto in payload.transactionTags) {
            if (!txById.containsKey(dto.transactionId)) {
                return ValidatedBackup.Invalid("标签关联引用了不存在的流水 #${dto.transactionId}")
            }
            if (!tagById.containsKey(dto.tagId)) {
                return ValidatedBackup.Invalid("标签关联引用了不存在的标签 #${dto.tagId}")
            }
            if (seenTxTags.add(dto.transactionId to dto.tagId)) {
                txTagEntities.add(
                    TransactionTagEntity(
                        transactionId = dto.transactionId,
                        tagId = dto.tagId,
                    ),
                )
            }
        }

        return ValidatedBackup.Valid(
            categories = categoryById.values.toList(),
            tags = tagById.values.toList(),
            transactions = txById.values.toList(),
            transactionTags = txTagEntities,
        )
    }

    private sealed interface ValidatedBackup {
        data class Valid(
            val categories: List<CategoryEntity>,
            val tags: List<TagEntity>,
            val transactions: List<TransactionEntity>,
            val transactionTags: List<TransactionTagEntity>,
        ) : ValidatedBackup

        data class Invalid(val reason: String) : ValidatedBackup
    }

    companion object {
        private val SNAPSHOT_TIMESTAMP_FORMAT: DateTimeFormatter =
            DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss")
    }
}
