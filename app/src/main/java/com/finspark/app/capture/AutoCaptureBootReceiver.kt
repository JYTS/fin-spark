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
 * Restores [PaymentNotificationListener], merged persistent Quick-Record Bar / keep-alive FGS,
 * and daily evening reminder after reboot or app upgrade.
 * On `TIME_CHANGED` / `TIMEZONE_CHANGED`, only reschedules the evening reminder and refreshes
 * the persistent bar summary WITHOUT rebinding [PaymentNotificationListener].
 */
class AutoCaptureBootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        val isBootOrUpgrade = action == Intent.ACTION_BOOT_COMPLETED ||
            action == Intent.ACTION_MY_PACKAGE_REPLACED
        val isTimeChange = action == Intent.ACTION_TIME_CHANGED ||
            action == Intent.ACTION_TIMEZONE_CHANGED
        if (!isBootOrUpgrade && !isTimeChange) {
            return
        }

        val app = context.applicationContext as? FinSparkApp ?: return
        val pendingResult = goAsync()
        RECEIVER_SCOPE.launch {
            try {
                withTimeoutOrNull(TIMEOUT_MILLIS) {
                    if (isBootOrUpgrade) {
                        val autoConfig = app.container.encryptedSettingsStore.getAutoCaptureConfig()
                        if (autoConfig.enabled) {
                            PaymentNotificationListener.requestRebindSafely(app)
                        }
                        app.container.persistentBarCoordinator.sync(allowStartFgs = true)
                    } else {
                        app.container.persistentBarCoordinator.sync(allowStartFgs = false)
                    }
                    val quickConfig = app.container.encryptedSettingsStore.getQuickEntryConfig()
                    app.container.eveningReminderScheduler.sync(quickConfig)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Ignore safely on restricted background conditions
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
