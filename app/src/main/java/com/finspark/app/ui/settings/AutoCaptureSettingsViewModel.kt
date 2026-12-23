package com.finspark.app.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.finspark.app.capture.PaymentNotificationListener
import com.finspark.app.capture.PaymentSourceRegistry
import com.finspark.app.data.local.prefs.AutoCaptureConfig
import com.finspark.app.data.local.prefs.EncryptedSettingsStore
import com.finspark.app.data.repository.PendingCaptureRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class AutoCaptureSettingsUiState(
    val config: AutoCaptureConfig = AutoCaptureConfig(),
    val pendingCount: Int = 0,
    val isListenerGranted: Boolean = false,
    val isListenerConnected: Boolean = false,
    val isPostNotificationsGranted: Boolean = true,
    val isBatteryOptimizationIgnored: Boolean = false,
    val hasConfiguredAiProfile: Boolean = false,
)

private data class AutoCapturePermissionSnapshot(
    val listenerGranted: Boolean = false,
    val postNotificationsGranted: Boolean = true,
    val batteryOptimizationIgnored: Boolean = false,
)

class AutoCaptureSettingsViewModel(
    private val encryptedSettingsStore: EncryptedSettingsStore,
    pendingCaptureRepository: PendingCaptureRepository,
) : ViewModel() {

    private val permissionSnapshotFlow = MutableStateFlow(AutoCapturePermissionSnapshot())

    val uiState: StateFlow<AutoCaptureSettingsUiState> = combine(
        encryptedSettingsStore.observeAutoCaptureConfig(),
        pendingCaptureRepository.observePendingCount(),
        encryptedSettingsStore.observeAiProfiles(),
        permissionSnapshotFlow,
        PaymentNotificationListener.isConnected,
    ) { config, pendingCount, aiState, permissions, listenerConnected ->
        AutoCaptureSettingsUiState(
            config = config,
            pendingCount = pendingCount,
            isListenerGranted = permissions.listenerGranted,
            isListenerConnected = listenerConnected,
            isPostNotificationsGranted = permissions.postNotificationsGranted,
            isBatteryOptimizationIgnored = permissions.batteryOptimizationIgnored,
            hasConfiguredAiProfile = aiState.config.resolveTextProfile()?.isConfigured == true,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = AutoCaptureSettingsUiState(),
    )

    fun refreshPermissionStatus(
        listenerGranted: Boolean,
        postNotificationsGranted: Boolean,
        batteryOptimizationIgnored: Boolean = false,
    ) {
        permissionSnapshotFlow.value = AutoCapturePermissionSnapshot(
            listenerGranted = listenerGranted,
            postNotificationsGranted = postNotificationsGranted,
            batteryOptimizationIgnored = batteryOptimizationIgnored,
        )
    }

    fun setEnabled(
        enabled: Boolean,
        onSyncKeepAlive: (Boolean) -> Unit = {},
    ) {
        viewModelScope.launch {
            val updated = encryptedSettingsStore.updateAutoCaptureConfig { it.copy(enabled = enabled) }
            onSyncKeepAlive(updated.enabled && updated.enableKeepAliveForegroundService)
        }
    }

    fun setWeChatEnabled(enabled: Boolean) = updateConfig { it.copy(enableWeChat = enabled) }

    fun setAlipayEnabled(enabled: Boolean) = updateConfig { it.copy(enableAlipay = enabled) }

    fun setUnionPayEnabled(enabled: Boolean) = updateConfig { it.copy(enableUnionPay = enabled) }

    fun setBankAndSmsEnabled(enabled: Boolean) = updateConfig { it.copy(enableBankAndSms = enabled) }

    fun setEcommerceAndLifeEnabled(enabled: Boolean) =
        updateConfig { it.copy(enableEcommerceAndLife = enabled) }

    fun setAiFallbackEnabled(enabled: Boolean) = updateConfig { it.copy(enableAiFallback = enabled) }

    fun setShowNotificationQuickActions(show: Boolean) =
        updateConfig { it.copy(showNotificationQuickActions = show) }

    fun setAutoCommitLocalRule(enabled: Boolean) =
        updateConfig { it.copy(autoCommitLocalRule = enabled) }

    fun setCrossSourceAutoDropSeconds(seconds: Int) {
        if (seconds !in AutoCaptureConfig.ALLOWED_AUTO_DROP_SECONDS) return
        updateConfig { it.copy(crossSourceAutoDropSeconds = seconds) }
    }

    fun setKeepAliveForegroundServiceEnabled(
        enabled: Boolean,
        onSyncKeepAlive: (Boolean) -> Unit = {},
    ) {
        viewModelScope.launch {
            val updated = encryptedSettingsStore.updateAutoCaptureConfig {
                it.copy(enableKeepAliveForegroundService = enabled)
            }
            onSyncKeepAlive(updated.enabled && updated.enableKeepAliveForegroundService)
        }
    }

    fun addCustomPackage(packageName: String, label: String): Boolean {
        val cleanPkg = packageName.trim()
        if (!isValidCustomPackage(cleanPkg)) {
            return false
        }
        val cleanLabel = label.trim().ifBlank { cleanPkg }.take(MAX_CUSTOM_LABEL_LENGTH)
        updateConfig { current ->
            current.copy(customPackages = current.customPackages + (cleanPkg to cleanLabel))
        }
        return true
    }

    fun removeCustomPackage(packageName: String) {
        val cleanPkg = packageName.trim()
        updateConfig { current ->
            if (cleanPkg !in current.customPackages) {
                current
            } else {
                current.copy(customPackages = current.customPackages - cleanPkg)
            }
        }
    }

    private fun updateConfig(transform: (AutoCaptureConfig) -> AutoCaptureConfig) {
        viewModelScope.launch {
            encryptedSettingsStore.updateAutoCaptureConfig(transform)
        }
    }

    companion object {
        const val SELF_PACKAGE_NAME: String = "com.finspark.app"
        private const val MAX_CUSTOM_LABEL_LENGTH: Int = 40
        val ANDROID_PACKAGE_REGEX: Regex = Regex("^[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z][a-zA-Z0-9_]*)+$")

        fun isValidCustomPackage(packageName: String): Boolean {
            val clean = packageName.trim()
            if (clean.isEmpty() || !ANDROID_PACKAGE_REGEX.matches(clean)) return false
            if (clean == SELF_PACKAGE_NAME) return false
            if (clean in PaymentSourceRegistry.ALL_BUILTIN_PACKAGES) return false
            return true
        }
    }
}
