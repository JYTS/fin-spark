package com.finspark.app.ui.capture

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CheckCircleOutline
import androidx.compose.material.icons.rounded.DoneAll
import androidx.compose.material.icons.rounded.Inbox
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.finspark.app.ai.parser.AiRecordParser
import com.finspark.app.data.local.db.PendingCaptureEntity
import com.finspark.app.data.repository.BatchConfirmResult
import com.finspark.app.data.repository.PendingConflictInfo
import com.finspark.app.domain.model.Category
import com.finspark.app.domain.model.LedgerCurrency
import com.finspark.app.domain.model.TransactionType
import com.finspark.app.ui.theme.FinSparkDesign
import com.finspark.app.ui.theme.finSparkTopBarPadding
import com.finspark.app.ui.theme.tabularNums
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val CAPTURE_TIME_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("MM-dd HH:mm")
private val LIGHT_AMBER_BG = Color(0xFFFEF3C7)
private val LIGHT_AMBER_TEXT = Color(0xFF92400E)
private val LIGHT_AMBER_BORDER = Color(0xFFD97706).copy(alpha = 0.45f)
private val DARK_AMBER_BG = Color(0xFF3B2806)
private val DARK_AMBER_TEXT = Color(0xFFFCD34D)
private val DARK_AMBER_BORDER = Color(0xFFF59E0B).copy(alpha = 0.55f)

@Composable
private fun warningColors(): Triple<Color, Color, Color> =
    if (isSystemInDarkTheme()) {
        Triple(DARK_AMBER_BG, DARK_AMBER_TEXT, DARK_AMBER_BORDER)
    } else {
        Triple(LIGHT_AMBER_BG, LIGHT_AMBER_TEXT, LIGHT_AMBER_BORDER)
    }

@Composable
fun PendingCaptureInboxScreen(
    uiState: PendingCaptureUiState,
    zoneId: ZoneId,
    onBack: () -> Unit,
    onConfirmSingle: (
        captureId: Long,
        amountCentsOverride: Long?,
        typeOverride: TransactionType?,
        categoryIdOverride: Long?,
        noteOverride: String?,
        occurredAtOverride: Long?,
        onConfirmed: (YearMonth) -> Unit,
        onMessage: (String) -> Unit,
    ) -> Unit,
    onDismissSingle: (Long) -> Unit,
    onConfirmAllNonDuplicates: ((BatchConfirmResult) -> Unit) -> Unit,
    onClearFocus: () -> Unit,
    onLedgerCommitted: (Int, YearMonth) -> Unit,
    onShowMessage: (String) -> Unit,
    modifier: Modifier = Modifier,
    onMergeIntoExisting: (
        captureId: Long,
        targetTransactionId: Long,
        onMerged: (YearMonth) -> Unit,
        onMessage: (String) -> Unit,
    ) -> Unit = { _, _, _, _ -> },
) {
    var editingCapture by remember { mutableStateOf<PendingCaptureEntity?>(null) }

    LaunchedEffect(uiState.focusedCaptureId, uiState.items) {
        val focusId = uiState.focusedCaptureId ?: return@LaunchedEffect
        val target = uiState.items.firstOrNull { it.id == focusId }
        if (target != null) {
            editingCapture = target
        }
    }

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
                text = "待确认记账",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            if (uiState.nonDuplicateCount > 0) {
                TextButton(
                    enabled = !uiState.isProcessing,
                    onClick = {
                        onConfirmAllNonDuplicates { result ->
                            if (result.confirmedCount > 0 && result.latestMonth != null) {
                                onLedgerCommitted(result.confirmedCount, result.latestMonth)
                            }
                            if (result.skippedDuplicateCount > 0) {
                                onShowMessage("已跳过 ${result.skippedDuplicateCount} 笔疑似重复记录，请单独核对")
                            } else if (result.failedCount > 0) {
                                onShowMessage("有 ${result.failedCount} 笔记录未能入账，请手动检查")
                            }
                        }
                    },
                ) {
                    Icon(
                        imageVector = Icons.Rounded.DoneAll,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.size(4.dp))
                    Text("确认非重复(${uiState.nonDuplicateCount})")
                }
            }
        }

        if (uiState.items.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(32.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(56.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.surfaceVariant),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Inbox,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(28.dp),
                        )
                    }
                    Text(
                        text = "暂无待确认记录",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = "捕获到的支付通知或 DeepLink 账单会先暂存在这里，经您确认后再入账。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(items = uiState.items, key = { it.id }) { item ->
                    val conflict = uiState.conflictsByCaptureId[item.id]
                    PendingCaptureCard(
                        item = item,
                        conflict = conflict,
                        categoryName = uiState.categoryNameFor(item.type, item.suggestedCategoryId),
                        zoneId = zoneId,
                        enabled = !uiState.isProcessing,
                        onDismiss = { onDismissSingle(item.id) },
                        onEdit = { editingCapture = item },
                        onMergeIntoExisting = { targetTxId ->
                            onMergeIntoExisting(
                                item.id,
                                targetTxId,
                                { ym -> onLedgerCommitted(0, ym) },
                                onShowMessage,
                            )
                        },
                        onDirectConfirm = {
                            onConfirmSingle(
                                item.id,
                                null,
                                null,
                                null,
                                null,
                                null,
                                { ym -> onLedgerCommitted(1, ym) },
                                onShowMessage,
                            )
                        },
                    )
                }
            }
        }
    }

    val target = editingCapture
    if (target != null) {
        EditPendingCaptureDialog(
            capture = target,
            expenseCategories = uiState.expenseCategories,
            incomeCategories = uiState.incomeCategories,
            onDismiss = {
                editingCapture = null
                onClearFocus()
            },
            onConfirm = { amountCents, type, categoryId, note ->
                editingCapture = null
                onClearFocus()
                onConfirmSingle(
                    target.id,
                    amountCents,
                    type,
                    categoryId,
                    note,
                    target.occurredAt,
                    { ym -> onLedgerCommitted(1, ym) },
                    onShowMessage,
                )
            },
        )
    }
}

