package com.finspark.app.ui.ai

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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.TrendingUp
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Coffee
import androidx.compose.material.icons.rounded.EventRepeat
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.finspark.app.ai.report.AiInsightsPeriod
import com.finspark.app.domain.calculator.LocalInsightsSnapshot
import com.finspark.app.domain.model.LedgerCurrency
import com.finspark.app.ui.components.FinSparkMarkdownText
import com.finspark.app.ui.theme.CategoryColorPalette
import com.finspark.app.ui.theme.CategoryIconBadge
import com.finspark.app.ui.theme.CategoryIconMapper
import com.finspark.app.ui.theme.FinSparkDesign
import com.finspark.app.ui.theme.tabularNums
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val REPORT_TIME_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("MM-dd HH:mm")
private val TOP_TX_DATE_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("MM-dd")

@Composable
fun AiInsightsContent(
    uiState: AiInsightsUiState,
    zoneId: ZoneId,
    onSelectPeriod: (AiInsightsPeriod) -> Unit,
    onUpdateCustomFocus: (String) -> Unit,
    onGenerateReport: () -> Unit,
    onCancelGeneration: () -> Unit,
    onOpenAiModelSettings: () -> Unit,
    modifier: Modifier = Modifier,
    customFocusInput: String = uiState.customFocusInput,
) {
    val snapshot = uiState.localSnapshot
    var showFocusEditor by remember(uiState.selectedPeriod) {
        mutableStateOf(customFocusInput.isNotBlank())
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // 1. Period Switcher + Date Range Label
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceVariant,
            ) {
                Row(modifier = Modifier.padding(3.dp)) {
                    AiInsightsPeriod.entries.forEach { period ->
                        val selected = uiState.selectedPeriod == period
                        Surface(
                            shape = CircleShape,
                            color = if (selected) MaterialTheme.colorScheme.surface else Color.Transparent,
                            modifier = Modifier
                                .clip(CircleShape)
                                .clickable { onSelectPeriod(period) },
                        ) {
                            Text(
                                text = period.displayLabel,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (selected) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            )
                        }
                    }
                }
            }
            Text(
                text = uiState.periodRangeLabel,
                style = MaterialTheme.typography.labelMedium.tabularNums(),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        // 2. Scheme 2 Briefing Banner (Pure-local one-sentence takeaway, zero tokens)
        LocalBriefingBanner(
            periodLabel = uiState.selectedPeriod.displayLabel,
            snapshot = snapshot,
        )

        // 3. Emerald Gradient Hero Overview Card
        EmeraldHeroOverviewCard(
            periodLabel = uiState.selectedPeriod.displayLabel,
            snapshot = snapshot,
        )

        // 4. Visualized Top Expense Category Bars
        if (snapshot.topExpenseCategories.isNotEmpty()) {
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
                    Text(
                        text = "支出结构分布",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    val isDark = FinSparkDesign.colors.isDark
                    snapshot.topExpenseCategories.take(5).forEach { catItem ->
                        val ratio = (catItem.sharePermille / 1000f).coerceIn(0.02f, 1f)
                        val pctText = "${catItem.sharePermille / 10}.${catItem.sharePermille % 10}%"
                        val catStyle = CategoryColorPalette.styleFor(
                            iconKey = catItem.category.iconKey,
                            type = catItem.category.type,
                            isDark = isDark,
                            colorArgb = catItem.category.colorArgb,
                            categoryName = catItem.category.name,
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.weight(1f),
                                ) {
                                    CategoryIconBadge(
                                        iconKey = catItem.category.iconKey,
                                        type = catItem.category.type,
                                        colorArgb = catItem.category.colorArgb,
                                        categoryName = catItem.category.name,
                                        size = 28.dp,
                                        iconSize = 15.dp,
                                    )
                                    Text(
                                        text = catItem.category.name,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                    Text(
                                        text = "${catItem.transactionCount} 笔",
                                        style = MaterialTheme.typography.labelSmall.tabularNums(),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(
                                        text = LedgerCurrency.formatCentsGrouped(catItem.amountCents),
                                        style = MaterialTheme.typography.bodyMedium.tabularNums(),
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                    Text(
                                        text = pctText,
                                        style = MaterialTheme.typography.labelSmall.tabularNums(),
                                        color = catStyle.iconColor,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }
                            }
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(7.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.surfaceVariant),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth(ratio)
                                        .height(7.dp)
                                        .clip(CircleShape)
                                        .background(
                                            Brush.horizontalGradient(
                                                colors = listOf(
                                                    catStyle.accentColor.copy(alpha = 0.78f),
                                                    catStyle.accentColor,
                                                ),
                                            ),
                                        ),
                                )
                            }
                        }
                    }
                }
            }
        }

        // 5. Hidden Pattern 1: Latte Factors (compact row when empty)
        if (snapshot.latteFactors.isEmpty()) {
            CompactHealthyInsightRow(
                icon = Icons.Rounded.Coffee,
                text = "当期未检测到高频小额拿铁因子（≤¥50 且 ≥4 次）",
            )
        } else {
            LocalInsightSectionCard(
                icon = Icons.Rounded.Coffee,
                title = "拿铁因子（当期高频小额）",
                subtitle = "单笔 ≤ ¥50 且同类出现 ≥ 4 次",
            ) {
                snapshot.latteFactors.take(5).forEachIndexed { idx, item ->
                    if (idx > 0) {
                        HorizontalDivider(
                            thickness = FinSparkDesign.BorderWidth,
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    text = item.displayName,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Surface(
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.primaryContainer,
                                ) {
                                    Text(
                                        text = "${item.count} 次",
                                        style = MaterialTheme.typography.labelSmall.tabularNums(),
                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                    )
                                }
                            }
                            Text(
                                text = "${item.categoryName} · 均价 ${LedgerCurrency.formatCents(item.averageAmountCents)}",
                                style = MaterialTheme.typography.labelSmall.tabularNums(),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Text(
                            text = LedgerCurrency.formatCentsGrouped(item.totalAmountCents),
                            style = MaterialTheme.typography.titleSmall.tabularNums(),
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
        }

        // 6. Hidden Pattern 2: Suspected Subscriptions (with pure-Long annualized estimate)
        if (snapshot.suspectedSubscriptions.isEmpty()) {
            CompactHealthyInsightRow(
                icon = Icons.Rounded.EventRepeat,
                text = "近 3–4 个月暂未检出固定周期扣费订阅",
            )
        } else {
            LocalInsightSectionCard(
                icon = Icons.Rounded.EventRepeat,
                title = "近 3–4 个月疑似周期订阅",
                subtitle = "跨 ≥ 2 自然月、间隔 25–35 天、波动 ≤ 5%",
            ) {
                snapshot.suspectedSubscriptions.take(5).forEachIndexed { idx, item ->
                    if (idx > 0) {
                        HorizontalDivider(
                            thickness = FinSparkDesign.BorderWidth,
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
                        )
                    }
                    val annualizedCents = item.averageAmountCents * 12L
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                text = item.displayName,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = "约每 ${item.averageIntervalDays} 天 · 已扣 ${item.count} 次 · 最近 ${item.lastOccurredDate}",
                                style = MaterialTheme.typography.labelSmall.tabularNums(),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Column(
                            horizontalAlignment = Alignment.End,
                            verticalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            Text(
                                text = "${LedgerCurrency.formatCents(item.averageAmountCents)}/期",
                                style = MaterialTheme.typography.titleSmall.tabularNums(),
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.secondaryContainer,
                            ) {
                                Text(
                                    text = "年化约 ${LedgerCurrency.formatCentsGrouped(annualizedCents)}",
                                    style = MaterialTheme.typography.labelSmall.tabularNums(),
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                )
                            }
                        }
                    }
                }
            }
        }

        // 7. Ranked Top Single Expenses
        if (snapshot.topSingleExpenses.isNotEmpty()) {
            LocalInsightSectionCard(
                icon = Icons.AutoMirrored.Rounded.TrendingUp,
                title = "当期大额支出 Top ${minOf(5, snapshot.topSingleExpenses.size)}",
                subtitle = "按单笔支出金额降序排列",
            ) {
                snapshot.topSingleExpenses.take(5).forEachIndexed { idx, tx ->
                    val isTop3 = idx < 3
                    val dateText = Instant.ofEpochMilli(tx.occurredAt)
                        .atZone(zoneId)
                        .format(TOP_TX_DATE_FORMATTER)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(22.dp)
                                    .clip(CircleShape)
                                    .background(
                                        if (isTop3) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.surfaceVariant
                                        },
                                    ),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = "${idx + 1}",
                                    style = MaterialTheme.typography.labelSmall.tabularNums(),
                                    fontWeight = FontWeight.Bold,
                                    color = if (isTop3) {
                                        MaterialTheme.colorScheme.onPrimary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = tx.note.ifBlank { tx.category.name },
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "${tx.category.name} · $dateText",
                                    style = MaterialTheme.typography.labelSmall.tabularNums(),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = LedgerCurrency.formatCentsGrouped(tx.amountCents),
                            style = MaterialTheme.typography.bodyMedium.tabularNums(),
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
        }

        // 8. AI Deep Report Card (Full Markdown Renderer + Collapsible Custom Focus)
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
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.AutoAwesome,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(19.dp),
                        )
                        Text(
                            text = "AI 深度消费报告",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                    uiState.cachedReport?.let { rep ->
                        val timeText = Instant.ofEpochMilli(rep.createdAt)
                            .atZone(zoneId)
                            .format(REPORT_TIME_FORMATTER)
                        Text(
                            text = "已缓存 · $timeText",
                            style = MaterialTheme.typography.labelSmall.tabularNums(),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                if (!uiState.hasTextProfile) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "配置 AI 模型后可基于本地统计生成深度解读报告。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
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
                            Text("去配置")
                        }
                    }
                } else {
                    // Collapsible Custom Focus Toggle (collapses cleanly even when customFocusInput is non-blank)
                    if (showFocusEditor) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = customFocusInput,
                                onValueChange = onUpdateCustomFocus,
                                label = { Text("自定义关注点（可选）") },
                                placeholder = { Text("例如：重点分析餐饮外卖、给我下月省钱预算建议") },
                                enabled = !uiState.isGenerating,
                                maxLines = 3,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                AiInsightsViewModel.QUICK_FOCUS_SUGGESTIONS.forEach { chipText ->
                                    Surface(
                                        shape = CircleShape,
                                        color = MaterialTheme.colorScheme.surfaceVariant,
                                        modifier = Modifier
                                            .clip(CircleShape)
                                            .clickable(enabled = !uiState.isGenerating) {
                                                onUpdateCustomFocus(chipText)
                                            },
                                    ) {
                                        Text(
                                            text = chipText,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = if (showFocusEditor || customFocusInput.isNotBlank()) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else {
                                MaterialTheme.colorScheme.surfaceVariant
                            },
                            modifier = Modifier
                                .clip(CircleShape)
                                .clickable(enabled = !uiState.isGenerating) {
                                    showFocusEditor = !showFocusEditor
                                },
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Tune,
                                    contentDescription = null,
                                    tint = if (showFocusEditor || customFocusInput.isNotBlank()) {
                                        MaterialTheme.colorScheme.onPrimaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    modifier = Modifier.size(14.dp),
                                )
                                Text(
                                    text = when {
                                        showFocusEditor -> "收起关注点"
                                        customFocusInput.isNotBlank() -> "自定义关注点（已填）"
                                        else -> "自定义关注点"
                                    },
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (showFocusEditor || uiState.customFocusInput.isNotBlank()) {
                                        MaterialTheme.colorScheme.onPrimaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                )
                            }
                        }
                        Spacer(modifier = Modifier.weight(1f))
                        if (uiState.isGenerating) {
                            OutlinedButton(
                                onClick = onCancelGeneration,
                                shape = RoundedCornerShape(FinSparkDesign.ControlCorner),
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(14.dp),
                                    strokeWidth = 2.dp,
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("取消生成")
                            }
                        } else {
                            Button(
                                onClick = onGenerateReport,
                                shape = RoundedCornerShape(FinSparkDesign.ControlCorner),
                                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                            ) {
                                Icon(
                                    imageVector = if (uiState.cachedReport != null) {
                                        Icons.Rounded.Refresh
                                    } else {
                                        Icons.Rounded.AutoAwesome
                                    },
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = if (uiState.cachedReport != null) "重新生成" else "生成 AI 报告",
                                    fontWeight = FontWeight.SemiBold,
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
                        Text(
                            text = err,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        )
                    }
                }

                uiState.cachedReport?.let { report ->
                    HorizontalDivider(
                        thickness = FinSparkDesign.BorderWidth,
                        color = MaterialTheme.colorScheme.outlineVariant,
                    )
                    FinSparkMarkdownText(
                        markdown = report.markdownContent,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        text = "由 ${report.modelName} 基于本地真实账本数据生成并缓存",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(16.dp))
    }
}

@Composable
private fun LocalBriefingBanner(
    periodLabel: String,
    snapshot: LocalInsightsSnapshot,
) {
    val briefingText = buildBriefingSentence(periodLabel, snapshot)
    Surface(
        shape = RoundedCornerShape(FinSparkDesign.CardCorner),
        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f),
        border = BorderStroke(FinSparkDesign.BorderWidth, MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 11.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.AutoAwesome,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .padding(top = 2.dp)
                    .size(16.dp),
            )
            Text(
                text = briefingText,
                style = MaterialTheme.typography.bodySmall.tabularNums(),
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

private fun buildBriefingSentence(
    periodLabel: String,
    snapshot: LocalInsightsSnapshot,
): String {
    if (snapshot.periodTransactionCount == 0 && snapshot.suspectedSubscriptions.isEmpty()) {
        return "${periodLabel}暂无记账流水，先去记几笔吧，本地洞察会自动实时更新。"
    }
    val parts = mutableListOf<String>()
    val momPart = snapshot.expenseMomDeltaPermille?.let { pm ->
        "${periodLabel}支出较上期 ${formatSignedPermille(pm)}"
    } ?: "${periodLabel}累计支出 ${LedgerCurrency.formatCentsGrouped(snapshot.periodExpenseCents)}"
    parts.add(momPart)

    snapshot.topExpenseCategories.firstOrNull()?.let { top ->
        val share = "${top.sharePermille / 10}.${top.sharePermille % 10}%"
        parts.add("${top.category.name}占比最高（$share）")
    }
    val alerts = mutableListOf<String>()
    if (snapshot.latteFactors.isNotEmpty()) {
        alerts.add("${snapshot.latteFactors.size} 组高频小额")
    }
    if (snapshot.suspectedSubscriptions.isNotEmpty()) {
        alerts.add("${snapshot.suspectedSubscriptions.size} 项疑似订阅")
    }
    if (alerts.isNotEmpty()) {
        parts.add("另检出 ${alerts.joinToString("、")}")
    } else {
        parts.add("暂未发现异常隐性开销")
    }
    return parts.joinToString("，") + "。"
}

@Composable
private fun EmeraldHeroOverviewCard(
    periodLabel: String,
    snapshot: LocalInsightsSnapshot,
) {
    val savingsRatePermille: Long? = if (snapshot.periodIncomeCents > 0L) {
        (snapshot.periodBalanceCents * 1000L) / snapshot.periodIncomeCents
    } else {
        null
    }

    Surface(
        shape = RoundedCornerShape(FinSparkDesign.CardCorner),
        border = BorderStroke(FinSparkDesign.BorderWidth, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                            MaterialTheme.colorScheme.surface,
                        ),
                    ),
                )
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        text = "${periodLabel}总支出",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = LedgerCurrency.formatCentsGrouped(snapshot.periodExpenseCents),
                        style = MaterialTheme.typography.headlineMedium.tabularNums(),
                        fontWeight = FontWeight.Bold,
                        color = FinSparkDesign.colors.expense,
                    )
                }

                snapshot.expenseMomDeltaPermille?.let { pm ->
                    val isIncrease = pm > 0
                    Surface(
                        shape = CircleShape,
                        color = if (isIncrease) {
                            MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.8f)
                        } else {
                            MaterialTheme.colorScheme.primaryContainer
                        },
                    ) {
                        Text(
                            text = "较上期 ${formatSignedPermille(pm)}",
                            style = MaterialTheme.typography.labelSmall.tabularNums(),
                            fontWeight = FontWeight.SemiBold,
                            color = if (isIncrease) {
                                MaterialTheme.colorScheme.onErrorContainer
                            } else {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            },
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                        )
                    }
                }
            }

            HorizontalDivider(
                thickness = FinSparkDesign.BorderWidth,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f),
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                MetricBlock(
                    label = "总收入",
                    value = LedgerCurrency.formatCentsGrouped(snapshot.periodIncomeCents),
                    valueColor = FinSparkDesign.colors.income,
                    modifier = Modifier.weight(1f),
                )
                MetricBlock(
                    label = "周期结余",
                    value = LedgerCurrency.formatCentsGrouped(snapshot.periodBalanceCents),
                    valueColor = if (snapshot.periodBalanceCents >= 0L) {
                        FinSparkDesign.colors.income
                    } else {
                        MaterialTheme.colorScheme.error
                    },
                    modifier = Modifier.weight(1f),
                )
                MetricBlock(
                    label = if (savingsRatePermille != null) "储蓄率" else "记账笔数",
                    value = if (savingsRatePermille != null) {
                        val absPm = if (savingsRatePermille == Long.MIN_VALUE) {
                            Long.MAX_VALUE
                        } else {
                            kotlin.math.abs(savingsRatePermille)
                        }
                        val sign = if (savingsRatePermille < 0L) "-" else ""
                        "$sign${absPm / 10L}.${absPm % 10L}%"
                    } else {
                        "${snapshot.periodTransactionCount} 笔"
                    },
                    valueColor = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(0.85f),
                )
            }
        }
    }
}

private fun formatSignedPermille(pm: Int): String {
    val absPm = kotlin.math.abs(pm)
    val sign = when {
        pm > 0 -> "+"
        pm < 0 -> "-"
        else -> ""
    }
    return "$sign${absPm / 10}.${absPm % 10}%"
}

@Composable
private fun CompactHealthyInsightRow(
    icon: ImageVector,
    text: String,
) {
    Surface(
        shape = RoundedCornerShape(FinSparkDesign.ControlCorner),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(FinSparkDesign.BorderWidth, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.CheckCircle,
                contentDescription = null,
                tint = FinSparkDesign.colors.income,
                modifier = Modifier.size(16.dp),
            )
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(15.dp),
            )
            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun MetricBlock(
    label: String,
    value: String,
    valueColor: Color,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.titleSmall.tabularNums(),
            fontWeight = FontWeight.Bold,
            color = valueColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun LocalInsightSectionCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    content: @Composable () -> Unit,
) {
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
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primaryContainer),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp),
                    )
                }
                Column {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            content()
        }
    }
}
