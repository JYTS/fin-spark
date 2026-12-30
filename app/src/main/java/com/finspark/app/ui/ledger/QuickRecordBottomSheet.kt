package com.finspark.app.ui.ledger

import android.content.res.Configuration
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Backspace
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Dialpad
import androidx.compose.material.icons.rounded.LocalOffer
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.finspark.app.domain.calculator.AmountEvalResult
import com.finspark.app.domain.calculator.LedgerDateTimeHelper
import com.finspark.app.domain.dedup.DraftDuplicateResolution
import com.finspark.app.domain.model.Category
import com.finspark.app.domain.model.LedgerCurrency
import com.finspark.app.domain.model.Tag
import com.finspark.app.domain.model.TransactionType
import com.finspark.app.ui.ai.AiRecordInputMode
import com.finspark.app.ui.ai.AiRecordUiState
import com.finspark.app.ui.ai.AiCustomRulesDialog
import com.finspark.app.ui.ai.AiRecordWorkspaceContent
import com.finspark.app.ui.theme.CategoryIconBadge
import com.finspark.app.ui.theme.CategoryIconMapper
import com.finspark.app.ui.theme.FinSparkDesign
import com.finspark.app.ui.theme.FinSparkTheme
import com.finspark.app.ui.theme.tabularNums
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

