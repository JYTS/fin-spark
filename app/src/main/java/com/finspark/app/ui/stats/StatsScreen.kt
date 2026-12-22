package com.finspark.app.ui.stats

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
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.finspark.app.domain.calculator.CategoryBreakdownItem
import com.finspark.app.domain.calculator.StatsPeriodCalculator
import com.finspark.app.domain.calculator.StatsPeriodMode
import com.finspark.app.domain.calculator.StatsReport
import com.finspark.app.domain.calculator.TrendBucketPoint
import com.finspark.app.domain.model.Category
import com.finspark.app.domain.model.LedgerCurrency
import com.finspark.app.domain.model.LedgerTransaction
import com.finspark.app.domain.model.TransactionSource
import com.finspark.app.domain.model.TransactionType
import com.finspark.app.ui.theme.CategoryIconMapper
import com.finspark.app.ui.theme.FinSparkDesign
import com.finspark.app.ui.theme.FinSparkTheme
import com.finspark.app.ui.theme.tabularNums
import com.patrykandpatrick.vico.compose.cartesian.CartesianChartHost
import com.patrykandpatrick.vico.compose.cartesian.Zoom
import com.patrykandpatrick.vico.compose.cartesian.axis.HorizontalAxis
import com.patrykandpatrick.vico.compose.cartesian.axis.VerticalAxis
import com.patrykandpatrick.vico.compose.cartesian.data.CartesianChartModelProducer
import com.patrykandpatrick.vico.compose.cartesian.data.CartesianValueFormatter
import com.patrykandpatrick.vico.compose.cartesian.data.lineSeries
import com.patrykandpatrick.vico.compose.cartesian.layer.rememberLineCartesianLayer
import com.patrykandpatrick.vico.compose.cartesian.rememberCartesianChart
import com.patrykandpatrick.vico.compose.cartesian.rememberVicoScrollState
import com.patrykandpatrick.vico.compose.cartesian.rememberVicoZoomState
import com.patrykandpatrick.vico.compose.common.ProvideVicoTheme
import com.patrykandpatrick.vico.compose.m3.common.rememberM3VicoTheme
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

private val DRILLDOWN_DATE_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("MM-dd HH:mm")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StatsScreen(
    uiState: StatsUiState,
    zoneId: ZoneId,
    onSelectMode: (StatsPeriodMode) -> Unit,
    onSelectType: (TransactionType) -> Unit,
    onPreviousPeriod: () -> Unit,
    onNextPeriod: () -> Unit,
    onCategoryClick: (Long) -> Unit,
    onDismissDrillDown: () -> Unit,
    onTransactionClick: (LedgerTransaction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val report = uiState.report

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding(),
    ) {
        // Top Header + Mode switch
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "统计分析",
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            PeriodModeToggle(
                mode = report.mode,
                onSelect = onSelectMode,
            )
        }

        // Period switcher + Expense/Income toggle
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onPreviousPeriod) {
                    Icon(
                        imageVector = Icons.Rounded.ChevronLeft,
                        contentDescription = "上一周期",
                        tint = MaterialTheme.colorScheme.onSurface,
                    )
                }
                Text(
                    text = when (report.mode) {
                        StatsPeriodMode.MONTH -> "${report.selectedMonth.year}年${report.selectedMonth.monthValue}月"
                        StatsPeriodMode.YEAR -> "${report.selectedYear}年"
                    },
                    style = MaterialTheme.typography.titleMedium.tabularNums(),
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                IconButton(onClick = onNextPeriod) {
                    Icon(
                        imageVector = Icons.Rounded.ChevronRight,
                        contentDescription = "下一周期",
                        tint = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
            StatsTypeToggle(
                selected = report.type,
                onSelect = onSelectType,
            )
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item(key = "stats_overview") {
                StatsOverviewCard(report = report)
            }

            item(key = "trend_chart") {
                TrendChartCard(report = report, isLoaded = uiState.isLoaded)
            }

            item(key = "category_breakdown") {
                CategoryBreakdownCard(
                    report = report,
                    isLoaded = uiState.isLoaded,
                    onCategoryClick = onCategoryClick,
                )
            }
        }
    }

    uiState.drillDownCategory?.let { breakdown ->
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = onDismissDrillDown,
            sheetState = sheetState,
            containerColor = MaterialTheme.colorScheme.surface,
            contentWindowInsets = { WindowInsets(0) },
        ) {
            CategoryDrillDownSheetContent(
                breakdown = breakdown,
                zoneId = zoneId,
                onTransactionClick = { tx ->
                    onDismissDrillDown()
                    onTransactionClick(tx)
                },
            )
        }
    }
}

