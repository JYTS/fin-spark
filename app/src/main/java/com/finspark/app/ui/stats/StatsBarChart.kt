package com.finspark.app.ui.stats

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.finspark.app.domain.calculator.StatsAxisScale
import com.finspark.app.domain.calculator.StatsPeriodCalculator
import com.finspark.app.domain.calculator.StatsPeriodMode
import com.finspark.app.domain.calculator.StatsReport
import com.finspark.app.domain.calculator.StatsViewMode
import com.finspark.app.domain.model.Category
import com.finspark.app.ui.theme.tabularNums

/**
 * Curated soft mineral financial palette aligned with docs/DESIGN.md Emerald Crisp theme.
 * Avoids harsh saturated primaries while providing clear visual distinction across categories
 * and high warm-vs-cool contrast in Income/Expense dual-bar comparison mode.
 */
object StatsChartPalette {
    private val lightCategoryColors = listOf(
        Color(0xFF0F766E), // Deep Emerald Teal
        Color(0xFF3B82A6), // Sea-Mist Slate Blue
        Color(0xFFD47A3E), // Warm Terracotta Amber
        Color(0xFF4D8B6F), // Botanical Sage
        Color(0xFF6D68B8), // Muted Indigo Violet
        Color(0xFFC95B72), // Soft Rose Clay
        Color(0xFF2A8B9C), // Deep Turquoise
        Color(0xFF647D79), // Cool Stone Slate
    )

    private val darkCategoryColors = listOf(
        Color(0xFF2DD4BF),
        Color(0xFF60A8CC),
        Color(0xFFEE9B62),
        Color(0xFF6EB895),
        Color(0xFF9893E0),
        Color(0xFFE88499),
        Color(0xFF52B8C9),
        Color(0xFF90AAA5),
    )

    fun categoryColor(category: Category, isDark: Boolean): Color {
        val palette = if (isDark) darkCategoryColors else lightCategoryColors
        val seed = (category.sortOrder.coerceAtLeast(0) + category.id.toInt().coerceAtLeast(0))
        return palette[Math.floorMod(seed, palette.size)]
    }

    fun compareIncomeBrush(isDark: Boolean): Brush = Brush.verticalGradient(
        colors = if (isDark) {
            listOf(Color(0xFF34D399), Color(0xFF059669))
        } else {
            listOf(Color(0xFF10B981), Color(0xFF059669))
        },
    )

    fun compareExpenseBrush(isDark: Boolean): Brush = Brush.verticalGradient(
        colors = if (isDark) {
            listOf(Color(0xFFF59876), Color(0xFFDF6B49))
        } else {
            listOf(Color(0xFFF07C56), Color(0xFFD65736))
        },
    )

    fun compareExpenseSolid(isDark: Boolean): Color =
        if (isDark) Color(0xFFF59876) else Color(0xFFD65736)

    fun compareIncomeSolid(isDark: Boolean): Color =
        if (isDark) Color(0xFF34D399) else Color(0xFF059669)

    fun singleBarBrush(
        valueCents: Long,
        maxCents: Long,
        isIncome: Boolean,
        isSelected: Boolean,
        isDark: Boolean,
    ): Brush {
        if (isIncome) {
            return compareIncomeBrush(isDark)
        }
        if (isSelected) {
            return Brush.verticalGradient(
                colors = if (isDark) {
                    listOf(Color(0xFF5EEAD4), Color(0xFF0D9488))
                } else {
                    listOf(Color(0xFF14B8A6), Color(0xFF0F766E))
                },
            )
        }
        val ratio = if (maxCents > 0L) valueCents.toFloat() / maxCents.toFloat() else 0f
        return when {
            ratio >= 0.85f -> Brush.verticalGradient(
                colors = if (isDark) {
                    listOf(Color(0xFFF4A971), Color(0xFFD97B42))
                } else {
                    listOf(Color(0xFFE88D4F), Color(0xFFC86A32))
                },
            )
            ratio >= 0.48f -> Brush.verticalGradient(
                colors = if (isDark) {
                    listOf(Color(0xFF2DD4BF), Color(0xFF0D9488))
                } else {
                    listOf(Color(0xFF14B8A6), Color(0xFF0F766E))
                },
            )
            else -> Brush.verticalGradient(
                colors = if (isDark) {
                    listOf(Color(0xFF67C5D6), Color(0xFF3B99AE))
                } else {
                    listOf(Color(0xFF5BB5C7), Color(0xFF368BA0))
                },
            )
        }
    }

