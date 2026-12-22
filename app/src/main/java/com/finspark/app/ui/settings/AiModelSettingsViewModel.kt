package com.finspark.app.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.finspark.app.ai.client.AiClientResult
import com.finspark.app.ai.client.OpenAiCompatibleClient
import com.finspark.app.data.local.prefs.AiModelProfile
import com.finspark.app.data.local.prefs.AiProfilesConfig
import com.finspark.app.data.local.prefs.EncryptedSettingsStore
import java.time.Clock
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class AiModelPreset(
    val displayName: String,
    val defaultProfileName: String,
    val baseUrl: String,
    val modelName: String,
    val supportsVision: Boolean,
) {
    OPENAI(
        displayName = "OpenAI",
        defaultProfileName = "OpenAI GPT",
        baseUrl = "https://api.openai.com/v1",
        modelName = "gpt-4o-mini",
        supportsVision = true,
    ),
    DEEPSEEK(
        displayName = "DeepSeek",
        defaultProfileName = "DeepSeek",
        baseUrl = "https://api.deepseek.com",
        modelName = "deepseek-chat",
        supportsVision = false,
    ),
    GEMINI(
        displayName = "Gemini",
        defaultProfileName = "Gemini Flash",
        baseUrl = "https://generativelanguage.googleapis.com/v1beta/openai",
        modelName = "gemini-2.5-flash",
        supportsVision = true,
    ),
    CUSTOM(
        displayName = "自定义",
        defaultProfileName = "",
        baseUrl = "",
        modelName = "",
        supportsVision = true,
    ),
}

data class AiProfileFormState(
    val editingProfileId: String? = null,
    val name: String = "",
    val baseUrl: String = "",
    val apiKey: String = "",
    val modelName: String = "",
    val supportsVision: Boolean = true,
    val isTesting: Boolean = false,
    val isSaving: Boolean = false,
    val testStatusMessage: String? = null,
    val testSucceeded: Boolean? = null,
    val errorMessage: String? = null,
) {
    val isEditMode: Boolean get() = editingProfileId != null

    override fun toString(): String =
        "AiProfileFormState(editingId=$editingProfileId, name=$name, baseUrl=$baseUrl, apiKey=***, model=$modelName, vision=$supportsVision)"
}

data class ProfileTestStatus(
    val isTesting: Boolean = false,
    val succeeded: Boolean? = null,
    val message: String? = null,
)

data class AiModelSettingsUiState(
    val config: AiProfilesConfig = AiProfilesConfig(),
    val showDecryptionResetNotice: Boolean = false,
    val editorForm: AiProfileFormState? = null,
    val profileTestStatuses: Map<String, ProfileTestStatus> = emptyMap(),
    val statusMessage: String? = null,
    val errorMessage: String? = null,
)

private data class AiSettingsLocalState(
    val editorForm: AiProfileFormState? = null,
    val profileTestStatuses: Map<String, ProfileTestStatus> = emptyMap(),
    val statusMessage: String? = null,
    val errorMessage: String? = null,
)

