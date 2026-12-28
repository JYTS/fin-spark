package com.finspark.app.capture

import android.Manifest
import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.net.toUri

object NotificationPermissionHelper {

    fun isNotificationListenerGranted(context: Context): Boolean =
        NotificationManagerCompat.getEnabledListenerPackages(context)
            .contains(context.packageName)

    fun isPostNotificationsGranted(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS,
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun isIgnoringBatteryOptimizations(context: Context): Boolean {
        val pm = context.applicationContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
            ?: return false
        return runCatching { pm.isIgnoringBatteryOptimizations(context.packageName) }
            .getOrDefault(false)
    }

    fun isXiaomiDevice(): Boolean {
        val manufacturer = Build.MANUFACTURER.orEmpty()
        val brand = Build.BRAND.orEmpty()
        return manufacturer.contains("xiaomi", ignoreCase = true) ||
            manufacturer.contains("redmi", ignoreCase = true) ||
            manufacturer.contains("poco", ignoreCase = true) ||
            brand.contains("xiaomi", ignoreCase = true) ||
            brand.contains("redmi", ignoreCase = true) ||
            brand.contains("poco", ignoreCase = true)
    }

    fun buildNotificationListenerSettingsIntent(): Intent =
        Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)

    fun buildAppNotificationSettingsIntent(context: Context): Intent =
        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
            putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        }

    fun buildAppDetailsSettingsIntent(context: Context): Intent =
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = "package:${context.packageName}".toUri()
        }

    @SuppressLint("BatteryLife")
    fun buildRequestIgnoreBatteryOptimizationsIntent(context: Context): Intent {
        val directIntent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
            data = "package:${context.packageName}".toUri()
        }
        return if (directIntent.resolveActivity(context.packageManager) != null) {
            directIntent
        } else {
            Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
        }
    }

    fun openBatteryOptimizationSettings(context: Context) {
        val primary = buildRequestIgnoreBatteryOptimizationsIntent(context)
        val started = runCatching { context.startActivity(primary); true }.getOrDefault(false)
        if (!started) {
            runCatching {
                context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            }.onFailure {
                runCatching { context.startActivity(buildAppDetailsSettingsIntent(context)) }
            }
        }
    }

    /**
     * Resolves a best-effort OEM auto-start management intent (Xiaomi/HyperOS, Huawei/Honor,
     * OPPO/OnePlus, vivo) requiring exported + permissionless activity, and safely falls back
     * to App Details Settings if unavailable.
     */
    fun buildOemAutoStartIntent(context: Context): Intent {
        val candidates = listOf(
            ComponentName(
                "com.miui.securitycenter",
                "com.miui.permcenter.autostart.AutoStartManagementActivity",
            ),
            ComponentName(
                "com.huawei.systemmanager",
                "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
            ),
            ComponentName(
                "com.hihonor.systemmanager",
                "com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
            ),
            ComponentName(
                "com.coloros.safecenter",
                "com.coloros.safecenter.permission.startup.StartupAppListActivity",
            ),
            ComponentName(
                "com.oppo.safe",
                "com.oppo.safe.permission.startup.StartupAppListActivity",
            ),
            ComponentName(
                "com.iqoo.secure",
                "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity",
            ),
            ComponentName(
                "com.vivo.permissionmanager",
                "com.vivo.permissionmanager.activity.BgStartUpManagerActivity",
            ),
        )
        val pm = context.packageManager
        for (component in candidates) {
            val intent = Intent().apply { this.component = component }
            val resolved = runCatching { pm.resolveActivity(intent, 0) }.getOrNull()
            val launchable = resolved?.activityInfo?.let { it.exported && it.permission == null } == true
            if (launchable) {
                return intent
            }
        }
        return buildAppDetailsSettingsIntent(context)
    }

    fun openOemAutoStartSettings(context: Context) {
        val primary = buildOemAutoStartIntent(context)
        val started = runCatching { context.startActivity(primary); true }.getOrDefault(false)
        if (!started) {
            runCatching { context.startActivity(buildAppDetailsSettingsIntent(context)) }
        }
    }

    fun openAppDetailsSettings(context: Context) {
        runCatching { context.startActivity(buildAppDetailsSettingsIntent(context)) }
    }

    fun openAccessibilitySettings(context: Context) {
        val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
        val started = runCatching { context.startActivity(intent); true }.getOrDefault(false)
        if (!started) {
            runCatching { context.startActivity(buildAppDetailsSettingsIntent(context)) }
        }
    }
}
