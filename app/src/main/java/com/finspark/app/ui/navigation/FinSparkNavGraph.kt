package com.finspark.app.ui.navigation

import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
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
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.finspark.app.AppEntryEvent
import com.finspark.app.FinSparkApp
import com.finspark.app.R
import com.finspark.app.capture.NotificationPermissionHelper
import com.finspark.app.domain.setup.SetupWizardStep
import com.finspark.app.ui.FinSparkViewModelFactory
import com.finspark.app.ui.ai.AiChatViewModel
import com.finspark.app.ui.ai.AiHubScreen
import com.finspark.app.ui.ai.AiInsightsViewModel
import com.finspark.app.ui.ai.AiRecordInputMode
import com.finspark.app.ui.ai.AiRecordViewModel
import com.finspark.app.ui.capture.DeepLinkHandlingOutcome
import com.finspark.app.ui.capture.PendingCaptureInboxScreen
import com.finspark.app.ui.capture.PendingCaptureViewModel
import com.finspark.app.ui.ledger.LedgerHomeScreen
import com.finspark.app.ui.ledger.LedgerHomeViewModel
import com.finspark.app.ui.ledger.QuickRecordBottomSheet
import com.finspark.app.ui.ledger.QuickRecordEntryTab
import com.finspark.app.ui.ledger.QuickRecordViewModel
import com.finspark.app.ui.settings.AiModelSettingsRoute
import com.finspark.app.ui.settings.AiModelSettingsViewModel
import com.finspark.app.ui.settings.AutoCaptureSettingsRoute
import com.finspark.app.ui.settings.AutoCaptureSettingsViewModel
import com.finspark.app.ui.settings.BackupSettingsRoute
import com.finspark.app.ui.settings.BackupSettingsViewModel
import com.finspark.app.ui.settings.CategoryTagManagementScreen
import com.finspark.app.ui.settings.CategoryTagViewModel
import com.finspark.app.ui.settings.QuickEntrySettingsRoute
import com.finspark.app.ui.settings.QuickEntrySettingsViewModel
import com.finspark.app.ui.settings.SettingsScreen
import com.finspark.app.ui.settings.SetupGuideHubRoute
import com.finspark.app.ui.settings.SetupGuideViewModel
import com.finspark.app.ui.settings.SetupWizardRoute
import com.finspark.app.ui.stats.StatsScreen
import com.finspark.app.ui.stats.StatsViewModel
import com.finspark.app.ui.theme.FinSparkDesign
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch

object FinSparkRoutes {
    const val LEDGER = "ledger"
    const val STATS = "stats"
    const val AI = "ai"
    const val SETTINGS = "settings"
    const val SETTINGS_CATEGORIES = "settings/categories"
    const val SETTINGS_BACKUP = "settings/backup"
    const val SETTINGS_AI_MODELS = "settings/ai_models"
    const val SETTINGS_AUTO_CAPTURE = "settings/auto_capture"
    const val SETTINGS_QUICK_ENTRY = "settings/quick_entry"
    const val SETTINGS_SETUP_GUIDE = "settings/setup_guide"
    const val SETUP_WIZARD = "setup/wizard"
    const val PENDING_CAPTURES = "capture/pending"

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
fun FinSparkAppRoot(
    modifier: Modifier = Modifier,
    entryEvents: Flow<AppEntryEvent> = emptyFlow(),
) {
    val navController = rememberNavController()
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route
    val showBottomBar = BOTTOM_TABS.any { it.route == currentRoute }

    val app = LocalContext.current.applicationContext as FinSparkApp
    val ledgerHomeViewModel: LedgerHomeViewModel = viewModel(factory = FinSparkViewModelFactory.Factory)
    val statsViewModel: StatsViewModel = viewModel(factory = FinSparkViewModelFactory.Factory)
    val quickRecordViewModel: QuickRecordViewModel = viewModel(factory = FinSparkViewModelFactory.Factory)
    val aiRecordViewModel: AiRecordViewModel = viewModel(factory = FinSparkViewModelFactory.Factory)
    val aiChatViewModel: AiChatViewModel = viewModel(factory = FinSparkViewModelFactory.Factory)
    val aiInsightsViewModel: AiInsightsViewModel = viewModel(factory = FinSparkViewModelFactory.Factory)
    val pendingCaptureViewModel: PendingCaptureViewModel = viewModel(factory = FinSparkViewModelFactory.Factory)
    val pendingCaptureState by pendingCaptureViewModel.uiState.collectAsStateWithLifecycle()
    val setupGuideViewModel: SetupGuideViewModel = viewModel(factory = FinSparkViewModelFactory.Factory)
    val setupGuideState by setupGuideViewModel.uiState.collectAsStateWithLifecycle()

    val context = LocalContext.current
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        setupGuideViewModel.refreshSystemStatus(
            postNotificationsGranted = NotificationPermissionHelper.isPostNotificationsGranted(context),
            listenerGranted = NotificationPermissionHelper.isNotificationListenerGranted(context),
            batteryOptimizationIgnored = NotificationPermissionHelper.isIgnoringBatteryOptimizations(context),
            isXiaomiDevice = NotificationPermissionHelper.isXiaomiDevice(),
        )
    }

