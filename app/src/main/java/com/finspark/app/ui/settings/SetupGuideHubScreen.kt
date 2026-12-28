package com.finspark.app.ui.settings

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.PieChart
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.finspark.app.FinSparkApp
import com.finspark.app.capture.NotificationPermissionHelper
import com.finspark.app.ui.theme.CategoryIconBadge
import com.finspark.app.ui.theme.FinSparkDesign
import com.finspark.app.ui.theme.finSparkTopBarPadding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

private enum class SetupHubTab {
    CHECKLIST,
    GUIDE,
}

@Composable
fun SetupGuideHubRoute(
    uiState: SetupGuideUiState,
    viewModel: SetupGuideViewModel,
    onBack: () -> Unit,
    onRestartWizard: () -> Unit,
    onOpenAiSetupInWizard: () -> Unit,
    onOpenAiModelSettings: () -> Unit,
    onOpenAutoCaptureSettings: () -> Unit,
    onOpenQuickEntrySettings: () -> Unit,
    onOpenBackupSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val refreshPermissions: () -> Unit = {
        viewModel.refreshSystemStatus(
            postNotificationsGranted = NotificationPermissionHelper.isPostNotificationsGranted(context),
            listenerGranted = NotificationPermissionHelper.isNotificationListenerGranted(context),
            batteryOptimizationIgnored = NotificationPermissionHelper.isIgnoringBatteryOptimizations(context),
            isXiaomiDevice = NotificationPermissionHelper.isXiaomiDevice(),
        )
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        refreshPermissions()
    }

    val postNotificationLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        refreshPermissions()
        if (granted) {
            val app = context.applicationContext as? FinSparkApp
            if (app != null) {
                scope.launch(Dispatchers.IO) {
                    runCatching { app.container.persistentBarCoordinator.sync(allowStartFgs = true) }
                }
            }
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val activity = context.findHubHostActivity()
            val canShowRationale = activity != null &&
                ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.POST_NOTIFICATIONS)
            if (!canShowRationale) {
                runCatching {
                    context.startActivity(NotificationPermissionHelper.buildAppNotificationSettingsIntent(context))
                }
            }
        }
    }

    SetupGuideHubScreen(
        uiState = uiState,
        onBack = onBack,
        onRestartWizard = onRestartWizard,
        onRequestPostNotifications = {
            if (uiState.postNotificationsGranted || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                runCatching {
                    context.startActivity(NotificationPermissionHelper.buildAppNotificationSettingsIntent(context))
                }
            } else {
                postNotificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        },
        onOpenListenerSettings = {
            runCatching {
                context.startActivity(NotificationPermissionHelper.buildNotificationListenerSettingsIntent())
            }
        },
        onOpenBatteryOptimization = {
            NotificationPermissionHelper.openBatteryOptimizationSettings(context)
        },
        onOpenAutoStart = {
            NotificationPermissionHelper.openOemAutoStartSettings(context)
        },
        onOpenAppDetails = {
            NotificationPermissionHelper.openAppDetailsSettings(context)
        },
        onOpenAutoCaptureSettings = onOpenAutoCaptureSettings,
        onOpenQuickEntrySettings = onOpenQuickEntrySettings,
        onOpenAiEntry = {
            if (uiState.hasConfiguredAiProfile) {
                onOpenAiModelSettings()
            } else {
                onOpenAiSetupInWizard()
            }
        },
        onOpenAiModelSettings = onOpenAiModelSettings,
        onOpenBackupSettings = onOpenBackupSettings,
        modifier = modifier,
    )
}

