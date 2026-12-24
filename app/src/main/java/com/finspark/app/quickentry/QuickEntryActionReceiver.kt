package com.finspark.app.quickentry

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.RemoteInput
import com.finspark.app.FinSparkApp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Handles explicit actions from the Quick-Record Bar and evening reminder notifications:
 * - `ACTION_QUICK_REPLY`: processes `RemoteInput` text with bounded timeout and ALWAYS clears spinner.
 * - `ACTION_QUICK_SCREENSHOT`: delegates to Option C on-demand accessibility screenshot service.
 *
 * Registered with `android:exported="false"`.
 */
class QuickEntryActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        val app = context.applicationContext as? FinSparkApp ?: return

        when (action) {
            QuickEntryConstants.ACTION_QUICK_SCREENSHOT -> {
                onQuickScreenshotTriggered?.invoke(app)
            }
            QuickEntryConstants.ACTION_QUICK_REPLY -> {
                val replyText = RemoteInput.getResultsFromIntent(intent)
                    ?.getCharSequence(QuickEntryConstants.KEY_QUICK_REPLY_TEXT)
                    ?.toString()
                    ?.trim()
                    .orEmpty()
                val sourceNotificationId = intent.getIntExtra(
                    QuickEntryConstants.EXTRA_SOURCE_NOTIFICATION_ID,
                    PersistentBarCoordinator.NOTIFICATION_ID_BAR,
                )
                val pendingResult = goAsync()
                RECEIVER_SCOPE.launch {
                    try {
                        if (replyText.isNotEmpty()) {
                            withTimeoutOrNull(GO_ASYNC_TIMEOUT_MILLIS) {
                                app.container.quickReplyProcessor.process(replyText)
                            }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        // Never log raw RemoteInput text
                    } finally {
                        try {
                            withContext(NonCancellable) {
                                withTimeoutOrNull(SPINNER_CLEAR_TIMEOUT_MILLIS) {
                                    if (sourceNotificationId == QuickEntryConstants.NOTIFICATION_ID_EVENING_REMINDER) {
                                        NotificationManagerCompat.from(app)
                                            .cancel(QuickEntryConstants.NOTIFICATION_ID_EVENING_REMINDER)
                                    } else {
                                        app.container.persistentBarCoordinator.refreshSummaryIfVisible()
                                    }
                                }
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            // Never let cleanup errors skip pendingResult.finish()
                        } finally {
                            pendingResult.finish()
                        }
                    }
                }
            }
        }
    }

    companion object {
        private const val GO_ASYNC_TIMEOUT_MILLIS: Long = 8_000L
        private const val SPINNER_CLEAR_TIMEOUT_MILLIS: Long = 1_000L
        private val RECEIVER_SCOPE = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        @Volatile
        internal var onQuickScreenshotTriggered: ((FinSparkApp) -> Unit)? = null
    }
}
