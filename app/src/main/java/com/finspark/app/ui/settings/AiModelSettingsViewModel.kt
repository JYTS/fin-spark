package com.finspark.app.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.finspark.app.ai.client.AiClientResult
import com.finspark.app.ai.client.AiModelsListResult
import com.finspark.app.ai.client.OpenAiCompatibleClient
import com.finspark.app.data.local.prefs.AiChatMemoryConfig
import com.finspark.app.data.local.prefs.AiCustomRule
import com.finspark.app.data.local.prefs.AiCustomRulesConfig
import com.finspark.app.data.local.prefs.AiModelProfile
import com.finspark.app.data.local.prefs.AiProfilesConfig
import com.finspark.app.data.local.prefs.AiReasoningEffort
import com.finspark.app.data.local.prefs.AiRuleMutationResult
import com.finspark.app.data.local.prefs.EncryptedSettingsStore
import com.finspark.app.data.repository.AiRepository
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
    val commonModels: List<String>,
) {
    OPENAI(
        displayName = "OpenAI",
        defaultProfileName = "OpenAI GPT-5.6",
        baseUrl = "https://api.openai.com/v1",
        modelName = "gpt-5.6-luna",
        supportsVision = true,
        commonModels = listOf("gpt-5.6-luna", "gpt-5.6-terra", "gpt-5.6-sol", "gpt-5.4"),
    ),
    DEEPSEEK(
        displayName = "DeepSeek",
        defaultProfileName = "DeepSeek",
        baseUrl = "https://api.deepseek.com",
        modelName = "deepseek-flash",
        supportsVision = true,
        commonModels = listOf("deepseek-flash", "deepseek-v4-pro", "deepseek-chat", "deepseek-reasoner"),
    ),
    GEMINI(
        displayName = "Gemini",
        defaultProfileName = "Gemini 3.8 Flash",
        baseUrl = "https://generativelanguage.googleapis.com/v1beta/openai",
        modelName = "gemini-3.8-flash",
        supportsVision = true,
        commonModels = listOf("gemini-3.8-flash", "gemini-3.5-flash-lite", "gemini-4-neon", "gemini-4-carbon", "gemini-4-hydrogen"),
    ),
    CUSTOM(
        displayName = "自定义",
        defaultProfileName = "",
        baseUrl = "",
        modelName = "",
        supportsVision = true,
        commonModels = emptyList(),
    ),
}

data class AiProfileFormState(
    val editingProfileId: String? = null,
    val name: String = "",
    val baseUrl: String = "",
    val apiKey: String = "",
    val modelName: String = "",
    val supportsVision: Boolean = true,
    val reasoningEffort: AiReasoningEffort = AiReasoningEffort.DEFAULT,
    val isTesting: Boolean = false,
    val isSaving: Boolean = false,
    val isFetchingModels: Boolean = false,
    val fetchedModels: List<String> = emptyList(),
    val suggestedModels: List<String> = emptyList(),
    val fetchModelsMessage: String? = null,
    val fetchModelsFailed: Boolean = false,
    val testStatusMessage: String? = null,
    val testSucceeded: Boolean? = null,
    val errorMessage: String? = null,
) {
    val isEditMode: Boolean get() = editingProfileId != null

    override fun toString(): String =
        "AiProfileFormState(editingId=$editingProfileId, name=$name, baseUrl=$baseUrl, apiKey=***, model=$modelName, vision=$supportsVision, effort=$reasoningEffort)"
}

data class ProfileTestStatus(
    val isTesting: Boolean = false,
    val succeeded: Boolean? = null,
    val message: String? = null,
)

