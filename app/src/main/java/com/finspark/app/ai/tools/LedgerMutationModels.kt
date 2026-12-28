package com.finspark.app.ai.tools

import com.finspark.app.data.local.db.TagEntity
import com.finspark.app.data.local.db.TransactionEntity
import com.finspark.app.domain.model.TransactionType

enum class ProposalOperationKind(
    val displayLabel: String,
    val executionPriority: Int,
    val isHighRisk: Boolean,
) {
    CREATE_CATEGORY("新建分类", 10, false),
    RESTORE_CATEGORY("恢复分类", 15, false),
    CREATE_TAG("新建标签", 20, false),
    CREATE_TRANSACTION("新增流水", 30, false),
    UPDATE_TRANSACTION("修改流水", 40, false),
    DELETE_TRANSACTION("删除流水", 50, true),
    RENAME_TAG("重命名标签", 60, false),
    MERGE_TAG("合并标签", 70, false),
    DELETE_TAG("删除标签", 80, true),
    ADD_AI_RULE("新增 AI 规则", 90, false),
}

/**
 * Snapshot of a transaction + its tag IDs captured at proposal preparation or execution time.
 * Checking both entity fields and tagIds closes the `ON DELETE CASCADE` updatedAt blind spot.
 */
data class TransactionSnapshot(
    val entity: TransactionEntity,
    val tagIds: Set<Long>,
)

/**
 * Reference to either an existing persisted category or a category created/restored earlier in the same proposal.
 */
sealed interface CategoryRef {
    data class Existing(val categoryId: Long, val name: String, val type: TransactionType) : CategoryRef
    data class Pending(val pendingKey: String, val name: String, val type: TransactionType) : CategoryRef
}

/**
 * Reference to either an existing persisted tag or a tag created earlier in the same proposal.
 */
sealed interface TagRef {
    data class Existing(val tagId: Long, val name: String) : TagRef
    data class Pending(val pendingKey: String, val name: String) : TagRef
}

sealed interface PreparedMutationAction {
    data class CreateCategory(
        val pendingKey: String,
        val name: String,
        val type: TransactionType,
        val iconKey: String,
        val colorArgb: Long,
        val isPeriodicFixedDefault: Boolean = false,
    ) : PreparedMutationAction

    data class RestoreCategory(
        val pendingKey: String,
        val categoryId: Long,
        val name: String,
        val type: TransactionType,
        val beforeTxCount: Int,
    ) : PreparedMutationAction

    data class CreateTag(
        val pendingKey: String,
        val name: String,
    ) : PreparedMutationAction

    data class CreateTransaction(
        val amountCents: Long,
        val type: TransactionType,
        val categoryRef: CategoryRef,
        val note: String,
        val occurredAt: Long,
        val tagRefs: List<TagRef>,
        val isPeriodicFixed: Boolean? = null,
    ) : PreparedMutationAction

    data class UpdateTransaction(
        val transactionId: Long,
        val beforeSnapshot: TransactionSnapshot,
        val newAmountCents: Long,
        val newType: TransactionType,
        val newCategoryRef: CategoryRef,
        val newNote: String,
        val newOccurredAt: Long,
        val desiredTagRefs: List<TagRef>,
        val newIsPeriodicFixed: Boolean = beforeSnapshot.entity.isPeriodicFixed,
    ) : PreparedMutationAction

    data class DeleteTransaction(
        val transactionId: Long,
        val beforeSnapshot: TransactionSnapshot,
    ) : PreparedMutationAction

    data class RenameTag(
        val tagId: Long,
        val beforeName: String,
        val afterName: String,
    ) : PreparedMutationAction

    data class MergeTag(
        val sourceTagId: Long,
        val sourceTagName: String,
        val targetTagId: Long,
        val targetTagName: String,
        val affectedTransactionCount: Int,
    ) : PreparedMutationAction

    data class DeleteTag(
        val tagId: Long,
        val tagName: String,
        val affectedTransactionCount: Int,
    ) : PreparedMutationAction

    data class AddAiRule(
        val ruleId: String,
        val content: String,
    ) : PreparedMutationAction
}

data class PreparedMutationItem(
    val itemId: String,
    val kind: ProposalOperationKind,
    val title: String,
    val beforeSummary: String,
    val afterSummary: String,
    val dependsOnItemIds: Set<String> = emptySet(),
    val action: PreparedMutationAction,
) {
    val isHighRisk: Boolean get() = kind.isHighRisk
}