@Composable
fun SetupGuideHubScreen(
    uiState: SetupGuideUiState,
    onBack: () -> Unit,
    onRestartWizard: () -> Unit,
    onRequestPostNotifications: () -> Unit,
    onOpenListenerSettings: () -> Unit,
    onOpenBatteryOptimization: () -> Unit,
    onOpenAutoStart: () -> Unit,
    onOpenAppDetails: () -> Unit,
    onOpenAutoCaptureSettings: () -> Unit,
    onOpenQuickEntrySettings: () -> Unit,
    onOpenAiEntry: () -> Unit,
    onOpenAiModelSettings: () -> Unit,
    onOpenBackupSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var activeTab by rememberSaveable { mutableStateOf(SetupHubTab.CHECKLIST) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .finSparkTopBarPadding()
            .navigationBarsPadding(),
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
                    tint = MaterialTheme.colorScheme.onSurface,
                )
            }
            Text(
                text = "配置中心与使用指南",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }

        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceVariant,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                SegmentChoiceButton(
                    label = "配置清单",
                    selected = activeTab == SetupHubTab.CHECKLIST,
                    onClick = { activeTab = SetupHubTab.CHECKLIST },
                    modifier = Modifier.weight(1f),
                )
                SegmentChoiceButton(
                    label = "功能指南",
                    selected = activeTab == SetupHubTab.GUIDE,
                    onClick = { activeTab = SetupHubTab.GUIDE },
                    modifier = Modifier.weight(1f),
                )
            }
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (activeTab == SetupHubTab.CHECKLIST) {
                ChecklistContent(
                    uiState = uiState,
                    onRestartWizard = onRestartWizard,
                    onRequestPostNotifications = onRequestPostNotifications,
                    onOpenListenerSettings = onOpenListenerSettings,
                    onOpenBatteryOptimization = onOpenBatteryOptimization,
                    onOpenAutoStart = onOpenAutoStart,
                    onOpenAutoCaptureSettings = onOpenAutoCaptureSettings,
                    onOpenQuickEntrySettings = onOpenQuickEntrySettings,
                    onOpenAiEntry = onOpenAiEntry,
                    onOpenBackupSettings = onOpenBackupSettings,
                )
            } else {
                GuideAccordionContent(
                    onOpenQuickEntrySettings = onOpenQuickEntrySettings,
                    onOpenAiModelSettings = onOpenAiModelSettings,
                    onOpenAppDetails = onOpenAppDetails,
                )
            }
        }
    }
}

