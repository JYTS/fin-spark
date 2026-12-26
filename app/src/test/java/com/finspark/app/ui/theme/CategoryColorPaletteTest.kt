package com.finspark.app.ui.theme

import com.finspark.app.domain.model.PresetCategories
import com.finspark.app.domain.model.TransactionType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CategoryColorPaletteTest {

    @Test
    fun swatches_haveUniqueArgbAndNoOverlapWithLegacyPresetCategories() {
        val swatchArgbs = CategoryColorPalette.SWATCHES.map { it.argb }
        assertEquals(12, swatchArgbs.size)
        assertEquals(swatchArgbs.size, swatchArgbs.toSet().size)

        val legacyPresetArgbs = PresetCategories.ALL.map { it.colorArgb }.toSet()
        assertTrue(swatchArgbs.none { it in legacyPresetArgbs })
    }

    @Test
    fun softwareServiceCategory_neverCollidesWithCoreCategories() {
        val softwareColors = listOf("other_expense", "digital", "software", "subscription").map { key ->
            CategoryColorPalette.styleFor(
                iconKey = key,
                type = TransactionType.EXPENSE,
                isDark = false,
                categoryName = "软件服务",
            ).accentColor
        }
        val coreColors = listOf(
            "food" to "餐饮",
            "transport" to "交通",
            "shopping" to "购物",
            "daily" to "日用",
            "entertainment" to "娱乐",
            "housing" to "居住",
            "other_expense" to "其他",
        ).map { (key, name) ->
            CategoryColorPalette.styleFor(
                iconKey = key,
                type = TransactionType.EXPENSE,
                isDark = false,
                categoryName = name,
            ).accentColor
        }.toSet()

        softwareColors.forEach { softwareAccent ->
            assertFalse(
                "Expected software accent $softwareAccent to not collide with core colors $coreColors",
                softwareAccent in coreColors,
            )
        }
    }

    @Test
    fun explicitSwatchColor_overridesIconDefault() {
        val coralSwatch = CategoryColorPalette.SWATCHES.first { it.key == "coral" }
        val resolved = CategoryColorPalette.styleFor(
            iconKey = "software",
            type = TransactionType.EXPENSE,
            isDark = false,
            colorArgb = coralSwatch.argb,
            categoryName = "软件服务",
        )
        assertEquals(coralSwatch.light.accentColor, resolved.accentColor)

        val defaultSoftware = CategoryColorPalette.styleFor(
            iconKey = "software",
            type = TransactionType.EXPENSE,
            isDark = false,
            colorArgb = null,
            categoryName = "软件服务",
        )
        assertNotEquals(coralSwatch.light.accentColor, defaultSoftware.accentColor)
    }
}
