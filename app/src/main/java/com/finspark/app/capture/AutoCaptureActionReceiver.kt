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
 * Handles opt-in notification quick-action buttons (`确认入账` / `忽略`).
 * Registered with `android:exported="false"`.
 */
class AutoCaptureActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        val captureId = intent.getLongExtra(AutoCaptureNotificationHelper.EXTRA_PENDING_CAPTURE_ID, -1L)
        if (captureId <= 0L) return

        val app = context.applicationContext as? FinSparkApp ?: return
        val handler = app.container.autoCaptureActionHandler
        val pendingResult = goAsync()

        RECEIVER_SCOPE.launch {
            try {
                withTimeoutOrNull(TIMEOUT_MILLIS) {
                    handler.handle(action = action, captureId = captureId)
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
