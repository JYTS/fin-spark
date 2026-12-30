package com.finspark.app.ui.ai

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddPhotoAlternate
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BookmarkAdded
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.LocalOffer
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.finspark.app.ai.parser.CategorySuggestion
import com.finspark.app.domain.calculator.LedgerDateTimeHelper
import com.finspark.app.domain.dedup.DraftDuplicateMatch
import com.finspark.app.domain.dedup.DraftDuplicateResolution
import com.finspark.app.domain.dedup.DuplicateConfidence
import com.finspark.app.domain.model.Category
import com.finspark.app.domain.model.LedgerCurrency
import com.finspark.app.domain.model.Tag
import com.finspark.app.domain.model.TransactionType
import com.finspark.app.ui.theme.CategoryColorPalette
import com.finspark.app.ui.theme.CategoryIconMapper
import com.finspark.app.ui.theme.FinSparkDesign
import com.finspark.app.ui.theme.tabularNums
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AiRecordWorkspaceContent(
    uiState: AiRecordUiState,
    inBottomSheet: Boolean,
    onUpdateTextInput: (String) -> Unit,
    onUpdateImageHint: (String) -> Unit,
    onSelectScreenshotUri: (android.net.Uri?) -> Unit,
    onParseText: () -> Unit,
    onParseScreenshot: () -> Unit,
    onCancelParsing: () -> Unit,
    onClearDrafts: () -> Unit,
    onUpdateDraftType: (String, TransactionType) -> Unit,
    onUpdateDraftAmount: (String, String) -> Unit,
    onUpdateDraftCategory: (String, Long) -> Unit,
    onUpdateDraftDate: (String, LocalDate) -> Unit,
    onUpdateDraftNote: (String, String) -> Unit,
    onToggleDraftTag: (String, Long) -> Unit,
    onRemoveSuggestedTag: (String, String) -> Unit,
    onCreateTagForDraft: (String, String, (String) -> Unit, () -> Unit) -> Unit,
    onRemoveDraft: (String) -> Unit,
    onAdoptCategorySuggestion: (String) -> Unit,
    onCommitDrafts: () -> Unit,
    onOpenAiModelSettings: () -> Unit,
    modifier: Modifier = Modifier,
    onUpdateDraftResolution: (String, DraftDuplicateResolution) -> Unit = { _, _ -> },
    zoneId: ZoneId = ZoneId.systemDefault(),
    textInputOverride: String = uiState.textInput,
    imageHintOverride: String = uiState.imageHintInput,
    draftAmountOverrides: Map<String, String> = emptyMap(),
    draftNoteOverrides: Map<String, String> = emptyMap(),
    enabledCustomRuleCount: Int = uiState.enabledCustomRuleCount,
    onOpenCustomRules: (() -> Unit)? = null,
) {
    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri != null) {
            onSelectScreenshotUri(uri)
        }
    }

    var datePickerDraftKey by remember { mutableStateOf<String?>(null) }
    var tagDialogDraftKey by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Scrollable content region uses weight(1f, fill = false) in bottom sheet so pinned bar stays visible above IME
        val scrollModifier = if (inBottomSheet) {
            Modifier
                .fillMaxWidth()
                .weight(1f, fill = false)
                .verticalScroll(rememberScrollState())
        } else {
            Modifier.fillMaxWidth()
        }

        Column(
            modifier = scrollModifier,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Model availability guidance (NO model switcher here per user rule; directs to Settings)
            if (uiState.inputMode == AiRecordInputMode.TEXT && !uiState.hasTextProfile) {
                MissingModelGuidanceCard(
                    title = "尚未配置 AI 模型",
                    body = "请先在「设置 → AI 模型配置」添加至少一套 OpenAI 兼容模型（支持 GPT / DeepSeek / Gemini 等）。",
                    onGoSettings = onOpenAiModelSettings,
                )
            } else if (uiState.inputMode == AiRecordInputMode.IMAGE && !uiState.hasVisionProfile) {
                MissingModelGuidanceCard(
                    title = if (uiState.hasTextProfile) "当前未配置识图模型" else "尚未配置支持识图的 AI 模型",
                    body = "截图记账需要支持视觉（Vision）的模型。请在「设置 → AI 模型配置」开启识图能力或指定识图专用模型。",
                    onGoSettings = onOpenAiModelSettings,
                )
            }

            // Input Form (shown when drafts are empty, or collapsed cleanly once drafts appear)
            if (!uiState.hasDrafts) {
                if (uiState.inputMode == AiRecordInputMode.TEXT) {
                    AiTextInputPanel(
                        textInput = textInputOverride,
                        isParsing = uiState.isParsing,
                        hasModel = uiState.hasTextProfile,
                        activeModelName = uiState.textProfileName,
                        enabledCustomRuleCount = enabledCustomRuleCount,
                        onOpenCustomRules = onOpenCustomRules,
                        onUpdateText = onUpdateTextInput,
                        onParse = onParseText,
                        onCancel = onCancelParsing,
                    )
                } else {
                    AiImageInputPanel(
                        uiState = uiState,
                        imageHint = imageHintOverride,
                        enabledCustomRuleCount = enabledCustomRuleCount,
                        onOpenCustomRules = onOpenCustomRules,
                        onPickImage = {
                            photoPickerLauncher.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                            )
                        },
                        onClearImage = { onSelectScreenshotUri(null) },
                        onUpdateHint = onUpdateImageHint,
                        onParse = onParseScreenshot,
                        onCancel = onCancelParsing,
                    )
                }
            }

            // Error / Inline Notice banners
            uiState.errorMessage?.let { err ->
                Surface(
                    shape = RoundedCornerShape(FinSparkDesign.ControlCorner),
                    color = MaterialTheme.colorScheme.errorContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = err,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                    )
                }
            }

            uiState.inlineNotice?.let { notice ->
                Surface(
                    shape = RoundedCornerShape(FinSparkDesign.ControlCorner),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = notice,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                    )
                }
            }

            // Editable Preview Confirmation Cards (1 or multiple drafts)
            if (uiState.hasDrafts) {
                uiState.drafts.forEachIndexed { idx, draft ->
                    val categoriesForType = if (draft.type == TransactionType.INCOME) {
                        uiState.activeIncomeCategories
                    } else {
                        uiState.activeExpenseCategories
                    }
                    AiDraftEditableCard(
                        index = idx,
                        totalCount = uiState.drafts.size,
                        draft = draft,
                        amountInput = draftAmountOverrides[draft.draftKey] ?: draft.amountInput,
                        noteInput = draftNoteOverrides[draft.draftKey] ?: draft.note,
                        today = uiState.today,
                        zoneId = zoneId,
                        categories = categoriesForType,
                        allTags = uiState.allTags,
                        enabled = !uiState.isCommitting,
                        onSelectType = { onUpdateDraftType(draft.draftKey, it) },
                        onUpdateAmount = { onUpdateDraftAmount(draft.draftKey, it) },
                        onSelectCategory = { onUpdateDraftCategory(draft.draftKey, it) },
                        onAdoptSuggestion = { onAdoptCategorySuggestion(draft.draftKey) },
                        onOpenDatePicker = { datePickerDraftKey = draft.draftKey },
                        onOpenTagDialog = { tagDialogDraftKey = draft.draftKey },
                        onToggleExistingTag = { onToggleDraftTag(draft.draftKey, it) },
                        onRemoveSuggestedTag = { onRemoveSuggestedTag(draft.draftKey, it) },
                        onUpdateNote = { onUpdateDraftNote(draft.draftKey, it) },
                        onUpdateResolution = { onUpdateDraftResolution(draft.draftKey, it) },
                        onRemove = { onRemoveDraft(draft.draftKey) },
                    )
                }
            }
        }

        // Pinned Confirmation Action Bar when drafts are ready
        if (uiState.hasDrafts) {
            HorizontalDivider(
                thickness = FinSparkDesign.BorderWidth,
                color = MaterialTheme.colorScheme.outlineVariant,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedButton(
                    onClick = onClearDrafts,
                    enabled = !uiState.isCommitting,
                    shape = RoundedCornerShape(FinSparkDesign.ControlCorner),
                ) {
                    Text("重新解析")
                }
                Button(
                    onClick = onCommitDrafts,
                    enabled = uiState.allDraftsValid && !uiState.isCommitting,
                    shape = RoundedCornerShape(FinSparkDesign.ControlCorner),
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                    modifier = Modifier.weight(1f),
                ) {
                    if (uiState.isCommitting) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("入账中…")
                    } else {
                        val buttonText = when {
                            uiState.allDraftsSkipped -> if (inBottomSheet) "忽略并关闭" else "忽略并清空"
                            uiState.createCount == 0 && uiState.updateCount > 0 && uiState.skipCount > 0 ->
                                "更新 ${uiState.updateCount} 笔，跳过 ${uiState.skipCount} 笔"
                            uiState.createCount == 0 && uiState.updateCount > 0 ->
                                if (uiState.updateCount == 1) "更新原记录" else "更新原记录（${uiState.updateCount} 笔）"
                            uiState.createCount > 0 && uiState.updateCount > 0 ->
                                "新增 ${uiState.createCount} 笔 · 更新 ${uiState.updateCount} 笔"
                            uiState.createCount > 0 && uiState.skipCount > 0 ->
                                "确认入账（${uiState.createCount} 笔，跳过 ${uiState.skipCount} 笔）"
                            uiState.createCount == 1 -> "确认入账"
                            else -> "确认入账（${uiState.createCount} 笔）"
                        }
                        Text(
                            text = buttonText,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        }
    }

    // 1-tap DatePickerDialog for the selected draft
    datePickerDraftKey?.let { targetKey ->
        val draft = uiState.drafts.firstOrNull { it.draftKey == targetKey }
        if (draft != null) {
            val pickerState = rememberDatePickerState(
                initialSelectedDateMillis = LedgerDateTimeHelper.localDateToUtcPickerMillis(draft.date),
            )
            DatePickerDialog(
                onDismissRequest = { datePickerDraftKey = null },
                confirmButton = {
                    TextButton(
                        onClick = {
                            pickerState.selectedDateMillis?.let { utcMillis ->
                                onUpdateDraftDate(targetKey, LedgerDateTimeHelper.utcPickerMillisToLocalDate(utcMillis))
                            }
                            datePickerDraftKey = null
                        },
                    ) { Text("确定") }
                },
                dismissButton = {
                    TextButton(onClick = { datePickerDraftKey = null }) { Text("取消") }
                },
            ) {
                DatePicker(state = pickerState)
            }
        } else {
            datePickerDraftKey = null
        }
    }

    // Tag picker / inline creator dialog for the selected draft
    tagDialogDraftKey?.let { targetKey ->
        val draft = uiState.drafts.firstOrNull { it.draftKey == targetKey }
        if (draft != null) {
            AiDraftTagPickerDialog(
                allTags = uiState.allTags,
                selectedTagIds = draft.selectedTagIds,
                suggestedNewTags = draft.suggestedNewTagNames,
                onToggleTag = { onToggleDraftTag(targetKey, it) },
                onRemoveSuggestedTag = { onRemoveSuggestedTag(targetKey, it) },
                onCreateTag = { name, onErr, onDone ->
                    onCreateTagForDraft(targetKey, name, onErr, onDone)
                },
                onDismiss = { tagDialogDraftKey = null },
            )
        } else {
            tagDialogDraftKey = null
        }
    }
}

@Composable
private fun MissingModelGuidanceCard(
    title: String,
    body: String,
    onGoSettings: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(FinSparkDesign.CardCorner),
        color = MaterialTheme.colorScheme.surfaceVariant,
        border = BorderStroke(FinSparkDesign.BorderWidth, MaterialTheme.colorScheme.outlineVariant),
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
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
            Text(
                text = body,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedButton(
                onClick = onGoSettings,
                shape = RoundedCornerShape(FinSparkDesign.ControlCorner),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Settings,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text("前往设置配置 AI 模型")
            }
        }
    }
}

