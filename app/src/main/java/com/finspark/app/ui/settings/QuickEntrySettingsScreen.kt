package com.finspark.app.ui.settings

import android.Manifest
import android.app.Activity
import android.app.TimePickerDialog
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.finspark.app.FinSparkApp
import com.finspark.app.capture.NotificationPermissionHelper
import com.finspark.app.data.local.prefs.QuickEntryConfig
import com.finspark.app.ui.theme.FinSparkDesign
import com.finspark.app.ui.theme.finSparkTopBarPadding
import com.finspark.app.ui.theme.tabularNums
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

@Composable
fun QuickEntrySettingsRoute(
    uiState: QuickEntrySettingsUiState,
    viewModel: QuickEntrySettingsViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val syncBar: () -> Unit = {
        val app = context.applicationContext as? FinSparkApp
        if (app != null) {
            scope.launch(Dispatchers.IO) {
                runCatching { app.container.persistentBarCoordinator.sync(allowStartFgs = true) }
            }
        }
    }

    val syncReminder: (QuickEntryConfig) -> Unit = { updated ->
        val app = context.applicationContext as? FinSparkApp
        if (app != null) {
            runCatching { app.container.eveningReminderScheduler.sync(updated) }
        }
    }

    val refreshPermissions: () -> Unit = {
        viewModel.refreshPermissionStatus(
            postNotificationsGranted = NotificationPermissionHelper.isPostNotificationsGranted(context),
        )
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        refreshPermissions()
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        viewModel.refreshPermissionStatus(granted)
        if (granted) {
            syncBar()
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val activity = context.findHostActivity()
            val canShowRationale = activity != null &&
                ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.POST_NOTIFICATIONS)
            if (!canShowRationale) {
                runCatching {
                    context.startActivity(NotificationPermissionHelper.buildAppNotificationSettingsIntent(context))
                }
            }
        }
    }

    QuickEntrySettingsScreen(
        uiState = uiState,
        onBack = onBack,
        onRequestNotificationPermission = {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        },
        onToggleQuickRecordBar = { enabled ->
            if (enabled && !uiState.isPostNotificationsGranted && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
            viewModel.setQuickRecordBarEnabled(enabled) { _ ->
                syncBar()
            }
        },
        onToggleQuickScreenshot = { enabled ->
            viewModel.setQuickScreenshotEnabled(enabled) { _ ->
                syncBar()
            }
        },
        onOpenAppDetails = {
            NotificationPermissionHelper.openAppDetailsSettings(context)
        },
        onOpenAccessibilitySettings = {
            NotificationPermissionHelper.openAccessibilitySettings(context)
        },
        onToggleEveningReminder = { enabled ->
            if (enabled && !uiState.isPostNotificationsGranted && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
            viewModel.setEveningReminderEnabled(enabled) { updated ->
                syncReminder(updated)
            }
        },
        onSelectEveningTime = { hour, minute ->
            viewModel.setEveningReminderTime(hour, minute) { updated ->
                syncReminder(updated)
            }
        },
        modifier = modifier,
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun QuickEntrySettingsScreen(
    uiState: QuickEntrySettingsUiState,
    onBack: () -> Unit,
    onRequestNotificationPermission: () -> Unit,
    onToggleQuickRecordBar: (Boolean) -> Unit,
    onToggleQuickScreenshot: (Boolean) -> Unit,
    onOpenAppDetails: () -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    onToggleEveningReminder: (Boolean) -> Unit,
    onSelectEveningTime: (hour: Int, minute: Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val config = uiState.config
    val formattedTime = "%02d:%02d".format(config.eveningReminderHour, config.eveningReminderMinute)

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .finSparkTopBarPadding(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = "返回",
                )
            }
            Text(
                text = "快捷记账与通知栏",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (!uiState.isPostNotificationsGranted) {
                Surface(
                    shape = RoundedCornerShape(FinSparkDesign.CardCorner),
                    color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.4f),
                    border = BorderStroke(FinSparkDesign.BorderWidth, MaterialTheme.colorScheme.error.copy(alpha = 0.4f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "尚未开启通知权限",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = "开启后才能显示常驻快捷条、一句话回执和每晚补记提醒。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        OutlinedButton(onClick = onRequestNotificationPermission) {
                            Text("去开启")
                        }
                    }
                }
            }

            // 1. Persistent Quick-Record Bar Card
            Surface(
                shape = RoundedCornerShape(FinSparkDesign.CardCorner),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(FinSparkDesign.BorderWidth, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "通知栏常驻快捷记账条",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = "解锁下拉直显今日/本月支出，挂「一句话记 / + 记一笔 / 识图记」；锁屏严格隐藏。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = config.enableQuickRecordBar,
                            onCheckedChange = onToggleQuickRecordBar,
                        )
                    }
                    if (uiState.isKeepAliveMerged) {
                        Surface(
                            shape = RoundedCornerShape(FinSparkDesign.ControlCorner),
                            color = MaterialTheme.colorScheme.primaryContainer,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = "已与「后台保活通知」合并为同一条常驻通知，不占双位置。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            )
                        }
                    }
                }
            }

            // 2. Option C On-Demand Screenshot Card (API 30+)
            Surface(
                shape = RoundedCornerShape(FinSparkDesign.CardCorner),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(FinSparkDesign.BorderWidth, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "一键截屏识图（可选无障碍）",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = "仅在点击通知栏「截屏记」时单次调用系统截屏，不读屏幕文字、不监听后台、不存相册。未开启时自动回退为「识图记」。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = config.enableQuickScreenshot,
                            onCheckedChange = onToggleQuickScreenshot,
                            enabled = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R,
                        )
                    }
                    if (config.enableQuickScreenshot) {
                        HorizontalDivider(
                            thickness = FinSparkDesign.BorderWidth,
                            color = MaterialTheme.colorScheme.outlineVariant,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "无障碍截屏服务状态",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                text = if (uiState.isQuickScreenshotConnected) "已连接" else "未开启",
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.SemiBold,
                                color = if (uiState.isQuickScreenshotConnected) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.error
                                },
                            )
                        }
                        Text(
                            text = "侧载安装首次开启步骤：① 点「应用信息」→ 右上角允许受限制的设置；② 点「前往无障碍」→ 开启 FinSpark 截屏记。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            OutlinedButton(
                                onClick = onOpenAppDetails,
                                modifier = Modifier.weight(1f),
                            ) {
                                Text("应用信息")
                            }
                            OutlinedButton(
                                onClick = onOpenAccessibilitySettings,
                                modifier = Modifier.weight(1f),
                            ) {
                                Text("前往无障碍")
                            }
                        }
                    }
                }
            }

            // 3. Evening Reminder Card
            Surface(
                shape = RoundedCornerShape(FinSparkDesign.CardCorner),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(FinSparkDesign.BorderWidth, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "每晚补记提醒",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = "每天到点汇总今日笔数与支出，并附带通知栏输入框方便随手补记。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = config.enableEveningReminder,
                            onCheckedChange = onToggleEveningReminder,
                        )
                    }
                    if (config.enableEveningReminder) {
                        HorizontalDivider(
                            thickness = FinSparkDesign.BorderWidth,
                            color = MaterialTheme.colorScheme.outlineVariant,
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = "提醒时间",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            val presets = listOf(20 to 30, 21 to 30, 22 to 0)
                            val matchesPreset = presets.any { (h, m) ->
                                config.eveningReminderHour == h && config.eveningReminderMinute == m
                            }
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                presets.forEach { (h, m) ->
                                    val selected = config.eveningReminderHour == h && config.eveningReminderMinute == m
                                    Surface(
                                        shape = CircleShape,
                                        color = if (selected) {
                                            MaterialTheme.colorScheme.primaryContainer
                                        } else {
                                            MaterialTheme.colorScheme.surfaceVariant
                                        },
                                        modifier = Modifier
                                            .clip(CircleShape)
                                            .clickable { onSelectEveningTime(h, m) },
                                    ) {
                                        Text(
                                            text = "%02d:%02d".format(h, m),
                                            style = MaterialTheme.typography.labelMedium.tabularNums(),
                                            color = if (selected) {
                                                MaterialTheme.colorScheme.onPrimaryContainer
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            },
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                        )
                                    }
                                }
                                Surface(
                                    shape = CircleShape,
                                    color = if (!matchesPreset) {
                                        MaterialTheme.colorScheme.primaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.surfaceVariant
                                    },
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .clickable {
                                            TimePickerDialog(
                                                context,
                                                { _, hour, minute -> onSelectEveningTime(hour, minute) },
                                                config.eveningReminderHour,
                                                config.eveningReminderMinute,
                                                true,
                                            ).show()
                                        },
                                ) {
                                    Text(
                                        text = if (matchesPreset) "自定义" else formattedTime,
                                        style = MaterialTheme.typography.labelMedium.tabularNums(),
                                        color = MaterialTheme.colorScheme.primary,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 4. Other Zero-Friction Entries Guide
            Surface(
                shape = RoundedCornerShape(FinSparkDesign.CardCorner),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(FinSparkDesign.BorderWidth, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "其他零打断入口",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = "1. 控制中心磁贴：下拉控制中心 → 编辑 → 添加「FinSpark 速记」，点一下即可弹出半屏速记。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = "2. 截屏分享识图：美团极速支付等无通知消费，截屏后点「分享 → FinSpark」自动弹出 AI 识图确认卡。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

private tailrec fun Context.findHostActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findHostActivity()
    else -> null
}

