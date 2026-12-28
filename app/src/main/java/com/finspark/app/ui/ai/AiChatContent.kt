package com.finspark.app.ui.ai

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.finspark.app.data.local.prefs.AiChatMemoryConfig
import com.finspark.app.data.repository.AiRepository
import com.finspark.app.ui.components.FinSparkMarkdownText
import com.finspark.app.ui.theme.FinSparkDesign
import com.finspark.app.ui.theme.tabularNums

@Composable
fun AiChatContent(
    uiState: AiChatUiState,
    onUpdateDraftInput: (String) -> Unit,
    onSendMessage: () -> Unit,
    onSendQuickPrompt: (String) -> Unit,
    onCancelSending: () -> Unit,
    onToggleProposalItem: (String, String) -> Unit,
    onRequestApproveProposal: (String) -> Unit,
    onConfirmHighRiskApprove: () -> Unit,
    onDismissHighRiskConfirm: () -> Unit,
    onRejectProposal: (String) -> Unit,
    onUndoLatestExecution: (String) -> Unit,
    onClearFeedback: () -> Unit,
    onOpenAiModelSettings: () -> Unit,
    modifier: Modifier = Modifier,
    draftInput: String = uiState.draftInput,
) {
    val listState = rememberLazyListState()

    LaunchedEffect(
        uiState.messages.size,
        uiState.messages.lastOrNull()?.id,
        uiState.messages.lastOrNull()?.proposalCard?.proposal?.proposalId,
        uiState.isSending,
    ) {
        val totalItems = when {
            uiState.messages.isEmpty() -> 1 + if (uiState.isSending) 1 else 0
            else -> uiState.messages.size +
                uiState.messages.count { it.proposalCard != null } +
                if (uiState.isSending) 1 else 0
        }
        val lastIndex = totalItems - 1
        if (lastIndex >= 0) {
            listState.animateScrollToItem(lastIndex)
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .imePadding(),
    ) {
        // Missing model banner (no model switcher inside AI tab; guides to Settings)
        if (!uiState.hasTextProfile) {
            Surface(
                shape = RoundedCornerShape(FinSparkDesign.CardCorner),
                color = MaterialTheme.colorScheme.surfaceVariant,
                border = BorderStroke(FinSparkDesign.BorderWidth, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Text(
                            text = "尚未配置 AI 模型",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = "请前往「设置 → AI 模型配置」添加模型后使用对话查账与批量整理。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    OutlinedButton(
                        onClick = onOpenAiModelSettings,
                        shape = RoundedCornerShape(FinSparkDesign.ControlCorner),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Settings,
                            contentDescription = null,
                            modifier = Modifier.size(15.dp),
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("去配置", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }

        // Error / Notice banners
        uiState.errorMessage?.let { err ->
            ChatFeedbackBanner(
                text = err,
                isError = true,
                onDismiss = onClearFeedback,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
        }
        uiState.inlineNotice?.let { notice ->
            ChatFeedbackBanner(
                text = notice,
                isError = false,
                onDismiss = onClearFeedback,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
        }

        val hasVisibleUndoCard = uiState.undoableProposalId != null &&
            uiState.messages.any { it.proposalCard?.proposal?.proposalId == uiState.undoableProposalId }
        if (uiState.undoableProposalId != null && !hasVisibleUndoCard) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                shape = RoundedCornerShape(FinSparkDesign.ControlCorner),
                color = MaterialTheme.colorScheme.secondaryContainer,
                border = BorderStroke(FinSparkDesign.BorderWidth, MaterialTheme.colorScheme.outlineVariant),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "最近一次批量变更可撤销",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .padding(end = 8.dp),
                    )
                    TextButton(
                        enabled = !uiState.isSending && !uiState.isMutating,
                        onClick = { onUndoLatestExecution(uiState.undoableProposalId) },
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.Undo,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("撤销最近变更", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }

        // Bounded LazyColumn (NEVER wrapped in verticalScroll!)
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (uiState.messages.isEmpty()) {
                item(key = "chat_empty_guide") {
                    AiChatEmptyGuideCard(
                        hasModel = uiState.hasTextProfile,
                        memoryConfig = uiState.memoryConfig,
                        onPickQuickPrompt = onSendQuickPrompt,
                    )
                }
            } else {
                uiState.messages.forEach { msg ->
                    item(key = msg.id) {
                        AiChatMessageItem(message = msg)
                    }
                    msg.proposalCard?.let { card ->
                        item(key = "proposal_${msg.id}") {
                            AiMutationProposalCard(
                                card = card,
                                isUndoable = card.proposal.proposalId == uiState.undoableProposalId,
                                isBusy = uiState.isSending || uiState.isMutating,
                                onToggleItem = { itemId -> onToggleProposalItem(card.proposal.proposalId, itemId) },
                                onApprove = { onRequestApproveProposal(card.proposal.proposalId) },
                                onReject = { onRejectProposal(card.proposal.proposalId) },
                                onUndo = { onUndoLatestExecution(card.proposal.proposalId) },
                            )
                        }
                    }
                }
            }

            if (uiState.isSending) {
                item(key = "chat_sending_indicator") {
                    Surface(
                        shape = RoundedCornerShape(FinSparkDesign.ControlCorner),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(FinSparkDesign.BorderWidth, MaterialTheme.colorScheme.outlineVariant),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(14.dp),
                                strokeWidth = 2.dp,
                            )
                            Text(
                                text = uiState.activeStatusText ?: "正在思考…",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }

        // Bottom Composer Bar
        HorizontalDivider(
            thickness = FinSparkDesign.BorderWidth,
            color = MaterialTheme.colorScheme.outlineVariant,
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surface)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = draftInput,
                onValueChange = onUpdateDraftInput,
                placeholder = { Text("查账、问趋势，或让 AI 批量改分类/打标签…") },
                enabled = !uiState.isSending && !uiState.isMutating,
                maxLines = 4,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(
                    onSend = {
                        if (uiState.hasTextProfile && draftInput.isNotBlank()) {
                            onSendMessage()
                        }
                    },
                ),
                shape = RoundedCornerShape(FinSparkDesign.ControlCorner),
                modifier = Modifier.weight(1f),
            )
            if (uiState.isSending) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.errorContainer,
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onCancelSending),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.Stop,
                            contentDescription = "取消回复",
                            tint = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            } else {
                val canSend = uiState.hasTextProfile && !uiState.isMutating && draftInput.isNotBlank()
                Surface(
                    shape = CircleShape,
                    color = if (canSend) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .clickable(enabled = canSend, onClick = onSendMessage),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.Send,
                            contentDescription = "发送",
                            tint = if (canSend) {
                                MaterialTheme.colorScheme.onPrimary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.size(19.dp),
                        )
                    }
                }
            }
        }
    }

    // High-risk secondary confirmation dialog (delete ops or >= 10 selected items)
    uiState.pendingHighRiskProposalId?.let { targetProposalId ->
        val card = uiState.messages.firstOrNull {
            it.proposalCard?.proposal?.proposalId == targetProposalId
        }?.proposalCard
        if (card != null) {
            val selectedItems = card.proposal.items.filter { it.itemId in card.selectedItemIds }
            val highRiskCount = selectedItems.count { it.isHighRisk }
            AlertDialog(
                onDismissRequest = onDismissHighRiskConfirm,
                icon = {
                    Icon(
                        imageVector = Icons.Rounded.WarningAmber,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                    )
                },
                title = { Text("确认执行高危/批量变更") },
                text = {
                    val detail = buildString {
                        append("即将一次性原子执行 ${selectedItems.size} 项账本变更")
                        if (highRiskCount > 0) {
                            append("，其中包含 $highRiskCount 项删除操作")
                        }
                        append("。\n\n执行完成后仍可在本次对话内点击「撤销本次变更」恢复，确认继续吗？")
                    }
                    Text(detail)
                },
                confirmButton = {
                    Button(
                        onClick = onConfirmHighRiskApprove,
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    ) {
                        Text("确认批准执行")
                    }
                },
                dismissButton = {
                    TextButton(onClick = onDismissHighRiskConfirm) {
                        Text("取消")
                    }
                },
            )
        } else {
            LaunchedEffect(targetProposalId) {
                onDismissHighRiskConfirm()
            }
        }
    }
}

@Composable
private fun AiChatEmptyGuideCard(
    hasModel: Boolean,
    memoryConfig: AiChatMemoryConfig,
    onPickQuickPrompt: (String) -> Unit,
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
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.secondaryContainer),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AutoAwesome,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.size(20.dp),
                    )
                }
                Column {
                    Text(
                        text = "对话查账与受控批量整理",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = "只读工具查真数，任何增删改均需你逐项勾选批准，且支持会话内一键撤销",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "试试这样问：",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                AiChatViewModel.QUICK_PROMPTS.forEach { sample ->
                    Surface(
                        shape = RoundedCornerShape(FinSparkDesign.ControlCorner),
                        color = MaterialTheme.colorScheme.background,
                        border = BorderStroke(FinSparkDesign.BorderWidth, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(FinSparkDesign.ControlCorner))
                            .clickable(enabled = hasModel) { onPickQuickPrompt(sample) },
                    ) {
                        Text(
                            text = sample,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (hasModel) {
                                MaterialTheme.colorScheme.onSurface
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                        )
                    }
                }
            }

            Text(
                text = "轻量滚动记忆：本地保留最近 ${memoryConfig.maxSavedMessages} 条，每次携带最近 ${memoryConfig.contextWindowMessages} 条上下文（可在顶栏调整）",
                style = MaterialTheme.typography.labelSmall.tabularNums(),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun AiChatMessageItem(
    message: AiChatDisplayMessage,
) {
    val isUser = message.role == AiRepository.ROLE_USER
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = if (isUser) Alignment.End else Alignment.Start,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Surface(
            shape = RoundedCornerShape(FinSparkDesign.CardCorner),
            color = if (isUser) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.surface
            },
            border = if (isUser) {
                null
            } else {
                BorderStroke(FinSparkDesign.BorderWidth, MaterialTheme.colorScheme.outlineVariant)
            },
            modifier = if (isUser) {
                Modifier.widthIn(max = 310.dp)
            } else {
                Modifier.fillMaxWidth(0.96f)
            },
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                // Collapsible reasoning_content (in-memory only, never persisted)
                if (!isUser && !message.reasoningContent.isNullOrBlank()) {
                    var expanded by remember(message.id) { mutableStateOf(false) }
                    Surface(
                        shape = RoundedCornerShape(FinSparkDesign.ControlCorner),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(FinSparkDesign.ControlCorner))
                            .clickable { expanded = !expanded },
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    text = if (expanded) "收起思考过程" else "查看思考过程",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Icon(
                                    imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                            if (expanded) {
                                Text(
                                    text = message.reasoningContent,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }

                // Tool trace summary badge
                if (!isUser && !message.toolSummary.isNullOrBlank()) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f),
                    ) {
                        Text(
                            text = message.toolSummary,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
                        )
                    }
                }

                if (isUser) {
                    Text(
                        text = message.content,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onPrimary,
                    )
                } else {
                    FinSparkMarkdownText(
                        markdown = message.content,
                        textColor = MaterialTheme.colorScheme.onSurface,
                        baseTextStyle = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        }
    }
}

@Composable
private fun AiMutationProposalCard(
    card: ChatProposalCardState,
    isUndoable: Boolean,
    isBusy: Boolean,
    onToggleItem: (String) -> Unit,
    onApprove: () -> Unit,
    onReject: () -> Unit,
    onUndo: () -> Unit,
) {
    val isPending = card.status == ProposalCardStatus.PENDING
    val hasHighRiskSelected = card.proposal.items.any { it.itemId in card.selectedItemIds && it.isHighRisk }
    val borderColor = when {
        isPending && hasHighRiskSelected -> MaterialTheme.colorScheme.error
        isPending -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.outlineVariant
    }

    Surface(
        shape = RoundedCornerShape(FinSparkDesign.CardCorner),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(if (isPending) 1.25.dp else FinSparkDesign.BorderWidth, borderColor),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = card.proposal.summary,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = "共 ${card.proposal.items.size} 项提案 · 已选 ${card.selectedItemIds.size} 项",
                        style = MaterialTheme.typography.labelSmall.tabularNums(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                val (badgeLabel, badgeBg, badgeFg) = when (card.status) {
                    ProposalCardStatus.PENDING -> Triple(
                        "待审批",
                        MaterialTheme.colorScheme.secondaryContainer,
                        MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                    ProposalCardStatus.EXECUTED -> Triple(
                        "已执行",
                        MaterialTheme.colorScheme.primary,
                        MaterialTheme.colorScheme.onPrimary,
                    )
                    ProposalCardStatus.REJECTED -> Triple(
                        "已拒绝",
                        MaterialTheme.colorScheme.surfaceVariant,
                        MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    ProposalCardStatus.UNDONE -> Triple(
                        "已撤销",
                        MaterialTheme.colorScheme.surfaceVariant,
                        MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Surface(shape = CircleShape, color = badgeBg) {
                    Text(
                        text = badgeLabel,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = badgeFg,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
                    )
                }
            }

            HorizontalDivider(
                thickness = FinSparkDesign.BorderWidth,
                color = MaterialTheme.colorScheme.outlineVariant,
            )

            // Per-item checkable Diff rows
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                card.proposal.items.forEach { item ->
                    val checked = item.itemId in card.selectedItemIds
                    Surface(
                        shape = RoundedCornerShape(FinSparkDesign.ControlCorner),
                        color = if (item.isHighRisk && checked) {
                            MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.35f)
                        } else {
                            MaterialTheme.colorScheme.background
                        },
                        border = BorderStroke(
                            FinSparkDesign.BorderWidth,
                            if (item.isHighRisk && checked) {
                                MaterialTheme.colorScheme.error.copy(alpha = 0.45f)
                            } else {
                                MaterialTheme.colorScheme.outlineVariant
                            },
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(FinSparkDesign.ControlCorner))
                            .clickable(enabled = isPending && !isBusy) { onToggleItem(item.itemId) },
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 8.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.Top,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Checkbox(
                                checked = checked,
                                onCheckedChange = if (isPending && !isBusy) {
                                    { onToggleItem(item.itemId) }
                                } else {
                                    null
                                },
                                enabled = isPending && !isBusy,
                                modifier = Modifier.size(24.dp),
                            )
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(3.dp),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Surface(
                                        shape = CircleShape,
                                        color = if (item.isHighRisk) {
                                            MaterialTheme.colorScheme.errorContainer
                                        } else {
                                            MaterialTheme.colorScheme.primaryContainer
                                        },
                                    ) {
                                        Text(
                                            text = item.kind.displayLabel,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (item.isHighRisk) {
                                                MaterialTheme.colorScheme.onErrorContainer
                                            } else {
                                                MaterialTheme.colorScheme.onPrimaryContainer
                                            },
                                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                        )
                                    }
                                    Text(
                                        text = item.title,
                                        style = MaterialTheme.typography.labelMedium.tabularNums(),
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Text(
                                    text = "改前：${item.beforeSummary}",
                                    style = MaterialTheme.typography.bodySmall.tabularNums(),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Text(
                                    text = "改后：${item.afterSummary}",
                                    style = MaterialTheme.typography.bodySmall.tabularNums(),
                                    fontWeight = FontWeight.Medium,
                                    color = if (item.isHighRisk) {
                                        MaterialTheme.colorScheme.error
                                    } else {
                                        MaterialTheme.colorScheme.primary
                                    },
                                )
                            }
                        }
                    }
                }
            }

            // Footer action buttons
            when (card.status) {
                ProposalCardStatus.PENDING -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedButton(
                            onClick = onReject,
                            enabled = !isBusy,
                            shape = RoundedCornerShape(FinSparkDesign.ControlCorner),
                        ) {
                            Text("拒绝")
                        }
                        Button(
                            onClick = onApprove,
                            enabled = !isBusy && card.selectedItemIds.isNotEmpty(),
                            shape = RoundedCornerShape(FinSparkDesign.ControlCorner),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (hasHighRiskSelected) {
                                    MaterialTheme.colorScheme.error
                                } else {
                                    MaterialTheme.colorScheme.primary
                                },
                            ),
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(
                                text = "批准执行（${card.selectedItemIds.size} 项）",
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
                ProposalCardStatus.EXECUTED -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.CheckCircle,
                                contentDescription = null,
                                tint = FinSparkDesign.colors.income,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                text = card.statusDetail ?: "已批准执行",
                                style = MaterialTheme.typography.labelSmall,
                                color = FinSparkDesign.colors.income,
                            )
                        }
                        if (isUndoable) {
                            OutlinedButton(
                                onClick = onUndo,
                                enabled = !isBusy,
                                shape = RoundedCornerShape(FinSparkDesign.ControlCorner),
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.Undo,
                                    contentDescription = null,
                                    modifier = Modifier.size(15.dp),
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("撤销本次变更", style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                }
                ProposalCardStatus.REJECTED, ProposalCardStatus.UNDONE -> {
                    card.statusDetail?.let { detail ->
                        Text(
                            text = detail,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ChatFeedbackBanner(
    text: String,
    isError: Boolean,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(FinSparkDesign.ControlCorner),
        color = if (isError) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.primaryContainer,
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall,
                color = if (isError) {
                    MaterialTheme.colorScheme.onErrorContainer
                } else {
                    MaterialTheme.colorScheme.onPrimaryContainer
                },
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = "关闭提示",
                    tint = if (isError) {
                        MaterialTheme.colorScheme.onErrorContainer
                    } else {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    },
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

/**
 * Reusable lightweight dialog for configuring rolling chat memory bounds.
 * Shared between Spark AI Chat top bar and Settings -> AI 模型配置.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AiChatMemoryConfigDialog(
    currentConfig: AiChatMemoryConfig,
    onSave: (maxSavedMessages: Int, contextWindowMessages: Int) -> Unit,
    onDismiss: () -> Unit,
) {
    var savedInput by remember(currentConfig) { mutableStateOf(currentConfig.maxSavedMessages.toString()) }
    var contextInput by remember(currentConfig) { mutableStateOf(currentConfig.contextWindowMessages.toString()) }
    var errorText by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("对话记忆设置") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = "采用轻量滚动单会话：自动修剪超限旧记录；发给模型仅带最近上下文以兼顾记忆与速度。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                // Max saved messages
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(
                        value = savedInput,
                        onValueChange = { raw ->
                            savedInput = raw.filter { it.isDigit() }.take(3)
                            errorText = null
                        },
                        label = { Text("本地保留消息条数（4–100，默认 20）") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        listOf(10, 20, 40, 60).forEach { preset ->
                            val selected = savedInput == preset.toString()
                            Surface(
                                shape = CircleShape,
                                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .clickable {
                                        savedInput = preset.toString()
                                        val curCtx = contextInput.toIntOrNull() ?: 10
                                        if (curCtx > preset) contextInput = preset.toString()
                                        errorText = null
                                    },
                            ) {
                                Text(
                                    text = "${preset}条",
                                    style = MaterialTheme.typography.labelSmall.tabularNums(),
                                    color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                )
                            }
                        }
                    }
                }

                // Context window sent to model
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(
                        value = contextInput,
                        onValueChange = { raw ->
                            contextInput = raw.filter { it.isDigit() }.take(2)
                            errorText = null
                        },
                        label = { Text("发模型携带上下文条数（0–50，默认 10）") },
                        supportingText = { Text("填 0 表示纯单轮无记忆；自动 ≤ 保留条数") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        listOf(0, 6, 10, 20).forEach { preset ->
                            val selected = contextInput == preset.toString()
                            Surface(
                                shape = CircleShape,
                                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .clickable {
                                        contextInput = preset.toString()
                                        errorText = null
                                    },
                            ) {
                                Text(
                                    text = if (preset == 0) "0(无记忆)" else "${preset}条",
                                    style = MaterialTheme.typography.labelSmall.tabularNums(),
                                    color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                )
                            }
                        }
                    }
                }

                errorText?.let { err ->
                    Text(
                        text = err,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val savedVal = savedInput.toIntOrNull()
                    val ctxVal = contextInput.toIntOrNull()
                    when {
                        savedVal == null || savedVal !in AiChatMemoryConfig.MIN_SAVED_MESSAGES..AiChatMemoryConfig.MAX_SAVED_MESSAGES ->
                            errorText = "本地保留条数需在 4 到 100 之间"
                        ctxVal == null || ctxVal !in AiChatMemoryConfig.MIN_CONTEXT_WINDOW_MESSAGES..AiChatMemoryConfig.MAX_CONTEXT_WINDOW_MESSAGES ->
                            errorText = "携带上下文条数需在 0 到 50 之间"
                        else -> {
                            onSave(savedVal, minOf(ctxVal, savedVal))
                            onDismiss()
                        }
                    }
                },
            ) {
                Text("保存")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
    )
}