@Composable
private fun AiTextInputPanel(
    textInput: String,
    isParsing: Boolean,
    hasModel: Boolean,
    activeModelName: String?,
    enabledCustomRuleCount: Int = 0,
    onOpenCustomRules: (() -> Unit)? = null,
    onUpdateText: (String) -> Unit,
    onParse: () -> Unit,
    onCancel: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlinedTextField(
            value = textInput,
            onValueChange = onUpdateText,
            label = { Text("输入一句话或多笔账单") },
            placeholder = { Text("例如：午饭牛肉面 32，下午打车 18，昨天买羽毛球拍 380") },
            minLines = 3,
            maxLines = 5,
            enabled = !isParsing,
            modifier = Modifier.fillMaxWidth(),
        )

        // Quick sample chips when empty
        if (textInput.isBlank() && !isParsing) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                listOf(
                    "午饭轻食 38，下午瑞幸咖啡 19",
                    "昨天打车回家 42.5",
                    "本月工资到账 12800",
                ).forEach { sample ->
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable { onUpdateText(sample) },
                    ) {
                        Text(
                            text = sample,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        )
                    }
                }
            }
        }

        if (onOpenCustomRules != null) {
            AiRulesQuickChip(
                enabledCount = enabledCustomRuleCount,
                onClick = onOpenCustomRules,
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = activeModelName?.let { "当前默认模型：$it" } ?: "需先在设置配置模型",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(modifier = Modifier.width(8.dp))
            if (isParsing) {
                OutlinedButton(
                    onClick = onCancel,
                    shape = RoundedCornerShape(FinSparkDesign.ControlCorner),
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(14.dp),
                        strokeWidth = 2.dp,
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("取消解析")
                }
            } else {
                Button(
                    onClick = onParse,
                    enabled = hasModel && textInput.isNotBlank(),
                    shape = RoundedCornerShape(FinSparkDesign.ControlCorner),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AutoAwesome,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("AI 智能解析")
                }
            }
        }
    }
}

