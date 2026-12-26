package com.finspark.app.ui.settings

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.finspark.app.ai.client.AiClientResult
import com.finspark.app.ai.client.OpenAiCompatibleClient
import com.finspark.app.capture.PaymentNotificationListener
import com.finspark.app.data.local.prefs.AutoCaptureConfig
import com.finspark.app.data.local.prefs.EncryptedSettingsStore
import com.finspark.app.data.local.prefs.QuickEntryConfig
import com.finspark.app.domain.setup.SetupGuideEngine
import com.finspark.app.domain.setup.SetupReadinessSummary
import com.finspark.app.domain.setup.SetupSceneSelection
import com.finspark.app.domain.setup.SetupWizardStep
import com.finspark.app.quickentry.QuickScreenshotAccessibilityService
import java.time.Clock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SetupGuideUiState(
    val isSetupCompletionLoaded: Boolean = false,
    val isSetupCompleted: Boolean = false,
    val currentStep: SetupWizardStep = SetupWizardStep.WELCOME,
    val sceneSelection: SetupSceneSelection = SetupSceneSelection(),
    val activeSteps: List<SetupWizardStep> = SetupGuideEngine.computeSteps(SetupSceneSelection()),
    val postNotificationsGranted: Boolean = false,
    val listenerGranted: Boolean = false,
    val isListenerConnected: Boolean = false,
    val batteryOptimizationIgnored: Boolean = false,
    val isXiaomiDevice: Boolean = false,
    val isQuickScreenshotConnected: Boolean = false,
    val autoCaptureConfig: AutoCaptureConfig = AutoCaptureConfig(),
    val quickEntryConfig: QuickEntryConfig = QuickEntryConfig(),
    val hasConfiguredAiProfile: Boolean = false,
    val configuredDefaultAiLabel: String? = null,
    val hasConfiguredWebDav: Boolean = false,
    val lastWebDavBackupAtMillis: Long? = null,
    val aiHasExistingKey: Boolean = false,
    val isTestingAi: Boolean = false,
    val aiTestSucceeded: Boolean? = null,
    val aiTestMessage: String? = null,
    val readiness: SetupReadinessSummary = SetupGuideEngine.computeReadiness(
        postNotificationsGranted = false,
        listenerGranted = false,
        autoCaptureEnabled = false,
        hasConfiguredAi = false,
        hasConfiguredWebDav = false,
    ),
) {
    val currentStepIndex: Int
        get() = activeSteps.indexOf(currentStep).coerceAtLeast(0)

    val canGoBack: Boolean
        get() = SetupGuideEngine.previousStep(currentStep, sceneSelection) != null
}

private data class SetupPermissionSnapshot(
    val postNotificationsGranted: Boolean = false,
    val listenerGranted: Boolean = false,
    val batteryOptimizationIgnored: Boolean = false,
    val isXiaomiDevice: Boolean = false,
)

private data class SetupWizardLocalState(
    val currentStep: SetupWizardStep = SetupWizardStep.WELCOME,
    val sceneSelection: SetupSceneSelection = SetupSceneSelection(),
    val aiHasExistingKey: Boolean = false,
    val isTestingAi: Boolean = false,
    val aiTestSucceeded: Boolean? = null,
    val aiTestMessage: String? = null,
)

private data class SetupCoreData(
    val completionLoaded: Boolean,
    val completed: Boolean,
    val autoConfig: AutoCaptureConfig,
    val quickConfig: QuickEntryConfig,
    val hasAi: Boolean,
    val defaultAiLabel: String?,
    val hasWebDav: Boolean,
    val lastWebDavBackupAt: Long?,
)