    val snackbarHostState = remember { SnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()

    var showQuickRecordSheet by rememberSaveable { mutableStateOf(false) }
    var quickRecordEntryTab by rememberSaveable { mutableStateOf(QuickRecordEntryTab.MANUAL) }
    var autoOpenedWizard by rememberSaveable { mutableStateOf(false) }
    var hasEntryRedirect by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(entryEvents) {
        entryEvents.collect { event ->
            hasEntryRedirect = true
            when (event) {
                is AppEntryEvent.OpenPendingCapture -> {
                    pendingCaptureViewModel.requestFocus(event.captureId)
                    navController.navigate(FinSparkRoutes.PENDING_CAPTURES) {
                        launchSingleTop = true
                    }
                }
                is AppEntryEvent.EditTransaction -> {
                    app.container.autoCaptureNotifier.cancelCommittedNotification(event.transactionId)
                    val tx = app.container.transactionRepository.getById(event.transactionId)
                    if (tx != null) {
                        val txMonth = java.time.YearMonth.from(
                            java.time.Instant.ofEpochMilli(tx.occurredAt).atZone(app.container.zoneId),
                        )
                        if (txMonth != ledgerHomeViewModel.uiState.value.selectedMonth) {
                            ledgerHomeViewModel.selectMonth(txMonth)
                        }
                        navController.navigate(FinSparkRoutes.LEDGER) {
                            popUpTo(navController.graph.findStartDestination().id) {
                                saveState = true
                            }
                            launchSingleTop = true
                            restoreState = true
                        }
                        quickRecordViewModel.openForEdit(tx)
                        quickRecordEntryTab = QuickRecordEntryTab.MANUAL
                        showQuickRecordSheet = true
                    } else {
                        coroutineScope.launch {
                            snackbarHostState.showSnackbar("该笔自动入账流水已撤销或删除")
                        }
                    }
                }
                is AppEntryEvent.HandleDeepLink -> {
                    pendingCaptureViewModel.ingestDeepLink(event.uri) { outcome ->
                        when (outcome) {
                            is DeepLinkHandlingOutcome.OpenCapture -> {
                                navController.navigate(FinSparkRoutes.PENDING_CAPTURES) {
                                    launchSingleTop = true
                                }
                            }
                            is DeepLinkHandlingOutcome.Feedback -> {
                                coroutineScope.launch {
                                    snackbarHostState.showSnackbar(outcome.message)
                                }
                            }
                        }
                    }
                }
                is AppEntryEvent.OpenRoute -> {
                    when (event.route) {
                        FinSparkRoutes.SETTINGS_AI_MODELS,
                        FinSparkRoutes.PENDING_CAPTURES,
                        FinSparkRoutes.SETTINGS_QUICK_ENTRY,
                        -> navController.navigate(event.route) {
                            launchSingleTop = true
                        }
                    }
                }
            }
        }
    }

    LaunchedEffect(
        setupGuideState.isSetupCompletionLoaded,
        setupGuideState.isSetupCompleted,
        hasEntryRedirect,
        currentRoute,
        showQuickRecordSheet,
    ) {
        if (setupGuideState.isSetupCompletionLoaded &&
            !setupGuideState.isSetupCompleted &&
            !autoOpenedWizard &&
            !hasEntryRedirect &&
            currentRoute == FinSparkRoutes.LEDGER &&
            !showQuickRecordSheet
        ) {
            autoOpenedWizard = true
            setupGuideViewModel.resetWizardToStart(SetupWizardStep.WELCOME)
            navController.navigate(FinSparkRoutes.SETUP_WIZARD) {
                launchSingleTop = true
            }
        }
    }

    val handleReconciledSummary: (com.finspark.app.data.repository.ReconcileCommitSummary, Boolean) -> Unit = { summary, closeSheet ->
        val currentMonth = ledgerHomeViewModel.uiState.value.selectedMonth
        val latestMonth = summary.latestMonth
        if (latestMonth != null && latestMonth != currentMonth) {
            ledgerHomeViewModel.selectMonth(latestMonth)
        }
        if (closeSheet) {
            showQuickRecordSheet = false
        }
        val monthNote = if (latestMonth != null && latestMonth != currentMonth) {
            "（已切换至 ${latestMonth.year}年${latestMonth.monthValue}月）"
        } else {
            ""
        }
        val pendingNote = if (summary.dismissedPendingCount > 0) {
            "，已核销 ${summary.dismissedPendingCount} 条待确认通知"
        } else {
            ""
        }
        val message = when {
            summary.totalMutatedCount == 0 && summary.skippedCount > 0 ->
                "已忽略 ${summary.skippedCount} 笔重复记录"
            summary.createdCount > 0 && summary.updatedCount > 0 ->
                "已新增 ${summary.createdCount} 笔、更新 ${summary.updatedCount} 笔$pendingNote$monthNote"
            summary.updatedCount > 0 ->
                "已更新补全 ${summary.updatedCount} 笔原记录$pendingNote$monthNote"
            else ->
                "已成功入账 ${summary.createdCount} 笔流水$pendingNote$monthNote"
        }
        coroutineScope.launch {
            snackbarHostState.showSnackbar(message)
        }
    }

    val handleAiCommitted: (Int, java.time.YearMonth, Boolean) -> Unit = { count, latestMonth, closeSheet ->
        val currentMonth = ledgerHomeViewModel.uiState.value.selectedMonth
        if (latestMonth != currentMonth) {
            ledgerHomeViewModel.selectMonth(latestMonth)
        }
        if (closeSheet) {
            showQuickRecordSheet = false
        }
        if (count > 0) {
            val monthNote = if (latestMonth != currentMonth) {
                "（已切换至 ${latestMonth.year}年${latestMonth.monthValue}月）"
            } else {
                ""
            }
            coroutineScope.launch {
                snackbarHostState.showSnackbar("已成功入账 $count 笔流水$monthNote")
            }
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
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
                        windowInsets = WindowInsets.navigationBars
                            .union(WindowInsets.displayCutout)
                            .only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal),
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
        val bottomBarPadding = innerPadding.calculateBottomPadding()
        NavHost(
            navController = navController,
            startDestination = FinSparkRoutes.LEDGER,
            enterTransition = { fadeIn(animationSpec = tween(durationMillis = 130)) },
            exitTransition = { fadeOut(animationSpec = tween(durationMillis = 90)) },
            popEnterTransition = { fadeIn(animationSpec = tween(durationMillis = 130)) },
            popExitTransition = { fadeOut(animationSpec = tween(durationMillis = 90)) },
            modifier = Modifier
                .fillMaxSize()
                .padding(bottom = bottomBarPadding)
                .consumeWindowInsets(PaddingValues(bottom = bottomBarPadding)),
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
                        quickRecordEntryTab = QuickRecordEntryTab.MANUAL
                        showQuickRecordSheet = true
                    },
                    onHeroModeChange = ledgerHomeViewModel::setHeroMode,
                    onTransactionClick = { tx ->
                        quickRecordViewModel.openForEdit(tx)
                        quickRecordEntryTab = QuickRecordEntryTab.MANUAL
                        showQuickRecordSheet = true
                    },
                    pendingCaptureCount = pendingCaptureState.pendingCount,
                    onOpenPendingCaptures = {
                        navController.navigate(FinSparkRoutes.PENDING_CAPTURES) {
                            launchSingleTop = true
                        }
                    },
                    onOpenSetupGuide = {
                        navController.navigate(FinSparkRoutes.SETTINGS_SETUP_GUIDE) {
                            launchSingleTop = true
                        }
                    },
                )
            }

