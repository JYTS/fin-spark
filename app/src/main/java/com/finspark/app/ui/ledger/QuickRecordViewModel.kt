package com.finspark.app.ui.ledger

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.finspark.app.data.repository.CategoryRepository
import com.finspark.app.data.repository.SaveTransactionResult
import com.finspark.app.data.repository.TagMutationResult
import com.finspark.app.data.repository.TagRepository
import com.finspark.app.data.repository.TransactionRepository
import com.finspark.app.domain.calculator.AmountEvalResult
import com.finspark.app.domain.calculator.AmountExpressionEvaluator
import com.finspark.app.domain.calculator.AmountInputReducer
import com.finspark.app.domain.calculator.LedgerDateTimeHelper
import com.finspark.app.domain.model.Category
import com.finspark.app.domain.model.LedgerCurrency
import com.finspark.app.domain.model.LedgerTransaction
import com.finspark.app.domain.model.Tag
import com.finspark.app.domain.model.TransactionType
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class QuickRecordUiState(
    val editingTransactionId: Long? = null,
    val type: TransactionType = TransactionType.EXPENSE,
    val expression: String = "",
    val evalResult: AmountEvalResult = AmountEvalResult.Empty,
    val hasOperator: Boolean = false,
    val categories: List<Category> = emptyList(),
    val selectedCategoryId: Long? = null,
    val selectedDate: LocalDate = LocalDate.now(),
    val today: LocalDate = LocalDate.now(),
    val note: String = "",
    val allTags: List<Tag> = emptyList(),
    val selectedTagIds: Set<Long> = emptySet(),
    val isSaving: Boolean = false,
    val errorMessage: String? = null,
    val inlineNotice: String? = null,
) {
    val isEditMode: Boolean get() = editingTransactionId != null
}

private data class QuickRecordFormState(
    val editingTransactionId: Long? = null,
    val type: TransactionType = TransactionType.EXPENSE,
    val expression: String = "",
    val selectedCategoryId: Long? = null,
    val archivedEditingCategory: Category? = null,
    val selectedDate: LocalDate,
    val originalOccurredAt: Long? = null,
    val note: String = "",
    val selectedTagIds: Set<Long> = emptySet(),
    val isSaving: Boolean = false,
    val errorMessage: String? = null,
    val inlineNotice: String? = null,
)