class SetupGuideViewModel(
    private val encryptedSettingsStore: EncryptedSettingsStore,
    private val openAiCompatibleClient: OpenAiCompatibleClient,
    private val clock: Clock,
) : ViewModel() {

    var dsApiKeyInputState by mutableStateOf("")
        private set

    private val permissionSnapshotFlow = MutableStateFlow(SetupPermissionSnapshot())
    private val wizardLocalFlow = MutableStateFlow(SetupWizardLocalState())

    private var aiTestJob: Job? = null
    private var aiTestSeq: Long = 0L

    private val completionFlow = encryptedSettingsStore.observeSetupGuideCompleted()
        .map<Boolean, Boolean?> { it }

    private val coreDataFlow = combine(
        completionFlow,
        encryptedSettingsStore.observeAutoCaptureConfig(),
        encryptedSettingsStore.observeQuickEntryConfig(),
        encryptedSettingsStore.observeAiProfiles(),
        encryptedSettingsStore.observeWebDavConfig(),
    ) { completedOrNull, autoConfig, quickConfig, aiState, webDavState ->
        val defaultProfile = aiState.config.resolveTextProfile()?.takeIf { it.isConfigured }
        SetupCoreData(
            completionLoaded = completedOrNull != null,
            completed = completedOrNull ?: false,
            autoConfig = autoConfig,
            quickConfig = quickConfig,
            hasAi = defaultProfile != null,
            defaultAiLabel = defaultProfile?.name,
            hasWebDav = webDavState.config?.isConfigured == true,
            lastWebDavBackupAt = webDavState.config?.lastBackupAtEpochMillis,
        )
    }

    val uiState: StateFlow<SetupGuideUiState> = combine(
        coreDataFlow,
        permissionSnapshotFlow,
        PaymentNotificationListener.isConnected,
        QuickScreenshotAccessibilityService.isConnected,
        wizardLocalFlow,
    ) { core, perms, listenerConnected, screenshotConnected, local ->
        val steps = SetupGuideEngine.computeSteps(local.sceneSelection)
        val safeStep = if (local.currentStep in steps) local.currentStep else SetupWizardStep.WELCOME
        val readiness = SetupGuideEngine.computeReadiness(
            postNotificationsGranted = perms.postNotificationsGranted,
            listenerGranted = perms.listenerGranted,
            autoCaptureEnabled = core.autoConfig.enabled,
            hasConfiguredAi = core.hasAi,
            hasConfiguredWebDav = core.hasWebDav,
        )
        SetupGuideUiState(
            isSetupCompletionLoaded = core.completionLoaded,
            isSetupCompleted = core.completed,
            currentStep = safeStep,
            sceneSelection = local.sceneSelection,
            activeSteps = steps,
            postNotificationsGranted = perms.postNotificationsGranted,
            listenerGranted = perms.listenerGranted,
            isListenerConnected = listenerConnected,
            batteryOptimizationIgnored = perms.batteryOptimizationIgnored,
            isXiaomiDevice = perms.isXiaomiDevice,
            isQuickScreenshotConnected = screenshotConnected,
            autoCaptureConfig = core.autoConfig,
            quickEntryConfig = core.quickConfig,
            hasConfiguredAiProfile = core.hasAi,
            configuredDefaultAiLabel = core.defaultAiLabel,
            hasConfiguredWebDav = core.hasWebDav,
            lastWebDavBackupAtMillis = core.lastWebDavBackupAt,
            aiHasExistingKey = local.aiHasExistingKey,
            isTestingAi = local.isTestingAi,
            aiTestSucceeded = local.aiTestSucceeded,
            aiTestMessage = local.aiTestMessage,
            readiness = readiness,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = SetupGuideUiState(isSetupCompletionLoaded = false),
    )

    fun refreshSystemStatus(
        postNotificationsGranted: Boolean,
        listenerGranted: Boolean,
        batteryOptimizationIgnored: Boolean,
        isXiaomiDevice: Boolean,
    ) {
        permissionSnapshotFlow.value = SetupPermissionSnapshot(
            postNotificationsGranted = postNotificationsGranted,
            listenerGranted = listenerGranted,
            batteryOptimizationIgnored = batteryOptimizationIgnored,
            isXiaomiDevice = isXiaomiDevice,
        )
    }

    fun resetWizardToStart(initialStep: SetupWizardStep = SetupWizardStep.WELCOME) {
        cancelDsFlashLowTest()
        dsApiKeyInputState = ""
        wizardLocalFlow.update { current ->
            val updatedSelection = when (initialStep) {
                SetupWizardStep.AI_SETUP -> current.sceneSelection.copy(includeAi = true)
                SetupWizardStep.QUICK_ENTRY,
                SetupWizardStep.AUTO_CAPTURE,
                -> current.sceneSelection.copy(includeAutoAndQuick = true)
                SetupWizardStep.WELCOME -> SetupSceneSelection()
                SetupWizardStep.READY -> current.sceneSelection
            }
            current.copy(
                currentStep = initialStep,
                sceneSelection = updatedSelection,
                aiHasExistingKey = false,
                isTestingAi = false,
                aiTestSucceeded = null,
                aiTestMessage = null,
            )
        }
    }

    fun toggleIncludeAutoAndQuick() {
        wizardLocalFlow.update { current ->
            current.copy(
                sceneSelection = current.sceneSelection.copy(
                    includeAutoAndQuick = !current.sceneSelection.includeAutoAndQuick,
                ),
            )
        }
    }

    fun toggleIncludeAi() {
        wizardLocalFlow.update { current ->
            current.copy(
                sceneSelection = current.sceneSelection.copy(
                    includeAi = !current.sceneSelection.includeAi,
                ),
            )
        }
    }

    fun goNextStep(): Boolean {
        val current = wizardLocalFlow.value
        val next = SetupGuideEngine.nextStep(current.currentStep, current.sceneSelection) ?: return false
        wizardLocalFlow.update { it.copy(currentStep = next) }
        return true
    }

    fun goPreviousStep(): Boolean {
        val current = wizardLocalFlow.value
        val prev = SetupGuideEngine.previousStep(current.currentStep, current.sceneSelection) ?: return false
        wizardLocalFlow.update { it.copy(currentStep = prev) }
        return true
    }

    fun markSetupCompleted() {
        dsApiKeyInputState = ""
        viewModelScope.launch {
            encryptedSettingsStore.setSetupGuideCompleted(true)
        }
    }

    fun setQuickRecordBarEnabled(
        enabled: Boolean,
        onUpdated: (QuickEntryConfig) -> Unit = {},
    ) {
        viewModelScope.launch {
            val updated = encryptedSettingsStore.updateQuickEntryConfig {
                it.copy(enableQuickRecordBar = enabled)
            }
            onUpdated(updated)
        }
    }

    fun setEveningReminderEnabled(
        enabled: Boolean,
        onUpdated: (QuickEntryConfig) -> Unit = {},
    ) {
        viewModelScope.launch {
            val updated = encryptedSettingsStore.updateQuickEntryConfig {
                it.copy(enableEveningReminder = enabled)
            }
            onUpdated(updated)
        }
    }

    /**
     * Intentionally only updates `enabled` — never alters `autoCommitLocalRule` or `enableAiFallback`
     * to strictly honor FinSpark's ledger safety red lines during onboarding.
     */
    fun setAutoCaptureEnabled(
        enabled: Boolean,
        onUpdated: (AutoCaptureConfig) -> Unit = {},
    ) {
        viewModelScope.launch {
            val updated = encryptedSettingsStore.updateAutoCaptureConfig {
                it.copy(enabled = enabled)
            }
            onUpdated(updated)
        }
    }

    fun setAiHasExistingKey(hasKey: Boolean) {
        wizardLocalFlow.update { it.copy(aiHasExistingKey = hasKey) }
    }

    fun updateDsApiKeyInput(value: String) {
        dsApiKeyInputState = value
        if (wizardLocalFlow.value.isTestingAi) {
            aiTestSeq++
            aiTestJob?.cancel()
            aiTestJob = null
        }
        wizardLocalFlow.update {
            if (!it.isTestingAi && it.aiTestMessage == null && it.aiTestSucceeded == null) {
                it
            } else {
                it.copy(
                    isTestingAi = false,
                    aiTestMessage = null,
                    aiTestSucceeded = null,
                )
            }
        }
    }

    fun testAndSaveDsFlashLow() {
        aiTestSeq++
        aiTestJob?.cancel()
        aiTestJob = null
        val trimmedKey = dsApiKeyInputState.trim()
        if (trimmedKey.isEmpty()) {
            wizardLocalFlow.update {
                it.copy(
                    isTestingAi = false,
                    aiTestSucceeded = false,
                    aiTestMessage = "请先粘贴 DeepSeek API Key（sk- 开头）",
                )
            }
            return
        }

        val seq = ++aiTestSeq
        val profile = SetupGuideEngine.buildDsFlashLowProfile(
            apiKey = trimmedKey,
            nowMillis = clock.millis(),
        )
        wizardLocalFlow.update {
            it.copy(
                isTestingAi = true,
                aiTestSucceeded = null,
                aiTestMessage = "正在测试连接 deepseek-flash（思考强度：低）…",
            )
        }

        aiTestJob = viewModelScope.launch {
            val result = try {
                openAiCompatibleClient.testConnection(profile)
            } catch (e: CancellationException) {
                throw e
            }
            if (seq != aiTestSeq) return@launch

            when (result) {
                is AiClientResult.Success -> {
                    try {
                        encryptedSettingsStore.upsertAiProfile(profile)
                        encryptedSettingsStore.setDefaultAiProfile(profile.id)
                        val dedicatedVision = encryptedSettingsStore.getAiProfiles().config.dedicatedVisionProfile()
                        val successMessage = if (dedicatedVision != null && dedicatedVision.id != profile.id) {
                            "连接成功（${result.latencyMs}ms）· 已设为默认模型（识图继续沿用：${dedicatedVision.name}）"
                        } else {
                            "连接成功（${result.latencyMs}ms）· 已设为默认与识图模型"
                        }
                        wizardLocalFlow.update {
                            it.copy(
                                isTestingAi = false,
                                aiTestSucceeded = true,
                                aiTestMessage = successMessage,
                            )
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        wizardLocalFlow.update {
                            it.copy(
                                isTestingAi = false,
                                aiTestSucceeded = false,
                                aiTestMessage = "连接成功，但本地加密保存失败，请重试",
                            )
                        }
                    }
                }
                is AiClientResult.Failure -> {
                    wizardLocalFlow.update {
                        it.copy(
                            isTestingAi = false,
                            aiTestSucceeded = false,
                            aiTestMessage = result.userMessage,
                        )
                    }
                }
            }
        }
    }

    fun cancelDsFlashLowTest() {
        aiTestSeq++
        aiTestJob?.cancel()
        aiTestJob = null
        wizardLocalFlow.update {
            if (!it.isTestingAi) {
                it
            } else {
                it.copy(
                    isTestingAi = false,
                    aiTestSucceeded = null,
                    aiTestMessage = "已取消连接测试",
                )
            }
        }
    }

    override fun onCleared() {
        aiTestJob?.cancel()
        super.onCleared()
    }
}