enum class QuickRecordEntryTab {
    MANUAL,
    AI_TEXT,
    AI_IMAGE,
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QuickRecordBottomSheet(
    uiState: QuickRecordUiState,
    onDismiss: () -> Unit,
    onSelectType: (TransactionType) -> Unit,
    onSelectCategory: (Long) -> Unit,
    onDigit: (Char) -> Unit,
    onDot: () -> Unit,
    onOperator: (Char) -> Unit,
    onBackspace: () -> Unit,
    onSelectDate: (LocalDate) -> Unit,
    onUpdateNote: (String) -> Unit,
    onToggleTag: (Long) -> Unit,
    onCreateTag: (String, (String) -> Unit, () -> Unit) -> Unit,
    onSave: (keepOpen: Boolean) -> Unit,
    onDelete: () -> Unit,
    onTogglePeriodicFixed: () -> Unit = {},
    onQuickUpdateMatchedTransaction: () -> Unit = {},
    onQuickDismissDuplicateDialog: () -> Unit = {},
    onQuickResolveDuplicateAndSave: (DraftDuplicateResolution) -> Unit = {},
    zoneId: ZoneId = ZoneId.systemDefault(),
    aiUiState: AiRecordUiState? = null,
    activeEntryTab: QuickRecordEntryTab = QuickRecordEntryTab.MANUAL,
    onSelectEntryTab: (QuickRecordEntryTab) -> Unit = {},
    onAiUpdateTextInput: (String) -> Unit = {},
    onAiUpdateImageHint: (String) -> Unit = {},
    onAiSelectScreenshotUri: (android.net.Uri?) -> Unit = {},
    onAiParseText: () -> Unit = {},
    onAiParseScreenshot: () -> Unit = {},
    onAiCancelParsing: () -> Unit = {},
    onAiClearDrafts: () -> Unit = {},
    onAiUpdateDraftType: (String, TransactionType) -> Unit = { _, _ -> },
    onAiUpdateDraftAmount: (String, String) -> Unit = { _, _ -> },
    onAiUpdateDraftCategory: (String, Long) -> Unit = { _, _ -> },
    onAiUpdateDraftDate: (String, LocalDate) -> Unit = { _, _ -> },
    onAiUpdateDraftNote: (String, String) -> Unit = { _, _ -> },
    onAiToggleDraftTag: (String, Long) -> Unit = { _, _ -> },
    onAiRemoveSuggestedTag: (String, String) -> Unit = { _, _ -> },
    onAiCreateTagForDraft: (String, String, (String) -> Unit, () -> Unit) -> Unit = { _, _, _, _ -> },
    onAiRemoveDraft: (String) -> Unit = {},
    onAiAdoptCategorySuggestion: (String) -> Unit = {},
    onAiUpdateDraftResolution: (String, DraftDuplicateResolution) -> Unit = { _, _ -> },
    onAiCommitDrafts: () -> Unit = {},
    onOpenAiModelSettings: () -> Unit = {},
    onAiAddCustomRule: ((String, (String?) -> Unit) -> Unit)? = null,
    onAiUpdateCustomRule: ((String, String, (String?) -> Unit) -> Unit)? = null,
    onAiToggleCustomRule: ((String, Boolean) -> Unit)? = null,
    onAiDeleteCustomRule: ((String) -> Unit)? = null,
    noteInput: String = uiState.note,
    aiTextInput: String = aiUiState?.textInput.orEmpty(),
    aiImageHintInput: String = aiUiState?.imageHintInput.orEmpty(),
    aiDraftAmounts: Map<String, String> = emptyMap(),
    aiDraftNotes: Map<String, String> = emptyMap(),
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val focusManager = LocalFocusManager.current
    var showAiRulesDialog by remember { mutableStateOf(false) }
    val hasRulesCallbacks = onAiAddCustomRule != null &&
        onAiUpdateCustomRule != null &&
        onAiToggleCustomRule != null &&
        onAiDeleteCustomRule != null
    val effectiveTab = if (uiState.isEditMode || aiUiState == null) {
        QuickRecordEntryTab.MANUAL
    } else {
        activeEntryTab
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
        contentWindowInsets = { WindowInsets(0) },
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // Dedicated top row for 3-mode create switcher (keeps 360dp layouts spacious)
            if (!uiState.isEditMode && aiUiState != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, bottom = 10.dp),
                    horizontalArrangement = Arrangement.Center,
                ) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceVariant,
                    ) {
                        Row(modifier = Modifier.padding(3.dp)) {
                            listOf(
                                QuickRecordEntryTab.MANUAL to "手动",
                                QuickRecordEntryTab.AI_TEXT to "AI 文字",
                                QuickRecordEntryTab.AI_IMAGE to "AI 截图",
                            ).forEach { (tab, label) ->
                                val selected = effectiveTab == tab
                                Surface(
                                    shape = CircleShape,
                                    color = if (selected) {
                                        MaterialTheme.colorScheme.surface
                                    } else {
                                        androidx.compose.ui.graphics.Color.Transparent
                                    },
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .clickable {
                                            focusManager.clearFocus()
                                            onSelectEntryTab(tab)
                                        },
                                ) {
                                    Text(
                                        text = label,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                        color = if (selected) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (effectiveTab == QuickRecordEntryTab.MANUAL) {
                QuickRecordSheetContent(
                    uiState = uiState,
                    noteInput = noteInput,
                    onSelectType = onSelectType,
                    onSelectCategory = onSelectCategory,
                    onDigit = onDigit,
                    onDot = onDot,
                    onOperator = onOperator,
                    onBackspace = onBackspace,
                    onSelectDate = onSelectDate,
                    onUpdateNote = onUpdateNote,
                    onToggleTag = onToggleTag,
                    onCreateTag = onCreateTag,
                    onSave = onSave,
                    onDelete = onDelete,
                    onTogglePeriodicFixed = onTogglePeriodicFixed,
                    onUpdateMatchedTransaction = onQuickUpdateMatchedTransaction,
                    onDismissDuplicateDialog = onQuickDismissDuplicateDialog,
                    onResolveDuplicateAndSave = onQuickResolveDuplicateAndSave,
                    zoneId = zoneId,
                )
            } else if (aiUiState != null) {
                AiRecordWorkspaceContent(
                    uiState = aiUiState,
                    inBottomSheet = true,
                    zoneId = zoneId,
                    textInputOverride = aiTextInput,
                    imageHintOverride = aiImageHintInput,
                    draftAmountOverrides = aiDraftAmounts,
                    draftNoteOverrides = aiDraftNotes,
                    onUpdateTextInput = onAiUpdateTextInput,
                    onUpdateImageHint = onAiUpdateImageHint,
                    onSelectScreenshotUri = onAiSelectScreenshotUri,
                    onParseText = onAiParseText,
                    onParseScreenshot = onAiParseScreenshot,
                    onCancelParsing = onAiCancelParsing,
                    onClearDrafts = onAiClearDrafts,
                    onUpdateDraftType = onAiUpdateDraftType,
                    onUpdateDraftAmount = onAiUpdateDraftAmount,
                    onUpdateDraftCategory = onAiUpdateDraftCategory,
                    onUpdateDraftDate = onAiUpdateDraftDate,
                    onUpdateDraftNote = onAiUpdateDraftNote,
                    onToggleDraftTag = onAiToggleDraftTag,
                    onRemoveSuggestedTag = onAiRemoveSuggestedTag,
                    onCreateTagForDraft = onAiCreateTagForDraft,
                    onRemoveDraft = onAiRemoveDraft,
                    onAdoptCategorySuggestion = onAiAdoptCategorySuggestion,
                    onUpdateDraftResolution = onAiUpdateDraftResolution,
                    onCommitDrafts = onAiCommitDrafts,
                    onOpenAiModelSettings = onOpenAiModelSettings,
                    enabledCustomRuleCount = aiUiState.enabledCustomRuleCount,
                    onOpenCustomRules = if (hasRulesCallbacks) {
                        { showAiRulesDialog = true }
                    } else {
                        null
                    },
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .navigationBarsPadding()
                        .imePadding()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
        }
    }

    if (showAiRulesDialog && aiUiState != null && hasRulesCallbacks) {
        AiCustomRulesDialog(
            rules = aiUiState.customRules,
            onAddRule = onAiAddCustomRule!!,
            onUpdateRule = onAiUpdateCustomRule!!,
            onToggleRule = onAiToggleCustomRule!!,
            onDeleteRule = onAiDeleteCustomRule!!,
            onDismiss = { showAiRulesDialog = false },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun QuickRecordSheetContent(
    uiState: QuickRecordUiState,
    onSelectType: (TransactionType) -> Unit,
    onSelectCategory: (Long) -> Unit,
    onDigit: (Char) -> Unit,
    onDot: () -> Unit,
    onOperator: (Char) -> Unit,
    onBackspace: () -> Unit,
    onSelectDate: (LocalDate) -> Unit,
    onUpdateNote: (String) -> Unit,
    onToggleTag: (Long) -> Unit,
    onCreateTag: (String, (String) -> Unit, () -> Unit) -> Unit,
    onSave: (keepOpen: Boolean) -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
    noteInput: String = uiState.note,
    onTogglePeriodicFixed: () -> Unit = {},
    onUpdateMatchedTransaction: () -> Unit = {},
    onDismissDuplicateDialog: () -> Unit = {},
    onResolveDuplicateAndSave: (DraftDuplicateResolution) -> Unit = {},
    zoneId: ZoneId = ZoneId.systemDefault(),
) {
    val focusManager = LocalFocusManager.current
    var isNoteFocused by remember { mutableStateOf(false) }
    var showCalendarPicker by remember { mutableStateOf(false) }
    var showTagDialog by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }

    val imeVisible = WindowInsets.isImeVisible
    val collapseCustomKeypad = isNoteFocused || imeVisible

    Column(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .imePadding(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Top segmented switch + mode chip
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                TypeSegmentedToggle(
                    selected = uiState.type,
                    onSelect = onSelectType,
                )
                Surface(
                    shape = CircleShape,
                    color = if (uiState.isPeriodicFixed) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant
                    },
                    border = BorderStroke(
                        FinSparkDesign.BorderWidth,
                        if (uiState.isPeriodicFixed) {
                            MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
                        } else {
                            MaterialTheme.colorScheme.outlineVariant
                        },
                    ),
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable {
                            focusManager.clearFocus()
                            onTogglePeriodicFixed()
                        },
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        if (uiState.isPeriodicFixed) {
                            Icon(
                                imageVector = Icons.Rounded.Repeat,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.size(13.dp),
                            )
                        }
                        Text(
                            text = if (uiState.isPeriodicFixed) "周期固定" else "日常",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = if (uiState.isPeriodicFixed) {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    }
                }
            }

            // Amount display bar (tapping restores custom keypad)
            AmountDisplayBar(
                uiState = uiState,
                onTapToRestoreKeypad = { focusManager.clearFocus() },
            )

            // Category grid
            CategorySelectorGrid(
                categories = uiState.categories,
                selectedCategoryId = uiState.selectedCategoryId,
                onSelectCategory = {
                    focusManager.clearFocus()
                    onSelectCategory(it)
                },
            )

            // Date + Tag + Note bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable {
                            focusManager.clearFocus()
                            showCalendarPicker = true
                        },
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CalendarMonth,
                            contentDescription = "选择日期",
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(14.dp),
                        )
                        Text(
                            text = formatDateChipLabel(uiState.selectedDate, uiState.today),
                            style = MaterialTheme.typography.labelMedium.tabularNums(),
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }
                }

                Surface(
                    shape = CircleShape,
                    color = if (uiState.selectedTagIds.isNotEmpty()) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant
                    },
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable {
                            focusManager.clearFocus()
                            showTagDialog = true
                        },
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.LocalOffer,
                            contentDescription = "选择标签",
                            tint = if (uiState.selectedTagIds.isNotEmpty()) {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.size(14.dp),
                        )
                        Text(
                            text = if (uiState.selectedTagIds.isEmpty()) {
                                "标签"
                            } else {
                                "标签(${uiState.selectedTagIds.size})"
                            },
                            style = MaterialTheme.typography.labelMedium.tabularNums(),
                            color = if (uiState.selectedTagIds.isNotEmpty()) {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    }
                }

                // Compact note field with full-box tap target via decorationBox
                BasicTextField(
                    value = noteInput,
                    onValueChange = onUpdateNote,
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodySmall.copy(
                        color = MaterialTheme.colorScheme.onSurface,
                    ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                    modifier = Modifier
                        .weight(1f)
                        .height(36.dp)
                        .onFocusChanged { isNoteFocused = it.isFocused },
                    decorationBox = { innerTextField ->
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(36.dp)
                                .clip(RoundedCornerShape(FinSparkDesign.ControlCorner))
                                .background(MaterialTheme.colorScheme.background)
                                .border(
                                    width = FinSparkDesign.BorderWidth,
                                    color = if (isNoteFocused) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.outlineVariant
                                    },
                                    shape = RoundedCornerShape(FinSparkDesign.ControlCorner),
                                )
                                .padding(horizontal = 10.dp),
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            if (uiState.note.isEmpty()) {
                                Text(
                                    text = "添加备注…",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                )
                            }
                            innerTextField()
                        }
                    },
                )
            }

            if (uiState.errorMessage != null) {
                Text(
                    text = uiState.errorMessage,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.error,
                )
            } else if (uiState.inlineNotice != null) {
                Text(
                    text = uiState.inlineNotice,
                    style = MaterialTheme.typography.labelMedium.tabularNums(),
                    color = FinSparkDesign.colors.income,
                )
            } else if (!uiState.isEditMode && uiState.duplicateMatch != null) {
                val match = uiState.duplicateMatch
                val matchedTx = match.matchedTransaction
                val matchedPending = match.matchedPending
                if (matchedTx != null) {
                    val timeLabel = Instant.ofEpochMilli(matchedTx.occurredAt)
                        .atZone(zoneId)
                        .format(QUICK_DUP_TIME_FORMATTER)
                    val desc = matchedTx.note.ifBlank { matchedTx.categoryName }
                    Surface(
                        shape = RoundedCornerShape(FinSparkDesign.ControlCorner),
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = "已有同金额：$timeLabel · ${matchedTx.sourceLabel} · $desc",
                                style = MaterialTheme.typography.labelSmall.tabularNums(),
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.secondary,
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .clickable(enabled = !uiState.isSaving) {
                                        focusManager.clearFocus()
                                        onUpdateMatchedTransaction()
                                    },
                            ) {
                                Text(
                                    text = "更新原笔",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSecondary,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                )
                            }
                        }
                    }
                } else if (matchedPending != null) {
                    Surface(
                        shape = RoundedCornerShape(FinSparkDesign.ControlCorner),
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = "保存时将自动核销待确认通知：${matchedPending.sourceAppLabel}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))
        HorizontalDivider(
            thickness = FinSparkDesign.BorderWidth,
            color = MaterialTheme.colorScheme.outlineVariant,
        )

        if (collapseCustomKeypad) {
            // Compact IME action bar prevents double-keyboard squishing on narrow screens
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedButton(
                    onClick = { focusManager.clearFocus() },
                    shape = RoundedCornerShape(FinSparkDesign.ControlCorner),
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Dialpad,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.size(6.dp))
                    Text("切回数字键盘")
                }
                Button(
                    onClick = {
                        focusManager.clearFocus()
                        onSave(false)
                    },
                    enabled = !uiState.isSaving,
                    shape = RoundedCornerShape(FinSparkDesign.ControlCorner),
                    modifier = Modifier.weight(1f),
                ) {
                    Text(if (uiState.isEditMode) "更新" else "保存")
                }
            }
        } else {
            CustomCalculatorKeypad(
                isEditMode = uiState.isEditMode,
                isSaving = uiState.isSaving,
                onDigit = onDigit,
                onDot = onDot,
                onOperator = onOperator,
                onBackspace = onBackspace,
                onSecondaryAction = {
                    if (uiState.isEditMode) {
                        showDeleteConfirm = true
                    } else {
                        onSave(true)
                    }
                },
                onPrimaryAction = { onSave(false) },
            )
        }
    }

    if (showCalendarPicker) {
        val pickerState = rememberDatePickerState(
            initialSelectedDateMillis = LedgerDateTimeHelper.localDateToUtcPickerMillis(uiState.selectedDate),
        )
        DatePickerDialog(
            onDismissRequest = { showCalendarPicker = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        pickerState.selectedDateMillis?.let { utcMillis ->
                            onSelectDate(LedgerDateTimeHelper.utcPickerMillisToLocalDate(utcMillis))
                        }
                        showCalendarPicker = false
                    },
                ) {
                    Text("确定")
                }
            },
            dismissButton = {
                TextButton(onClick = { showCalendarPicker = false }) {
                    Text("取消")
                }
            },
        ) {
            DatePicker(state = pickerState)
        }
    }

    if (showTagDialog) {
        TagPickerDialog(
            allTags = uiState.allTags,
            selectedTagIds = uiState.selectedTagIds,
            onToggleTag = onToggleTag,
            onCreateTag = onCreateTag,
            onDismiss = { showTagDialog = false },
        )
    }

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text("删除该笔流水？") },
            text = { Text("删除后无法撤销，将同步更新本月统计汇总。") },
            confirmButton = {
                Button(
                    onClick = {
                        showDeleteConfirm = false
                        onDelete()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                ) {
                    Text("确认删除")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) {
                    Text("取消")
                }
            },
        )
    }

    uiState.duplicateConfirmDialog?.let { dialog ->
        val tx = dialog.matchedTransaction
        val txTime = Instant.ofEpochMilli(tx.occurredAt)
            .atZone(zoneId)
            .format(QUICK_DUP_TIME_FORMATTER)
        val txAmount = LedgerCurrency.formatCentsGrouped(tx.amountCents)
        val txDesc = tx.note.ifBlank { tx.categoryName }
        AlertDialog(
            onDismissRequest = onDismissDuplicateDialog,
            title = { Text("检测到 3 分钟内同金额记录") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "账本中刚有一笔同金额记录，是否改为补全原记录，或仍作为新的一笔入账？",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Surface(
                        shape = RoundedCornerShape(FinSparkDesign.ControlCorner),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                text = "$txTime · ${tx.sourceLabel} · ${tx.categoryName}",
                                style = MaterialTheme.typography.labelSmall.tabularNums(),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                text = "$txDesc · $txAmount",
                                style = MaterialTheme.typography.titleSmall.tabularNums(),
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(
                        onClick = { onResolveDuplicateAndSave(DraftDuplicateResolution.CREATE_NEW) },
                    ) {
                        Text("仍记新笔")
                    }
                    Button(
                        onClick = { onResolveDuplicateAndSave(DraftDuplicateResolution.UPDATE_EXISTING) },
                    ) {
                        Text("更新原笔")
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = onDismissDuplicateDialog) {
                    Text("取消")
                }
            },
        )
    }
}

