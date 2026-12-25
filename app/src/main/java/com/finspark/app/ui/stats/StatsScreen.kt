package com.finspark.app.ui.stats

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.os.Build
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import com.finspark.app.domain.calculator.CategoryBreakdownItem
import com.finspark.app.domain.calculator.StatsLedgerScope
import com.finspark.app.domain.calculator.StatsOverviewSummary
import com.finspark.app.domain.calculator.StatsPeriodCalculator
import com.finspark.app.domain.calculator.StatsPeriodMode
import com.finspark.app.domain.calculator.StatsReport
import com.finspark.app.domain.calculator.StatsViewMode
import com.finspark.app.domain.model.Category
import com.finspark.app.domain.model.LedgerCurrency
import com.finspark.app.domain.model.LedgerTransaction
import com.finspark.app.domain.model.TransactionType
import com.finspark.app.ui.theme.CategoryIconMapper
import com.finspark.app.ui.theme.FinSparkDesign
import com.finspark.app.ui.theme.finSparkTopBarPadding
import com.finspark.app.ui.theme.tabularNums
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

private val INLINE_DETAIL_DATE_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("MM-dd HH:mm")

@Composable
fun StatsScreen(
    uiState: StatsUiState,
    zoneId: ZoneId,
    onSelectMode: (StatsPeriodMode) -> Unit,
    onSelectViewMode: (StatsViewMode) -> Unit,
    onPreviousPeriod: () -> Unit,
    onNextPeriod: () -> Unit,
    onToggleCategoryFilter: (Long) -> Unit,
    onSelectSingleCategory: (Long) -> Unit,
    onClearCategoryFilters: () -> Unit,
    onToggleBucket: (Int) -> Unit,
    onClearBucket: () -> Unit,
    onTransactionClick: (LedgerTransaction) -> Unit,
    modifier: Modifier = Modifier,
    onSelectScope: (StatsLedgerScope) -> Unit = {},
) {
    val report = uiState.report
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val categoryById = remember(uiState.allCategories, report.categoryBreakdown) {
        buildMap {
            uiState.allCategories.forEach { put(it.id, it) }
            report.categoryBreakdown.forEach { put(it.category.id, it.category) }
        }
    }

    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    var isCategoryPickerExpanded by rememberSaveable { mutableStateOf(false) }
    var isFullscreenChart by rememberSaveable { mutableStateOf(false) }
    var orientationBeforeFullscreen by rememberSaveable {
        mutableIntStateOf(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED)
    }

    LaunchedEffect(report.viewMode) {
        if (report.viewMode == StatsViewMode.COMPARE) {
            isCategoryPickerExpanded = false
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .finSparkTopBarPadding(),
    ) {
        // Top Header: permanent 支出 | 收入 | 结余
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
            StatsViewModeToggle(
                selected = report.viewMode,
                onSelect = { nextViewMode ->
                    if (nextViewMode == StatsViewMode.COMPARE) {
                        isCategoryPickerExpanded = false
                    }
                    onSelectViewMode(nextViewMode)
                },
            )
        }

        // Row 2: Period switcher + context-appropriate granularity
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f),
            ) {
                IconButton(onClick = onPreviousPeriod, modifier = Modifier.size(36.dp)) {
                    Icon(
                        imageVector = Icons.Rounded.ChevronLeft,
                        contentDescription = "上一周期",
                        tint = MaterialTheme.colorScheme.onSurface,
                    )
                }
                Text(
                    text = report.periodLabel,
                    style = MaterialTheme.typography.titleSmall.tabularNums(),
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                IconButton(onClick = onNextPeriod, modifier = Modifier.size(36.dp)) {
                    Icon(
                        imageVector = Icons.Rounded.ChevronRight,
                        contentDescription = "下一周期",
                        tint = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
            when (report.viewMode) {
                StatsViewMode.EXPENSE -> PeriodModeToggle(
                    mode = report.mode,
                    showWeek = true,
                    onSelect = onSelectMode,
                )
                StatsViewMode.INCOME -> PeriodModeToggle(
                    mode = report.mode,
                    showWeek = false,
                    onSelect = onSelectMode,
                )
                StatsViewMode.COMPARE -> Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceVariant,
                ) {
                    Text(
                        text = "月度双柱",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
            }
        }

        // Pinned Multi-Select Category Chips + Expandable All-Categories Panel (never jumps LazyColumn scroll)
        if (report.viewMode != StatsViewMode.COMPARE && uiState.allCategories.isNotEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                CategoryFilterStrip(
                    commonCategories = uiState.commonCategories,
                    allCount = uiState.allCategories.size,
                    selectedIds = report.selectedCategoryIds,
                    isExpanded = isCategoryPickerExpanded,
                    isDark = isDark,
                    onClearAll = {
                        onClearCategoryFilters()
                        isCategoryPickerExpanded = false
                    },
                    onToggleCategory = onToggleCategoryFilter,
                    onToggleExpand = { isCategoryPickerExpanded = !isCategoryPickerExpanded },
                )
                AnimatedVisibility(visible = isCategoryPickerExpanded) {
                    AllCategoriesMultiSelectPanel(
                        categories = uiState.allCategories,
                        selectedIds = report.selectedCategoryIds,
                        isDark = isDark,
                        onToggleCategory = onToggleCategoryFilter,
                        onClearAll = onClearCategoryFilters,
                        onCollapse = { isCategoryPickerExpanded = false },
                    )
                }
            }
        }

        PeriodSwipeContainer(
            periodKey = report.mode to report.periodLabel,
            onPreviousPeriod = onPreviousPeriod,
            onNextPeriod = onNextPeriod,
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
        ) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // Overview Card (A2 Daily Avg + Count, A3 MoM/WoW/YoY, Focus-Bucket Sync)
                item(key = "stats_overview") {
                    StatsOverviewCard(
                        report = report,
                        isDark = isDark,
                        onSelectScope = onSelectScope,
                        onClearBucket = onClearBucket,
                    )
                }

                // Layered Bar Chart Card with Dynamic Y-Axis & Fullscreen Landscape Button
                item(key = "bar_chart") {
                    BarChartCard(
                        report = report,
                        categoryById = categoryById,
                        isLoaded = uiState.isLoaded,
                        isDark = isDark,
                        onSelectBucket = onToggleBucket,
                        onOpenFullscreen = {
                            val current = activity?.requestedOrientation ?: ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                            orientationBeforeFullscreen =
                                if (current == ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE) {
                                    ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                                } else {
                                    current
                                }
                            isFullscreenChart = true
                        },
                    )
                }

                // Smart Bottom Section: Category Breakdown (default) OR Lazy Virtualized Inline Transaction Details
                if (!report.showInlineDetails) {
                    item(key = "category_breakdown") {
                        CategoryBreakdownCard(
                            report = report,
                            isLoaded = uiState.isLoaded,
                            isDark = isDark,
                            onCategoryClick = onSelectSingleCategory,
                        )
                    }
                } else {
                    item(key = "inline_details_header") {
                        InlineDetailsHeaderCard(
                            report = report,
                            categoryById = categoryById,
                            isDark = isDark,
                            onClearBucket = onClearBucket,
                            onClearCategories = onClearCategoryFilters,
                        )
                    }
                    if (report.detailTransactions.isEmpty()) {
                        item(key = "inline_details_empty") {
                            Surface(
                                shape = RoundedCornerShape(FinSparkDesign.CardCorner),
                                color = MaterialTheme.colorScheme.surface,
                                border = BorderStroke(FinSparkDesign.BorderWidth, MaterialTheme.colorScheme.outlineVariant),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 28.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = "当前筛选条件下暂无流水记录",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    } else {
                        itemsIndexed(
                            items = report.detailTransactions,
                            key = { _, tx -> "detail_tx_${tx.id}" },
                        ) { _, tx ->
                            InlineDetailTransactionRowCard(
                                tx = tx,
                                isCompare = report.viewMode == StatsViewMode.COMPARE,
                                zoneId = zoneId,
                                isDark = isDark,
                                onClick = { onTransactionClick(tx) },
                            )
                        }
                    }
                }
            }
        }
    }

    if (isFullscreenChart) {
        StatsFullscreenChartDialog(
            report = report,
            categoryById = categoryById,
            isDark = isDark,
            restoreOrientation = orientationBeforeFullscreen,
            onSelectMode = onSelectMode,
            onSelectViewMode = onSelectViewMode,
            onPreviousPeriod = onPreviousPeriod,
            onNextPeriod = onNextPeriod,
            onSelectBucket = onToggleBucket,
            onDismiss = { isFullscreenChart = false },
        )
    }
}

@Composable
private fun PeriodModeToggle(
    mode: StatsPeriodMode,
    onSelect: (StatsPeriodMode) -> Unit,
    showWeek: Boolean = true,
) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceVariant,
    ) {
        Row(modifier = Modifier.padding(3.dp)) {
            if (showWeek) {
                SegmentedPill(
                    label = "周",
                    selected = mode == StatsPeriodMode.WEEK,
                    horizontalPadding = 11.dp,
                    onClick = { onSelect(StatsPeriodMode.WEEK) },
                )
            }
            SegmentedPill(
                label = "月",
                selected = mode == StatsPeriodMode.MONTH,
                horizontalPadding = 11.dp,
                onClick = { onSelect(StatsPeriodMode.MONTH) },
            )
            SegmentedPill(
                label = "年",
                selected = mode == StatsPeriodMode.YEAR,
                horizontalPadding = 11.dp,
                onClick = { onSelect(StatsPeriodMode.YEAR) },
            )
        }
    }
}

