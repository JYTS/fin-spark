package com.finspark.app.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.finspark.app.domain.model.TransactionType

@Immutable
data class CategoryVisualStyle(
    val containerColor: Color,
    val borderColor: Color,
    val iconColor: Color,
    val accentColor: Color,
)

/**
 * Unified Vivid-Soft semantic palette for category icons, Home donut chart,
 * Stats bar/breakdown charts, AI insights, and Settings entry badges.
 */
object CategoryColorPalette {
    // 1. Warm Terracotta Orange — food, coffee
    private val LightOrange = CategoryVisualStyle(
        containerColor = Color(0xFFFDE2CE),
        borderColor = Color(0xFFF6B98E),
        iconColor = Color(0xFFC24B12),
        accentColor = Color(0xFFE56A2B),
    )
    private val DarkOrange = CategoryVisualStyle(
        containerColor = Color(0xFF432414),
        borderColor = Color(0xFF6B3920),
        iconColor = Color(0xFFFFA573),
        accentColor = Color(0xFFF48A52),
    )

    // 2. Sea-Mist Blue — transport, travel, digital
    private val LightBlue = CategoryVisualStyle(
        containerColor = Color(0xFFD4E8FD),
        borderColor = Color(0xFF9BC7F7),
        iconColor = Color(0xFF1854A4),
        accentColor = Color(0xFF2C75D6),
    )
    private val DarkBlue = CategoryVisualStyle(
        containerColor = Color(0xFF142D4A),
        borderColor = Color(0xFF224A75),
        iconColor = Color(0xFF7DC0FF),
        accentColor = Color(0xFF5AA8FA),
    )

    // 3. Berry Rose — shopping, social
    private val LightRose = CategoryVisualStyle(
        containerColor = Color(0xFFFAD6E2),
        borderColor = Color(0xFFF2A4BE),
        iconColor = Color(0xFFB82958),
        accentColor = Color(0xFFDA4374),
    )
    private val DarkRose = CategoryVisualStyle(
        containerColor = Color(0xFF431A2B),
        borderColor = Color(0xFF6E2B46),
        iconColor = Color(0xFFFF8AB1),
        accentColor = Color(0xFFF26E9B),
    )

    // 4. Indigo Violet — entertainment, study
    private val LightIndigo = CategoryVisualStyle(
        containerColor = Color(0xFFE3DAFC),
        borderColor = Color(0xFFBFAEF7),
        iconColor = Color(0xFF5A39B8),
        accentColor = Color(0xFF734ED6),
    )
    private val DarkIndigo = CategoryVisualStyle(
        containerColor = Color(0xFF2B1F4D),
        borderColor = Color(0xFF45327A),
        iconColor = Color(0xFFB7A2FF),
        accentColor = Color(0xFF9E84F7),
    )

    // 5. Emerald Green — salary, bonus, investment, other_income
    private val LightEmerald = CategoryVisualStyle(
        containerColor = Color(0xFFCCF2E2),
        borderColor = Color(0xFF8ADCC0),
        iconColor = Color(0xFF077A50),
        accentColor = Color(0xFF0B9A66),
    )
    private val DarkEmerald = CategoryVisualStyle(
        containerColor = Color(0xFF103B2C),
        borderColor = Color(0xFF1B5E46),
        iconColor = Color(0xFF4BE5AC),
        accentColor = Color(0xFF34D399),
    )

    // 6. Pine Teal — housing, medical
    private val LightTeal = CategoryVisualStyle(
        containerColor = Color(0xFFCEEEF0),
        borderColor = Color(0xFF8CD3D8),
        iconColor = Color(0xFF0B6B73),
        accentColor = Color(0xFF128D97),
    )
    private val DarkTeal = CategoryVisualStyle(
        containerColor = Color(0xFF10373B),
        borderColor = Color(0xFF1D5B61),
        iconColor = Color(0xFF5CE0EA),
        accentColor = Color(0xFF38C5D1),
    )

    // 7. Warm Amber Gold — daily, pets, fitness
    private val LightAmber = CategoryVisualStyle(
        containerColor = Color(0xFFFDECC8),
        borderColor = Color(0xFFF2CE7E),
        iconColor = Color(0xFFA66208),
        accentColor = Color(0xFFD48212),
    )
    private val DarkAmber = CategoryVisualStyle(
        containerColor = Color(0xFF3D2C0F),
        borderColor = Color(0xFF644718),
        iconColor = Color(0xFFF9C563),
        accentColor = Color(0xFFEBAC3B),
    )

    // 8. Clean Slate — other_expense and fallback
    private val LightSlate = CategoryVisualStyle(
        containerColor = Color(0xFFE2E8F0),
        borderColor = Color(0xFFCBD5E1),
        iconColor = Color(0xFF475569),
        accentColor = Color(0xFF64748B),
    )
    private val DarkSlate = CategoryVisualStyle(
        containerColor = Color(0xFF242D38),
        borderColor = Color(0xFF3A4656),
        iconColor = Color(0xFF94A3B8),
        accentColor = Color(0xFF94A3B8),
    )

    fun styleFor(
        iconKey: String,
        type: TransactionType = TransactionType.EXPENSE,
        isDark: Boolean,
    ): CategoryVisualStyle = when (iconKey) {
        "food", "coffee" -> if (isDark) DarkOrange else LightOrange
        "transport", "travel", "digital" -> if (isDark) DarkBlue else LightBlue
        "shopping", "social" -> if (isDark) DarkRose else LightRose
        "entertainment", "study" -> if (isDark) DarkIndigo else LightIndigo
        "salary", "bonus", "investment", "other_income" -> if (isDark) DarkEmerald else LightEmerald
        "housing", "medical" -> if (isDark) DarkTeal else LightTeal
        "daily", "pets", "fitness" -> if (isDark) DarkAmber else LightAmber
        "other_expense" -> if (isDark) DarkSlate else LightSlate
        else -> when (type) {
            TransactionType.INCOME -> if (isDark) DarkEmerald else LightEmerald
            TransactionType.EXPENSE -> if (isDark) DarkSlate else LightSlate
        }
    }
}

@Composable
fun CategoryIconBadge(
    iconKey: String,
    type: TransactionType = TransactionType.EXPENSE,
    contentDescription: String? = null,
    size: Dp = 38.dp,
    iconSize: Dp = 20.dp,
    selected: Boolean = false,
    muted: Boolean = false,
    overrideIcon: ImageVector? = null,
    modifier: Modifier = Modifier,
) {
    val isDark = FinSparkDesign.colors.isDark
    val style = CategoryColorPalette.styleFor(iconKey = iconKey, type = type, isDark = isDark)
    val bgColor = if (muted) MaterialTheme.colorScheme.surfaceVariant else style.containerColor
    val borderColor = when {
        muted -> MaterialTheme.colorScheme.outlineVariant
        selected -> MaterialTheme.colorScheme.primary
        else -> style.borderColor
    }
    val borderWidth = if (selected) 2.dp else FinSparkDesign.BorderWidth
    val tintColor = if (muted) MaterialTheme.colorScheme.onSurfaceVariant else style.iconColor

    Box(
        modifier = modifier
            .size(size)
            .alpha(if (muted) 0.72f else 1f)
            .clip(CircleShape)
            .background(bgColor)
            .border(width = borderWidth, color = borderColor, shape = CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = overrideIcon ?: CategoryIconMapper.iconFor(iconKey),
            contentDescription = contentDescription,
            tint = tintColor,
            modifier = Modifier.size(iconSize),
        )
    }
}
