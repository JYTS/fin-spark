package com.finspark.app.data.local.db

import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Junction
import androidx.room.PrimaryKey
import androidx.room.Relation

@Entity(
    tableName = "categories",
    indices = [
        Index(value = ["type", "name"], unique = true),
    ],
)
data class CategoryEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val name: String,
    val type: String,
    val iconKey: String,
    val colorArgb: Long,
    val sortOrder: Int,
    val isArchived: Boolean = false,
    val isPeriodicFixedDefault: Boolean = false,
)

@Entity(
    tableName = "transactions",
    foreignKeys = [
        ForeignKey(
            entity = CategoryEntity::class,
            parentColumns = ["id"],
            childColumns = ["categoryId"],
            onDelete = ForeignKey.RESTRICT,
        ),
    ],
    indices = [
        Index(value = ["occurredAt"]),
        Index(value = ["categoryId", "occurredAt"]),
        Index(value = ["type", "occurredAt"]),
        Index(value = ["externalId"], unique = true),
    ],
)
data class TransactionEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val amountCents: Long,
    val type: String,
    val categoryId: Long,
    val note: String = "",
    val occurredAt: Long,
    val createdAt: Long,
    val updatedAt: Long,
    val source: String,
    val rawContent: String? = null,
    val externalId: String? = null,
    val isPeriodicFixed: Boolean = false,
)

@Entity(
    tableName = "tags",
    indices = [
        Index(value = ["name"], unique = true),
    ],
)
data class TagEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val name: String,
)

@Entity(
    tableName = "transaction_tags",
    primaryKeys = ["transactionId", "tagId"],
    foreignKeys = [
        ForeignKey(
            entity = TransactionEntity::class,
            parentColumns = ["id"],
            childColumns = ["transactionId"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = TagEntity::class,
            parentColumns = ["id"],
            childColumns = ["tagId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index(value = ["tagId"]),
    ],
)
data class TransactionTagEntity(
    val transactionId: Long,
    val tagId: Long,
)

@Entity(
    tableName = "ai_reports",
    indices = [
        Index(value = ["reportType", "periodStart", "periodEnd"], unique = true),
    ],
)
data class AiReportEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val reportType: String,
    val periodStart: Long,
    val periodEnd: Long,
    val markdownContent: String,
    val modelName: String,
    val createdAt: Long,
)

@Entity(
    tableName = "ai_chat_messages",
    indices = [
        Index(value = ["sessionId", "createdAt"]),
    ],
)
data class AiChatMessageEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val sessionId: String,
    val role: String,
    val content: String,
    val toolSummary: String? = null,
    val createdAt: Long,
)

@Entity(
    tableName = "pending_captures",
    indices = [
        Index(value = ["externalId"], unique = true),
        Index(value = ["contentFingerprint", "capturedAt"]),
        Index(value = ["status", "capturedAt"]),
        Index(value = ["type", "amountCents", "occurredAt"]),
    ],
)
data class PendingCaptureEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val externalId: String,
    val contentFingerprint: String,
    val sourceAppPackage: String,
    val sourceAppLabel: String,
    val captureSource: String,
    val amountCents: Long,
    val type: String,
    val suggestedCategoryId: Long? = null,
    val note: String = "",
    val rawTitle: String = "",
    val rawContent: String = "",
    val occurredAt: Long,
    val capturedAt: Long,
    val parseEngine: String,
    val isSuspectedDuplicate: Boolean = false,
    val duplicateHint: String? = null,
    val status: String = STATUS_PENDING,
) {
    companion object {
        const val STATUS_PENDING: String = "PENDING"
        const val STATUS_CONFIRMED: String = "CONFIRMED"
        const val STATUS_DISMISSED: String = "DISMISSED"

        const val ENGINE_LOCAL_RULE: String = "LOCAL_RULE"
        const val ENGINE_AI_FALLBACK: String = "AI_FALLBACK"
        const val ENGINE_DEEPLINK: String = "DEEPLINK"
    }
}

data class TransactionWithDetails(
    @Embedded
    val transaction: TransactionEntity,
    @Relation(
        parentColumn = "categoryId",
        entityColumn = "id",
    )
    val category: CategoryEntity,
    @Relation(
        parentColumn = "id",
        entityColumn = "id",
        associateBy = Junction(
            value = TransactionTagEntity::class,
            parentColumn = "transactionId",
            entityColumn = "tagId",
        ),
    )
    val tags: List<TagEntity>,
)

data class CategoryWithUsageTuple(
    @Embedded
    val category: CategoryEntity,
    val transactionCount: Int,
)