    fun tierHighDot(isDark: Boolean): Color = if (isDark) Color(0xFFF4A971) else Color(0xFFD97B42)
    fun tierMidDot(isDark: Boolean): Color = if (isDark) Color(0xFF2DD4BF) else Color(0xFF0F766E)
    fun tierLowDot(isDark: Boolean): Color = if (isDark) Color(0xFF67C5D6) else Color(0xFF368BA0)
}

@Composable
fun StatsBarChart(
    report: StatsReport,
    categoryById: Map<Long, Category>,
    onSelectBucket: (Int) -> Unit,
    modifier: Modifier = Modifier,
    isLandscape: Boolean = false,
    chartHeight: Dp = 212.dp,
) {
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val gridColor = MaterialTheme.colorScheme.outlineVariant
    val labelMuted = MaterialTheme.colorScheme.onSurfaceVariant
    val primaryColor = MaterialTheme.colorScheme.primary
    val primaryContainer = MaterialTheme.colorScheme.primaryContainer
    val surfaceVariant = MaterialTheme.colorScheme.surfaceVariant
    val onSurface = MaterialTheme.colorScheme.onSurface

    val axisScale: StatsAxisScale = report.axisScale
    val yMax = axisScale.maxCents.coerceAtLeast(1L)
    val ticksTopDown = remember(axisScale) { axisScale.ticksCents.reversed() }

    val points = report.trendPoints
    val selectedIdx = report.selectedBucketIndex
    val hasSelection = selectedIdx != null
    val isCompare = report.viewMode == StatsViewMode.COMPARE
    val isIncome = report.viewMode == StatsViewMode.INCOME
    val isStacked = report.isStackedCategories
    val orderedSelectedIds = remember(report.selectedCategoryIds, categoryById) {
        report.selectedCategoryIds.sortedWith(
            compareBy<Long> { categoryById[it]?.sortOrder ?: Int.MAX_VALUE }.thenBy { it },
        )
    }
    val maxSingleCents = remember(points) { points.maxOfOrNull { it.activeAmountCents } ?: 0L }
    val peakIdx = remember(points, maxSingleCents) {
        if (maxSingleCents > 0L) points.indexOfFirst { it.activeAmountCents == maxSingleCents } else -1
    }

    val barShape = RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp)
    val topLabelHeadroom = 18.dp
    val xLabelHeight = 22.dp

    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Bottom,
    ) {
        // Y-axis dynamic reference ticks aligned precisely with dashed grid lines
        Column(
            modifier = Modifier
                .width(44.dp)
                .then(if (isLandscape) Modifier.fillMaxHeight() else Modifier.height(chartHeight + xLabelHeight))
                .padding(top = topLabelHeadroom - 6.dp, end = 6.dp, bottom = xLabelHeight),
            verticalArrangement = Arrangement.SpaceBetween,
            horizontalAlignment = Alignment.End,
        ) {
            ticksTopDown.forEach { tickCents ->
                Text(
                    text = StatsPeriodCalculator.formatCompactAxisCents(tickCents),
                    style = MaterialTheme.typography.labelSmall.tabularNums().copy(fontSize = 10.sp),
                    color = labelMuted,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }

        // Plot + X-axis
        Column(
            modifier = Modifier
                .weight(1f)
                .then(if (isLandscape) Modifier.fillMaxHeight() else Modifier),
        ) {
            val density = LocalDensity.current
            var landscapeMaxHeight by remember { mutableStateOf(chartHeight) }
            val dashEffect = remember { PathEffect.dashPathEffect(floatArrayOf(10f, 8f), 0f) }
            val effectiveMaxHeight = if (isLandscape) landscapeMaxHeight else chartHeight
            val gridHeight = (effectiveMaxHeight - topLabelHeadroom).coerceAtLeast(48.dp)

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(
                        if (isLandscape) {
                            Modifier
                                .weight(1f)
                                .onSizeChanged { size ->
                                    val measured = with(density) { size.height.toDp() }
                                    if (measured > 0.dp && measured != landscapeMaxHeight) {
                                        landscapeMaxHeight = measured
                                    }
                                }
                        } else {
                            Modifier.height(chartHeight)
                        },
                    ),
            ) {
                // Horizontal dashed reference lines + solid zero baseline
                Canvas(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(top = topLabelHeadroom),
                ) {
                    val lineCount = ticksTopDown.size
                    if (lineCount >= 2) {
                        for (i in 0 until lineCount) {
                            val y = size.height * (i.toFloat() / (lineCount - 1).toFloat())
                            val isBottom = i == lineCount - 1
                            drawLine(
                                color = gridColor,
                                start = Offset(0f, y),
                                end = Offset(size.width, y),
                                strokeWidth = if (isBottom) 1.5f else 1f,
                                pathEffect = if (isBottom) null else dashEffect,
                            )
                        }
                    }
                }

                // Interactive column slots (exact pixel height aligned to gridHeight)
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(if (report.mode == StatsPeriodMode.YEAR) 2.dp else 4.dp),
                    verticalAlignment = Alignment.Bottom,
                ) {
                    val singleBarWidth = when {
                        isLandscape && report.mode == StatsPeriodMode.YEAR -> 26.dp
                        isLandscape && report.mode == StatsPeriodMode.WEEK -> 44.dp
                        isLandscape -> 58.dp
                        report.mode == StatsPeriodMode.YEAR -> 13.dp
                        report.mode == StatsPeriodMode.WEEK -> 22.dp
                        else -> 36.dp
                    }
                    val comparePairWidth = when {
                        isLandscape && report.mode == StatsPeriodMode.YEAR -> 13.dp
                        isLandscape && report.mode == StatsPeriodMode.WEEK -> 22.dp
                        isLandscape -> 28.dp
                        report.mode == StatsPeriodMode.YEAR -> 7.dp
                        report.mode == StatsPeriodMode.WEEK -> 11.dp
                        else -> 17.dp
                    }

                    points.forEach { bucket ->
                        val isSelected = selectedIdx == bucket.index
                        val barAlpha = if (hasSelection && !isSelected) 0.28f else 1f
                        val interactionSource = remember(bucket.index) { MutableInteractionSource() }

                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .clip(RoundedCornerShape(topStart = 8.dp, topEnd = 8.dp))
                                .background(
                                    if (isCompare && isSelected) primaryContainer.copy(alpha = 0.55f) else Color.Transparent,
                                )
                                .clickable(
                                    interactionSource = interactionSource,
                                    indication = null,
                                ) { onSelectBucket(bucket.index) },
                            contentAlignment = Alignment.BottomCenter,
                        ) {
                            when {
                                isCompare -> {
                                    val incHeight = computeBarHeight(bucket.incomeCents, yMax, gridHeight)
                                    val expHeight = computeBarHeight(bucket.expenseCents, yMax, gridHeight)
                                    Row(
                                        modifier = Modifier
                                            .fillMaxHeight()
                                            .alpha(barAlpha),
                                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                                        verticalAlignment = Alignment.Bottom,
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .width(comparePairWidth)
                                                .height(incHeight)
                                                .clip(barShape)
                                                .background(
                                                    if (bucket.incomeCents > 0L) {
                                                        StatsChartPalette.compareIncomeBrush(isDark)
                                                    } else {
                                                        Brush.verticalGradient(listOf(surfaceVariant, surfaceVariant))
                                                    },
                                                ),
                                        )
                                        Box(
                                            modifier = Modifier
                                                .width(comparePairWidth)
                                                .height(expHeight)
                                                .clip(barShape)
                                                .background(
                                                    if (bucket.expenseCents > 0L) {
                                                        StatsChartPalette.compareExpenseBrush(isDark)
                                                    } else {
                                                        Brush.verticalGradient(listOf(surfaceVariant, surfaceVariant))
                                                    },
                                                ),
                                        )
                                    }
                                }

                                isStacked -> {
                                    val total = bucket.activeAmountCents
                                    val barHeight = computeBarHeight(total, yMax, gridHeight)
                                    val showValue = (isSelected || isLandscape) && total > 0L
                                    Column(
                                        modifier = Modifier.fillMaxHeight(),
                                        verticalArrangement = Arrangement.Bottom,
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                    ) {
                                        if (showValue) {
                                            Text(
                                                text = StatsPeriodCalculator.formatCompactBarValueCents(total),
                                                style = MaterialTheme.typography.labelSmall.tabularNums().copy(fontSize = 9.sp),
                                                fontWeight = FontWeight.SemiBold,
                                                color = if (isSelected) primaryColor else onSurface,
                                                maxLines = 1,
                                                softWrap = false,
                                                overflow = TextOverflow.Clip,
                                            )
                                            Spacer(modifier = Modifier.height(2.dp))
                                        }
                                        val stackedModifier = Modifier
                                            .width(singleBarWidth)
                                            .height(barHeight)
                                            .clip(barShape)
                                            .alpha(barAlpha)
                                            .then(
                                                if (isSelected && total > 0L) {
                                                    Modifier.border(1.5.dp, primaryColor, barShape)
                                                } else {
                                                    Modifier
                                                },
                                            )
                                        if (total <= 0L) {
                                            Box(modifier = stackedModifier.background(surfaceVariant.copy(alpha = 0.5f)))
                                        } else {
                                            val activeSegs = orderedSelectedIds
                                                .mapNotNull { cid ->
                                                    val segVal = bucket.categoryAmountsCents[cid] ?: 0L
                                                    val cat = categoryById[cid]
                                                    if (segVal > 0L && cat != null) cat to segVal else null
                                                }
                                                .reversed()
                                            Column(modifier = stackedModifier) {
                                                activeSegs.forEach { (cat, segVal) ->
                                                    Box(
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            .weight(segVal.toFloat())
                                                            .background(StatsChartPalette.categoryColor(cat, isDark)),
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }

                                else -> {
                                    val amount = bucket.activeAmountCents
                                    val barHeight = computeBarHeight(amount, yMax, gridHeight)
                                    val showValue = (isSelected || isLandscape || bucket.index == peakIdx) && amount > 0L
                                    Column(
                                        modifier = Modifier.fillMaxHeight(),
                                        verticalArrangement = Arrangement.Bottom,
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                    ) {
                                        if (showValue) {
                                            Text(
                                                text = StatsPeriodCalculator.formatCompactBarValueCents(amount),
                                                style = MaterialTheme.typography.labelSmall.tabularNums().copy(fontSize = 9.sp),
                                                fontWeight = FontWeight.Bold,
                                                color = if (isSelected) primaryColor else onSurface,
                                                maxLines = 1,
                                                softWrap = false,
                                                overflow = TextOverflow.Clip,
                                            )
                                            Spacer(modifier = Modifier.height(2.dp))
                                        }
                                        val barModifier = Modifier
                                            .width(singleBarWidth)
                                            .height(barHeight)
                                            .clip(barShape)
                                            .alpha(barAlpha)
                                            .then(
                                                if (isSelected && amount > 0L) {
                                                    Modifier.border(1.5.dp, primaryColor, barShape)
                                                } else {
                                                    Modifier
                                                },
                                            )
                                        Box(
                                            modifier = barModifier.background(
                                                if (amount > 0L) {
                                                    StatsChartPalette.singleBarBrush(
                                                        valueCents = amount,
                                                        maxCents = maxSingleCents,
                                                        isIncome = isIncome,
                                                        isSelected = isSelected,
                                                        isDark = isDark,
                                                    )
                                                } else {
                                                    Brush.verticalGradient(
                                                        listOf(
                                                            surfaceVariant.copy(alpha = 0.55f),
                                                            surfaceVariant.copy(alpha = 0.55f),
                                                        ),
                                                    )
                                                },
                                            ),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // X-axis pure-date labels aligned 1-to-1 with bar columns
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(xLabelHeight)
                    .padding(horizontal = 2.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(if (report.mode == StatsPeriodMode.YEAR) 2.dp else 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                points.forEach { bucket ->
                    val isSelected = selectedIdx == bucket.index
                    val interactionSource = remember("lbl_${bucket.index}") { MutableInteractionSource() }
                    Text(
                        text = bucket.shortLabel,
                        style = MaterialTheme.typography.labelSmall.tabularNums().copy(
                            fontSize = if (report.mode == StatsPeriodMode.YEAR && !isLandscape) 9.sp else 10.sp,
                        ),
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                        color = if (isSelected) primaryColor else labelMuted,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Clip,
                        modifier = Modifier
                            .weight(1f)
                            .clickable(
                                interactionSource = interactionSource,
                                indication = null,
                            ) { onSelectBucket(bucket.index) },
                    )
                }
            }
        }
    }
}

private fun computeBarHeight(valueCents: Long, yMaxCents: Long, gridHeight: Dp): Dp {
    if (valueCents <= 0L || yMaxCents <= 0L) return 3.dp
    val ratio = (valueCents.toFloat() / yMaxCents.toFloat()).coerceIn(0f, 1f)
    return (gridHeight * ratio).coerceAtLeast(6.dp)
}
