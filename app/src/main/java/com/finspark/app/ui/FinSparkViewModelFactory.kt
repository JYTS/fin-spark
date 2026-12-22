package com.finspark.app.ui

import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.finspark.app.FinSparkApp
import com.finspark.app.ui.ai.AiRecordViewModel
import com.finspark.app.ui.ledger.LedgerHomeViewModel
import com.finspark.app.ui.ledger.QuickRecordViewModel
import com.finspark.app.ui.settings.AiModelSettingsViewModel
import com.finspark.app.ui.settings.BackupSettingsViewModel
import com.finspark.app.ui.settings.CategoryTagViewModel
import com.finspark.app.ui.stats.StatsViewModel

object FinSparkViewModelFactory {
    val Factory: ViewModelProvider.Factory = viewModelFactory {
        initializer {
            val container = (this[APPLICATION_KEY] as FinSparkApp).container
            LedgerHomeViewModel(
                transactionRepository = container.transactionRepository,
                clock = container.clock,
                zoneId = container.zoneId,
            )
        }
        initializer {
            val container = (this[APPLICATION_KEY] as FinSparkApp).container
            QuickRecordViewModel(
                categoryRepository = container.categoryRepository,
                tagRepository = container.tagRepository,
                transactionRepository = container.transactionRepository,
                clock = container.clock,
                zoneId = container.zoneId,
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
                clock = container.clock,
                zoneId = container.zoneId,
            )
        }
    }
}
