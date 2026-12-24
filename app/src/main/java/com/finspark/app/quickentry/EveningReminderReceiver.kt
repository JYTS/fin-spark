package com.finspark.app.quickentry

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.RemoteInput
import androidx.core.content.ContextCompat
import com.finspark.app.FinSparkApp
import com.finspark.app.MainActivity
import com.finspark.app.R
import com.finspark.app.domain.model.LedgerCurrency
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Fires the daily evening quick-record reminder notification (`NOTIFICATION_ID = 60_010`)
 * with an inline `RemoteInput` ("随手补一笔") and strictly reschedules for tomorrow
 * with a `lastFiredLocalDate` anti-double-fire guard.
 */
class EveningReminderReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != QuickEntryConstants.ACTION_EVENING_REMINDER) return
        val app = context.applicationContext as? FinSparkApp ?: return
        val pendingResult = goAsync()

        RECEIVER_SCOPE.launch {
            try {
                withTimeoutOrNull(TIMEOUT_MILLIS) {
                    val config = app.container.encryptedSettingsStore.getQuickEntryConfig()
                    if (!config.enableEveningReminder) {
                        return@withTimeoutOrNull
                    }

                    // Always reschedule strictly for tomorrow to avoid same-evening double fires
                    app.container.eveningReminderScheduler.scheduleForTomorrow(
                        config.eveningReminderHour,
                        config.eveningReminderMinute,
                    )

                    val todayIso = Instant.ofEpochMilli(app.container.clock.millis())
                        .atZone(app.container.zoneId)
                        .toLocalDate()
                        .toString()
                    val lastFired = app.container.encryptedSettingsStore.getEveningReminderLastFiredDate()
                    if (lastFired == todayIso) {
                        return@withTimeoutOrNull
                    }

                    val summary = app.container.quickEntrySummaryProvider.loadSummary()
                    postReminderNotification(app, summary)
                    app.container.encryptedSettingsStore.setEveningReminderLastFiredDate(todayIso)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Ignore safely
            } finally {
                pendingResult.finish()
            }
        }
    }

    private fun postReminderNotification(
        context: Context,
        summary: QuickEntrySummary,
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        ensureChannel(context)

        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPendingIntent = PendingIntent.getActivity(
            context,
            QuickEntryConstants.REQUEST_CODE_EVENING_OPEN,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val remoteInput = RemoteInput.Builder(QuickEntryConstants.KEY_QUICK_REPLY_TEXT)
            .setLabel("如：晚饭烧烤 68")
            .build()
        val replyIntent = Intent(context, QuickEntryActionReceiver::class.java).apply {
            action = QuickEntryConstants.ACTION_QUICK_REPLY
            putExtra(
                QuickEntryConstants.EXTRA_SOURCE_NOTIFICATION_ID,
                QuickEntryConstants.NOTIFICATION_ID_EVENING_REMINDER,
            )
        }
        val replyPendingIntent = PendingIntent.getBroadcast(
            context,
            QuickEntryConstants.REQUEST_CODE_EVENING_REPLY,
            replyIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
        )
        val replyAction = NotificationCompat.Action.Builder(0, "随手补一笔", replyPendingIntent)
            .addRemoteInput(remoteInput)
            .setShowsUserInterface(false)
            .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_REPLY)
            .build()

        val expenseFormatted = LedgerCurrency.formatCentsGrouped(summary.todayExpenseCents)
        val title = "今日已记 ${summary.todayRecordCount} 笔 · 支出 $expenseFormatted"
        val body = "有现金或极速支付漏记吗？不用打开 App，点下面直接补一笔。"

        val notification = NotificationCompat.Builder(context, QuickEntryConstants.CHANNEL_EVENING_REMINDER)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(body)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setAutoCancel(true)
            .setContentIntent(openPendingIntent)
            .addAction(replyAction)
            .addAction(0, "打开看一眼", openPendingIntent)
            .build()

        NotificationManagerCompat.from(context)
            .notify(QuickEntryConstants.NOTIFICATION_ID_EVENING_REMINDER, notification)
    }

    companion object {
        private const val TIMEOUT_MILLIS: Long = 6_000L
        private val RECEIVER_SCOPE = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        fun ensureChannel(context: Context) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            if (manager.getNotificationChannel(QuickEntryConstants.CHANNEL_EVENING_REMINDER) != null) return
            val channel = NotificationChannel(
                QuickEntryConstants.CHANNEL_EVENING_REMINDER,
                "每晚补记提醒",
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                description = "每天定时汇总今日笔数与支出，并附带通知栏快捷补记输入框"
                lockscreenVisibility = Notification.VISIBILITY_PRIVATE
            }
            manager.createNotificationChannel(channel)
        }
    }
}
