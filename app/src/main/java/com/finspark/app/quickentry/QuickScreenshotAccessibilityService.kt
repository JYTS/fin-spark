package com.finspark.app.quickentry

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import androidx.annotation.RequiresApi
import com.finspark.app.FinSparkApp
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Option C pure on-demand screenshot service (API 30+).
 *
 * Privacy invariants:
 * - `canRetrieveWindowContent="false"`: NEVER reads screen text or view hierarchy.
 * - `accessibilityEventTypes=""`: ZERO background event callbacks or polling.
 * - Only invokes `takeScreenshot()` when the user explicitly taps `截屏记`.
 * - Never writes screenshots to disk or gallery; passes a single-use in-memory token.
 */
class QuickScreenshotAccessibilityService : AccessibilityService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onServiceConnected() {
        super.onServiceConnected()
        activeInstance = this
        _isConnected.value = true
        notifyBarAvailabilityChanged()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Intentionally empty: zero event listening.
    }

    override fun onInterrupt() {
        // No continuous feedback.
    }

    override fun onUnbind(intent: Intent?): Boolean {
        if (activeInstance === this) {
            activeInstance = null
        }
        _isConnected.value = false
        notifyBarAvailabilityChanged()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        if (activeInstance === this) {
            activeInstance = null
        }
        _isConnected.value = false
        serviceScope.cancel()
        notifyBarAvailabilityChanged()
        super.onDestroy()
    }

    private fun notifyBarAvailabilityChanged() {
        val app = applicationContext as? FinSparkApp ?: return
        app.container.persistentBarCoordinator.scheduleSummaryRefresh()
    }

    fun captureAndOpenOverlay(
        app: FinSparkApp,
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            app.container.persistentBarCoordinator.notifyScreenshotNotice(
                title = "系统版本不支持一键截屏",
                body = "请升级至 Android 11 及以上，或改用「识图记」/「分享截图」",
            )
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            performGlobalAction(GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE)
        } else if (Build.VERSION.SDK_INT == Build.VERSION_CODES.R) {
            collapseShadeOnApi30()
        }
        serviceScope.launch {
            delay(SHADE_DISMISS_DELAY_MILLIS)
            takeScreenshotOnApi30(app)
        }
    }

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    private fun collapseShadeOnApi30() {
        // On Android 11 (API 30) BROADCAST_CLOSE_SYSTEM_DIALOGS did not exist yet;
        // safe to send inside the R-only branch to collapse shade/Control Center before screenshot.
        runCatching {
            sendBroadcast(Intent(Intent.ACTION_CLOSE_SYSTEM_DIALOGS))
        }
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun takeScreenshotOnApi30(app: FinSparkApp) {
        takeScreenshot(
            Display.DEFAULT_DISPLAY,
            mainExecutor,
            object : TakeScreenshotCallback {
                override fun onSuccess(screenshot: ScreenshotResult) {
                    serviceScope.launch {
                        val jpegBytes = try {
                            val buffer = screenshot.hardwareBuffer
                            val colorSpace = screenshot.colorSpace
                            var hardwareBitmap: Bitmap? = null
                            var softwareBitmap: Bitmap? = null
                            try {
                                hardwareBitmap = Bitmap.wrapHardwareBuffer(buffer, colorSpace)
                                if (hardwareBitmap == null) {
                                    null
                                } else {
                                    softwareBitmap = hardwareBitmap.copy(Bitmap.Config.ARGB_8888, false)
                                    if (softwareBitmap == null) {
                                        null
                                    } else {
                                        val out = ByteArrayOutputStream()
                                        val ok = softwareBitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
                                        if (!ok) null else out.toByteArray()
                                    }
                                }
                            } finally {
                                softwareBitmap?.let { if (!it.isRecycled) it.recycle() }
                                hardwareBitmap?.let { if (!it.isRecycled) it.recycle() }
                                buffer.close()
                            }
                        } catch (_: Throwable) {
                            null
                        }

                        if (jpegBytes == null || jpegBytes.isEmpty()) {
                            app.container.persistentBarCoordinator.notifyScreenshotNotice(
                                title = "截屏处理失败",
                                body = "请重试，或改用系统截屏后「分享 → FinSpark」",
                            )
                            return@launch
                        }

                        val token = QuickScreenshotHolder.put(jpegBytes)
                        // Always post a tappable fallback notice because Android 14-16 BAL / OEM ROMs
                        // may silently abort background startActivity() without throwing an exception.
                        app.container.persistentBarCoordinator.notifyScreenshotNotice(
                            title = "已截屏，点击进入 AI 识图",
                            body = "点击打开半屏确认卡完成记账",
                            screenshotToken = token,
                        )
                        val overlayIntent = Intent(this@QuickScreenshotAccessibilityService, QuickRecordOverlayActivity::class.java).apply {
                            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                            putExtra(QuickEntryConstants.EXTRA_START_TAB, QuickEntryConstants.TAB_AI_IMAGE)
                            putExtra(QuickEntryConstants.EXTRA_SCREENSHOT_TOKEN, token)
                        }
                        runCatching {
                            startActivity(overlayIntent)
                        }
                    }
                }

                override fun onFailure(errorCode: Int) {
                    val message = if (errorCode == ERROR_TAKE_SCREENSHOT_SECURE_WINDOW) {
                        "当前页面受系统隐私保护，无法截屏"
                    } else {
                        "截屏失败，请重试或改用选图识图"
                    }
                    app.container.persistentBarCoordinator.notifyScreenshotNotice(
                        title = "无法完成一键截屏",
                        body = message,
                    )
                }
            },
        )
    }

    companion object {
        private const val SHADE_DISMISS_DELAY_MILLIS: Long = 450L
        private const val JPEG_QUALITY: Int = 90

        @Volatile
        private var activeInstance: QuickScreenshotAccessibilityService? = null

        private val _isConnected = MutableStateFlow(false)
        val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

        fun isAvailable(): Boolean = activeInstance != null

        fun triggerFromReceiver(app: FinSparkApp) {
            val instance = activeInstance
            if (instance == null) {
                app.container.persistentBarCoordinator.notifyScreenshotNotice(
                    title = "一键截屏服务未连接",
                    body = "请前往「设置 → 快捷记账与通知栏」开启或重新连接无障碍服务",
                )
                return
            }
            instance.captureAndOpenOverlay(app)
        }
    }
}
