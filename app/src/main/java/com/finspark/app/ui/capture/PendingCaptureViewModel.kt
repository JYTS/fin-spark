package com.finspark.app.ui.capture

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.finspark.app.capture.AutoCaptureDeepLinkParser
import com.finspark.app.capture.AutoCaptureNotifier
import com.finspark.app.capture.DeepLinkParseResult
import com.finspark.app.data.local.db.PendingCaptureEntity
import com.finspark.app.data.repository.BatchConfirmResult
import com.finspark.app.data.repository.CategoryRepository
import com.finspark.app.data.repository.ConfirmCaptureResult
import com.finspark.app.data.repository.IngestCaptureResult
import com.finspark.app.data.repository.MergePendingResult
import com.finspark.app.data.repository.PendingCaptureRepository
import com.finspark.app.data.repository.PendingConflictInfo
import com.finspark.app.domain.model.Category
import com.finspark.app.domain.model.TransactionType
import java.time.YearMonth
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class PendingCaptureUiState(
    val items: List<PendingCaptureEntity> = emptyList(),
    val conflictsByCaptureId: Map<Long, PendingConflictInfo> = emptyMap(),
    val pendingCount: Int = 0,
    val expenseCategories: List<Category> = emptyList(),
    val incomeCategories: List<Category> = emptyList(),
    val focusedCaptureId: Long? = null,
    val isProcessing: Boolean = false,
) {
    val nonDuplicateCount: Int
        get() = items.count { !it.isSuspectedDuplicate }

    fun categoryNameFor(typeDbValue: String, categoryId: Long?): String? {
        if (categoryId == null) return null
        val list = if (typeDbValue == TransactionType.INCOME.dbValue) incomeCategories else expenseCategories
        return list.firstOrNull { it.id == categoryId }?.name
    }
}

sealed interface DeepLinkHandlingOutcome {
    data class OpenCapture(val captureId: Long) : DeepLinkHandlingOutcome
    data class Feedback(val message: String) : DeepLinkHandlingOutcome
}

