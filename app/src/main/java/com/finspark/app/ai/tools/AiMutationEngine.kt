package com.finspark.app.ai.tools

import android.database.sqlite.SQLiteConstraintException
import androidx.room.withTransaction
import com.finspark.app.data.local.db.CategoryEntity
import com.finspark.app.data.local.db.FinSparkDatabase
import com.finspark.app.data.local.db.TagEntity
import com.finspark.app.data.local.db.TransactionEntity
import com.finspark.app.data.local.db.TransactionTagEntity
import com.finspark.app.data.local.prefs.AiCustomRule
import com.finspark.app.data.local.prefs.AiRulesBatchAddResult
import com.finspark.app.data.local.prefs.AiRulesBatchDeleteResult
import com.finspark.app.data.local.prefs.EncryptedSettingsStore
import com.finspark.app.domain.calculator.AmountExpressionEvaluator
import com.finspark.app.domain.model.TransactionSource
import java.time.Clock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

private class MutationRollbackException(val userMessage: String) : RuntimeException(userMessage)
private class UndoConflictException(val userMessage: String) : RuntimeException(userMessage)

/**
 * Atomic transactional executor & conflict-checked reverse-order Undo engine
 * for user-approved AI ledger mutation proposals.
 *
 * Security invariants:
 * - Never executes without explicit user approval (`executeProposal`).
 * - Every mutation batch runs inside a single Room `withTransaction`: zero partial commits.
 * - Verifies full `TransactionEntity` + `tagIds` snapshots to eliminate `ON DELETE CASCADE`
 *   and fixed-clock `updatedAt` blind spots.
 */