private val QUICK_DUP_TIME_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

@Composable
private fun TypeSegmentedToggle(
    selected: TransactionType,
    onSelect: (TransactionType) -> Unit,
) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceVariant,
    ) {
        Row(modifier = Modifier.padding(3.dp)) {
            TypeSegmentPill(
                label = "支出",
                selected = selected == TransactionType.EXPENSE,
                activeColor = MaterialTheme.colorScheme.onSurface,
                onClick = { onSelect(TransactionType.EXPENSE) },
            )
            TypeSegmentPill(
                label = "收入",
                selected = selected == TransactionType.INCOME,
                activeColor = FinSparkDesign.colors.income,
                onClick = { onSelect(TransactionType.INCOME) },
            )
        }
    }
}

@Composable
private fun TypeSegmentPill(
    label: String,
    selected: Boolean,
    activeColor: androidx.compose.ui.graphics.Color,
    onClick: () -> Unit,
) {
    Surface(
        shape = CircleShape,
        color = if (selected) MaterialTheme.colorScheme.surface else androidx.compose.ui.graphics.Color.Transparent,
        modifier = Modifier
            .clip(CircleShape)
            .clickable(onClick = onClick),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = if (selected) activeColor else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 18.dp, vertical = 6.dp),
        )
    }
}

