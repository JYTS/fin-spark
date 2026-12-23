package com.finspark.app.ui.ledger

import android.content.res.Configuration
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
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.finspark.app.R
import com.finspark.app.domain.calculator.DayLedgerGroup
import com.finspark.app.domain.model.Category
import com.finspark.app.domain.model.LedgerCurrency
import com.finspark.app.domain.model.LedgerTransaction
import com.finspark.app.domain.model.Tag
import com.finspark.app.domain.model.TransactionSource
import com.finspark.app.domain.model.TransactionType
import com.finspark.app.ui.theme.CategoryIconMapper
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

@Composable
fun LedgerHomeScreen(
    uiState: LedgerHomeUiState,
    zoneId: ZoneId,
    onPreviousMonth: () -> Unit,
    onNextMonth: () -> Unit,
    onAddClick: () -> Unit,
    onTransactionClick: (LedgerTransaction) -> Unit,
    pendingCaptureCount: Int = 0,
    onOpenPendingCaptures: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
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
                    MonthSummaryCard(
                        totalExpenseCents = uiState.totalExpenseCents,
                        totalIncomeCents = uiState.totalIncomeCents,
                        balanceCents = uiState.balanceCents,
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

                if (uiState.isLoaded && uiState.dayGroups.isEmpty()) {
                    item(key = "empty_state") {
                        EmptyMonthCard()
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
private fun MonthSummaryCard(
    totalExpenseCents: Long,
    totalIncomeCents: Long,
    balanceCents: Long,
) {
    Surface(
        shape = RoundedCornerShape(FinSparkDesign.CardCorner),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(FinSparkDesign.BorderWidth, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(18.dp)) {
            Text(
                text = "本月支出",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = LedgerCurrency.formatCentsGrouped(totalExpenseCents),
                style = MaterialTheme.typography.headlineLarge.tabularNums(),
                color = FinSparkDesign.colors.expense,
            )
            Spacer(modifier = Modifier.height(14.dp))
            HorizontalDivider(
                thickness = FinSparkDesign.BorderWidth,
                color = MaterialTheme.colorScheme.outlineVariant,
            )
            Spacer(modifier = Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column {
                    Text(
                        text = "本月收入",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "+${LedgerCurrency.formatCentsGrouped(totalIncomeCents)}",
                        style = MaterialTheme.typography.titleSmall.tabularNums(),
                        color = FinSparkDesign.colors.income,
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = "本月结余",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = LedgerCurrency.formatCentsGrouped(balanceCents),
                        style = MaterialTheme.typography.titleSmall.tabularNums(),
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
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
        color = MaterialTheme.colorScheme.primaryContainer,
        border = BorderStroke(FinSparkDesign.BorderWidth, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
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
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp),
            )
            Text(
                text = "有 $count 笔自动捕获账单待确认",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = "去核对",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.SemiBold,
            )
            Icon(
                imageVector = Icons.Rounded.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun EmptyMonthCard() {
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
private fun TransactionRow(
    transaction: LedgerTransaction,
    zoneId: ZoneId,
    onClick: () -> Unit,
) {
    val isIncome = transaction.type == TransactionType.INCOME
    val timeText = androidx.compose.runtime.remember(transaction.occurredAt, zoneId) {
        Instant.ofEpochMilli(transaction.occurredAt)
            .atZone(zoneId)
            .format(TIME_FORMATTER)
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
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(CircleShape)
                .background(
                    if (isIncome) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant
                    },
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = CategoryIconMapper.iconFor(transaction.category.iconKey),
                contentDescription = transaction.category.name,
                tint = if (isIncome) {
                    FinSparkDesign.colors.income
                } else {
                    MaterialTheme.colorScheme.primary
                },
                modifier = Modifier.size(20.dp),
            )
        }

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
