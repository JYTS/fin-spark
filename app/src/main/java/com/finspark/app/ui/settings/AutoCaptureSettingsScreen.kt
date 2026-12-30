package com.finspark.app.ui.settings

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.app.ActivityCompat
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Inbox
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.compose.runtime.rememberCoroutineScope
import com.finspark.app.FinSparkApp
import com.finspark.app.capture.InstalledAppItem
import com.finspark.app.capture.InstalledAppScanner
import com.finspark.app.capture.NotificationPermissionHelper
import com.finspark.app.capture.PaymentNotificationListener
import com.finspark.app.data.local.prefs.AutoCaptureConfig
import com.finspark.app.ui.theme.FinSparkDesign
import com.finspark.app.ui.theme.finSparkTopBarPadding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val DEEPLINK_TEMPLATE =
    "finspark://record?type=EXPENSE&amount=28.50&category=餐饮&note=瑞幸咖啡"

@Composable
fun AutoCaptureSettingsRoute(
    uiState: AutoCaptureSettingsUiState,
    viewModel: AutoCaptureSettingsViewModel,
    onBack: () -> Unit,
    onOpenPendingCaptures: () -> Unit,
    onOpenAiModelSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val syncPersistentBar: () -> Unit = {
        val app = context.applicationContext as? FinSparkApp
        if (app != null) {
            coroutineScope.launch(Dispatchers.IO) {
                runCatching { app.container.persistentBarCoordinator.sync(allowStartFgs = true) }
            }
        }
    }
    val clipboard = LocalClipboardManager.current

    val postNotificationLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        val listenerGranted = NotificationPermissionHelper.isNotificationListenerGranted(context)
        val postGranted = NotificationPermissionHelper.isPostNotificationsGranted(context)
        viewModel.refreshPermissionStatus(
            listenerGranted = listenerGranted,
            postNotificationsGranted = postGranted,
            batteryOptimizationIgnored = NotificationPermissionHelper.isIgnoringBatteryOptimizations(context),
        )
        if (!granted && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val activity = context.findActivity()
            val canShowRationale = activity != null &&
                ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.POST_NOTIFICATIONS)
            if (!canShowRationale) {
                context.startActivity(NotificationPermissionHelper.buildAppNotificationSettingsIntent(context))
            }
        }
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        viewModel.refreshPermissionStatus(
            listenerGranted = NotificationPermissionHelper.isNotificationListenerGranted(context),
            postNotificationsGranted = NotificationPermissionHelper.isPostNotificationsGranted(context),
            batteryOptimizationIgnored = NotificationPermissionHelper.isIgnoringBatteryOptimizations(context),
        )
    }

    AutoCaptureSettingsScreen(
        uiState = uiState,
        onBack = onBack,
        onOpenListenerSettings = {
            context.startActivity(NotificationPermissionHelper.buildNotificationListenerSettingsIntent())
        },
        onRequestPostNotifications = {
            if (uiState.isPostNotificationsGranted || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                context.startActivity(NotificationPermissionHelper.buildAppNotificationSettingsIntent(context))
            } else {
                postNotificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        },
        onRebindListener = {
            val ok = PaymentNotificationListener.requestRebindSafely(context)
            Toast.makeText(
                context,
                if (ok) "已向系统请求重新连接通知监听" else "请求重连失败，请重新授权通知使用权",
                Toast.LENGTH_SHORT,
            ).show()
        },
        onOpenBatteryOptimization = {
            NotificationPermissionHelper.openBatteryOptimizationSettings(context)
        },
        onOpenAutoStart = {
            NotificationPermissionHelper.openOemAutoStartSettings(context)
        },
        onOpenPendingCaptures = onOpenPendingCaptures,
        onOpenAiModelSettings = onOpenAiModelSettings,
        onToggleEnabled = { enabled ->
            viewModel.setEnabled(enabled) { _ ->
                syncPersistentBar()
            }
        },
        onToggleKeepAliveService = { enabled ->
            viewModel.setKeepAliveForegroundServiceEnabled(enabled) { _ ->
                syncPersistentBar()
            }
        },
        onToggleWeChat = viewModel::setWeChatEnabled,
        onToggleAlipay = viewModel::setAlipayEnabled,
        onToggleUnionPay = viewModel::setUnionPayEnabled,
        onToggleBankAndSms = viewModel::setBankAndSmsEnabled,
        onToggleEcommerceAndLife = viewModel::setEcommerceAndLifeEnabled,
        onAddCustomPackage = viewModel::addCustomPackage,
        onRemoveCustomPackage = viewModel::removeCustomPackage,
        onToggleAiFallback = viewModel::setAiFallbackEnabled,
        onToggleQuickActions = viewModel::setShowNotificationQuickActions,
        onToggleAutoCommitLocalRule = viewModel::setAutoCommitLocalRule,
        onSelectAutoDropSeconds = viewModel::setCrossSourceAutoDropSeconds,
        onCopyDeepLinkTemplate = {
            clipboard.setText(AnnotatedString(DEEPLINK_TEMPLATE))
            Toast.makeText(context, "已复制 DeepLink 模板", Toast.LENGTH_SHORT).show()
        },
        modifier = modifier,
    )
}

