package com.finspark.app.ui.theme

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.automirrored.rounded.TrendingUp
import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.material.icons.rounded.CardGiftcard
import androidx.compose.material.icons.rounded.Category
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.Coffee
import androidx.compose.material.icons.rounded.DirectionsSubway
import androidx.compose.material.icons.rounded.EmojiEvents
import androidx.compose.material.icons.rounded.FitnessCenter
import androidx.compose.material.icons.rounded.Flight
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.LocalMall
import androidx.compose.material.icons.rounded.MedicalServices
import androidx.compose.material.icons.rounded.Pets
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Restaurant
import androidx.compose.material.icons.rounded.ShoppingBag
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material.icons.rounded.Subscriptions
import androidx.compose.material.icons.rounded.Work
import androidx.compose.ui.graphics.vector.ImageVector

data class CategoryIconOption(
    val key: String,
    val label: String,
    val icon: ImageVector,
)

object CategoryIconMapper {
    val ALL_OPTIONS: List<CategoryIconOption> = listOf(
        CategoryIconOption("food", "餐饮", Icons.Rounded.Restaurant),
        CategoryIconOption("transport", "交通", Icons.Rounded.DirectionsSubway),
        CategoryIconOption("shopping", "购物", Icons.Rounded.ShoppingBag),
        CategoryIconOption("daily", "日用", Icons.Rounded.LocalMall),
        CategoryIconOption("entertainment", "娱乐", Icons.Rounded.SportsEsports),
        CategoryIconOption("housing", "居住", Icons.Rounded.Home),
        CategoryIconOption("medical", "医疗", Icons.Rounded.MedicalServices),
        CategoryIconOption("social", "社交", Icons.Rounded.CardGiftcard),
        CategoryIconOption("other_expense", "通用", Icons.Rounded.Category),
        CategoryIconOption("salary", "工资", Icons.Rounded.Work),
        CategoryIconOption("bonus", "奖金", Icons.Rounded.EmojiEvents),
        CategoryIconOption("investment", "理财", Icons.AutoMirrored.Rounded.TrendingUp),
        CategoryIconOption("other_income", "钱包", Icons.Rounded.AccountBalanceWallet),
        CategoryIconOption("coffee", "饮品", Icons.Rounded.Coffee),
        CategoryIconOption("pets", "宠物", Icons.Rounded.Pets),
        CategoryIconOption("digital", "数码", Icons.Rounded.PhoneAndroid),
        CategoryIconOption("fitness", "运动", Icons.Rounded.FitnessCenter),
        CategoryIconOption("travel", "旅行", Icons.Rounded.Flight),
        CategoryIconOption("study", "学习", Icons.AutoMirrored.Rounded.MenuBook),
        CategoryIconOption("software", "软件", Icons.Rounded.Cloud),
        CategoryIconOption("subscription", "订阅", Icons.Rounded.Subscriptions),
    )

    private val byKey: Map<String, ImageVector> = ALL_OPTIONS.associate { it.key to it.icon }

    fun iconFor(iconKey: String): ImageVector =
        byKey[iconKey] ?: Icons.Rounded.Category
}