@Composable
private fun ChecklistContent(
    uiState: SetupGuideUiState,
    onRestartWizard: () -> Unit,
    onRequestPostNotifications: () -> Unit,
    onOpenListenerSettings: () -> Unit,
    onOpenBatteryOptimization: () -> Unit,
    onOpenAutoStart: () -> Unit,
    onOpenAutoCaptureSettings: () -> Unit,
    onOpenQuickEntrySettings: () -> Unit,
    onOpenAiEntry: () -> Unit,
    onOpenBackupSettings: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(FinSparkDesign.CardCorner),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(FinSparkDesign.BorderWidth, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "重新走一遍新手向导",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = "换机或想重选记账方式时随时重启",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            OutlinedButton(onClick = onRestartWizard, shape = CircleShape) {
                Text("启动向导", style = MaterialTheme.typography.labelMedium)
            }
        }
    }

    ChecklistGroupCard(title = "系统权限与保活") {
        ChecklistRow(
            title = "通知发送权限",
            subtitle = "常驻快捷条与补记提醒必需",
            pillText = if (uiState.postNotificationsGranted) "已就绪" else "未开启",
            pillTone = if (uiState.postNotificationsGranted) SetupPillTone.SUCCESS else SetupPillTone.WARNING,
            onClick = onRequestPostNotifications,
        )
        ChecklistDivider()
        val listenerLabel = when {
            uiState.listenerGranted && uiState.isListenerConnected -> "已连接"
            uiState.listenerGranted -> "已授权待连接"
            else -> "未开启"
        }
        val listenerTone = when {
            uiState.listenerGranted && uiState.isListenerConnected -> SetupPillTone.SUCCESS
            uiState.listenerGranted -> SetupPillTone.NEUTRAL
            else -> SetupPillTone.WARNING
        }
        ChecklistRow(
            title = "通知使用权",
            subtitle = "免 Root 捕获微信/支付宝/银行通知",
            pillText = listenerLabel,
            pillTone = listenerTone,
            onClick = onOpenListenerSettings,
        )
        ChecklistDivider()
        ChecklistRow(
            title = "忽略电池优化",
            subtitle = "减少后台被系统休眠导致漏单",
            pillText = if (uiState.batteryOptimizationIgnored) "已忽略" else "可选",
            pillTone = if (uiState.batteryOptimizationIgnored) SetupPillTone.SUCCESS else SetupPillTone.NEUTRAL,
            onClick = onOpenBatteryOptimization,
        )
        ChecklistDivider()
        ChecklistRow(
            title = "厂商自启动",
            subtitle = if (uiState.isXiaomiDevice) "HyperOS / MIUI 建议开启" else "国产 ROM 建议开启",
            pillText = "去检查",
            pillTone = SetupPillTone.NEUTRAL,
            onClick = onOpenAutoStart,
        )
    }

    ChecklistGroupCard(title = "快捷记账入口") {
        ChecklistRow(
            title = "自动记账总开关",
            subtitle = "默认进待确认箱 + 10 秒跨源去重",
            pillText = if (uiState.autoCaptureConfig.enabled) "已开启" else "未开启",
            pillTone = if (uiState.autoCaptureConfig.enabled) SetupPillTone.SUCCESS else SetupPillTone.NEUTRAL,
            onClick = onOpenAutoCaptureSettings,
        )
        ChecklistDivider()
        ChecklistRow(
            title = "通知栏常驻快捷条",
            subtitle = "下拉直显支出 + 一句话记",
            pillText = if (uiState.quickEntryConfig.enableQuickRecordBar) "已开启" else "未开启",
            pillTone = if (uiState.quickEntryConfig.enableQuickRecordBar) SetupPillTone.SUCCESS else SetupPillTone.NEUTRAL,
            onClick = onOpenQuickEntrySettings,
        )
        ChecklistDivider()
        ChecklistRow(
            title = "一键截屏无障碍",
            subtitle = "仅点击磁贴时单次截屏，不存相册",
            pillText = if (uiState.isQuickScreenshotConnected) "已连接" else "可选",
            pillTone = if (uiState.isQuickScreenshotConnected) SetupPillTone.SUCCESS else SetupPillTone.NEUTRAL,
            onClick = onOpenQuickEntrySettings,
        )
        ChecklistDivider()
        val timeStr = "%02d:%02d".format(
            uiState.quickEntryConfig.eveningReminderHour,
            uiState.quickEntryConfig.eveningReminderMinute,
        )
        ChecklistRow(
            title = "每晚补记提醒",
            subtitle = "每天 $timeStr 汇总今日笔数与支出",
            pillText = if (uiState.quickEntryConfig.enableEveningReminder) "已开启" else "未开启",
            pillTone = if (uiState.quickEntryConfig.enableEveningReminder) SetupPillTone.SUCCESS else SetupPillTone.NEUTRAL,
            onClick = onOpenQuickEntrySettings,
        )
    }

    ChecklistGroupCard(title = "AI 能力与数据安全") {
        ChecklistRow(
            title = "默认 / 识图模型",
            subtitle = if (uiState.hasConfiguredAiProfile) {
                "当前：${uiState.configuredDefaultAiLabel ?: "已配置"}"
            } else {
                "推荐配置 DeepSeek ds-flash-low"
            },
            pillText = if (uiState.hasConfiguredAiProfile) "已就绪" else "未配置",
            pillTone = if (uiState.hasConfiguredAiProfile) SetupPillTone.SUCCESS else SetupPillTone.WARNING,
            onClick = onOpenAiEntry,
        )
        ChecklistDivider()
        ChecklistRow(
            title = "WebDAV 云端快照",
            subtitle = "换机与异地备份（本地仍支持 JSON/CSV）",
            pillText = if (uiState.hasConfiguredWebDav) "已配置" else "可选",
            pillTone = if (uiState.hasConfiguredWebDav) SetupPillTone.SUCCESS else SetupPillTone.NEUTRAL,
            onClick = onOpenBackupSettings,
        )
    }
}

@Composable
private fun ChecklistGroupCard(
    title: String,
    content: @Composable () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(FinSparkDesign.CardCorner),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(FinSparkDesign.BorderWidth, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 4.dp),
            )
            content()
        }
    }
}

@Composable
private fun ChecklistRow(
    title: String,
    subtitle: String,
    pillText: String,
    pillTone: SetupPillTone,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        SetupStatusPill(text = pillText, tone = pillTone)
    }
}

@Composable
private fun ChecklistDivider() {
    HorizontalDivider(
        thickness = FinSparkDesign.BorderWidth,
        color = MaterialTheme.colorScheme.outlineVariant,
    )
}

