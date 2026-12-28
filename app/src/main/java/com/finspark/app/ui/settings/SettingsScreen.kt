package com.finspark.app.ui.settings

import android.content.res.Configuration
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Category
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.finspark.app.R
import com.finspark.app.ui.theme.CategoryIconBadge
import com.finspark.app.ui.theme.FinSparkDesign
import com.finspark.app.ui.theme.FinSparkTheme
import com.finspark.app.ui.theme.finSparkTopBarPadding
import com.finspark.app.ui.theme.tabularNums

@Composable
fun SettingsScreen(
    onOpenCategoryTags: () -> Unit,
    onOpenBackupSettings: () -> Unit,
    onOpenAiModelSettings: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenAutoCaptureSettings: () -> Unit = {},
    onOpenQuickEntrySettings: () -> Unit = {},
    pendingCaptureCount: Int = 0,
    setupReadinessDone: Int = 0,
    setupReadinessTotal: Int = 4,
    onOpenSetupGuideHub: () -> Unit = {},
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .finSparkTopBarPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text(
            text = stringResource(R.string.tab_settings),
            style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(vertical = 4.dp),
        )

        SetupGuideEntryCard(
            done = setupReadinessDone,
            total = setupReadinessTotal,
            onClick = onOpenSetupGuideHub,
        )

        // Active Settings Card (M1 + M2)
        Surface(
            shape = RoundedCornerShape(FinSparkDesign.CardCorner),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(FinSparkDesign.BorderWidth, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                ActiveSettingRow(
                    icon = Icons.Rounded.Category,
                    badgeKey = "food",
                    title = "分类与标签管理",
                    subtitle = "管理支出/收入一级分类、归档恢复与自由标签",
                    onClick = onOpenCategoryTags,
                )
                HorizontalDivider(
                    thickness = FinSparkDesign.BorderWidth,
                    color = MaterialTheme.colorScheme.outlineVariant,
                    modifier = Modifier.padding(start = 68.dp),
                )
                ActiveSettingRow(
                    icon = Icons.Rounded.CloudUpload,
                    badgeKey = "transport",
                    title = "本地导出与 WebDAV 快照备份",
                    subtitle = "JSON 全量恢复、CSV 导出与加密 WebDAV",
                    onClick = onOpenBackupSettings,
                )
                HorizontalDivider(
                    thickness = FinSparkDesign.BorderWidth,
                    color = MaterialTheme.colorScheme.outlineVariant,
                    modifier = Modifier.padding(start = 68.dp),
                )
                ActiveSettingRow(
                    icon = Icons.Rounded.AutoAwesome,
                    badgeKey = "daily",
                    title = "AI 模型配置",
                    subtitle = "管理默认与识图模型、对话记忆与 AI 持久化规则",
                    onClick = onOpenAiModelSettings,
                )
                HorizontalDivider(
                    thickness = FinSparkDesign.BorderWidth,
                    color = MaterialTheme.colorScheme.outlineVariant,
                    modifier = Modifier.padding(start = 68.dp),
                )
                ActiveSettingRow(
                    icon = Icons.Rounded.NotificationsActive,
                    badgeKey = "entertainment",
                    title = "系统级自动记账",
                    subtitle = if (pendingCaptureCount > 0) {
                        "免 Root 通知监听与 DeepLink · 当前 $pendingCaptureCount 笔待确认"
                    } else {
                        "免 Root 通知监听与 AutoAccounting DeepLink"
                    },
                    onClick = onOpenAutoCaptureSettings,
                )
                HorizontalDivider(
                    thickness = FinSparkDesign.BorderWidth,
                    color = MaterialTheme.colorScheme.outlineVariant,
                    modifier = Modifier.padding(start = 68.dp),
                )
                ActiveSettingRow(
                    icon = Icons.Rounded.Bolt,
                    badgeKey = "salary",
                    title = "快捷记账与通知栏",
                    subtitle = "常驻快捷条、一句话记、截屏识图与每晚提醒",
                    onClick = onOpenQuickEntrySettings,
                )
            }
        }

        // Brand Info Card
        Surface(
            shape = RoundedCornerShape(FinSparkDesign.CardCorner),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(FinSparkDesign.BorderWidth, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = stringResource(R.string.app_name),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = stringResource(R.string.app_subtitle),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun SetupGuideEntryCard(
    done: Int,
    total: Int,
    onClick: () -> Unit,
) {
    val safeTotal = total.coerceAtLeast(1)
    val safeDone = done.coerceIn(0, safeTotal)
    val progress = safeDone.toFloat() / safeTotal.toFloat()
    val allReady = safeDone == safeTotal

    Surface(
        shape = RoundedCornerShape(FinSparkDesign.CardCorner),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            FinSparkDesign.colors.heroTopTint,
                            MaterialTheme.colorScheme.surface,
                        ),
                    ),
                )
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                CategoryIconBadge(
                    iconKey = "salary",
                    overrideIcon = Icons.Rounded.Explore,
                    size = 40.dp,
                    iconSize = 20.dp,
                )
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "配置中心与使用指南",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Surface(
                            shape = CircleShape,
                            color = if (allReady) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else {
                                MaterialTheme.colorScheme.secondaryContainer
                            },
                        ) {
                            Text(
                                text = "$safeDone/$safeTotal",
                                style = MaterialTheme.typography.labelSmall.tabularNums(),
                                fontWeight = FontWeight.SemiBold,
                                color = if (allReady) {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onSecondaryContainer
                                },
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                            )
                        }
                    }
                    Text(
                        text = "查看权限体检、DeepSeek 推荐配置与功能技巧",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceVariant),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(progress)
                        .height(6.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary),
                )
            }
        }
    }
}

@Composable
private fun ActiveSettingRow(
    icon: ImageVector,
    badgeKey: String,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        CategoryIconBadge(
            iconKey = badgeKey,
            overrideIcon = icon,
            size = 40.dp,
            iconSize = 20.dp,
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Icon(
            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Preview(name = "Settings Light", showBackground = true, widthDp = 360, heightDp = 720)
@Composable
private fun SettingsPreviewLight() {
    FinSparkTheme(darkTheme = false) {
        SettingsScreen(
            onOpenCategoryTags = {},
            onOpenBackupSettings = {},
            onOpenAiModelSettings = {},
        )
    }
}

@Preview(
    name = "Settings Dark",
    showBackground = true,
    widthDp = 360,
    heightDp = 720,
    uiMode = Configuration.UI_MODE_NIGHT_YES,
)
@Composable
private fun SettingsPreviewDark() {
    FinSparkTheme(darkTheme = true) {
        SettingsScreen(
            onOpenCategoryTags = {},
            onOpenBackupSettings = {},
            onOpenAiModelSettings = {},
        )
    }
}
