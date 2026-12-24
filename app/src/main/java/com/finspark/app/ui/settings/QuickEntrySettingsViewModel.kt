package com.finspark.app.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.finspark.app.data.local.prefs.EncryptedSettingsStore
import com.finspark.app.data.local.prefs.QuickEntryConfig
import com.finspark.app.quickentry.QuickScreenshotAccessibilityService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class QuickEntrySettingsUiState(
    val config: QuickEntryConfig = QuickEntryConfig(),
    val isKeepAliveMerged: Boolean = false,
    val isPostNotificationsGranted: Boolean = true,
    val isQuickScreenshotConnected: Boolean = false,
)

class QuickEntrySettingsViewModel(
    private val encryptedSettingsStore: EncryptedSettingsStore,
) : ViewModel() {

    private val postNotificationsGrantedFlow = MutableStateFlow(true)

    val uiState: StateFlow<QuickEntrySettingsUiState> = combine(
        encryptedSettingsStore.observeQuickEntryConfig(),
        encryptedSettingsStore.observeAutoCaptureConfig(),
        postNotificationsGrantedFlow,
        QuickScreenshotAccessibilityService.isConnected,
    ) { quickConfig, autoConfig, notifGranted, screenshotConnected ->
        QuickEntrySettingsUiState(
            config = quickConfig,
            isKeepAliveMerged = autoConfig.enabled && autoConfig.enableKeepAliveForegroundService,
            isPostNotificationsGranted = notifGranted,
            isQuickScreenshotConnected = screenshotConnected,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = QuickEntrySettingsUiState(),
    )

    fun refreshPermissionStatus(postNotificationsGranted: Boolean) {
        postNotificationsGrantedFlow.value = postNotificationsGranted
    }

    fun setQuickRecordBarEnabled(
        enabled: Boolean,
        onConfigUpdated: (QuickEntryConfig) -> Unit = {},
    ) {
        updateConfig(onConfigUpdated) { it.copy(enableQuickRecordBar = enabled) }
    }

    fun setQuickScreenshotEnabled(
        enabled: Boolean,
        onConfigUpdated: (QuickEntryConfig) -> Unit = {},
    ) {
        updateConfig(onConfigUpdated) { it.copy(enableQuickScreenshot = enabled) }
    }

    fun setEveningReminderEnabled(
        enabled: Boolean,
        onConfigUpdated: (QuickEntryConfig) -> Unit = {},
    ) {
        updateConfig(onConfigUpdated) { it.copy(enableEveningReminder = enabled) }
    }

    fun setEveningReminderTime(
        hour: Int,
        minute: Int,
        onConfigUpdated: (QuickEntryConfig) -> Unit = {},
    ) {
        updateConfig(onConfigUpdated) {
            it.copy(
                eveningReminderHour = hour.coerceIn(0, 23),
                eveningReminderMinute = minute.coerceIn(0, 59),
            )
        }
    }

    private fun updateConfig(
        onConfigUpdated: (QuickEntryConfig) -> Unit,
        transform: (QuickEntryConfig) -> QuickEntryConfig,
    ) {
        viewModelScope.launch {
            val updated = encryptedSettingsStore.updateQuickEntryConfig(transform)
            onConfigUpdated(updated)
        }
    }
}
