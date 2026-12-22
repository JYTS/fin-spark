package com.finspark.app.capture

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.finspark.app.MainActivity
import com.finspark.app.R
import com.finspark.app.data.local.db.PendingCaptureEntity
import com.finspark.app.domain.model.LedgerCurrency
import com.finspark.app.domain.model.TransactionType

interface AutoCaptureNotifier {
    fun notifyPendingCapture(
        capture: PendingCaptureEntity,
        showQuickActions: Boolean,
    )

    fun cancelCaptureNotification(captureId: Long)
}

/**
 * Posts private, editable confirmation notifications for staged `pending_captures`.
 *
 * Security & redlines:
 * - Suspected duplicates NEVER get the 1-tap confirm action button; they must be reviewed in-app.
 * - Uses explicit Intents with `FLAG_IMMUTABLE` and unique per-capture requestCodes.
 * - `VISIBILITY_PRIVATE` hides transaction amounts on the lock screen.
 */
class AutoCaptureNotificationHelper(
    private val context: Context,
) : AutoCaptureNotifier {

    private val appContext: Context = context.applicationContext

    override fun notifyPendingCapture(
        capture: PendingCaptureEntity,
        showQuickActions: Boolean,
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.POST_NOTIFICATIONS,
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }

        ensureChannelExists()

        val openIntent = Intent(appContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_PENDING_CAPTURE_ID, capture.id)
        }
        val contentPendingIntent = PendingIntent.getActivity(
            appContext,
            requestCodeFor(capture.id, OFFSET_CONTENT),
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val amountFormatted = LedgerCurrency.formatCentsGrouped(capture.amountCents)
        val sign = if (capture.type == TransactionType.INCOME.dbValue) "+" else "-"
        val title = if (capture.isSuspectedDuplicate) {
            "疑似重复 · ${capture.sourceAppLabel} $sign$amountFormatted"
        } else {
            "待确认 · ${capture.sourceAppLabel} $sign$amountFormatted"
        }
        val body = buildString {
            if (capture.note.isNotBlank()) {
                append(capture.note)
            } else {
                append("点击核对分类与金额后入账")
            }
            if (capture.isSuspectedDuplicate) {
                append("（请进入应用核对是否重复）")
            }
        }

        val builder = NotificationCompat.Builder(appContext, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(body)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setAutoCancel(true)
            .setContentIntent(contentPendingIntent)

        // Never attach 1-tap confirm action for suspected duplicates
        if (showQuickActions && !capture.isSuspectedDuplicate) {
            val confirmIntent = Intent(appContext, AutoCaptureActionReceiver::class.java).apply {
                action = ACTION_CONFIRM
                putExtra(EXTRA_PENDING_CAPTURE_ID, capture.id)
            }
            val confirmPendingIntent = PendingIntent.getBroadcast(
                appContext,
                requestCodeFor(capture.id, OFFSET_CONFIRM),
                confirmIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            builder.addAction(0, "确认入账", confirmPendingIntent)

            val dismissIntent = Intent(appContext, AutoCaptureActionReceiver::class.java).apply {
                action = ACTION_DISMISS
                putExtra(EXTRA_PENDING_CAPTURE_ID, capture.id)
            }
            val dismissPendingIntent = PendingIntent.getBroadcast(
                appContext,
                requestCodeFor(capture.id, OFFSET_DISMISS),
                dismissIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            builder.addAction(0, "忽略", dismissPendingIntent)
        }

        NotificationManagerCompat.from(appContext)
            .notify(notificationIdFor(capture.id), builder.build())
    }

    override fun cancelCaptureNotification(captureId: Long) {
        NotificationManagerCompat.from(appContext).cancel(notificationIdFor(captureId))
    }

    private fun ensureChannelExists() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return
        val existing = manager.getNotificationChannel(CHANNEL_ID)
        if (existing != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "自动记账待确认",
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = "捕获到支付通知或外部记账链接时提醒您确认入账"
        }
        manager.createNotificationChannel(channel)
    }

    companion object {
        const val CHANNEL_ID: String = "finspark_auto_capture_v1"
        const val EXTRA_PENDING_CAPTURE_ID: String = "com.finspark.app.EXTRA_PENDING_CAPTURE_ID"
        const val ACTION_CONFIRM: String = "com.finspark.app.ACTION_AUTO_CAPTURE_CONFIRM"
        const val ACTION_DISMISS: String = "com.finspark.app.ACTION_AUTO_CAPTURE_DISMISS"

        private const val NOTIFICATION_ID_BASE: Int = 50_000
        private const val OFFSET_CONTENT: Int = 0
        private const val OFFSET_CONFIRM: Int = 1
        private const val OFFSET_DISMISS: Int = 2

        internal fun notificationIdFor(captureId: Long): Int =
            NOTIFICATION_ID_BASE + (captureId.toInt() and 0x0FFF_FFFF)

        internal fun requestCodeFor(captureId: Long, offset: Int): Int =
            (((captureId * 4L) + offset) and 0x7FFF_FFFFL).toInt()
    }
}
