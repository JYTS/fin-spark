package com.finspark.app.quickentry

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.finspark.app.FinSparkApp

/**
 * Dedicated Control Center tile for 1-tap `截屏记` (Option C).
 * If [QuickScreenshotAccessibilityService] is connected, triggers an on-demand screenshot
 * (collapsing Control Center first); otherwise opens [QuickRecordOverlayActivity] in image-picker mode.
 */
class QuickScreenshotTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        qsTile?.let { tile ->
            tile.state = Tile.STATE_INACTIVE
            tile.updateTile()
        }
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    override fun onClick() {
        super.onClick()
        unlockAndRun {
            val app = applicationContext as? FinSparkApp ?: return@unlockAndRun
            if (QuickScreenshotAccessibilityService.isAvailable()) {
                QuickScreenshotAccessibilityService.triggerFromReceiver(app)
                return@unlockAndRun
            }
            val intent = Intent(this, QuickRecordOverlayActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(QuickEntryConstants.EXTRA_START_TAB, QuickEntryConstants.TAB_AI_IMAGE)
                putExtra(QuickEntryConstants.EXTRA_AUTO_LAUNCH_PICKER, true)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val pendingIntent = PendingIntent.getActivity(
                    this,
                    QuickEntryConstants.REQUEST_CODE_BAR_IMAGE_PICK,
                    intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
                startActivityAndCollapse(pendingIntent)
            } else {
                @Suppress("DEPRECATION")
                startActivityAndCollapse(intent)
            }
        }
    }
}
