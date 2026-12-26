package com.finspark.app.ui.ledger

import android.content.res.Configuration
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ReceiptLong
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.finspark.app.R
import com.finspark.app.data.local.prefs.HomeHeroDisplayMode
import com.finspark.app.domain.calculator.DayLedgerGroup
import com.finspark.app.domain.model.Category
import com.finspark.app.domain.model.LedgerCurrency
import com.finspark.app.domain.model.LedgerTransaction
import com.finspark.app.domain.model.Tag
import com.finspark.app.domain.model.TransactionSource
import com.finspark.app.domain.model.TransactionType
import com.finspark.app.ui.theme.CategoryIconBadge
import com.finspark.app.ui.theme.FinSparkDesign
import com.finspark.app.ui.theme.FinSparkTheme
import com.finspark.app.ui.theme.finSparkTopBarPadding
import com.finspark.app.ui.theme.tabularNums
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val TIME_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
private val MONTH_DAY_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("MM/dd")

@Composable
fun LedgerHomeScreen(
    uiState: LedgerHomeUiState,
    zoneId: ZoneId,
    onPreviousMonth: () -> Unit,
    onNextMonth: () -> Unit,
    onAddClick: () -> Unit,
    onTransactionClick: (LedgerTransaction) -> Unit,
    onHeroModeChange: (HomeHeroDisplayMode) -> Unit = {},
    pendingCaptureCount: Int = 0,
    onOpenPendingCaptures: () -> Unit = {},
    onOpenSetupGuide: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    var isFixedExpanded by rememberSaveable { mutableStateOf(false) }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .finSparkTopBarPadding(),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            MonthHeaderBar(
                yearMonth = uiState.selectedMonth,
                onPreviousMonth = onPreviousMonth,
                onNextMonth = onNextMonth,
            )

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 92.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item(key = "summary_card") {
                    MonthSummaryHeroCard(
                        yearMonth = uiState.selectedMonth,
                        today = uiState.today,
                        totalExpenseCents = uiState.totalExpenseCents,
                        dailyExpenseCents = uiState.dailyExpenseCents,
                        fixedExpenseCents = uiState.fixedExpenseCents,
                        totalIncomeCents = uiState.totalIncomeCents,
                        balanceCents = uiState.balanceCents,
                        heroSummary = uiState.heroSummary,
                        heroMode = uiState.heroMode,
                        onHeroModeChange = onHeroModeChange,
                    )
                }

                if (pendingCaptureCount > 0) {
                    item(key = "pending_captures_banner") {
                        PendingCapturesBanner(
                            count = pendingCaptureCount,
                            onClick = onOpenPendingCaptures,
                        )
                    }
                }

                if (uiState.fixedTransactions.isNotEmpty()) {
                    item(key = "monthly_fixed_card") {
                        MonthlyFixedTransactionsCard(
                            transactions = uiState.fixedTransactions,
                            fixedExpenseCents = uiState.fixedExpenseCents,
                            fixedIncomeCents = uiState.fixedIncomeCents,
                            expanded = isFixedExpanded,
                            zoneId = zoneId,
                            onToggleExpand = { isFixedExpanded = !isFixedExpanded },
                            onTransactionClick = onTransactionClick,
                        )
                    }
                }

                if (uiState.isLoaded && uiState.dayGroups.isEmpty() && uiState.fixedTransactions.isEmpty()) {
                    item(key = "empty_state") {
                        EmptyMonthCard(onOpenSetupGuide = onOpenSetupGuide)
                    }
                } else {
                    items(
                        items = uiState.dayGroups,
                        key = { it.date.toEpochDay() },
                    ) { group ->
                        DayLedgerGroupCard(
                            group = group,
                            zoneId = zoneId,
                            onTransactionClick = onTransactionClick,
                        )
                    }
                }
            }
        }

        FloatingActionButton(
            onClick = onAddClick,
            shape = CircleShape,
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
            elevation = FloatingActionButtonDefaults.elevation(
                defaultElevation = 3.dp,
                pressedElevation = 6.dp,
            ),
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 20.dp, bottom = 20.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.Add,
                contentDescription = "记一笔",
                modifier = Modifier.size(26.dp),
            )
        }
    }
}

