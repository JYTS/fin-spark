package com.finspark.app.ui.ai

import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.ui.graphics.ImageBitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.finspark.app.ai.client.AiClientResult
import com.finspark.app.ai.client.OpenAiCompatibleClient
import com.finspark.app.ai.image.ScreenshotProcessResult
import com.finspark.app.ai.image.ScreenshotProcessor
import com.finspark.app.ai.parser.AiParseResult
import com.finspark.app.ai.parser.AiParsedRecordDraft
import com.finspark.app.ai.parser.AiRecordParser
import com.finspark.app.ai.parser.CategorySuggestion
import com.finspark.app.data.local.prefs.AiCustomRule
import com.finspark.app.data.local.prefs.AiCustomRulesConfig
import com.finspark.app.data.local.prefs.AiProfilesConfig
import com.finspark.app.data.local.prefs.AiRuleMutationResult
import com.finspark.app.data.local.prefs.EncryptedSettingsStore
import com.finspark.app.data.repository.CategoryRepository
import com.finspark.app.data.repository.CreateCategoryResult
import com.finspark.app.data.repository.NewTransactionDraft
import com.finspark.app.data.repository.RestoreCategoryResult
import com.finspark.app.data.repository.SaveBatchResult
import com.finspark.app.data.repository.SaveTransactionResult
import com.finspark.app.data.repository.TagMutationResult
import com.finspark.app.data.repository.TagRepository
import com.finspark.app.data.repository.TransactionRepository
import com.finspark.app.domain.calculator.AmountInputReducer
import com.finspark.app.domain.calculator.LedgerDateTimeHelper
import com.finspark.app.domain.model.Category
import com.finspark.app.domain.model.Tag
import com.finspark.app.domain.model.TransactionSource
import com.finspark.app.domain.model.TransactionType
import java.time.Clock
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class AiRecordInputMode {
    TEXT,
    IMAGE,
}

data class EditableAiDraft(
    val draftKey: String,
    val type: TransactionType,
    val amountInput: String, // Pure decimal yuan string edited by user (parsed via BigDecimal -> Long cents)
    val categoryId: Long,
    val date: LocalDate,
    val time: LocalTime? = null,
    val note: String,
    val selectedTagIds: Set<Long> = emptySet(),
    val suggestedNewTagNames: List<String> = emptyList(),
    val categorySuggestion: CategorySuggestion? = null,
    val source: TransactionSource,
    val rawContent: String?,
) {
    val parsedAmountCents: Long?
        get() = AiRecordParser.parseAmountCentsStrict(amountInput)
}

data class AiRecordUiState(
    val inputMode: AiRecordInputMode = AiRecordInputMode.TEXT,
    val textInput: String = "",
    val imageHintInput: String = "",
    val selectedImageUri: Uri? = null,
    val hasInMemoryImage: Boolean = false,
    val selectedImageThumbnail: ImageBitmap? = null,
    val isLoadingThumbnail: Boolean = false,
    val isParsing: Boolean = false,
    val isCommitting: Boolean = false,
    val drafts: List<EditableAiDraft> = emptyList(),
    val activeExpenseCategories: List<Category> = emptyList(),
    val activeIncomeCategories: List<Category> = emptyList(),
    val allTags: List<Tag> = emptyList(),
    val aiConfig: AiProfilesConfig = AiProfilesConfig(),
    val customRules: List<AiCustomRule> = emptyList(),
    val errorMessage: String? = null,
    val inlineNotice: String? = null,
    val today: LocalDate = LocalDate.now(),
) {
    val hasTextProfile: Boolean get() = aiConfig.resolveTextProfile() != null
    val hasVisionProfile: Boolean get() = aiConfig.resolveVisionProfile() != null
    val textProfileName: String? get() = aiConfig.resolveTextProfile()?.name
    val visionProfileName: String? get() = aiConfig.resolveVisionProfile()?.name
    val enabledCustomRuleCount: Int
        get() = customRules.count { it.enabled && AiCustomRulesConfig.sanitizeContent(it.content).isNotEmpty() }
    val hasDrafts: Boolean get() = drafts.isNotEmpty()
    val allDraftsValid: Boolean
        get() = drafts.isNotEmpty() && drafts.all { it.parsedAmountCents != null }
}

private data class AiRecordLocalState(
    val inputMode: AiRecordInputMode = AiRecordInputMode.TEXT,
    val textInput: String = "",
    val imageHintInput: String = "",
    val selectedImageUri: Uri? = null,
    val hasInMemoryImage: Boolean = false,
    val selectedImageThumbnail: ImageBitmap? = null,
    val isLoadingThumbnail: Boolean = false,
    val isParsing: Boolean = false,
    val isCommitting: Boolean = false,
    val drafts: List<EditableAiDraft> = emptyList(),
    val errorMessage: String? = null,
    val inlineNotice: String? = null,
)

