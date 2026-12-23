package com.finspark.app.capture

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.finspark.app.FinSparkApp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Handles notification quick-action buttons (`确认入账` / `忽略` / `撤销`).
 * Registered with `android:exported="false"`.
 */
class AutoCaptureActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        val targetId = if (action == AutoCaptureNotificationHelper.ACTION_UNDO_COMMITTED) {
            intent.getLongExtra(AutoCaptureNotificationHelper.EXTRA_EDIT_TRANSACTION_ID, -1L)
        } else {
            intent.getLongExtra(AutoCaptureNotificationHelper.EXTRA_PENDING_CAPTURE_ID, -1L)
        }
        if (targetId <= 0L) return

        val app = context.applicationContext as? FinSparkApp ?: return
        val handler = app.container.autoCaptureActionHandler
        val pendingResult = goAsync()

        RECEIVER_SCOPE.launch {
            try {
                withTimeoutOrNull(TIMEOUT_MILLIS) {
                    handler.handle(action = action, targetId = targetId)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Swallow unexpected DB/OEM notification exceptions safely without logging sensitive text
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        private const val TIMEOUT_MILLIS: Long = 8_000L
        private val RECEIVER_SCOPE = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}
