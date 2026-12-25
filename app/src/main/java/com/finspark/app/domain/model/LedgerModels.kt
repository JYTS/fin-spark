package com.finspark.app.domain.model

enum class TransactionType(val dbValue: String) {
    EXPENSE("EXPENSE"),
    INCOME("INCOME"),
    ;

    companion object {
        fun fromDbValue(value: String): TransactionType =
            entries.firstOrNull { it.dbValue == value }
                ?: throw IllegalArgumentException("Unknown TransactionType: $value")
    }
}

enum class TransactionSource(val dbValue: String) {
    MANUAL("MANUAL"),
    AI_TEXT("AI_TEXT"),
    AI_IMAGE("AI_IMAGE"),
    AUTO_NOTIFICATION("AUTO_NOTIFICATION"),
    DEEPLINK("DEEPLINK"),
    ;

    companion object {
        fun fromDbValue(value: String): TransactionSource =
            entries.firstOrNull { it.dbValue == value }
                ?: throw IllegalArgumentException("Unknown TransactionSource: $value")
    }
}

data class Category(
    val id: Long,
    val name: String,
    val type: TransactionType,
    val iconKey: String,
    val colorArgb: Long,
    val sortOrder: Int,
    val isArchived: Boolean,
    val isPeriodicFixedDefault: Boolean = false,
)

data class Tag(
    val id: Long,
    val name: String,
)

data class LedgerTransaction(
    val id: Long,
    val amountCents: Long,
    val type: TransactionType,
    val category: Category,
    val note: String,
    val occurredAt: Long,
    val createdAt: Long,
    val updatedAt: Long,
    val source: TransactionSource,
    val rawContent: String?,
    val externalId: String?,
    val tags: List<Tag>,
    val isPeriodicFixed: Boolean = false,
)

data class PresetCategorySpec(
    val name: String,
    val type: TransactionType,
    val iconKey: String,
    val colorArgb: Long,
    val sortOrder: Int,
    val isPeriodicFixedDefault: Boolean = false,
)

object PresetCategories {
    val ALL: List<PresetCategorySpec> = listOf(
        // Expense (9)
        PresetCategorySpec("餐饮", TransactionType.EXPENSE, "food", 0xFF0F766E, 1),
        PresetCategorySpec("交通", TransactionType.EXPENSE, "transport", 0xFF0D9488, 2),
        PresetCategorySpec("购物", TransactionType.EXPENSE, "shopping", 0xFF0284C7, 3),
        PresetCategorySpec("日用", TransactionType.EXPENSE, "daily", 0xFF14B8A6, 4),
        PresetCategorySpec("娱乐", TransactionType.EXPENSE, "entertainment", 0xFF6366F1, 5),
        PresetCategorySpec("居住", TransactionType.EXPENSE, "housing", 0xFF475569, 6, isPeriodicFixedDefault = true),
        PresetCategorySpec("医疗", TransactionType.EXPENSE, "medical", 0xFFE11D48, 7),
        PresetCategorySpec("社交", TransactionType.EXPENSE, "social", 0xFFD97706, 8),
        PresetCategorySpec("其他", TransactionType.EXPENSE, "other_expense", 0xFF64748B, 9),
        // Income (4)
        PresetCategorySpec("工资", TransactionType.INCOME, "salary", 0xFF059669, 1, isPeriodicFixedDefault = true),
        PresetCategorySpec("奖金", TransactionType.INCOME, "bonus", 0xFF10B981, 2),
        PresetCategorySpec("理财", TransactionType.INCOME, "investment", 0xFF0D9488, 3),
        PresetCategorySpec("其他", TransactionType.INCOME, "other_income", 0xFF0F766E, 4),
    )
}