data class AiModelSettingsUiState(
    val config: AiProfilesConfig = AiProfilesConfig(),
    val chatMemoryConfig: AiChatMemoryConfig = AiChatMemoryConfig(),
    val customRules: List<AiCustomRule> = emptyList(),
    val showDecryptionResetNotice: Boolean = false,
    val editorForm: AiProfileFormState? = null,
    val profileTestStatuses: Map<String, ProfileTestStatus> = emptyMap(),
    val statusMessage: String? = null,
    val errorMessage: String? = null,
) {
    val enabledCustomRuleCount: Int
        get() = customRules.count { it.enabled && AiCustomRulesConfig.sanitizeContent(it.content).isNotEmpty() }
}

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
    private val aiRepository: AiRepository? = null,
) : ViewModel() {

    private val localState = MutableStateFlow(AiSettingsLocalState())
    private var editorTestJob: Job? = null
    private var editorTestSeq: Long = 0L
    private var modelFetchJob: Job? = null
    private var modelFetchSeq: Long = 0L
    private val cardTestJobs = mutableMapOf<String, Job>()
    private val cardTestSeqs = mutableMapOf<String, Long>()

    private val profilesFlow = encryptedSettingsStore.observeAiProfiles()
    private val chatMemoryConfigFlow = aiRepository?.observeChatMemoryConfig()
        ?: encryptedSettingsStore.observeAiChatMemoryConfig()
    private val customRulesFlow = encryptedSettingsStore.observeAiCustomRules()

    val uiState: StateFlow<AiModelSettingsUiState> = combine(
        profilesFlow,
        chatMemoryConfigFlow,
        customRulesFlow,
        localState,
    ) { storeState, memCfg, rulesCfg, local ->
        AiModelSettingsUiState(
            config = storeState.config,
            chatMemoryConfig = memCfg,
            customRules = rulesCfg.rules,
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

    fun updateChatMemoryConfig(maxSavedMessages: Int, contextWindowMessages: Int) {
        viewModelScope.launch {
            val saved = if (aiRepository != null) {
                aiRepository.updateChatMemoryConfig(
                    maxSavedMessages = maxSavedMessages,
                    contextWindowMessages = contextWindowMessages,
                )
            } else {
                encryptedSettingsStore.saveAiChatMemoryConfig(
                    AiChatMemoryConfig(
                        maxSavedMessages = maxSavedMessages,
                        contextWindowMessages = contextWindowMessages,
                    ),
                )
            }
            localState.update {
                it.copy(
                    statusMessage = "已更新对话记忆配置：保留 ${saved.maxSavedMessages} 条，携带上下文 ${saved.contextWindowMessages} 条",
                    errorMessage = null,
                )
            }
        }
    }

    fun addCustomRule(rawContent: String, onResult: (String?) -> Unit = {}) {
        viewModelScope.launch {
            val error = when (val res = encryptedSettingsStore.addAiCustomRule(rawContent, clock.millis())) {
                is AiRuleMutationResult.Success -> {
                    localState.update { it.copy(statusMessage = "已添加持久化 AI 规则", errorMessage = null) }
                    null
                }
                AiRuleMutationResult.BlankContent -> "规则内容不能为空"
                is AiRuleMutationResult.AlreadyExists -> "已存在相同规则"
                is AiRuleMutationResult.LimitReached -> "最多支持 ${res.maxRules} 条持久化规则"
                AiRuleMutationResult.NotFound -> "保存失败，请重试"
            }
            onResult(error)
        }
    }

    fun updateCustomRule(ruleId: String, rawContent: String, onResult: (String?) -> Unit = {}) {
        viewModelScope.launch {
            val error = when (val res = encryptedSettingsStore.updateAiCustomRuleContent(ruleId, rawContent)) {
                is AiRuleMutationResult.Success -> {
                    localState.update { it.copy(statusMessage = "已更新持久化 AI 规则", errorMessage = null) }
                    null
                }
                AiRuleMutationResult.BlankContent -> "规则内容不能为空"
                is AiRuleMutationResult.AlreadyExists -> "已存在相同规则"
                is AiRuleMutationResult.LimitReached -> "最多支持 ${res.maxRules} 条持久化规则"
                AiRuleMutationResult.NotFound -> "未找到该规则"
            }
            onResult(error)
        }
    }

    fun toggleCustomRule(ruleId: String, enabled: Boolean) {
        viewModelScope.launch {
            encryptedSettingsStore.setAiCustomRuleEnabled(ruleId, enabled)
        }
    }

    fun deleteCustomRule(ruleId: String) {
        viewModelScope.launch {
            if (encryptedSettingsStore.deleteAiCustomRule(ruleId)) {
                localState.update { it.copy(statusMessage = "已删除持久化 AI 规则", errorMessage = null) }
            }
        }
    }

    fun openAddProfileDialog(preset: AiModelPreset = AiModelPreset.OPENAI) {
        cancelEditorTest()
        cancelFetchModels()
        localState.update {
            it.copy(
                editorForm = AiProfileFormState(
                    editingProfileId = null,
                    name = preset.defaultProfileName,
                    baseUrl = preset.baseUrl,
                    apiKey = "",
                    modelName = preset.modelName,
                    supportsVision = preset.supportsVision,
                    reasoningEffort = AiReasoningEffort.DEFAULT,
                    suggestedModels = preset.commonModels,
                ),
                statusMessage = null,
                errorMessage = null,
            )
        }
    }

    fun openEditProfileDialog(profile: AiModelProfile) {
        cancelEditorTest()
        cancelFetchModels()
        val matchedPreset = AiModelPreset.entries.firstOrNull {
            it != AiModelPreset.CUSTOM &&
                profile.baseUrl.trim().startsWith(it.baseUrl.trimEnd('/'), ignoreCase = true)
        }
        localState.update {
            it.copy(
                editorForm = AiProfileFormState(
                    editingProfileId = profile.id,
                    name = profile.name,
                    baseUrl = profile.baseUrl,
                    apiKey = profile.apiKey,
                    modelName = profile.modelName,
                    supportsVision = profile.supportsVision,
                    reasoningEffort = profile.reasoningEffort,
                    suggestedModels = matchedPreset?.commonModels.orEmpty(),
                ),
                statusMessage = null,
                errorMessage = null,
            )
        }
    }

    fun dismissProfileDialog() {
        cancelEditorTest()
        cancelFetchModels()
        localState.update { it.copy(editorForm = null) }
    }

    fun applyPresetToForm(preset: AiModelPreset) {
        cancelEditorTest()
        cancelFetchModels()
        localState.update { state ->
            val form = state.editorForm ?: return@update state
            state.copy(
                editorForm = form.copy(
                    name = if (preset == AiModelPreset.CUSTOM) form.name else preset.defaultProfileName,
                    baseUrl = preset.baseUrl,
                    modelName = preset.modelName,
                    supportsVision = preset.supportsVision,
                    reasoningEffort = AiReasoningEffort.DEFAULT,
                    suggestedModels = preset.commonModels,
                    fetchedModels = emptyList(),
                    isFetchingModels = false,
                    fetchModelsMessage = null,
                    fetchModelsFailed = false,
                    isTesting = false,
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
        cancelEditorTest()
        cancelFetchModels()
        updateForm {
            it.copy(
                baseUrl = value,
                isTesting = false,
                isFetchingModels = false,
                fetchedModels = emptyList(),
                fetchModelsMessage = null,
                fetchModelsFailed = false,
                testStatusMessage = null,
                testSucceeded = null,
                errorMessage = null,
            )
        }
    }

    fun updateFormApiKey(value: String) {
        val previous = localState.value.editorForm
        cancelEditorTest()
        cancelFetchModels()
        updateForm {
            it.copy(
                apiKey = value,
                isTesting = false,
                isFetchingModels = false,
                fetchedModels = emptyList(),
                fetchModelsMessage = null,
                fetchModelsFailed = false,
                testStatusMessage = null,
                testSucceeded = null,
                errorMessage = null,
            )
        }
        // Automatically fetch live model list when pasting a full API key for official providers
        val baseUrl = previous?.baseUrl.orEmpty()
        val prevLen = previous?.apiKey?.trim()?.length ?: 0
        val newTrimmed = value.trim()
        if (
            OpenAiCompatibleClient.isOfficialAutoFetchBaseUrl(baseUrl) &&
            newTrimmed.length >= 20 &&
            (newTrimmed.length - prevLen) >= 12 &&
            OpenAiCompatibleClient.validateApiKey(newTrimmed) != null
        ) {
            fetchModelsForEditor()
        }
    }

    fun updateFormModelName(value: String) {
        cancelEditorTest()
        updateForm { it.copy(modelName = value.take(80), isTesting = false, testStatusMessage = null, testSucceeded = null, errorMessage = null) }
    }

    fun selectModelFromList(modelId: String) {
        cancelEditorTest()
        val inferredVision = OpenAiCompatibleClient.inferSupportsVision(modelId)
        updateForm {
            it.copy(
                modelName = modelId.take(80),
                supportsVision = inferredVision ?: it.supportsVision,
                isTesting = false,
                testStatusMessage = null,
                testSucceeded = null,
                errorMessage = null,
            )
        }
    }

    fun fetchModelsForEditor() {
        val currentForm = localState.value.editorForm ?: return
        val baseUrl = currentForm.baseUrl.trim()
        val apiKey = currentForm.apiKey.trim()
        if (baseUrl.isEmpty() || !openAiCompatibleClient.isAcceptableBaseUrl(baseUrl)) {
            updateForm {
                it.copy(
                    fetchModelsFailed = true,
                    fetchModelsMessage = "请先填写有效的 HTTPS Base URL",
                )
            }
            return
        }
        if (OpenAiCompatibleClient.validateApiKey(apiKey) == null) {
            updateForm {
                it.copy(
                    fetchModelsFailed = true,
                    fetchModelsMessage = "请先填写有效的 API Key 后再拉取模型列表",
                )
            }
            return
        }

        modelFetchJob?.cancel()
        val mySeq = ++modelFetchSeq
        updateForm {
            it.copy(
                isFetchingModels = true,
                fetchModelsMessage = null,
                fetchModelsFailed = false,
            )
        }
        modelFetchJob = viewModelScope.launch {
            try {
                when (val result = openAiCompatibleClient.fetchModels(baseUrl, apiKey)) {
                    is AiModelsListResult.Success -> {
                        if (modelFetchSeq != mySeq) return@launch
                        updateForm { form ->
                            val autoFillModel = form.modelName.ifBlank { result.models.firstOrNull().orEmpty() }
                            val inferred = if (form.modelName.isBlank() && autoFillModel.isNotBlank()) {
                                OpenAiCompatibleClient.inferSupportsVision(autoFillModel)
                            } else {
                                null
                            }
                            form.copy(
                                isFetchingModels = false,
                                fetchedModels = result.models,
                                modelName = autoFillModel,
                                supportsVision = inferred ?: form.supportsVision,
                                fetchModelsFailed = false,
                                fetchModelsMessage = "已拉取 ${result.models.size} 个可用模型",
                            )
                        }
                    }
                    is AiModelsListResult.Failure -> {
                        if (modelFetchSeq != mySeq) return@launch
                        updateForm {
                            it.copy(
                                isFetchingModels = false,
                                fetchModelsFailed = true,
                                fetchModelsMessage = result.userMessage,
                            )
                        }
                    }
                }
            } catch (e: CancellationException) {
                if (modelFetchSeq == mySeq) {
                    updateForm { it.copy(isFetchingModels = false) }
                }
                throw e
            } catch (_: Throwable) {
                if (modelFetchSeq == mySeq) {
                    updateForm {
                        it.copy(
                            isFetchingModels = false,
                            fetchModelsFailed = true,
                            fetchModelsMessage = "拉取模型列表失败，可手动填写 Model ID",
                        )
                    }
                }
            } finally {
                if (modelFetchSeq == mySeq) {
                    modelFetchJob = null
                }
            }
        }
    }

    fun cancelFetchModels() {
        modelFetchSeq++
        modelFetchJob?.cancel()
        modelFetchJob = null
        updateForm { it.copy(isFetchingModels = false) }
    }

    fun updateFormSupportsVision(enabled: Boolean) {
        updateForm { it.copy(supportsVision = enabled) }
    }

    fun updateFormReasoningEffort(effort: AiReasoningEffort) {
        cancelEditorTest()
        updateForm {
            it.copy(
                reasoningEffort = effort,
                isTesting = false,
                testStatusMessage = null,
                testSucceeded = null,
                errorMessage = null,
            )
        }
    }

    fun testEditorConnection() {
        val currentForm = localState.value.editorForm ?: return
        val draftProfile = buildValidatedProfile(currentForm) ?: return

        editorTestJob?.cancel()
        val mySeq = ++editorTestSeq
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
                        if (editorTestSeq != mySeq) return@launch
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
                        if (editorTestSeq != mySeq) return@launch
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
                if (editorTestSeq == mySeq) {
                    updateForm { it.copy(isTesting = false) }
                }
                throw e
            } finally {
                if (editorTestSeq == mySeq) {
                    editorTestJob = null
                }
            }
        }
    }

    fun cancelEditorTest() {
        editorTestSeq++
        editorTestJob?.cancel()
        editorTestJob = null
        updateForm { it.copy(isTesting = false) }
    }

    fun saveEditorProfile() {
        val currentForm = localState.value.editorForm ?: return
        if (currentForm.isSaving) return
        val validated = buildValidatedProfile(currentForm) ?: return

        cancelEditorTest()
        cancelFetchModels()
        // Cancel any in-flight card test & clear stale test status for the edited profile
        cardTestSeqs[validated.id] = (cardTestSeqs[validated.id] ?: 0L) + 1L
        cardTestJobs.remove(validated.id)?.cancel()

        updateForm { it.copy(isSaving = true, errorMessage = null) }
        viewModelScope.launch {
            try {
                encryptedSettingsStore.upsertAiProfile(validated)
                localState.update {
                    it.copy(
                        editorForm = null,
                        profileTestStatuses = it.profileTestStatuses - validated.id,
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
        cardTestSeqs[profileId] = (cardTestSeqs[profileId] ?: 0L) + 1L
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
        val mySeq = (cardTestSeqs[profile.id] ?: 0L) + 1L
        cardTestSeqs[profile.id] = mySeq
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
        val launchedJob = viewModelScope.launch {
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
                if (cardTestSeqs[profile.id] == mySeq) {
                    localState.update { state ->
                        state.copy(profileTestStatuses = state.profileTestStatuses + (profile.id to status))
                    }
                }
            } catch (e: CancellationException) {
                if (cardTestSeqs[profile.id] == mySeq) {
                    localState.update { state ->
                        state.copy(profileTestStatuses = state.profileTestStatuses - profile.id)
                    }
                }
                throw e
            } finally {
                if (cardTestSeqs[profile.id] == mySeq) {
                    cardTestJobs.remove(profile.id)
                }
            }
        }
        cardTestJobs[profile.id] = launchedJob
    }

    private fun buildValidatedProfile(form: AiProfileFormState): AiModelProfile? {
        val name = form.name.trim()
        val baseUrl = form.baseUrl.trim()
        val apiKey = form.apiKey.trim()
        val modelName = form.modelName.trim()

        val error = when {
            name.isEmpty() -> "请填写配置名称（如 DeepSeek 或 GPT-5.6）"
            baseUrl.isEmpty() -> "请填写接口 Base URL"
            !openAiCompatibleClient.isAcceptableBaseUrl(baseUrl) ->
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
            reasoningEffort = form.reasoningEffort,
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
