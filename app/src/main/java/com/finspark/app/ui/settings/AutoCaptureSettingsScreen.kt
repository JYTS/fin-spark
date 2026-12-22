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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Inbox
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.finspark.app.capture.NotificationPermissionHelper
import com.finspark.app.ui.theme.FinSparkDesign
import com.finspark.app.ui.theme.finSparkTopBarPadding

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
    val clipboard = LocalClipboardManager.current

    val postNotificationLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        val listenerGranted = NotificationPermissionHelper.isNotificationListenerGranted(context)
        val postGranted = NotificationPermissionHelper.isPostNotificationsGranted(context)
        viewModel.refreshPermissionStatus(
            listenerGranted = listenerGranted,
            postNotificationsGranted = postGranted,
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
        onOpenPendingCaptures = onOpenPendingCaptures,
        onOpenAiModelSettings = onOpenAiModelSettings,
        onToggleEnabled = viewModel::setEnabled,
        onToggleWeChat = viewModel::setWeChatEnabled,
        onToggleAlipay = viewModel::setAlipayEnabled,
        onToggleUnionPay = viewModel::setUnionPayEnabled,
        onToggleBankAndSms = viewModel::setBankAndSmsEnabled,
        onToggleAiFallback = viewModel::setAiFallbackEnabled,
        onToggleQuickActions = viewModel::setShowNotificationQuickActions,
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
    onOpenPendingCaptures: () -> Unit,
    onOpenAiModelSettings: () -> Unit,
    onToggleEnabled: (Boolean) -> Unit,
    onToggleWeChat: (Boolean) -> Unit,
    onToggleAlipay: (Boolean) -> Unit,
    onToggleUnionPay: (Boolean) -> Unit,
    onToggleBankAndSms: (Boolean) -> Unit,
    onToggleAiFallback: (Boolean) -> Unit,
    onToggleQuickActions: (Boolean) -> Unit,
    onCopyDeepLinkTemplate: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val config = uiState.config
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
                    subtitle = "含主流银行 App 与系统短信（自动过滤验证码与广告）",
                    checked = config.enableBankAndSms,
                    enabled = config.enabled,
                    onCheckedChange = onToggleBankAndSms,
                )
            }

            // Confirmation & Parsing Behavior
            SettingsSectionCard(title = "确认方式与解析策略") {
                ToggleRow(
                    title = "通知栏显示「确认入账 / 忽略」快捷按钮",
                    subtitle = "默认关闭。开启后仅非重复记录显示快捷按钮；疑似重复记录仍须进入应用核对",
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
                        text = if (granted) "已授权" else "未授权",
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
