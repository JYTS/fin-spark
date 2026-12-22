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
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.finspark.app.R
import com.finspark.app.domain.model.TransactionType
import com.finspark.app.ui.theme.FinSparkDesign
import com.finspark.app.ui.theme.finSparkTopBarPadding
import java.time.LocalDate

/**
 * Bottom AI Tab hub (M3):
 * - Focused on AI Text & Screenshot quick bookkeeping with editable confirmation cards.
 * - Intentionally omits model-switching controls (all AI model management lives in Settings -> AI模型配置).
 * - Includes an M4 teaser card for AI Chat, User-Approved Batch Mutations, and Period Insights.
 */
@Composable
fun AiHubScreen(
    uiState: AiRecordUiState,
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
    onOpenAiModelSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .finSparkTopBarPadding()
            .imePadding(),
    ) {
        // Top Header + Text / Screenshot Mode Switcher (no model switcher here)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = stringResource(R.string.ai_hub_title),
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceVariant,
            ) {
                Row(modifier = Modifier.padding(3.dp)) {
                    listOf(
                        AiRecordInputMode.TEXT to "文字记账",
                        AiRecordInputMode.IMAGE to "截图记账",
                    ).forEach { (mode, label) ->
                        val selected = uiState.inputMode == mode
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
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            )
                        }
                    }
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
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
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primaryContainer),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.AutoAwesome,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                        Column {
                            Text(
                                text = if (uiState.inputMode == AiRecordInputMode.TEXT) {
                                    "AI 文字极速记账"
                                } else {
                                    "AI 账单截图记账"
                                },
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = "支持单笔与多笔解析，所有条目均经你核对确认后才入账",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                    AiRecordWorkspaceContent(
                        uiState = uiState,
                        inBottomSheet = false,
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
                        onCommitDrafts = onCommitDrafts,
                        onOpenAiModelSettings = onOpenAiModelSettings,
                    )
                }
            }

            // Upcoming M4 teaser card (swapped ahead of M5 auto-bookkeeping)
            Surface(
                shape = RoundedCornerShape(FinSparkDesign.CardCorner),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(FinSparkDesign.BorderWidth, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 16.dp),
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.surfaceVariant),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Forum,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = "AI 对话查账与批量整理",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.surfaceVariant,
                            ) {
                                Text(
                                    text = "M4",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                )
                            }
                        }
                        Text(
                            text = "下一阶段将开放对话查账、经你批准（Approve）后执行的批量修改/标签整理，以及周报/月报消费洞察。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}