class AiRecordViewModel(
    private val encryptedSettingsStore: EncryptedSettingsStore,
    private val openAiCompatibleClient: OpenAiCompatibleClient,
    private val screenshotProcessor: ScreenshotProcessor,
    private val aiRecordParser: AiRecordParser,
    private val categoryRepository: CategoryRepository,
    private val tagRepository: TagRepository,
    private val transactionRepository: TransactionRepository,
    private val clock: Clock,
    private val zoneId: ZoneId,
) : ViewModel() {

    private val localState = MutableStateFlow(AiRecordLocalState())
    var textInputState by mutableStateOf("")
        private set
    var imageHintInputState by mutableStateOf("")
        private set
    val draftAmountStates: SnapshotStateMap<String, String> = mutableStateMapOf()
    val draftNoteStates: SnapshotStateMap<String, String> = mutableStateMapOf()
    private var activeParseJob: Job? = null
    private var parseSeq: Long = 0L
    private var thumbnailJob: Job? = null

    private val allExpenseCategoriesFlow: StateFlow<List<Category>> =
        categoryRepository.observeAllByType(TransactionType.EXPENSE)
            .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val allIncomeCategoriesFlow: StateFlow<List<Category>> =
        categoryRepository.observeAllByType(TransactionType.INCOME)
            .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val allTagsFlow: StateFlow<List<Tag>> =
        tagRepository.observeAll()
            .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val aiProfilesFlow = encryptedSettingsStore.observeAiProfiles()
        .stateIn(viewModelScope, SharingStarted.Eagerly, com.finspark.app.data.local.prefs.AiProfilesState())

    private val aiCustomRulesFlow = encryptedSettingsStore.observeAiCustomRules()
        .stateIn(viewModelScope, SharingStarted.Eagerly, AiCustomRulesConfig())

    private data class CatalogSnapshot(
        val allExpenses: List<Category>,
        val allIncomes: List<Category>,
        val allTags: List<Tag>,
    )

    private val catalogFlow = combine(
        allExpenseCategoriesFlow,
        allIncomeCategoriesFlow,
        allTagsFlow,
    ) { allExpenses, allIncomes, tags ->
        CatalogSnapshot(allExpenses, allIncomes, tags)
    }

    val uiState: StateFlow<AiRecordUiState> = combine(
        localState,
        catalogFlow,
        aiProfilesFlow,
        aiCustomRulesFlow,
    ) { local, catalog, profilesState, rulesConfig ->
        val activeExpenses = catalog.allExpenses.filter { !it.isArchived }
        val activeIncomes = catalog.allIncomes.filter { !it.isArchived }
        AiRecordUiState(
            inputMode = local.inputMode,
            textInput = local.textInput,
            imageHintInput = local.imageHintInput,
            selectedImageUri = local.selectedImageUri,
            hasInMemoryImage = local.hasInMemoryImage,
            selectedImageThumbnail = local.selectedImageThumbnail,
            isLoadingThumbnail = local.isLoadingThumbnail,
            isParsing = local.isParsing,
            isCommitting = local.isCommitting,
            drafts = local.drafts,
            activeExpenseCategories = activeExpenses,
            activeIncomeCategories = activeIncomes,
            allTags = catalog.allTags,
            aiConfig = profilesState.config,
            customRules = rulesConfig.rules,
            errorMessage = local.errorMessage,
            inlineNotice = local.inlineNotice,
            today = currentLocalDate(),
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = AiRecordUiState(today = currentLocalDate()),
    )

    private fun currentLocalDate(): LocalDate =
        LedgerDateTimeHelper.epochMillisToLocalDate(clock.millis(), zoneId)

    fun setInputMode(mode: AiRecordInputMode) {
        localState.update {
            if (it.inputMode == mode) it else it.copy(inputMode = mode, errorMessage = null)
        }
    }

    fun updateTextInput(text: String) {
        val sanitized = text.take(1000)
        textInputState = sanitized
        localState.update { it.copy(textInput = sanitized, errorMessage = null, inlineNotice = null) }
    }

    fun updateImageHint(text: String) {
        val sanitized = text.take(200)
        imageHintInputState = sanitized
        localState.update { it.copy(imageHintInput = sanitized, errorMessage = null) }
    }

    private var pendingImageBytes: ByteArray? = null

    fun selectScreenshotUri(uri: Uri?) {
        thumbnailJob?.cancel()
        pendingImageBytes = null
        if (uri == null) {
            localState.update {
                it.copy(
                    selectedImageUri = null,
                    hasInMemoryImage = false,
                    selectedImageThumbnail = null,
                    isLoadingThumbnail = false,
                    errorMessage = null,
                )
            }
            return
        }
        localState.update {
            it.copy(
                inputMode = AiRecordInputMode.IMAGE,
                selectedImageUri = uri,
                hasInMemoryImage = false,
                selectedImageThumbnail = null,
                isLoadingThumbnail = true,
                errorMessage = null,
                inlineNotice = null,
            )
        }
        thumbnailJob = viewModelScope.launch {
            val thumb = screenshotProcessor.decodeThumbnail(uri)
            localState.update { state ->
                if (state.selectedImageUri != uri) {
                    state
                } else {
                    state.copy(selectedImageThumbnail = thumb, isLoadingThumbnail = false)
                }
            }
        }
    }

    fun parseText() {
        val rawText = localState.value.textInput.trim()
        if (rawText.isEmpty()) {
            localState.update { it.copy(errorMessage = "请先输入一句话账单描述，例如「午饭牛肉面 32，打车 18」") }
            return
        }
        val profile = aiProfilesFlow.value.config.resolveTextProfile()
        if (profile == null) {
            localState.update { it.copy(errorMessage = "尚未配置 AI 模型，请先前往「设置 → AI 模型配置」添加") }
            return
        }

        val mySeq = acquireParsingLock() ?: return

        activeParseJob = viewModelScope.launch {
            try {
                val allExpenses = allExpenseCategoriesFlow.value
                val allIncomes = allIncomeCategoriesFlow.value
                val activeExpenses = allExpenses.filter { !it.isArchived }
                val activeIncomes = allIncomes.filter { !it.isArchived }
                val today = currentLocalDate()
                val customRules = encryptedSettingsStore.getAiCustomRules().enabledRules

                val messages = aiRecordParser.buildTextMessages(
                    userText = rawText,
                    activeExpenseCategories = activeExpenses,
                    activeIncomeCategories = activeIncomes,
                    today = today,
                    existingTags = allTagsFlow.value,
                    customRules = customRules,
                )
                when (val result = openAiCompatibleClient.chatCompletion(profile, messages)) {
                    is AiClientResult.Failure -> {
                        if (parseSeq == mySeq) {
                            localState.update { it.copy(isParsing = false, errorMessage = result.userMessage) }
                        }
                    }
                    is AiClientResult.Success -> {
                        if (parseSeq == mySeq) {
                            handleParseResponse(
                                content = result.content,
                                source = TransactionSource.AI_TEXT,
                                rawContent = rawText,
                                allExpenses = allExpenses,
                                allIncomes = allIncomes,
                                today = today,
                            )
                        }
                    }
                }
            } catch (e: CancellationException) {
                if (parseSeq == mySeq) {
                    localState.update { it.copy(isParsing = false) }
                }
                throw e
            } catch (_: Throwable) {
                if (parseSeq == mySeq) {
                    localState.update { it.copy(isParsing = false, errorMessage = "AI 解析发生异常，请重试") }
                }
            } finally {
                if (parseSeq == mySeq) {
                    activeParseJob = null
                }
            }
        }
    }

    fun parseScreenshot() {
        val uri = localState.value.selectedImageUri
        val inMemoryBytes = pendingImageBytes
        if (uri == null && inMemoryBytes == null) {
            localState.update { it.copy(errorMessage = "请先从相册选择一张账单或支付截图") }
            return
        }
        val profile = aiProfilesFlow.value.config.resolveVisionProfile()
        if (profile == null) {
            val hint = if (aiProfilesFlow.value.config.profiles.isEmpty()) {
                "尚未配置 AI 模型，请先前往「设置 → AI 模型配置」添加支持识图的模型"
            } else {
                "当前默认模型未开启识图能力且未指定识图专用模型，请前往「设置 → AI 模型配置」调整"
            }
            localState.update { it.copy(errorMessage = hint) }
            return
        }

        val mySeq = acquireParsingLock() ?: return

        val optionalHint = localState.value.imageHintInput
        activeParseJob = viewModelScope.launch {
            try {
                val proc = if (uri != null) {
                    screenshotProcessor.processUri(uri)
                } else {
                    screenshotProcessor.processBytes(inMemoryBytes!!)
                }
                val processed = when (proc) {
                    is ScreenshotProcessResult.Success -> proc.screenshot
                    is ScreenshotProcessResult.Failure -> {
                        if (parseSeq == mySeq) {
                            localState.update { it.copy(isParsing = false, errorMessage = proc.userMessage) }
                        }
                        return@launch
                    }
                }

                val allExpenses = allExpenseCategoriesFlow.value
                val allIncomes = allIncomeCategoriesFlow.value
                val activeExpenses = allExpenses.filter { !it.isArchived }
                val activeIncomes = allIncomes.filter { !it.isArchived }
                val today = currentLocalDate()
                val customRules = encryptedSettingsStore.getAiCustomRules().enabledRules

                val messages = aiRecordParser.buildImageMessages(
                    imageDataUri = processed.base64DataUri,
                    optionalHint = optionalHint,
                    activeExpenseCategories = activeExpenses,
                    activeIncomeCategories = activeIncomes,
                    today = today,
                    existingTags = allTagsFlow.value,
                    customRules = customRules,
                )
                when (val result = openAiCompatibleClient.chatCompletion(profile, messages)) {
                    is AiClientResult.Failure -> {
                        if (parseSeq == mySeq) {
                            localState.update { it.copy(isParsing = false, errorMessage = result.userMessage) }
                        }
                    }
                    is AiClientResult.Success -> {
                        if (parseSeq == mySeq) {
                            handleParseResponse(
                                content = result.content,
                                source = TransactionSource.AI_IMAGE,
                                rawContent = null, // Contract: AI_IMAGE NEVER stores base64 in rawContent
                                allExpenses = allExpenses,
                                allIncomes = allIncomes,
                                today = today,
                            )
                        }
                    }
                }
            } catch (e: CancellationException) {
                if (parseSeq == mySeq) {
                    localState.update { it.copy(isParsing = false) }
                }
                throw e
            } catch (_: Throwable) {
                if (parseSeq == mySeq) {
                    localState.update { it.copy(isParsing = false, errorMessage = "AI 解析发生异常，请重试") }
                }
            } finally {
                if (parseSeq == mySeq) {
                    activeParseJob = null
                }
            }
        }
    }

    /**
     * Cold-start-safe auto-parse for system `ACTION_SEND` `content://` image URIs.
     * Suspends to load fresh AI profiles, categories, and tags instead of reading uninitialized `.value`.
     */
    fun selectAndAutoParseImage(uri: Uri) {
        val mySeq = acquireParsingLockForPreempt() ?: return
        thumbnailJob?.cancel()
        pendingImageBytes = null
        localState.update {
            it.copy(
                inputMode = AiRecordInputMode.IMAGE,
                selectedImageUri = uri,
                hasInMemoryImage = false,
                selectedImageThumbnail = null,
                isLoadingThumbnail = true,
                drafts = emptyList(),
                errorMessage = null,
                inlineNotice = null,
            )
        }
        activeParseJob = viewModelScope.launch {
            try {
                val thumb = screenshotProcessor.decodeThumbnail(uri)
                if (parseSeq == mySeq) {
                    localState.update {
                        it.copy(
                            selectedImageThumbnail = thumb,
                            isLoadingThumbnail = false,
                        )
                    }
                }
                val proc = screenshotProcessor.processUri(uri)
                runAutoImageParse(mySeq = mySeq, proc = proc)
            } catch (e: CancellationException) {
                if (parseSeq == mySeq) {
                    localState.update { it.copy(isParsing = false, isLoadingThumbnail = false) }
                }
                throw e
            } catch (_: Throwable) {
                if (parseSeq == mySeq) {
                    localState.update {
                        it.copy(
                            isParsing = false,
                            isLoadingThumbnail = false,
                            errorMessage = "截图解析发生异常，请重试",
                        )
                    }
                }
            } finally {
                if (parseSeq == mySeq) {
                    activeParseJob = null
                }
            }
        }
    }

    /**
     * Cold-start-safe auto-parse for in-memory screenshot JPEG bytes (Option C on-demand screenshot).
     */
    fun selectAndAutoParseImageBytes(rawBytes: ByteArray) {
        val mySeq = acquireParsingLockForPreempt() ?: return
        thumbnailJob?.cancel()
        pendingImageBytes = rawBytes
        localState.update {
            it.copy(
                inputMode = AiRecordInputMode.IMAGE,
                selectedImageUri = null,
                hasInMemoryImage = true,
                selectedImageThumbnail = null,
                isLoadingThumbnail = true,
                drafts = emptyList(),
                errorMessage = null,
                inlineNotice = null,
            )
        }
        activeParseJob = viewModelScope.launch {
            try {
                val thumb = screenshotProcessor.decodeThumbnail(rawBytes)
                if (parseSeq == mySeq) {
                    localState.update {
                        it.copy(
                            selectedImageThumbnail = thumb,
                            isLoadingThumbnail = false,
                        )
                    }
                }
                val proc = screenshotProcessor.processBytes(rawBytes)
                runAutoImageParse(mySeq = mySeq, proc = proc)
            } catch (e: CancellationException) {
                if (parseSeq == mySeq) {
                    localState.update { it.copy(isParsing = false, isLoadingThumbnail = false) }
                }
                throw e
            } catch (_: Throwable) {
                if (parseSeq == mySeq) {
                    localState.update {
                        it.copy(
                            isParsing = false,
                            isLoadingThumbnail = false,
                            errorMessage = "截图解析发生异常，请重试",
                        )
                    }
                }
            } finally {
                if (parseSeq == mySeq) {
                    activeParseJob = null
                }
            }
        }
    }

    private suspend fun runAutoImageParse(
        mySeq: Long,
        proc: ScreenshotProcessResult,
    ) {
        val processed = when (proc) {
            is ScreenshotProcessResult.Success -> proc.screenshot
            is ScreenshotProcessResult.Failure -> {
                if (parseSeq == mySeq) {
                    localState.update { it.copy(isParsing = false, errorMessage = proc.userMessage) }
                }
                return
            }
        }

        val freshAiConfig = encryptedSettingsStore.getAiProfiles().config
        val profile = freshAiConfig.resolveVisionProfile()
        if (profile == null) {
            if (parseSeq == mySeq) {
                val hint = if (freshAiConfig.profiles.isEmpty()) {
                    "尚未配置支持识图的 AI 模型，请前往「设置 → AI 模型配置」添加，或一键切到手动键盘补记"
                } else {
                    "当前默认模型未开启识图能力且未指定识图专用模型，请前往配置或切到手动键盘补记"
                }
                localState.update {
                    it.copy(
                        isParsing = false,
                        errorMessage = null,
                        inlineNotice = hint,
                    )
                }
            }
            return
        }

        val allExpenses = categoryRepository.observeAllByType(TransactionType.EXPENSE).first()
        val allIncomes = categoryRepository.observeAllByType(TransactionType.INCOME).first()
        val allTags = tagRepository.observeAll().first()
        val activeExpenses = allExpenses.filter { !it.isArchived }
        val activeIncomes = allIncomes.filter { !it.isArchived }
        val today = currentLocalDate()
        val customRules = encryptedSettingsStore.getAiCustomRules().enabledRules
        val messages = aiRecordParser.buildImageMessages(
            imageDataUri = processed.base64DataUri,
            optionalHint = localState.value.imageHintInput,
            activeExpenseCategories = activeExpenses,
            activeIncomeCategories = activeIncomes,
            today = today,
            existingTags = allTags,
            customRules = customRules,
        )

        when (val result = openAiCompatibleClient.chatCompletion(profile, messages)) {
            is AiClientResult.Failure -> {
                if (parseSeq == mySeq) {
                    localState.update { it.copy(isParsing = false, errorMessage = result.userMessage) }
                }
            }
            is AiClientResult.Success -> {
                if (parseSeq == mySeq) {
                    handleParseResponse(
                        content = result.content,
                        source = TransactionSource.AI_IMAGE,
                        rawContent = null,
                        allExpenses = allExpenses,
                        allIncomes = allIncomes,
                        today = today,
                        existingTags = allTags,
                    )
                }
            }
        }
    }

    fun cancelParsing() {
        parseSeq++
        activeParseJob?.cancel()
        activeParseJob = null
        localState.update {
            it.copy(
                isParsing = false,
                isLoadingThumbnail = false,
                inlineNotice = "已取消本次 AI 解析",
            )
        }
    }

    fun clearDrafts() {
        if (localState.value.isCommitting) return
        draftAmountStates.clear()
        draftNoteStates.clear()
        localState.update {
            it.copy(
                drafts = emptyList(),
                errorMessage = null,
                inlineNotice = null,
            )
        }
    }

    fun updateDraftType(draftKey: String, newType: TransactionType) {
        if (localState.value.isCommitting) return
        val activePool = if (newType == TransactionType.INCOME) {
            allIncomeCategoriesFlow.value.filter { !it.isArchived }
        } else {
            allExpenseCategoriesFlow.value.filter { !it.isArchived }
        }
        val fallbackCatId = activePool.firstOrNull()?.id ?: return

        updateDraft(draftKey) { draft ->
            if (draft.type == newType) {
                draft
            } else {
                draft.copy(
                    type = newType,
                    categoryId = fallbackCatId,
                    categorySuggestion = null, // Clear cross-type suggestion to prevent mismatch
                )
            }
        }
    }

    fun updateDraftAmount(draftKey: String, rawAmount: String) {
        // Allow digits and at most one decimal dot while typing
        val filtered = buildString {
            var seenDot = false
            for (ch in rawAmount) {
                if (ch.isDigit()) {
                    append(ch)
                } else if (ch == '.' && !seenDot) {
                    seenDot = true
                    append(ch)
                }
            }
        }.take(12)
        draftAmountStates[draftKey] = filtered
        updateDraft(draftKey) { it.copy(amountInput = filtered) }
    }

    fun updateDraftCategory(draftKey: String, categoryId: Long) {
        updateDraft(draftKey) { it.copy(categoryId = categoryId, categorySuggestion = null) }
    }

    fun updateDraftDate(draftKey: String, date: LocalDate) {
        updateDraft(draftKey) { it.copy(date = date) }
    }

    fun updateDraftNote(draftKey: String, note: String) {
        val sanitized = note.take(120)
        draftNoteStates[draftKey] = sanitized
        updateDraft(draftKey) { it.copy(note = sanitized) }
    }

    fun toggleDraftTag(draftKey: String, tagId: Long) {
        updateDraft(draftKey) { draft ->
            val next = if (tagId in draft.selectedTagIds) {
                draft.selectedTagIds - tagId
            } else {
                draft.selectedTagIds + tagId
            }
            draft.copy(selectedTagIds = next)
        }
    }

    fun removeSuggestedTag(draftKey: String, tagName: String) {
        val targetLower = tagName.trim().lowercase()
        updateDraft(draftKey) { draft ->
            draft.copy(
                suggestedNewTagNames = draft.suggestedNewTagNames.filterNot {
                    it.trim().lowercase() == targetLower
                },
            )
        }
    }

    fun createAndSelectTagForDraft(
        draftKey: String,
        rawTagName: String,
        onError: (String) -> Unit,
        onDone: () -> Unit,
    ) {
        if (localState.value.isCommitting) return
        viewModelScope.launch {
            when (val res = tagRepository.createTag(rawTagName)) {
                is TagMutationResult.Success -> {
                    val createdLower = res.tag.name.trim().lowercase()
                    updateDraft(draftKey) {
                        it.copy(
                            selectedTagIds = it.selectedTagIds + res.tag.id,
                            suggestedNewTagNames = it.suggestedNewTagNames.filterNot { name ->
                                name.trim().lowercase() == createdLower
                            },
                        )
                    }
                    onDone()
                }
                is TagMutationResult.AlreadyExists -> {
                    val existingLower = res.existing.name.trim().lowercase()
                    updateDraft(draftKey) {
                        it.copy(
                            selectedTagIds = it.selectedTagIds + res.existing.id,
                            suggestedNewTagNames = it.suggestedNewTagNames.filterNot { name ->
                                name.trim().lowercase() == existingLower
                            },
                        )
                    }
                    onDone()
                }
                TagMutationResult.BlankName -> onError("标签名称不能为空")
                TagMutationResult.NotFound -> onError("标签保存失败")
            }
        }
    }

    fun removeDraft(draftKey: String) {
        if (localState.value.isCommitting) return
        localState.update { state ->
            state.copy(
                drafts = state.drafts.filterNot { it.draftKey == draftKey },
                errorMessage = null,
            )
        }
    }

    /**
     * Opt-in adoption of AI's suggested new category (or restoring a matching archived category).
     * Backfills all drafts in the current batch matching BOTH `type` and the same suggestion.
     */
    fun adoptCategorySuggestion(draftKey: String) {
        if (localState.value.isCommitting) return
        val targetDraft = localState.value.drafts.firstOrNull { it.draftKey == draftKey } ?: return
        val suggestion = targetDraft.categorySuggestion ?: return
        val draftType = targetDraft.type

        viewModelScope.launch {
            val resolvedCategoryId: Long? = when (suggestion) {
                is CategorySuggestion.RestoreArchived -> {
                    when (categoryRepository.restoreCategory(suggestion.category.id)) {
                        RestoreCategoryResult.Success -> suggestion.category.id
                        RestoreCategoryResult.NotFound -> null
                    }
                }
                is CategorySuggestion.CreateNew -> {
                    val iconKey = if (draftType == TransactionType.INCOME) "other_income" else "other_expense"
                    when (
                        val created = categoryRepository.createCategory(
                            type = draftType,
                            rawName = suggestion.suggestedName,
                            iconKey = iconKey,
                            colorArgb = CategoryRepository.DEFAULT_CATEGORY_COLOR_ARGB,
                        )
                    ) {
                        is CreateCategoryResult.Success -> created.category.id
                        is CreateCategoryResult.AlreadyExists -> created.existing.id
                        is CreateCategoryResult.ArchivedConflict -> {
                            categoryRepository.restoreCategory(created.existing.id)
                            created.existing.id
                        }
                        CreateCategoryResult.BlankName -> null
                    }
                }
            }

            if (resolvedCategoryId == null) {
                localState.update { it.copy(errorMessage = "采纳建议分类失败，请手动选择分类") }
                return@launch
            }

            localState.update { state ->
                if (state.isCommitting) return@update state
                val updatedDrafts = state.drafts.map { item ->
                    if (item.type == draftType && item.categorySuggestion == suggestion) {
                        item.copy(categoryId = resolvedCategoryId, categorySuggestion = null)
                    } else {
                        item
                    }
                }
                val label = when (suggestion) {
                    is CategorySuggestion.CreateNew -> "已新建并选用分类「${suggestion.suggestedName}」"
                    is CategorySuggestion.RestoreArchived -> "已恢复并选用分类「${suggestion.category.name}」"
                }
                state.copy(drafts = updatedDrafts, inlineNotice = label, errorMessage = null)
            }
        }
    }

    /**
     * Atomically commits all editable drafts into Room inside a single transaction.
     * Never writes silently; invoked strictly on user tapping 「确认入账」.
     */
    fun commitAllDrafts(
        onCommitted: (count: Int, latestMonth: YearMonth) -> Unit,
    ) {
        val currentDrafts = localState.value.drafts
        if (currentDrafts.isEmpty()) return

        // Validate every draft amount before acquiring commit lock
        val validatedAmounts = mutableListOf<Long>()
        currentDrafts.forEachIndexed { idx, draft ->
            val cents = draft.parsedAmountCents
            if (cents == null) {
                localState.update {
                    it.copy(errorMessage = "第 ${idx + 1} 笔草稿金额无效（需大于 ¥0.00 且最多两位小数）")
                }
                return
            }
            validatedAmounts.add(cents)
        }

        var acquired = false
        localState.update { state ->
            if (state.isCommitting || state.isParsing) {
                state
            } else {
                acquired = true
                state.copy(isCommitting = true, errorMessage = null)
            }
        }
        if (!acquired) return

        viewModelScope.launch {
            try {
                // Materialize any AI-suggested tags that don't exist yet
                val existingTagsByLower = allTagsFlow.value.associateBy { it.name.trim().lowercase() }.toMutableMap()
                val batchDrafts = currentDrafts.mapIndexed { idx, draft ->
                    val resolvedTags = draft.selectedTagIds.toMutableSet()
                    for (tagName in draft.suggestedNewTagNames) {
                        val lower = tagName.trim().lowercase()
                        val existing = existingTagsByLower[lower]
                        if (existing != null) {
                            resolvedTags.add(existing.id)
                        } else {
                            when (val created = tagRepository.createTag(tagName)) {
                                is TagMutationResult.Success -> {
                                    existingTagsByLower[lower] = created.tag
                                    resolvedTags.add(created.tag.id)
                                }
                                is TagMutationResult.AlreadyExists -> {
                                    existingTagsByLower[lower] = created.existing
                                    resolvedTags.add(created.existing.id)
                                }
                                else -> Unit
                            }
                        }
                    }

                    val occurredAt = if (draft.time != null) {
                        draft.date.atTime(draft.time).atZone(zoneId).toInstant().toEpochMilli()
                    } else {
                        LedgerDateTimeHelper.combineDateWithReferenceTime(
                            date = draft.date,
                            referenceInstant = clock.instant(),
                            zoneId = zoneId,
                        )
                    }

                    NewTransactionDraft(
                        amountCents = validatedAmounts[idx],
                        type = draft.type,
                        categoryId = draft.categoryId,
                        note = draft.note.trim().take(120),
                        occurredAt = occurredAt,
                        tagIds = resolvedTags,
                        source = draft.source,
                        rawContent = if (draft.source == TransactionSource.AI_IMAGE) null else draft.rawContent,
                    )
                }

                when (val batchResult = transactionRepository.createTransactionsBatch(batchDrafts)) {
                    is SaveBatchResult.Success -> {
                        val latestOccurredAt = batchDrafts.maxOf { it.occurredAt }
                        val latestMonth = LedgerDateTimeHelper.epochMillisToYearMonth(latestOccurredAt, zoneId)
                        val committedCount = batchResult.transactionIds.size
                        val hadTextSource = batchDrafts.any { it.source == TransactionSource.AI_TEXT }
                        val hadImageSource = batchDrafts.any { it.source == TransactionSource.AI_IMAGE }
                        if (hadTextSource) textInputState = ""
                        if (hadImageSource) {
                            thumbnailJob?.cancel()
                            thumbnailJob = null
                            pendingImageBytes = null
                            imageHintInputState = ""
                        }
                        draftAmountStates.clear()
                        draftNoteStates.clear()
                        localState.update {
                            it.copy(
                                isCommitting = false,
                                drafts = emptyList(),
                                textInput = if (hadTextSource) "" else it.textInput,
                                selectedImageUri = if (hadImageSource) null else it.selectedImageUri,
                                hasInMemoryImage = if (hadImageSource) false else it.hasInMemoryImage,
                                selectedImageThumbnail = if (hadImageSource) null else it.selectedImageThumbnail,
                                isLoadingThumbnail = if (hadImageSource) false else it.isLoadingThumbnail,
                                imageHintInput = if (hadImageSource) "" else it.imageHintInput,
                                errorMessage = null,
                                inlineNotice = null,
                            )
                        }
                        onCommitted(committedCount, latestMonth)
                    }
                    SaveBatchResult.EmptyBatch -> {
                        localState.update { it.copy(isCommitting = false, errorMessage = "没有可入账的草稿") }
                    }
                    is SaveBatchResult.Failure -> {
                        val reasonText = when (batchResult.reason) {
                            SaveTransactionResult.InvalidAmount -> "金额无效"
                            SaveTransactionResult.CategoryNotFound -> "所选分类不存在"
                            SaveTransactionResult.CategoryTypeMismatch -> "分类与收支类型不匹配"
                            SaveTransactionResult.CategoryArchived -> "所选分类已归档，请改选其他分类"
                            SaveTransactionResult.DuplicateExternalId -> "存在重复流水标识"
                            else -> "入账校验失败"
                        }
                        localState.update {
                            it.copy(
                                isCommitting = false,
                                errorMessage = "第 ${batchResult.failedIndex + 1} 笔校验失败：$reasonText（整批已安全回滚）",
                            )
                        }
                    }
                }
            } catch (e: CancellationException) {
                localState.update { it.copy(isCommitting = false) }
                throw e
            } catch (_: Throwable) {
                localState.update { it.copy(isCommitting = false, errorMessage = "入账保存失败，请重试") }
            }
        }
    }

    private fun acquireParsingLock(): Long? {
        var acquired = false
        localState.update { state ->
            if (state.isParsing || state.isCommitting) {
                state
            } else {
                acquired = true
                state.copy(isParsing = true, errorMessage = null, inlineNotice = null)
            }
        }
        return if (acquired) ++parseSeq else null
    }

    private fun acquireParsingLockForPreempt(): Long? {
        var acquired = false
        localState.update { state ->
            if (state.isCommitting) {
                state
            } else {
                acquired = true
                state.copy(isParsing = true, errorMessage = null, inlineNotice = null)
            }
        }
        if (!acquired) return null
        activeParseJob?.cancel()
        activeParseJob = null
        thumbnailJob?.cancel()
        thumbnailJob = null
        return ++parseSeq
    }

    private fun handleParseResponse(
        content: String,
        source: TransactionSource,
        rawContent: String?,
        allExpenses: List<Category>,
        allIncomes: List<Category>,
        today: LocalDate,
        existingTags: List<Tag> = allTagsFlow.value,
    ) {
        when (val parsed = aiRecordParser.parse(content, allExpenses, allIncomes, today)) {
            is AiParseResult.Failure -> {
                localState.update { it.copy(isParsing = false, errorMessage = parsed.userMessage) }
            }
            is AiParseResult.Success -> {
                val existingTagsByLower = existingTags.associateBy { it.name.trim().lowercase() }
                val editable = parsed.drafts.map { draft ->
                    toEditableDraft(draft, source, rawContent, existingTagsByLower)
                }
                draftAmountStates.clear()
                draftNoteStates.clear()
                editable.forEach { d ->
                    draftAmountStates[d.draftKey] = d.amountInput
                    draftNoteStates[d.draftKey] = d.note
                }
                localState.update {
                    it.copy(
                        isParsing = false,
                        drafts = editable,
                        errorMessage = null,
                        inlineNotice = "已解析 ${editable.size} 笔草稿，请核对后点击确认入账",
                    )
                }
            }
        }
    }

    private fun toEditableDraft(
        parsed: AiParsedRecordDraft,
        source: TransactionSource,
        rawContent: String?,
        existingTagsByLower: Map<String, Tag>,
    ): EditableAiDraft {
        val matchedIds = mutableSetOf<Long>()
        val newNames = mutableListOf<String>()
        for (tagName in parsed.suggestedTags) {
            val found = existingTagsByLower[tagName.trim().lowercase()]
            if (found != null) {
                matchedIds.add(found.id)
            } else {
                newNames.add(tagName)
            }
        }
        return EditableAiDraft(
            draftKey = parsed.draftKey,
            type = parsed.type,
            amountInput = AmountInputReducer.fromCents(parsed.amountCents),
            categoryId = parsed.categoryId,
            date = parsed.date,
            time = parsed.time,
            note = parsed.note,
            selectedTagIds = matchedIds,
            suggestedNewTagNames = newNames,
            categorySuggestion = parsed.categorySuggestion,
            source = source,
            rawContent = if (source == TransactionSource.AI_IMAGE) null else rawContent,
        )
    }

    fun addCustomRule(rawContent: String, onResult: (String?) -> Unit = {}) {
        viewModelScope.launch {
            val error = when (val res = encryptedSettingsStore.addAiCustomRule(rawContent, clock.millis())) {
                is AiRuleMutationResult.Success -> null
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
                is AiRuleMutationResult.Success -> null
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
            encryptedSettingsStore.deleteAiCustomRule(ruleId)
        }
    }

    private fun updateDraft(draftKey: String, transform: (EditableAiDraft) -> EditableAiDraft) {
        if (localState.value.isCommitting) return
        localState.update { state ->
            if (state.isCommitting) return@update state
            state.copy(
                drafts = state.drafts.map { if (it.draftKey == draftKey) transform(it) else it },
                errorMessage = null,
            )
        }
    }
}