@Composable
private fun MonthHeaderBar(
    yearMonth: YearMonth,
    onPreviousMonth: () -> Unit,
    onNextMonth: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        IconButton(onClick = onPreviousMonth) {
            Icon(
                imageVector = Icons.Rounded.ChevronLeft,
                contentDescription = "上个月",
                tint = MaterialTheme.colorScheme.onSurface,
            )
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = "${yearMonth.year}年${yearMonth.monthValue}月",
                style = MaterialTheme.typography.titleMedium.tabularNums(),
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = stringResource(R.string.app_name),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        IconButton(onClick = onNextMonth) {
            Icon(
                imageVector = Icons.Rounded.ChevronRight,
                contentDescription = "下个月",
                tint = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

@Composable
private fun PendingCapturesBanner(
    count: Int,
    onClick: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(FinSparkDesign.ControlCorner),
        color = MaterialTheme.colorScheme.secondaryContainer,
        border = BorderStroke(FinSparkDesign.BorderWidth, MaterialTheme.colorScheme.secondary.copy(alpha = 0.28f)),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.NotificationsActive,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.secondary,
                modifier = Modifier.size(20.dp),
            )
            Text(
                text = "有 $count 笔自动捕获账单待确认",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = "去核对",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.secondary,
                fontWeight = FontWeight.SemiBold,
            )
            Icon(
                imageVector = Icons.Rounded.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.secondary,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun EmptyMonthCard(
    onOpenSetupGuide: (() -> Unit)? = null,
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
                .padding(horizontal = 24.dp, vertical = 36.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ReceiptLong,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(24.dp),
                )
            }
            Text(
                text = "本月暂无流水",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = "点击右下角 + 极速记一笔，支持加减算式",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (onOpenSetupGuide != null) {
                Spacer(modifier = Modifier.height(4.dp))
                OutlinedButton(
                    onClick = onOpenSetupGuide,
                    shape = CircleShape,
                ) {
                    Text(
                        text = "新手配置与使用指南",
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
        }
    }
}

@Composable
private fun DayLedgerGroupCard(
    group: DayLedgerGroup,
    zoneId: ZoneId,
    onTransactionClick: (LedgerTransaction) -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(FinSparkDesign.CardCorner),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(FinSparkDesign.BorderWidth, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = androidx.compose.runtime.remember(group.date) { formatDayHeader(group.date) },
                    style = MaterialTheme.typography.labelMedium.tabularNums(),
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = androidx.compose.runtime.remember(group.expenseCents, group.incomeCents) {
                        formatDaySubtotal(group.expenseCents, group.incomeCents)
                    },
                    style = MaterialTheme.typography.labelMedium.tabularNums(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            HorizontalDivider(
                thickness = FinSparkDesign.BorderWidth,
                color = MaterialTheme.colorScheme.outlineVariant,
            )
            group.transactions.forEachIndexed { index, tx ->
                TransactionRow(
                    transaction = tx,
                    zoneId = zoneId,
                    onClick = { onTransactionClick(tx) },
                )
                if (index < group.transactions.lastIndex) {
                    HorizontalDivider(
                        thickness = FinSparkDesign.BorderWidth,
                        color = MaterialTheme.colorScheme.outlineVariant,
                        modifier = Modifier.padding(start = 66.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun MonthlyFixedTransactionsCard(
    transactions: List<LedgerTransaction>,
    fixedExpenseCents: Long,
    fixedIncomeCents: Long,
    expanded: Boolean,
    zoneId: ZoneId,
    onToggleExpand: () -> Unit,
    onTransactionClick: (LedgerTransaction) -> Unit,
) {
    val subtotal = remember(fixedExpenseCents, fixedIncomeCents) {
        buildList {
            if (fixedIncomeCents > 0L) add("收 +${LedgerCurrency.formatCentsGrouped(fixedIncomeCents)}")
            if (fixedExpenseCents > 0L) add("支 ${LedgerCurrency.formatCentsGrouped(fixedExpenseCents)}")
        }.joinToString(" · ")
    }

    Surface(
        shape = RoundedCornerShape(FinSparkDesign.CardCorner),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(FinSparkDesign.BorderWidth, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
                    .clickable(onClick = onToggleExpand)
                    .padding(horizontal = 14.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primaryContainer,
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Repeat,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.size(12.dp),
                            )
                            Text(
                                text = "固定",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                            )
                        }
                    }
                    Text(
                        text = "本月固定 (${transactions.size})",
                        style = MaterialTheme.typography.labelMedium.tabularNums(),
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (subtotal.isNotEmpty()) {
                        Text(
                            text = subtotal,
                            style = MaterialTheme.typography.labelSmall.tabularNums(),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                        )
                    }
                    Icon(
                        imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                        contentDescription = if (expanded) "收起固定收支" else "展开固定收支",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }

            AnimatedVisibility(visible = expanded) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    HorizontalDivider(
                        thickness = FinSparkDesign.BorderWidth,
                        color = MaterialTheme.colorScheme.outlineVariant,
                    )
                    transactions.forEachIndexed { index, tx ->
                        TransactionRow(
                            transaction = tx,
                            zoneId = zoneId,
                            showMonthDay = true,
                            onClick = { onTransactionClick(tx) },
                        )
                        if (index < transactions.lastIndex) {
                            HorizontalDivider(
                                thickness = FinSparkDesign.BorderWidth,
                                color = MaterialTheme.colorScheme.outlineVariant,
                                modifier = Modifier.padding(start = 66.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TransactionRow(
    transaction: LedgerTransaction,
    zoneId: ZoneId,
    onClick: () -> Unit,
    showMonthDay: Boolean = false,
) {
    val isIncome = transaction.type == TransactionType.INCOME
    val timeText = androidx.compose.runtime.remember(transaction.occurredAt, zoneId, showMonthDay) {
        val formatter = if (showMonthDay) MONTH_DAY_FORMATTER else TIME_FORMATTER
        Instant.ofEpochMilli(transaction.occurredAt)
            .atZone(zoneId)
            .format(formatter)
    }
    val subtitle = if (transaction.note.isNotBlank()) {
        "${transaction.note} · $timeText"
    } else {
        timeText
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        CategoryIconBadge(
            iconKey = transaction.category.iconKey,
            type = transaction.type,
            contentDescription = transaction.category.name,
            colorArgb = transaction.category.colorArgb,
            categoryName = transaction.category.name,
            size = 38.dp,
            iconSize = 20.dp,
        )

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = transaction.category.name,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                transaction.tags.take(2).forEach { tag ->
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceVariant,
                    ) {
                        Text(
                            text = "#${tag.name}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                            maxLines = 1,
                        )
                    }
                }
            }
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall.tabularNums(),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        Text(
            text = if (isIncome) {
                "+${LedgerCurrency.formatCentsGrouped(transaction.amountCents)}"
            } else {
                "-${LedgerCurrency.formatCentsGrouped(transaction.amountCents)}"
            },
            style = MaterialTheme.typography.titleSmall.tabularNums(),
            color = if (isIncome) FinSparkDesign.colors.income else FinSparkDesign.colors.expense,
        )
    }
}

private fun formatDayHeader(date: LocalDate): String {
    val weekDay = when (date.dayOfWeek) {
        DayOfWeek.MONDAY -> "周一"
        DayOfWeek.TUESDAY -> "周二"
        DayOfWeek.WEDNESDAY -> "周三"
        DayOfWeek.THURSDAY -> "周四"
        DayOfWeek.FRIDAY -> "周五"
        DayOfWeek.SATURDAY -> "周六"
        DayOfWeek.SUNDAY -> "周日"
    }
    return "${date.monthValue}月${date.dayOfMonth}日 · $weekDay"
}

private fun formatDaySubtotal(expenseCents: Long, incomeCents: Long): String =
    buildList {
        if (incomeCents > 0L) add("收 ${LedgerCurrency.formatCentsGrouped(incomeCents)}")
        if (expenseCents > 0L) add("支 ${LedgerCurrency.formatCentsGrouped(expenseCents)}")
    }.joinToString(" · ")

private fun previewLedgerState(): LedgerHomeUiState {
    val zone = ZoneId.of("Asia/Shanghai")
    val food = Category(1L, "餐饮", TransactionType.EXPENSE, "food", 0xFF0F766E, 1, false)
    val transport = Category(2L, "交通", TransactionType.EXPENSE, "transport", 0xFF0D9488, 2, false)
    val salary = Category(10L, "工资", TransactionType.INCOME, "salary", 0xFF059669, 1, false)
    val d22 = LocalDate.of(2026, 12, 22).atTime(12, 18).atZone(zone).toInstant().toEpochMilli()
    val d22Morning = LocalDate.of(2026, 12, 22).atTime(8, 42).atZone(zone).toInstant().toEpochMilli()
    val d20 = LocalDate.of(2026, 12, 20).atTime(10, 0).atZone(zone).toInstant().toEpochMilli()
    return LedgerHomeUiState(
        selectedMonth = YearMonth.of(2026, 12),
        totalExpenseCents = 248_650L,
        totalIncomeCents = 1_280_000L,
        balanceCents = 1_031_350L,
        isLoaded = true,
        dayGroups = listOf(
            DayLedgerGroup(
                date = LocalDate.of(2026, 12, 22),
                expenseCents = 3_400L,
                incomeCents = 0L,
                transactions = listOf(
                    LedgerTransaction(1L, 2_800L, TransactionType.EXPENSE, food, "楼下牛肉面", d22, d22, d22, TransactionSource.MANUAL, null, null, listOf(Tag(1L, "午餐"))),
                    LedgerTransaction(2L, 600L, TransactionType.EXPENSE, transport, "地铁通勤", d22Morning, d22Morning, d22Morning, TransactionSource.MANUAL, null, null, emptyList()),
                ),
            ),
            DayLedgerGroup(
                date = LocalDate.of(2026, 12, 20),
                expenseCents = 0L,
                incomeCents = 1_280_000L,
                transactions = listOf(
                    LedgerTransaction(3L, 1_280_000L, TransactionType.INCOME, salary, "12月薪资", d20, d20, d20, TransactionSource.MANUAL, null, null, emptyList()),
                ),
            ),
        ),
    )
}

@Preview(name = "Ledger Home Light", showBackground = true, widthDp = 360, heightDp = 760)
@Composable
private fun LedgerHomePreviewLight() {
    FinSparkTheme(darkTheme = false) {
        LedgerHomeScreen(
            uiState = previewLedgerState(),
            zoneId = ZoneId.of("Asia/Shanghai"),
            onPreviousMonth = {},
            onNextMonth = {},
            onAddClick = {},
            onTransactionClick = {},
        )
    }
}

@Preview(
    name = "Ledger Home Dark",
    showBackground = true,
    widthDp = 360,
    heightDp = 760,
    uiMode = Configuration.UI_MODE_NIGHT_YES,
)
@Composable
private fun LedgerHomePreviewDark() {
    FinSparkTheme(darkTheme = true) {
        LedgerHomeScreen(
            uiState = previewLedgerState(),
            zoneId = ZoneId.of("Asia/Shanghai"),
            onPreviousMonth = {},
            onNextMonth = {},
            onAddClick = {},
            onTransactionClick = {},
        )
    }
}