@OptIn(ExperimentalCoroutinesApi::class)
class PendingCaptureViewModel(
    private val pendingCaptureRepository: PendingCaptureRepository,
    categoryRepository: CategoryRepository,
    private val deepLinkParser: AutoCaptureDeepLinkParser,
    private val notifier: AutoCaptureNotifier,
) : ViewModel() {

    private val focusedCaptureIdFlow = MutableStateFlow<Long?>(null)
    private val isProcessingFlow = MutableStateFlow(false)

    private val itemsAndConflictsFlow = combine(
        pendingCaptureRepository.observePending(),
        pendingCaptureRepository.observeLedgerChangeToken(),
    ) { items, _ -> items }
        .mapLatest { items ->
            val conflicts = pendingCaptureRepository.resolveConflictsForPendingCaptures(items)
            items to conflicts
        }

    val uiState: StateFlow<PendingCaptureUiState> = combine(
        itemsAndConflictsFlow,
        categoryRepository.observeActiveByType(TransactionType.EXPENSE),
        categoryRepository.observeActiveByType(TransactionType.INCOME),
        focusedCaptureIdFlow,
        isProcessingFlow,
    ) { (items, conflicts), expenseCats, incomeCats, focusedId, processing ->
        PendingCaptureUiState(
            items = items,
            conflictsByCaptureId = conflicts,
            pendingCount = items.size,
            expenseCategories = expenseCats,
            incomeCategories = incomeCats,
            focusedCaptureId = focusedId,
            isProcessing = processing,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = PendingCaptureUiState(),
    )

    fun requestFocus(captureId: Long) {
        focusedCaptureIdFlow.value = captureId
    }

    fun clearFocus() {
        focusedCaptureIdFlow.value = null
    }

    fun ingestDeepLink(
        uri: Uri,
        onResult: (DeepLinkHandlingOutcome) -> Unit,
    ) {
        viewModelScope.launch {
            when (val parsed = deepLinkParser.parse(uri)) {
                is DeepLinkParseResult.Invalid -> {
                    onResult(DeepLinkHandlingOutcome.Feedback(parsed.userMessage))
                }
                is DeepLinkParseResult.Success -> {
                    when (val ingest = pendingCaptureRepository.ingestDeepLink(parsed.record)) {
                        is IngestCaptureResult.Created -> {
                            focusedCaptureIdFlow.value = ingest.entity.id
                            onResult(DeepLinkHandlingOutcome.OpenCapture(ingest.entity.id))
                        }
                        is IngestCaptureResult.AlreadyPending -> {
                            focusedCaptureIdFlow.value = ingest.captureId
                            onResult(DeepLinkHandlingOutcome.OpenCapture(ingest.captureId))
                        }
                        IngestCaptureResult.AlreadyCommitted -> {
                            onResult(DeepLinkHandlingOutcome.Feedback("该链接对应的账单已入账"))
                        }
                        IngestCaptureResult.AlreadyDismissed -> {
                            onResult(DeepLinkHandlingOutcome.Feedback("该链接对应的账单此前已忽略"))
                        }
                        IngestCaptureResult.DroppedSameSourceDuplicate,
                        IngestCaptureResult.DroppedCrossSourceDuplicate,
                        -> {
                            onResult(DeepLinkHandlingOutcome.Feedback("检测到短时间重复记录，已自动忽略"))
                        }
                        is IngestCaptureResult.EnrichedExistingPending -> {
                            focusedCaptureIdFlow.value = ingest.entity.id
                            onResult(DeepLinkHandlingOutcome.OpenCapture(ingest.entity.id))
                        }
                        is IngestCaptureResult.EnrichedExistingTransaction -> {
                            onResult(DeepLinkHandlingOutcome.Feedback("已用更详细的商户信息补全现有账单"))
                        }
                    }
                }
            }
        }
    }

    fun confirmSingle(
        captureId: Long,
        amountCentsOverride: Long? = null,
        typeOverride: TransactionType? = null,
        categoryIdOverride: Long? = null,
        noteOverride: String? = null,
        occurredAtOverride: Long? = null,
        onConfirmed: (YearMonth) -> Unit = {},
        onMessage: (String) -> Unit = {},
    ) {
        viewModelScope.launch {
            isProcessingFlow.value = true
            try {
                when (
                    val result = pendingCaptureRepository.confirmCapture(
                        captureId = captureId,
                        amountCentsOverride = amountCentsOverride,
                        typeOverride = typeOverride,
                        categoryIdOverride = categoryIdOverride,
                        noteOverride = noteOverride,
                        occurredAtOverride = occurredAtOverride,
                        allowSuspectedDuplicate = true,
                    )
                ) {
                    is ConfirmCaptureResult.Confirmed -> {
                        notifier.cancelCaptureNotification(captureId)
                        if (focusedCaptureIdFlow.value == captureId) focusedCaptureIdFlow.value = null
                        onConfirmed(result.yearMonth)
                    }
                    ConfirmCaptureResult.AlreadyCommitted -> {
                        notifier.cancelCaptureNotification(captureId)
                        if (focusedCaptureIdFlow.value == captureId) focusedCaptureIdFlow.value = null
                        onMessage("该笔记录已入账")
                    }
                    ConfirmCaptureResult.AlreadyHandled,
                    ConfirmCaptureResult.NotFound,
                    -> {
                        notifier.cancelCaptureNotification(captureId)
                        if (focusedCaptureIdFlow.value == captureId) focusedCaptureIdFlow.value = null
                        onMessage("该待确认记录已处理")
                    }
                    ConfirmCaptureResult.RequiresInAppReview -> {
                        onMessage("疑似重复记录请点击「核对并入账」确认")
                    }
                    is ConfirmCaptureResult.Failed -> {
                        onMessage(result.reason)
                    }
                }
            } finally {
                isProcessingFlow.value = false
            }
        }
    }

    fun mergeIntoExisting(
        captureId: Long,
        targetTransactionId: Long,
        onMerged: (YearMonth) -> Unit = {},
        onMessage: (String) -> Unit = {},
    ) {
        if (!isProcessingFlow.compareAndSet(expect = false, update = true)) return
        viewModelScope.launch {
            try {
                when (
                    val result = pendingCaptureRepository.mergePendingIntoExistingTransaction(
                        captureId = captureId,
                        targetTransactionId = targetTransactionId,
                    )
                ) {
                    is MergePendingResult.Merged -> {
                        notifier.cancelCaptureNotification(captureId)
                        if (focusedCaptureIdFlow.value == captureId) focusedCaptureIdFlow.value = null
                        onMerged(result.yearMonth)
                        onMessage("已合并补全原记录（${result.categoryName}）")
                    }
                    MergePendingResult.CaptureNotPending -> {
                        notifier.cancelCaptureNotification(captureId)
                        if (focusedCaptureIdFlow.value == captureId) focusedCaptureIdFlow.value = null
                        onMessage("该待确认记录已处理")
                    }
                    MergePendingResult.TargetTransactionMissing -> {
                        onMessage("原账本记录已不存在，请核对后选择入账或忽略")
                    }
                    is MergePendingResult.Failed -> {
                        onMessage(result.reason)
                    }
                }
            } finally {
                isProcessingFlow.value = false
            }
        }
    }

    fun dismissSingle(
        captureId: Long,
        onDismissed: () -> Unit = {},
    ) {
        viewModelScope.launch {
            isProcessingFlow.value = true
            try {
                pendingCaptureRepository.dismissCapture(captureId)
                notifier.cancelCaptureNotification(captureId)
                if (focusedCaptureIdFlow.value == captureId) focusedCaptureIdFlow.value = null
                onDismissed()
            } finally {
                isProcessingFlow.value = false
            }
        }
    }

    fun confirmAllNonDuplicates(
        onCompleted: (BatchConfirmResult) -> Unit,
    ) {
        viewModelScope.launch {
            isProcessingFlow.value = true
            try {
                val result = pendingCaptureRepository.confirmAllNonDuplicatePending()
                result.confirmedIds.forEach { notifier.cancelCaptureNotification(it) }
                onCompleted(result)
            } finally {
                isProcessingFlow.value = false
            }
        }
    }
}