@Composable
private fun PeriodModeToggle(
    mode: StatsPeriodMode,
    onSelect: (StatsPeriodMode) -> Unit,
) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceVariant,
    ) {
        Row(modifier = Modifier.padding(3.dp)) {
            SegmentedPill(
                label = "按月",
                selected = mode == StatsPeriodMode.MONTH,
                onClick = { onSelect(StatsPeriodMode.MONTH) },
            )
            SegmentedPill(
                label = "按年",
                selected = mode == StatsPeriodMode.YEAR,
                onClick = { onSelect(StatsPeriodMode.YEAR) },
            )
        }
    }
}

@Composable
private fun StatsTypeToggle(
    selected: TransactionType,
    onSelect: (TransactionType) -> Unit,
) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceVariant,
    ) {
        Row(modifier = Modifier.padding(3.dp)) {
            SegmentedPill(
                label = "支出",
                selected = selected == TransactionType.EXPENSE,
                onClick = { onSelect(TransactionType.EXPENSE) },
            )
            SegmentedPill(
                label = "收入",
                selected = selected == TransactionType.INCOME,
                activeTextColor = FinSparkDesign.colors.income,
                onClick = { onSelect(TransactionType.INCOME) },
            )
        }
    }
}

@Composable
private fun SegmentedPill(
    label: String,
    selected: Boolean,
    activeTextColor: Color = MaterialTheme.colorScheme.onSurface,
    onClick: () -> Unit,
) {
    Surface(
        shape = CircleShape,
        color = if (selected) MaterialTheme.colorScheme.surface else Color.Transparent,
        modifier = Modifier
            .clip(CircleShape)
            .clickable(onClick = onClick),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) activeTextColor else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
        )
    }
}

@Composable
private fun StatsOverviewCard(report: StatsReport) {
    val isIncome = report.type == TransactionType.INCOME
    val periodLabel = if (report.mode == StatsPeriodMode.MONTH) "本月" else "本年"

    Surface(
        shape = RoundedCornerShape(FinSparkDesign.CardCorner),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(FinSparkDesign.BorderWidth, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(18.dp)) {
            Text(
                text = if (isIncome) "${periodLabel}总收入" else "${periodLabel}总支出",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = if (isIncome) {
                    "+${LedgerCurrency.formatCentsGrouped(report.totalIncomeCents)}"
                } else {
                    LedgerCurrency.formatCentsGrouped(report.totalExpenseCents)
                },
                style = MaterialTheme.typography.headlineLarge.tabularNums(),
                color = if (isIncome) FinSparkDesign.colors.income else FinSparkDesign.colors.expense,
            )
            Spacer(modifier = Modifier.height(12.dp))
            HorizontalDivider(
                thickness = FinSparkDesign.BorderWidth,
                color = MaterialTheme.colorScheme.outlineVariant,
            )
            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column {
                    Text(
                        text = if (isIncome) "${periodLabel}支出" else "${periodLabel}收入",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = if (isIncome) {
                            LedgerCurrency.formatCentsGrouped(report.totalExpenseCents)
                        } else {
                            "+${LedgerCurrency.formatCentsGrouped(report.totalIncomeCents)}"
                        },
                        style = MaterialTheme.typography.titleSmall.tabularNums(),
                        color = if (isIncome) FinSparkDesign.colors.expense else FinSparkDesign.colors.income,
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = "${periodLabel}结余",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = LedgerCurrency.formatCentsGrouped(report.balanceCents),
                        style = MaterialTheme.typography.titleSmall.tabularNums(),
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        }
    }
}

@Composable
private fun TrendChartCard(
    report: StatsReport,
    isLoaded: Boolean,
) {
    val isIncome = report.type == TransactionType.INCOME
    val lineColor = if (isIncome) FinSparkDesign.colors.income else MaterialTheme.colorScheme.primary
    val hasData = report.activeTotalCents > 0L && report.trendPoints.isNotEmpty()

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
                Text(
                    text = if (report.mode == StatsPeriodMode.MONTH) "每日趋势" else "月度趋势",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                report.peakBucket?.let { peak ->
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primaryContainer,
                    ) {
                        Text(
                            text = "峰值 ${peak.label} ${LedgerCurrency.formatCentsGrouped(peak.amountCents)}",
                            style = MaterialTheme.typography.labelSmall.tabularNums(),
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        )
                    }
                }
            }

            if (!isLoaded) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(150.dp),
                )
            } else if (!hasData) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(150.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.BarChart,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(28.dp),
                        )
                        Text(
                            text = "当前周期暂无趋势数据",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            } else {
                VicoTrendLineChart(
                    points = report.trendPoints,
                    lineColor = lineColor,
                    mode = report.mode,
                )
            }
        }
    }
}