@OptIn(ExperimentalCoroutinesApi::class)
class QuickRecordViewModel(
    private val categoryRepository: CategoryRepository,
    private val tagRepository: TagRepository,
    private val transactionRepository: TransactionRepository,
    private val clock: Clock,
    private val zoneId: ZoneId,
) : ViewModel() {

    private fun currentLocalDate(): LocalDate =
        LedgerDateTimeHelper.epochMillisToLocalDate(clock.millis(), zoneId)

    private val selectedTypeFlow = MutableStateFlow(TransactionType.EXPENSE)

    private val formState = MutableStateFlow(
        QuickRecordFormState(selectedDate = currentLocalDate()),
    )

    private val activeCategoriesFlow = selectedTypeFlow.flatMapLatest { type ->
        categoryRepository.observeActiveByType(type)
    }

    val uiState: StateFlow<QuickRecordUiState> = combine(
        formState,
        activeCategoriesFlow,
        tagRepository.observeAll(),
    ) { form, activeCategories, allTags ->
        val archivedForCurrentType = form.archivedEditingCategory
            ?.takeIf { it.type == form.type && activeCategories.none { active -> active.id == it.id } }
        val displayCategories = if (archivedForCurrentType != null) {
            activeCategories + archivedForCurrentType
        } else {
            activeCategories
        }
        val effectiveCategoryId = form.selectedCategoryId
            ?.takeIf { id -> displayCategories.any { it.id == id } }
            ?: displayCategories.firstOrNull()?.id

        QuickRecordUiState(
            editingTransactionId = form.editingTransactionId,
            type = form.type,
            expression = form.expression,
            evalResult = AmountExpressionEvaluator.evaluate(form.expression),
            hasOperator = AmountExpressionEvaluator.hasExpressionOperator(form.expression),
            categories = displayCategories,
            selectedCategoryId = effectiveCategoryId,
            selectedDate = form.selectedDate,
            today = currentLocalDate(),
            note = form.note,
            allTags = allTags,
            selectedTagIds = form.selectedTagIds.filter { id -> allTags.any { it.id == id } }.toSet(),
            isSaving = form.isSaving,
            errorMessage = form.errorMessage,
            inlineNotice = form.inlineNotice,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = QuickRecordUiState(
            selectedDate = currentLocalDate(),
            today = currentLocalDate(),
        ),
    )

    fun openForCreate(defaultDate: LocalDate = currentLocalDate()) {
        selectedTypeFlow.value = TransactionType.EXPENSE
        formState.value = QuickRecordFormState(
            editingTransactionId = null,
            type = TransactionType.EXPENSE,
            expression = "",
            selectedCategoryId = null,
            archivedEditingCategory = null,
            selectedDate = defaultDate,
            originalOccurredAt = null,
            note = "",
            selectedTagIds = emptySet(),
            isSaving = false,
            errorMessage = null,
            inlineNotice = null,
        )
    }

    fun openForEdit(transaction: LedgerTransaction) {
        selectedTypeFlow.value = transaction.type
        formState.value = QuickRecordFormState(
            editingTransactionId = transaction.id,
            type = transaction.type,
            expression = AmountInputReducer.fromCents(transaction.amountCents),
            selectedCategoryId = transaction.category.id,
            archivedEditingCategory = transaction.category.takeIf { it.isArchived },
            selectedDate = LedgerDateTimeHelper.epochMillisToLocalDate(transaction.occurredAt, zoneId),
            originalOccurredAt = transaction.occurredAt,
            note = transaction.note,
            selectedTagIds = transaction.tags.map { it.id }.toSet(),
            isSaving = false,
            errorMessage = null,
            inlineNotice = null,
        )
    }

    fun selectType(type: TransactionType) {
        if (formState.value.type == type) return
        selectedTypeFlow.value = type
        formState.update {
            it.copy(
                type = type,
                selectedCategoryId = null,
                errorMessage = null,
                inlineNotice = null,
            )
        }
    }

    fun selectCategory(categoryId: Long) {
        formState.update {
            it.copy(
                selectedCategoryId = categoryId,
                errorMessage = null,
            )
        }
    }

    fun onDigit(digit: Char) {
        formState.update {
            it.copy(
                expression = AmountInputReducer.appendDigit(it.expression, digit),
                errorMessage = null,
                inlineNotice = null,
            )
        }
    }

    fun onDot() {
        formState.update {
            it.copy(
                expression = AmountInputReducer.appendDot(it.expression),
                errorMessage = null,
                inlineNotice = null,
            )
        }
    }

    fun onOperator(operator: Char) {
        formState.update {
            it.copy(
                expression = AmountInputReducer.appendOperator(it.expression, operator),
                errorMessage = null,
                inlineNotice = null,
            )
        }
    }

    fun onBackspace() {
        formState.update {
            it.copy(
                expression = AmountInputReducer.backspace(it.expression),
                errorMessage = null,
            )
        }
    }

    fun selectToday() {
        selectDate(currentLocalDate())
    }

    fun selectYesterday() {
        selectDate(currentLocalDate().minusDays(1))
    }

    fun selectDate(date: LocalDate) {
        formState.update { it.copy(selectedDate = date, errorMessage = null) }
    }

    fun updateNote(note: String) {
        formState.update { it.copy(note = note.take(120), errorMessage = null) }
    }

    fun toggleTag(tagId: Long) {
        formState.update { state ->
            val next = if (tagId in state.selectedTagIds) {
                state.selectedTagIds - tagId
            } else {
                state.selectedTagIds + tagId
            }
            state.copy(selectedTagIds = next)
        }
    }

    fun createAndSelectTag(rawName: String, onError: (String) -> Unit, onCreated: () -> Unit) {
        viewModelScope.launch {
            when (val result = tagRepository.createTag(rawName)) {
                is TagMutationResult.Success -> {
                    formState.update { it.copy(selectedTagIds = it.selectedTagIds + result.tag.id) }
                    onCreated()
                }
                is TagMutationResult.AlreadyExists -> {
                    formState.update { it.copy(selectedTagIds = it.selectedTagIds + result.existing.id) }
                    onCreated()
                }
                TagMutationResult.BlankName -> onError("标签名称不能为空")
                TagMutationResult.NotFound -> onError("标签保存失败")
            }
        }
    }

    fun save(
        keepOpen: Boolean,
        currentHomeMonth: YearMonth,
        onSaved: (savedMonth: YearMonth, keepOpen: Boolean) -> Unit,
    ) {
        val form = formState.value
        if (form.isSaving) return
        val snapshot = uiState.value

        val amountCents = when (val eval = AmountExpressionEvaluator.evaluate(form.expression)) {
            is AmountEvalResult.Valid -> eval.amountCents
            AmountEvalResult.Empty -> {
                formState.update { it.copy(errorMessage = "请输入金额") }
                return
            }
            AmountEvalResult.NonPositive -> {
                formState.update { it.copy(errorMessage = "金额必须大于 ¥0.00") }
                return
            }
            AmountEvalResult.InvalidSyntax -> {
                formState.update { it.copy(errorMessage = "算式格式无效") }
                return
            }
            AmountEvalResult.Overflow -> {
                formState.update { it.copy(errorMessage = "金额超出上限") }
                return
            }
        }

        val categoryId = form.selectedCategoryId
            ?.takeIf { id -> snapshot.categories.any { it.id == id } }
            ?: snapshot.selectedCategoryId
        if (categoryId == null) {
            formState.update { it.copy(errorMessage = "当前无可用分类，请先在设置中恢复或新建分类") }
            return
        }

        val referenceInstant = form.originalOccurredAt?.let { Instant.ofEpochMilli(it) } ?: clock.instant()
        val occurredAt = LedgerDateTimeHelper.combineDateWithReferenceTime(
            date = form.selectedDate,
            referenceInstant = referenceInstant,
            zoneId = zoneId,
        )
        val savedMonth = LedgerDateTimeHelper.epochMillisToYearMonth(occurredAt, zoneId)
        val selectedCategoryName = snapshot.categories.firstOrNull { it.id == categoryId }?.name.orEmpty()
        val validTagIds = form.selectedTagIds
            .filter { id -> snapshot.allTags.any { it.id == id } }
            .toSet()

        viewModelScope.launch {
            formState.update { it.copy(isSaving = true, errorMessage = null, inlineNotice = null) }
            val result = if (form.editingTransactionId == null) {
                transactionRepository.createTransaction(
                    amountCents = amountCents,
                    type = form.type,
                    categoryId = categoryId,
                    note = form.note,
                    occurredAt = occurredAt,
                    tagIds = validTagIds,
                )
            } else {
                transactionRepository.updateTransaction(
                    id = form.editingTransactionId,
                    amountCents = amountCents,
                    type = form.type,
                    categoryId = categoryId,
                    note = form.note,
                    occurredAt = occurredAt,
                    tagIds = validTagIds,
                )
            }

            when (result) {
                is SaveTransactionResult.Success -> {
                    if (keepOpen && form.editingTransactionId == null) {
                        val monthHint = if (savedMonth != currentHomeMonth) {
                            "（已记入 ${savedMonth.year}年${savedMonth.monthValue}月）"
                        } else {
                            ""
                        }
                        formState.update {
                            it.copy(
                                expression = "",
                                note = "",
                                selectedTagIds = emptySet(),
                                isSaving = false,
                                errorMessage = null,
                                inlineNotice = "已入账 $selectedCategoryName ${LedgerCurrency.formatCents(amountCents)}$monthHint",
                            )
                        }
                        onSaved(savedMonth, true)
                    } else {
                        formState.update { it.copy(isSaving = false, errorMessage = null) }
                        onSaved(savedMonth, false)
                    }
                }
                SaveTransactionResult.InvalidAmount -> setSaveError("金额无效")
                SaveTransactionResult.CategoryNotFound -> setSaveError("所选分类不存在")
                SaveTransactionResult.CategoryTypeMismatch -> setSaveError("分类与收支类型不匹配")
                SaveTransactionResult.CategoryArchived -> setSaveError("已归档分类不可用于新建或改选")
                SaveTransactionResult.TransactionNotFound -> setSaveError("该流水已被删除")
                SaveTransactionResult.DuplicateExternalId -> setSaveError("重复流水标识")
            }
        }
    }

    fun deleteEditingTransaction(onDeleted: () -> Unit) {
        val editingId = formState.value.editingTransactionId ?: return
        if (formState.value.isSaving) return
        viewModelScope.launch {
            formState.update { it.copy(isSaving = true, errorMessage = null) }
            transactionRepository.deleteTransaction(editingId)
            formState.update { it.copy(isSaving = false) }
            onDeleted()
        }
    }

    private fun setSaveError(message: String) {
        formState.update { it.copy(isSaving = false, errorMessage = message) }
    }
}