            composable(FinSparkRoutes.STATS) {
                val statsState by statsViewModel.uiState.collectAsStateWithLifecycle()
                StatsScreen(
                    uiState = statsState,
                    zoneId = app.container.zoneId,
                    onSelectMode = statsViewModel::selectMode,
                    onSelectViewMode = statsViewModel::selectViewMode,
                    onSelectScope = statsViewModel::selectScope,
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
                val chatState by aiChatViewModel.uiState.collectAsStateWithLifecycle()
                val recordState by aiRecordViewModel.uiState.collectAsStateWithLifecycle()
                val insightsState by aiInsightsViewModel.uiState.collectAsStateWithLifecycle()
                AiHubScreen(
                    chatUiState = chatState,
                    recordUiState = recordState,
                    insightsUiState = insightsState,
                    zoneId = app.container.zoneId,
                    onChatUpdateDraft = aiChatViewModel::updateDraftInput,
                    onChatSendMessage = aiChatViewModel::sendCurrentMessage,
                    onChatSendQuickPrompt = aiChatViewModel::sendQuickPrompt,
                    onChatCancelSending = aiChatViewModel::cancelSending,
                    onChatStartNew = aiChatViewModel::startNewChat,
                    onChatUpdateMemoryConfig = aiChatViewModel::updateMemoryConfig,
                    onChatToggleProposalItem = aiChatViewModel::toggleProposalItem,
                    onChatRequestApprove = aiChatViewModel::requestApproveProposal,
                    onChatConfirmHighRiskApprove = aiChatViewModel::confirmHighRiskApprove,
                    onChatDismissHighRiskConfirm = aiChatViewModel::dismissHighRiskConfirm,
                    onChatRejectProposal = aiChatViewModel::rejectProposal,
                    onChatUndoLatest = aiChatViewModel::undoLatestExecution,
                    onChatClearFeedback = aiChatViewModel::clearFeedback,
                    onSelectInputMode = aiRecordViewModel::setInputMode,
                    onUpdateTextInput = aiRecordViewModel::updateTextInput,
                    onUpdateImageHint = aiRecordViewModel::updateImageHint,
                    onSelectScreenshotUri = aiRecordViewModel::selectScreenshotUri,
                    onParseText = aiRecordViewModel::parseText,
                    onParseScreenshot = aiRecordViewModel::parseScreenshot,
                    onCancelParsing = aiRecordViewModel::cancelParsing,
                    onClearDrafts = aiRecordViewModel::clearDrafts,
                    onUpdateDraftType = aiRecordViewModel::updateDraftType,
                    onUpdateDraftAmount = aiRecordViewModel::updateDraftAmount,
                    onUpdateDraftCategory = aiRecordViewModel::updateDraftCategory,
                    onUpdateDraftDate = aiRecordViewModel::updateDraftDate,
                    onUpdateDraftNote = aiRecordViewModel::updateDraftNote,
                    onToggleDraftTag = aiRecordViewModel::toggleDraftTag,
                    onRemoveSuggestedTag = aiRecordViewModel::removeSuggestedTag,
                    onCreateTagForDraft = aiRecordViewModel::createAndSelectTagForDraft,
                    onRemoveDraft = aiRecordViewModel::removeDraft,
                    onAdoptCategorySuggestion = aiRecordViewModel::adoptCategorySuggestion,
                    onUpdateDraftResolution = aiRecordViewModel::updateDraftResolution,
                    onCommitDrafts = {
                        aiRecordViewModel.commitAllDrafts { summary ->
                            handleReconciledSummary(summary, false)
                        }
                    },
                    onSelectInsightsPeriod = aiInsightsViewModel::selectPeriod,
                    onUpdateInsightsFocus = aiInsightsViewModel::updateCustomFocus,
                    onGenerateInsightsReport = aiInsightsViewModel::generateReport,
                    onCancelInsightsReport = aiInsightsViewModel::cancelGeneration,
                    onOpenAiModelSettings = {
                        navController.navigate(FinSparkRoutes.SETTINGS_AI_MODELS)
                    },
                    onAddCustomRule = aiChatViewModel::addCustomRule,
                    onUpdateCustomRule = aiChatViewModel::updateCustomRule,
                    onToggleCustomRule = aiChatViewModel::toggleCustomRule,
                    onDeleteCustomRule = aiChatViewModel::deleteCustomRule,
                    chatDraftInput = aiChatViewModel.draftInputState,
                    recordTextInput = aiRecordViewModel.textInputState,
                    recordImageHintInput = aiRecordViewModel.imageHintInputState,
                    recordDraftAmounts = aiRecordViewModel.draftAmountStates,
                    recordDraftNotes = aiRecordViewModel.draftNoteStates,
                    insightsCustomFocusInput = aiInsightsViewModel.customFocusInputState,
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
                    onOpenAutoCaptureSettings = {
                        navController.navigate(FinSparkRoutes.SETTINGS_AUTO_CAPTURE)
                    },
                    onOpenQuickEntrySettings = {
                        navController.navigate(FinSparkRoutes.SETTINGS_QUICK_ENTRY)
                    },
                    pendingCaptureCount = pendingCaptureState.pendingCount,
                    setupReadinessDone = setupGuideState.readiness.completedCount,
                    setupReadinessTotal = setupGuideState.readiness.totalCount,
                    onOpenSetupGuideHub = {
                        navController.navigate(FinSparkRoutes.SETTINGS_SETUP_GUIDE) {
                            launchSingleTop = true
                        }
                    },
                )
            }

            composable(FinSparkRoutes.SETTINGS_SETUP_GUIDE) {
                SetupGuideHubRoute(
                    uiState = setupGuideState,
                    viewModel = setupGuideViewModel,
                    onBack = { navController.popBackStack() },
                    onRestartWizard = {
                        setupGuideViewModel.resetWizardToStart(SetupWizardStep.WELCOME)
                        navController.navigate(FinSparkRoutes.SETUP_WIZARD) {
                            launchSingleTop = true
                        }
                    },
                    onOpenAiSetupInWizard = {
                        setupGuideViewModel.resetWizardToStart(SetupWizardStep.AI_SETUP)
                        navController.navigate(FinSparkRoutes.SETUP_WIZARD) {
                            launchSingleTop = true
                        }
                    },
                    onOpenAiModelSettings = {
                        navController.navigate(FinSparkRoutes.SETTINGS_AI_MODELS) {
                            launchSingleTop = true
                        }
                    },
                    onOpenAutoCaptureSettings = {
                        navController.navigate(FinSparkRoutes.SETTINGS_AUTO_CAPTURE) {
                            launchSingleTop = true
                        }
                    },
                    onOpenQuickEntrySettings = {
                        navController.navigate(FinSparkRoutes.SETTINGS_QUICK_ENTRY) {
                            launchSingleTop = true
                        }
                    },
                    onOpenBackupSettings = {
                        navController.navigate(FinSparkRoutes.SETTINGS_BACKUP) {
                            launchSingleTop = true
                        }
                    },
                )
            }

            composable(FinSparkRoutes.SETUP_WIZARD) {
                SetupWizardRoute(
                    uiState = setupGuideState,
                    viewModel = setupGuideViewModel,
                    onFinishOrSkip = {
                        setupGuideViewModel.cancelDsFlashLowTest()
                        setupGuideViewModel.markSetupCompleted()
                        navController.popBackStack(FinSparkRoutes.SETUP_WIZARD, inclusive = true)
                    },
                    onOpenAiModelSettings = {
                        setupGuideViewModel.cancelDsFlashLowTest()
                        navController.navigate(FinSparkRoutes.SETTINGS_AI_MODELS) {
                            launchSingleTop = true
                        }
                    },
                )
            }

            composable(FinSparkRoutes.SETTINGS_AUTO_CAPTURE) {
                val autoCaptureSettingsViewModel: AutoCaptureSettingsViewModel = viewModel(
                    factory = FinSparkViewModelFactory.Factory,
                )
                val autoCaptureSettingsState by autoCaptureSettingsViewModel.uiState.collectAsStateWithLifecycle()
                AutoCaptureSettingsRoute(
                    uiState = autoCaptureSettingsState,
                    viewModel = autoCaptureSettingsViewModel,
                    onBack = { navController.popBackStack() },
                    onOpenPendingCaptures = {
                        navController.navigate(FinSparkRoutes.PENDING_CAPTURES) {
                            launchSingleTop = true
                        }
                    },
                    onOpenAiModelSettings = {
                        navController.navigate(FinSparkRoutes.SETTINGS_AI_MODELS)
                    },
                )
            }

            composable(FinSparkRoutes.SETTINGS_QUICK_ENTRY) {
                val quickEntrySettingsViewModel: QuickEntrySettingsViewModel = viewModel(
                    factory = FinSparkViewModelFactory.Factory,
                )
                val quickEntrySettingsState by quickEntrySettingsViewModel.uiState.collectAsStateWithLifecycle()
                QuickEntrySettingsRoute(
                    uiState = quickEntrySettingsState,
                    viewModel = quickEntrySettingsViewModel,
                    onBack = { navController.popBackStack() },
                )
            }

            composable(FinSparkRoutes.PENDING_CAPTURES) {
                PendingCaptureInboxScreen(
                    uiState = pendingCaptureState,
                    zoneId = app.container.zoneId,
                    onBack = { navController.popBackStack() },
                    onConfirmSingle = { id, amount, type, catId, note, occurredAt, onConfirmed, onMessage ->
                        pendingCaptureViewModel.confirmSingle(
                            captureId = id,
                            amountCentsOverride = amount,
                            typeOverride = type,
                            categoryIdOverride = catId,
                            noteOverride = note,
                            occurredAtOverride = occurredAt,
                            onConfirmed = onConfirmed,
                            onMessage = onMessage,
                        )
                    },
                    onDismissSingle = { id -> pendingCaptureViewModel.dismissSingle(id) },
                    onMergeIntoExisting = { captureId, targetTxId, onMerged, onMessage ->
                        pendingCaptureViewModel.mergeIntoExisting(
                            captureId = captureId,
                            targetTransactionId = targetTxId,
                            onMerged = onMerged,
                            onMessage = onMessage,
                        )
                    },
                    onConfirmAllNonDuplicates = pendingCaptureViewModel::confirmAllNonDuplicates,
                    onClearFocus = pendingCaptureViewModel::clearFocus,
                    onLedgerCommitted = { count, latestMonth ->
                        handleAiCommitted(count, latestMonth, false)
                    },
                    onShowMessage = { message ->
                        coroutineScope.launch {
                            snackbarHostState.showSnackbar(message)
                        }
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
        val aiState by aiRecordViewModel.uiState.collectAsStateWithLifecycle()
        QuickRecordBottomSheet(
            uiState = quickState,
            noteInput = quickRecordViewModel.noteInputState,
            aiTextInput = aiRecordViewModel.textInputState,
            aiImageHintInput = aiRecordViewModel.imageHintInputState,
            aiDraftAmounts = aiRecordViewModel.draftAmountStates,
            aiDraftNotes = aiRecordViewModel.draftNoteStates,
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
            onTogglePeriodicFixed = quickRecordViewModel::togglePeriodicFixed,
            onQuickUpdateMatchedTransaction = {
                quickRecordViewModel.updateMatchedTransactionDirectly(
                    currentHomeMonth = homeState.selectedMonth,
                    onSaved = { savedMonth, _ ->
                        if (savedMonth != homeState.selectedMonth) {
                            ledgerHomeViewModel.selectMonth(savedMonth)
                        }
                        showQuickRecordSheet = false
                        coroutineScope.launch {
                            snackbarHostState.showSnackbar("已更新补全原记录")
                        }
                    },
                )
            },
            onQuickDismissDuplicateDialog = quickRecordViewModel::dismissDuplicateConfirmDialog,
            onQuickResolveDuplicateAndSave = { resolution ->
                quickRecordViewModel.resolveDuplicateAndSave(
                    resolution = resolution,
                    onSaved = { savedMonth, stayedOpen ->
                        if (savedMonth != homeState.selectedMonth) {
                            ledgerHomeViewModel.selectMonth(savedMonth)
                        }
                        if (!stayedOpen) {
                            showQuickRecordSheet = false
                            if (resolution == com.finspark.app.domain.dedup.DraftDuplicateResolution.UPDATE_EXISTING) {
                                coroutineScope.launch {
                                    snackbarHostState.showSnackbar("已更新补全原记录")
                                }
                            }
                        }
                    },
                )
            },
            zoneId = app.container.zoneId,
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
            aiUiState = aiState,
            activeEntryTab = quickRecordEntryTab,
            onSelectEntryTab = { tab ->
                quickRecordEntryTab = tab
                when (tab) {
                    QuickRecordEntryTab.AI_TEXT -> aiRecordViewModel.setInputMode(AiRecordInputMode.TEXT)
                    QuickRecordEntryTab.AI_IMAGE -> aiRecordViewModel.setInputMode(AiRecordInputMode.IMAGE)
                    QuickRecordEntryTab.MANUAL -> Unit
                }
            },
            onAiUpdateTextInput = aiRecordViewModel::updateTextInput,
            onAiUpdateImageHint = aiRecordViewModel::updateImageHint,
            onAiSelectScreenshotUri = aiRecordViewModel::selectScreenshotUri,
            onAiParseText = aiRecordViewModel::parseText,
            onAiParseScreenshot = aiRecordViewModel::parseScreenshot,
            onAiCancelParsing = aiRecordViewModel::cancelParsing,
            onAiClearDrafts = aiRecordViewModel::clearDrafts,
            onAiUpdateDraftType = aiRecordViewModel::updateDraftType,
            onAiUpdateDraftAmount = aiRecordViewModel::updateDraftAmount,
            onAiUpdateDraftCategory = aiRecordViewModel::updateDraftCategory,
            onAiUpdateDraftDate = aiRecordViewModel::updateDraftDate,
            onAiUpdateDraftNote = aiRecordViewModel::updateDraftNote,
            onAiToggleDraftTag = aiRecordViewModel::toggleDraftTag,
            onAiRemoveSuggestedTag = aiRecordViewModel::removeSuggestedTag,
            onAiCreateTagForDraft = aiRecordViewModel::createAndSelectTagForDraft,
            onAiRemoveDraft = aiRecordViewModel::removeDraft,
            onAiAdoptCategorySuggestion = aiRecordViewModel::adoptCategorySuggestion,
            onAiUpdateDraftResolution = aiRecordViewModel::updateDraftResolution,
            onAiCommitDrafts = {
                aiRecordViewModel.commitAllDrafts { summary ->
                    handleReconciledSummary(summary, true)
                }
            },
            onOpenAiModelSettings = {
                showQuickRecordSheet = false
                navController.navigate(FinSparkRoutes.SETTINGS_AI_MODELS)
            },
            onAiAddCustomRule = aiRecordViewModel::addCustomRule,
            onAiUpdateCustomRule = aiRecordViewModel::updateCustomRule,
            onAiToggleCustomRule = aiRecordViewModel::toggleCustomRule,
            onAiDeleteCustomRule = aiRecordViewModel::deleteCustomRule,
        )
    }
}