@Composable
private fun VicoTrendLineChart(
    points: List<TrendBucketPoint>,
    lineColor: Color,
    mode: StatsPeriodMode,
) {
    val modelProducer = remember { CartesianChartModelProducer() }
    val xValues = remember(points) { points.map { it.index } }
    // Convert pure Long cents to yuan strictly at chart rendering boundary
    val yValues = remember(points) { points.map { it.amountCents / 100.0 } }

    LaunchedEffect(xValues, yValues) {
        modelProducer.runTransaction {
            lineSeries {
                series(x = xValues, y = yValues)
            }
        }
    }

    val startFormatter = remember {
        CartesianValueFormatter { _, value, _ ->
            formatCompactYuanAxis(value)
        }
    }
    val bottomFormatter = remember(mode) {
        CartesianValueFormatter { _, value, _ ->
            val idx = value.roundToInt()
            if (mode == StatsPeriodMode.MONTH) "${idx}日" else "${idx}月"
        }
    }

    val bottomItemPlacer = remember(mode) {
        HorizontalAxis.ItemPlacer.aligned(
            spacing = { if (mode == StatsPeriodMode.MONTH) 5 else 2 },
            addExtremeLabelPadding = true,
        )
    }
    val scrollState = rememberVicoScrollState(scrollEnabled = false)
    val zoomState = rememberVicoZoomState(
        zoomEnabled = false,
        initialZoom = Zoom.Content,
        minZoom = Zoom.Content,
        maxZoom = Zoom.Content,
    )

    val vicoTheme = rememberM3VicoTheme(
        lineCartesianLayerColors = listOf(lineColor),
        textColor = MaterialTheme.colorScheme.onSurfaceVariant,
        lineColor = MaterialTheme.colorScheme.outlineVariant,
    )

    ProvideVicoTheme(vicoTheme) {
        CartesianChartHost(
            chart = rememberCartesianChart(
                rememberLineCartesianLayer(),
                startAxis = VerticalAxis.rememberStart(valueFormatter = startFormatter),
                bottomAxis = HorizontalAxis.rememberBottom(
                    valueFormatter = bottomFormatter,
                    itemPlacer = bottomItemPlacer,
                ),
            ),
            modelProducer = modelProducer,
            scrollState = scrollState,
            zoomState = zoomState,
            modifier = Modifier
                .fillMaxWidth()
                .height(190.dp),
        )
    }
}