class AiMutationEngine(
    private val database: FinSparkDatabase,
    private val clock: Clock,
    private val onLedgerChanged: () -> Unit = {},
    private val encryptedSettingsStore: EncryptedSettingsStore? = null,
) {
    private val categoryDao = database.categoryDao()
    private val tagDao = database.tagDao()
    private val transactionDao = database.transactionDao()

    suspend fun executeProposal(
        proposal: PreparedProposal,
        selectedItemIds: Set<String>,
    ): MutationExecutionResult {
        val selectedItems = proposal.items.filter { it.itemId in selectedItemIds }
        if (selectedItems.isEmpty()) {
            return MutationExecutionResult.Failure("请至少勾选 1 项变更后再批准执行")
        }

        // Backstop dependency check in case caller bypassed UI dependency coupling
        for (item in selectedItems) {
            val missingDep = item.dependsOnItemIds.firstOrNull { it !in selectedItemIds }
            if (missingDep != null) {
                return MutationExecutionResult.Failure("「${item.title}」依赖前置新建/恢复操作，请同时勾选前置项")
            }
        }

        val originalOrder = proposal.items.mapIndexed { idx, item -> item.itemId to idx }.toMap()
        val ordered = selectedItems.sortedWith(
            compareBy<PreparedMutationItem> { it.kind.executionPriority }
                .thenBy { originalOrder[it.itemId] ?: Int.MAX_VALUE },
        )

        val dbItems = ordered.filterNot { it.action is PreparedMutationAction.AddAiRule }
        val ruleItems = ordered.mapNotNull { item ->
            (item.action as? PreparedMutationAction.AddAiRule)?.let { item to it }
        }

        if (ruleItems.isNotEmpty() && encryptedSettingsStore == null) {
            return MutationExecutionResult.Failure("当前环境未接入持久化规则存储，无法保存 AI 规则")
        }

        val now = clock.millis()
        val addedRules: List<AiCustomRule> = if (ruleItems.isNotEmpty()) {
            val store = encryptedSettingsStore!!
            val entries = ruleItems.map { (_, ruleAction) ->
                AiCustomRule(
                    id = ruleAction.ruleId,
                    content = ruleAction.content,
                    enabled = true,
                    createdAtEpochMillis = now,
                )
            }
            when (val batchRes = store.addAiCustomRulesBatch(entries)) {
                is AiRulesBatchAddResult.Success -> batchRes.addedRules
                is AiRulesBatchAddResult.Failure -> {
                    return MutationExecutionResult.Failure("${batchRes.message}（整批未执行）")
                }
            }
        } else {
            emptyList()
        }

        val addedRuleIds = addedRules.map { it.id }

        return try {
            val undoList = mutableListOf<UndoAction>()

            if (dbItems.isNotEmpty()) {
                val dbReverseActions = database.withTransaction {
                    val pendingCategoryIds = mutableMapOf<String, Long>()
                    val pendingTagIds = mutableMapOf<String, Long>()
                    val localUndo = mutableListOf<UndoAction>()

                    for (item in dbItems) {
                        val undoAction = applySingleAction(
                            item = item,
                            nowMillis = now,
                            pendingCategoryIds = pendingCategoryIds,
                            pendingTagIds = pendingTagIds,
                        )
                        localUndo.add(undoAction)
                    }
                    localUndo
                }
                undoList.addAll(dbReverseActions)
            }

            addedRules.forEach { rule ->
                undoList.add(
                    UndoAction.DeleteCreatedAiRule(
                        ruleId = rule.id,
                        expectedContent = rule.content,
                    ),
                )
            }

            if (dbItems.isNotEmpty()) {
                onLedgerChanged()
            }
            val summaryText = buildExecutionSummary(ordered)
            MutationExecutionResult.Success(
                appliedCount = ordered.size,
                undoSnapshot = UndoSnapshot(
                    proposalId = proposal.proposalId,
                    summary = proposal.summary,
                    appliedCount = ordered.size,
                    reverseActions = undoList,
                    executedAtMillis = now,
                ),
                summaryText = summaryText,
            )
        } catch (e: CancellationException) {
            if (addedRuleIds.isNotEmpty()) {
                withContext(NonCancellable) {
                    runCatching { encryptedSettingsStore?.deleteAiCustomRulesBatch(addedRuleIds) }
                }
            }
            throw e
        } catch (rollback: MutationRollbackException) {
            val compensationOk = compensateAddedRules(addedRuleIds)
            val suffix = if (compensationOk) "（整批已安全回滚）" else "（账本已回滚，但 AI 规则回滚失败，请到规则列表检查）"
            MutationExecutionResult.Failure("${rollback.userMessage}$suffix")
        } catch (_: SQLiteConstraintException) {
            val compensationOk = compensateAddedRules(addedRuleIds)
            val suffix = if (compensationOk) "（整批已安全回滚）" else "（账本已回滚，但 AI 规则回滚失败，请到规则列表检查）"
            MutationExecutionResult.Failure("数据约束冲突，可能与其他手动修改产生冲突$suffix")
        } catch (_: Throwable) {
            val compensationOk = compensateAddedRules(addedRuleIds)
            val suffix = if (compensationOk) "（整批已安全回滚）" else "（账本已回滚，但 AI 规则回滚失败，请到规则列表检查）"
            MutationExecutionResult.Failure("执行变更时发生异常$suffix")
        }
    }

    private suspend fun compensateAddedRules(addedRuleIds: List<String>): Boolean {
        if (addedRuleIds.isEmpty()) return true
        val store = encryptedSettingsStore ?: return false
        return withContext(NonCancellable) {
            runCatching { store.deleteAiCustomRulesBatch(addedRuleIds) }.isSuccess
        }
    }

    suspend fun undoExecution(snapshot: UndoSnapshot): UndoExecutionResult {
        if (snapshot.reverseActions.isEmpty()) {
            return UndoExecutionResult.Conflict("没有可撤销的变更记录")
        }

        val dbReverses = snapshot.reverseActions.filterNot { it is UndoAction.DeleteCreatedAiRule }
        val ruleReverses = snapshot.reverseActions.filterIsInstance<UndoAction.DeleteCreatedAiRule>()

        if (ruleReverses.isNotEmpty() && encryptedSettingsStore == null) {
            return UndoExecutionResult.Conflict("当前环境未接入持久化规则存储，无法撤销 AI 规则")
        }

        // Atomically verify & delete rules inside a single DataStore edit first (no TOCTOU).
        // If Room undo fails afterwards, compensate by restoring the deleted rules.
        val deletedRules: List<AiCustomRule> = if (ruleReverses.isNotEmpty()) {
            val expectedMap = ruleReverses.associate { it.ruleId to it.expectedContent }
            when (val res = encryptedSettingsStore!!.deleteAiCustomRulesIfUnchanged(expectedMap)) {
                is AiRulesBatchDeleteResult.Success -> res.deletedRules
                is AiRulesBatchDeleteResult.Conflict -> {
                    return UndoExecutionResult.Conflict("${res.message}（未改动任何数据）")
                }
            }
        } else {
            emptyList()
        }

        return try {
            if (dbReverses.isNotEmpty()) {
                database.withTransaction {
                    for (reverse in dbReverses.asReversed()) {
                        applySingleUndo(reverse)
                    }
                }
            }
            if (dbReverses.isNotEmpty()) {
                onLedgerChanged()
            }
            UndoExecutionResult.Success(
                revertedCount = snapshot.appliedCount,
                summaryText = "已撤销先前批准的 ${snapshot.appliedCount} 项变更（${snapshot.summary}）",
            )
        } catch (e: CancellationException) {
            if (deletedRules.isNotEmpty()) {
                withContext(NonCancellable) {
                    runCatching { encryptedSettingsStore?.restoreAiCustomRulesBatch(deletedRules) }
                }
            }
            throw e
        } catch (conflict: UndoConflictException) {
            val restored = restoreDeletedRules(deletedRules)
            val suffix = if (restored) "（未改动任何数据）" else "（账本未改动，但 AI 规则恢复失败，请到规则列表检查）"
            UndoExecutionResult.Conflict("${conflict.userMessage}$suffix")
        } catch (_: SQLiteConstraintException) {
            val restored = restoreDeletedRules(deletedRules)
            val suffix = if (restored) "（已中止撤销）" else "（账本未改动，但 AI 规则恢复失败，请到规则列表检查）"
            UndoExecutionResult.Conflict("撤销时检测到关联数据冲突（可能已被手动修改）$suffix")
        } catch (_: Throwable) {
            val restored = restoreDeletedRules(deletedRules)
            val suffix = if (restored) "（已中止撤销）" else "（账本未改动，但 AI 规则恢复失败，请到规则列表检查）"
            UndoExecutionResult.Conflict("撤销执行时发生异常$suffix")
        }
    }

    private suspend fun restoreDeletedRules(rules: List<AiCustomRule>): Boolean {
        if (rules.isEmpty()) return true
        val store = encryptedSettingsStore ?: return false
        return withContext(NonCancellable) {
            runCatching { store.restoreAiCustomRulesBatch(rules) }.isSuccess
        }
    }

    private suspend fun applySingleAction(
        item: PreparedMutationItem,
        nowMillis: Long,
        pendingCategoryIds: MutableMap<String, Long>,
        pendingTagIds: MutableMap<String, Long>,
    ): UndoAction = when (val action = item.action) {
        is PreparedMutationAction.CreateCategory -> {
            val cleanName = action.name.trim()
            if (cleanName.isEmpty()) throw MutationRollbackException("分类名称不能为空")
            val existing = categoryDao.getByTypeAndName(action.type.dbValue, cleanName)
            if (existing != null) {
                throw MutationRollbackException("分类「$cleanName」已存在，无法重复创建")
            }
            val nextOrder = categoryDao.getMaxSortOrder(action.type.dbValue) + 1
            val insertedId = categoryDao.insert(
                CategoryEntity(
                    name = cleanName,
                    type = action.type.dbValue,
                    iconKey = action.iconKey,
                    colorArgb = action.colorArgb,
                    sortOrder = nextOrder,
                    isArchived = false,
                    isPeriodicFixedDefault = action.isPeriodicFixedDefault,
                ),
            )
            pendingCategoryIds[action.pendingKey] = insertedId
            UndoAction.DeleteCreatedCategory(
                categoryId = insertedId,
                expectedName = cleanName,
                type = action.type,
            )
        }

        is PreparedMutationAction.RestoreCategory -> {
            val existing = categoryDao.getById(action.categoryId)
                ?: throw MutationRollbackException("待恢复分类「${action.name}」不存在")
            if (!existing.isArchived) {
                throw MutationRollbackException("分类「${action.name}」已处于启用状态")
            }
            if (existing.type != action.type.dbValue || existing.name != action.name) {
                throw MutationRollbackException("分类「${action.name}」在批准前已被修改")
            }
            val currentTxCount = transactionDao.countByCategoryId(existing.id)
            if (currentTxCount != action.beforeTxCount) {
                throw MutationRollbackException("分类「${action.name}」下流水已变化")
            }
            categoryDao.setArchived(existing.id, archived = false)
            pendingCategoryIds[action.pendingKey] = existing.id
            UndoAction.ReArchiveRestoredCategory(
                categoryId = existing.id,
                type = action.type,
                beforeTxCount = action.beforeTxCount,
            )
        }

        is PreparedMutationAction.CreateTag -> {
            val cleanName = action.name.trim()
            if (cleanName.isEmpty()) throw MutationRollbackException("标签名称不能为空")
            if (tagDao.getByName(cleanName) != null || tagDao.getByNameIgnoreCase(cleanName) != null) {
                throw MutationRollbackException("标签「#$cleanName」已存在")
            }
            val insertedId = tagDao.insert(TagEntity(name = cleanName))
            pendingTagIds[action.pendingKey] = insertedId
            UndoAction.DeleteCreatedTag(
                tagId = insertedId,
                expectedName = cleanName,
            )
        }

        is PreparedMutationAction.CreateTransaction -> {
            if (action.amountCents !in 1L..AmountExpressionEvaluator.MAX_AMOUNT_CENTS) {
                throw MutationRollbackException("新增流水金额无效")
            }
            val categoryId = resolveCategoryRef(action.categoryRef, pendingCategoryIds)
            val category = categoryDao.getById(categoryId)
                ?: throw MutationRollbackException("新增流水所选分类不存在")
            if (category.type != action.type.dbValue) {
                throw MutationRollbackException("新增流水分类与收支类型不匹配")
            }
            if (category.isArchived) {
                throw MutationRollbackException("新增流水所选分类「${category.name}」已归档")
            }
            val resolvedTagIds = resolveTagRefs(action.tagRefs, pendingTagIds)
            val entityToInsert = TransactionEntity(
                amountCents = action.amountCents,
                type = action.type.dbValue,
                categoryId = categoryId,
                note = action.note.trim().take(120),
                occurredAt = action.occurredAt,
                createdAt = nowMillis,
                updatedAt = nowMillis,
                source = TransactionSource.AI_TEXT.dbValue,
                rawContent = null,
                externalId = null,
                isPeriodicFixed = action.isPeriodicFixed ?: category.isPeriodicFixedDefault,
            )
            val txId = transactionDao.insert(entityToInsert)
            replaceTagsExact(txId, resolvedTagIds)
            UndoAction.DeleteCreatedTransaction(
                afterSnapshot = TransactionSnapshot(
                    entity = entityToInsert.copy(id = txId),
                    tagIds = resolvedTagIds,
                ),
            )
        }

        is PreparedMutationAction.UpdateTransaction -> {
            if (action.newAmountCents !in 1L..AmountExpressionEvaluator.MAX_AMOUNT_CENTS) {
                throw MutationRollbackException("修改后的金额无效")
            }
            val currentEntity = transactionDao.getEntityById(action.transactionId)
                ?: throw MutationRollbackException("流水 #${action.transactionId} 已不存在（可能已被手动删除）")
            val currentTagIds = transactionDao.getTagIdsByTransactionId(action.transactionId).toSet()
            if (currentEntity != action.beforeSnapshot.entity || currentTagIds != action.beforeSnapshot.tagIds) {
                throw MutationRollbackException("流水 #${action.transactionId} 在生成提案后已被手动修改")
            }

            val newCategoryId = resolveCategoryRef(action.newCategoryRef, pendingCategoryIds)
            val newCategory = categoryDao.getById(newCategoryId)
                ?: throw MutationRollbackException("目标分类不存在")
            if (newCategory.type != action.newType.dbValue) {
                throw MutationRollbackException("目标分类「${newCategory.name}」与收支类型不匹配")
            }
            if (newCategory.isArchived && newCategoryId != currentEntity.categoryId) {
                throw MutationRollbackException("目标分类「${newCategory.name}」已归档，无法迁入")
            }

            val resolvedTagIds = resolveTagRefs(action.desiredTagRefs, pendingTagIds)
            val updatedEntity = currentEntity.copy(
                amountCents = action.newAmountCents,
                type = action.newType.dbValue,
                categoryId = newCategoryId,
                note = action.newNote.trim().take(120),
                occurredAt = action.newOccurredAt,
                updatedAt = nowMillis,
                isPeriodicFixed = action.newIsPeriodicFixed,
            )
            transactionDao.update(updatedEntity)
            replaceTagsExact(action.transactionId, resolvedTagIds)

            UndoAction.RevertUpdatedTransaction(
                beforeSnapshot = action.beforeSnapshot,
                afterSnapshot = TransactionSnapshot(
                    entity = updatedEntity,
                    tagIds = resolvedTagIds,
                ),
            )
        }

        is PreparedMutationAction.DeleteTransaction -> {
            val currentEntity = transactionDao.getEntityById(action.transactionId)
                ?: throw MutationRollbackException("待删除流水 #${action.transactionId} 已不存在")
            val currentTagIds = transactionDao.getTagIdsByTransactionId(action.transactionId).toSet()
            if (currentEntity != action.beforeSnapshot.entity || currentTagIds != action.beforeSnapshot.tagIds) {
                throw MutationRollbackException("待删除流水 #${action.transactionId} 在生成提案后已被手动修改")
            }
            transactionDao.deleteById(action.transactionId)
            UndoAction.RestoreDeletedTransaction(beforeSnapshot = action.beforeSnapshot)
        }

        is PreparedMutationAction.RenameTag -> {
            val current = tagDao.getById(action.tagId)
                ?: throw MutationRollbackException("待重命名标签「#${action.beforeName}」已不存在")
            if (current.name != action.beforeName) {
                throw MutationRollbackException("标签「#${action.beforeName}」已被修改为「#${current.name}」")
            }
            val cleanAfter = action.afterName.trim()
            if (cleanAfter.isEmpty()) throw MutationRollbackException("新标签名称不能为空")
            val conflict = tagDao.getByName(cleanAfter) ?: tagDao.getByNameIgnoreCase(cleanAfter)
            if (conflict != null && conflict.id != current.id) {
                throw MutationRollbackException("目标标签名「#$cleanAfter」已存在")
            }
            tagDao.updateName(current.id, cleanAfter)
            UndoAction.RevertRenamedTag(
                tagId = current.id,
                beforeName = action.beforeName,
                afterName = cleanAfter,
            )
        }

        is PreparedMutationAction.MergeTag -> {
            if (action.sourceTagId == action.targetTagId) {
                throw MutationRollbackException("源标签与目标标签相同，无需合并")
            }
            val source = tagDao.getById(action.sourceTagId)
                ?: throw MutationRollbackException("源标签「#${action.sourceTagName}」已不存在")
            val target = tagDao.getById(action.targetTagId)
                ?: throw MutationRollbackException("目标标签「#${action.targetTagName}」已不存在")
            if (source.name != action.sourceTagName || target.name != action.targetTagName) {
                throw MutationRollbackException("待合并标签在生成提案后已被重命名")
            }
            val sourceTxIds = transactionDao.getTransactionIdsByTagId(source.id)
            val targetTxIds = transactionDao.getTransactionIdsByTagId(target.id).toSet()
            val sourceOnlyTxIds = sourceTxIds.filter { it !in targetTxIds }
            if (sourceOnlyTxIds.isNotEmpty()) {
                transactionDao.insertTransactionTags(
                    sourceOnlyTxIds.map { txId ->
                        TransactionTagEntity(transactionId = txId, tagId = target.id)
                    },
                )
            }
            tagDao.deleteById(source.id)
            UndoAction.RevertMergedTag(
                deletedSourceTag = source,
                targetTagId = target.id,
                sourceOnlyTransactionIds = sourceOnlyTxIds,
                allSourceTransactionIds = sourceTxIds,
            )
        }

        is PreparedMutationAction.DeleteTag -> {
            val current = tagDao.getById(action.tagId)
                ?: throw MutationRollbackException("待删除标签「#${action.tagName}」已不存在")
            if (current.name != action.tagName) {
                throw MutationRollbackException("待删除标签「#${action.tagName}」已被重命名")
            }
            val affectedTxIds = transactionDao.getTransactionIdsByTagId(current.id)
            tagDao.deleteById(current.id)
            UndoAction.RestoreDeletedTag(
                beforeTag = current,
                affectedTransactionIds = affectedTxIds,
            )
        }

        is PreparedMutationAction.AddAiRule ->
            throw MutationRollbackException("持久化 AI 规则须通过规则存储执行")
    }

    private suspend fun applySingleUndo(reverse: UndoAction) {
        when (reverse) {
            is UndoAction.DeleteCreatedCategory -> {
                val current = categoryDao.getById(reverse.categoryId)
                    ?: throw UndoConflictException("新建分类「${reverse.expectedName}」已被手动删除")
                if (current.name != reverse.expectedName || current.isArchived) {
                    throw UndoConflictException("新建分类「${reverse.expectedName}」已被手动修改")
                }
                if (transactionDao.countByCategoryId(current.id) > 0) {
                    throw UndoConflictException("分类「${reverse.expectedName}」下已存在其他流水，无法直接撤销删除")
                }
                if (categoryDao.countActiveByType(reverse.type.dbValue) <= 1) {
                    throw UndoConflictException("至少需保留 1 个启用分类，无法撤销删除「${reverse.expectedName}」")
                }
                categoryDao.deleteById(current.id)
            }

            is UndoAction.ReArchiveRestoredCategory -> {
                val current = categoryDao.getById(reverse.categoryId)
                    ?: throw UndoConflictException("已恢复的分类不存在，无法重新归档")
                if (current.isArchived) {
                    throw UndoConflictException("分类「${current.name}」已被手动归档")
                }
                if (transactionDao.countByCategoryId(current.id) != reverse.beforeTxCount) {
                    throw UndoConflictException("分类「${current.name}」下已新增流水，无法撤销恢复")
                }
                if (categoryDao.countActiveByType(reverse.type.dbValue) <= 1) {
                    throw UndoConflictException("至少需保留 1 个启用分类，无法重新归档「${current.name}」")
                }
                categoryDao.setArchived(current.id, archived = true)
            }

            is UndoAction.DeleteCreatedTag -> {
                val current = tagDao.getById(reverse.tagId)
                    ?: throw UndoConflictException("新建标签「#${reverse.expectedName}」已被手动删除")
                if (current.name != reverse.expectedName) {
                    throw UndoConflictException("新建标签「#${reverse.expectedName}」已被手动重命名")
                }
                if (transactionDao.getTransactionIdsByTagId(current.id).isNotEmpty()) {
                    throw UndoConflictException("标签「#${reverse.expectedName}」已被其他流水使用，无法安全撤销删除")
                }
                tagDao.deleteById(current.id)
            }

            is UndoAction.DeleteCreatedTransaction -> {
                val txId = reverse.afterSnapshot.entity.id
                val current = transactionDao.getEntityById(txId)
                    ?: throw UndoConflictException("新增流水 #$txId 已被手动删除")
                val currentTags = transactionDao.getTagIdsByTransactionId(txId).toSet()
                if (current != reverse.afterSnapshot.entity || currentTags != reverse.afterSnapshot.tagIds) {
                    throw UndoConflictException("新增流水 #$txId 在批准后已被手动修改，无法自动撤销")
                }
                transactionDao.deleteById(txId)
            }

            is UndoAction.RevertUpdatedTransaction -> {
                val txId = reverse.beforeSnapshot.entity.id
                val current = transactionDao.getEntityById(txId)
                    ?: throw UndoConflictException("流水 #$txId 已被手动删除，无法还原")
                val currentTags = transactionDao.getTagIdsByTransactionId(txId).toSet()
                if (current != reverse.afterSnapshot.entity || currentTags != reverse.afterSnapshot.tagIds) {
                    throw UndoConflictException("流水 #$txId 在批准后已被手动修改，为避免覆盖已中止撤销")
                }
                val origCat = categoryDao.getById(reverse.beforeSnapshot.entity.categoryId)
                    ?: throw UndoConflictException("原分类已不存在，无法还原流水 #$txId")
                if (origCat.type != reverse.beforeSnapshot.entity.type) {
                    throw UndoConflictException("原分类类型异常，无法还原流水 #$txId")
                }
                verifyAllTagsExistForUndo(reverse.beforeSnapshot.tagIds)
                transactionDao.update(reverse.beforeSnapshot.entity)
                replaceTagsExact(txId, reverse.beforeSnapshot.tagIds)
            }

            is UndoAction.RestoreDeletedTransaction -> {
                val orig = reverse.beforeSnapshot.entity
                if (transactionDao.getEntityById(orig.id) != null) {
                    throw UndoConflictException("原流水 ID #${orig.id} 已被占用，无法还原")
                }
                orig.externalId?.let { extId ->
                    if (transactionDao.getEntityByExternalId(extId) != null) {
                        throw UndoConflictException("原流水外部标识已存在冲突，无法还原")
                    }
                }
                if (categoryDao.getById(orig.categoryId) == null) {
                    throw UndoConflictException("原流水所属分类已被删除，无法还原")
                }
                verifyAllTagsExistForUndo(reverse.beforeSnapshot.tagIds)
                transactionDao.insertWithExplicitId(orig)
                replaceTagsExact(orig.id, reverse.beforeSnapshot.tagIds)
            }

            is UndoAction.RevertRenamedTag -> {
                val current = tagDao.getById(reverse.tagId)
                    ?: throw UndoConflictException("标签「#${reverse.afterName}」已被手动删除")
                if (current.name != reverse.afterName) {
                    throw UndoConflictException("标签「#${reverse.afterName}」已被再次修改")
                }
                val conflict = tagDao.getByName(reverse.beforeName)
                if (conflict != null && conflict.id != current.id) {
                    throw UndoConflictException("原标签名「#${reverse.beforeName}」已被其他标签占用")
                }
                tagDao.updateName(current.id, reverse.beforeName)
            }

            is UndoAction.RestoreDeletedTag -> {
                val orig = reverse.beforeTag
                if (tagDao.getById(orig.id) != null || tagDao.getByName(orig.name) != null) {
                    throw UndoConflictException("原标签「#${orig.name}」已被重建或 ID 冲突，无法还原")
                }
                verifyAllTransactionsExistForUndo(reverse.affectedTransactionIds)
                tagDao.insertWithExplicitId(orig)
                if (reverse.affectedTransactionIds.isNotEmpty()) {
                    transactionDao.insertTransactionTags(
                        reverse.affectedTransactionIds.map { txId ->
                            TransactionTagEntity(transactionId = txId, tagId = orig.id)
                        },
                    )
                }
            }

            is UndoAction.RevertMergedTag -> {
                val orig = reverse.deletedSourceTag
                if (tagDao.getById(orig.id) != null || tagDao.getByName(orig.name) != null) {
                    throw UndoConflictException("源标签「#${orig.name}」已被重建或冲突，无法撤销合并")
                }
                if (tagDao.getById(reverse.targetTagId) == null) {
                    throw UndoConflictException("合并目标标签已被手动删除，无法撤销合并")
                }
                verifyAllTransactionsExistForUndo(reverse.allSourceTransactionIds)
                tagDao.insertWithExplicitId(orig)
                if (reverse.sourceOnlyTransactionIds.isNotEmpty()) {
                    transactionDao.deleteTransactionTagForTransactions(
                        transactionIds = reverse.sourceOnlyTransactionIds,
                        tagId = reverse.targetTagId,
                    )
                }
                if (reverse.allSourceTransactionIds.isNotEmpty()) {
                    transactionDao.insertTransactionTags(
                        reverse.allSourceTransactionIds.map { txId ->
                            TransactionTagEntity(transactionId = txId, tagId = orig.id)
                        },
                    )
                }
            }

            is UndoAction.DeleteCreatedAiRule ->
                throw UndoConflictException("持久化 AI 规则须通过规则存储撤销")
        }
    }

    private suspend fun resolveCategoryRef(
        ref: CategoryRef,
        pendingCategoryIds: Map<String, Long>,
    ): Long = when (ref) {
        is CategoryRef.Existing -> ref.categoryId
        is CategoryRef.Pending -> pendingCategoryIds[ref.pendingKey]
            ?: throw MutationRollbackException("前置分类「${ref.name}」尚未创建")
    }

    private suspend fun resolveTagRefs(
        refs: List<TagRef>,
        pendingTagIds: Map<String, Long>,
    ): Set<Long> {
        if (refs.isEmpty()) return emptySet()
        val ids = linkedSetOf<Long>()
        for (ref in refs) {
            val id = when (ref) {
                is TagRef.Existing -> ref.tagId
                is TagRef.Pending -> pendingTagIds[ref.pendingKey]
                    ?: throw MutationRollbackException("前置标签「#${ref.name}」尚未创建")
            }
            ids.add(id)
        }
        val existingIds = tagDao.getExistingIds(ids.toList()).toSet()
        if (existingIds.size != ids.size) {
            throw MutationRollbackException("部分关联标签已不存在，请重新发起整理")
        }
        return ids
    }

    private suspend fun replaceTagsExact(transactionId: Long, tagIds: Set<Long>) {
        transactionDao.deleteTransactionTags(transactionId)
        if (tagIds.isEmpty()) return
        transactionDao.insertTransactionTags(
            tagIds.map { tagId ->
                TransactionTagEntity(transactionId = transactionId, tagId = tagId)
            },
        )
    }

    private suspend fun verifyAllTagsExistForUndo(tagIds: Set<Long>) {
        if (tagIds.isEmpty()) return
        val existing = tagDao.getExistingIds(tagIds.toList()).toSet()
        if (existing.size != tagIds.size) {
            throw UndoConflictException("原流水关联的部分标签已被手动删除，无法完整还原")
        }
    }

    private suspend fun verifyAllTransactionsExistForUndo(txIds: List<Long>) {
        if (txIds.isEmpty()) return
        val existing = transactionDao.getWithDetailsByIds(txIds).map { it.transaction.id }.toSet()
        if (existing.size != txIds.distinct().size) {
            throw UndoConflictException("原标签关联的部分流水已被手动删除，无法完整还原")
        }
    }

    private fun buildExecutionSummary(executed: List<PreparedMutationItem>): String {
        val grouped = executed.groupingBy { it.kind.displayLabel }.eachCount()
        val detail = grouped.entries.joinToString("、") { "${it.key} ${it.value} 项" }
        return "已批准并执行共 ${executed.size} 项变更（$detail）"
    }
}