@Composable
private fun StatsViewModeToggle(
    selected: StatsViewMode,
    onSelect: (StatsViewMode) -> Unit,
) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceVariant,
    ) {
        Row(modifier = Modifier.padding(3.dp)) {
            SegmentedPill(
                label = "支出",
                selected = selected == StatsViewMode.EXPENSE,
                horizontalPadding = 11.dp,
                onClick = { onSelect(StatsViewMode.EXPENSE) },
            )
            SegmentedPill(
                label = "收入",
                selected = selected == StatsViewMode.INCOME,
                activeTextColor = FinSparkDesign.colors.income,
                horizontalPadding = 11.dp,
                onClick = { onSelect(StatsViewMode.INCOME) },
            )
            SegmentedPill(
                label = "结余",
                selected = selected == StatsViewMode.COMPARE,
                activeTextColor = MaterialTheme.colorScheme.primary,
                horizontalPadding = 11.dp,
                onClick = { onSelect(StatsViewMode.COMPARE) },
            )
        }
    }
}

@Composable
private fun SegmentedPill(
    label: String,
    selected: Boolean,
    activeTextColor: Color = MaterialTheme.colorScheme.onSurface,
    horizontalPadding: androidx.compose.ui.unit.Dp = 12.dp,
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
            modifier = Modifier.padding(horizontal = horizontalPadding, vertical = 6.dp),
        )
    }
}