@Composable
fun AutoCaptureSettingsScreen(
    uiState: AutoCaptureSettingsUiState,
    onBack: () -> Unit,
    onOpenListenerSettings: () -> Unit,
    onRequestPostNotifications: () -> Unit,
    onRebindListener: () -> Unit,
    onOpenBatteryOptimization: () -> Unit,
    onOpenAutoStart: () -> Unit,
    onOpenPendingCaptures: () -> Unit,
    onOpenAiModelSettings: () -> Unit,
    onToggleEnabled: (Boolean) -> Unit,
    onToggleKeepAliveService: (Boolean) -> Unit,
    onToggleWeChat: (Boolean) -> Unit,
    onToggleAlipay: (Boolean) -> Unit,
    onToggleUnionPay: (Boolean) -> Unit,
    onToggleBankAndSms: (Boolean) -> Unit,
    onToggleEcommerceAndLife: (Boolean) -> Unit,
    onAddCustomPackage: (String, String) -> Unit,
    onRemoveCustomPackage: (String) -> Unit,
    onToggleAiFallback: (Boolean) -> Unit,
    onToggleQuickActions: (Boolean) -> Unit,
    onToggleAutoCommitLocalRule: (Boolean) -> Unit,
    onSelectAutoDropSeconds: (Int) -> Unit,
    onCopyDeepLinkTemplate: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val config = uiState.config
    val context = LocalContext.current
    var showCustomAppPicker by remember { mutableStateOf(false) }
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
                text = "系统级自动记账",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // Permission Status Card
            SettingsSectionCard(title = "系统权限状态") {
                PermissionRow(
                    title = "通知使用权（免 Root 监听）",
                    subtitle = if (uiState.isListenerGranted) "已授权，可接收支付通知" else "未授权，开启后才能捕获通知",
                    granted = uiState.isListenerGranted,
                    actionLabel = if (uiState.isListenerGranted) "管理" else "去授权",
                    onAction = onOpenListenerSettings,
                )
                HorizontalDivider(
                    thickness = FinSparkDesign.BorderWidth,
                    color = MaterialTheme.colorScheme.outlineVariant,
                )
                PermissionRow(
                    title = "发送通知权限",
                    subtitle = if (uiState.isPostNotificationsGranted) "已授权，可弹出待确认提醒" else "未授权，仅能在应用内查看待确认项",
                    granted = uiState.isPostNotificationsGranted,
                    actionLabel = if (uiState.isPostNotificationsGranted) "管理" else "去开启",
                    onAction = onRequestPostNotifications,
                )
            }

            // Background Keep-Alive (Tier 1 + optional Tier 2)
            SettingsSectionCard(title = "后台保活与运行状态") {
                PermissionRow(
                    title = "通知监听连接状态",
                    subtitle = if (uiState.isListenerConnected) {
                        "服务实时运行中，断连时会自动尝试重连"
                    } else if (uiState.isListenerGranted) {
                        "当前未连接，可尝试重连或在系统设置重开授权"
                    } else {
                        "尚未授予通知使用权"
                    },
                    granted = uiState.isListenerConnected,
                    grantedBadge = "已连接",
                    deniedBadge = "未连接",
                    actionLabel = "尝试重连",
                    onAction = onRebindListener,
                )
                HorizontalDivider(thickness = FinSparkDesign.BorderWidth, color = MaterialTheme.colorScheme.outlineVariant)
                PermissionRow(
                    title = "省电策略 / 电池优化",
                    subtitle = if (uiState.isBatteryOptimizationIgnored) {
                        "已豁免后台省电限制，息屏监听更稳定"
                    } else {
                        "建议设为「无限制」，避免锁屏后被系统冻结"
                    },
                    granted = uiState.isBatteryOptimizationIgnored,
                    grantedBadge = "已豁免",
                    deniedBadge = "受限制",
                    actionLabel = if (uiState.isBatteryOptimizationIgnored) "管理" else "去设置",
                    onAction = onOpenBatteryOptimization,
                )
                HorizontalDivider(thickness = FinSparkDesign.BorderWidth, color = MaterialTheme.colorScheme.outlineVariant)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = if (NotificationPermissionHelper.isXiaomiDevice()) {
                                "HyperOS 自启动与加锁"
                            } else {
                                "自启动与后台加锁"
                            },
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = "建议三步：① 开启自启动 ② 省电无限制 ③ 在最近任务卡片给 FinSpark 加锁",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    OutlinedButton(onClick = onOpenAutoStart) {
                        Text("去开启")
                    }
                }
                HorizontalDivider(thickness = FinSparkDesign.BorderWidth, color = MaterialTheme.colorScheme.outlineVariant)
                ToggleRow(
                    title = "常驻静默保活通知（可选）",
                    subtitle = "默认关闭。开启后在通知栏底部挂载无声折叠通知，降低杀后台概率；若同时开启「快捷记账常驻条」，两者将合并为同一条通知不占双位置",
                    checked = config.enableKeepAliveForegroundService,
                    enabled = config.enabled,
                    onCheckedChange = onToggleKeepAliveService,
                )
            }

            // Master Switch & Pending Inbox
            SettingsSectionCard(title = "总开关与待确认箱") {
                ToggleRow(
                    title = "启用自动记账捕获",
                    subtitle = "捕获结果仅进入「待确认箱」，经您确认后才会写入账本",
                    checked = config.enabled,
                    onCheckedChange = onToggleEnabled,
                )
                HorizontalDivider(
                    thickness = FinSparkDesign.BorderWidth,
                    color = MaterialTheme.colorScheme.outlineVariant,
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(onClick = onOpenPendingCaptures)
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primaryContainer),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Inbox,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "待确认记账箱",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = if (uiState.pendingCount > 0) {
                                "当前有 ${uiState.pendingCount} 笔待核对入账"
                            } else {
                                "暂无待确认记录"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (uiState.pendingCount > 0) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.primary,
                        ) {
                            Text(
                                text = uiState.pendingCount.toString(),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                            )
                        }
                    }
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            // Source Whitelist Group Toggles
            SettingsSectionCard(title = "监听来源白名单") {
                ToggleRow(
                    title = "微信支付",
                    subtitle = "仅识别支付凭证、收款与转账通知，自动忽略普通聊天",
                    checked = config.enableWeChat,
                    enabled = config.enabled,
                    onCheckedChange = onToggleWeChat,
                )
                HorizontalDivider(thickness = FinSparkDesign.BorderWidth, color = MaterialTheme.colorScheme.outlineVariant)
                ToggleRow(
                    title = "支付宝",
                    subtitle = "识别付款、收款与退款通知",
                    checked = config.enableAlipay,
                    enabled = config.enabled,
                    onCheckedChange = onToggleAlipay,
                )
                HorizontalDivider(thickness = FinSparkDesign.BorderWidth, color = MaterialTheme.colorScheme.outlineVariant)
                ToggleRow(
                    title = "云闪付",
                    subtitle = "识别消费与退款通知",
                    checked = config.enableUnionPay,
                    enabled = config.enabled,
                    onCheckedChange = onToggleUnionPay,
                )
                HorizontalDivider(thickness = FinSparkDesign.BorderWidth, color = MaterialTheme.colorScheme.outlineVariant)
                ToggleRow(
                    title = "银行与短信通知",
                    subtitle = "含 20+ 家主流银行/信用卡 App 与系统短信（自动过滤验证码与广告）",
                    checked = config.enableBankAndSms,
                    enabled = config.enabled,
                    onCheckedChange = onToggleBankAndSms,
                )
                HorizontalDivider(thickness = FinSparkDesign.BorderWidth, color = MaterialTheme.colorScheme.outlineVariant)
                ToggleRow(
                    title = "电商与生活服务",
                    subtitle = "美团、京东、拼多多、抖音、淘宝、12306、携程、饿了么、滴滴等（自动过滤促销与物流）",
                    checked = config.enableEcommerceAndLife,
                    enabled = config.enabled,
                    onCheckedChange = onToggleEcommerceAndLife,
                )
            }

            // Custom Whitelist Apps
            SettingsSectionCard(title = "自定义监听 App") {
                val sortedCustomApps = remember(config.customPackages) {
                    config.customPackages.entries.sortedBy { it.value.lowercase() }
                }
                if (sortedCustomApps.isEmpty()) {
                    Text(
                        text = "未添加自定义 App。如有小众银行或消费 App 直接绑卡扣款，可在此添加（仅匹配含金额与交易词的通知）。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                    )
                } else {
                    sortedCustomApps.forEachIndexed { index, (pkg, label) ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = pkg,
                                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            IconButton(onClick = { onRemoveCustomPackage(pkg) }) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "移除 $label",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        if (index < sortedCustomApps.lastIndex) {
                            HorizontalDivider(
                                thickness = FinSparkDesign.BorderWidth,
                                color = MaterialTheme.colorScheme.outlineVariant,
                            )
                        }
                    }
                }
                HorizontalDivider(
                    thickness = FinSparkDesign.BorderWidth,
                    color = MaterialTheme.colorScheme.outlineVariant,
                )
                OutlinedButton(
                    onClick = { showCustomAppPicker = true },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.size(6.dp))
                    Text("添加自定义 App")
                }
            }

            // Confirmation & Parsing Behavior
            SettingsSectionCard(title = "确认方式与解析策略") {
                ToggleRow(
                    title = "本地规则高置信自动入账",
                    subtitle = if (!uiState.isPostNotificationsGranted && config.autoCommitLocalRule) {
                        "当前未开启发送通知权限，为避免静默入库，捕获记录将暂存待确认箱"
                    } else {
                        "默认关闭。开启后仅「本地规则命中且非疑似重复」直接入账，并发通知附带「撤销 / 修改」；AI 兜底、DeepLink 与疑似重复仍进待确认箱"
                    },
                    checked = config.autoCommitLocalRule,
                    onCheckedChange = onToggleAutoCommitLocalRule,
                )
                HorizontalDivider(thickness = FinSparkDesign.BorderWidth, color = MaterialTheme.colorScheme.outlineVariant)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "跨源短时间自动去重",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = "窗口内同金额跨源通知自动合并（若先到银行短信、后到微信/支付宝/美团，会自动补全商户与分类）；超出窗口至 3 分钟内仍标黄人工核对。此外，您主动截图/手动/速记后 3 分钟内到达的同金额无冲突延迟通知会自动静默去重（不受此开关影响）",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        AutoCaptureConfig.ALLOWED_AUTO_DROP_SECONDS.forEach { seconds ->
                            FilterChip(
                                selected = config.crossSourceAutoDropSeconds == seconds,
                                onClick = { onSelectAutoDropSeconds(seconds) },
                                label = {
                                    Text(if (seconds == 0) "关闭" else "${seconds} 秒")
                                },
                            )
                        }
                    }
                }
                HorizontalDivider(thickness = FinSparkDesign.BorderWidth, color = MaterialTheme.colorScheme.outlineVariant)
                ToggleRow(
                    title = "通知栏显示「确认入账 / 忽略」快捷按钮",
                    subtitle = "默认关闭。开启后仅非重复待确认记录显示快捷按钮；疑似重复记录仍须进入应用核对",
                    checked = config.showNotificationQuickActions,
                    onCheckedChange = onToggleQuickActions,
                )
                HorizontalDivider(thickness = FinSparkDesign.BorderWidth, color = MaterialTheme.colorScheme.outlineVariant)
                ToggleRow(
                    title = "本地规则未命中时启用 AI 文本兜底",
                    subtitle = if (uiState.hasConfiguredAiProfile) {
                        "默认关闭。仅对含金额与交易词的非敏感通知调用已配置默认模型"
                    } else {
                        "尚未配置 AI 模型，请先前往「AI 模型配置」添加后再开启"
                    },
                    checked = config.enableAiFallback,
                    onCheckedChange = onToggleAiFallback,
                )
                if (!uiState.hasConfiguredAiProfile && config.enableAiFallback) {
                    OutlinedButton(
                        onClick = onOpenAiModelSettings,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                    ) {
                        Text("前往配置 AI 模型")
                    }
                }
            }

            // AutoAccounting / DeepLink Template Card
            SettingsSectionCard(title = "AutoAccounting / DeepLink 接入") {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.NotificationsActive,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = "兼容 AutoAccounting / Tasker / MacroDroid",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                    Text(
                        text = "支持参数：amount/money（必填）、type（EXPENSE/INCOME）、category/cate、note/remark/shopName、time/occurredAt、externalId/tradeNo。链接打开后会进入待确认核对卡，不会静默入库。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Surface(
                        shape = RoundedCornerShape(FinSparkDesign.ControlCorner),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = DEEPLINK_TEMPLATE,
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(12.dp),
                        )
                    }
                    Button(
                        onClick = onCopyDeepLinkTemplate,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ContentCopy,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.size(6.dp))
                        Text("复制示例链接")
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
        }
    }

    if (showCustomAppPicker) {
        CustomAppPickerDialog(
            context = context,
            selectedPackages = config.customPackages.keys,
            onToggleApp = { pkg, label, currentlySelected ->
                if (currentlySelected) {
                    onRemoveCustomPackage(pkg)
                } else {
                    onAddCustomPackage(pkg, label)
                }
            },
            onDismiss = { showCustomAppPicker = false },
        )
    }
}

