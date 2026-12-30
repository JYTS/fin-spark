package com.finspark.app.ui

import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.finspark.app.FinSparkApp
import com.finspark.app.ui.ai.AiChatViewModel
import com.finspark.app.ui.ai.AiInsightsViewModel
import com.finspark.app.ui.ai.AiRecordViewModel
import com.finspark.app.ui.capture.PendingCaptureViewModel
import com.finspark.app.ui.ledger.LedgerHomeViewModel
import com.finspark.app.ui.ledger.QuickRecordViewModel
import com.finspark.app.ui.settings.AiModelSettingsViewModel
import com.finspark.app.ui.settings.AutoCaptureSettingsViewModel
import com.finspark.app.ui.settings.BackupSettingsViewModel
import com.finspark.app.ui.settings.CategoryTagViewModel
import com.finspark.app.ui.settings.QuickEntrySettingsViewModel
import com.finspark.app.ui.settings.SetupGuideViewModel
import com.finspark.app.ui.stats.StatsViewModel

object FinSparkViewModelFactory {
    val Factory: ViewModelProvider.Factory = viewModelFactory {
        initializer {
            val container = (this[APPLICATION_KEY] as FinSparkApp).container
            LedgerHomeViewModel(
                transactionRepository = container.transactionRepository,
                clock = container.clock,
                zoneId = container.zoneId,
                encryptedSettingsStore = container.encryptedSettingsStore,
            )
        }
        initializer {
            val container = (this[APPLICATION_KEY] as FinSparkApp).container
            QuickRecordViewModel(
                categoryRepository = container.categoryRepository,
                tagRepository = container.tagRepository,
                transactionRepository = container.transactionRepository,
                pendingCaptureRepository = container.pendingCaptureRepository,
                clock = container.clock,
                zoneId = container.zoneId,
                autoCaptureNotifier = container.autoCaptureNotifier,
            )
        }
        initializer {
            val container = (this[APPLICATION_KEY] as FinSparkApp).container
            CategoryTagViewModel(
                categoryRepository = container.categoryRepository,
                tagRepository = container.tagRepository,
            )
        }
        initializer {
            val container = (this[APPLICATION_KEY] as FinSparkApp).container
            StatsViewModel(
                transactionRepository = container.transactionRepository,
                categoryRepository = container.categoryRepository,
                clock = container.clock,
                zoneId = container.zoneId,
            )
        }
        initializer {
            val container = (this[APPLICATION_KEY] as FinSparkApp).container
            BackupSettingsViewModel(
                encryptedSettingsStore = container.encryptedSettingsStore,
                jsonBackupManager = container.jsonBackupManager,
                csvExporter = container.csvExporter,
                webDavClient = container.webDavClient,
                clock = container.clock,
                zoneId = container.zoneId,
            )
        }
        initializer {
            val container = (this[APPLICATION_KEY] as FinSparkApp).container
            AiModelSettingsViewModel(
                encryptedSettingsStore = container.encryptedSettingsStore,
                openAiCompatibleClient = container.openAiCompatibleClient,
                clock = container.clock,
                aiRepository = container.aiRepository,
            )
        }
        initializer {
            val container = (this[APPLICATION_KEY] as FinSparkApp).container
            AiRecordViewModel(
                encryptedSettingsStore = container.encryptedSettingsStore,
                openAiCompatibleClient = container.openAiCompatibleClient,
                screenshotProcessor = container.screenshotProcessor,
                aiRecordParser = container.aiRecordParser,
                categoryRepository = container.categoryRepository,
                tagRepository = container.tagRepository,
                transactionRepository = container.transactionRepository,
                pendingCaptureRepository = container.pendingCaptureRepository,
                clock = container.clock,
                zoneId = container.zoneId,
                autoCaptureNotifier = container.autoCaptureNotifier,
            )
        }
        initializer {
            val container = (this[APPLICATION_KEY] as FinSparkApp).container
            AiChatViewModel(
                aiRepository = container.aiRepository,
                encryptedSettingsStore = container.encryptedSettingsStore,
                openAiCompatibleClient = container.openAiCompatibleClient,
                ledgerToolExecutor = container.ledgerToolExecutor,
                aiMutationEngine = container.aiMutationEngine,
                clock = container.clock,
                zoneId = container.zoneId,
            )
        }
        initializer {
            val container = (this[APPLICATION_KEY] as FinSparkApp).container
            AiInsightsViewModel(
                transactionRepository = container.transactionRepository,
                aiRepository = container.aiRepository,
                encryptedSettingsStore = container.encryptedSettingsStore,
                openAiCompatibleClient = container.openAiCompatibleClient,
                spendingPatternAnalyzer = container.spendingPatternAnalyzer,
                reportPromptBuilder = container.aiReportPromptBuilder,
                clock = container.clock,
                zoneId = container.zoneId,
            )
        }
        initializer {
            val container = (this[APPLICATION_KEY] as FinSparkApp).container
            AutoCaptureSettingsViewModel(
                encryptedSettingsStore = container.encryptedSettingsStore,
                pendingCaptureRepository = container.pendingCaptureRepository,
            )
        }
        initializer {
            val container = (this[APPLICATION_KEY] as FinSparkApp).container
            QuickEntrySettingsViewModel(
                encryptedSettingsStore = container.encryptedSettingsStore,
            )
        }
        initializer {
            val container = (this[APPLICATION_KEY] as FinSparkApp).container
            SetupGuideViewModel(
                encryptedSettingsStore = container.encryptedSettingsStore,
                openAiCompatibleClient = container.openAiCompatibleClient,
                clock = container.clock,
            )
        }
        initializer {
            val container = (this[APPLICATION_KEY] as FinSparkApp).container
            PendingCaptureViewModel(
                pendingCaptureRepository = container.pendingCaptureRepository,
                categoryRepository = container.categoryRepository,
                deepLinkParser = container.autoCaptureDeepLinkParser,
                notifier = container.autoCaptureNotifier,
            )
        }
    }
}