@Composable
private fun AiRulesQuickChip(
    enabledCount: Int,
    onClick: () -> Unit,
) {
    Surface(
        shape = CircleShape,
        color = if (enabledCount > 0) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)
        } else {
            MaterialTheme.colorScheme.surfaceVariant
        },
        modifier = Modifier
            .clip(CircleShape)
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.BookmarkAdded,
                contentDescription = null,
                tint = if (enabledCount > 0) {
                    MaterialTheme.colorScheme.onPrimaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                modifier = Modifier.size(13.dp),
            )
            Text(
                text = if (enabledCount > 0) "AI 规则 · ${enabledCount}条生效" else "添加 AI 规则（固定备注/分类）",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = if (enabledCount > 0) FontWeight.Medium else FontWeight.Normal,
                color = if (enabledCount > 0) {
                    MaterialTheme.colorScheme.onPrimaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
        }
    }
}

@Composable
private fun AiImageInputPanel(
    uiState: AiRecordUiState,
    imageHint: String,
    enabledCustomRuleCount: Int = 0,
    onOpenCustomRules: (() -> Unit)? = null,
    onPickImage: () -> Unit,
    onClearImage: () -> Unit,
    onUpdateHint: (String) -> Unit,
    onParse: () -> Unit,
    onCancel: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (uiState.selectedImageUri == null && !uiState.hasInMemoryImage) {
            Surface(
                shape = RoundedCornerShape(FinSparkDesign.CardCorner),
                color = MaterialTheme.colorScheme.background,
                border = BorderStroke(FinSparkDesign.BorderWidth, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(FinSparkDesign.CardCorner))
                    .clickable(enabled = !uiState.isParsing, onClick = onPickImage),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 26.dp, horizontal = 16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(46.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primaryContainer),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.AddPhotoAlternate,
                            contentDescription = "选择账单截图",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(24.dp),
                        )
                    }
                    Text(
                        text = "点击从相册选择 1 张账单或支付截图",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = "无需存储权限 · 自动压缩至 1.5MB 以内 · 图片绝不入库",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        } else {
            Surface(
                shape = RoundedCornerShape(FinSparkDesign.CardCorner),
                color = MaterialTheme.colorScheme.background,
                border = BorderStroke(FinSparkDesign.BorderWidth, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(72.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant),
                        contentAlignment = Alignment.Center,
                    ) {
                        val thumb = uiState.selectedImageThumbnail
                        when {
                            thumb != null -> Image(
                                bitmap = thumb,
                                contentDescription = "已选截图预览",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.size(72.dp),
                            )
                            uiState.isLoadingThumbnail -> CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.dp,
                            )
                            else -> Icon(
                                imageVector = Icons.Rounded.AddPhotoAlternate,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = "已选择 1 张截图",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = "更换图片",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.clickable(enabled = !uiState.isParsing, onClick = onPickImage),
                            )
                            Text(
                                text = "移除",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.error,
                                modifier = Modifier.clickable(enabled = !uiState.isParsing, onClick = onClearImage),
                            )
                        }
                    }
                }
            }
        }

        OutlinedTextField(
            value = imageHint,
            onValueChange = onUpdateHint,
            label = { Text("补充说明（可选）") },
            placeholder = { Text("例如：只记今天的外卖，忽略退款") },
            singleLine = true,
            enabled = !uiState.isParsing,
            modifier = Modifier.fillMaxWidth(),
        )

        if (onOpenCustomRules != null) {
            AiRulesQuickChip(
                enabledCount = enabledCustomRuleCount,
                onClick = onOpenCustomRules,
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = uiState.visionProfileName?.let { "当前识图模型：$it" } ?: "需先配置支持识图的模型",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(modifier = Modifier.width(8.dp))
            if (uiState.isParsing) {
                OutlinedButton(
                    onClick = onCancel,
                    shape = RoundedCornerShape(FinSparkDesign.ControlCorner),
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(14.dp),
                        strokeWidth = 2.dp,
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("取消解析")
                }
            } else {
                Button(
                    onClick = onParse,
                    enabled = uiState.hasVisionProfile && (uiState.selectedImageUri != null || uiState.hasInMemoryImage),
                    shape = RoundedCornerShape(FinSparkDesign.ControlCorner),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AutoAwesome,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("AI 识图解析")
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AiDraftEditableCard(
    index: Int,
    totalCount: Int,
    draft: EditableAiDraft,
    amountInput: String,
    noteInput: String,
    today: LocalDate,
    zoneId: ZoneId,
    categories: List<Category>,
    allTags: List<Tag>,
    enabled: Boolean,
    onSelectType: (TransactionType) -> Unit,
    onUpdateAmount: (String) -> Unit,
    onSelectCategory: (Long) -> Unit,
    onAdoptSuggestion: () -> Unit,
    onOpenDatePicker: () -> Unit,
    onOpenTagDialog: () -> Unit,
    onToggleExistingTag: (Long) -> Unit,
    onRemoveSuggestedTag: (String) -> Unit,
    onUpdateNote: (String) -> Unit,
    onUpdateResolution: (DraftDuplicateResolution) -> Unit,
    onRemove: () -> Unit,
) {
    val isAmountValid = draft.parsedAmountCents != null
    val totalTagCount = draft.selectedTagIds.size + draft.suggestedNewTagNames.size
    val dateLabel = when (draft.date) {
        today -> "今天"
        today.minusDays(1) -> "昨天"
        else -> "${draft.date.monthValue}月${draft.date.dayOfMonth}日"
    }
    val isSkipped = draft.resolution == DraftDuplicateResolution.SKIP
    val hasMatchedTx = draft.duplicateMatch?.matchedTransaction != null

    if (isSkipped) {
        Surface(
            shape = RoundedCornerShape(FinSparkDesign.CardCorner),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
            border = BorderStroke(FinSparkDesign.BorderWidth, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (totalCount > 1) {
                        Text(
                            text = "第 ${index + 1} 笔",
                            style = MaterialTheme.typography.labelSmall.tabularNums(),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Text(
                        text = "${if (draft.type == TransactionType.INCOME) "+" else "-"}¥$amountInput",
                        style = MaterialTheme.typography.titleSmall.tabularNums(),
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = noteInput.ifBlank { dateLabel },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surface,
                    ) {
                        Text(
                            text = "已跳过",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                        )
                    }
                }
                val skipMatch = draft.duplicateMatch
                if (skipMatch?.matchedTransaction != null) {
                    DraftDuplicateCompareBanner(
                        match = skipMatch,
                        currentResolution = draft.resolution,
                        zoneId = zoneId,
                        enabled = enabled,
                        onSelectResolution = onUpdateResolution,
                    )
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        TextButton(
                            enabled = enabled,
                            onClick = { onUpdateResolution(DraftDuplicateResolution.CREATE_NEW) },
                        ) {
                            Text("恢复入账")
                        }
                    }
                }
            }
        }
        return
    }

    val cardBorderColor = when {
        !isAmountValid -> MaterialTheme.colorScheme.error
        hasMatchedTx -> MaterialTheme.colorScheme.secondary.copy(alpha = 0.65f)
        else -> MaterialTheme.colorScheme.outlineVariant
    }

    Surface(
        shape = RoundedCornerShape(FinSparkDesign.CardCorner),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            FinSparkDesign.BorderWidth,
            cardBorderColor,
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            draft.duplicateMatch?.let { match ->
                DraftDuplicateCompareBanner(
                    match = match,
                    currentResolution = draft.resolution,
                    zoneId = zoneId,
                    enabled = enabled,
                    onSelectResolution = onUpdateResolution,
                )
            }
            // Card top row: Draft index + Expense/Income switch + Remove button
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (totalCount > 1) {
                        Text(
                            text = "第 ${index + 1} 笔",
                            style = MaterialTheme.typography.labelMedium.tabularNums(),
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceVariant,
                    ) {
                        Row(modifier = Modifier.padding(2.dp)) {
                            listOf(
                                TransactionType.EXPENSE to "支出",
                                TransactionType.INCOME to "收入",
                            ).forEach { (type, label) ->
                                val active = draft.type == type
                                Surface(
                                    shape = CircleShape,
                                    color = if (active) MaterialTheme.colorScheme.surface else androidx.compose.ui.graphics.Color.Transparent,
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .clickable(enabled = enabled) { onSelectType(type) },
                                ) {
                                    Text(
                                        text = label,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                                        color = if (active && type == TransactionType.INCOME) {
                                            FinSparkDesign.colors.income
                                        } else if (active) {
                                            MaterialTheme.colorScheme.onSurface
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                    )
                                }
                            }
                        }
                    }
                }

                IconButton(onClick = onRemove, enabled = enabled, modifier = Modifier.size(30.dp)) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteOutline,
                        contentDescription = "删除该草稿",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }

            // Amount + Date + Tags row
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = amountInput,
                    onValueChange = onUpdateAmount,
                    prefix = { Text("¥") },
                    isError = !isAmountValid,
                    enabled = enabled,
                    singleLine = true,
                    textStyle = MaterialTheme.typography.titleMedium.tabularNums(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.weight(1f),
                )
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable(enabled = enabled, onClick = onOpenDatePicker),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CalendarMonth,
                            contentDescription = "修改日期",
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(14.dp),
                        )
                        Text(
                            text = dateLabel,
                            style = MaterialTheme.typography.labelMedium.tabularNums(),
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }
                }
                Surface(
                    shape = CircleShape,
                    color = if (totalTagCount > 0) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant
                    },
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable(enabled = enabled, onClick = onOpenTagDialog),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.LocalOffer,
                            contentDescription = "标签",
                            tint = if (totalTagCount > 0) {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.size(14.dp),
                        )
                        if (totalTagCount > 0) {
                            Text(
                                text = "$totalTagCount",
                                style = MaterialTheme.typography.labelMedium.tabularNums(),
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                            )
                        }
                    }
                }
            }

            // Category horizontal chips
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                categories.forEach { cat ->
                    val selected = cat.id == draft.categoryId
                    Surface(
                        shape = CircleShape,
                        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.background,
                        border = BorderStroke(
                            FinSparkDesign.BorderWidth,
                            if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                        ),
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable(enabled = enabled) { onSelectCategory(cat.id) },
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                imageVector = CategoryIconMapper.iconFor(cat.iconKey),
                                contentDescription = null,
                                tint = if (selected) {
                                    MaterialTheme.colorScheme.onPrimary
                                } else {
                                    CategoryColorPalette.styleFor(
                                        iconKey = cat.iconKey,
                                        type = cat.type,
                                        isDark = FinSparkDesign.colors.isDark,
                                        colorArgb = cat.colorArgb,
                                        categoryName = cat.name,
                                    ).iconColor
                                },
                                modifier = Modifier.size(14.dp),
                            )
                            Text(
                                text = cat.name,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }
            }

            // Opt-in category suggestion chip (only shown when AI proposed a new/archived category)
            draft.categorySuggestion?.let { suggestion ->
                val promptText = when (suggestion) {
                    is CategorySuggestion.CreateNew -> "AI 建议新建分类「${suggestion.suggestedName}」"
                    is CategorySuggestion.RestoreArchived -> "匹配到已归档分类「${suggestion.category.name}」"
                }
                val actionLabel = when (suggestion) {
                    is CategorySuggestion.CreateNew -> "+ 新建并选用"
                    is CategorySuggestion.RestoreArchived -> "恢复并选用"
                }
                Surface(
                    shape = RoundedCornerShape(FinSparkDesign.ControlCorner),
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = promptText,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.weight(1f),
                        )
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .clip(CircleShape)
                                .clickable(enabled = enabled, onClick = onAdoptSuggestion),
                        ) {
                            Text(
                                text = actionLabel,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                            )
                        }
                    }
                }
            }

            // Note field
            OutlinedTextField(
                value = noteInput,
                onValueChange = onUpdateNote,
                label = { Text("备注") },
                placeholder = { Text("商户或消费说明") },
                enabled = enabled,
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            // Interactive active & AI-suggested tag chips (tap × to remove before committing)
            if (totalTagCount > 0) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    draft.selectedTagIds.forEach { tid ->
                        val tag = allTags.firstOrNull { it.id == tid }
                        if (tag != null) {
                            DraftTagRemovableChip(
                                label = "#${tag.name}",
                                isSuggestedNew = false,
                                enabled = enabled,
                                onRemove = { onToggleExistingTag(tag.id) },
                            )
                        }
                    }
                    draft.suggestedNewTagNames.forEach { newName ->
                        DraftTagRemovableChip(
                            label = "#$newName (新)",
                            isSuggestedNew = true,
                            enabled = enabled,
                            onRemove = { onRemoveSuggestedTag(newName) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DraftTagRemovableChip(
    label: String,
    isSuggestedNew: Boolean,
    enabled: Boolean,
    onRemove: () -> Unit,
) {
    Surface(
        shape = CircleShape,
        color = if (isSuggestedNew) {
            MaterialTheme.colorScheme.secondaryContainer
        } else {
            MaterialTheme.colorScheme.primaryContainer
        },
        modifier = Modifier
            .clip(CircleShape)
            .clickable(enabled = enabled, onClick = onRemove),
    ) {
        Row(
            modifier = Modifier.padding(start = 9.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = if (isSuggestedNew) {
                    MaterialTheme.colorScheme.onSecondaryContainer
                } else {
                    MaterialTheme.colorScheme.onPrimaryContainer
                },
            )
            Icon(
                imageVector = Icons.Rounded.Close,
                contentDescription = "移除标签 $label",
                tint = if (isSuggestedNew) {
                    MaterialTheme.colorScheme.onSecondaryContainer
                } else {
                    MaterialTheme.colorScheme.onPrimaryContainer
                },
                modifier = Modifier.size(13.dp),
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AiDraftTagPickerDialog(
    allTags: List<Tag>,
    selectedTagIds: Set<Long>,
    suggestedNewTags: List<String>,
    onToggleTag: (Long) -> Unit,
    onRemoveSuggestedTag: (String) -> Unit,
    onCreateTag: (String, (String) -> Unit, () -> Unit) -> Unit,
    onDismiss: () -> Unit,
) {
    var newTagInput by remember { mutableStateOf("") }
    var tagError by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("选择或编辑标签") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (suggestedNewTags.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "AI 建议的新标签（点击 × 可取消，保留的将在入账时创建）：",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            suggestedNewTags.forEach { tagName ->
                                FilterChip(
                                    selected = true,
                                    onClick = { onRemoveSuggestedTag(tagName) },
                                    label = { Text("#$tagName (新)") },
                                    trailingIcon = {
                                        Icon(
                                            imageVector = Icons.Rounded.Close,
                                            contentDescription = "取消新标签 $tagName",
                                            modifier = Modifier.size(15.dp),
                                        )
                                    },
                                )
                            }
                        }
                    }
                }
                if (allTags.isNotEmpty()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        allTags.forEach { tag ->
                            FilterChip(
                                selected = tag.id in selectedTagIds,
                                onClick = { onToggleTag(tag.id) },
                                label = { Text("#${tag.name}") },
                            )
                        }
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = newTagInput,
                        onValueChange = {
                            newTagInput = it.take(16)
                            tagError = null
                        },
                        placeholder = { Text("新建标签") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        onClick = {
                            onCreateTag(
                                newTagInput,
                                { err -> tagError = err },
                                {
                                    newTagInput = ""
                                    tagError = null
                                },
                            )
                        },
                    ) {
                        Text("添加")
                    }
                }
                tagError?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("完成") }
        },
    )
}

private val AI_DUP_TIME_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("MM-dd HH:mm")

@Composable
private fun DraftDuplicateCompareBanner(
    match: DraftDuplicateMatch,
    currentResolution: DraftDuplicateResolution,
    zoneId: ZoneId,
    enabled: Boolean,
    onSelectResolution: (DraftDuplicateResolution) -> Unit,
) {
    val matchedTx = match.matchedTransaction
    val matchedPending = match.matchedPending

    if (matchedTx != null) {
        val timeText = Instant.ofEpochMilli(matchedTx.occurredAt)
            .atZone(zoneId)
            .format(AI_DUP_TIME_FORMATTER)
        val amountText = LedgerCurrency.formatCentsGrouped(matchedTx.amountCents)
        val desc = matchedTx.note.ifBlank { matchedTx.categoryName }
        val badgeTitle = when {
            match.confidence == DuplicateConfidence.HIGH && match.canEnrichExisting -> "账本已有简略记录，建议补全"
            match.confidence == DuplicateConfidence.HIGH -> "账本已有相同记录"
            else -> "同日已有同金额记录，请核对"
        }

        Surface(
            shape = RoundedCornerShape(FinSparkDesign.ControlCorner),
            color = MaterialTheme.colorScheme.secondaryContainer,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.WarningAmber,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.size(15.dp),
                    )
                    Text(
                        text = badgeTitle,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                }
                Text(
                    text = "$timeText · ${matchedTx.sourceLabel} · ${matchedTx.categoryName} · $desc ($amountText)",
                    style = MaterialTheme.typography.labelSmall.tabularNums(),
                    color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.9f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    listOf(
                        DraftDuplicateResolution.UPDATE_EXISTING to "更新原记录",
                        DraftDuplicateResolution.SKIP to "忽略",
                        DraftDuplicateResolution.CREATE_NEW to "仍记新笔",
                    ).forEach { (action, label) ->
                        val selected = currentResolution == action
                        Surface(
                            shape = CircleShape,
                            color = if (selected) {
                                MaterialTheme.colorScheme.secondary
                            } else {
                                MaterialTheme.colorScheme.surface.copy(alpha = 0.85f)
                            },
                            border = BorderStroke(
                                FinSparkDesign.BorderWidth,
                                if (selected) {
                                    MaterialTheme.colorScheme.secondary
                                } else {
                                    MaterialTheme.colorScheme.outlineVariant
                                },
                            ),
                            modifier = Modifier
                                .clip(CircleShape)
                                .clickable(enabled = enabled) { onSelectResolution(action) },
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (selected) {
                                    MaterialTheme.colorScheme.onSecondary
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                },
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            )
                        }
                    }
                }
            }
        }
    } else if (matchedPending != null) {
        val pendingNote = matchedPending.note.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()
        Surface(
            shape = RoundedCornerShape(FinSparkDesign.ControlCorner),
            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                text = "确认入账后将自动核销待确认通知（${matchedPending.sourceAppLabel}$pendingNote）",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
            )
        }
    }
}
