package com.finspark.app.ui.ledger

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DonutLarge
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.finspark.app.data.local.prefs.HomeHeroDisplayMode
import com.finspark.app.domain.calculator.HomeHeroSummary
import com.finspark.app.domain.model.LedgerCurrency
import com.finspark.app.domain.model.TransactionType
import com.finspark.app.ui.theme.CategoryColorPalette
import com.finspark.app.ui.theme.FinSparkDesign
import com.finspark.app.ui.theme.tabularNums
import java.time.LocalDate
import java.time.YearMonth

private val WEEKDAY_HEADERS = listOf("一", "二", "三", "四", "五", "六", "日")

@Composable
fun MonthSummaryHeroCard(
    yearMonth: YearMonth,
    today: LocalDate,
    totalExpenseCents: Long,
    totalIncomeCents: Long,
    balanceCents: Long,
    heroSummary: HomeHeroSummary,
    heroMode: HomeHeroDisplayMode,
    onHeroModeChange: (HomeHeroDisplayMode) -> Unit,
    modifier: Modifier = Modifier,
    dailyExpenseCents: Long = totalExpenseCents,
    fixedExpenseCents: Long = 0L,
) {
    val topTint = FinSparkDesign.colors.heroTopTint
    Surface(
        shape = RoundedCornerShape(FinSparkDesign.CardCorner),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(FinSparkDesign.BorderWidth, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier.fillMaxWidth(),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(topTint, Color.Transparent),
                        startY = 0f,
                        endY = 220f,
                    ),
                ),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "本月支出",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    HeroModeToggle(
                        selectedMode = heroMode,
                        onSelectMode = onHeroModeChange,
                    )
                }

                AnimatedContent(
                    targetState = heroMode,
                    transitionSpec = {
                        fadeIn(tween(180)) togetherWith fadeOut(tween(140))
                    },
                    label = "home_hero_mode",
                ) { mode ->
                    when (mode) {
                        HomeHeroDisplayMode.DONUT -> DonutHeroContent(
                            totalExpenseCents = totalExpenseCents,
                            dailyExpenseCents = dailyExpenseCents,
                            fixedExpenseCents = fixedExpenseCents,
                            totalIncomeCents = totalIncomeCents,
                            balanceCents = balanceCents,
                            heroSummary = heroSummary,
                        )
                        HomeHeroDisplayMode.HEATMAP -> HeatmapHeroContent(
                            yearMonth = yearMonth,
                            today = today,
                            totalExpenseCents = totalExpenseCents,
                            fixedExpenseCents = fixedExpenseCents,
                            totalIncomeCents = totalIncomeCents,
                            balanceCents = balanceCents,
                            heroSummary = heroSummary,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun HeroModeToggle(
    selectedMode: HomeHeroDisplayMode,
    onSelectMode: (HomeHeroDisplayMode) -> Unit,
) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceVariant,
    ) {
        Row(
            modifier = Modifier.padding(2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            HeroModePill(
                icon = Icons.Rounded.DonutLarge,
                label = "彩环",
                selected = selectedMode == HomeHeroDisplayMode.DONUT,
                onClick = { onSelectMode(HomeHeroDisplayMode.DONUT) },
            )
            HeroModePill(
                icon = Icons.Rounded.GridView,
                label = "热力",
                selected = selectedMode == HomeHeroDisplayMode.HEATMAP,
                onClick = { onSelectMode(HomeHeroDisplayMode.HEATMAP) },
            )
        }
    }
}

@Composable
private fun HeroModePill(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        shape = CircleShape,
        color = if (selected) MaterialTheme.colorScheme.surface else Color.Transparent,
        shadowElevation = if (selected) 1.dp else 0.dp,
        modifier = Modifier
            .clip(CircleShape)
            .selectable(
                selected = selected,
                role = Role.Tab,
                onClick = onClick,
            ),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(13.dp),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun DonutHeroContent(
    totalExpenseCents: Long,
    dailyExpenseCents: Long,
    fixedExpenseCents: Long,
    totalIncomeCents: Long,
    balanceCents: Long,
    heroSummary: HomeHeroSummary,
) {
    val isDark = FinSparkDesign.colors.isDark
    val emptyTrack = MaterialTheme.colorScheme.surfaceVariant
    val slices = heroSummary.topCategorySlices

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = LedgerCurrency.formatCentsGrouped(totalExpenseCents),
                    style = MaterialTheme.typography.headlineMedium.tabularNums(),
                    fontWeight = FontWeight.Bold,
                    color = FinSparkDesign.colors.expense,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (fixedExpenseCents > 0L) {
                    Text(
                        text = "日常 ${LedgerCurrency.formatCentsGrouped(dailyExpenseCents)} · 固定 ${LedgerCurrency.formatCentsGrouped(fixedExpenseCents)}",
                        style = MaterialTheme.typography.labelSmall.tabularNums(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "本月收入",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = "+${LedgerCurrency.formatCentsGrouped(totalIncomeCents)}",
                            style = MaterialTheme.typography.labelMedium.tabularNums(),
                            fontWeight = FontWeight.SemiBold,
                            color = FinSparkDesign.colors.income,
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "本月结余",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = LedgerCurrency.formatCentsGrouped(balanceCents),
                            style = MaterialTheme.typography.labelMedium.tabularNums(),
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }

            Box(
                modifier = Modifier.size(96.dp),
                contentAlignment = Alignment.Center,
            ) {
                Canvas(modifier = Modifier.size(96.dp)) {
                    val strokePx = 11.dp.toPx()
                    val inset = strokePx / 2f
                    val arcSize = Size(size.width - strokePx, size.height - strokePx)
                    val topLeft = Offset(inset, inset)
                    val stroke = Stroke(width = strokePx, cap = StrokeCap.Butt)

                    if (slices.isEmpty() || totalExpenseCents <= 0L) {
                        drawArc(
                            color = emptyTrack,
                            startAngle = 0f,
                            sweepAngle = 360f,
                            useCenter = false,
                            topLeft = topLeft,
                            size = arcSize,
                            style = stroke,
                        )
                    } else {
                        drawArc(
                            color = emptyTrack.copy(alpha = 0.55f),
                            startAngle = 0f,
                            sweepAngle = 360f,
                            useCenter = false,
                            topLeft = topLeft,
                            size = arcSize,
                            style = stroke,
                        )
                        val gapDegrees = if (slices.size > 1) 4f else 0f
                        val usableDegrees = (360f - gapDegrees * slices.size).coerceAtLeast(1f)
                        val totalSliceAmount = slices.sumOf { it.amountCents }.coerceAtLeast(1L)
                        val minSweep = if (slices.size > 1) 10f else 0f
                        val rawSweeps = slices.map { slice ->
                            ((slice.amountCents.toDouble() / totalSliceAmount.toDouble()) * usableDegrees.toDouble())
                                .toFloat()
                        }
                        val adjustedSweeps = if (minSweep > 0f && rawSweeps.any { it in 0.001f..minSweep }) {
                            val smallIndices = rawSweeps.indices.filter { rawSweeps[it] in 0.001f..minSweep }
                            val reserved = smallIndices.size * minSweep
                            val largeSum = rawSweeps.indices
                                .filterNot { it in smallIndices }
                                .sumOf { rawSweeps[it].toDouble() }
                                .toFloat()
                            val remaining = (usableDegrees - reserved).coerceAtLeast(0f)
                            rawSweeps.mapIndexed { idx, raw ->
                                when {
                                    raw <= 0f -> 0f
                                    idx in smallIndices -> minSweep
                                    largeSum > 0f -> (raw / largeSum) * remaining
                                    else -> 0f
                                }
                            }
                        } else {
                            rawSweeps
                        }
                        var startAngle = -90f
                        slices.forEachIndexed { index, slice ->
                            val sweep = adjustedSweeps[index]
                            val segColor = CategoryColorPalette.styleFor(
                                iconKey = slice.iconKey,
                                type = TransactionType.EXPENSE,
                                isDark = isDark,
                                colorArgb = slice.colorArgb,
                                categoryName = slice.name,
                            ).accentColor
                            if (sweep > 0f) {
                                drawArc(
                                    color = segColor,
                                    startAngle = startAngle,
                                    sweepAngle = sweep,
                                    useCenter = false,
                                    topLeft = topLeft,
                                    size = arcSize,
                                    style = stroke,
                                )
                            }
                            startAngle += sweep + gapDegrees
                        }
                    }
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = "${heroSummary.expenseTransactionCount}笔",
                        style = MaterialTheme.typography.titleSmall.tabularNums(),
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = "支出",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        HorizontalDivider(
            thickness = FinSparkDesign.BorderWidth,
            color = MaterialTheme.colorScheme.outlineVariant,
        )

        if (slices.isEmpty()) {
            Text(
                text = "记一笔支出后，这里将展示本月分类构成",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                slices.chunked(2).forEach { pair ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        pair.forEach { slice ->
                            val dotColor = CategoryColorPalette.styleFor(
                                iconKey = slice.iconKey,
                                type = TransactionType.EXPENSE,
                                isDark = isDark,
                                colorArgb = slice.colorArgb,
                                categoryName = slice.name,
                            ).accentColor
                            val pctText = if (slice.sharePermille in 1..9) "<1%" else "${slice.sharePermille / 10}%"
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(8.dp)
                                            .clip(CircleShape)
                                            .background(dotColor),
                                    )
                                    Text(
                                        text = slice.name,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Text(
                                    text = pctText,
                                    style = MaterialTheme.typography.labelMedium.tabularNums(),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        if (pair.size == 1) {
                            Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HeatmapHeroContent(
    yearMonth: YearMonth,
    today: LocalDate,
    totalExpenseCents: Long,
    fixedExpenseCents: Long,
    totalIncomeCents: Long,
    balanceCents: Long,
    heroSummary: HomeHeroSummary,
) {
    val currentMonth = YearMonth.from(today)
    val daysInMonth = yearMonth.lengthOfMonth()
    val firstDayOffset = yearMonth.atDay(1).dayOfWeek.value - 1 // Mon=0 .. Sun=6
    val heatmapLevels = FinSparkDesign.colors.heatmapLevels

    val defaultSelectedDay = remember(yearMonth, heroSummary.peakExpenseDay, today) {
        heroSummary.peakExpenseDay
            ?: if (yearMonth == currentMonth) today.dayOfMonth else 1
    }
    var selectedDay by remember(yearMonth, heroSummary.peakExpenseDay) {
        mutableIntStateOf(defaultSelectedDay)
    }

    val safeSelectedDay = selectedDay.coerceIn(1, daysInMonth)
    val selectedAmount = heroSummary.dailyExpenseCentsByDay[safeSelectedDay] ?: 0L
    val isSelectedFuture = yearMonth > currentMonth ||
        (yearMonth == currentMonth && safeSelectedDay > today.dayOfMonth)
    val selectedReadout = if (isSelectedFuture) {
        "${yearMonth.monthValue}/$safeSelectedDay 未到"
    } else if (selectedAmount > 0L) {
        "${yearMonth.monthValue}/$safeSelectedDay · ${LedgerCurrency.formatCentsGrouped(selectedAmount)}"
    } else {
        "${yearMonth.monthValue}/$safeSelectedDay · 无支出"
    }

    val totalCells = firstDayOffset + daysInMonth
    val weekRows = (totalCells + 6) / 7

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = LedgerCurrency.formatCentsGrouped(totalExpenseCents),
                    style = MaterialTheme.typography.headlineMedium.tabularNums(),
                    fontWeight = FontWeight.Bold,
                    color = FinSparkDesign.colors.expense,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (fixedExpenseCents > 0L) {
                    Text(
                        text = "热力不含固定 ${LedgerCurrency.formatCentsGrouped(fixedExpenseCents)}",
                        style = MaterialTheme.typography.labelSmall.tabularNums(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Column(horizontalAlignment = Alignment.End) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primaryContainer,
                ) {
                    Text(
                        text = if (heroSummary.elapsedDaysInMonth > 0) {
                            "记账 ${heroSummary.activeExpenseDays}/${heroSummary.elapsedDaysInMonth} 天"
                        } else {
                            "未开始"
                        },
                        style = MaterialTheme.typography.labelSmall.tabularNums(),
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                    )
                }
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = selectedReadout,
                    style = MaterialTheme.typography.labelSmall.tabularNums(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        // Calendar heatmap well
        Surface(
            shape = RoundedCornerShape(FinSparkDesign.ControlCorner),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    WEEKDAY_HEADERS.forEach { label ->
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                for (week in 0 until weekRows) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        for (dow in 0 until 7) {
                            val cellIndex = week * 7 + dow
                            val day = cellIndex - firstDayOffset + 1
                            if (day in 1..daysInMonth) {
                                val isFuture = yearMonth > currentMonth ||
                                    (yearMonth == currentMonth && day > today.dayOfMonth)
                                val level = (heroSummary.heatmapLevelByDay[day] ?: 0)
                                    .coerceIn(0, heatmapLevels.lastIndex)
                                val isSelected = day == safeSelectedDay
                                val bgColor = if (isFuture) Color.Transparent else heatmapLevels[level]
                                val borderColor = when {
                                    isSelected -> MaterialTheme.colorScheme.onSurface
                                    isFuture -> MaterialTheme.colorScheme.outlineVariant
                                    else -> Color.Transparent
                                }
                                val dayAmount = heroSummary.dailyExpenseCentsByDay[day] ?: 0L
                                val cellDescription = when {
                                    isFuture -> "${yearMonth.monthValue}月${day}日 未到"
                                    dayAmount > 0L -> "${yearMonth.monthValue}月${day}日 支出 ${LedgerCurrency.formatCentsGrouped(dayAmount)}"
                                    else -> "${yearMonth.monthValue}月${day}日 无支出"
                                }
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .aspectRatio(1.45f)
                                        .alpha(if (isFuture) 0.5f else 1f)
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(bgColor)
                                        .border(
                                            width = if (isSelected) 1.8.dp else 1.dp,
                                            color = borderColor,
                                            shape = RoundedCornerShape(4.dp),
                                        )
                                        .semantics {
                                            contentDescription = cellDescription
                                            selected = isSelected
                                        }
                                        .clickable { selectedDay = day },
                                )
                            } else {
                                Spacer(modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "日均 ${LedgerCurrency.formatCentsGrouped(heroSummary.dailyAverageExpenseCents)}",
                        style = MaterialTheme.typography.labelSmall.tabularNums(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Text(
                            text = "少",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        heatmapLevels.forEach { color ->
                            Box(
                                modifier = Modifier
                                    .size(9.dp)
                                    .clip(RoundedCornerShape(2.dp))
                                    .background(color),
                            )
                        }
                        Text(
                            text = "多",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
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
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "收入",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = "+${LedgerCurrency.formatCentsGrouped(totalIncomeCents)}",
                    style = MaterialTheme.typography.labelMedium.tabularNums(),
                    fontWeight = FontWeight.SemiBold,
                    color = FinSparkDesign.colors.income,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "结余",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = LedgerCurrency.formatCentsGrouped(balanceCents),
                    style = MaterialTheme.typography.labelMedium.tabularNums(),
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
    }
}
