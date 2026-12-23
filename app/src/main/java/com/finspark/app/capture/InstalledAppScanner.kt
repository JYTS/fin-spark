package com.finspark.app.capture

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build

data class InstalledAppItem(
    val packageName: String,
    val appLabel: String,
)

/**
 * Loads launchable user-facing apps via `<queries>` (no `QUERY_ALL_PACKAGES` needed)
 * so users can add any niche bank or spending app to the auto-capture whitelist.
 * Always invoke on `Dispatchers.IO`.
 */
object InstalledAppScanner {

    fun loadSelectableApps(context: Context): List<InstalledAppItem> {
        val appContext = context.applicationContext ?: context
        val pm = appContext.packageManager
        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolveInfos = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.queryIntentActivities(launcherIntent, PackageManager.ResolveInfoFlags.of(0L))
            } else {
                @Suppress("DEPRECATION")
                pm.queryIntentActivities(launcherIntent, 0)
            }
        }.getOrDefault(emptyList())

        val selfPackage = appContext.packageName
        return resolveInfos
            .asSequence()
            .mapNotNull { info ->
                val pkg = info.activityInfo?.packageName?.trim()?.takeIf { it.isNotEmpty() }
                    ?: return@mapNotNull null
                if (pkg == selfPackage || pkg in PaymentSourceRegistry.ALL_BUILTIN_PACKAGES) {
                    return@mapNotNull null
                }
                val label = runCatching { info.loadLabel(pm).toString().trim() }
                    .getOrDefault("")
                    .ifBlank { pkg }
                InstalledAppItem(packageName = pkg, appLabel = label)
            }
            .distinctBy { it.packageName }
            .sortedBy { it.appLabel.lowercase() }
            .toList()
    }
}
