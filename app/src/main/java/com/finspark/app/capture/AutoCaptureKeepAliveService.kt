package com.finspark.app.capture

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.finspark.app.FinSparkApp
import com.finspark.app.quickentry.PersistentBarCoordinator
import com.finspark.app.quickentry.QuickEntrySummary
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Optional foreground service backing `NOTIFICATION_ID = 60_001`.
 * When both keep-alive and Quick-Record Bar are enabled, it displays the merged
 * Quick-Record Bar notification on `finspark_quick_bar_v1` (`IMPORTANCE_LOW`, `VISIBILITY_SECRET`).
 * Otherwise it displays the minimal keep-alive notification on `finspark_keep_alive_v1`.
 *
 * Calls `ServiceCompat.startForeground` synchronously in [onStartCommand] with ZERO
 * main-thread Room/DataStore blocking.
 */
class AutoCaptureKeepAliveService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        runningInstance = this
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        runningInstance = this
        if (intent?.action == ACTION_STOP_DETACH) {
            startRequested = false
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_DETACH)
            stopSelf(startId)
            return START_NOT_STICKY
        }

        val quickBarEnabled = intent?.getBooleanExtra(EXTRA_QUICK_BAR_ENABLED, false) == true
        val notification = if (quickBarEnabled) {
            val summary = QuickEntrySummary(
                todayExpenseCents = intent?.getLongExtra(EXTRA_TODAY_EXPENSE_CENTS, 0L) ?: 0L,
                todayRecordCount = intent?.getIntExtra(EXTRA_TODAY_RECORD_COUNT, 0) ?: 0,
                monthExpenseCents = intent?.getLongExtra(EXTRA_MONTH_EXPENSE_CENTS, 0L) ?: 0L,
            )
            val screenshotReady = intent?.getBooleanExtra(EXTRA_QUICK_SCREENSHOT_READY, false) == true
            PersistentBarCoordinator.buildQuickBarNotification(
                context = this,
                summary = summary,
                quickScreenshotReady = screenshotReady,
            )
        } else {
            PersistentBarCoordinator.buildKeepAliveNotification(this)
        }

        val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else {
            0
        }

        val started = try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, fgsType)
            true
        } catch (_: Exception) {
            stopSelf(startId)
            false
        }
        if (!started) {
            return START_NOT_STICKY
        }

        // On sticky system restart (intent == null), verify user still wants FGS and refresh live summary
        if (intent == null) {
            val app = applicationContext as? FinSparkApp
            if (app != null) {
                serviceScope.launch {
                    val autoConfig = runCatching {
                        app.container.encryptedSettingsStore.getAutoCaptureConfig()
                    }.getOrNull()
                    if (autoConfig == null || !autoConfig.enabled || !autoConfig.enableKeepAliveForegroundService) {
                        val quickConfig = runCatching {
                            app.container.encryptedSettingsStore.getQuickEntryConfig()
                        }.getOrNull()
                        if (quickConfig?.enableQuickRecordBar == true) {
                            ServiceCompat.stopForeground(this@AutoCaptureKeepAliveService, ServiceCompat.STOP_FOREGROUND_DETACH)
                        }
                        stopSelf(startId)
                        runCatching { app.container.persistentBarCoordinator.sync(allowStartFgs = false) }
                    } else {
                        runCatching { app.container.persistentBarCoordinator.refreshSummaryIfVisible() }
                    }
                }
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        if (runningInstance === this) {
            runningInstance = null
        }
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        const val CHANNEL_ID: String = PersistentBarCoordinator.CHANNEL_KEEP_ALIVE
        const val NOTIFICATION_ID: Int = PersistentBarCoordinator.NOTIFICATION_ID_BAR
        const val ACTION_STOP_DETACH: String = "com.finspark.app.ACTION_STOP_DETACH"

        private val serviceGeneration = AtomicLong(0L)

        @Volatile
        private var startRequested: Boolean = false

        @Volatile
        private var runningInstance: AutoCaptureKeepAliveService? = null

        const val EXTRA_QUICK_BAR_ENABLED: String = "com.finspark.app.EXTRA_QUICK_BAR_ENABLED"
        const val EXTRA_TODAY_EXPENSE_CENTS: String = "com.finspark.app.EXTRA_TODAY_EXPENSE_CENTS"
        const val EXTRA_MONTH_EXPENSE_CENTS: String = "com.finspark.app.EXTRA_MONTH_EXPENSE_CENTS"
        const val EXTRA_TODAY_RECORD_COUNT: String = "com.finspark.app.EXTRA_TODAY_RECORD_COUNT"
        const val EXTRA_QUICK_SCREENSHOT_READY: String = "com.finspark.app.EXTRA_QUICK_SCREENSHOT_READY"

        fun startOrUpdate(
            context: Context,
            quickBarEnabled: Boolean,
            summary: QuickEntrySummary?,
            quickScreenshotReady: Boolean,
        ): Boolean {
            val appContext = context.applicationContext
            val intent = Intent(appContext, AutoCaptureKeepAliveService::class.java).apply {
                putExtra(EXTRA_QUICK_BAR_ENABLED, quickBarEnabled)
                putExtra(EXTRA_TODAY_EXPENSE_CENTS, summary?.todayExpenseCents ?: 0L)
                putExtra(EXTRA_MONTH_EXPENSE_CENTS, summary?.monthExpenseCents ?: 0L)
                putExtra(EXTRA_TODAY_RECORD_COUNT, summary?.todayRecordCount ?: 0)
                putExtra(EXTRA_QUICK_SCREENSHOT_READY, quickScreenshotReady)
            }
            serviceGeneration.incrementAndGet()
            startRequested = true
            return try {
                ContextCompat.startForegroundService(appContext, intent)
                true
            } catch (_: Exception) {
                startRequested = false
                false
            }
        }

        fun stopAndDetach(context: Context) {
            val expectedGen = serviceGeneration.incrementAndGet()
            val instance = runningInstance
            if (instance != null) {
                startRequested = false
                val detachAction = Runnable {
                    if (runningInstance === instance && serviceGeneration.get() == expectedGen) {
                        runCatching {
                            ServiceCompat.stopForeground(instance, ServiceCompat.STOP_FOREGROUND_DETACH)
                        }
                        instance.stopSelf()
                    }
                }
                if (Looper.myLooper() == Looper.getMainLooper()) {
                    detachAction.run()
                } else {
                    Handler(Looper.getMainLooper()).post(detachAction)
                }
                return
            }
            if (!startRequested) {
                return
            }
            startRequested = false
            val appContext = context.applicationContext
            val intent = Intent(appContext, AutoCaptureKeepAliveService::class.java).apply {
                action = ACTION_STOP_DETACH
            }
            runCatching {
                appContext.startService(intent)
            }
        }

        fun stopSafely(context: Context) {
            serviceGeneration.incrementAndGet()
            startRequested = false
            val appContext = context.applicationContext
            try {
                appContext.stopService(Intent(appContext, AutoCaptureKeepAliveService::class.java))
            } catch (_: Exception) {
                // Ignore safely
            }
        }
    }
}