data class PreparedProposal(
    val proposalId: String,
    val summary: String,
    val items: List<PreparedMutationItem>,
    val createdAtMillis: Long,
) {
    fun requiresSecondaryConfirm(selectedItemIds: Set<String>): Boolean {
        val selected = items.filter { it.itemId in selectedItemIds }
        return selected.size >= HIGH_RISK_BATCH_THRESHOLD || selected.any { it.isHighRisk }
    }

    /**
     * Expands/contracts checkbox selection to preserve cross-item dependencies within one proposal:
     * - Checking an item automatically checks all its prerequisites (transitively).
     * - Unchecking an item automatically unchecks all items depending on it (transitively).
     */
    fun toggleSelectionWithDependencies(
        currentSelectedIds: Set<String>,
        targetItemId: String,
    ): Set<String> {
        val byId = items.associateBy { it.itemId }
        if (targetItemId !in byId) return currentSelectedIds

        val next = currentSelectedIds.toMutableSet()
        if (targetItemId in next) {
            // Uncheck target and all transitive dependents
            val queue = ArrayDeque<String>()
            queue.add(targetItemId)
            while (queue.isNotEmpty()) {
                val cur = queue.removeFirst()
                if (next.remove(cur)) {
                    items.forEach { candidate ->
                        if (cur in candidate.dependsOnItemIds && candidate.itemId in next) {
                            queue.add(candidate.itemId)
                        }
                    }
                }
            }
        } else {
            // Check target and all transitive prerequisites
            val queue = ArrayDeque<String>()
            queue.add(targetItemId)
            while (queue.isNotEmpty()) {
                val cur = queue.removeFirst()
                if (next.add(cur)) {
                    byId[cur]?.dependsOnItemIds?.forEach { dep ->
                        if (dep !in next) queue.add(dep)
                    }
                }
            }
        }
        return next
    }

    companion object {
        const val HIGH_RISK_BATCH_THRESHOLD: Int = 10
    }
}

sealed interface UndoAction {
    data class DeleteCreatedCategory(
        val categoryId: Long,
        val expectedName: String,
        val type: TransactionType,
    ) : UndoAction

    data class ReArchiveRestoredCategory(
        val categoryId: Long,
        val type: TransactionType,
        val beforeTxCount: Int,
    ) : UndoAction

    data class DeleteCreatedTag(
        val tagId: Long,
        val expectedName: String,
    ) : UndoAction

    data class DeleteCreatedTransaction(
        val afterSnapshot: TransactionSnapshot,
    ) : UndoAction

    data class RevertUpdatedTransaction(
        val beforeSnapshot: TransactionSnapshot,
        val afterSnapshot: TransactionSnapshot,
    ) : UndoAction

    data class RestoreDeletedTransaction(
        val beforeSnapshot: TransactionSnapshot,
    ) : UndoAction

    data class RevertRenamedTag(
        val tagId: Long,
        val beforeName: String,
        val afterName: String,
    ) : UndoAction

    data class RestoreDeletedTag(
        val beforeTag: TagEntity,
        val affectedTransactionIds: List<Long>,
    ) : UndoAction

    data class RevertMergedTag(
        val deletedSourceTag: TagEntity,
        val targetTagId: Long,
        val sourceOnlyTransactionIds: List<Long>,
        val allSourceTransactionIds: List<Long>,
    ) : UndoAction

    data class DeleteCreatedAiRule(
        val ruleId: String,
        val expectedContent: String,
    ) : UndoAction
}

data class UndoSnapshot(
    val proposalId: String,
    val summary: String,
    val appliedCount: Int,
    val reverseActions: List<UndoAction>,
    val executedAtMillis: Long,
)

sealed interface MutationExecutionResult {
    data class Success(
        val appliedCount: Int,
        val undoSnapshot: UndoSnapshot,
        val summaryText: String,
    ) : MutationExecutionResult

    data class Failure(
        val userMessage: String,
    ) : MutationExecutionResult
}

sealed interface UndoExecutionResult {
    data class Success(
        val revertedCount: Int,
        val summaryText: String,
    ) : UndoExecutionResult

    data class Conflict(
        val userMessage: String,
    ) : UndoExecutionResult
}