@Composable
private fun CustomAppPickerDialog(
    context: Context,
    selectedPackages: Set<String>,
    onToggleApp: (packageName: String, label: String, currentlySelected: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    var searchQuery by remember { mutableStateOf("") }
    var isLoading by remember { mutableStateOf(true) }
    var apps by remember { mutableStateOf<List<InstalledAppItem>>(emptyList()) }

    LaunchedEffect(Unit) {
        isLoading = true
        apps = withContext(Dispatchers.IO) {
            InstalledAppScanner.loadSelectableApps(context)
        }
        isLoading = false
    }

    val trimmedQuery = searchQuery.trim()
    val filteredApps = remember(apps, trimmedQuery, selectedPackages) {
        val base = if (trimmedQuery.isEmpty()) {
            apps
        } else {
            apps.filter {
                it.appLabel.contains(trimmedQuery, ignoreCase = true) ||
                    it.packageName.contains(trimmedQuery, ignoreCase = true)
            }
        }
        base.sortedWith(
            compareByDescending<InstalledAppItem> { it.packageName in selectedPackages }
                .thenBy { it.appLabel.lowercase() },
        )
    }
    val isSelfPackage = trimmedQuery == context.packageName
    val isBuiltinPackage = trimmedQuery in com.finspark.app.capture.PaymentSourceRegistry.ALL_BUILTIN_PACKAGES
    val isValidPackageSyntax = AutoCaptureSettingsViewModel.ANDROID_PACKAGE_REGEX.matches(trimmedQuery)
    val looksLikeManualPackage = isValidPackageSyntax &&
        !isSelfPackage &&
        !isBuiltinPackage &&
        apps.none { it.packageName.equals(trimmedQuery, ignoreCase = true) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("添加自定义监听 App") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text("搜索应用名称或包名") },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.Search,
                            contentDescription = null,
                        )
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (isSelfPackage || isBuiltinPackage) {
                    val infoText = if (isSelfPackage) {
                        "无法添加 FinSpark 自身"
                    } else {
                        "「${com.finspark.app.capture.PaymentSourceRegistry.displayLabelFor(trimmedQuery)}」已内置支持，无需重复添加"
                    }
                    Surface(
                        shape = RoundedCornerShape(FinSparkDesign.ControlCorner),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = infoText,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        )
                    }
                } else if (looksLikeManualPackage) {
                    val alreadyAdded = trimmedQuery in selectedPackages
                    Surface(
                        shape = RoundedCornerShape(FinSparkDesign.ControlCorner),
                        color = MaterialTheme.colorScheme.primaryContainer,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                onToggleApp(trimmedQuery, trimmedQuery, alreadyAdded)
                            },
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = if (alreadyAdded) Icons.Rounded.Check else Icons.Rounded.Add,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = if (alreadyAdded) "已添加包名：$trimmedQuery" else "手动添加包名：$trimmedQuery",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                if (isLoading) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(180.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator()
                    }
                } else if (filteredApps.isEmpty()) {
                    Text(
                        text = "未找到匹配的应用，可直接输入完整包名手动添加。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 16.dp),
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 320.dp),
                    ) {
                        items(items = filteredApps, key = { it.packageName }) { item ->
                            val isSelected = item.packageName in selectedPackages
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        onToggleApp(item.packageName, item.appLabel, isSelected)
                                    }
                                    .padding(vertical = 10.dp, horizontal = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = item.appLabel,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = item.packageName,
                                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                if (isSelected) {
                                    Icon(
                                        imageVector = Icons.Rounded.Check,
                                        contentDescription = "已添加",
                                        tint = MaterialTheme.colorScheme.primary,
                                    )
                                }
                            }
                            HorizontalDivider(
                                thickness = FinSparkDesign.BorderWidth,
                                color = MaterialTheme.colorScheme.outlineVariant,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("完成")
            }
        },
    )
}

@Composable
private fun SettingsSectionCard(
    title: String,
    content: @Composable () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
        Surface(
            shape = RoundedCornerShape(FinSparkDesign.CardCorner),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(FinSparkDesign.BorderWidth, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                content()
            }
        }
    }
}

@Composable
private fun PermissionRow(
    title: String,
    subtitle: String,
    granted: Boolean,
    actionLabel: String,
    onAction: () -> Unit,
    grantedBadge: String = "已授权",
    deniedBadge: String = "未授权",
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Surface(
                    shape = CircleShape,
                    color = if (granted) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.errorContainer
                    },
                ) {
                    Text(
                        text = if (granted) grantedBadge else deniedBadge,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (granted) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.error
                        },
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                    )
                }
            }
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        OutlinedButton(onClick = onAction) {
            Text(actionLabel)
        }
    }
}

@Composable
private fun ToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = enabled,
        )
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
