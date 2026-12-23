package com.finspark.app.capture

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import com.finspark.app.FinSparkApp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Root-free NotificationListenerService capturing payment notifications into `pending_captures`.
 *
 * Safety & privacy:
 * - Reads notification extras strictly via `getCharSequence` (never `getString`, avoiding `SpannableString` crashes).
 * - Filters own package, group summaries, ongoing events, and foreground service notifications.
 * - Zero logging of raw notification title or content.
 */
class PaymentNotificationListener : NotificationListenerService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onListenerConnected() {
        super.onListenerConnected()
        _isConnected.value = true
        val app = applicationContext as? FinSparkApp ?: return
        serviceScope.launch {
            runCatching {
                val config = app.container.encryptedSettingsStore.getAutoCaptureConfig()
                AutoCaptureKeepAliveService.syncServiceState(
                    context = applicationContext,
                    enabled = config.enabled && config.enableKeepAliveForegroundService,
                )
            }
        }
    }

    override fun onListenerDisconnected() {
        _isConnected.value = false
        requestRebindSafely(applicationContext)
        super.onListenerDisconnected()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        val rawPackage = sbn.packageName ?: return
        if (rawPackage == applicationContext.packageName) return

        val notification = sbn.notification ?: return
        val flags = notification.flags
        if ((flags and Notification.FLAG_GROUP_SUMMARY) != 0) return
        if ((flags and Notification.FLAG_ONGOING_EVENT) != 0) return
        if ((flags and Notification.FLAG_FOREGROUND_SERVICE) != 0) return

        val extras = notification.extras ?: return
        val title = extractTitle(extras)
        val content = extractContent(notification, extras)
        if (title.isBlank() && content.isBlank()) return

        val isDebuggable = (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        val tag = sbn.tag
        val postTimeMillis = sbn.postTime
        val app = applicationContext as? FinSparkApp ?: return
        val processor = app.container.autoCaptureProcessor

        serviceScope.launch {
            try {
                processor.processNotification(
                    rawPackage = rawPackage,
                    tag = tag,
                    title = title,
                    content = content,
                    postTimeMillis = postTimeMillis,
                    isDebuggable = isDebuggable,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Swallow unexpected DB/OEM notification exceptions safely without logging notification text
            }
        }
    }

    override fun onDestroy() {
        _isConnected.value = false
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun extractTitle(extras: Bundle): String =
        extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
            ?: extras.getCharSequence(Notification.EXTRA_TITLE_BIG)?.toString()
            ?: extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString()
            ?: ""

    private fun extractContent(notification: Notification, extras: Bundle): String {
        extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()
            ?.takeIf { it.isNotBlank() }
            ?.let { return it }

        extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()
            ?.takeIf { it.isNotBlank() }
            ?.let { return it }

        val textLines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
        if (!textLines.isNullOrEmpty()) {
            val joined = textLines.mapNotNull { it?.toString()?.takeIf(String::isNotBlank) }
                .joinToString("\n")
            if (joined.isNotBlank()) return joined
        }

        val messagingStyle = NotificationCompat.MessagingStyle
            .extractMessagingStyleFromNotification(notification)
        val lastMessage = messagingStyle?.messages?.lastOrNull()?.text?.toString()
        return lastMessage.orEmpty()
    }

    companion object {
        private val _isConnected = MutableStateFlow(false)
        val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

        fun requestRebindSafely(context: Context): Boolean = runCatching {
            val appContext = context.applicationContext ?: context
            if (!NotificationPermissionHelper.isNotificationListenerGranted(appContext)) {
                return@runCatching false
            }
            requestRebind(ComponentName(appContext, PaymentNotificationListener::class.java))
            true
        }.getOrDefault(false)
    }
}