@Composable
private fun CategoryFilterStrip(
    commonCategories: List<Category>,
    allCount: Int,
    selectedIds: Set<Long>,
    isExpanded: Boolean,
    isDark: Boolean,
    onClearAll: () -> Unit,
    onToggleCategory: (Long) -> Unit,
    onToggleExpand: () -> Unit,
) {
    val showExpandButton = allCount > commonCategories.size || selectedIds.isNotEmpty() || isExpanded
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val allSelected = selectedIds.isEmpty()
            Surface(
                shape = CircleShape,
                color = if (allSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface,
                border = BorderStroke(
                    FinSparkDesign.BorderWidth,
                    if (allSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                ),
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable(onClick = onClearAll),
            ) {
                Text(
                    text = "全部",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = if (allSelected) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (allSelected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }

            commonCategories.forEach { cat ->
                val isSelected = cat.id in selectedIds
                val chipAccent = StatsChartPalette.categoryColor(cat, isDark)
                val selectedContentColor = if (chipAccent.luminance() > 0.55f) Color(0xFF0E1514) else Color.White
                Surface(
                    shape = CircleShape,
                    color = if (isSelected) chipAccent else MaterialTheme.colorScheme.surface,
                    border = BorderStroke(
                        FinSparkDesign.BorderWidth,
                        if (isSelected) chipAccent else MaterialTheme.colorScheme.outlineVariant,
                    ),
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable { onToggleCategory(cat.id) },
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            imageVector = CategoryIconMapper.iconFor(cat.iconKey),
                            contentDescription = null,
                            tint = if (isSelected) selectedContentColor else chipAccent,
                            modifier = Modifier.size(14.dp),
                        )
                        Text(
                            text = cat.name,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (isSelected) selectedContentColor else MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                        )
                    }
                }
            }
        }

        if (showExpandButton) {
            Surface(
                shape = CircleShape,
                color = if (isExpanded) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
                border = BorderStroke(FinSparkDesign.BorderWidth, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable(onClick = onToggleExpand),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = if (selectedIds.isNotEmpty()) "已选(${selectedIds.size})" else "展开",
                        style = MaterialTheme.typography.labelMedium.tabularNums(),
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Icon(
                        imageVector = if (isExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                        contentDescription = if (isExpanded) "收起分类列表" else "展开全部分类",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AllCategoriesMultiSelectPanel(
    categories: List<Category>,
    selectedIds: Set<Long>,
    isDark: Boolean,
    onToggleCategory: (Long) -> Unit,
    onClearAll: () -> Unit,
    onCollapse: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(FinSparkDesign.CardCorner),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)),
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
                Text(
                    text = "选择分类（支持多选）",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (selectedIds.isNotEmpty()) {
                        Text(
                            text = "重置全部",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.clickable(onClick = onClearAll),
                        )
                    }
                    Text(
                        text = "收起",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.clickable(onClick = onCollapse),
                    )
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                categories.forEach { cat ->
                    val isSelected = cat.id in selectedIds
                    val accent = StatsChartPalette.categoryColor(cat, isDark)
                    val selectedFg = if (accent.luminance() > 0.55f) Color(0xFF0E1514) else Color.White
                    Surface(
                        shape = CircleShape,
                        color = if (isSelected) accent else MaterialTheme.colorScheme.background,
                        border = BorderStroke(
                            FinSparkDesign.BorderWidth,
                            if (isSelected) accent else MaterialTheme.colorScheme.outlineVariant,
                        ),
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable { onToggleCategory(cat.id) },
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Icon(
                                imageVector = CategoryIconMapper.iconFor(cat.iconKey),
                                contentDescription = null,
                                tint = if (isSelected) selectedFg else accent,
                                modifier = Modifier.size(14.dp),
                            )
                            Text(
                                text = cat.name,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (isSelected) selectedFg else MaterialTheme.colorScheme.onSurface,
                            )
                            if (isSelected) {
                                Icon(
                                    imageVector = Icons.Rounded.Check,
                                    contentDescription = null,
                                    tint = selectedFg,
                                    modifier = Modifier.size(13.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StatsOverviewCard(
    report: StatsReport,
    isDark: Boolean,
    onSelectScope: (StatsLedgerScope) -> Unit,
    onClearBucket: () -> Unit,
) {
    val overview: StatsOverviewSummary = report.overview
    val isCompare = report.viewMode == StatsViewMode.COMPARE
    val isIncome = report.viewMode == StatsViewMode.INCOME
    var scopeMenuExpanded by remember { mutableStateOf(false) }
    val borderColor = if (overview.isBucketFocused) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.outlineVariant
    }

    Surface(
        shape = RoundedCornerShape(FinSparkDesign.CardCorner),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(if (overview.isBucketFocused) 1.25.dp else FinSparkDesign.BorderWidth, borderColor),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Text(
                        text = overview.title,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (overview.isBucketFocused) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (overview.isBucketFocused) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (isCompare && overview.savingsRatePermille != null) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surfaceVariant,
                        ) {
                            Text(
                                text = "结余率 ${StatsPeriodCalculator.formatSignedDeltaPermille(overview.savingsRatePermille).removePrefix("+")}",
                                style = MaterialTheme.typography.labelSmall.tabularNums().copy(fontSize = 10.sp),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                            )
                        }
                    }
                }

                if (overview.isBucketFocused) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primaryContainer,
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable(onClick = onClearBucket),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                text = "查看整期",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                            )
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "恢复查看整期",
                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.size(12.dp),
                            )
                        }
                    }
                } else if (!isCompare) {
                    val options = if (report.mode == StatsPeriodMode.WEEK) {
                        listOf(StatsLedgerScope.ALL, StatsLedgerScope.DAILY)
                    } else {
                        StatsLedgerScope.entries
                    }
                    val accentColor = if (isIncome) FinSparkDesign.colors.income else MaterialTheme.colorScheme.primary
                    Box {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            border = BorderStroke(FinSparkDesign.BorderWidth, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier
                                .clip(CircleShape)
                                .clickable { scopeMenuExpanded = true },
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Text(
                                    text = report.scope.shortLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = accentColor,
                                )
                                Icon(
                                    imageVector = Icons.Rounded.ExpandMore,
                                    contentDescription = "切换统计口径",
                                    tint = accentColor,
                                    modifier = Modifier.size(14.dp),
                                )
                            }
                        }
                        DropdownMenu(
                            expanded = scopeMenuExpanded,
                            onDismissRequest = { scopeMenuExpanded = false },
                        ) {
                            options.forEach { option ->
                                val selected = option == report.scope
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = option.shortLabel,
                                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                            color = if (selected) accentColor else MaterialTheme.colorScheme.onSurface,
                                        )
                                    },
                                    trailingIcon = if (selected) {
                                        {
                                            Icon(
                                                imageVector = Icons.Rounded.Check,
                                                contentDescription = null,
                                                tint = accentColor,
                                                modifier = Modifier.size(16.dp),
                                            )
                                        }
                                    } else {
                                        null
                                    },
                                    onClick = {
                                        scopeMenuExpanded = false
                                        onSelectScope(option)
                                    },
                                )
                            }
                        }
                    }
                }
            }

            if (isCompare) {
                // Compare mode primary metric: Balance + Expense MoM pill + Dual Income/Expense Sub-cards
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column {
                        Text(
                            text = if (overview.isBucketFocused) "当期结余" else "周期结余",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        val balText = if (overview.balanceCents > 0L) {
                            "+${LedgerCurrency.formatCentsGrouped(overview.balanceCents)}"
                        } else {
                            LedgerCurrency.formatCentsGrouped(overview.balanceCents)
                        }
                        Text(
                            text = balText,
                            style = MaterialTheme.typography.headlineLarge.tabularNums(),
                            color = if (overview.balanceCents < 0L) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                        )
                    }
                    overview.momDeltaPermille?.let { delta ->
                        MomDeltaBadge(
                            label = overview.momLabel,
                            deltaPermille = delta,
                            isPositiveGood = false, // compares expense
                            isDark = isDark,
                        )
                    }
                }

                HorizontalDivider(
                    thickness = FinSparkDesign.BorderWidth,
                    color = MaterialTheme.colorScheme.outlineVariant,
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    CompareMetricSubCard(
                        label = if (overview.isBucketFocused) "当期收入" else "周期总收入",
                        amountText = "+${LedgerCurrency.formatCentsGrouped(overview.incomeCents)}",
                        dotColor = StatsChartPalette.compareIncomeSolid(isDark),
                        amountColor = StatsChartPalette.compareIncomeSolid(isDark),
                        modifier = Modifier.weight(1f),
                    )
                    CompareMetricSubCard(
                        label = if (overview.isBucketFocused) "当期支出" else "周期总支出",
                        amountText = "-${LedgerCurrency.formatCentsGrouped(overview.expenseCents)}",
                        dotColor = StatsChartPalette.compareExpenseSolid(isDark),
                        amountColor = StatsChartPalette.compareExpenseSolid(isDark),
                        modifier = Modifier.weight(1f),
                    )
                }
            } else {
                // Single mode (EXPENSE / INCOME)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = if (isIncome) {
                            "+${LedgerCurrency.formatCentsGrouped(overview.primaryAmountCents)}"
                        } else {
                            LedgerCurrency.formatCentsGrouped(overview.primaryAmountCents)
                        },
                        style = MaterialTheme.typography.headlineLarge.tabularNums(),
                        color = if (isIncome) FinSparkDesign.colors.income else FinSparkDesign.colors.expense,
                    )
                    overview.momDeltaPermille?.let { delta ->
                        MomDeltaBadge(
                            label = overview.momLabel,
                            deltaPermille = delta,
                            isPositiveGood = isIncome,
                            isDark = isDark,
                        )
                    }
                }

                HorizontalDivider(
                    thickness = FinSparkDesign.BorderWidth,
                    color = MaterialTheme.colorScheme.outlineVariant,
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "日均 ${LedgerCurrency.formatCentsGrouped(overview.dailyAverageCents)}",
                        style = MaterialTheme.typography.labelMedium.tabularNums(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = "共 ${overview.transactionCount} 笔",
                        style = MaterialTheme.typography.labelMedium.tabularNums(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (overview.shareOfTypePermille != null) {
                        Text(
                            text = "占总${if (isIncome) "收入" else "支出"} ${StatsPeriodCalculator.formatSharePermille(overview.shareOfTypePermille)}",
                            style = MaterialTheme.typography.labelMedium.tabularNums(),
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    } else {
                        val counterText = if (isIncome) {
                            "支出 ${LedgerCurrency.formatCentsGrouped(overview.expenseCents)}"
                        } else {
                            "收入 +${LedgerCurrency.formatCentsGrouped(overview.incomeCents)}"
                        }
                        Text(
                            text = counterText,
                            style = MaterialTheme.typography.labelMedium.tabularNums(),
                            color = if (isIncome) FinSparkDesign.colors.expense else FinSparkDesign.colors.income,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CompareMetricSubCard(
    label: String,
    amountText: String,
    dotColor: Color,
    amountColor: Color,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(FinSparkDesign.ControlCorner),
        color = MaterialTheme.colorScheme.background,
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(dotColor),
                )
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                text = amountText,
                style = MaterialTheme.typography.titleSmall.tabularNums(),
                fontWeight = FontWeight.Bold,
                color = amountColor,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun MomDeltaBadge(
    label: String,
    deltaPermille: Int,
    isPositiveGood: Boolean,
    isDark: Boolean,
) {
    val isGood = if (isPositiveGood) deltaPermille >= 0 else deltaPermille <= 0
    val bgColor = when {
        deltaPermille == 0 -> MaterialTheme.colorScheme.surfaceVariant
        isGood -> if (isDark) Color(0xFF064E3B) else Color(0xFFD1FAE5)
        else -> if (isDark) Color(0xFF4C1D1B) else Color(0xFFFEE2E2)
    }
    val fgColor = when {
        deltaPermille == 0 -> MaterialTheme.colorScheme.onSurfaceVariant
        isGood -> if (isDark) Color(0xFF34D399) else Color(0xFF059669)
        else -> if (isDark) Color(0xFFFCA5A5) else Color(0xFFDC2626)
    }

    Surface(
        shape = CircleShape,
        color = bgColor,
    ) {
        Text(
            text = "$label ${StatsPeriodCalculator.formatSignedDeltaPermille(deltaPermille)}",
            style = MaterialTheme.typography.labelSmall.tabularNums(),
            fontWeight = FontWeight.SemiBold,
            color = fgColor,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
        )
    }
}

@Composable
private fun BarChartCard(
    report: StatsReport,
    categoryById: Map<Long, Category>,
    isLoaded: Boolean,
    isDark: Boolean,
    onSelectBucket: (Int) -> Unit,
    onOpenFullscreen: () -> Unit,
) {
    val isCompare = report.viewMode == StatsViewMode.COMPARE
    val isIncome = report.viewMode == StatsViewMode.INCOME
    val hasChartData = if (isCompare) {
        report.totalExpenseCents > 0L || report.totalIncomeCents > 0L
    } else {
        report.activeTotalCents > 0L
    }

    val scopeLabel = when (report.mode) {
        StatsPeriodMode.WEEK -> "每日"
        StatsPeriodMode.MONTH -> "每周"
        StatsPeriodMode.YEAR -> "月度"
    }
    val chartTitle = when {
        isCompare -> "${scopeLabel}收支对比"
        report.selectedCategoryIds.size == 1 -> {
            val catName = categoryById[report.selectedCategoryIds.first()]?.name
            if (catName != null) "$scopeLabel$catName" else "$scopeLabel${if (isIncome) "收入" else "支出"}"
        }
        report.selectedCategoryIds.size > 1 -> "${scopeLabel}多分类对比"
        else -> "$scopeLabel${if (isIncome) "收入" else "支出"}"
    }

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
                    text = chartTitle,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                )

                ChartHeaderLegend(
                    report = report,
                    categoryById = categoryById,
                    isDark = isDark,
                )
            }

            if (!isLoaded) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(180.dp),
                )
            } else if (!hasChartData) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(170.dp),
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
                            text = "当前条件下暂无柱状图数据",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            } else {
                StatsBarChart(
                    report = report,
                    categoryById = categoryById,
                    onSelectBucket = onSelectBucket,
                    isLandscape = false,
                )

                // Footer row: tap hint + Bottom-right Fullscreen Landscape button
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    val focusedBucket = report.selectedBucketIndex?.let { report.trendPoints.getOrNull(it) }
                    Text(
                        text = if (focusedBucket != null) {
                            "已选中 ${focusedBucket.fullLabel}（再点取消）"
                        } else {
                            "点击柱子看明细 · 左右滑切周期"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        border = BorderStroke(FinSparkDesign.BorderWidth, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .clickable(onClick = onOpenFullscreen),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Fullscreen,
                                contentDescription = "横屏全屏查看图表",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                text = "横屏全屏",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChartHeaderLegend(
    report: StatsReport,
    categoryById: Map<Long, Category>,
    isDark: Boolean,
) {
    when {
        report.viewMode == StatsViewMode.COMPARE -> {
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LegendChip(color = StatsChartPalette.compareIncomeSolid(isDark), label = "收入")
                LegendChip(color = StatsChartPalette.compareExpenseSolid(isDark), label = "支出")
            }
        }
        report.isStackedCategories -> {
            val allSelectedCats = report.selectedCategoryIds
                .mapNotNull { categoryById[it] }
                .sortedWith(compareBy<Category> { it.sortOrder }.thenBy { it.id })
            val visibleCats = allSelectedCats.take(4)
            val overflowCount = (allSelectedCats.size - visibleCats.size).coerceAtLeast(0)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                visibleCats.forEach { cat ->
                    LegendChip(color = StatsChartPalette.categoryColor(cat, isDark), label = cat.name)
                }
                if (overflowCount > 0) {
                    Text(
                        text = "+$overflowCount",
                        style = MaterialTheme.typography.labelSmall.tabularNums(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        else -> {
            report.peakBucket?.let { peak ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (report.viewMode == StatsViewMode.EXPENSE) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(StatsChartPalette.tierHighDot(isDark)),
                            )
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(StatsChartPalette.tierMidDot(isDark)),
                            )
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(StatsChartPalette.tierLowDot(isDark)),
                            )
                        }
                    }
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primaryContainer,
                    ) {
                        Text(
                            text = "峰值 ${peak.shortLabel} ${StatsPeriodCalculator.formatCompactAxisCents(peak.activeAmountCents)}",
                            style = MaterialTheme.typography.labelSmall.tabularNums(),
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LegendChip(
    color: Color,
    label: String,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(
            modifier = Modifier
                .size(9.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(color),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun CategoryBreakdownCard(
    report: StatsReport,
    isLoaded: Boolean,
    isDark: Boolean,
    onCategoryClick: (Long) -> Unit,
) {
    val typeLabel = if (report.viewMode == StatsViewMode.INCOME) "收入" else "支出"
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
                    .padding(horizontal = 16.dp, vertical = 13.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "${typeLabel}分类占比",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = if (report.categoryBreakdown.isEmpty()) "无记录" else "点击分类展开明细",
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
                    val barColor = if (report.viewMode == StatsViewMode.INCOME) {
                        FinSparkDesign.colors.income.copy(
                            alpha = when (index) {
                                0 -> 1.0f
                                1 -> 0.82f
                                2 -> 0.66f
                                else -> 0.50f
                            },
                        )
                    } else {
                        StatsChartPalette.categoryColor(item.category, isDark)
                    }
                    CategoryProportionRow(
                        item = item,
                        barColor = barColor,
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
                .background(barColor.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = CategoryIconMapper.iconFor(item.category.iconKey),
                contentDescription = item.category.name,
                tint = barColor,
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
            contentDescription = "查看分类明细",
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp),
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun InlineDetailsHeaderCard(
    report: StatsReport,
    categoryById: Map<Long, Category>,
    isDark: Boolean,
    onClearBucket: () -> Unit,
    onClearCategories: () -> Unit,
) {
    val isCompare = report.viewMode == StatsViewMode.COMPARE
    val focusedBucket = report.selectedBucketIndex?.let { report.trendPoints.getOrNull(it) }
    val periodPrefix = focusedBucket?.fullLabel ?: when (report.mode) {
        StatsPeriodMode.WEEK -> "本周"
        StatsPeriodMode.MONTH -> "本月"
        StatsPeriodMode.YEAR -> "本年"
    }
    val detailTitle = when {
        isCompare -> "$periodPrefix · 收支明细"
        report.selectedCategoryIds.size == 1 -> {
            val catName = categoryById[report.selectedCategoryIds.first()]?.name ?: "所选分类"
            "$periodPrefix · ${catName}明细"
        }
        report.selectedCategoryIds.size > 1 -> "$periodPrefix · 已选${report.selectedCategoryIds.size}分类明细"
        else -> "$periodPrefix · ${if (report.viewMode == StatsViewMode.INCOME) "收入" else "支出"}明细"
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
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Text(
                        text = detailTitle,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    Text(
                        text = "${report.detailTransactions.size}笔",
                        style = MaterialTheme.typography.labelSmall.tabularNums(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                if (focusedBucket != null) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primaryContainer,
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable(onClick = onClearBucket),
                    ) {
                        Text(
                            text = "查看整期 ✕",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                        )
                    }
                } else if (!isCompare && report.selectedCategoryIds.isNotEmpty()) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable(onClick = onClearCategories),
                    ) {
                        Text(
                            text = "返回占比",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                        )
                    }
                }
            }

            // Compact split proportion bar when multi-selecting >= 2 categories
            if (report.isStackedCategories && report.detailTransactions.isNotEmpty()) {
                val multiSplits = remember(report.detailTransactions, report.selectedCategoryIds, categoryById) {
                    val sums = LinkedHashMap<Long, Long>()
                    for (tx in report.detailTransactions) {
                        sums[tx.category.id] = (sums[tx.category.id] ?: 0L) + tx.amountCents
                    }
                    sums.entries
                        .filter { it.value > 0L }
                        .mapNotNull { (cid, sum) -> categoryById[cid]?.let { it to sum } }
                        .sortedByDescending { it.second }
                }
                val totalMulti = multiSplits.sumOf { it.second }
                if (totalMulti > 0L) {
                    HorizontalDivider(
                        thickness = FinSparkDesign.BorderWidth,
                        color = MaterialTheme.colorScheme.outlineVariant,
                    )
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(MaterialTheme.colorScheme.background)
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(7.dp)
                                .clip(CircleShape),
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            multiSplits.forEach { (cat, sum) ->
                                Box(
                                    modifier = Modifier
                                        .weight(sum.toFloat())
                                        .fillMaxHeight()
                                        .background(StatsChartPalette.categoryColor(cat, isDark)),
                                )
                            }
                        }
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            multiSplits.forEach { (cat, sum) ->
                                val pct = (((sum * 1000L) + totalMulti / 2L) / totalMulti).toInt()
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(8.dp)
                                            .clip(CircleShape)
                                            .background(StatsChartPalette.categoryColor(cat, isDark)),
                                    )
                                    Text(
                                        text = "${cat.name} ${LedgerCurrency.formatCentsGrouped(sum)} (${StatsPeriodCalculator.formatSharePermille(pct)})",
                                        style = MaterialTheme.typography.labelSmall.tabularNums(),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun InlineDetailTransactionRowCard(
    tx: LedgerTransaction,
    isCompare: Boolean,
    zoneId: ZoneId,
    isDark: Boolean,
    onClick: () -> Unit,
) {
    val txIsIncome = tx.type == TransactionType.INCOME
    val accent = if (txIsIncome) {
        StatsChartPalette.compareIncomeSolid(isDark)
    } else {
        StatsChartPalette.categoryColor(tx.category, isDark)
    }
    val dateTimeText = Instant.ofEpochMilli(tx.occurredAt)
        .atZone(zoneId)
        .format(INLINE_DETAIL_DATE_FORMAT)
    val subtitleText = buildString {
        append(tx.category.name)
        append(" · ")
        append(dateTimeText)
        if (tx.tags.isNotEmpty()) {
            append(" · ")
            append(tx.tags.joinToString(" ") { "#${it.name}" })
        }
    }

    Surface(
        shape = RoundedCornerShape(FinSparkDesign.ControlCorner),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(FinSparkDesign.BorderWidth, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(FinSparkDesign.ControlCorner))
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(accent.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = CategoryIconMapper.iconFor(tx.category.iconKey),
                    contentDescription = tx.category.name,
                    tint = accent,
                    modifier = Modifier.size(18.dp),
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = tx.note.ifBlank { tx.category.name },
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = subtitleText,
                    style = MaterialTheme.typography.bodySmall.tabularNums(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = if (txIsIncome) {
                    "+${LedgerCurrency.formatCentsGrouped(tx.amountCents)}"
                } else {
                    "-${LedgerCurrency.formatCentsGrouped(tx.amountCents)}"
                },
                style = MaterialTheme.typography.titleSmall.tabularNums(),
                fontWeight = FontWeight.SemiBold,
                color = when {
                    txIsIncome -> FinSparkDesign.colors.income
                    isCompare -> StatsChartPalette.compareExpenseSolid(isDark)
                    else -> FinSparkDesign.colors.expense
                },
            )
        }
    }
}

@Composable
private fun StatsFullscreenChartDialog(
    report: StatsReport,
    categoryById: Map<Long, Category>,
    isDark: Boolean,
    restoreOrientation: Int,
    onSelectMode: (StatsPeriodMode) -> Unit,
    onSelectViewMode: (StatsViewMode) -> Unit,
    onPreviousPeriod: () -> Unit,
    onNextPeriod: () -> Unit,
    onSelectBucket: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val safeRestoreOrientation = remember(restoreOrientation) {
        if (restoreOrientation == ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE) {
            ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        } else {
            restoreOrientation
        }
    }

    DisposableEffect(activity, safeRestoreOrientation) {
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        onDispose {
            if (activity != null && !activity.isChangingConfigurations) {
                activity.requestedOrientation = safeRestoreOrientation
            }
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        BackHandler(onBack = onDismiss)

        val dialogView = LocalView.current
        DisposableEffect(dialogView, isDark) {
            val window = (dialogView.parent as? DialogWindowProvider)?.window
            if (window != null) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    window.attributes = window.attributes.apply {
                        layoutInDisplayCutoutMode =
                            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                    }
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    window.attributes = window.attributes.apply {
                        layoutInDisplayCutoutMode =
                            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                    }
                }
                val controller = WindowCompat.getInsetsController(window, dialogView)
                controller.isAppearanceLightStatusBars = !isDark
                controller.isAppearanceLightNavigationBars = !isDark
            }
            onDispose {}
        }

        val overview = report.overview
        val summaryPillText = if (report.viewMode == StatsViewMode.COMPARE) {
            "${overview.title} · 收 +${LedgerCurrency.formatCentsGrouped(overview.incomeCents)} / 支 -${LedgerCurrency.formatCentsGrouped(overview.expenseCents)}"
        } else {
            val sign = if (report.viewMode == StatsViewMode.INCOME) "+" else ""
            "${overview.title}：$sign${LedgerCurrency.formatCentsGrouped(overview.primaryAmountCents)}"
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .safeDrawingPadding()
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // Landscape Compact Header Bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = onPreviousPeriod, modifier = Modifier.size(32.dp)) {
                            Icon(
                                imageVector = Icons.Rounded.ChevronLeft,
                                contentDescription = "上一周期",
                                tint = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                        Text(
                            text = report.periodLabel,
                            style = MaterialTheme.typography.titleSmall.tabularNums(),
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        IconButton(onClick = onNextPeriod, modifier = Modifier.size(32.dp)) {
                            Icon(
                                imageVector = Icons.Rounded.ChevronRight,
                                contentDescription = "下一周期",
                                tint = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }

                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primaryContainer,
                        modifier = Modifier.weight(1f, fill = false),
                    ) {
                        Text(
                            text = summaryPillText,
                            style = MaterialTheme.typography.labelSmall.tabularNums().copy(fontSize = 11.sp),
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        )
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (report.viewMode != StatsViewMode.COMPARE) {
                        PeriodModeToggle(
                            mode = report.mode,
                            showWeek = report.viewMode == StatsViewMode.EXPENSE,
                            onSelect = onSelectMode,
                        )
                    }
                    StatsViewModeToggle(selected = report.viewMode, onSelect = onSelectViewMode)
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable(onClick = onDismiss),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.FullscreenExit,
                                contentDescription = "退出横屏全屏",
                                tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                text = "退出",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onPrimary,
                            )
                        }
                    }
                }
            }

            // Full-height Landscape Chart Container
            PeriodSwipeContainer(
                periodKey = report.mode to report.periodLabel,
                onPreviousPeriod = onPreviousPeriod,
                onNextPeriod = onNextPeriod,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
            ) {
                Surface(
                    shape = RoundedCornerShape(FinSparkDesign.CardCorner),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(FinSparkDesign.BorderWidth, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = "点击柱子查看时段详情 · 左右滑动切换周期",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            ChartHeaderLegend(
                                report = report,
                                categoryById = categoryById,
                                isDark = isDark,
                            )
                        }
                        StatsBarChart(
                            report = report,
                            categoryById = categoryById,
                            onSelectBucket = onSelectBucket,
                            isLandscape = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                        )
                    }
                }
            }
        }
    }
}

internal enum class PeriodSwipeAction {
    NONE,
    PREVIOUS,
    NEXT,
}

internal fun resolvePeriodSwipeAction(
    totalDragPx: Float,
    velocityPxPerSec: Float,
    distanceThresholdPx: Float,
    flickMinDistancePx: Float,
    flickVelocityThresholdPx: Float,
): PeriodSwipeAction = when {
    totalDragPx >= distanceThresholdPx -> PeriodSwipeAction.PREVIOUS
    totalDragPx <= -distanceThresholdPx -> PeriodSwipeAction.NEXT
    totalDragPx >= flickMinDistancePx && velocityPxPerSec >= flickVelocityThresholdPx -> PeriodSwipeAction.PREVIOUS
    totalDragPx <= -flickMinDistancePx && velocityPxPerSec <= -flickVelocityThresholdPx -> PeriodSwipeAction.NEXT
    else -> PeriodSwipeAction.NONE
}

internal fun computeSwipeDragOffset(
    totalDragPx: Float,
    maxVisualOffsetPx: Float,
): Float {
    if (totalDragPx == 0f || maxVisualOffsetPx <= 0f) return 0f
    val sign = if (totalDragPx > 0f) 1f else -1f
    val absDrag = abs(totalDragPx)
    return sign * maxVisualOffsetPx * (absDrag / (absDrag + maxVisualOffsetPx * 1.4f))
}

@Composable
private fun PeriodSwipeContainer(
    periodKey: Any,
    onPreviousPeriod: () -> Unit,
    onNextPeriod: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val currentOnPrevious by rememberUpdatedState(onPreviousPeriod)
    val currentOnNext by rememberUpdatedState(onNextPeriod)
    val currentPeriodKeyState = rememberUpdatedState(periodKey)

    val visualOffsetPx = remember { mutableFloatStateOf(0f) }
    val visualAlpha = remember { mutableFloatStateOf(1f) }
    var containerWidthPx by remember { mutableIntStateOf(0) }
    var transitionJob by remember { mutableStateOf<Job?>(null) }

    val minDistancePx = with(density) { 96.dp.toPx() }
    val defaultDistancePx = with(density) { 108.dp.toPx() }
    val maxDistancePx = with(density) { 132.dp.toPx() }
    val flickMinDistancePx = with(density) { 64.dp.toPx() }
    val flickVelocityThresholdPx = with(density) { 950.dp.toPx() }
    val maxDragVisualPx = with(density) { 96.dp.toPx() }
    val exitDistancePx = with(density) { 104.dp.toPx() }
    val enterDistancePx = with(density) { 72.dp.toPx() }

    val distanceThresholdPx = if (containerWidthPx > 0) {
        (containerWidthPx * 0.28f).coerceIn(minDistancePx, maxDistancePx)
    } else {
        defaultDistancePx
    }
    val currentDistanceThresholdPx by rememberUpdatedState(distanceThresholdPx)

    fun startCommitTransition(action: PeriodSwipeAction) {
        val direction = if (action == PeriodSwipeAction.PREVIOUS) 1f else -1f
        val startOffset = visualOffsetPx.floatValue
        val startAlpha = visualAlpha.floatValue
        val exitTarget = direction * exitDistancePx
        val enterStart = -direction * enterDistancePx
        val beforeKey = currentPeriodKeyState.value
        transitionJob = scope.launch {
            try {
                animate(
                    initialValue = 0f,
                    targetValue = 1f,
                    animationSpec = tween(
                        durationMillis = 75,
                        easing = FastOutLinearInEasing,
                    ),
                ) { progress, _ ->
                    visualOffsetPx.floatValue = startOffset + (exitTarget - startOffset) * progress
                    visualAlpha.floatValue = startAlpha * (1f - progress)
                }
                visualOffsetPx.floatValue = enterStart
                visualAlpha.floatValue = 0f
                if (action == PeriodSwipeAction.PREVIOUS) {
                    currentOnPrevious()
                } else {
                    currentOnNext()
                }
                withTimeoutOrNull(50L) {
                    snapshotFlow { currentPeriodKeyState.value }.first { it != beforeKey }
                }
                animate(
                    initialValue = 0f,
                    targetValue = 1f,
                    animationSpec = tween(
                        durationMillis = 155,
                        easing = FastOutSlowInEasing,
                    ),
                ) { progress, _ ->
                    visualOffsetPx.floatValue = enterStart * (1f - progress)
                    visualAlpha.floatValue = progress
                }
            } finally {
                visualOffsetPx.floatValue = 0f
                visualAlpha.floatValue = 1f
            }
        }
    }

    fun startSpringBack() {
        val startOffset = visualOffsetPx.floatValue
        val startAlpha = visualAlpha.floatValue
        transitionJob = scope.launch {
            try {
                animate(
                    initialValue = 0f,
                    targetValue = 1f,
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioNoBouncy,
                        stiffness = Spring.StiffnessMedium,
                    ),
                ) { progress, _ ->
                    visualOffsetPx.floatValue = startOffset * (1f - progress)
                    visualAlpha.floatValue = startAlpha + (1f - startAlpha) * progress
                }
            } finally {
                visualOffsetPx.floatValue = 0f
                visualAlpha.floatValue = 1f
            }
        }
    }

    Box(
        modifier = modifier
            .onSizeChanged { containerWidthPx = it.width }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    if (transitionJob?.isActive == true) {
                        transitionJob?.cancel()
                        transitionJob = null
                    }
                    visualOffsetPx.floatValue = 0f
                    visualAlpha.floatValue = 1f

                    val pointerId = down.id
                    val touchSlop = viewConfiguration.touchSlop
                    val velocityTracker = VelocityTracker()
                    velocityTracker.addPosition(down.uptimeMillis, down.position)

                    var totalX = 0f
                    var totalY = 0f
                    var lockedHorizontal = false
                    var committed = false

                    try {
                        while (true) {
                            val event = awaitPointerEvent(
                                pass = if (lockedHorizontal) PointerEventPass.Initial else PointerEventPass.Main,
                            )
                            val change = event.changes.firstOrNull { it.id == pointerId } ?: break
                            if (!lockedHorizontal && change.isConsumed) break

                            if (!change.pressed) {
                                if (lockedHorizontal) {
                                    val velocityX = velocityTracker.calculateVelocity().x
                                    val shouldTrigger = !change.isConsumed
                                    change.consume()
                                    if (shouldTrigger) {
                                        val action = resolvePeriodSwipeAction(
                                            totalDragPx = totalX,
                                            velocityPxPerSec = velocityX,
                                            distanceThresholdPx = currentDistanceThresholdPx,
                                            flickMinDistancePx = flickMinDistancePx,
                                            flickVelocityThresholdPx = flickVelocityThresholdPx,
                                        )
                                        if (action != PeriodSwipeAction.NONE) {
                                            committed = true
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            startCommitTransition(action)
                                        }
                                    }
                                }
                                break
                            }

                            val delta = change.positionChange()
                            totalX += delta.x
                            totalY += delta.y
                            velocityTracker.addPosition(change.uptimeMillis, change.position)

                            if (!lockedHorizontal) {
                                val absX = abs(totalX)
                                val absY = abs(totalY)
                                if (absY > touchSlop && absY >= absX) {
                                    break
                                }
                                if (absX > touchSlop * 1.25f && absX > absY * 1.6f) {
                                    lockedHorizontal = true
                                    change.consume()
                                    visualOffsetPx.floatValue = computeSwipeDragOffset(totalX, maxDragVisualPx)
                                    val progress = (absX / currentDistanceThresholdPx).coerceIn(0f, 1f)
                                    visualAlpha.floatValue = 1f - progress * 0.25f
                                }
                            } else {
                                change.consume()
                                visualOffsetPx.floatValue = computeSwipeDragOffset(totalX, maxDragVisualPx)
                                val progress = (abs(totalX) / currentDistanceThresholdPx).coerceIn(0f, 1f)
                                visualAlpha.floatValue = 1f - progress * 0.25f
                            }
                        }
                    } finally {
                        if (!committed && (visualOffsetPx.floatValue != 0f || visualAlpha.floatValue != 1f)) {
                            startSpringBack()
                        }
                    }
                }
            },
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    translationX = visualOffsetPx.floatValue
                    alpha = visualAlpha.floatValue
                },
        ) {
            content()
        }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
