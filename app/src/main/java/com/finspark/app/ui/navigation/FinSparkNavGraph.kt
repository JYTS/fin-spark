package com.finspark.app.ui.navigation

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ReceiptLong
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.finspark.app.FinSparkApp
import com.finspark.app.R
import com.finspark.app.ui.FinSparkViewModelFactory
import com.finspark.app.ui.ledger.LedgerHomeScreen
import com.finspark.app.ui.ledger.LedgerHomeViewModel
import com.finspark.app.ui.ledger.QuickRecordBottomSheet
import com.finspark.app.ui.ledger.QuickRecordViewModel
import com.finspark.app.ui.settings.AiModelSettingsRoute
import com.finspark.app.ui.settings.AiModelSettingsViewModel
import com.finspark.app.ui.settings.BackupSettingsRoute
import com.finspark.app.ui.settings.BackupSettingsViewModel
import com.finspark.app.ui.settings.CategoryTagManagementScreen
import com.finspark.app.ui.settings.CategoryTagViewModel
import com.finspark.app.ui.settings.SettingsScreen
import com.finspark.app.ui.stats.StatsScreen
import com.finspark.app.ui.stats.StatsViewModel
import com.finspark.app.ui.theme.FinSparkDesign

object FinSparkRoutes {
    const val LEDGER = "ledger"
    const val STATS = "stats"
    const val AI = "ai"
    const val SETTINGS = "settings"
    const val SETTINGS_CATEGORIES = "settings/categories"
    const val SETTINGS_BACKUP = "settings/backup"
    const val SETTINGS_AI_MODELS = "settings/ai_models"

    // Reserved inside NavGraph for M4 external AutoAccounting DeepLink integration
    const val DEEPLINK_RECORD_URI = "finspark://record"
}

private data class BottomTabItem(
    val route: String,
    val labelRes: Int,
    val icon: ImageVector,
)

private val BOTTOM_TABS = listOf(
    BottomTabItem(FinSparkRoutes.LEDGER, R.string.tab_ledger, Icons.AutoMirrored.Rounded.ReceiptLong),
    BottomTabItem(FinSparkRoutes.STATS, R.string.tab_stats, Icons.Rounded.BarChart),
    BottomTabItem(FinSparkRoutes.AI, R.string.tab_ai, Icons.Rounded.AutoAwesome),
    BottomTabItem(FinSparkRoutes.SETTINGS, R.string.tab_settings, Icons.Rounded.Settings),
)

