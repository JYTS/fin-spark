package com.finspark.app.quickentry

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.widget.RemoteViews
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.RemoteInput
import androidx.core.content.ContextCompat
import com.finspark.app.MainActivity
import com.finspark.app.R
import com.finspark.app.capture.AutoCaptureKeepAliveService
import com.finspark.app.capture.PaymentNotificationListener
import com.finspark.app.data.local.prefs.EncryptedSettingsStore
import com.finspark.app.domain.model.LedgerCurrency
import com.finspark.app.ui.navigation.FinSparkRoutes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Single coordinator owning `NOTIFICATION_ID = 60_001` across all 4 states:
 * 1. Keep-alive ON + Quick bar ON  -> FGS backed by `finspark_quick_bar_v1` (`IMPORTANCE_LOW`, `VISIBILITY_SECRET`)
 * 2. Keep-alive ON + Quick bar OFF -> FGS backed by `finspark_keep_alive_v1` (`IMPORTANCE_MIN`, `VISIBILITY_SECRET`)
 * 3. Keep-alive OFF + Quick bar ON -> Stop FGS, post ongoing `60_001` directly via `NotificationManagerCompat`
 * 4. Both OFF                      -> Stop FGS and cancel `60_001`
 */
class PersistentBarCoordinator(
    private val context: Context,
    private val encryptedSettingsStore: EncryptedSettingsStore,
    private val summaryProvider: QuickEntrySummaryProvider,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) : QuickEntryFallbackNotifier {

    private val appContext: Context = context.applicationContext
    private val syncMutex = Mutex()
    private val refreshTrigger = MutableSharedFlow<Unit>(
        extraBufferCapacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

    init {
        @Suppress("OPT_IN_USAGE")
        scope.launch {
            refreshTrigger
                .debounce(SUMMARY_REFRESH_DEBOUNCE_MILLIS)
                .collect {
                    runCatching { refreshSummaryIfVisible() }
                }
        }
    }

    fun scheduleSummaryRefresh() {
        refreshTrigger.tryEmit(Unit)
    }

    suspend fun sync(allowStartFgs: Boolean) = syncMutex.withLock {
        val autoConfig = encryptedSettingsStore.getAutoCaptureConfig()
        val quickConfig = encryptedSettingsStore.getQuickEntryConfig()

        val keepAliveOn = autoConfig.enabled && autoConfig.enableKeepAliveForegroundService
        val quickBarOn = quickConfig.enableQuickRecordBar

        when {
            keepAliveOn && quickBarOn -> {
                val summary = summaryProvider.loadSummary()
                val screenshotReady = isQuickScreenshotReady(quickConfig.enableQuickScreenshot)
                if (allowStartFgs) {
                    val started = AutoCaptureKeepAliveService.startOrUpdate(
                        context = appContext,
                        quickBarEnabled = true,
                        summary = summary,
                        quickScreenshotReady = screenshotReady,
                    )
                    if (!started) {
                        postQuickBarNotification(summary, screenshotReady)
                    }
                } else {
                    postQuickBarNotification(summary, screenshotReady)
                }
            }
            keepAliveOn && !quickBarOn -> {
                if (allowStartFgs) {
                    AutoCaptureKeepAliveService.startOrUpdate(
                        context = appContext,
                        quickBarEnabled = false,
                        summary = null,
                        quickScreenshotReady = false,
                    )
                } else if (
                    Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                    ContextCompat.checkSelfPermission(
                        appContext,
                        Manifest.permission.POST_NOTIFICATIONS,
                    ) == PackageManager.PERMISSION_GRANTED
                ) {
                    ensureKeepAliveChannel(appContext)
                    val notification = buildKeepAliveNotification(appContext)
                    NotificationManagerCompat.from(appContext).notify(NOTIFICATION_ID_BAR, notification)
                }
            }
            !keepAliveOn && quickBarOn -> {
                AutoCaptureKeepAliveService.stopAndDetach(appContext)
                val summary = summaryProvider.loadSummary()
                postQuickBarNotification(summary, isQuickScreenshotReady(quickConfig.enableQuickScreenshot))
            }
            else -> {
                AutoCaptureKeepAliveService.stopSafely(appContext)
                NotificationManagerCompat.from(appContext).cancel(NOTIFICATION_ID_BAR)
            }
        }
    }

    /**
     * Updates `NOTIFICATION_ID = 60_001` in-place WITHOUT calling `startForegroundService()`.
     * Safe from background threads, BroadcastReceivers, and `finally` blocks clearing RemoteInput spinners.
     */
    suspend fun refreshSummaryIfVisible() = syncMutex.withLock {
        val quickConfig = encryptedSettingsStore.getQuickEntryConfig()
        if (!quickConfig.enableQuickRecordBar) return@withLock
        val summary = summaryProvider.loadSummary()
        postQuickBarNotification(summary, isQuickScreenshotReady(quickConfig.enableQuickScreenshot))
    }

    private fun postQuickBarNotification(
        summary: QuickEntrySummary,
        quickScreenshotReady: Boolean,
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.POST_NOTIFICATIONS,
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        ensureQuickBarChannel(appContext)
        val notification = buildQuickBarNotification(
            context = appContext,
            summary = summary,
            quickScreenshotReady = quickScreenshotReady,
        )
        NotificationManagerCompat.from(appContext).notify(NOTIFICATION_ID_BAR, notification)
    }

    override fun notifyParseFallback(prefillText: String, hasAiProfile: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.POST_NOTIFICATIONS,
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        ensureFallbackChannel(appContext)
        val overlayIntent = Intent(appContext, QuickRecordOverlayActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(QuickEntryConstants.EXTRA_START_TAB, if (hasAiProfile) QuickEntryConstants.TAB_AI_TEXT else QuickEntryConstants.TAB_MANUAL)
            putExtra(QuickEntryConstants.EXTRA_PREFILL_TEXT, prefillText.take(200))
        }
        val pi = PendingIntent.getActivity(
            appContext,
            QuickEntryConstants.REQUEST_CODE_FALLBACK_OPEN,
            overlayIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val title = if (hasAiProfile) "未能自动识别，点击在半屏继续" else "未匹配到金额，点击在半屏补记"
        val notification = NotificationCompat.Builder(appContext, QuickEntryConstants.CHANNEL_FALLBACK)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText("已保留你刚才输入的内容，点开即可编辑保存")
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()
        NotificationManagerCompat.from(appContext).notify(QuickEntryConstants.NOTIFICATION_ID_FALLBACK, notification)
    }

    override fun notifyMultiDraftStaged(count: Int) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.POST_NOTIFICATIONS,
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        ensureFallbackChannel(appContext)
        val inboxIntent = Intent(appContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(QuickEntryConstants.EXTRA_OPEN_ROUTE, FinSparkRoutes.PENDING_CAPTURES)
        }
        val pi = PendingIntent.getActivity(
            appContext,
            QuickEntryConstants.REQUEST_CODE_MULTI_DRAFT_OPEN,
            inboxIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(appContext, QuickEntryConstants.CHANNEL_FALLBACK)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("已拆出 $count 笔待确认记录")
            .setContentText("为避免误记，请点击进入待确认箱逐笔核对")
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()
        NotificationManagerCompat.from(appContext).notify(QuickEntryConstants.NOTIFICATION_ID_FALLBACK, notification)
    }

    override fun notifyScreenshotNotice(title: String, body: String, screenshotToken: String?) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.POST_NOTIFICATIONS,
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        ensureFallbackChannel(appContext)
        val contentIntent = if (screenshotToken != null) {
            Intent(appContext, QuickRecordOverlayActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(QuickEntryConstants.EXTRA_START_TAB, QuickEntryConstants.TAB_AI_IMAGE)
                putExtra(QuickEntryConstants.EXTRA_SCREENSHOT_TOKEN, screenshotToken)
            }
        } else {
            Intent(appContext, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
        }
        val pi = PendingIntent.getActivity(
            appContext,
            QuickEntryConstants.REQUEST_CODE_SCREENSHOT_NOTICE,
            contentIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(appContext, QuickEntryConstants.CHANNEL_FALLBACK)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(body)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()
        NotificationManagerCompat.from(appContext).notify(QuickEntryConstants.NOTIFICATION_ID_FALLBACK, notification)
    }

    fun cancelScreenshotNotice() {
        NotificationManagerCompat.from(appContext).cancel(QuickEntryConstants.NOTIFICATION_ID_FALLBACK)
    }

    private fun isQuickScreenshotReady(enabledInConfig: Boolean): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
            enabledInConfig &&
            quickScreenshotAvailabilityProvider()

    companion object {
        const val NOTIFICATION_ID_BAR: Int = 60_001
        const val CHANNEL_KEEP_ALIVE: String = "finspark_keep_alive_v1"
        const val CHANNEL_QUICK_BAR: String = "finspark_quick_bar_v2"
        private const val LEGACY_CHANNEL_QUICK_BAR_V1: String = "finspark_quick_bar_v1"
        private const val SUMMARY_REFRESH_DEBOUNCE_MILLIS: Long = 250L

        @Volatile
        internal var quickScreenshotAvailabilityProvider: () -> Boolean = { false }

        fun ensureKeepAliveChannel(context: Context) {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            if (manager.getNotificationChannel(CHANNEL_KEEP_ALIVE) != null) return
            val channel = NotificationChannel(
                CHANNEL_KEEP_ALIVE,
                "自动记账后台保活",
                NotificationManager.IMPORTANCE_MIN,
            ).apply {
                description = "可选的静默常驻通知，用于减少系统清理导致自动记账监听掉线"
                setShowBadge(false)
                enableLights(false)
                enableVibration(false)
                setSound(null, null)
                lockscreenVisibility = Notification.VISIBILITY_SECRET
            }
            manager.createNotificationChannel(channel)
        }

        fun ensureQuickBarChannel(context: Context) {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            if (manager.getNotificationChannel(LEGACY_CHANNEL_QUICK_BAR_V1) != null) {
                manager.deleteNotificationChannel(LEGACY_CHANNEL_QUICK_BAR_V1)
            }
            if (manager.getNotificationChannel(CHANNEL_QUICK_BAR) != null) return
            val channel = NotificationChannel(
                CHANNEL_QUICK_BAR,
                "快捷记账常驻条",
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                description = "解锁下拉直接显示今日/本月支出与快捷记账按钮，无声无震动且锁屏隐藏"
                setShowBadge(false)
                enableLights(false)
                enableVibration(false)
                setSound(null, null)
                lockscreenVisibility = Notification.VISIBILITY_SECRET
            }
            manager.createNotificationChannel(channel)
        }

        fun ensureFallbackChannel(context: Context) {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            if (manager.getNotificationChannel(QuickEntryConstants.CHANNEL_FALLBACK) != null) return
            val channel = NotificationChannel(
                QuickEntryConstants.CHANNEL_FALLBACK,
                "快捷记账提示",
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                description = "通知栏一句话记账未识别、多笔待确认或截屏提示"
                lockscreenVisibility = Notification.VISIBILITY_PRIVATE
            }
            manager.createNotificationChannel(channel)
        }

        fun buildKeepAliveNotification(context: Context): Notification {
            ensureKeepAliveChannel(context)
            val openIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val contentIntent = PendingIntent.getActivity(
                context,
                QuickEntryConstants.REQUEST_CODE_OPEN_APP,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            return NotificationCompat.Builder(context, CHANNEL_KEEP_ALIVE)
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
        }

        fun buildQuickBarNotification(
            context: Context,
            summary: QuickEntrySummary,
            quickScreenshotReady: Boolean,
        ): Notification {
            ensureQuickBarChannel(context)
            val openIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val contentIntent = PendingIntent.getActivity(
                context,
                QuickEntryConstants.REQUEST_CODE_OPEN_APP,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )

            val todayFormatted = LedgerCurrency.formatCentsGrouped(summary.todayExpenseCents)
            val monthFormatted = LedgerCurrency.formatCentsGrouped(summary.monthExpenseCents)
            val listenerStatus = if (PaymentNotificationListener.isConnected.value) " · 监听连接中" else ""
            val title = "今日 $todayFormatted · 本月支出 $monthFormatted"
            val body = "已记 ${summary.todayRecordCount} 笔$listenerStatus"

            // Action 1: RemoteInput "一句话记" (MUST be explicit + FLAG_MUTABLE on Android 12–16)
            val remoteInput = RemoteInput.Builder(QuickEntryConstants.KEY_QUICK_REPLY_TEXT)
                .setLabel("如：美团午饭 32.5")
                .build()
            val replyIntent = Intent(context, QuickEntryActionReceiver::class.java).apply {
                action = QuickEntryConstants.ACTION_QUICK_REPLY
                putExtra(QuickEntryConstants.EXTRA_SOURCE_NOTIFICATION_ID, NOTIFICATION_ID_BAR)
            }
            val replyPendingIntent = PendingIntent.getBroadcast(
                context,
                QuickEntryConstants.REQUEST_CODE_BAR_REPLY,
                replyIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
            )
            val replyAction = NotificationCompat.Action.Builder(0, "一句话记", replyPendingIntent)
                .addRemoteInput(remoteInput)
                .setShowsUserInterface(false)
                .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_REPLY)
                .build()

            // Action 2: "+ 记一笔" (Half-screen translucent overlay)
            val manualOverlayIntent = Intent(context, QuickRecordOverlayActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(QuickEntryConstants.EXTRA_START_TAB, QuickEntryConstants.TAB_MANUAL)
            }
            val manualPendingIntent = PendingIntent.getActivity(
                context,
                QuickEntryConstants.REQUEST_CODE_BAR_MANUAL,
                manualOverlayIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )

            // Action 3: "截屏记" (when Option C ready) OR "识图记" (picker fallback)
            val thirdLabel = if (quickScreenshotReady) "截屏记" else "识图记"
            val thirdPendingIntent = if (quickScreenshotReady) {
                val shotIntent = Intent(context, QuickEntryActionReceiver::class.java).apply {
                    action = QuickEntryConstants.ACTION_QUICK_SCREENSHOT
                }
                PendingIntent.getBroadcast(
                    context,
                    QuickEntryConstants.REQUEST_CODE_BAR_SCREENSHOT,
                    shotIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
            } else {
                val pickIntent = Intent(context, QuickRecordOverlayActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                    putExtra(QuickEntryConstants.EXTRA_START_TAB, QuickEntryConstants.TAB_AI_IMAGE)
                    putExtra(QuickEntryConstants.EXTRA_AUTO_LAUNCH_PICKER, true)
                }
                PendingIntent.getActivity(
                    context,
                    QuickEntryConstants.REQUEST_CODE_BAR_IMAGE_PICK,
                    pickIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
            }
            val thirdAction = NotificationCompat.Action.Builder(0, thirdLabel, thirdPendingIntent).build()

            val textOverlayIntent = Intent(context, QuickRecordOverlayActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(QuickEntryConstants.EXTRA_START_TAB, QuickEntryConstants.TAB_AI_TEXT)
            }
            val textOverlayPendingIntent = PendingIntent.getActivity(
                context,
                QuickEntryConstants.REQUEST_CODE_BAR_TEXT_OVERLAY,
                textOverlayIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )

            // Full-width RemoteViews matching the FinSpark card design (no DecoratedCustomViewStyle indent/whitespace)
            val statusLabel = if (PaymentNotificationListener.isConnected.value) "监听连接中" else "快捷记账"
            val compactViews = RemoteViews(context.packageName, R.layout.notification_quick_bar).apply {
                setTextViewText(R.id.tv_notif_brand, "FinSpark · 今日 ${summary.todayRecordCount} 笔")
                setTextViewText(R.id.tv_notif_status, statusLabel)
                setTextViewText(R.id.tv_notif_today, "今日 $todayFormatted · 本月支出 $monthFormatted")
                setTextViewText(R.id.btn_quick_shot, thirdLabel)
                setOnClickPendingIntent(R.id.btn_quick_text, textOverlayPendingIntent)
                setOnClickPendingIntent(R.id.btn_quick_manual, manualPendingIntent)
                setOnClickPendingIntent(R.id.btn_quick_shot, thirdPendingIntent)
            }

            return NotificationCompat.Builder(context, CHANNEL_QUICK_BAR)
                .setSmallIcon(R.drawable.ic_qs_quick_record)
                .setContentTitle(title)
                .setContentText(body)
                .setCustomContentView(compactViews)
                .setCustomBigContentView(compactViews)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setVisibility(NotificationCompat.VISIBILITY_SECRET)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setShowWhen(false)
                .setContentIntent(contentIntent)
                .addAction(replyAction)
                .addAction(0, "+ 记一笔", manualPendingIntent)
                .addAction(thirdAction)
                .build()
        }
    }
}