@Composable
private fun AmountDisplayBar(
    uiState: QuickRecordUiState,
    onTapToRestoreKeypad: () -> Unit,
) {
    val isIncome = uiState.type == TransactionType.INCOME
    val previewText = when {
        uiState.hasOperator && uiState.evalResult is AmountEvalResult.Valid ->
            "= ${LedgerCurrency.formatCentsGrouped(uiState.evalResult.amountCents)}"
        uiState.hasOperator && uiState.evalResult == AmountEvalResult.NonPositive ->
            "结果需大于 ¥0.00"
        uiState.evalResult == AmountEvalResult.Overflow ->
            "金额超出上限"
        else ->
            "支持 + / − 算式"
    }

    Surface(
        shape = RoundedCornerShape(FinSparkDesign.ControlCorner),
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(FinSparkDesign.ControlCorner))
            .clickable(onClick = onTapToRestoreKeypad),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = previewText,
                style = MaterialTheme.typography.labelMedium.tabularNums(),
                color = if (uiState.evalResult == AmountEvalResult.Overflow ||
                    (uiState.hasOperator && uiState.evalResult == AmountEvalResult.NonPositive)
                ) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(0.95f),
            )
            Box(
                modifier = Modifier
                    .weight(1.25f)
                    .horizontalScroll(rememberScrollState(), reverseScrolling = true),
                contentAlignment = Alignment.CenterEnd,
            ) {
                Text(
                    text = if (uiState.expression.isEmpty()) "¥0.00" else "¥${uiState.expression.replace('-', '−')}",
                    style = MaterialTheme.typography.headlineSmall.tabularNums(),
                    fontWeight = FontWeight.Bold,
                    color = if (isIncome) FinSparkDesign.colors.income else FinSparkDesign.colors.expense,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun CategorySelectorGrid(
    categories: List<Category>,
    selectedCategoryId: Long?,
    onSelectCategory: (Long) -> Unit,
) {
    if (categories.isEmpty()) {
        Surface(
            shape = RoundedCornerShape(FinSparkDesign.ControlCorner),
            color = MaterialTheme.colorScheme.background,
            border = BorderStroke(FinSparkDesign.BorderWidth, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                text = "当前无可用分类，请前往设置恢复或新建分类",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(14.dp),
            )
        }
        return
    }

    val rows = categories.chunked(5)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 168.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        rows.forEach { rowItems ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                rowItems.forEach { category ->
                    val isSelected = category.id == selectedCategoryId
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(FinSparkDesign.ControlCorner))
                            .clickable { onSelectCategory(category.id) }
                            .padding(vertical = 4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        CategoryIconBadge(
                            iconKey = category.iconKey,
                            type = category.type,
                            contentDescription = category.name,
                            colorArgb = category.colorArgb,
                            categoryName = category.name,
                            size = 38.dp,
                            iconSize = 20.dp,
                            selected = isSelected,
                        )
                        Text(
                            text = if (category.isArchived) "${category.name}(归档)" else category.name,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (isSelected) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                repeat(5 - rowItems.size) {
                    Spacer(modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun CustomCalculatorKeypad(
    isEditMode: Boolean,
    isSaving: Boolean,
    onDigit: (Char) -> Unit,
    onDot: () -> Unit,
    onOperator: (Char) -> Unit,
    onBackspace: () -> Unit,
    onSecondaryAction: () -> Unit,
    onPrimaryAction: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DigitKey("7", Modifier.weight(1f)) { onDigit('7') }
            DigitKey("8", Modifier.weight(1f)) { onDigit('8') }
            DigitKey("9", Modifier.weight(1f)) { onDigit('9') }
            OperatorIconKey(
                icon = Icons.AutoMirrored.Rounded.Backspace,
                contentDescription = "退格",
                modifier = Modifier.weight(1f),
                onClick = onBackspace,
            )
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DigitKey("4", Modifier.weight(1f)) { onDigit('4') }
            DigitKey("5", Modifier.weight(1f)) { onDigit('5') }
            DigitKey("6", Modifier.weight(1f)) { onDigit('6') }
            OperatorTextKey("+", Modifier.weight(1f)) { onOperator('+') }
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DigitKey("1", Modifier.weight(1f)) { onDigit('1') }
            DigitKey("2", Modifier.weight(1f)) { onDigit('2') }
            DigitKey("3", Modifier.weight(1f)) { onDigit('3') }
            OperatorTextKey("−", Modifier.weight(1f)) { onOperator('-') }
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DigitKey(".", Modifier.weight(1f)) { onDot() }
            DigitKey("0", Modifier.weight(1f)) { onDigit('0') }
            Surface(
                shape = RoundedCornerShape(FinSparkDesign.ControlCorner),
                color = if (isEditMode) {
                    MaterialTheme.colorScheme.errorContainer
                } else {
                    MaterialTheme.colorScheme.primaryContainer
                },
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .clip(RoundedCornerShape(FinSparkDesign.ControlCorner))
                    .clickable(enabled = !isSaving, onClick = onSecondaryAction),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(
                        text = if (isEditMode) "删除" else "再记一笔",
                        style = MaterialTheme.typography.labelLarge,
                        color = if (isEditMode) {
                            MaterialTheme.colorScheme.onErrorContainer
                        } else {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        },
                        maxLines = 1,
                    )
                }
            }
            Surface(
                shape = RoundedCornerShape(FinSparkDesign.ControlCorner),
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .clip(RoundedCornerShape(FinSparkDesign.ControlCorner))
                    .clickable(enabled = !isSaving, onClick = onPrimaryAction),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(
                        text = if (isEditMode) "更新" else "保存",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onPrimary,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun DigitKey(
    label: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(FinSparkDesign.ControlCorner),
        color = MaterialTheme.colorScheme.background,
        border = BorderStroke(FinSparkDesign.BorderWidth, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier
            .height(48.dp)
            .clip(RoundedCornerShape(FinSparkDesign.ControlCorner))
            .clickable(onClick = onClick),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = label,
                style = MaterialTheme.typography.titleMedium.tabularNums(),
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

@Composable
private fun OperatorTextKey(
    label: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(FinSparkDesign.ControlCorner),
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = modifier
            .height(48.dp)
            .clip(RoundedCornerShape(FinSparkDesign.ControlCorner))
            .clickable(onClick = onClick),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = label,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

@Composable
private fun OperatorIconKey(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(FinSparkDesign.ControlCorner),
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = modifier
            .height(48.dp)
            .clip(RoundedCornerShape(FinSparkDesign.ControlCorner))
            .clickable(onClick = onClick),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TagPickerDialog(
    allTags: List<Tag>,
    selectedTagIds: Set<Long>,
    onToggleTag: (Long) -> Unit,
    onCreateTag: (String, (String) -> Unit, () -> Unit) -> Unit,
    onDismiss: () -> Unit,
) {
    var newTagName by remember { mutableStateOf("") }
    var inlineError by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("选择或新建标签") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = newTagName,
                        onValueChange = {
                            newTagName = it.take(24)
                            inlineError = null
                        },
                        singleLine = true,
                        placeholder = { Text("输入新标签名") },
                        modifier = Modifier.weight(1f),
                    )
                    Button(
                        onClick = {
                            onCreateTag(
                                newTagName,
                                { err -> inlineError = err },
                                {
                                    newTagName = ""
                                    inlineError = null
                                },
                            )
                        },
                    ) {
                        Text("添加")
                    }
                }
                if (inlineError != null) {
                    Text(
                        text = inlineError!!,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                if (allTags.isEmpty()) {
                    Text(
                        text = "暂无已有标签，可直接在上方新建并自动选中。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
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
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("完成")
            }
        },
    )
}

private fun formatDateChipLabel(selectedDate: LocalDate, today: LocalDate): String =
    when (selectedDate) {
        today -> "今天"
        today.minusDays(1) -> "昨天"
        else -> "${selectedDate.monthValue}月${selectedDate.dayOfMonth}日"
    }

private fun previewQuickRecordState(): QuickRecordUiState = QuickRecordUiState(
    type = TransactionType.EXPENSE,
    expression = "18.5+6",
    evalResult = AmountEvalResult.Valid(2450L),
    hasOperator = true,
    categories = listOf(
        Category(1L, "餐饮", TransactionType.EXPENSE, "food", 0xFF0F766E, 1, false),
        Category(2L, "交通", TransactionType.EXPENSE, "transport", 0xFF0D9488, 2, false),
        Category(3L, "购物", TransactionType.EXPENSE, "shopping", 0xFF0284C7, 3, false),
        Category(4L, "日用", TransactionType.EXPENSE, "daily", 0xFF14B8A6, 4, false),
        Category(5L, "娱乐", TransactionType.EXPENSE, "entertainment", 0xFF6366F1, 5, false),
        Category(6L, "居住", TransactionType.EXPENSE, "housing", 0xFF475569, 6, false),
        Category(7L, "医疗", TransactionType.EXPENSE, "medical", 0xFFE11D48, 7, false),
        Category(8L, "社交", TransactionType.EXPENSE, "social", 0xFFD97706, 8, false),
        Category(9L, "其他", TransactionType.EXPENSE, "other_expense", 0xFF64748B, 9, false),
    ),
    selectedCategoryId = 1L,
    selectedDate = LocalDate.of(2026, 12, 22),
    today = LocalDate.of(2026, 12, 22),
    note = "午饭+咖啡",
)

@Preview(name = "Quick Record Light", showBackground = true, widthDp = 360)
@Composable
private fun QuickRecordPreviewLight() {
    FinSparkTheme(darkTheme = false) {
        Surface(color = MaterialTheme.colorScheme.surface) {
            QuickRecordSheetContent(
                uiState = previewQuickRecordState(),
                onSelectType = {},
                onSelectCategory = {},
                onDigit = {},
                onDot = {},
                onOperator = {},
                onBackspace = {},
                onSelectDate = {},
                onUpdateNote = {},
                onToggleTag = {},
                onCreateTag = { _, _, _ -> },
                onSave = {},
                onDelete = {},
            )
        }
    }
}

@Preview(
    name = "Quick Record Dark",
    showBackground = true,
    widthDp = 360,
    uiMode = Configuration.UI_MODE_NIGHT_YES,
)
@Composable
private fun QuickRecordPreviewDark() {
    FinSparkTheme(darkTheme = true) {
        Surface(color = MaterialTheme.colorScheme.surface) {
            QuickRecordSheetContent(
                uiState = previewQuickRecordState(),
                onSelectType = {},
                onSelectCategory = {},
                onDigit = {},
                onDot = {},
                onOperator = {},
                onBackspace = {},
                onSelectDate = {},
                onUpdateNote = {},
                onToggleTag = {},
                onCreateTag = { _, _, _ -> },
                onSave = {},
                onDelete = {},
            )
        }
    }
}