@Composable
private fun CategoryBreakdownCard(
    report: StatsReport,
    isLoaded: Boolean,
    onCategoryClick: (Long) -> Unit,
) {
    val baseBarColor = if (report.type == TransactionType.INCOME) {
        FinSparkDesign.colors.income
    } else {
        MaterialTheme.colorScheme.primary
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
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "分类占比",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = if (report.categoryBreakdown.isEmpty()) {
                        "无记录"
                    } else {
                        "点击分类查看明细"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            HorizontalDivider(
                thickness = FinSparkDesign.BorderWidth,
                color = MaterialTheme.colorScheme.outlineVariant,
            )

            if (!isLoaded) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(96.dp),
                )
            } else if (report.categoryBreakdown.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 28.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "当前周期暂无分类流水",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                report.categoryBreakdown.forEachIndexed { index, item ->
                    val alphaStep = when (index) {
                        0 -> 1.0f
                        1 -> 0.82f
                        2 -> 0.66f
                        3 -> 0.52f
                        else -> 0.40f
                    }
                    CategoryProportionRow(
                        item = item,
                        barColor = baseBarColor.copy(alpha = alphaStep),
                        onClick = { onCategoryClick(item.category.id) },
                    )
                    if (index < report.categoryBreakdown.lastIndex) {
                        HorizontalDivider(
                            thickness = FinSparkDesign.BorderWidth,
                            color = MaterialTheme.colorScheme.outlineVariant,
                            modifier = Modifier.padding(start = 64.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CategoryProportionRow(
    item: CategoryBreakdownItem,
    barColor: Color,
    onClick: () -> Unit,
) {
    val barFraction = (item.sharePermille / 1000f).coerceIn(0.03f, 1f)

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
                .size(36.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = CategoryIconMapper.iconFor(item.category.iconKey),
                contentDescription = item.category.name,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(19.dp),
            )
        }

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Text(
                        text = item.category.name,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    Text(
                        text = "${StatsPeriodCalculator.formatSharePermille(item.sharePermille)} · ${item.transactionCount}笔",
                        style = MaterialTheme.typography.labelSmall.tabularNums(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
                Text(
                    text = LedgerCurrency.formatCentsGrouped(item.amountCents),
                    style = MaterialTheme.typography.titleSmall.tabularNums(),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                )
            }

            // Custom Compose horizontal proportion bar (DESIGN.md: primary + alpha gradient)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(7.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceVariant),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(barFraction)
                        .fillMaxHeight()
                        .clip(CircleShape)
                        .background(barColor),
                )
            }
        }

        Icon(
            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
            contentDescription = "查看下钻明细",
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp),
        )
    }
}

@Composable
private fun CategoryDrillDownSheetContent(
    breakdown: CategoryBreakdownItem,
    zoneId: ZoneId,
    onTransactionClick: (LedgerTransaction) -> Unit,
) {
    val isIncome = breakdown.category.type == TransactionType.INCOME

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(bottom = 16.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primaryContainer),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = CategoryIconMapper.iconFor(breakdown.category.iconKey),
                        contentDescription = breakdown.category.name,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp),
                    )
                }
                Column {
                    Text(
                        text = breakdown.category.name,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = "${breakdown.transactionCount} 笔 · 占比 ${StatsPeriodCalculator.formatSharePermille(breakdown.sharePermille)}",
                        style = MaterialTheme.typography.labelSmall.tabularNums(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Text(
                text = LedgerCurrency.formatCentsGrouped(breakdown.amountCents),
                style = MaterialTheme.typography.titleMedium.tabularNums(),
                fontWeight = FontWeight.Bold,
                color = if (isIncome) FinSparkDesign.colors.income else FinSparkDesign.colors.expense,
            )
        }

        HorizontalDivider(
            thickness = FinSparkDesign.BorderWidth,
            color = MaterialTheme.colorScheme.outlineVariant,
        )

        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 360.dp),
        ) {
            items(
                items = breakdown.transactions,
                key = { it.id },
            ) { tx ->
                val dateTimeText = Instant.ofEpochMilli(tx.occurredAt)
                    .atZone(zoneId)
                    .format(DRILLDOWN_DATE_FORMAT)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onTransactionClick(tx) }
                        .padding(horizontal = 20.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = tx.note.ifBlank { breakdown.category.name },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = if (tx.tags.isNotEmpty()) {
                                "$dateTimeText · ${tx.tags.joinToString(" ") { "#${it.name}" }}"
                            } else {
                                dateTimeText
                            },
                            style = MaterialTheme.typography.bodySmall.tabularNums(),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Text(
                        text = if (isIncome) {
                            "+${LedgerCurrency.formatCentsGrouped(tx.amountCents)}"
                        } else {
                            "-${LedgerCurrency.formatCentsGrouped(tx.amountCents)}"
                        },
                        style = MaterialTheme.typography.titleSmall.tabularNums(),
                        color = if (isIncome) FinSparkDesign.colors.income else FinSparkDesign.colors.expense,
                    )
                }
                HorizontalDivider(
                    thickness = FinSparkDesign.BorderWidth,
                    color = MaterialTheme.colorScheme.outlineVariant,
                    modifier = Modifier.padding(horizontal = 20.dp),
                )
            }
        }
    }
}

