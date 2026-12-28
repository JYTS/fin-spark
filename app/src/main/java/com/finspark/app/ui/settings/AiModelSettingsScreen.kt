package com.finspark.app.ui.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.NetworkCheck
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.finspark.app.data.local.prefs.AiModelProfile
import com.finspark.app.data.local.prefs.AiReasoningEffort
import com.finspark.app.ui.ai.AiChatMemoryConfigDialog
import com.finspark.app.ui.ai.AiCustomRulesDialog
import com.finspark.app.ui.theme.FinSparkDesign
import com.finspark.app.ui.theme.finSparkTopBarPadding
import com.finspark.app.ui.theme.tabularNums
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

@Composable
fun AiModelSettingsRoute(
    uiState: AiModelSettingsUiState,
    onBack: () -> Unit,
    viewModel: AiModelSettingsViewModel,
    modifier: Modifier = Modifier,
) {
    AiModelSettingsScreen(
        uiState = uiState,
        onBack = onBack,
        onAddProfile = { viewModel.openAddProfileDialog() },
        onEditProfile = viewModel::openEditProfileDialog,
        onDeleteProfile = viewModel::deleteProfile,
        onSetDefault = viewModel::setDefaultProfile,
        onSetVision = viewModel::setVisionProfile,
        onTestProfile = viewModel::testProfileConnection,
        onClearFeedback = viewModel::clearFeedback,
        onDismissDecryptionNotice = viewModel::acknowledgeDecryptionResetNotice,
        onDismissEditor = viewModel::dismissProfileDialog,
        onApplyPreset = viewModel::applyPresetToForm,
        onUpdateFormName = viewModel::updateFormName,
        onUpdateFormBaseUrl = viewModel::updateFormBaseUrl,
        onUpdateFormApiKey = viewModel::updateFormApiKey,
        onUpdateFormModelName = viewModel::updateFormModelName,
        onSelectModelFromList = viewModel::selectModelFromList,
        onFetchModels = viewModel::fetchModelsForEditor,
        onCancelFetchModels = viewModel::cancelFetchModels,
        onUpdateFormSupportsVision = viewModel::updateFormSupportsVision,
        onUpdateFormReasoningEffort = viewModel::updateFormReasoningEffort,
        onTestEditor = viewModel::testEditorConnection,
        onCancelEditorTest = viewModel::cancelEditorTest,
        onSaveEditor = viewModel::saveEditorProfile,
        onUpdateChatMemoryConfig = viewModel::updateChatMemoryConfig,
        onAddCustomRule = viewModel::addCustomRule,
        onUpdateCustomRule = viewModel::updateCustomRule,
        onToggleCustomRule = viewModel::toggleCustomRule,
        onDeleteCustomRule = viewModel::deleteCustomRule,
        modifier = modifier,
    )
}

