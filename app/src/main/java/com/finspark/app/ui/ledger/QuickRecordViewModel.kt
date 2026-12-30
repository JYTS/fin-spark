package com.finspark.app.ui.ledger

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.finspark.app.capture.AutoCaptureNotifier
import com.finspark.app.data.repository.CategoryRepository
import com.finspark.app.data.repository.PendingCaptureRepository
import com.finspark.app.data.repository.ReconcileCommitResult
import com.finspark.app.data.repository.ReconcileDraftAction
import com.finspark.app.data.repository.ReconcileDraftQuery
import com.finspark.app.data.repository.SaveTransactionResult
import com.finspark.app.data.repository.TagMutationResult
import com.finspark.app.data.repository.TagRepository
import com.finspark.app.data.repository.TransactionRepository
import com.finspark.app.domain.calculator.AmountEvalResult
import com.finspark.app.domain.calculator.AmountExpressionEvaluator
import com.finspark.app.domain.calculator.AmountInputReducer
import com.finspark.app.domain.calculator.LedgerDateTimeHelper
import com.finspark.app.domain.dedup.DedupTimePrecision
import com.finspark.app.domain.dedup.DedupTransactionCandidate
import com.finspark.app.domain.dedup.DraftDuplicateMatch
import com.finspark.app.domain.dedup.DraftDuplicateResolution
import com.finspark.app.domain.dedup.DuplicateConfidence
import com.finspark.app.domain.model.Category
import com.finspark.app.domain.model.LedgerCurrency
import com.finspark.app.domain.model.LedgerTransaction
import com.finspark.app.domain.model.Tag
import com.finspark.app.domain.model.TransactionSource
import com.finspark.app.domain.model.TransactionType
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class QuickRecordDuplicateConfirmState(
    val matchedTransaction: DedupTransactionCandidate,
    val matchedPendingId: Long?,
    val summaryText: String,
    val keepOpen: Boolean,
    val currentHomeMonth: YearMonth,
)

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
    val duplicateMatch: DraftDuplicateMatch? = null,
    val duplicateConfirmDialog: QuickRecordDuplicateConfirmState? = null,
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
    val duplicateMatch: DraftDuplicateMatch? = null,
    val duplicateConfirmDialog: QuickRecordDuplicateConfirmState? = null,
)

