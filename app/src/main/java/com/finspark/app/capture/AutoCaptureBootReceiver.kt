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
 * Rebinds [PaymentNotificationListener] and restores optional [AutoCaptureKeepAliveService]
 * after device reboot or app update.
 */
class AutoCaptureBootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED && action != Intent.ACTION_MY_PACKAGE_REPLACED) {
            return
        }
        val app = context.applicationContext as? FinSparkApp ?: return
        val pendingResult = goAsync()
        RECEIVER_SCOPE.launch {
            try {
                withTimeoutOrNull(TIMEOUT_MILLIS) {
                    val config = app.container.encryptedSettingsStore.getAutoCaptureConfig()
                    if (config.enabled) {
                        PaymentNotificationListener.requestRebindSafely(app)
                        if (config.enableKeepAliveForegroundService) {
                            AutoCaptureKeepAliveService.syncServiceState(app, true)
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Ignore safely on restricted background boot conditions
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        private const val TIMEOUT_MILLIS: Long = 6_000L
        private val RECEIVER_SCOPE = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}
