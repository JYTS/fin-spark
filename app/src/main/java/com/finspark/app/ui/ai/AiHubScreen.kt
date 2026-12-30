package com.finspark.app.ui.ai

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddComment
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BookmarkAdded
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.finspark.app.R
import com.finspark.app.ai.report.AiInsightsPeriod
import com.finspark.app.domain.dedup.DraftDuplicateResolution
import com.finspark.app.domain.model.TransactionType
import com.finspark.app.ui.theme.FinSparkDesign
import com.finspark.app.ui.theme.finSparkTopBarPadding
import java.time.LocalDate
import java.time.ZoneId

enum class AiHubSection(val label: String) {
    CHAT("对话"),
    RECORD("记账"),
    INSIGHTS("洞察"),
}

/**
 * Spark AI Tab hub (M4):
 * - Top 3-segment switcher: 对话 | 记账 | 洞察 (defaults to 对话).
 * - Intentionally omits model-switching controls (all AI model management lives in Settings -> AI模型配置).
 * - Outer container does NOT apply verticalScroll so AiChatContent's LazyColumn receives bounded height.
 */
@Composable
fun AiHubScreen(
    chatUiState: AiChatUiState,
    recordUiState: AiRecordUiState,
    insightsUiState: AiInsightsUiState,
    zoneId: ZoneId,
    // Chat callbacks
    onChatUpdateDraft: (String) -> Unit,
    onChatSendMessage: () -> Unit,
    onChatSendQuickPrompt: (String) -> Unit,
    onChatCancelSending: () -> Unit,
    onChatStartNew: () -> Unit,
    onChatUpdateMemoryConfig: (Int, Int) -> Unit,
    onChatToggleProposalItem: (String, String) -> Unit,
    onChatRequestApprove: (String) -> Unit,
    onChatConfirmHighRiskApprove: () -> Unit,
    onChatDismissHighRiskConfirm: () -> Unit,
    onChatRejectProposal: (String) -> Unit,
    onChatUndoLatest: (String) -> Unit,
    onChatClearFeedback: () -> Unit,
    // Record callbacks (M3 preserved)
    onSelectInputMode: (AiRecordInputMode) -> Unit,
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
    // Insights callbacks
    onSelectInsightsPeriod: (AiInsightsPeriod) -> Unit,
    onUpdateInsightsFocus: (String) -> Unit,
    onGenerateInsightsReport: () -> Unit,
    onCancelInsightsReport: () -> Unit,
    // Shared settings nav
    onOpenAiModelSettings: () -> Unit,
    modifier: Modifier = Modifier,
    onUpdateDraftResolution: (String, DraftDuplicateResolution) -> Unit = { _, _ -> },
    onAddCustomRule: (String, (String?) -> Unit) -> Unit = { _, _ -> },
    onUpdateCustomRule: (String, String, (String?) -> Unit) -> Unit = { _, _, _ -> },
    onToggleCustomRule: (String, Boolean) -> Unit = { _, _ -> },
    onDeleteCustomRule: (String) -> Unit = {},
    chatDraftInput: String = chatUiState.draftInput,
    recordTextInput: String = recordUiState.textInput,
    recordImageHintInput: String = recordUiState.imageHintInput,
    recordDraftAmounts: Map<String, String> = emptyMap(),
    recordDraftNotes: Map<String, String> = emptyMap(),
    insightsCustomFocusInput: String = insightsUiState.customFocusInput,
) {
    var activeSection by rememberSaveable { mutableStateOf(AiHubSection.CHAT) }
    var showMemoryDialog by remember { mutableStateOf(false) }
    var showRulesDialog by remember { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .finSparkTopBarPadding(),
    ) {
        // Top Header + compact Chat actions (no model switcher here)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = stringResource(R.string.ai_hub_title),
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Surface(
                    shape = CircleShape,
                    color = if (chatUiState.enabledCustomRuleCount > 0) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant
                    },
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable { showRulesDialog = true },
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.BookmarkAdded,
                            contentDescription = "AI 持久化规则",
                            tint = if (chatUiState.enabledCustomRuleCount > 0) {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.size(15.dp),
                        )
                        Text(
                            text = if (chatUiState.enabledCustomRuleCount > 0) {
                                "规则 ${chatUiState.enabledCustomRuleCount}"
                            } else {
                                "规则"
                            },
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Medium,
                            color = if (chatUiState.enabledCustomRuleCount > 0) {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    }
                }
                if (activeSection == AiHubSection.CHAT) {
                    IconButton(
                        onClick = { showMemoryDialog = true },
                        modifier = Modifier.size(36.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Tune,
                            contentDescription = "对话记忆设置",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    IconButton(
                        onClick = onChatStartNew,
                        enabled = !chatUiState.isMutating,
                        modifier = Modifier.size(36.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.AddComment,
                            contentDescription = "新对话",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
        }

        // Top 3-segment switcher: 对话 | 记账 | 洞察
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceVariant,
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(3.dp),
            ) {
                AiHubSection.entries.forEach { section ->
                    val selected = activeSection == section
                    Surface(
                        shape = CircleShape,
                        color = if (selected) MaterialTheme.colorScheme.surface else Color.Transparent,
                        modifier = Modifier
                            .weight(1f)
                            .clip(CircleShape)
                            .clickable { activeSection = section },
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.padding(vertical = 7.dp),
                        ) {
                            Text(
                                text = section.label,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (selected) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                            )
                        }
                    }
                }
            }
        }

        when (activeSection) {
            AiHubSection.CHAT -> {
                AiChatContent(
                    uiState = chatUiState,
                    onUpdateDraftInput = onChatUpdateDraft,
                    onSendMessage = onChatSendMessage,
                    onSendQuickPrompt = onChatSendQuickPrompt,
                    onCancelSending = onChatCancelSending,
                    onToggleProposalItem = onChatToggleProposalItem,
                    onRequestApproveProposal = onChatRequestApprove,
                    onConfirmHighRiskApprove = onChatConfirmHighRiskApprove,
                    onDismissHighRiskConfirm = onChatDismissHighRiskConfirm,
                    onRejectProposal = onChatRejectProposal,
                    onUndoLatestExecution = onChatUndoLatest,
                    onClearFeedback = onChatClearFeedback,
                    onOpenAiModelSettings = onOpenAiModelSettings,
                    draftInput = chatDraftInput,
                    modifier = Modifier.weight(1f),
                )
            }

            AiHubSection.RECORD -> {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .imePadding()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    // Text / Screenshot sub-switcher
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(32.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.secondaryContainer),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.AutoAwesome,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.secondary,
                                    modifier = Modifier.size(17.dp),
                                )
                            }
                            Text(
                                text = if (recordUiState.inputMode == AiRecordInputMode.TEXT) {
                                    "AI 文字极速记账"
                                } else {
                                    "AI 账单截图记账"
                                },
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }

                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surfaceVariant,
                        ) {
                            Row(modifier = Modifier.padding(3.dp)) {
                                listOf(
                                    AiRecordInputMode.TEXT to "文字",
                                    AiRecordInputMode.IMAGE to "截图",
                                ).forEach { (mode, label) ->
                                    val selected = recordUiState.inputMode == mode
                                    Surface(
                                        shape = CircleShape,
                                        color = if (selected) MaterialTheme.colorScheme.surface else Color.Transparent,
                                        modifier = Modifier
                                            .clip(CircleShape)
                                            .clickable { onSelectInputMode(mode) },
                                    ) {
                                        Text(
                                            text = label,
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                            color = if (selected) {
                                                MaterialTheme.colorScheme.onSurface
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            },
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }

                    Surface(
                        shape = RoundedCornerShape(FinSparkDesign.CardCorner),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(FinSparkDesign.BorderWidth, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 16.dp),
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            AiRecordWorkspaceContent(
                                uiState = recordUiState,
                                inBottomSheet = false,
                                textInputOverride = recordTextInput,
                                imageHintOverride = recordImageHintInput,
                                draftAmountOverrides = recordDraftAmounts,
                                draftNoteOverrides = recordDraftNotes,
                                onUpdateTextInput = onUpdateTextInput,
                                onUpdateImageHint = onUpdateImageHint,
                                onSelectScreenshotUri = onSelectScreenshotUri,
                                onParseText = onParseText,
                                onParseScreenshot = onParseScreenshot,
                                onCancelParsing = onCancelParsing,
                                onClearDrafts = onClearDrafts,
                                onUpdateDraftType = onUpdateDraftType,
                                onUpdateDraftAmount = onUpdateDraftAmount,
                                onUpdateDraftCategory = onUpdateDraftCategory,
                                onUpdateDraftDate = onUpdateDraftDate,
                                onUpdateDraftNote = onUpdateDraftNote,
                                onToggleDraftTag = onToggleDraftTag,
                                onRemoveSuggestedTag = onRemoveSuggestedTag,
                                onCreateTagForDraft = onCreateTagForDraft,
                                onRemoveDraft = onRemoveDraft,
                                onAdoptCategorySuggestion = onAdoptCategorySuggestion,
                                onUpdateDraftResolution = onUpdateDraftResolution,
                                zoneId = zoneId,
                                onCommitDrafts = onCommitDrafts,
                                onOpenAiModelSettings = onOpenAiModelSettings,
                                enabledCustomRuleCount = recordUiState.enabledCustomRuleCount,
                                onOpenCustomRules = { showRulesDialog = true },
                            )
                        }
                    }
                }
            }

            AiHubSection.INSIGHTS -> {
                AiInsightsContent(
                    uiState = insightsUiState,
                    zoneId = zoneId,
                    onSelectPeriod = onSelectInsightsPeriod,
                    onUpdateCustomFocus = onUpdateInsightsFocus,
                    onGenerateReport = onGenerateInsightsReport,
                    onCancelGeneration = onCancelInsightsReport,
                    onOpenAiModelSettings = onOpenAiModelSettings,
                    customFocusInput = insightsCustomFocusInput,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }

    if (showMemoryDialog) {
        AiChatMemoryConfigDialog(
            currentConfig = chatUiState.memoryConfig,
            onSave = onChatUpdateMemoryConfig,
            onDismiss = { showMemoryDialog = false },
        )
    }

    if (showRulesDialog) {
        AiCustomRulesDialog(
            rules = chatUiState.customRules,
            onAddRule = onAddCustomRule,
            onUpdateRule = onUpdateCustomRule,
            onToggleRule = onToggleCustomRule,
            onDeleteRule = onDeleteCustomRule,
            onDismiss = { showRulesDialog = false },
        )
    }
}
