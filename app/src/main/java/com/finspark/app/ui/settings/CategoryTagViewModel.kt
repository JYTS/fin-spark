package com.finspark.app.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.finspark.app.data.repository.ArchiveCategoryResult
import com.finspark.app.data.repository.CategoryRepository
import com.finspark.app.data.repository.CategoryWithUsage
import com.finspark.app.data.repository.CreateCategoryResult
import com.finspark.app.data.repository.DeleteCategoryResult
import com.finspark.app.data.repository.RenameCategoryResult
import com.finspark.app.data.repository.RestoreCategoryResult
import com.finspark.app.data.repository.TagMutationResult
import com.finspark.app.data.repository.TagRepository
import com.finspark.app.domain.model.Category
import com.finspark.app.domain.model.Tag
import com.finspark.app.domain.model.TransactionType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class CategoryTagUiState(
    val selectedType: TransactionType = TransactionType.EXPENSE,
    val expenseActiveCount: Int = 0,
    val incomeActiveCount: Int = 0,
    val activeCategories: List<CategoryWithUsage> = emptyList(),
    val archivedCategories: List<CategoryWithUsage> = emptyList(),
    val tags: List<Tag> = emptyList(),
    val pendingArchivedConflict: Category? = null,
    val feedbackMessage: String? = null,
)

private data class CategoryTagControlState(
    val selectedType: TransactionType = TransactionType.EXPENSE,
    val pendingArchivedConflict: Category? = null,
    val feedbackMessage: String? = null,
)