@Composable
fun AiModelSettingsScreen(
    uiState: AiModelSettingsUiState,
    onBack: () -> Unit,
    onAddProfile: () -> Unit,
    onEditProfile: (AiModelProfile) -> Unit,
    onDeleteProfile: (String) -> Unit,
    onSetDefault: (String) -> Unit,
    onSetVision: (String?) -> Unit,
    onTestProfile: (AiModelProfile) -> Unit,
    onClearFeedback: () -> Unit,
    onDismissDecryptionNotice: () -> Unit,
    onDismissEditor: () -> Unit,
    onApplyPreset: (AiModelPreset) -> Unit,
    onUpdateFormName: (String) -> Unit,
    onUpdateFormBaseUrl: (String) -> Unit,
    onUpdateFormApiKey: (String) -> Unit,
    onUpdateFormModelName: (String) -> Unit,
    onSelectModelFromList: (String) -> Unit,
    onFetchModels: () -> Unit,
    onCancelFetchModels: () -> Unit,
    onUpdateFormSupportsVision: (Boolean) -> Unit,
    onUpdateFormReasoningEffort: (AiReasoningEffort) -> Unit,
    onTestEditor: () -> Unit,
    onCancelEditorTest: () -> Unit,
    onSaveEditor: () -> Unit,
    onUpdateChatMemoryConfig: (Int, Int) -> Unit,
    modifier: Modifier = Modifier,
    onAddCustomRule: (String, (String?) -> Unit) -> Unit = { _, _ -> },
    onUpdateCustomRule: (String, String, (String?) -> Unit) -> Unit = { _, _, _ -> },
    onToggleCustomRule: (String, Boolean) -> Unit = { _, _ -> },
    onDeleteCustomRule: (String) -> Unit = {},
) {
    var pendingDeleteProfile by remember { mutableStateOf<AiModelProfile?>(null) }
    var showMemoryConfigDialog by remember { mutableStateOf(false) }
    var showRulesDialog by remember { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .finSparkTopBarPadding()
            .navigationBarsPadding(),
    ) {
        // Top AppBar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "返回",
                        tint = MaterialTheme.colorScheme.onSurface,
                    )
                }
                Text(
                    text = "AI 模型配置",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .padding(end = 8.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onAddProfile),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = "新增模型配置",
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = "添加模型",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onPrimary,
                    )
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (uiState.showDecryptionResetNotice) {
                Surface(
                    shape = RoundedCornerShape(FinSparkDesign.ControlCorner),
                    color = MaterialTheme.colorScheme.errorContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "检测到本地加密密钥失效，已安全清空损坏的 AI 模型凭据，请重新添加配置。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = onDismissDecryptionNotice) {
                            Text("知道了")
                        }
                    }
                }
            }

            uiState.statusMessage?.let { msg ->
                Surface(
                    shape = RoundedCornerShape(FinSparkDesign.ControlCorner),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = msg,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(onClick = onClearFeedback, modifier = Modifier.size(28.dp)) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "关闭提示",
                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                }
            }

            uiState.errorMessage?.let { err ->
                Surface(
                    shape = RoundedCornerShape(FinSparkDesign.ControlCorner),
                    color = MaterialTheme.colorScheme.errorContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = err,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(onClick = onClearFeedback, modifier = Modifier.size(28.dp)) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "关闭错误提示",
                                tint = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                }
            }

            // Active Routing Summary Card
            ActiveRoutingSummaryCard(
                uiState = uiState,
                onClearVisionOverride = { onSetVision(null) },
            )

            // Lightweight Rolling Chat Memory Config Card
            Surface(
                shape = RoundedCornerShape(FinSparkDesign.CardCorner),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(FinSparkDesign.BorderWidth, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Text(
                            text = "对话记忆设置",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = "本地保留最近 ${uiState.chatMemoryConfig.maxSavedMessages} 条 · 发模型携带 ${uiState.chatMemoryConfig.contextWindowMessages} 条",
                            style = MaterialTheme.typography.bodySmall.tabularNums(),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    OutlinedButton(
                        onClick = { showMemoryConfigDialog = true },
                        shape = RoundedCornerShape(FinSparkDesign.ControlCorner),
                    ) {
                        Text("调整", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }

            // Persistent AI Rules / Memory Config Card
            Surface(
                shape = RoundedCornerShape(FinSparkDesign.CardCorner),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(FinSparkDesign.BorderWidth, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Text(
                            text = "AI 持久化规则与记忆",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        val ruleSummary = if (uiState.customRules.isEmpty()) {
                            "可添加固定备注、分类等长期规则，全局生效"
                        } else {
                            "已启用 ${uiState.enabledCustomRuleCount} 条 · 共 ${uiState.customRules.size} 条（全局生效）"
                        }
                        Text(
                            text = ruleSummary,
                            style = MaterialTheme.typography.bodySmall.tabularNums(),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    OutlinedButton(
                        onClick = { showRulesDialog = true },
                        shape = RoundedCornerShape(FinSparkDesign.ControlCorner),
                    ) {
                        Text("管理", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }

            // Saved Profiles List or Empty State
            if (uiState.config.profiles.isEmpty()) {
                Surface(
                    shape = RoundedCornerShape(FinSparkDesign.CardCorner),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(FinSparkDesign.BorderWidth, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primaryContainer),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.AutoAwesome,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(24.dp),
                            )
                        }
                        Text(
                            text = "尚未配置 AI 模型",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = "支持 OpenAI、DeepSeek、Gemini 及任意标准 OpenAI 兼容 HTTPS 中转。API Key 经 Android Keystore 本地加密保存。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Button(
                            onClick = onAddProfile,
                            shape = RoundedCornerShape(FinSparkDesign.ControlCorner),
                        ) {
                            Text("添加第一个模型")
                        }
                    }
                }
            } else {
                uiState.config.profiles.forEach { profile ->
                    val isDefault = uiState.config.defaultProfileId == profile.id
                    val isDedicatedVision = uiState.config.visionProfileId == profile.id
                    val testStatus = uiState.profileTestStatuses[profile.id]
                    AiModelProfileCard(
                        profile = profile,
                        isDefault = isDefault,
                        isDedicatedVision = isDedicatedVision,
                        testStatus = testStatus,
                        onSetDefault = { onSetDefault(profile.id) },
                        onToggleDedicatedVision = {
                            onSetVision(if (isDedicatedVision) null else profile.id)
                        },
                        onTest = { onTestProfile(profile) },
                        onEdit = { onEditProfile(profile) },
                        onDelete = { pendingDeleteProfile = profile },
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
        }
    }

    uiState.editorForm?.let { form ->
        AiProfileEditorDialog(
            form = form,
            onDismiss = onDismissEditor,
            onApplyPreset = onApplyPreset,
            onUpdateName = onUpdateFormName,
            onUpdateBaseUrl = onUpdateFormBaseUrl,
            onUpdateApiKey = onUpdateFormApiKey,
            onUpdateModelName = onUpdateFormModelName,
            onSelectModelFromList = onSelectModelFromList,
            onFetchModels = onFetchModels,
            onCancelFetchModels = onCancelFetchModels,
            onUpdateSupportsVision = onUpdateFormSupportsVision,
            onUpdateReasoningEffort = onUpdateFormReasoningEffort,
            onTest = onTestEditor,
            onCancelTest = onCancelEditorTest,
            onSave = onSaveEditor,
        )
    }

    pendingDeleteProfile?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingDeleteProfile = null },
            title = { Text("删除模型配置") },
            text = { Text("确定要删除「${target.name}」吗？其加密保存的 API Key 将一并移除。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDeleteProfile(target.id)
                        pendingDeleteProfile = null
                    },
                ) {
                    Text("删除", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteProfile = null }) {
                    Text("取消")
                }
            },
        )
    }

    if (showMemoryConfigDialog) {
        AiChatMemoryConfigDialog(
            currentConfig = uiState.chatMemoryConfig,
            onSave = onUpdateChatMemoryConfig,
            onDismiss = { showMemoryConfigDialog = false },
        )
    }

    if (showRulesDialog) {
        AiCustomRulesDialog(
            rules = uiState.customRules,
            onAddRule = onAddCustomRule,
            onUpdateRule = onUpdateCustomRule,
            onToggleRule = onToggleCustomRule,
            onDeleteRule = onDeleteCustomRule,
            onDismiss = { showRulesDialog = false },
        )
    }
}

@Composable
private fun ActiveRoutingSummaryCard(
    uiState: AiModelSettingsUiState,
    onClearVisionOverride: () -> Unit,
) {
    val defaultProfile = uiState.config.resolveTextProfile()
    val dedicatedVision = uiState.config.dedicatedVisionProfile()
    val resolvedVision = uiState.config.resolveVisionProfile()

    Surface(
        shape = RoundedCornerShape(FinSparkDesign.CardCorner),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(FinSparkDesign.BorderWidth, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = "当前生效模型",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "默认模型（文字记账 / 对话）",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = defaultProfile?.let { "${it.name} (${it.modelName})" } ?: "未配置",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = if (defaultProfile != null) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            HorizontalDivider(
                thickness = FinSparkDesign.BorderWidth,
                color = MaterialTheme.colorScheme.outlineVariant,
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "识图模型（截图记账）",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    val visionSummary = when {
                        dedicatedVision != null -> "${dedicatedVision.name}（识图专用）"
                        resolvedVision != null -> "跟随默认 · ${resolvedVision.name}"
                        defaultProfile != null -> "默认模型未开启识图，请指定识图模型"
                        else -> "未配置"
                    }
                    Text(
                        text = visionSummary,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = if (resolvedVision != null) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (dedicatedVision != null) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable(onClick = onClearVisionOverride),
                    ) {
                        Text(
                            text = "跟随默认",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AiModelProfileCard(
    profile: AiModelProfile,
    isDefault: Boolean,
    isDedicatedVision: Boolean,
    testStatus: ProfileTestStatus?,
    onSetDefault: () -> Unit,
    onToggleDedicatedVision: () -> Unit,
    onTest: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val hostText = remember(profile.baseUrl) {
        profile.baseUrl.toHttpUrlOrNull()?.host ?: profile.baseUrl
    }

    Surface(
        shape = RoundedCornerShape(FinSparkDesign.CardCorner),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            if (isDefault || isDedicatedVision) 1.25.dp else FinSparkDesign.BorderWidth,
            if (isDefault || isDedicatedVision) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Text(
                        text = profile.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "${profile.modelName} · $hostText",
                        style = MaterialTheme.typography.bodySmall.tabularNums(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Row {
                    IconButton(onClick = onEdit, modifier = Modifier.size(34.dp)) {
                        Icon(
                            imageVector = Icons.Rounded.Edit,
                            contentDescription = "编辑",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    IconButton(onClick = onDelete, modifier = Modifier.size(34.dp)) {
                        Icon(
                            imageVector = Icons.Rounded.DeleteOutline,
                            contentDescription = "删除",
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }

            // Badges
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (isDefault) {
                    ProfileBadge(
                        text = "默认模型",
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                    )
                }
                if (isDedicatedVision) {
                    ProfileBadge(
                        text = "识图专用",
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                }
                if (profile.supportsVision) {
                    ProfileBadge(
                        text = "支持识图",
                        containerColor = MaterialTheme.colorScheme.surfaceVariant,
                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    ProfileBadge(
                        text = "仅文本",
                        containerColor = MaterialTheme.colorScheme.surfaceVariant,
                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (profile.reasoningEffort != AiReasoningEffort.DEFAULT) {
                    ProfileBadge(
                        text = "思考: ${profile.reasoningEffort.displayLabel}",
                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                }
            }

            // Inline test status
            if (testStatus != null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    when {
                        testStatus.isTesting -> {
                            CircularProgressIndicator(
                                modifier = Modifier.size(14.dp),
                                strokeWidth = 2.dp,
                            )
                            Text(
                                text = "正在测试连通性…",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        testStatus.succeeded == true -> {
                            Icon(
                                imageVector = Icons.Rounded.CheckCircle,
                                contentDescription = null,
                                tint = FinSparkDesign.colors.income,
                                modifier = Modifier.size(15.dp),
                            )
                            Text(
                                text = testStatus.message.orEmpty(),
                                style = MaterialTheme.typography.labelSmall.tabularNums(),
                                color = FinSparkDesign.colors.income,
                            )
                        }
                        else -> {
                            Icon(
                                imageVector = Icons.Rounded.ErrorOutline,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(15.dp),
                            )
                            Text(
                                text = testStatus.message.orEmpty(),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                }
            }

            HorizontalDivider(
                thickness = FinSparkDesign.BorderWidth,
                color = MaterialTheme.colorScheme.outlineVariant,
            )

            // Action row
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (!isDefault) {
                    OutlinedButton(
                        onClick = onSetDefault,
                        shape = RoundedCornerShape(FinSparkDesign.ControlCorner),
                    ) {
                        Text("设为默认", style = MaterialTheme.typography.labelMedium)
                    }
                }
                if (profile.supportsVision) {
                    OutlinedButton(
                        onClick = onToggleDedicatedVision,
                        shape = RoundedCornerShape(FinSparkDesign.ControlCorner),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Image,
                            contentDescription = null,
                            modifier = Modifier.size(15.dp),
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = if (isDedicatedVision) "取消识图专用" else "设为识图专用",
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                }
                OutlinedButton(
                    onClick = onTest,
                    enabled = testStatus?.isTesting != true,
                    shape = RoundedCornerShape(FinSparkDesign.ControlCorner),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.NetworkCheck,
                        contentDescription = null,
                        modifier = Modifier.size(15.dp),
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("测试连接", style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}

@Composable
private fun ProfileBadge(
    text: String,
    containerColor: androidx.compose.ui.graphics.Color,
    contentColor: androidx.compose.ui.graphics.Color,
) {
    Surface(
        shape = CircleShape,
        color = containerColor,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Medium,
            color = contentColor,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
        )
    }
}

@Composable
private fun AiProfileEditorDialog(
    form: AiProfileFormState,
    onDismiss: () -> Unit,
    onApplyPreset: (AiModelPreset) -> Unit,
    onUpdateName: (String) -> Unit,
    onUpdateBaseUrl: (String) -> Unit,
    onUpdateApiKey: (String) -> Unit,
    onUpdateModelName: (String) -> Unit,
    onSelectModelFromList: (String) -> Unit,
    onFetchModels: () -> Unit,
    onCancelFetchModels: () -> Unit,
    onUpdateSupportsVision: (Boolean) -> Unit,
    onUpdateReasoningEffort: (AiReasoningEffort) -> Unit,
    onTest: () -> Unit,
    onCancelTest: () -> Unit,
    onSave: () -> Unit,
) {
    var showApiKey by remember { mutableStateOf(false) }
    var showAllModelsPicker by remember { mutableStateOf(false) }

    Dialog(
        onDismissRequest = { if (!form.isSaving) onDismiss() },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = !form.isSaving,
            dismissOnClickOutside = !form.isSaving,
        ),
    ) {
        Surface(
            shape = RoundedCornerShape(FinSparkDesign.CardCorner),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(FinSparkDesign.BorderWidth, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 20.dp)
                .imePadding(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = if (form.isEditMode) "编辑 AI 模型配置" else "新增 AI 模型配置",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                )

                // Preset templates row
                if (!form.isEditMode) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        AiModelPreset.entries.forEach { preset ->
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .clickable { onApplyPreset(preset) },
                            ) {
                                Text(
                                    text = preset.displayName,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                )
                            }
                        }
                    }
                }

                OutlinedTextField(
                    value = form.name,
                    onValueChange = onUpdateName,
                    label = { Text("配置名称") },
                    placeholder = { Text("例如 DeepSeek / GPT-5.6 / Gemini") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                OutlinedTextField(
                    value = form.baseUrl,
                    onValueChange = onUpdateBaseUrl,
                    label = { Text("接口 Base URL（仅 HTTPS）") },
                    placeholder = { Text("https://api.openai.com/v1") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    modifier = Modifier.fillMaxWidth(),
                )

                OutlinedTextField(
                    value = form.apiKey,
                    onValueChange = onUpdateApiKey,
                    label = { Text("API Key（本地加密保存）") },
                    placeholder = { Text("sk-...") },
                    singleLine = true,
                    visualTransformation = if (showApiKey) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    trailingIcon = {
                        IconButton(onClick = { showApiKey = !showApiKey }) {
                            Icon(
                                imageVector = if (showApiKey) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                contentDescription = if (showApiKey) "隐藏 API Key" else "显示 API Key",
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = form.modelName,
                        onValueChange = onUpdateModelName,
                        label = { Text("模型名称（Model ID）") },
                        placeholder = { Text("gpt-5.6-luna / deepseek-flash / gemini-3.8-flash") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    if (form.isFetchingModels) {
                        OutlinedButton(
                            onClick = onCancelFetchModels,
                            shape = RoundedCornerShape(FinSparkDesign.ControlCorner),
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(14.dp),
                                strokeWidth = 2.dp,
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("取消", style = MaterialTheme.typography.labelMedium)
                        }
                    } else {
                        OutlinedButton(
                            onClick = onFetchModels,
                            enabled = !form.isSaving,
                            shape = RoundedCornerShape(FinSparkDesign.ControlCorner),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = "拉取可用模型列表",
                                modifier = Modifier.size(15.dp),
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("拉取列表", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }

                // Fetched models status or quick-pick official chips
                form.fetchModelsMessage?.let { msg ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = msg,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (form.fetchModelsFailed) {
                                MaterialTheme.colorScheme.error
                            } else {
                                FinSparkDesign.colors.income
                            },
                            modifier = Modifier.weight(1f),
                        )
                        if (form.fetchedModels.size > 6) {
                            Text(
                                text = "搜索全部(${form.fetchedModels.size})",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.clickable { showAllModelsPicker = true },
                            )
                        }
                    }
                }

                val inlineQuickModels = if (form.fetchedModels.isNotEmpty()) {
                    form.fetchedModels.take(8)
                } else {
                    form.suggestedModels
                }
                if (inlineQuickModels.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        inlineQuickModels.forEach { modelId ->
                            val isSelected = form.modelName.trim().equals(modelId, ignoreCase = true)
                            Surface(
                                shape = CircleShape,
                                color = if (isSelected) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.surfaceVariant
                                },
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .clickable { onSelectModelFromList(modelId) },
                            ) {
                                Text(
                                    text = modelId,
                                    style = MaterialTheme.typography.labelSmall.tabularNums(),
                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                    color = if (isSelected) {
                                        MaterialTheme.colorScheme.onPrimary
                                    } else {
                                        MaterialTheme.colorScheme.onSurface
                                    },
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                )
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "支持识图（Vision）",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = "开启后可用于「AI 截图记账」",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = form.supportsVision,
                        onCheckedChange = onUpdateSupportsVision,
                    )
                }

                // Reasoning effort selector (OpenAI-compatible reasoning_effort)
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = "思考强度（reasoning_effort）",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = "仅对支持推理强度的模型生效；选「默认」时不发送该字段，若测试报错请切回默认",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        AiReasoningEffort.entries.forEach { effort ->
                            val isSelected = form.reasoningEffort == effort
                            Surface(
                                shape = CircleShape,
                                color = if (isSelected) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.surfaceVariant
                                },
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .clickable { onUpdateReasoningEffort(effort) },
                            ) {
                                Text(
                                    text = effort.displayLabel,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                    color = if (isSelected) {
                                        MaterialTheme.colorScheme.onPrimary
                                    } else {
                                        MaterialTheme.colorScheme.onSurface
                                    },
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                )
                            }
                        }
                    }
                }

                form.errorMessage?.let { err ->
                    Text(
                        text = err,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }

                form.testStatusMessage?.let { status ->
                    Text(
                        text = status,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (form.testSucceeded == true) {
                            FinSparkDesign.colors.income
                        } else {
                            MaterialTheme.colorScheme.error
                        },
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (form.isTesting) {
                        OutlinedButton(
                            onClick = onCancelTest,
                            shape = RoundedCornerShape(FinSparkDesign.ControlCorner),
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(14.dp),
                                strokeWidth = 2.dp,
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("取消测试")
                        }
                    } else {
                        OutlinedButton(
                            onClick = onTest,
                            enabled = !form.isSaving,
                            shape = RoundedCornerShape(FinSparkDesign.ControlCorner),
                        ) {
                            Text("测试连接")
                        }
                    }
                    Spacer(modifier = Modifier.weight(1f))
                    TextButton(onClick = onDismiss, enabled = !form.isSaving) {
                        Text("取消")
                    }
                    Button(
                        onClick = onSave,
                        enabled = !form.isSaving,
                        shape = RoundedCornerShape(FinSparkDesign.ControlCorner),
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                    ) {
                        Text(if (form.isSaving) "保存中…" else "保存")
                    }
                }
            }
        }
    }

    if (showAllModelsPicker && form.fetchedModels.isNotEmpty()) {
        ModelListPickerDialog(
            models = form.fetchedModels,
            currentModel = form.modelName,
            onSelect = { selected ->
                onSelectModelFromList(selected)
                showAllModelsPicker = false
            },
            onDismiss = { showAllModelsPicker = false },
        )
    }
}

@Composable
private fun ModelListPickerDialog(
    models: List<String>,
    currentModel: String,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val filtered = remember(models, query) {
        val q = query.trim()
        if (q.isEmpty()) models else models.filter { it.contains(q, ignoreCase = true) }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("选择可用模型（${models.size}）") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("搜索模型名称，如 gpt-5.6 / gemini / deepseek") },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.Search,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (filtered.isEmpty()) {
                    Text(
                        text = "没有匹配的模型",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 16.dp),
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 300.dp),
                    ) {
                        itemsIndexed(
                            items = filtered,
                            key = { _, modelId -> modelId },
                        ) { idx, modelId ->
                            val isSelected = currentModel.trim().equals(modelId, ignoreCase = true)
                            val inferredVision = com.finspark.app.ai.client.OpenAiCompatibleClient.inferSupportsVision(modelId)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onSelect(modelId) }
                                    .padding(vertical = 10.dp, horizontal = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = modelId,
                                    style = MaterialTheme.typography.bodyMedium.tabularNums(),
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                    color = if (isSelected) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurface
                                    },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                if (inferredVision == true) {
                                    Spacer(modifier = Modifier.width(6.dp))
                                    ProfileBadge(
                                        text = "识图",
                                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                    )
                                }
                            }
                            if (idx < filtered.lastIndex) {
                                HorizontalDivider(
                                    thickness = FinSparkDesign.BorderWidth,
                                    color = MaterialTheme.colorScheme.outlineVariant,
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("关闭") }
        },
    )
}