@Composable
private fun GuideAccordionContent(
    onOpenQuickEntrySettings: () -> Unit,
    onOpenAiModelSettings: () -> Unit,
    onOpenAppDetails: () -> Unit,
) {
    var expandedId by rememberSaveable { mutableStateOf("methods") }

    GuideAccordionCard(
        id = "methods",
        expandedId = expandedId,
        onToggle = { expandedId = if (expandedId == "methods") "" else "methods" },
        iconKey = "food",
        icon = Icons.Rounded.Bolt,
        title = "5 种记账姿势",
        body = "① 手动算式键盘（支持 18+6.5 与固定收支）\n② 通知栏下拉「一句话记」\n③ 控制中心双磁贴（FinSpark 速记 / 截屏记）\n④ 截屏后「分享 → FinSpark」AI 识图\n⑤ 微信/支付宝/银行通知自动捕获",
        ctaLabel = "去快捷记账设置",
        onCtaClick = onOpenQuickEntrySettings,
    )

    GuideAccordionCard(
        id = "stats",
        expandedId = expandedId,
        onToggle = { expandedId = if (expandedId == "stats") "" else "stats" },
        iconKey = "salary",
        icon = Icons.Rounded.PieChart,
        title = "首页与统计隐藏技巧",
        body = "首页总览卡右上角可切换「分类彩环 ⇄ 月度消费热力图」；统计页顶部切换「支出 | 收入 | 结余」（支出默认看「仅日常」，收入默认「全部」），右上可随时切换「全部/仅日常/仅固定」，支持左右滑动切周期、多选分类与横屏全屏柱图。",
        ctaLabel = null,
        onCtaClick = null,
    )

    GuideAccordionCard(
        id = "ai",
        expandedId = expandedId,
        onToggle = { expandedId = if (expandedId == "ai") "" else "ai" },
        iconKey = "entertainment",
        icon = Icons.Rounded.AutoAwesome,
        title = "Spark AI 玩法与撤销",
        body = "「对话」支持查账与受控批量修改（逐项审批 + LIFO 撤销）；「记账」可一次解析多笔文字/截图；「洞察」结合近 3–4 月识别疑似订阅。支持添加「AI 持久化规则」（顶栏/设置或直接对话提案添加），截图/文字记账、对话与洞察全局生效。新手推荐配置 DeepSeek ds-flash-low。",
        ctaLabel = "去配置 AI 模型",
        onCtaClick = onOpenAiModelSettings,
    )

    GuideAccordionCard(
        id = "faq",
        expandedId = expandedId,
        onToggle = { expandedId = if (expandedId == "faq") "" else "faq" },
        iconKey = "daily",
        icon = Icons.Rounded.Shield,
        title = "常见避坑 FAQ",
        body = "• 侧载安装开关灰显：打开「应用信息」→ 右上角允许受限制的设置。\n• 微信/支付宝未抓到：确认系统通知未隐藏内容，并在自动记账里点击「断连重连」。\n• 安全红线：被动监听默认进待确认箱，AI 兜底与疑似重复永不自动入库。\n• 换机迁移：设置 → 备份中导出 JSON 或使用加密 WebDAV。",
        ctaLabel = "打开应用信息",
        onCtaClick = onOpenAppDetails,
    )
}

@Composable
private fun GuideAccordionCard(
    id: String,
    expandedId: String,
    onToggle: () -> Unit,
    iconKey: String,
    icon: ImageVector,
    title: String,
    body: String,
    ctaLabel: String?,
    onCtaClick: (() -> Unit)?,
) {
    val expanded = expandedId == id
    Surface(
        shape = RoundedCornerShape(FinSparkDesign.CardCorner),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(FinSparkDesign.BorderWidth, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggle),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                CategoryIconBadge(
                    iconKey = iconKey,
                    overrideIcon = icon,
                    size = 38.dp,
                    iconSize = 20.dp,
                )
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                Icon(
                    imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = if (expanded) "收起" else "展开",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            AnimatedVisibility(visible = expanded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    HorizontalDivider(
                        thickness = FinSparkDesign.BorderWidth,
                        color = MaterialTheme.colorScheme.outlineVariant,
                    )
                    Text(
                        text = body,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (ctaLabel != null && onCtaClick != null) {
                        OutlinedButton(onClick = onCtaClick, shape = CircleShape) {
                            Text(ctaLabel, style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }
        }
    }
}

private tailrec fun Context.findHubHostActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findHubHostActivity()
    else -> null
}