class CategoryTagViewModel(
    private val categoryRepository: CategoryRepository,
    private val tagRepository: TagRepository,
) : ViewModel() {

    private val controlState = MutableStateFlow(CategoryTagControlState())

    private val expenseCategoriesFlow: StateFlow<List<CategoryWithUsage>> =
        categoryRepository.observeAllWithUsageByType(TransactionType.EXPENSE)
            .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val incomeCategoriesFlow: StateFlow<List<CategoryWithUsage>> =
        categoryRepository.observeAllWithUsageByType(TransactionType.INCOME)
            .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val tagsFlow: StateFlow<List<Tag>> =
        tagRepository.observeAll()
            .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val uiState: StateFlow<CategoryTagUiState> = combine(
        controlState,
        expenseCategoriesFlow,
        incomeCategoriesFlow,
        tagsFlow,
    ) { control, expenses, incomes, tags ->
        val currentList = when (control.selectedType) {
            TransactionType.EXPENSE -> expenses
            TransactionType.INCOME -> incomes
        }
        val (archived, active) = currentList.partition { it.category.isArchived }
        CategoryTagUiState(
            selectedType = control.selectedType,
            expenseActiveCount = expenses.count { !it.category.isArchived },
            incomeActiveCount = incomes.count { !it.category.isArchived },
            activeCategories = active,
            archivedCategories = archived,
            tags = tags,
            pendingArchivedConflict = control.pendingArchivedConflict,
            feedbackMessage = control.feedbackMessage,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = CategoryTagUiState(),
    )

    fun selectType(type: TransactionType) {
        controlState.update { it.copy(selectedType = type) }
    }

    fun createCategory(
        rawName: String,
        iconKey: String,
        isPeriodicFixedDefault: Boolean,
        colorArgb: Long = CategoryRepository.DEFAULT_CATEGORY_COLOR_ARGB,
        onSuccess: () -> Unit,
        onError: (String) -> Unit,
    ) {
        val type = controlState.value.selectedType
        viewModelScope.launch {
            try {
                when (
                    val result = categoryRepository.createCategory(
                        type = type,
                        rawName = rawName,
                        iconKey = iconKey,
                        colorArgb = colorArgb,
                        isPeriodicFixedDefault = isPeriodicFixedDefault,
                    )
                ) {
                    is CreateCategoryResult.Success -> {
                        onSuccess()
                        setFeedback("已新建分类「${result.category.name}」")
                    }
                    CreateCategoryResult.BlankName -> onError("分类名称不能为空")
                    is CreateCategoryResult.AlreadyExists -> onError("已存在同名分类「${result.existing.name}」")
                    is CreateCategoryResult.ArchivedConflict -> {
                        onSuccess()
                        controlState.update { it.copy(pendingArchivedConflict = result.existing) }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                onError("新建分类失败，请重试")
            }
        }
    }

    fun renameCategory(
        id: Long,
        rawName: String,
        iconKey: String,
        isPeriodicFixedDefault: Boolean,
        colorArgb: Long? = null,
        onSuccess: () -> Unit,
        onError: (String) -> Unit,
    ) {
        viewModelScope.launch {
            try {
                when (
                    val result = categoryRepository.renameCategory(
                        id = id,
                        rawName = rawName,
                        iconKey = iconKey,
                        isPeriodicFixedDefault = isPeriodicFixedDefault,
                        colorArgb = colorArgb,
                    )
                ) {
                    RenameCategoryResult.Success -> {
                        onSuccess()
                        setFeedback("已更新分类")
                    }
                    RenameCategoryResult.BlankName -> onError("分类名称不能为空")
                    RenameCategoryResult.NotFound -> onError("该分类不存在")
                    is RenameCategoryResult.AlreadyExists -> onError("已存在同名分类「${result.existing.name}」")
                    is RenameCategoryResult.ArchivedConflict -> {
                        onSuccess()
                        controlState.update { it.copy(pendingArchivedConflict = result.existing) }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                onError("更新分类失败，请重试")
            }
        }
    }

    fun archiveCategory(id: Long) {
        viewModelScope.launch {
            try {
                when (categoryRepository.archiveCategory(id)) {
                    ArchiveCategoryResult.Success -> setFeedback("已归档分类，历史流水已保留")
                    ArchiveCategoryResult.LastActiveCategory -> setFeedback("每种收支类型至少保留 1 个活跃分类")
                    ArchiveCategoryResult.NotFound -> setFeedback("该分类不存在")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                setFeedback("归档失败，请重试")
            }
        }
    }

    fun restoreCategory(id: Long) {
        viewModelScope.launch {
            try {
                when (categoryRepository.restoreCategory(id)) {
                    RestoreCategoryResult.Success -> {
                        controlState.update {
                            it.copy(
                                pendingArchivedConflict = null,
                                feedbackMessage = "已恢复分类",
                            )
                        }
                    }
                    RestoreCategoryResult.NotFound -> {
                        controlState.update {
                            it.copy(
                                pendingArchivedConflict = null,
                                feedbackMessage = "该分类不存在",
                            )
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                setFeedback("恢复分类失败，请重试")
            }
        }
    }

    fun confirmRestoreArchivedConflict() {
        val conflict = controlState.value.pendingArchivedConflict ?: return
        restoreCategory(conflict.id)
    }

    fun dismissArchivedConflict() {
        controlState.update { it.copy(pendingArchivedConflict = null) }
    }

    fun deleteCategory(
        id: Long,
        onSuccess: () -> Unit,
        onError: (String) -> Unit = { setFeedback(it) },
    ) {
        viewModelScope.launch {
            try {
                when (categoryRepository.deleteCategory(id)) {
                    DeleteCategoryResult.Success -> {
                        onSuccess()
                        setFeedback("已彻底删除分类")
                    }
                    DeleteCategoryResult.InUseByTransactions -> onError("该分类关联历史流水，仅可归档不可删除")
                    DeleteCategoryResult.LastActiveCategory -> onError("每种收支类型至少保留 1 个活跃分类")
                    DeleteCategoryResult.NotFound -> onError("该分类不存在")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                onError("删除失败，请重试")
            }
        }
    }

    fun createTag(
        rawName: String,
        onSuccess: () -> Unit,
        onError: (String) -> Unit,
    ) {
        viewModelScope.launch {
            try {
                when (val result = tagRepository.createTag(rawName)) {
                    is TagMutationResult.Success -> {
                        onSuccess()
                        setFeedback("已新建标签「#${result.tag.name}」")
                    }
                    TagMutationResult.BlankName -> onError("标签名称不能为空")
                    is TagMutationResult.AlreadyExists -> onError("已存在同名标签「#${result.existing.name}」")
                    TagMutationResult.NotFound -> onError("新建标签失败")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                onError("新建标签失败，请重试")
            }
        }
    }

    fun renameTag(
        id: Long,
        rawName: String,
        onSuccess: () -> Unit,
        onError: (String) -> Unit,
    ) {
        viewModelScope.launch {
            try {
                when (val result = tagRepository.renameTag(id, rawName)) {
                    is TagMutationResult.Success -> {
                        onSuccess()
                        setFeedback("已更新标签「#${result.tag.name}」")
                    }
                    TagMutationResult.BlankName -> onError("标签名称不能为空")
                    is TagMutationResult.AlreadyExists -> onError("已存在同名标签「#${result.existing.name}」")
                    TagMutationResult.NotFound -> onError("该标签不存在")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                onError("更新标签失败，请重试")
            }
        }
    }

    fun deleteTag(
        id: Long,
        onSuccess: () -> Unit = {},
        onError: (String) -> Unit = { setFeedback(it) },
    ) {
        viewModelScope.launch {
            try {
                val removed = tagRepository.deleteTag(id)
                if (removed) {
                    onSuccess()
                    setFeedback("已删除标签（不影响历史流水）")
                } else {
                    onError("该标签不存在")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                onError("删除标签失败，请重试")
            }
        }
    }

    fun consumeFeedback() {
        controlState.update { it.copy(feedbackMessage = null) }
    }

    private fun setFeedback(message: String) {
        controlState.update { it.copy(feedbackMessage = message) }
    }
}