class QuickRecordViewModel(
    private val categoryRepository: CategoryRepository,
    private val tagRepository: TagRepository,
    private val transactionRepository: TransactionRepository,
    private val pendingCaptureRepository: PendingCaptureRepository,
    private val clock: Clock,
    private val zoneId: ZoneId,
    private val autoCaptureNotifier: AutoCaptureNotifier? = null,
) : ViewModel() {

    private fun currentLocalDate(): LocalDate =
        LedgerDateTimeHelper.epochMillisToLocalDate(clock.millis(), zoneId)

    private val formState = MutableStateFlow(
        QuickRecordFormState(selectedDate = currentLocalDate()),
    )
    var noteInputState by mutableStateOf("")
        private set

    private var dedupCheckJob: Job? = null
    private var dedupCheckSeq: Long = 0L
    private var lastCheckedSignature: String? = null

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
            duplicateMatch = if (form.editingTransactionId == null) form.duplicateMatch else null,
            duplicateConfirmDialog = if (form.editingTransactionId == null) form.duplicateConfirmDialog else null,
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
        cancelDedupCheck()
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
            duplicateMatch = null,
            duplicateConfirmDialog = null,
        )
    }

    fun openForEdit(transaction: LedgerTransaction) {
        cancelDedupCheck()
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
            duplicateMatch = null,
            duplicateConfirmDialog = null,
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
                duplicateMatch = null,
                duplicateConfirmDialog = null,
            )
        }
        scheduleDedupCheck()
    }

    fun selectCategory(categoryId: Long) {
        formState.update {
            it.copy(
                selectedCategoryId = categoryId,
                periodicFixedOverride = if (it.editingTransactionId == null) null else it.periodicFixedOverride,
                errorMessage = null,
            )
        }
        scheduleDedupCheck()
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
        scheduleDedupCheck()
    }

    fun onDot() {
        formState.update {
            it.copy(
                expression = AmountInputReducer.appendDot(it.expression),
                errorMessage = null,
                inlineNotice = null,
            )
        }
        scheduleDedupCheck()
    }

    fun onOperator(operator: Char) {
        formState.update {
            it.copy(
                expression = AmountInputReducer.appendOperator(it.expression, operator),
                errorMessage = null,
                inlineNotice = null,
            )
        }
        scheduleDedupCheck()
    }

    fun onBackspace() {
        formState.update {
            it.copy(
                expression = AmountInputReducer.backspace(it.expression),
                errorMessage = null,
            )
        }
        scheduleDedupCheck()
    }

    fun selectToday() {
        selectDate(currentLocalDate())
    }

    fun selectYesterday() {
        selectDate(currentLocalDate().minusDays(1))
    }

    fun selectDate(date: LocalDate) {
        formState.update { it.copy(selectedDate = date, errorMessage = null) }
        scheduleDedupCheck()
    }

    fun updateNote(note: String) {
        val sanitized = note.take(120)
        noteInputState = sanitized
        formState.update { it.copy(note = sanitized, errorMessage = null) }
        scheduleDedupCheck()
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

    fun dismissDuplicateConfirmDialog() {
        formState.update { it.copy(duplicateConfirmDialog = null) }
    }

    /**
     * One-tap inline action to enrich/update the matched existing transaction directly
     * (always closes the sheet/overlay after saving). Re-verifies dedup signature if stale so
     * rapid edits before debounce completes never overwrite an unrelated transaction.
     */
    fun updateMatchedTransactionDirectly(
        currentHomeMonth: YearMonth,
        onSaved: (savedMonth: YearMonth, keepOpen: Boolean) -> Unit,
    ) {
        val state = formState.value
        if (state.editingTransactionId != null) return
        val match = state.duplicateMatch ?: return
        val targetTx = match.matchedTransaction ?: return
        performNewEntryReconciledSave(
            resolution = DraftDuplicateResolution.UPDATE_EXISTING,
            targetTransactionId = targetTx.id,
            matchedPendingId = match.matchedPending?.id,
            keepOpen = false,
            currentHomeMonth = currentHomeMonth,
            verifyDirectUpdateTarget = true,
            onSaved = onSaved,
        )
    }

    /**
     * Completes a pending duplicate confirmation dialog with either UPDATE_EXISTING or CREATE_NEW,
     * preserving the original `keepOpen` and `currentHomeMonth` values.
     */
    fun resolveDuplicateAndSave(
        resolution: DraftDuplicateResolution,
        onSaved: (savedMonth: YearMonth, keepOpen: Boolean) -> Unit,
    ) {
        val dialog = formState.value.duplicateConfirmDialog ?: return
        formState.update { it.copy(duplicateConfirmDialog = null) }
        if (resolution == DraftDuplicateResolution.SKIP) return
        performNewEntryReconciledSave(
            resolution = resolution,
            targetTransactionId = if (resolution == DraftDuplicateResolution.UPDATE_EXISTING) {
                dialog.matchedTransaction.id
            } else {
                null
            },
            matchedPendingId = dialog.matchedPendingId,
            keepOpen = dialog.keepOpen,
            currentHomeMonth = dialog.currentHomeMonth,
            onSaved = onSaved,
        )
    }

    fun save(
        keepOpen: Boolean,
        currentHomeMonth: YearMonth,
        onSaved: (savedMonth: YearMonth, keepOpen: Boolean) -> Unit,
    ) {
        val currentForm = formState.value
        val amountCents = evaluateAmountOrSetError(currentForm.expression) ?: return

        // Edit mode stays directly on TransactionRepository without create-mode dedup interception
        if (currentForm.editingTransactionId != null) {
            performEditSave(
                amountCents = amountCents,
                onSaved = onSaved,
            )
            return
        }

        // Acquire saving lock synchronously before launching coroutine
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
                val (categoryId, selectedCategory) = resolveCategoryForSave(form)
                if (categoryId == null) {
                    setSaveError("当前无可用分类，请先在设置中恢复或新建分类")
                    return@launch
                }

                val occurredAt = LedgerDateTimeHelper.combineDateWithReferenceTime(
                    date = form.selectedDate,
                    referenceInstant = clock.instant(),
                    zoneId = zoneId,
                )

                // Guard rapid-save race: if debounce check hasn't completed for current input, run immediately
                val signature = buildDedupSignature(
                    type = form.type,
                    amountCents = amountCents,
                    date = form.selectedDate,
                    categoryId = categoryId,
                    note = form.note,
                )
                val freshMatch = if (lastCheckedSignature == signature) {
                    form.duplicateMatch
                } else {
                    val fetched = querySingleMatch(
                        type = form.type,
                        amountCents = amountCents,
                        date = form.selectedDate,
                        occurredAt = occurredAt,
                        categoryName = selectedCategory?.name,
                        note = form.note,
                        hasTags = form.selectedTagIds.isNotEmpty(),
                    )
                    lastCheckedSignature = signature
                    formState.update { it.copy(duplicateMatch = fetched) }
                    fetched
                }

                // 3-minute HIGH confidence match against an existing transaction -> confirm dialog before saving
                if (freshMatch?.matchedTransaction != null &&
                    freshMatch.confidence == DuplicateConfidence.HIGH &&
                    freshMatch.isWithinStrictWindow
                ) {
                    formState.update {
                        it.copy(
                            isSaving = false,
                            duplicateMatch = freshMatch,
                            duplicateConfirmDialog = QuickRecordDuplicateConfirmState(
                                matchedTransaction = freshMatch.matchedTransaction,
                                matchedPendingId = freshMatch.matchedPending?.id,
                                summaryText = freshMatch.summaryText,
                                keepOpen = keepOpen,
                                currentHomeMonth = currentHomeMonth,
                            ),
                        )
                    }
                    return@launch
                }

                commitNewEntryUnderLock(
                    form = form,
                    amountCents = amountCents,
                    categoryId = categoryId,
                    selectedCategory = selectedCategory,
                    occurredAt = occurredAt,
                    resolution = DraftDuplicateResolution.CREATE_NEW,
                    targetTransactionId = null,
                    matchedPendingId = freshMatch?.matchedPending?.id,
                    keepOpen = keepOpen,
                    currentHomeMonth = currentHomeMonth,
                    onSaved = onSaved,
                )
            } catch (e: CancellationException) {
                formState.update { it.copy(isSaving = false) }
                throw e
            } catch (_: Throwable) {
                setSaveError("保存失败，请重试")
            }
        }
    }

    private fun performNewEntryReconciledSave(
        resolution: DraftDuplicateResolution,
        targetTransactionId: Long?,
        matchedPendingId: Long?,
        keepOpen: Boolean,
        currentHomeMonth: YearMonth,
        verifyDirectUpdateTarget: Boolean = false,
        onSaved: (savedMonth: YearMonth, keepOpen: Boolean) -> Unit,
    ) {
        val currentForm = formState.value
        val amountCents = evaluateAmountOrSetError(currentForm.expression) ?: return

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
                val (categoryId, selectedCategory) = resolveCategoryForSave(form)
                if (categoryId == null) {
                    setSaveError("当前无可用分类，请先在设置中恢复或新建分类")
                    return@launch
                }
                val occurredAt = LedgerDateTimeHelper.combineDateWithReferenceTime(
                    date = form.selectedDate,
                    referenceInstant = clock.instant(),
                    zoneId = zoneId,
                )

                var effectivePendingId = matchedPendingId
                if (verifyDirectUpdateTarget &&
                    resolution == DraftDuplicateResolution.UPDATE_EXISTING &&
                    targetTransactionId != null
                ) {
                    val signature = buildDedupSignature(
                        type = form.type,
                        amountCents = amountCents,
                        date = form.selectedDate,
                        categoryId = categoryId,
                        note = form.note,
                    )
                    if (lastCheckedSignature != signature) {
                        val freshMatch = querySingleMatch(
                            type = form.type,
                            amountCents = amountCents,
                            date = form.selectedDate,
                            occurredAt = occurredAt,
                            categoryName = selectedCategory?.name,
                            note = form.note,
                            hasTags = form.selectedTagIds.isNotEmpty(),
                        )
                        lastCheckedSignature = signature
                        if (freshMatch?.matchedTransaction?.id != targetTransactionId) {
                            formState.update {
                                it.copy(
                                    isSaving = false,
                                    duplicateMatch = freshMatch,
                                    errorMessage = "当前输入已变动，与原记录不再匹配，请重新核对",
                                )
                            }
                            return@launch
                        }
                        effectivePendingId = freshMatch.matchedPending?.id
                    }
                }

                commitNewEntryUnderLock(
                    form = form,
                    amountCents = amountCents,
                    categoryId = categoryId,
                    selectedCategory = selectedCategory,
                    occurredAt = occurredAt,
                    resolution = resolution,
                    targetTransactionId = targetTransactionId,
                    matchedPendingId = effectivePendingId,
                    keepOpen = keepOpen,
                    currentHomeMonth = currentHomeMonth,
                    onSaved = onSaved,
                )
            } catch (e: CancellationException) {
                formState.update { it.copy(isSaving = false) }
                throw e
            } catch (_: Throwable) {
                setSaveError("保存失败，请重试")
            }
        }
    }

    private suspend fun commitNewEntryUnderLock(
        form: QuickRecordFormState,
        amountCents: Long,
        categoryId: Long,
        selectedCategory: Category?,
        occurredAt: Long,
        resolution: DraftDuplicateResolution,
        targetTransactionId: Long?,
        matchedPendingId: Long?,
        keepOpen: Boolean,
        currentHomeMonth: YearMonth,
        onSaved: (savedMonth: YearMonth, keepOpen: Boolean) -> Unit,
    ) {
        val selectedCategoryName = selectedCategory?.name.orEmpty()
        val effectiveIsPeriodicFixed = form.periodicFixedOverride
            ?: (selectedCategory?.isPeriodicFixedDefault == true)

        val action = ReconcileDraftAction(
            key = MANUAL_DRAFT_KEY,
            resolution = resolution,
            type = form.type,
            amountCents = amountCents,
            categoryId = categoryId,
            note = form.note,
            occurredAt = occurredAt,
            timePrecision = DedupTimePrecision.DATE_ONLY,
            localDate = form.selectedDate,
            tagIds = form.selectedTagIds,
            source = TransactionSource.MANUAL,
            rawContent = null,
            isPeriodicFixed = effectiveIsPeriodicFixed,
            targetTransactionId = targetTransactionId,
            matchedPendingId = matchedPendingId,
        )

        when (val result = pendingCaptureRepository.commitReconciledDrafts(listOf(action))) {
            is ReconcileCommitResult.Success -> {
                val summary = result.summary
                summary.dismissedPendingIds.forEach { pendingId ->
                    autoCaptureNotifier?.cancelCaptureNotification(pendingId)
                }
                val savedMonth = summary.latestMonth
                    ?: LedgerDateTimeHelper.epochMillisToYearMonth(occurredAt, zoneId)
                cancelDedupCheck()

                if (keepOpen) {
                    val monthHint = if (savedMonth != currentHomeMonth) {
                        "（已记入 ${savedMonth.year}年${savedMonth.monthValue}月）"
                    } else {
                        ""
                    }
                    val actionVerb = if (resolution == DraftDuplicateResolution.UPDATE_EXISTING) "已更新原笔" else "已入账"
                    val pendingHint = if (summary.dismissedPendingCount > 0) {
                        " · 已核销待确认通知"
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
                            duplicateMatch = null,
                            duplicateConfirmDialog = null,
                            inlineNotice = "$actionVerb $selectedCategoryName ${LedgerCurrency.formatCents(amountCents)}$monthHint$pendingHint",
                        )
                    }
                    onSaved(savedMonth, true)
                } else {
                    formState.update {
                        it.copy(
                            isSaving = false,
                            errorMessage = null,
                            duplicateMatch = null,
                            duplicateConfirmDialog = null,
                        )
                    }
                    onSaved(savedMonth, false)
                }
            }
            is ReconcileCommitResult.Failure -> {
                setSaveError(result.reason)
            }
        }
    }

    private fun performEditSave(
        amountCents: Long,
        onSaved: (savedMonth: YearMonth, keepOpen: Boolean) -> Unit,
    ) {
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
        val editingId = form.editingTransactionId ?: return

        viewModelScope.launch {
            try {
                val (categoryId, selectedCategory) = resolveCategoryForSave(form)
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
                val effectiveIsPeriodicFixed = form.periodicFixedOverride
                    ?: (selectedCategory?.isPeriodicFixedDefault == true)

                when (
                    transactionRepository.updateTransaction(
                        id = editingId,
                        amountCents = amountCents,
                        type = form.type,
                        categoryId = categoryId,
                        note = form.note,
                        occurredAt = occurredAt,
                        tagIds = form.selectedTagIds,
                        isPeriodicFixed = effectiveIsPeriodicFixed,
                    )
                ) {
                    is SaveTransactionResult.Success -> {
                        formState.update { it.copy(isSaving = false, errorMessage = null) }
                        onSaved(savedMonth, false)
                    }
                    SaveTransactionResult.InvalidAmount -> setSaveError("金额无效")
                    SaveTransactionResult.CategoryNotFound -> setSaveError("所选分类不存在")
                    SaveTransactionResult.CategoryTypeMismatch -> setSaveError("分类与收支类型不匹配")
                    SaveTransactionResult.CategoryArchived -> setSaveError("已归档分类不可用于新建或改选")
                    SaveTransactionResult.TransactionNotFound -> setSaveError("该流水已被删除")
                    SaveTransactionResult.DuplicateExternalId -> setSaveError("重复流水标识")
                }
            } catch (e: CancellationException) {
                formState.update { it.copy(isSaving = false) }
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

    private fun scheduleDedupCheck() {
        val current = formState.value
        if (current.editingTransactionId != null) return
        dedupCheckJob?.cancel()

        val eval = AmountExpressionEvaluator.evaluate(current.expression)
        if (eval !is AmountEvalResult.Valid) {
            lastCheckedSignature = null
            if (current.duplicateMatch != null) {
                formState.update { it.copy(duplicateMatch = null) }
            }
            return
        }

        val mySeq = ++dedupCheckSeq
        dedupCheckJob = viewModelScope.launch {
            delay(DEDUP_CHECK_DEBOUNCE_MILLIS)
            val snapshot = formState.value
            if (snapshot.editingTransactionId != null || snapshot.isSaving) return@launch
            val amount = (AmountExpressionEvaluator.evaluate(snapshot.expression) as? AmountEvalResult.Valid)
                ?.amountCents ?: return@launch
            val (categoryId, selectedCategory) = resolveCategoryForSave(snapshot)
            val occurredAt = LedgerDateTimeHelper.combineDateWithReferenceTime(
                date = snapshot.selectedDate,
                referenceInstant = clock.instant(),
                zoneId = zoneId,
            )
            val signature = buildDedupSignature(
                type = snapshot.type,
                amountCents = amount,
                date = snapshot.selectedDate,
                categoryId = categoryId,
                note = snapshot.note,
            )
            val match = querySingleMatch(
                type = snapshot.type,
                amountCents = amount,
                date = snapshot.selectedDate,
                occurredAt = occurredAt,
                categoryName = selectedCategory?.name,
                note = snapshot.note,
                hasTags = snapshot.selectedTagIds.isNotEmpty(),
            )
            if (dedupCheckSeq != mySeq) return@launch
            lastCheckedSignature = signature
            formState.update {
                if (it.editingTransactionId != null) it else it.copy(duplicateMatch = match)
            }
        }
    }

    private suspend fun querySingleMatch(
        type: TransactionType,
        amountCents: Long,
        date: LocalDate,
        occurredAt: Long,
        categoryName: String?,
        note: String,
        hasTags: Boolean,
    ): DraftDuplicateMatch? =
        pendingCaptureRepository.findMatchesForDrafts(
            listOf(
                ReconcileDraftQuery(
                    key = MANUAL_DRAFT_KEY,
                    type = type,
                    amountCents = amountCents,
                    occurredAt = occurredAt,
                    timePrecision = DedupTimePrecision.DATE_ONLY,
                    localDate = date,
                    categoryName = categoryName,
                    note = note,
                    source = TransactionSource.MANUAL,
                    hasTags = hasTags,
                ),
            ),
        )[MANUAL_DRAFT_KEY]

    private fun cancelDedupCheck() {
        dedupCheckSeq++
        dedupCheckJob?.cancel()
        dedupCheckJob = null
        lastCheckedSignature = null
    }

    private fun buildDedupSignature(
        type: TransactionType,
        amountCents: Long,
        date: LocalDate,
        categoryId: Long?,
        note: String,
    ): String = "$type|$amountCents|$date|$categoryId|${note.trim()}"

    private fun evaluateAmountOrSetError(expression: String): Long? =
        when (val eval = AmountExpressionEvaluator.evaluate(expression)) {
            is AmountEvalResult.Valid -> eval.amountCents
            AmountEvalResult.Empty -> {
                formState.update { it.copy(errorMessage = "请输入金额") }
                null
            }
            AmountEvalResult.NonPositive -> {
                formState.update { it.copy(errorMessage = "金额必须大于 ¥0.00") }
                null
            }
            AmountEvalResult.InvalidSyntax -> {
                formState.update { it.copy(errorMessage = "算式格式无效") }
                null
            }
            AmountEvalResult.Overflow -> {
                formState.update { it.copy(errorMessage = "金额超出上限") }
                null
            }
        }

    private suspend fun resolveCategoryForSave(form: QuickRecordFormState): Pair<Long?, Category?> {
        val cachedActive = when (form.type) {
            TransactionType.EXPENSE -> expenseCategoriesFlow.value
            TransactionType.INCOME -> incomeCategoriesFlow.value
        }
        val activeForType = cachedActive.ifEmpty {
            categoryRepository.observeActiveByType(form.type).first()
        }
        val displayCategories = buildDisplayCategories(form, activeForType)
        val categoryId = resolveCategoryId(form, displayCategories)
        val selectedCategory = displayCategories.firstOrNull { it.id == categoryId }
        return categoryId to selectedCategory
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

    companion object {
        private const val MANUAL_DRAFT_KEY: String = "manual_quick_record"
        private const val DEDUP_CHECK_DEBOUNCE_MILLIS: Long = 180L
    }
}
