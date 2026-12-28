package com.finspark.app.ui.settings

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.os.Build
import android.widget.Toast
import androidx.core.net.toUri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Calculate
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.PieChart
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.finspark.app.FinSparkApp
import com.finspark.app.capture.NotificationPermissionHelper
import com.finspark.app.data.local.prefs.QuickEntryConfig
import com.finspark.app.domain.setup.SetupGuideEngine
import com.finspark.app.domain.setup.SetupWizardStep
import com.finspark.app.ui.theme.CategoryIconBadge
import com.finspark.app.ui.theme.FinSparkDesign
import com.finspark.app.ui.theme.finSparkTopBarPadding
import com.finspark.app.ui.theme.tabularNums
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

@Composable
fun SetupWizardRoute(
    uiState: SetupGuideUiState,
    viewModel: SetupGuideViewModel,
    onFinishOrSkip: () -> Unit,
    onOpenAiModelSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    @Suppress("DEPRECATION")
    val clipboard = LocalClipboardManager.current

    val refreshPermissions: () -> Unit = {
        viewModel.refreshSystemStatus(
            postNotificationsGranted = NotificationPermissionHelper.isPostNotificationsGranted(context),
            listenerGranted = NotificationPermissionHelper.isNotificationListenerGranted(context),
            batteryOptimizationIgnored = NotificationPermissionHelper.isIgnoringBatteryOptimizations(context),
            isXiaomiDevice = NotificationPermissionHelper.isXiaomiDevice(),
        )
    }

    val syncPersistentBar: () -> Unit = {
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

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        refreshPermissions()
    }

    val postNotificationLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        refreshPermissions()
        if (granted) {
            syncPersistentBar()
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val activity = context.findSetupHostActivity()
            val canShowRationale = activity != null &&
                ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.POST_NOTIFICATIONS)
            if (!canShowRationale) {
                runCatching {
                    context.startActivity(NotificationPermissionHelper.buildAppNotificationSettingsIntent(context))
                }
            }
        }
    }

    BackHandler {
        if (!viewModel.goPreviousStep()) {
            onFinishOrSkip()
        }
    }

    SetupWizardScreen(
        uiState = uiState,
        dsApiKeyInput = viewModel.dsApiKeyInputState,
        onBack = {
            if (!viewModel.goPreviousStep()) {
                onFinishOrSkip()
            }
        },
        onSkip = onFinishOrSkip,
        onNext = {
            if (!viewModel.goNextStep()) {
                onFinishOrSkip()
            }
        },
        onToggleAutoAndQuick = viewModel::toggleIncludeAutoAndQuick,
        onToggleAi = viewModel::toggleIncludeAi,
        onRequestPostNotifications = {
            if (uiState.postNotificationsGranted || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                runCatching {
                    context.startActivity(NotificationPermissionHelper.buildAppNotificationSettingsIntent(context))
                }
            } else {
                postNotificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        },
        onToggleQuickRecordBar = { enabled ->
            if (enabled && !uiState.postNotificationsGranted && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                postNotificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
            viewModel.setQuickRecordBarEnabled(enabled) { syncPersistentBar() }
        },
        onToggleEveningReminder = { enabled ->
            if (enabled && !uiState.postNotificationsGranted && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                postNotificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
            viewModel.setEveningReminderEnabled(enabled) { updated -> syncReminder(updated) }
        },
        onOpenAppDetails = {
            NotificationPermissionHelper.openAppDetailsSettings(context)
        },
        onOpenListenerSettings = {
            runCatching {
                context.startActivity(NotificationPermissionHelper.buildNotificationListenerSettingsIntent())
            }
        },
        onToggleAutoCaptureEnabled = { enabled ->
            viewModel.setAutoCaptureEnabled(enabled) { syncPersistentBar() }
        },
        onOpenBatteryOptimization = {
            NotificationPermissionHelper.openBatteryOptimizationSettings(context)
        },
        onOpenAutoStart = {
            NotificationPermissionHelper.openOemAutoStartSettings(context)
        },
        onSetAiHasExistingKey = viewModel::setAiHasExistingKey,
        onUpdateDsApiKey = viewModel::updateDsApiKeyInput,
        onTestAndSaveDsFlashLow = viewModel::testAndSaveDsFlashLow,
        onCancelDsFlashLowTest = viewModel::cancelDsFlashLowTest,
        onOpenDeepSeekConsole = {
            val intent = Intent(Intent.ACTION_VIEW, SetupGuideEngine.DEEPSEEK_CONSOLE_URL.toUri())
            val ok = runCatching { context.startActivity(intent); true }.getOrDefault(false)
            if (!ok) {
                Toast.makeText(context, "未找到浏览器，请复制链接手动打开", Toast.LENGTH_SHORT).show()
            }
        },
        onCopyDeepSeekUrl = {
            clipboard.setText(AnnotatedString(SetupGuideEngine.DEEPSEEK_CONSOLE_URL))
            Toast.makeText(context, "已复制 DeepSeek 开放平台链接", Toast.LENGTH_SHORT).show()
        },
        onOpenAiModelSettings = onOpenAiModelSettings,
        modifier = modifier,
    )
}

@Composable
fun SetupWizardScreen(
    uiState: SetupGuideUiState,
    dsApiKeyInput: String,
    onBack: () -> Unit,
    onSkip: () -> Unit,
    onNext: () -> Unit,
    onToggleAutoAndQuick: () -> Unit,
    onToggleAi: () -> Unit,
    onRequestPostNotifications: () -> Unit,
    onToggleQuickRecordBar: (Boolean) -> Unit,
    onToggleEveningReminder: (Boolean) -> Unit,
    onOpenAppDetails: () -> Unit,
    onOpenListenerSettings: () -> Unit,
    onToggleAutoCaptureEnabled: (Boolean) -> Unit,
    onOpenBatteryOptimization: () -> Unit,
    onOpenAutoStart: () -> Unit,
    onSetAiHasExistingKey: (Boolean) -> Unit,
    onUpdateDsApiKey: (String) -> Unit,
    onTestAndSaveDsFlashLow: () -> Unit,
    onCancelDsFlashLowTest: () -> Unit,
    onOpenDeepSeekConsole: () -> Unit,
    onCopyDeepSeekUrl: () -> Unit,
    onOpenAiModelSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val totalSteps = uiState.activeSteps.size.coerceAtLeast(1)
    val stepIndex = uiState.currentStepIndex
    val progress = ((stepIndex + 1).toFloat() / totalSteps.toFloat()).coerceIn(0f, 1f)
    val bodyScrollState = rememberScrollState()
    LaunchedEffect(uiState.currentStep) {
        bodyScrollState.scrollTo(0)
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .finSparkTopBarPadding()
            .navigationBarsPadding()
            .imePadding(),
    ) {
        // Header + Progress bar
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                if (uiState.canGoBack) {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "上一步",
                            tint = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                } else {
                    Text(
                        text = "FinSpark · 溯流",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }

                Text(
                    text = "第 ${stepIndex + 1} / $totalSteps 步",
                    style = MaterialTheme.typography.labelMedium.tabularNums(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                if (uiState.currentStep != SetupWizardStep.READY) {
                    TextButton(onClick = onSkip) {
                        Text(
                            text = "跳过",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    Spacer(modifier = Modifier.width(48.dp))
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceVariant),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(progress)
                        .fillMaxHeight()
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary),
                )
            }
        }

        // Scrollable body
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(bodyScrollState)
                .padding(horizontal = 16.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when (uiState.currentStep) {
                SetupWizardStep.WELCOME -> WelcomeStepContent(
                    uiState = uiState,
                    onToggleAutoAndQuick = onToggleAutoAndQuick,
                    onToggleAi = onToggleAi,
                )
                SetupWizardStep.QUICK_ENTRY -> QuickEntryStepContent(
                    uiState = uiState,
                    onRequestPostNotifications = onRequestPostNotifications,
                    onToggleQuickRecordBar = onToggleQuickRecordBar,
                    onToggleEveningReminder = onToggleEveningReminder,
                )
                SetupWizardStep.AUTO_CAPTURE -> AutoCaptureStepContent(
                    uiState = uiState,
                    onOpenAppDetails = onOpenAppDetails,
                    onOpenListenerSettings = onOpenListenerSettings,
                    onToggleAutoCaptureEnabled = onToggleAutoCaptureEnabled,
                    onOpenBatteryOptimization = onOpenBatteryOptimization,
                    onOpenAutoStart = onOpenAutoStart,
                )
                SetupWizardStep.AI_SETUP -> AiSetupStepContent(
                    uiState = uiState,
                    dsApiKeyInput = dsApiKeyInput,
                    onSetAiHasExistingKey = onSetAiHasExistingKey,
                    onUpdateDsApiKey = onUpdateDsApiKey,
                    onTestAndSaveDsFlashLow = onTestAndSaveDsFlashLow,
                    onCancelDsFlashLowTest = onCancelDsFlashLowTest,
                    onOpenDeepSeekConsole = onOpenDeepSeekConsole,
                    onCopyDeepSeekUrl = onCopyDeepSeekUrl,
                    onOpenAiModelSettings = onOpenAiModelSettings,
                )
                SetupWizardStep.READY -> ReadyStepContent(uiState = uiState)
            }
            Spacer(modifier = Modifier.height(8.dp))
        }

        // Bottom CTA
        val nextLabel = when (uiState.currentStep) {
            SetupWizardStep.WELCOME -> "下一步"
            SetupWizardStep.QUICK_ENTRY -> "下一步：自动记账"
            SetupWizardStep.AUTO_CAPTURE -> if (uiState.sceneSelection.includeAi) "下一步：配置 AI" else "下一步：查看总览"
            SetupWizardStep.AI_SETUP -> if (uiState.hasConfiguredAiProfile) "下一步：就绪总览" else "暂不配置，下一步"
            SetupWizardStep.READY -> "开始记账"
        }
        Surface(
            color = MaterialTheme.colorScheme.background,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column {
                HorizontalDivider(
                    thickness = FinSparkDesign.BorderWidth,
                    color = MaterialTheme.colorScheme.outlineVariant,
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                ) {
                    Button(
                        onClick = onNext,
                        shape = CircleShape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp),
                    ) {
                        Text(
                            text = nextLabel,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun WelcomeStepContent(
    uiState: SetupGuideUiState,
    onToggleAutoAndQuick: () -> Unit,
    onToggleAi: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(FinSparkDesign.CardCorner),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(FinSparkDesign.BorderWidth, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            FinSparkDesign.colors.heroTopTint,
                            MaterialTheme.colorScheme.surface,
                        ),
                    ),
                )
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                CategoryIconBadge(
                    iconKey = "salary",
                    overrideIcon = Icons.Rounded.AutoAwesome,
                    size = 44.dp,
                    iconSize = 22.dp,
                )
                Column {
                    Text(
                        text = "欢迎使用 FinSpark",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = "离线优先 · 数据本地加密 · 零打扰记账",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Text(
                text = "勾选你想开启的能力，我们只会带你配置用得到的部分，随时可在设置中修改。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    // Always-included manual recording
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
            CategoryIconBadge(
                iconKey = "food",
                overrideIcon = Icons.Rounded.Calculate,
                size = 40.dp,
                iconSize = 20.dp,
            )
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "极简手动记账",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    SetupStatusPill(text = "已含", tone = SetupPillTone.SUCCESS)
                }
                Text(
                    text = "算式键盘、固定收支与统计图，零权限开箱即用",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }

    SelectableSceneCard(
        iconKey = "transport",
        overrideIcon = Icons.Rounded.Bolt,
        title = "自动捕获 + 快捷速记",
        subtitle = "微信/支付宝/银行通知进待确认箱，下拉常驻条一句话记账",
        badgeText = "推荐",
        selected = uiState.sceneSelection.includeAutoAndQuick,
        onClick = onToggleAutoAndQuick,
    )

    SelectableSceneCard(
        iconKey = "entertainment",
        overrideIcon = Icons.Rounded.AutoAwesome,
        title = "AI 识图与对话查账",
        subtitle = "截图识别账单、对话查账与月度洞察，可推荐配置 DeepSeek",
        badgeText = null,
        selected = uiState.sceneSelection.includeAi,
        onClick = onToggleAi,
    )

    val upcoming = uiState.activeSteps
        .filter { it != SetupWizardStep.WELCOME && it != SetupWizardStep.READY }
        .map { step ->
            when (step) {
                SetupWizardStep.QUICK_ENTRY -> "通知快捷"
                SetupWizardStep.AUTO_CAPTURE -> "自动保活"
                SetupWizardStep.AI_SETUP -> "AI 配置"
                else -> ""
            }
        }
    Surface(
        shape = RoundedCornerShape(FinSparkDesign.ControlCorner),
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            text = if (upcoming.isEmpty()) {
                "接下来：直接进入就绪页（无需申请系统权限）"
            } else {
                "接下来将配置：${upcoming.joinToString(" → ")} → 就绪"
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
        )
    }
}

@Composable
private fun SelectableSceneCard(
    iconKey: String,
    overrideIcon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    badgeText: String?,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(FinSparkDesign.CardCorner),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            width = if (selected) 1.5.dp else FinSparkDesign.BorderWidth,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            CategoryIconBadge(
                iconKey = iconKey,
                overrideIcon = overrideIcon,
                size = 40.dp,
                iconSize = 20.dp,
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    if (badgeText != null) {
                        SetupStatusPill(text = badgeText, tone = SetupPillTone.WARNING)
                    }
                }
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Box(
                modifier = Modifier
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(
                        if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                if (selected) {
                    Icon(
                        imageVector = Icons.Rounded.Check,
                        contentDescription = "已选中",
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(14.dp),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun QuickEntryStepContent(
    uiState: SetupGuideUiState,
    onRequestPostNotifications: () -> Unit,
    onToggleQuickRecordBar: (Boolean) -> Unit,
    onToggleEveningReminder: (Boolean) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = "通知与零打断速记",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text = "开启通知权限后，可解锁常驻快捷条和每晚补记提醒。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }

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
            CategoryIconBadge(
                iconKey = "daily",
                overrideIcon = Icons.Rounded.NotificationsActive,
                size = 40.dp,
                iconSize = 20.dp,
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "通知发送权限",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = "用于快捷条、一句话回执与待确认提醒",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (uiState.postNotificationsGranted) {
                SetupStatusPill(text = "已开启", tone = SetupPillTone.SUCCESS)
            } else {
                Button(
                    onClick = onRequestPostNotifications,
                    shape = CircleShape,
                ) {
                    Text("去授权", style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }

    Surface(
        shape = RoundedCornerShape(FinSparkDesign.CardCorner),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(FinSparkDesign.BorderWidth, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "通知栏常驻快捷条",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = "下拉直显今日/本月支出，支持「一句话记 / 识图记」，锁屏严格隐藏",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = uiState.quickEntryConfig.enableQuickRecordBar,
                    onCheckedChange = onToggleQuickRecordBar,
                )
            }
            HorizontalDivider(
                thickness = FinSparkDesign.BorderWidth,
                color = MaterialTheme.colorScheme.outlineVariant,
            )
            val timeStr = "%02d:%02d".format(
                uiState.quickEntryConfig.eveningReminderHour,
                uiState.quickEntryConfig.eveningReminderMinute,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "每晚补记提醒 · $timeStr",
                        style = MaterialTheme.typography.titleSmall.tabularNums(),
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = "汇总今日笔数与支出，通知栏可直接输入补记",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = uiState.quickEntryConfig.enableEveningReminder,
                    onCheckedChange = onToggleEveningReminder,
                )
            }
        }
    }

    Surface(
        shape = RoundedCornerShape(FinSparkDesign.CardCorner),
        color = MaterialTheme.colorScheme.primaryContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "小技巧：添加控制中心双磁贴",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
            )
            Text(
                text = "下拉控制中心 → 点击「编辑」→ 拖入这两个开关，无需打开 App 也能秒记：",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TileHintChip(text = "FinSpark 速记")
                TileHintChip(text = "FinSpark 截屏记")
            }
        }
    }
}

@Composable
private fun TileHintChip(text: String) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surface,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
        )
    }
}

@Composable
private fun AutoCaptureStepContent(
    uiState: SetupGuideUiState,
    onOpenAppDetails: () -> Unit,
    onOpenListenerSettings: () -> Unit,
    onToggleAutoCaptureEnabled: (Boolean) -> Unit,
    onOpenBatteryOptimization: () -> Unit,
    onOpenAutoStart: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = "自动记账与防杀保活",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text = "默认采用安全模式：所有捕获先进入待确认箱，绝不擅自入库。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }

    // Sideloading Amber Callout
    Surface(
        shape = RoundedCornerShape(FinSparkDesign.CardCorner),
        color = MaterialTheme.colorScheme.secondaryContainer,
        border = BorderStroke(FinSparkDesign.BorderWidth, MaterialTheme.colorScheme.secondary.copy(alpha = 0.6f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.WarningAmber,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.secondary,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = "侧载安装权限被灰显怎么办？（Android 13+）",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                )
            }
            Text(
                text = "如果「通知使用权」开关呈灰色点不了，请先打开应用信息 → 右上角菜单 →「允许受限制的设置」，再回来开启即可。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
            )
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable(onClick = onOpenAppDetails),
            ) {
                Text(
                    text = "打开应用信息",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.secondary,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                )
            }
        }
    }

    Surface(
        shape = RoundedCornerShape(FinSparkDesign.CardCorner),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(FinSparkDesign.BorderWidth, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "1. 开启通知使用权",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = "免 Root 读取微信/支付宝/银行支付通知",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (uiState.listenerGranted) {
                    SetupStatusPill(
                        text = if (uiState.isListenerConnected) "已连接" else "已授权",
                        tone = SetupPillTone.SUCCESS,
                    )
                } else {
                    Button(onClick = onOpenListenerSettings, shape = CircleShape) {
                        Text("去开启", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }

            HorizontalDivider(
                thickness = FinSparkDesign.BorderWidth,
                color = MaterialTheme.colorScheme.outlineVariant,
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "2. 启用自动记账",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = "安全默认：进待确认箱 + 10 秒跨源去重",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = uiState.autoCaptureConfig.enabled,
                    onCheckedChange = onToggleAutoCaptureEnabled,
                )
            }

            HorizontalDivider(
                thickness = FinSparkDesign.BorderWidth,
                color = MaterialTheme.colorScheme.outlineVariant,
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "3. 忽略电池优化",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = "防止系统后台休眠导致漏单",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (uiState.batteryOptimizationIgnored) {
                    SetupStatusPill(text = "已忽略", tone = SetupPillTone.SUCCESS)
                } else {
                    OutlinedButton(onClick = onOpenBatteryOptimization, shape = CircleShape) {
                        Text("去设置", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }

            HorizontalDivider(
                thickness = FinSparkDesign.BorderWidth,
                color = MaterialTheme.colorScheme.outlineVariant,
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = "4. 允许后台自启动",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        if (uiState.isXiaomiDevice) {
                            SetupStatusPill(text = "HyperOS/MIUI", tone = SetupPillTone.WARNING)
                        }
                    }
                    Text(
                        text = "国产 ROM 建议开启以保持监听稳定",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                OutlinedButton(onClick = onOpenAutoStart, shape = CircleShape) {
                    Text("去设置", style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AiSetupStepContent(
    uiState: SetupGuideUiState,
    dsApiKeyInput: String,
    onSetAiHasExistingKey: (Boolean) -> Unit,
    onUpdateDsApiKey: (String) -> Unit,
    onTestAndSaveDsFlashLow: () -> Unit,
    onCancelDsFlashLowTest: () -> Unit,
    onOpenDeepSeekConsole: () -> Unit,
    onCopyDeepSeekUrl: () -> Unit,
    onOpenAiModelSettings: () -> Unit,
) {
    var apiKeyVisible by remember { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = "配置 AI 模型（BYOK）",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text = "自备 API Key，仅经 Google Tink 本地加密存储在你的手机里。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }

    // Two-segment selector: 还没有 API Key | 已有 API Key
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            SegmentChoiceButton(
                label = "还没有 API Key",
                selected = !uiState.aiHasExistingKey,
                onClick = { onSetAiHasExistingKey(false) },
                modifier = Modifier.weight(1f),
            )
            SegmentChoiceButton(
                label = "已有 API Key",
                selected = uiState.aiHasExistingKey,
                onClick = { onSetAiHasExistingKey(true) },
                modifier = Modifier.weight(1f),
            )
        }
    }

    if (!uiState.aiHasExistingKey) {
        Surface(
            shape = RoundedCornerShape(FinSparkDesign.CardCorner),
            color = MaterialTheme.colorScheme.secondaryContainer,
            border = BorderStroke(FinSparkDesign.BorderWidth, MaterialTheme.colorScheme.secondary.copy(alpha = 0.6f)),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "新手推荐：3 分钟在 DeepSeek 申请 API Key",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                )
                Text(
                    text = "① 打开 DeepSeek 开放平台并登录账号\n② 充值小额余额（例如 ¥10 可记很久账）\n③ 在「API Keys」点创建，复制 sk-... 贴到下方",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surface,
                        modifier = Modifier
                            .weight(1f)
                            .clip(CircleShape)
                            .clickable(onClick = onOpenDeepSeekConsole),
                    ) {
                        Row(
                            modifier = Modifier.padding(vertical = 8.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.secondary,
                                modifier = Modifier.size(15.dp),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "打开官网",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.secondary,
                            )
                        }
                    }
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surface,
                        modifier = Modifier
                            .weight(1f)
                            .clip(CircleShape)
                            .clickable(onClick = onCopyDeepSeekUrl),
                    ) {
                        Row(
                            modifier = Modifier.padding(vertical = 8.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ContentCopy,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(15.dp),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "复制链接",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }
            }
        }
    }

    // Recommended ds-flash-low preset card
    Surface(
        shape = RoundedCornerShape(FinSparkDesign.CardCorner),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            width = if (uiState.hasConfiguredAiProfile) 1.5.dp else FinSparkDesign.BorderWidth,
            color = if (uiState.hasConfiguredAiProfile) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                CategoryIconBadge(
                    iconKey = "entertainment",
                    overrideIcon = Icons.Rounded.Key,
                    size = 40.dp,
                    iconSize = 20.dp,
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "推荐配置：ds-flash-low",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = "速度快、成本低，日常记账与识图首选",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                SetupStatusPill(text = "推荐", tone = SetupPillTone.SUCCESS)
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                PresetMetaChip("模型：deepseek-flash")
                PresetMetaChip("思考：低 (low)")
                SetupStatusPill(text = "支持识图 ✓", tone = SetupPillTone.SUCCESS)
            }

            OutlinedTextField(
                value = dsApiKeyInput,
                onValueChange = onUpdateDsApiKey,
                label = { Text("DeepSeek API Key（HTTPS · 本地加密）") },
                placeholder = { Text("粘贴 sk- 开头的 Key") },
                singleLine = true,
                visualTransformation = if (apiKeyVisible) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                trailingIcon = {
                    IconButton(onClick = { apiKeyVisible = !apiKeyVisible }) {
                        Icon(
                            imageVector = if (apiKeyVisible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                            contentDescription = if (apiKeyVisible) "隐藏 Key" else "显示 Key",
                        )
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )

            if (uiState.isTestingAi) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            text = uiState.aiTestMessage ?: "正在测试连接…",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    TextButton(onClick = onCancelDsFlashLowTest) {
                        Text("取消")
                    }
                }
            } else if (!uiState.aiTestMessage.isNullOrBlank()) {
                val ok = uiState.aiTestSucceeded == true
                Surface(
                    shape = RoundedCornerShape(FinSparkDesign.ControlCorner),
                    color = if (ok) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.errorContainer
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = uiState.aiTestMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (ok) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            MaterialTheme.colorScheme.onErrorContainer
                        },
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                }
            } else if (uiState.hasConfiguredAiProfile && uiState.configuredDefaultAiLabel != null) {
                Surface(
                    shape = RoundedCornerShape(FinSparkDesign.ControlCorner),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = "当前已配置默认模型：${uiState.configuredDefaultAiLabel}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                }
            }

            OutlinedButton(
                onClick = onTestAndSaveDsFlashLow,
                enabled = !uiState.isTestingAi,
                shape = CircleShape,
                colors = ButtonDefaults.outlinedButtonColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                ),
                border = BorderStroke(FinSparkDesign.BorderWidth, MaterialTheme.colorScheme.primary),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = if (uiState.hasConfiguredAiProfile) "重新测试并更新 ds-flash-low" else "一键测试并保存 ds-flash-low",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }

    Surface(
        shape = RoundedCornerShape(FinSparkDesign.CardCorner),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(FinSparkDesign.BorderWidth, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpenAiModelSettings),
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (uiState.aiHasExistingKey) "使用其他服务商（OpenAI / Gemini / 自定义）" else "想用其他模型？",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = "前往完整 AI 模型配置页自由添加",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ReadyStepContent(uiState: SetupGuideUiState) {
    Surface(
        shape = RoundedCornerShape(FinSparkDesign.CardCorner),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(FinSparkDesign.BorderWidth, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            FinSparkDesign.colors.heroTopTint,
                            MaterialTheme.colorScheme.surface,
                        ),
                    ),
                )
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                CategoryIconBadge(
                    iconKey = "salary",
                    overrideIcon = Icons.Rounded.Check,
                    size = 42.dp,
                    iconSize = 22.dp,
                )
                Column {
                    Text(
                        text = "准备就绪！",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = "随时可在「设置 → 配置中心与使用指南」调整",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ReadinessMiniTile("手动记账", "已就绪", true, Modifier.weight(1f))
                ReadinessMiniTile(
                    "通知权限",
                    if (uiState.postNotificationsGranted) "已开启" else "未开启",
                    uiState.postNotificationsGranted,
                    Modifier.weight(1f),
                )
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val autoReady = uiState.listenerGranted && uiState.autoCaptureConfig.enabled
                val autoLabel = when {
                    autoReady -> "已开启"
                    uiState.listenerGranted -> "未开启"
                    else -> "待授权"
                }
                ReadinessMiniTile(
                    "自动捕获",
                    autoLabel,
                    autoReady,
                    Modifier.weight(1f),
                )
                ReadinessMiniTile(
                    "AI 模型",
                    if (uiState.hasConfiguredAiProfile) "已就绪" else "未配置",
                    uiState.hasConfiguredAiProfile,
                    Modifier.weight(1f),
                )
            }
        }
    }

    Text(
        text = "4 个容易错过的好功能",
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
    )

    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        FeatureHighlightCard(
            iconKey = "food",
            icon = Icons.Rounded.Calculate,
            title = "算式与固定收支",
            body = "键盘直接输 18+6.5，房租订阅可标「固定」。",
            modifier = Modifier.weight(1f),
        )
        FeatureHighlightCard(
            iconKey = "salary",
            icon = Icons.Rounded.PieChart,
            title = "彩环 ⇄ 热力图",
            body = "首页右上角切换，统计页支持左右滑切周期。",
            modifier = Modifier.weight(1f),
        )
    }
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        FeatureHighlightCard(
            iconKey = "transport",
            icon = Icons.Rounded.Bolt,
            title = "截屏分享识图",
            body = "无通知消费直接截屏点「分享 → FinSpark」。",
            modifier = Modifier.weight(1f),
        )
        FeatureHighlightCard(
            iconKey = "social",
            icon = Icons.Rounded.CloudUpload,
            title = "备份与迁移",
            body = "支持 JSON/CSV 本地导出与加密 WebDAV。",
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun ReadinessMiniTile(
    label: String,
    value: String,
    ready: Boolean,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(FinSparkDesign.ControlCorner),
        color = MaterialTheme.colorScheme.background,
        modifier = modifier,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = if (ready) "✓ $value" else value,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = if (ready) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun FeatureHighlightCard(
    iconKey: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    body: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(FinSparkDesign.CardCorner),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(FinSparkDesign.BorderWidth, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            CategoryIconBadge(
                iconKey = iconKey,
                overrideIcon = icon,
                size = 34.dp,
                iconSize = 18.dp,
            )
            Text(
                text = title,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = body,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
internal fun SegmentChoiceButton(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = CircleShape,
        color = if (selected) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.surfaceVariant,
        modifier = modifier
            .clip(CircleShape)
            .clickable(onClick = onClick),
    ) {
        Box(
            modifier = Modifier.padding(vertical = 8.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun PresetMetaChip(text: String) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}

internal enum class SetupPillTone {
    SUCCESS,
    WARNING,
    NEUTRAL,
}

@Composable
internal fun SetupStatusPill(
    text: String,
    tone: SetupPillTone,
) {
    val bg = when (tone) {
        SetupPillTone.SUCCESS -> MaterialTheme.colorScheme.primaryContainer
        SetupPillTone.WARNING -> MaterialTheme.colorScheme.secondaryContainer
        SetupPillTone.NEUTRAL -> MaterialTheme.colorScheme.surfaceVariant
    }
    val fg = when (tone) {
        SetupPillTone.SUCCESS -> MaterialTheme.colorScheme.onPrimaryContainer
        SetupPillTone.WARNING -> MaterialTheme.colorScheme.onSecondaryContainer
        SetupPillTone.NEUTRAL -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(shape = CircleShape, color = bg) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Medium,
            color = fg,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
        )
    }
}

private tailrec fun Context.findSetupHostActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findSetupHostActivity()
    else -> null
}