@Composable
private fun PendingCaptureCard(
    item: PendingCaptureEntity,
    conflict: PendingConflictInfo?,
    categoryName: String?,
    zoneId: ZoneId,
    enabled: Boolean,
    onDismiss: () -> Unit,
    onEdit: () -> Unit,
    onMergeIntoExisting: (Long) -> Unit,
    onDirectConfirm: () -> Unit,
) {
    val isIncome = item.type == TransactionType.INCOME.dbValue
    val amountText = "${if (isIncome) "+" else "-"}${LedgerCurrency.formatCentsGrouped(item.amountCents)}"
    val timeText = Instant.ofEpochMilli(item.occurredAt).atZone(zoneId).format(CAPTURE_TIME_FORMATTER)
    val engineLabel = when (item.parseEngine) {
        PendingCaptureEntity.ENGINE_AI_FALLBACK -> "AI兜底"
        PendingCaptureEntity.ENGINE_DEEPLINK -> "DeepLink"
        else -> "本地规则"
    }

    val (warnBg, warnText, warnBorder) = warningColors()

    Surface(
        shape = RoundedCornerShape(FinSparkDesign.CardCorner),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            FinSparkDesign.BorderWidth,
            if (item.isSuspectedDuplicate) warnBorder else MaterialTheme.colorScheme.outlineVariant,
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primaryContainer,
                ) {
                    Text(
                        text = item.sourceAppLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                    )
                }
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceVariant,
                ) {
                    Text(
                        text = engineLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                    )
                }
                Spacer(modifier = Modifier.weight(1f))
                Text(
                    text = timeText,
                    style = MaterialTheme.typography.labelSmall.tabularNums(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (item.isSuspectedDuplicate) {
                Surface(
                    shape = RoundedCornerShape(FinSparkDesign.ControlCorner),
                    color = warnBg,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.WarningAmber,
                                contentDescription = null,
                                tint = warnText,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                text = item.duplicateHint ?: "疑似重复记录，请核对后再入账",
                                style = MaterialTheme.typography.labelMedium,
                                color = warnText,
                            )
                        }
                        if (conflict != null) {
                            val conflictTime = Instant.ofEpochMilli(conflict.occurredAt)
                                .atZone(zoneId)
                                .format(CAPTURE_TIME_FORMATTER)
                            val conflictDesc = conflict.note.ifBlank { conflict.categoryName }
                            val conflictAmt = LedgerCurrency.formatCentsGrouped(conflict.amountCents)
                            Text(
                                text = "冲突记录：$conflictTime · ${conflict.sourceLabel} · ${conflict.categoryName} · $conflictDesc ($conflictAmt)",
                                style = MaterialTheme.typography.labelSmall.tabularNums(),
                                color = warnText.copy(alpha = 0.9f),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = categoryName ?: "未匹配分类",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    if (item.note.isNotBlank()) {
                        Text(
                            text = item.note,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Text(
                    text = amountText,
                    style = MaterialTheme.typography.titleLarge.tabularNums(),
                    fontWeight = FontWeight.Bold,
                    color = if (isIncome) FinSparkDesign.colors.income else FinSparkDesign.colors.expense,
                )
            }

            if (item.rawContent.isNotBlank()) {
                Text(
                    text = item.rawContent,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            HorizontalDivider(
                thickness = FinSparkDesign.BorderWidth,
                color = MaterialTheme.colorScheme.outlineVariant,
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(enabled = enabled, onClick = onDismiss) {
                    Text("忽略", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(modifier = Modifier.weight(1f))
                if (item.isSuspectedDuplicate) {
                    val mergeTargetId = conflict?.takeIf { it.canMergeIntoTarget }?.targetTransactionId
                    if (mergeTargetId != null) {
                        OutlinedButton(
                            enabled = enabled,
                            onClick = { onMergeIntoExisting(mergeTargetId) },
                        ) {
                            Text("合并补全")
                        }
                    }
                    Button(enabled = enabled, onClick = onEdit) {
                        Text(if (mergeTargetId != null) "仍记新笔" else "核对并入账")
                    }
                } else {
                    OutlinedButton(enabled = enabled, onClick = onEdit) {
                        Text("编辑")
                    }
                    Button(enabled = enabled, onClick = onDirectConfirm) {
                        Icon(
                            imageVector = Icons.Rounded.CheckCircleOutline,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.size(4.dp))
                        Text("确认入账")
                    }
                }
            }
        }
    }
}

@Composable
private fun EditPendingCaptureDialog(
    capture: PendingCaptureEntity,
    expenseCategories: List<Category>,
    incomeCategories: List<Category>,
    onDismiss: () -> Unit,
    onConfirm: (amountCents: Long, type: TransactionType, categoryId: Long?, note: String) -> Unit,
) {
    var selectedType by remember(capture.id) {
        mutableStateOf(TransactionType.fromDbValue(capture.type))
    }
    var amountText by remember(capture.id) {
        mutableStateOf(LedgerCurrency.formatCents(capture.amountCents, includeSymbol = false))
    }
    val categories = if (selectedType == TransactionType.EXPENSE) expenseCategories else incomeCategories
    var selectedCategoryId by remember(capture.id, selectedType) {
        val initial = capture.suggestedCategoryId?.takeIf { id -> categories.any { it.id == id } }
            ?: categories.firstOrNull { it.name == "其他" }?.id
            ?: categories.firstOrNull()?.id
            ?: -1L
        mutableLongStateOf(initial)
    }
    var noteText by remember(capture.id) { mutableStateOf(capture.note) }
    var amountError by remember(capture.id) { mutableStateOf<String?>(null) }
    val (warnBg, warnText, _) = warningColors()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(if (capture.isSuspectedDuplicate) "核对疑似重复账单" else "核对并确认入账")
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (capture.isSuspectedDuplicate) {
                    Surface(
                        shape = RoundedCornerShape(FinSparkDesign.ControlCorner),
                        color = warnBg,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = capture.duplicateHint ?: "检测到疑似重复记录，请确认后入账",
                            style = MaterialTheme.typography.bodySmall,
                            color = warnText,
                            modifier = Modifier.padding(10.dp),
                        )
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = selectedType == TransactionType.EXPENSE,
                        onClick = { selectedType = TransactionType.EXPENSE },
                        label = { Text("支出") },
                    )
                    FilterChip(
                        selected = selectedType == TransactionType.INCOME,
                        onClick = { selectedType = TransactionType.INCOME },
                        label = { Text("收入") },
                    )
                }

                OutlinedTextField(
                    value = amountText,
                    onValueChange = {
                        amountText = it
                        amountError = null
                    },
                    label = { Text("金额（元）") },
                    singleLine = true,
                    isError = amountError != null,
                    supportingText = amountError?.let { msg -> { Text(msg) } },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                )

                Text(
                    text = "分类",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    categories.forEach { cat ->
                        FilterChip(
                            selected = selectedCategoryId == cat.id,
                            onClick = { selectedCategoryId = cat.id },
                            label = { Text(cat.name) },
                        )
                    }
                }

                OutlinedTextField(
                    value = noteText,
                    onValueChange = { noteText = it },
                    label = { Text("备注") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                if (capture.rawContent.isNotBlank()) {
                    Text(
                        text = "原文：${capture.rawContent}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val cents = AiRecordParser.parseAmountCentsStrict(amountText)
                    if (cents == null) {
                        amountError = "请输入大于 0 的金额（最多两位小数）"
                        return@Button
                    }
                    onConfirm(
                        cents,
                        selectedType,
                        selectedCategoryId.takeIf { it > 0L },
                        noteText,
                    )
                },
            ) {
                Text("确认入账")
            }
        },
    )
}
