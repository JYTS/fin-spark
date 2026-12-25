package com.finspark.app.ui.ledger

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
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
    val isPeriodicFixed: Boolean = false,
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
    val periodicFixedOverride: Boolean? = null,
    val isSaving: Boolean = false,
    val errorMessage: String? = null,
    val inlineNotice: String? = null,
)

class QuickRecordViewModel(
    private val categoryRepository: CategoryRepository,
    private val tagRepository: TagRepository,
    private val transactionRepository: TransactionRepository,
    private val clock: Clock,
    private val zoneId: ZoneId,
) : ViewModel() {

    private fun currentLocalDate(): LocalDate =
        LedgerDateTimeHelper.epochMillisToLocalDate(clock.millis(), zoneId)

    private val formState = MutableStateFlow(
        QuickRecordFormState(selectedDate = currentLocalDate()),
    )
    var noteInputState by mutableStateOf("")
        private set

    private val expenseCategoriesFlow: StateFlow<List<Category>> =
        categoryRepository.observeActiveByType(TransactionType.EXPENSE)
            .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val incomeCategoriesFlow: StateFlow<List<Category>> =
        categoryRepository.observeActiveByType(TransactionType.INCOME)
            .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val allTagsFlow: StateFlow<List<Tag>> =
        tagRepository.observeAll()
            .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val uiState: StateFlow<QuickRecordUiState> = combine(
        formState,
        expenseCategoriesFlow,
        incomeCategoriesFlow,
        allTagsFlow,
    ) { form, expenseCategories, incomeCategories, allTags ->
        val activeCategories = when (form.type) {
            TransactionType.EXPENSE -> expenseCategories
            TransactionType.INCOME -> incomeCategories
        }
        val displayCategories = buildDisplayCategories(form, activeCategories)
        val effectiveCategoryId = resolveCategoryId(form, displayCategories)
        val effectiveCategory = displayCategories.firstOrNull { it.id == effectiveCategoryId }
        val effectiveIsPeriodicFixed = form.periodicFixedOverride
            ?: (effectiveCategory?.isPeriodicFixedDefault == true)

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
            selectedTagIds = form.selectedTagIds,
            isPeriodicFixed = effectiveIsPeriodicFixed,
            isSaving = form.isSaving,
            errorMessage = form.errorMessage,
            inlineNotice = form.inlineNotice,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = QuickRecordUiState(
            selectedDate = currentLocalDate(),
            today = currentLocalDate(),
        ),
    )

    fun openForCreate(defaultDate: LocalDate = currentLocalDate()) {
        noteInputState = ""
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
            periodicFixedOverride = null,
            isSaving = false,
            errorMessage = null,
            inlineNotice = null,
        )
    }

    fun openForEdit(transaction: LedgerTransaction) {
        noteInputState = transaction.note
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
            periodicFixedOverride = transaction.isPeriodicFixed,
            isSaving = false,
            errorMessage = null,
            inlineNotice = null,
        )
    }

    fun selectType(type: TransactionType) {
        if (formState.value.type == type) return
        formState.update {
            it.copy(
                type = type,
                selectedCategoryId = null,
                periodicFixedOverride = if (it.editingTransactionId == null) null else it.periodicFixedOverride,
                errorMessage = null,
                inlineNotice = null,
            )
        }
    }

    fun selectCategory(categoryId: Long) {
        formState.update {
            it.copy(
                selectedCategoryId = categoryId,
                periodicFixedOverride = if (it.editingTransactionId == null) null else it.periodicFixedOverride,
                errorMessage = null,
            )
        }
    }

    fun togglePeriodicFixed() {
        val nextValue = !uiState.value.isPeriodicFixed
        formState.update { it.copy(periodicFixedOverride = nextValue) }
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
        val sanitized = note.take(120)
        noteInputState = sanitized
        formState.update { it.copy(note = sanitized, errorMessage = null) }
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
        val currentForm = formState.value
        val amountCents = when (val eval = AmountExpressionEvaluator.evaluate(currentForm.expression)) {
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

        // Atomically acquire saving lock synchronously before launching coroutine
        var acquiredForm: QuickRecordFormState? = null
        formState.update { state ->
            if (state.isSaving) {
                state
            } else {
                acquiredForm = state
                state.copy(isSaving = true, errorMessage = null, inlineNotice = null)
            }
        }
        val form = acquiredForm ?: return

        viewModelScope.launch {
            try {
                val cachedActive = when (form.type) {
                    TransactionType.EXPENSE -> expenseCategoriesFlow.value
                    TransactionType.INCOME -> incomeCategoriesFlow.value
                }
                val activeForType = cachedActive.ifEmpty {
                    categoryRepository.observeActiveByType(form.type).first()
                }
                val displayCategories = buildDisplayCategories(form, activeForType)
                val categoryId = resolveCategoryId(form, displayCategories)
                if (categoryId == null) {
                    setSaveError("当前无可用分类，请先在设置中恢复或新建分类")
                    return@launch
                }

                val referenceInstant = form.originalOccurredAt?.let { Instant.ofEpochMilli(it) } ?: clock.instant()
                val occurredAt = LedgerDateTimeHelper.combineDateWithReferenceTime(
                    date = form.selectedDate,
                    referenceInstant = referenceInstant,
                    zoneId = zoneId,
                )
                val savedMonth = LedgerDateTimeHelper.epochMillisToYearMonth(occurredAt, zoneId)
                val selectedCategory = displayCategories.firstOrNull { it.id == categoryId }
                val selectedCategoryName = selectedCategory?.name.orEmpty()
                val effectiveIsPeriodicFixed = form.periodicFixedOverride
                    ?: (selectedCategory?.isPeriodicFixedDefault == true)

                val result = if (form.editingTransactionId == null) {
                    transactionRepository.createTransaction(
                        amountCents = amountCents,
                        type = form.type,
                        categoryId = categoryId,
                        note = form.note,
                        occurredAt = occurredAt,
                        tagIds = form.selectedTagIds,
                        isPeriodicFixed = effectiveIsPeriodicFixed,
                    )
                } else {
                    transactionRepository.updateTransaction(
                        id = form.editingTransactionId,
                        amountCents = amountCents,
                        type = form.type,
                        categoryId = categoryId,
                        note = form.note,
                        occurredAt = occurredAt,
                        tagIds = form.selectedTagIds,
                        isPeriodicFixed = effectiveIsPeriodicFixed,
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
                            noteInputState = ""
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
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                setSaveError("保存失败，请重试")
            }
        }
    }

    fun deleteEditingTransaction(onDeleted: () -> Unit) {
        var acquiredEditingId: Long? = null
        formState.update { state ->
            val id = state.editingTransactionId
            if (id == null || state.isSaving) {
                state
            } else {
                acquiredEditingId = id
                state.copy(isSaving = true, errorMessage = null)
            }
        }
        val editingId = acquiredEditingId ?: return

        viewModelScope.launch {
            try {
                transactionRepository.deleteTransaction(editingId)
                formState.update { it.copy(isSaving = false) }
                onDeleted()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                setSaveError("删除失败，请重试")
            }
        }
    }

    private fun buildDisplayCategories(
        form: QuickRecordFormState,
        activeCategories: List<Category>,
    ): List<Category> {
        val archivedForCurrentType = form.archivedEditingCategory
            ?.takeIf { it.type == form.type && activeCategories.none { active -> active.id == it.id } }
        return if (archivedForCurrentType != null) {
            activeCategories + archivedForCurrentType
        } else {
            activeCategories
        }
    }

    private fun resolveCategoryId(
        form: QuickRecordFormState,
        displayCategories: List<Category>,
    ): Long? =
        form.selectedCategoryId
            ?.takeIf { id -> displayCategories.any { it.id == id } }
            ?: displayCategories.firstOrNull()?.id

    private fun setSaveError(message: String) {
        formState.update { it.copy(isSaving = false, errorMessage = message) }
    }
}
