package com.finspark.app.capture

import com.finspark.app.data.repository.ConfirmCaptureResult
import com.finspark.app.data.repository.PendingCaptureRepository

sealed interface AutoCaptureActionOutcome {
    data object Confirmed : AutoCaptureActionOutcome
    data object Dismissed : AutoCaptureActionOutcome
    data object Undone : AutoCaptureActionOutcome
    data object RequiresInAppReview : AutoCaptureActionOutcome
    data object Ignored : AutoCaptureActionOutcome
}

/**
 * Pure DI action handler for notification quick-action buttons:
 * - Pending notifications: `确认入账` / `忽略` (always passes `allowSuspectedDuplicate = false`).
 * - Auto-committed notifications: `撤销` (deletes only `AUTO_NOTIFICATION` rows).
 */
class AutoCaptureActionHandler(
    private val pendingCaptureRepository: PendingCaptureRepository,
    private val notifier: AutoCaptureNotifier,
) {
    suspend fun handle(
        action: String?,
        targetId: Long,
    ): AutoCaptureActionOutcome {
        if (targetId <= 0L) return AutoCaptureActionOutcome.Ignored
        return when (action) {
            AutoCaptureNotificationHelper.ACTION_CONFIRM -> {
                when (
                    pendingCaptureRepository.confirmCapture(
                        captureId = targetId,
                        allowSuspectedDuplicate = false,
                    )
                ) {
                    is ConfirmCaptureResult.Confirmed,
                    ConfirmCaptureResult.AlreadyCommitted,
                    -> {
                        notifier.cancelCaptureNotification(targetId)
                        AutoCaptureActionOutcome.Confirmed
                    }
                    ConfirmCaptureResult.AlreadyHandled,
                    ConfirmCaptureResult.NotFound,
                    -> {
                        notifier.cancelCaptureNotification(targetId)
                        AutoCaptureActionOutcome.Ignored
                    }
                    ConfirmCaptureResult.RequiresInAppReview -> AutoCaptureActionOutcome.RequiresInAppReview
                    is ConfirmCaptureResult.Failed -> AutoCaptureActionOutcome.Ignored
                }
            }
            AutoCaptureNotificationHelper.ACTION_DISMISS -> {
                pendingCaptureRepository.dismissCapture(targetId)
                notifier.cancelCaptureNotification(targetId)
                AutoCaptureActionOutcome.Dismissed
            }
            AutoCaptureNotificationHelper.ACTION_UNDO_COMMITTED -> {
                val undone = pendingCaptureRepository.undoAutoCommittedTransaction(targetId)
                notifier.cancelCommittedNotification(targetId)
                if (undone) AutoCaptureActionOutcome.Undone else AutoCaptureActionOutcome.Ignored
            }
            else -> AutoCaptureActionOutcome.Ignored
        }
    }
}