@Composable
fun FinSparkAppRoot(modifier: Modifier = Modifier) {
    val navController = rememberNavController()
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route
    val showBottomBar = BOTTOM_TABS.any { it.route == currentRoute }

    val app = LocalContext.current.applicationContext as FinSparkApp
    val ledgerHomeViewModel: LedgerHomeViewModel = viewModel(factory = FinSparkViewModelFactory.Factory)
    val quickRecordViewModel: QuickRecordViewModel = viewModel(factory = FinSparkViewModelFactory.Factory)

    var showQuickRecordSheet by rememberSaveable { mutableStateOf(false) }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            if (showBottomBar) {
                Column {
                    HorizontalDivider(
                        thickness = FinSparkDesign.BorderWidth,
                        color = MaterialTheme.colorScheme.outlineVariant,
                    )
                    NavigationBar(
                        containerColor = MaterialTheme.colorScheme.surface,
                        tonalElevation = 0.dp,
                    ) {
                        BOTTOM_TABS.forEach { tab ->
                            val selected = currentRoute == tab.route
                            NavigationBarItem(
                                selected = selected,
                                onClick = {
                                    navController.navigate(tab.route) {
                                        popUpTo(navController.graph.findStartDestination().id) {
                                            saveState = true
                                        }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                },
                                icon = {
                                    Icon(
                                        imageVector = tab.icon,
                                        contentDescription = stringResource(tab.labelRes),
                                    )
                                },
                                label = {
                                    Text(
                                        text = stringResource(tab.labelRes),
                                        style = MaterialTheme.typography.labelMedium,
                                    )
                                },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = MaterialTheme.colorScheme.primary,
                                    selectedTextColor = MaterialTheme.colorScheme.primary,
                                    indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                                    unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                    unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                ),
                            )
                        }
                    }
                }
            }
        },
    ) { innerPadding ->
        NavHost(
            navController = navController,
            startDestination = FinSparkRoutes.LEDGER,
            modifier = Modifier
                .fillMaxSize()
                .padding(bottom = innerPadding.calculateBottomPadding()),
        ) {
            composable(FinSparkRoutes.LEDGER) {
                val homeState by ledgerHomeViewModel.uiState.collectAsStateWithLifecycle()
                LedgerHomeScreen(
                    uiState = homeState,
                    zoneId = app.container.zoneId,
                    onPreviousMonth = ledgerHomeViewModel::previousMonth,
                    onNextMonth = ledgerHomeViewModel::nextMonth,
                    onAddClick = {
                        quickRecordViewModel.openForCreate()
                        showQuickRecordSheet = true
                    },
                    onTransactionClick = { tx ->
                        quickRecordViewModel.openForEdit(tx)
                        showQuickRecordSheet = true
                    },
                )
            }

            composable(FinSparkRoutes.STATS) {
                val statsViewModel: StatsViewModel = viewModel(factory = FinSparkViewModelFactory.Factory)
                val statsState by statsViewModel.uiState.collectAsStateWithLifecycle()
                StatsScreen(
                    uiState = statsState,
                    zoneId = app.container.zoneId,
                    onSelectMode = statsViewModel::selectMode,
                    onSelectViewMode = statsViewModel::selectViewMode,
                    onPreviousPeriod = statsViewModel::previousPeriod,
                    onNextPeriod = statsViewModel::nextPeriod,
                    onToggleCategoryFilter = statsViewModel::toggleCategoryFilter,
                    onSelectSingleCategory = statsViewModel::selectSingleCategory,
                    onClearCategoryFilters = statsViewModel::clearCategoryFilters,
                    onToggleBucket = statsViewModel::toggleBucketSelection,
                    onClearBucket = statsViewModel::clearBucketSelection,
                    onTransactionClick = { tx ->
                        quickRecordViewModel.openForEdit(tx)
                        showQuickRecordSheet = true
                    },
                )
            }

            composable(FinSparkRoutes.AI) {
                MilestonePlaceholderScreen(
                    title = "溯流 AI 助手",
                    subtitle = "将在 M3/M5 提供文字与截图记账、本地只读工具查账及周期消费报告。",
                    icon = Icons.Rounded.AutoAwesome,
                )
            }

            composable(FinSparkRoutes.SETTINGS) {
                SettingsScreen(
                    onOpenCategoryTags = {
                        navController.navigate(FinSparkRoutes.SETTINGS_CATEGORIES)
                    },
                    onOpenBackupSettings = {
                        navController.navigate(FinSparkRoutes.SETTINGS_BACKUP)
                    },
                    onOpenAiModelSettings = {
                        navController.navigate(FinSparkRoutes.SETTINGS_AI_MODELS)
                    },
                )
            }

            composable(FinSparkRoutes.SETTINGS_AI_MODELS) {
                val aiSettingsViewModel: AiModelSettingsViewModel = viewModel(
                    factory = FinSparkViewModelFactory.Factory,
                )
                val aiSettingsState by aiSettingsViewModel.uiState.collectAsStateWithLifecycle()
                AiModelSettingsRoute(
                    uiState = aiSettingsState,
                    onBack = { navController.popBackStack() },
                    viewModel = aiSettingsViewModel,
                )
            }

            composable(FinSparkRoutes.SETTINGS_BACKUP) {
                val backupViewModel: BackupSettingsViewModel = viewModel(
                    factory = FinSparkViewModelFactory.Factory,
                )
                val backupState by backupViewModel.uiState.collectAsStateWithLifecycle()
                BackupSettingsRoute(
                    uiState = backupState,
                    onBack = { navController.popBackStack() },
                    viewModel = backupViewModel,
                )
            }

            composable(FinSparkRoutes.SETTINGS_CATEGORIES) {
                val categoryTagViewModel: CategoryTagViewModel = viewModel(
                    factory = FinSparkViewModelFactory.Factory,
                )
                val catTagState by categoryTagViewModel.uiState.collectAsStateWithLifecycle()
                CategoryTagManagementScreen(
                    uiState = catTagState,
                    onBack = { navController.popBackStack() },
                    onSelectType = categoryTagViewModel::selectType,
                    onCreateCategory = categoryTagViewModel::createCategory,
                    onRenameCategory = categoryTagViewModel::renameCategory,
                    onArchiveCategory = categoryTagViewModel::archiveCategory,
                    onRestoreCategory = categoryTagViewModel::restoreCategory,
                    onDeleteCategory = categoryTagViewModel::deleteCategory,
                    onConfirmRestoreConflict = categoryTagViewModel::confirmRestoreArchivedConflict,
                    onDismissConflict = categoryTagViewModel::dismissArchivedConflict,
                    onCreateTag = categoryTagViewModel::createTag,
                    onRenameTag = categoryTagViewModel::renameTag,
                    onDeleteTag = categoryTagViewModel::deleteTag,
                    onConsumeFeedback = categoryTagViewModel::consumeFeedback,
                )
            }
        }
    }

    if (showQuickRecordSheet) {
        val homeState by ledgerHomeViewModel.uiState.collectAsStateWithLifecycle()
        val quickState by quickRecordViewModel.uiState.collectAsStateWithLifecycle()
        QuickRecordBottomSheet(
            uiState = quickState,
            onDismiss = { showQuickRecordSheet = false },
            onSelectType = quickRecordViewModel::selectType,
            onSelectCategory = quickRecordViewModel::selectCategory,
            onDigit = quickRecordViewModel::onDigit,
            onDot = quickRecordViewModel::onDot,
            onOperator = quickRecordViewModel::onOperator,
            onBackspace = quickRecordViewModel::onBackspace,
            onSelectDate = quickRecordViewModel::selectDate,
            onUpdateNote = quickRecordViewModel::updateNote,
            onToggleTag = quickRecordViewModel::toggleTag,
            onCreateTag = quickRecordViewModel::createAndSelectTag,
            onSave = { keepOpen ->
                quickRecordViewModel.save(
                    keepOpen = keepOpen,
                    currentHomeMonth = homeState.selectedMonth,
                    onSaved = { savedMonth, stayedOpen ->
                        if (savedMonth != homeState.selectedMonth) {
                            ledgerHomeViewModel.selectMonth(savedMonth)
                        }
                        if (!stayedOpen) {
                            showQuickRecordSheet = false
                        }
                    },
                )
            },
            onDelete = {
                quickRecordViewModel.deleteEditingTransaction {
                    showQuickRecordSheet = false
                }
            },
        )
    }
}

@Composable
private fun MilestonePlaceholderScreen(
    title: String,
    subtitle: String,
    icon: ImageVector,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            shape = RoundedCornerShape(FinSparkDesign.CardCorner),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(FinSparkDesign.BorderWidth, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(52.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primaryContainer),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(26.dp),
                    )
                }
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
