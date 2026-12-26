package com.finspark.app.domain.setup

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import com.finspark.app.ai.client.OpenAiCompatibleClient
import com.finspark.app.data.local.prefs.AiReasoningEffort
import com.finspark.app.data.local.prefs.EncryptedSettingsStore
import com.finspark.app.data.local.prefs.InMemoryTinkCryptoProvider
import com.finspark.app.ui.settings.SetupGuideViewModel
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SetupGuideEngineAndViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private val fixedClock = Clock.fixed(Instant.parse("2026-12-26T08:00:00Z"), ZoneId.of("Asia/Shanghai"))

    private lateinit var server: MockWebServer
    private lateinit var store: EncryptedSettingsStore

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        server = MockWebServer()
        server.start()
        store = EncryptedSettingsStore(InMemoryPrefsDataStore(), InMemoryTinkCryptoProvider(), testDispatcher)
    }

    @After
    fun tearDown() {
        server.shutdown()
        Dispatchers.resetMain()
    }

    @Test
    fun computeSteps_handlesAllFourSceneCombinations() {
        assertEquals(
            listOf(SetupWizardStep.WELCOME, SetupWizardStep.READY),
            SetupGuideEngine.computeSteps(SetupSceneSelection(includeAutoAndQuick = false, includeAi = false)),
        )
        assertEquals(
            listOf(
                SetupWizardStep.WELCOME,
                SetupWizardStep.QUICK_ENTRY,
                SetupWizardStep.AUTO_CAPTURE,
                SetupWizardStep.READY,
            ),
            SetupGuideEngine.computeSteps(SetupSceneSelection(includeAutoAndQuick = true, includeAi = false)),
        )
        assertEquals(
            listOf(SetupWizardStep.WELCOME, SetupWizardStep.AI_SETUP, SetupWizardStep.READY),
            SetupGuideEngine.computeSteps(SetupSceneSelection(includeAutoAndQuick = false, includeAi = true)),
        )
        assertEquals(
            listOf(
                SetupWizardStep.WELCOME,
                SetupWizardStep.QUICK_ENTRY,
                SetupWizardStep.AUTO_CAPTURE,
                SetupWizardStep.AI_SETUP,
                SetupWizardStep.READY,
            ),
            SetupGuideEngine.computeSteps(SetupSceneSelection(includeAutoAndQuick = true, includeAi = true)),
        )
    }

    @Test
    fun nextAndPreviousStep_respectBoundsAndSkippedSteps() {
        val aiOnly = SetupSceneSelection(includeAutoAndQuick = false, includeAi = true)
        assertNull(SetupGuideEngine.previousStep(SetupWizardStep.WELCOME, aiOnly))
        assertEquals(SetupWizardStep.AI_SETUP, SetupGuideEngine.nextStep(SetupWizardStep.WELCOME, aiOnly))
        assertEquals(SetupWizardStep.READY, SetupGuideEngine.nextStep(SetupWizardStep.AI_SETUP, aiOnly))
        assertNull(SetupGuideEngine.nextStep(SetupWizardStep.READY, aiOnly))
        assertEquals(SetupWizardStep.WELCOME, SetupGuideEngine.previousStep(SetupWizardStep.AI_SETUP, aiOnly))
        assertNull(SetupGuideEngine.nextStep(SetupWizardStep.AUTO_CAPTURE, aiOnly))
    }

    @Test
    fun buildDsFlashLowProfile_usesDeepSeekFlashLowWithVisionAndTrimmedKey() {
        val profile = SetupGuideEngine.buildDsFlashLowProfile("  sk-test-12345  ", 1_766_707_200_000L)
        assertEquals(SetupGuideEngine.DS_FLASH_LOW_PROFILE_ID, profile.id)
        assertEquals("https://api.deepseek.com", profile.baseUrl)
        assertEquals("deepseek-flash", profile.modelName)
        assertEquals("sk-test-12345", profile.apiKey)
        assertTrue(profile.supportsVision)
        assertEquals(AiReasoningEffort.LOW, profile.reasoningEffort)
        assertEquals(1_766_707_200_000L, profile.createdAtEpochMillis)
    }

    @Test
    fun computeReadiness_countsCorrectlyAndRequiresBothListenerAndEnabled() {
        val empty = SetupGuideEngine.computeReadiness(false, false, false, false, false)
        assertEquals(0, empty.completedCount)
        assertEquals(4, empty.totalCount)

        // Listener granted but auto-capture disabled must NOT count as ready
        val listenerOnly = SetupGuideEngine.computeReadiness(true, true, false, false, false)
        assertEquals(1, listenerOnly.completedCount)
        assertTrue(listenerOnly.isNotificationsReady)
        assertFalse(listenerOnly.isAutoCaptureReady)

        // Full 4/4
        val full = SetupGuideEngine.computeReadiness(true, true, true, true, true)
        assertEquals(4, full.completedCount)
        assertTrue(full.isAutoCaptureReady)
        assertTrue(full.isAiReady)
        assertTrue(full.isBackupReady)
    }

    @Test
    fun viewModel_completionDefaultsFalseAndPersistsTrue() = runTest(testDispatcher) {
        val vm = SetupGuideViewModel(store, OpenAiCompatibleClient(), fixedClock)
        advanceUntilIdle()
        assertTrue(vm.uiState.value.isSetupCompletionLoaded)
        assertFalse(vm.uiState.value.isSetupCompleted)

        vm.markSetupCompleted()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.isSetupCompleted)
    }

    @Test
    fun viewModel_enablingAutoCaptureNeverAutoCommitsOrEnablesAiFallback() = runTest(testDispatcher) {
        val vm = SetupGuideViewModel(store, OpenAiCompatibleClient(), fixedClock)
        advanceUntilIdle()

        var callbackEnabled: Boolean? = null
        vm.setAutoCaptureEnabled(true) { callbackEnabled = it.enabled }
        advanceUntilIdle()

        assertEquals(true, callbackEnabled)
        val cfg = vm.uiState.value.autoCaptureConfig
        assertTrue(cfg.enabled)
        assertFalse(cfg.autoCommitLocalRule)
        assertFalse(cfg.enableAiFallback)
    }

    @Test
    fun viewModel_testAndSaveDsFlashLow_rejectsBlankKeyWithoutNetworkCall() = runTest(testDispatcher) {
        val vm = SetupGuideViewModel(store, createLoopbackRedirectClient(), fixedClock)
        advanceUntilIdle()

        vm.updateDsApiKeyInput("   ")
        vm.testAndSaveDsFlashLow()
        advanceUntilIdle()

        assertEquals(false, vm.uiState.value.aiTestSucceeded)
        assertNotNull(vm.uiState.value.aiTestMessage)
        assertEquals(0, server.requestCount)
        assertFalse(vm.uiState.value.hasConfiguredAiProfile)
    }

    @Test
    fun viewModel_testAndSaveDsFlashLow_savesProfileOnSuccessAndMasksOnFailure() = runTest(testDispatcher) {
        val secretKey = "sk-super-secret-deepseek-key"

        // First: HTTP 401 failure must NOT save profile and must NOT leak API key
        server.enqueue(
            MockResponse()
                .setResponseCode(401)
                .setBody("""{"error":{"message":"Invalid key $secretKey"}}"""),
        )
        val vm = SetupGuideViewModel(store, createLoopbackRedirectClient(), fixedClock)
        advanceUntilIdle()
        vm.updateDsApiKeyInput(secretKey)
        vm.testAndSaveDsFlashLow()
        awaitAiTestDone(vm)

        assertEquals(false, vm.uiState.value.aiTestSucceeded)
        assertFalse(vm.uiState.value.aiTestMessage.orEmpty().contains(secretKey))
        assertFalse(vm.uiState.value.hasConfiguredAiProfile)
        assertTrue(store.getAiProfiles().config.profiles.isEmpty())

        // Second: HTTP 200 success saves preset_deepseek_flash_low as default & vision
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"id":"chatcmpl-1","model":"deepseek-flash","choices":[{"message":{"role":"assistant","content":"OK"}}]}"""),
        )
        vm.testAndSaveDsFlashLow()
        awaitAiTestDone(vm)

        assertEquals(true, vm.uiState.value.aiTestSucceeded)
        assertTrue(vm.uiState.value.hasConfiguredAiProfile)
        val saved = store.getAiProfiles().config
        assertEquals(SetupGuideEngine.DS_FLASH_LOW_PROFILE_ID, saved.defaultProfileId)
        val resolvedText = saved.resolveTextProfile()
        val resolvedVision = saved.resolveVisionProfile()
        assertNotNull(resolvedText)
        assertNotNull(resolvedVision)
        assertEquals("deepseek-flash", resolvedText?.modelName)
        assertEquals(AiReasoningEffort.LOW, resolvedText?.reasoningEffort)
        assertEquals(resolvedText?.id, resolvedVision?.id)
    }

    @Test
    fun viewModel_dedicatedVisionProfileMessageAndCancelAndKeyReset() = runTest(testDispatcher) {
        val dedicatedVision = com.finspark.app.data.local.prefs.AiModelProfile(
            id = "vision_only",
            name = "Gemini Vision",
            baseUrl = "https://generativelanguage.googleapis.com/v1beta/openai",
            apiKey = "sk-vision-key",
            modelName = "gemini-3.8-flash",
            supportsVision = true,
            reasoningEffort = AiReasoningEffort.DEFAULT,
        )
        store.upsertAiProfile(dedicatedVision)
        store.setVisionAiProfile(dedicatedVision.id)

        val vm = SetupGuideViewModel(store, createLoopbackRedirectClient(), fixedClock)
        advanceUntilIdle()

        // Saving ds-flash-low keeps existing dedicated vision profile and reports accurate message
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"id":"chatcmpl-2","model":"deepseek-flash","choices":[{"message":{"role":"assistant","content":"OK"}}]}"""),
        )
        vm.updateDsApiKeyInput("sk-ds-key-new")
        vm.testAndSaveDsFlashLow()
        awaitAiTestDone(vm)

        assertEquals(true, vm.uiState.value.aiTestSucceeded)
        assertTrue(vm.uiState.value.aiTestMessage.orEmpty().contains("Gemini Vision"))
        assertEquals(dedicatedVision.id, store.getAiProfiles().config.dedicatedVisionProfile()?.id)

        // resetWizardToStart clears plaintext API key in memory
        vm.resetWizardToStart(SetupWizardStep.WELCOME)
        advanceUntilIdle()
        assertEquals("", vm.dsApiKeyInputState)
        assertFalse(vm.uiState.value.aiHasExistingKey)

        // Navigation toggles & quick-entry config updates
        vm.toggleIncludeAutoAndQuick()
        assertTrue(vm.goNextStep())
        advanceUntilIdle()
        assertEquals(SetupWizardStep.AI_SETUP, vm.uiState.value.currentStep)
        assertTrue(vm.goPreviousStep())
        advanceUntilIdle()
        assertEquals(SetupWizardStep.WELCOME, vm.uiState.value.currentStep)

        // Resetting to WELCOME restores default scene selection
        vm.resetWizardToStart(SetupWizardStep.WELCOME)
        advanceUntilIdle()
        assertEquals(SetupSceneSelection(), vm.uiState.value.sceneSelection)

        vm.setQuickRecordBarEnabled(true)
        vm.setEveningReminderEnabled(true)
        advanceUntilIdle()
        assertTrue(vm.uiState.value.quickEntryConfig.enableQuickRecordBar)
        assertTrue(vm.uiState.value.quickEntryConfig.enableEveningReminder)
    }

    @Test
    fun viewModel_editingKeyOrSubmittingBlankCancelsInFlightTest() = runTest(testDispatcher) {
        val vm = SetupGuideViewModel(store, createLoopbackRedirectClient(), fixedClock)
        advanceUntilIdle()

        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBodyDelay(500, TimeUnit.MILLISECONDS)
                .setBody("""{"id":"chatcmpl-slow","model":"deepseek-flash","choices":[{"message":{"role":"assistant","content":"OK"}}]}"""),
        )
        vm.updateDsApiKeyInput("sk-slow-old")
        vm.testAndSaveDsFlashLow()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.isTestingAi)

        // Editing key to blank cancels in-flight test and never saves old key
        vm.updateDsApiKeyInput("")
        vm.testAndSaveDsFlashLow()
        advanceUntilIdle()
        assertFalse(vm.uiState.value.isTestingAi)
        assertEquals(false, vm.uiState.value.aiTestSucceeded)
        Thread.sleep(600)
        advanceUntilIdle()
        assertTrue(store.getAiProfiles().config.profiles.isEmpty())
    }

    @Test
    fun viewModel_testAndSaveDsFlashLow_handlesPersistenceErrorGracefully() = runTest(testDispatcher) {
        val failingStore = EncryptedSettingsStore(
            InMemoryPrefsDataStore(failOnWrite = true),
            InMemoryTinkCryptoProvider(),
            testDispatcher,
        )
        val vm = SetupGuideViewModel(failingStore, createLoopbackRedirectClient(), fixedClock)
        advanceUntilIdle()

        val secretKey = "sk-persist-fail-secret"
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"id":"chatcmpl-persist","model":"deepseek-flash","choices":[{"message":{"role":"assistant","content":"OK"}}]}"""),
        )
        vm.updateDsApiKeyInput(secretKey)
        vm.testAndSaveDsFlashLow()
        awaitAiTestDone(vm)

        assertFalse(vm.uiState.value.isTestingAi)
        assertEquals(false, vm.uiState.value.aiTestSucceeded)
        val msg = vm.uiState.value.aiTestMessage.orEmpty()
        assertTrue(msg.contains("保存失败"))
        assertFalse(msg.contains(secretKey))
        assertFalse(vm.uiState.value.hasConfiguredAiProfile)
    }

    private fun kotlinx.coroutines.test.TestScope.awaitAiTestDone(vm: SetupGuideViewModel) {
        advanceUntilIdle()
        var waited = 0
        while (vm.uiState.value.isTestingAi && waited < 200) {
            Thread.sleep(15)
            advanceUntilIdle()
            waited++
        }
    }

    private fun createLoopbackRedirectClient(): OpenAiCompatibleClient {
        val okHttp = OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .followRedirects(false)
            .addInterceptor { chain ->
                val req = chain.request()
                val redirectedUrl = server.url(req.url.encodedPath)
                chain.proceed(req.newBuilder().url(redirectedUrl).build())
            }
            .build()
        return OpenAiCompatibleClient(okHttp, allowInsecureHttpForTesting = true)
    }

    private class InMemoryPrefsDataStore(
        private val failOnWrite: Boolean = false,
    ) : DataStore<Preferences> {
        private val mutex = Mutex()
        private val state = MutableStateFlow<Preferences>(emptyPreferences())
        override val data: Flow<Preferences> = state
        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
            mutex.withLock {
                if (failOnWrite) {
                    throw IllegalStateException("Simulated persistence failure")
                }
                val updated = transform(state.value)
                state.value = updated
                updated
            }
    }
}
