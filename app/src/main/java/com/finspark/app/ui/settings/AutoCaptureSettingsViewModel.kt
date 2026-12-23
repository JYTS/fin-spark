package com.finspark.app.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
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
    val isPostNotificationsGranted: Boolean = true,
    val hasConfiguredAiProfile: Boolean = false,
)

class AutoCaptureSettingsViewModel(
    private val encryptedSettingsStore: EncryptedSettingsStore,
    pendingCaptureRepository: PendingCaptureRepository,
) : ViewModel() {

    private val listenerGrantedFlow = MutableStateFlow(false)
    private val postNotificationsGrantedFlow = MutableStateFlow(true)

    val uiState: StateFlow<AutoCaptureSettingsUiState> = combine(
        encryptedSettingsStore.observeAutoCaptureConfig(),
        pendingCaptureRepository.observePendingCount(),
        encryptedSettingsStore.observeAiProfiles(),
        listenerGrantedFlow,
        postNotificationsGrantedFlow,
    ) { config, pendingCount, aiState, listenerGranted, postGranted ->
        AutoCaptureSettingsUiState(
            config = config,
            pendingCount = pendingCount,
            isListenerGranted = listenerGranted,
            isPostNotificationsGranted = postGranted,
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
    ) {
        listenerGrantedFlow.value = listenerGranted
        postNotificationsGrantedFlow.value = postNotificationsGranted
    }

    fun setEnabled(enabled: Boolean) = updateConfig { it.copy(enabled = enabled) }

    fun setWeChatEnabled(enabled: Boolean) = updateConfig { it.copy(enableWeChat = enabled) }

    fun setAlipayEnabled(enabled: Boolean) = updateConfig { it.copy(enableAlipay = enabled) }

    fun setUnionPayEnabled(enabled: Boolean) = updateConfig { it.copy(enableUnionPay = enabled) }

    fun setBankAndSmsEnabled(enabled: Boolean) = updateConfig { it.copy(enableBankAndSms = enabled) }

    fun setEcommerceAndLifeEnabled(enabled: Boolean) =
        updateConfig { it.copy(enableEcommerceAndLife = enabled) }

    fun setAiFallbackEnabled(enabled: Boolean) = updateConfig { it.copy(enableAiFallback = enabled) }

    fun setShowNotificationQuickActions(show: Boolean) =
        updateConfig { it.copy(showNotificationQuickActions = show) }

    fun addCustomPackage(packageName: String, label: String) {
        val cleanPkg = packageName.trim()
        if (cleanPkg.isEmpty() ||
            cleanPkg == "com.finspark.app" ||
            cleanPkg in com.finspark.app.capture.PaymentSourceRegistry.ALL_BUILTIN_PACKAGES
        ) {
            return
        }
        val cleanLabel = label.trim().ifBlank { cleanPkg }.take(40)
        updateConfig { current ->
            current.copy(customPackages = current.customPackages + (cleanPkg to cleanLabel))
        }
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
}
