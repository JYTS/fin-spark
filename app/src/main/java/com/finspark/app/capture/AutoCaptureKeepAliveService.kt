package com.finspark.app.capture

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.finspark.app.FinSparkApp
import com.finspark.app.MainActivity
import com.finspark.app.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Optional, default-OFF silent foreground service to reduce aggressive OEM background kills
 * while the user runs root-free notification auto-capture.
 */
class AutoCaptureKeepAliveService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ensureChannel()
        val openIntent = Intent(this, MainActivity::class.java).apply {
            this.flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentIntent = PendingIntent.getActivity(
            this,
            REQUEST_CODE_OPEN_APP,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("FinSpark 自动记账运行中")
            .setContentText("静默保持支付通知监听连接，可在「设置 → 自动记账」关闭")
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setVisibility(NotificationCompat.VISIBILITY_SECRET)
            .setOngoing(true)
            .setSilent(true)
            .setShowWhen(false)
            .setContentIntent(contentIntent)
            .build()

        val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else {
            0
        }

        val started = try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, fgsType)
            true
        } catch (_: Exception) {
            // Android 12-16 ForegroundServiceStartNotAllowedException / SecurityException / IllegalStateException
            stopSelf(startId)
            false
        }
        if (!started) {
            return START_NOT_STICKY
        }

        // On sticky system restart (intent == null), confirm user still has keep-alive enabled
        if (intent == null) {
            val app = applicationContext as? FinSparkApp
            if (app != null) {
                serviceScope.launch {
                    val config = runCatching {
                        app.container.encryptedSettingsStore.getAutoCaptureConfig()
                    }.getOrNull()
                    if (config == null || !config.enabled || !config.enableKeepAliveForegroundService) {
                        stopSelf(startId)
                    }
                }
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "自动记账后台保活",
            NotificationManager.IMPORTANCE_MIN,
        ).apply {
            description = "可选的静默常驻通知，用于减少系统清理导致自动记账监听掉线"
            setShowBadge(false)
            enableLights(false)
            enableVibration(false)
            setSound(null, null)
        }
        manager.createNotificationChannel(channel)
    }

    companion object {
        const val CHANNEL_ID: String = "finspark_keep_alive_v1"
        private const val NOTIFICATION_ID: Int = 60_001
        private const val REQUEST_CODE_OPEN_APP: Int = 60_002

        fun syncServiceState(context: Context, enabled: Boolean) {
            val appContext = context.applicationContext ?: context
            val intent = Intent(appContext, AutoCaptureKeepAliveService::class.java)
            runCatching {
                if (enabled) {
                    ContextCompat.startForegroundService(appContext, intent)
                } else {
                    appContext.stopService(intent)
                }
            }
        }
    }
}
