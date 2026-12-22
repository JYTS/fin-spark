package com.finspark.app.capture

import com.finspark.app.data.repository.ConfirmCaptureResult
import com.finspark.app.data.repository.PendingCaptureRepository

sealed interface AutoCaptureActionOutcome {
    data object Confirmed : AutoCaptureActionOutcome
    data object Dismissed : AutoCaptureActionOutcome
    data object RequiresInAppReview : AutoCaptureActionOutcome
    data object Ignored : AutoCaptureActionOutcome
}

/**
 * Pure DI action handler for notification quick-action buttons (`确认入账` / `忽略`).
 * Always passes `allowSuspectedDuplicate = false` so suspected duplicates can never be
 * committed via a notification button.
 */
class AutoCaptureActionHandler(
    private val pendingCaptureRepository: PendingCaptureRepository,
    private val notifier: AutoCaptureNotifier,
) {
    suspend fun handle(
        action: String?,
        captureId: Long,
    ): AutoCaptureActionOutcome {
        if (captureId <= 0L) return AutoCaptureActionOutcome.Ignored
        return when (action) {
            AutoCaptureNotificationHelper.ACTION_CONFIRM -> {
                when (
                    pendingCaptureRepository.confirmCapture(
                        captureId = captureId,
                        allowSuspectedDuplicate = false,
                    )
                ) {
                    is ConfirmCaptureResult.Confirmed,
                    ConfirmCaptureResult.AlreadyCommitted,
                    -> {
                        notifier.cancelCaptureNotification(captureId)
                        AutoCaptureActionOutcome.Confirmed
                    }
                    ConfirmCaptureResult.AlreadyHandled,
                    ConfirmCaptureResult.NotFound,
                    -> {
                        notifier.cancelCaptureNotification(captureId)
                        AutoCaptureActionOutcome.Ignored
                    }
                    ConfirmCaptureResult.RequiresInAppReview -> AutoCaptureActionOutcome.RequiresInAppReview
                    is ConfirmCaptureResult.Failed -> AutoCaptureActionOutcome.Ignored
                }
            }
            AutoCaptureNotificationHelper.ACTION_DISMISS -> {
                pendingCaptureRepository.dismissCapture(captureId)
                notifier.cancelCaptureNotification(captureId)
                AutoCaptureActionOutcome.Dismissed
            }
            else -> AutoCaptureActionOutcome.Ignored
        }
    }
}
