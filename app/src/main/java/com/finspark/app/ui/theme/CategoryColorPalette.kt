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

@Immutable
data class CategoryColorSwatch(
    val key: String,
    val label: String,
    val argb: Long,
    val light: CategoryVisualStyle,
    val dark: CategoryVisualStyle,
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

    // 2. Sea-Mist Blue — transport, travel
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

    // 3. Berry Rose — shopping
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

    // 6. Pine Teal — housing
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

    // 7. Warm Amber Gold — daily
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

    // 8. Cobalt — digital, software
    private val LightCobalt = CategoryVisualStyle(
        containerColor = Color(0xFFDCE3FE),
        borderColor = Color(0xFFA6B8FB),
        iconColor = Color(0xFF364FC7),
        accentColor = Color(0xFF4C6EF5),
    )
    private val DarkCobalt = CategoryVisualStyle(
        containerColor = Color(0xFF1C254F),
        borderColor = Color(0xFF2E3D7A),
        iconColor = Color(0xFF91A7FF),
        accentColor = Color(0xFF748FFC),
    )

    // 9. Orchid — social, subscription, software/service fallback
    private val LightOrchid = CategoryVisualStyle(
        containerColor = Color(0xFFF3D8FA),
        borderColor = Color(0xFFDDA4EC),
        iconColor = Color(0xFF8E24AA),
        accentColor = Color(0xFFA832C9),
    )
    private val DarkOrchid = CategoryVisualStyle(
        containerColor = Color(0xFF3A1C46),
        borderColor = Color(0xFF5D2E70),
        iconColor = Color(0xFFE299F8),
        accentColor = Color(0xFFCE75EE),
    )

    // 10. Coral — medical
    private val LightCoral = CategoryVisualStyle(
        containerColor = Color(0xFFFDDAD8),
        borderColor = Color(0xFFF5A49F),
        iconColor = Color(0xFFC8322B),
        accentColor = Color(0xFFE04840),
    )
    private val DarkCoral = CategoryVisualStyle(
        containerColor = Color(0xFF451A19),
        borderColor = Color(0xFF6E2C2A),
        iconColor = Color(0xFFFF948E),
        accentColor = Color(0xFFF26D66),
    )

    // 11. Lime — pets, fitness
    private val LightLime = CategoryVisualStyle(
        containerColor = Color(0xFFDCF4CC),
        borderColor = Color(0xFFA4DF82),
        iconColor = Color(0xFF3F7D1E),
        accentColor = Color(0xFF529D28),
    )
    private val DarkLime = CategoryVisualStyle(
        containerColor = Color(0xFF1F3914),
        borderColor = Color(0xFF345E21),
        iconColor = Color(0xFF8FE063),
        accentColor = Color(0xFF72CC44),
    )

    // 12. Clean Slate — other_expense and fallback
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

    /**
     * 12 curated swatches whose ARGB keys intentionally have zero overlap with legacy
     * PresetCategories ARGB values so existing built-in categories keep icon-key routing.
     */
    val SWATCHES: List<CategoryColorSwatch> = listOf(
        CategoryColorSwatch("orange", "暖橙", 0xFFE56A2B, LightOrange, DarkOrange),
        CategoryColorSwatch("blue", "海蓝", 0xFF2C75D6, LightBlue, DarkBlue),
        CategoryColorSwatch("rose", "莓红", 0xFFDA4374, LightRose, DarkRose),
        CategoryColorSwatch("indigo", "靛紫", 0xFF734ED6, LightIndigo, DarkIndigo),
        CategoryColorSwatch("emerald", "翡翠", 0xFF0B9A66, LightEmerald, DarkEmerald),
        CategoryColorSwatch("teal", "松青", 0xFF128D97, LightTeal, DarkTeal),
        CategoryColorSwatch("amber", "琥珀", 0xFFD48212, LightAmber, DarkAmber),
        CategoryColorSwatch("cobalt", "钴蓝", 0xFF4C6EF5, LightCobalt, DarkCobalt),
        CategoryColorSwatch("orchid", "丁香", 0xFFA832C9, LightOrchid, DarkOrchid),
        CategoryColorSwatch("coral", "珊瑚", 0xFFE04840, LightCoral, DarkCoral),
        CategoryColorSwatch("lime", "青柠", 0xFF529D28, LightLime, DarkLime),
        CategoryColorSwatch("slate", "石板", 0xFF52637A, LightSlate, DarkSlate),
    )

    private val swatchByArgb: Map<Long, CategoryColorSwatch> = SWATCHES.associateBy { it.argb }
    private val swatchByKey: Map<String, CategoryColorSwatch> = SWATCHES.associateBy { it.key }
    private val fallbackCustomSwatches: List<CategoryColorSwatch> = listOf(
        swatchByKey.getValue("cobalt"),
        swatchByKey.getValue("orchid"),
        swatchByKey.getValue("lime"),
        swatchByKey.getValue("coral"),
    )
    private val serviceKeywords = listOf(
        "软件", "服务", "订阅", "会员", "云", "ai", "saas", "app", "网络", "宽带",
    )

    private fun resolveSwatch(
        iconKey: String,
        type: TransactionType,
        colorArgb: Long?,
        categoryName: String?,
    ): CategoryColorSwatch {
        if (colorArgb != null) {
            swatchByArgb[colorArgb]?.let { return it }
        }
        if (iconKey == "other_expense" && !categoryName.isNullOrBlank()) {
            val normalized = categoryName.trim()
            if (normalized != "其他") {
                val lower = normalized.lowercase()
                if (serviceKeywords.any { lower.contains(it) }) {
                    return swatchByKey.getValue("orchid")
                }
                return fallbackCustomSwatches[Math.floorMod(normalized.hashCode(), fallbackCustomSwatches.size)]
            }
        }
        val key = when (iconKey) {
            "food", "coffee" -> "orange"
            "transport", "travel" -> "blue"
            "shopping" -> "rose"
            "social", "subscription" -> "orchid"
            "entertainment", "study" -> "indigo"
            "salary", "bonus", "investment", "other_income" -> "emerald"
            "housing" -> "teal"
            "medical" -> "coral"
            "daily" -> "amber"
            "pets", "fitness" -> "lime"
            "digital", "software" -> "cobalt"
            "other_expense" -> "slate"
            else -> if (type == TransactionType.INCOME) "emerald" else "slate"
        }
        return swatchByKey.getValue(key)
    }

    fun styleFor(
        iconKey: String,
        type: TransactionType = TransactionType.EXPENSE,
        isDark: Boolean,
        colorArgb: Long? = null,
        categoryName: String? = null,
    ): CategoryVisualStyle {
        val swatch = resolveSwatch(
            iconKey = iconKey,
            type = type,
            colorArgb = colorArgb,
            categoryName = categoryName,
        )
        return if (isDark) swatch.dark else swatch.light
    }

    fun resolvedSwatchArgb(
        iconKey: String,
        type: TransactionType,
        colorArgb: Long? = null,
        categoryName: String? = null,
    ): Long = resolveSwatch(
        iconKey = iconKey,
        type = type,
        colorArgb = colorArgb,
        categoryName = categoryName,
    ).argb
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
    colorArgb: Long? = null,
    categoryName: String? = null,
    modifier: Modifier = Modifier,
) {
    val isDark = FinSparkDesign.colors.isDark
    val style = CategoryColorPalette.styleFor(
        iconKey = iconKey,
        type = type,
        isDark = isDark,
        colorArgb = colorArgb,
        categoryName = categoryName,
    )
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
