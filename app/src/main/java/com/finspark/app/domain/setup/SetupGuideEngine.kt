package com.finspark.app.domain.setup

import com.finspark.app.data.local.prefs.AiModelProfile
import com.finspark.app.data.local.prefs.AiReasoningEffort

enum class SetupWizardStep {
    WELCOME,
    QUICK_ENTRY,
    AUTO_CAPTURE,
    AI_SETUP,
    READY,
}

data class SetupSceneSelection(
    val includeAutoAndQuick: Boolean = true,
    val includeAi: Boolean = true,
)

data class SetupReadinessSummary(
    val completedCount: Int,
    val totalCount: Int,
    val isNotificationsReady: Boolean,
    val isAutoCaptureReady: Boolean,
    val isAiReady: Boolean,
    val isBackupReady: Boolean,
)

object SetupGuideEngine {
    const val DEEPSEEK_CONSOLE_URL: String = "https://platform.deepseek.com/api_keys"
    const val DS_FLASH_LOW_PROFILE_ID: String = "preset_deepseek_flash_low"
    const val DS_FLASH_LOW_DISPLAY_NAME: String = "DeepSeek Flash (ds-flash-low)"
    const val DS_FLASH_LOW_BASE_URL: String = "https://api.deepseek.com"
    const val DS_FLASH_LOW_MODEL: String = "deepseek-flash"

    fun computeSteps(selection: SetupSceneSelection): List<SetupWizardStep> = buildList {
        add(SetupWizardStep.WELCOME)
        if (selection.includeAutoAndQuick) {
            add(SetupWizardStep.QUICK_ENTRY)
            add(SetupWizardStep.AUTO_CAPTURE)
        }
        if (selection.includeAi) {
            add(SetupWizardStep.AI_SETUP)
        }
        add(SetupWizardStep.READY)
    }

    fun nextStep(current: SetupWizardStep, selection: SetupSceneSelection): SetupWizardStep? {
        val steps = computeSteps(selection)
        val idx = steps.indexOf(current)
        if (idx < 0 || idx >= steps.lastIndex) return null
        return steps[idx + 1]
    }

    fun previousStep(current: SetupWizardStep, selection: SetupSceneSelection): SetupWizardStep? {
        val steps = computeSteps(selection)
        val idx = steps.indexOf(current)
        if (idx <= 0) return null
        return steps[idx - 1]
    }

    fun buildDsFlashLowProfile(apiKey: String, nowMillis: Long): AiModelProfile =
        AiModelProfile(
            id = DS_FLASH_LOW_PROFILE_ID,
            name = DS_FLASH_LOW_DISPLAY_NAME,
            baseUrl = DS_FLASH_LOW_BASE_URL,
            apiKey = apiKey.trim(),
            modelName = DS_FLASH_LOW_MODEL,
            supportsVision = true,
            reasoningEffort = AiReasoningEffort.LOW,
            createdAtEpochMillis = nowMillis,
        )

    fun computeReadiness(
        postNotificationsGranted: Boolean,
        listenerGranted: Boolean,
        autoCaptureEnabled: Boolean,
        hasConfiguredAi: Boolean,
        hasConfiguredWebDav: Boolean,
    ): SetupReadinessSummary {
        val notificationsReady = postNotificationsGranted
        val autoCaptureReady = listenerGranted && autoCaptureEnabled
        val completed = listOf(
            notificationsReady,
            autoCaptureReady,
            hasConfiguredAi,
            hasConfiguredWebDav,
        ).count { it }
        return SetupReadinessSummary(
            completedCount = completed,
            totalCount = 4,
            isNotificationsReady = notificationsReady,
            isAutoCaptureReady = autoCaptureReady,
            isAiReady = hasConfiguredAi,
            isBackupReady = hasConfiguredWebDav,
        )
    }
}