class AiModelSettingsViewModel(
    private val encryptedSettingsStore: EncryptedSettingsStore,
    private val openAiCompatibleClient: OpenAiCompatibleClient,
    private val clock: Clock,
) : ViewModel() {

    private val localState = MutableStateFlow(AiSettingsLocalState())
    private var editorTestJob: Job? = null
    private val cardTestJobs = mutableMapOf<String, Job>()

    private val profilesFlow = encryptedSettingsStore.observeAiProfiles()

    val uiState: StateFlow<AiModelSettingsUiState> = combine(
        profilesFlow,
        localState,
    ) { storeState, local ->
        AiModelSettingsUiState(
            config = storeState.config,
            showDecryptionResetNotice = storeState.wasClearedDueToDecryptionFailure || storeState.isCorrupted,
            editorForm = local.editorForm,
            profileTestStatuses = local.profileTestStatuses,
            statusMessage = local.statusMessage,
            errorMessage = local.errorMessage,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = AiModelSettingsUiState(),
    )

    init {
        viewModelScope.launch {
            encryptedSettingsStore.clearCorruptedAiProfilesIfNeeded()
        }
    }

    fun acknowledgeDecryptionResetNotice() {
        encryptedSettingsStore.acknowledgeAiDecryptionResetNotice()
    }

    fun clearFeedback() {
        localState.update { it.copy(statusMessage = null, errorMessage = null) }
    }

    fun openAddProfileDialog(preset: AiModelPreset = AiModelPreset.OPENAI) {
        cancelEditorTest()
        localState.update {
            it.copy(
                editorForm = AiProfileFormState(
                    editingProfileId = null,
                    name = preset.defaultProfileName,
                    baseUrl = preset.baseUrl,
                    apiKey = "",
                    modelName = preset.modelName,
                    supportsVision = preset.supportsVision,
                ),
                statusMessage = null,
                errorMessage = null,
            )
        }
    }

    fun openEditProfileDialog(profile: AiModelProfile) {
        cancelEditorTest()
        localState.update {
            it.copy(
                editorForm = AiProfileFormState(
                    editingProfileId = profile.id,
                    name = profile.name,
                    baseUrl = profile.baseUrl,
                    apiKey = profile.apiKey,
                    modelName = profile.modelName,
                    supportsVision = profile.supportsVision,
                ),
                statusMessage = null,
                errorMessage = null,
            )
        }
    }

    fun dismissProfileDialog() {
        cancelEditorTest()
        localState.update { it.copy(editorForm = null) }
    }

    fun applyPresetToForm(preset: AiModelPreset) {
        localState.update { state ->
            val form = state.editorForm ?: return@update state
            state.copy(
                editorForm = form.copy(
                    name = if (preset == AiModelPreset.CUSTOM) form.name else preset.defaultProfileName,
                    baseUrl = preset.baseUrl,
                    modelName = preset.modelName,
                    supportsVision = preset.supportsVision,
                    testStatusMessage = null,
                    testSucceeded = null,
                    errorMessage = null,
                ),
            )
        }
    }

    fun updateFormName(value: String) {
        updateForm { it.copy(name = value.take(32), errorMessage = null) }
    }

    fun updateFormBaseUrl(value: String) {
        updateForm { it.copy(baseUrl = value, testStatusMessage = null, testSucceeded = null, errorMessage = null) }
    }

    fun updateFormApiKey(value: String) {
        updateForm { it.copy(apiKey = value, testStatusMessage = null, testSucceeded = null, errorMessage = null) }
    }

    fun updateFormModelName(value: String) {
        updateForm { it.copy(modelName = value.take(80), testStatusMessage = null, testSucceeded = null, errorMessage = null) }
    }

    fun updateFormSupportsVision(enabled: Boolean) {
        updateForm { it.copy(supportsVision = enabled) }
    }

    fun testEditorConnection() {
        val currentForm = localState.value.editorForm ?: return
        val draftProfile = buildValidatedProfile(currentForm) ?: return

        cancelEditorTest()
        updateForm {
            it.copy(
                isTesting = true,
                testStatusMessage = null,
                testSucceeded = null,
                errorMessage = null,
            )
        }
        editorTestJob = viewModelScope.launch {
            try {
                when (val result = openAiCompatibleClient.testConnection(draftProfile)) {
                    is AiClientResult.Success -> {
                        val modelSuffix = result.model?.let { " · $it" }.orEmpty()
                        updateForm {
                            it.copy(
                                isTesting = false,
                                testSucceeded = true,
                                testStatusMessage = "连接成功（${result.latencyMs}ms$modelSuffix）",
                                errorMessage = null,
                            )
                        }
                    }
                    is AiClientResult.Failure -> {
                        updateForm {
                            it.copy(
                                isTesting = false,
                                testSucceeded = false,
                                testStatusMessage = result.userMessage,
                            )
                        }
                    }
                }
            } catch (e: CancellationException) {
                updateForm { it.copy(isTesting = false) }
                throw e
            }
        }
    }

    fun cancelEditorTest() {
        editorTestJob?.cancel()
        editorTestJob = null
        updateForm { it.copy(isTesting = false) }
    }

    fun saveEditorProfile() {
        val currentForm = localState.value.editorForm ?: return
        if (currentForm.isSaving) return
        val validated = buildValidatedProfile(currentForm) ?: return

        cancelEditorTest()
        updateForm { it.copy(isSaving = true, errorMessage = null) }
        viewModelScope.launch {
            try {
                encryptedSettingsStore.upsertAiProfile(validated)
                localState.update {
                    it.copy(
                        editorForm = null,
                        statusMessage = if (currentForm.isEditMode) {
                            "已更新模型配置「${validated.name}」"
                        } else {
                            "已保存模型配置「${validated.name}」"
                        },
                        errorMessage = null,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                updateForm { it.copy(isSaving = false, errorMessage = "加密保存失败，请重试") }
            }
        }
    }

    fun setDefaultProfile(profileId: String) {
        viewModelScope.launch {
            val ok = encryptedSettingsStore.setDefaultAiProfile(profileId)
            if (ok) {
                val name = uiState.value.config.profiles.firstOrNull { it.id == profileId }?.name.orEmpty()
                localState.update {
                    it.copy(statusMessage = "已将「$name」设为默认模型", errorMessage = null)
                }
            }
        }
    }

    fun setVisionProfile(profileId: String?) {
        viewModelScope.launch {
            val ok = encryptedSettingsStore.setVisionAiProfile(profileId)
            if (ok) {
                val msg = if (profileId == null) {
                    "已取消识图专用模型，截图将跟随默认模型"
                } else {
                    val name = uiState.value.config.profiles.firstOrNull { it.id == profileId }?.name.orEmpty()
                    "已将「$name」设为识图专用模型"
                }
                localState.update { it.copy(statusMessage = msg, errorMessage = null) }
            } else {
                localState.update { it.copy(errorMessage = "仅支持将开启识图能力的模型设为识图专用") }
            }
        }
    }

    fun deleteProfile(profileId: String) {
        cardTestJobs.remove(profileId)?.cancel()
        viewModelScope.launch {
            val name = uiState.value.config.profiles.firstOrNull { it.id == profileId }?.name.orEmpty()
            encryptedSettingsStore.deleteAiProfile(profileId)
            localState.update {
                it.copy(
                    profileTestStatuses = it.profileTestStatuses - profileId,
                    statusMessage = "已删除模型配置「$name」",
                    errorMessage = null,
                )
            }
        }
    }

    fun testProfileConnection(profile: AiModelProfile) {
        cardTestJobs.remove(profile.id)?.cancel()
        localState.update { state ->
            state.copy(
                profileTestStatuses = state.profileTestStatuses + (
                    profile.id to ProfileTestStatus(isTesting = true)
                    ),
                statusMessage = null,
                errorMessage = null,
            )
        }
        cardTestJobs[profile.id] = viewModelScope.launch {
            try {
                val status = when (val result = openAiCompatibleClient.testConnection(profile)) {
                    is AiClientResult.Success -> ProfileTestStatus(
                        isTesting = false,
                        succeeded = true,
                        message = "连接正常 · ${result.latencyMs}ms",
                    )
                    is AiClientResult.Failure -> ProfileTestStatus(
                        isTesting = false,
                        succeeded = false,
                        message = result.userMessage,
                    )
                }
                localState.update { state ->
                    state.copy(profileTestStatuses = state.profileTestStatuses + (profile.id to status))
                }
            } catch (e: CancellationException) {
                localState.update { state ->
                    state.copy(profileTestStatuses = state.profileTestStatuses - profile.id)
                }
                throw e
            } finally {
                cardTestJobs.remove(profile.id)
            }
        }
    }

    private fun buildValidatedProfile(form: AiProfileFormState): AiModelProfile? {
        val name = form.name.trim()
        val baseUrl = form.baseUrl.trim()
        val apiKey = form.apiKey.trim()
        val modelName = form.modelName.trim()

        val error = when {
            name.isEmpty() -> "请填写配置名称（如 DeepSeek 或 GPT-4o）"
            baseUrl.isEmpty() -> "请填写接口 Base URL"
            !OpenAiCompatibleClient.isValidHttpsBaseUrl(baseUrl) ->
                "接口地址必须是有效的 HTTPS URL（例如 https://api.openai.com/v1）"
            OpenAiCompatibleClient.validateApiKey(apiKey) == null ->
                "API Key 不能为空，且不能包含空格、换行或非 ASCII 字符"
            modelName.isEmpty() -> "请填写模型名称（Model ID）"
            else -> null
        }
        if (error != null) {
            updateForm { it.copy(errorMessage = error) }
            return null
        }

        return AiModelProfile(
            id = form.editingProfileId ?: UUID.randomUUID().toString(),
            name = name,
            baseUrl = baseUrl,
            apiKey = apiKey,
            modelName = modelName,
            supportsVision = form.supportsVision,
            createdAtEpochMillis = if (form.isEditMode) 0L else clock.millis(),
        )
    }

    private fun updateForm(transform: (AiProfileFormState) -> AiProfileFormState) {
        localState.update { state ->
            val current = state.editorForm ?: return@update state
            state.copy(editorForm = transform(current))
        }
    }
}