private fun formatCompactYuanAxis(value: Double): String {
    val absVal = kotlin.math.abs(value)
    return when {
        absVal >= 10_000.0 -> "¥${(value / 10_000.0 * 10).roundToInt() / 10.0}w"
        absVal >= 1_000.0 -> "¥${(value / 1_000.0 * 10).roundToInt() / 10.0}k"
        absVal in 0.001..9.99 -> {
            val roundedTenth = (value * 10).roundToInt() / 10.0
            if (roundedTenth == roundedTenth.roundToInt().toDouble()) {
                "¥${roundedTenth.roundToInt()}"
            } else {
                "¥$roundedTenth"
            }
        }
        else -> "¥${value.roundToInt()}"
    }
}

private fun previewStatsState(): StatsUiState {
    val zone = ZoneId.of("Asia/Shanghai")
    val food = Category(1L, "餐饮", TransactionType.EXPENSE, "food", 0xFF0F766E, 1, false)
    val shopping = Category(3L, "购物", TransactionType.EXPENSE, "shopping", 0xFF0284C7, 3, false)
    val t1 = LocalDate.of(2026, 12, 5).atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
    val t2 = LocalDate.of(2026, 12, 15).atTime(18, 0).atZone(zone).toInstant().toEpochMilli()
    val report = StatsPeriodCalculator.buildStatsReport(
        mode = StatsPeriodMode.MONTH,
        selectedMonth = YearMonth.of(2026, 12),
        selectedYear = 2026,
        type = TransactionType.EXPENSE,
        transactions = listOf(
            LedgerTransaction(1L, 86_500L, TransactionType.EXPENSE, food, "本月餐饮", t1, t1, t1, TransactionSource.MANUAL, null, null, emptyList()),
            LedgerTransaction(2L, 162_150L, TransactionType.EXPENSE, shopping, "冬装采购", t2, t2, t2, TransactionSource.MANUAL, null, null, emptyList()),
        ),
        zoneId = zone,
    )
    return StatsUiState(report = report, isLoaded = true)
}

@Preview(name = "Stats Light", showBackground = true, widthDp = 360, heightDp = 760)
@Composable
private fun StatsPreviewLight() {
    FinSparkTheme(darkTheme = false) {
        StatsScreen(
            uiState = previewStatsState(),
            zoneId = ZoneId.of("Asia/Shanghai"),
            onSelectMode = {},
            onSelectType = {},
            onPreviousPeriod = {},
            onNextPeriod = {},
            onCategoryClick = {},
            onDismissDrillDown = {},
            onTransactionClick = {},
        )
    }
}

@Preview(
    name = "Stats Dark",
    showBackground = true,
    widthDp = 360,
    heightDp = 760,
    uiMode = Configuration.UI_MODE_NIGHT_YES,
)
@Composable
private fun StatsPreviewDark() {
    FinSparkTheme(darkTheme = true) {
        StatsScreen(
            uiState = previewStatsState(),
            zoneId = ZoneId.of("Asia/Shanghai"),
            onSelectMode = {},
            onSelectType = {},
            onPreviousPeriod = {},
            onNextPeriod = {},
            onCategoryClick = {},
            onDismissDrillDown = {},
            onTransactionClick = {},
        )
    }
}
