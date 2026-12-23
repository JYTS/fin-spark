package com.finspark.app.ui.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import com.finspark.app.ai.client.OpenAiCompatibleClient
import com.finspark.app.data.local.prefs.AiModelProfile
import com.finspark.app.data.local.prefs.AiReasoningEffort
import com.finspark.app.data.local.prefs.EncryptedSettingsStore
import com.finspark.app.data.local.prefs.InMemoryTinkCryptoProvider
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
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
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
class AiModelSettingsViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private val fixedClock = Clock.fixed(Instant.parse("2026-12-22T04:00:00Z"), ZoneId.of("Asia/Shanghai"))

    private lateinit var server: MockWebServer
    private lateinit var store: EncryptedSettingsStore
    private lateinit var client: OpenAiCompatibleClient

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        server = MockWebServer()
        server.start()
        store = EncryptedSettingsStore(InMemoryPrefsDataStore(), InMemoryTinkCryptoProvider(), testDispatcher)
        val okHttp = OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .followRedirects(false)
            .build()
        client = OpenAiCompatibleClient(okHttp, allowInsecureHttpForTesting = true)
    }

    @After
    fun tearDown() {
        server.shutdown()
        Dispatchers.resetMain()
    }

    @Test
    fun viewModel_validatesHttpsSavesProfilesRoutesDefaultVisionAndTestsConnection() = runTest(testDispatcher) {
        val vm = AiModelSettingsViewModel(store, client, fixedClock)
        advanceUntilIdle()

        // Verify production client strictly rejects HTTP URLs in saveEditorProfile
        val prodVm = AiModelSettingsViewModel(store, OpenAiCompatibleClient(), fixedClock)
        advanceUntilIdle()
        prodVm.openAddProfileDialog(AiModelPreset.DEEPSEEK)
        prodVm.updateFormBaseUrl("http://api.deepseek.com")
        prodVm.updateFormApiKey("sk-deepseek-12345")
        prodVm.saveEditorProfile()
        advanceUntilIdle()
        assertNotNull(prodVm.uiState.value.editorForm?.errorMessage)
        assertTrue(prodVm.uiState.value.config.profiles.isEmpty())

        // Open add dialog with DeepSeek preset, set non-vision + LOW reasoningEffort, and save -> auto default
        vm.openAddProfileDialog(AiModelPreset.DEEPSEEK)
        advanceUntilIdle()
        assertEquals("deepseek-flash", vm.uiState.value.editorForm?.modelName)
        assertEquals(true, vm.uiState.value.editorForm?.supportsVision)
        vm.updateFormBaseUrl("https://api.deepseek.com")
        vm.updateFormApiKey("sk-deepseek-12345")
        vm.updateFormSupportsVision(false)
        vm.updateFormReasoningEffort(AiReasoningEffort.LOW)
        vm.saveEditorProfile()
        advanceUntilIdle()
        assertNull(vm.uiState.value.editorForm)
        assertEquals(1, vm.uiState.value.config.profiles.size)
        val deepseek = vm.uiState.value.config.profiles.first()
        assertEquals(deepseek.id, vm.uiState.value.config.defaultProfileId)
        assertEquals(AiReasoningEffort.LOW, deepseek.reasoningEffort)
        assertNull(vm.uiState.value.config.resolveVisionProfile())

        // Add Gemini Vision profile and set as dedicated vision model
        vm.openAddProfileDialog(AiModelPreset.GEMINI)
        advanceUntilIdle()
        assertEquals("gemini-3.8-flash", vm.uiState.value.editorForm?.modelName)
        vm.updateFormApiKey("sk-gemini-67890")
        vm.updateFormReasoningEffort(AiReasoningEffort.MEDIUM)
        vm.saveEditorProfile()
        advanceUntilIdle()
        assertEquals(2, vm.uiState.value.config.profiles.size)
        val gemini = vm.uiState.value.config.profiles.last()
        assertEquals(AiReasoningEffort.MEDIUM, gemini.reasoningEffort)
        vm.setVisionProfile(gemini.id)
        advanceUntilIdle()
        assertEquals(gemini.id, vm.uiState.value.config.visionProfileId)
        assertEquals(deepseek.id, vm.uiState.value.config.resolveTextProfile()?.id)
        assertEquals(gemini.id, vm.uiState.value.config.resolveVisionProfile()?.id)

        // Clear dedicated vision override
        vm.setVisionProfile(null)
        advanceUntilIdle()
        assertNull(vm.uiState.value.config.visionProfileId)

        // Form toString masks apiKey and edit dialog loads saved reasoningEffort
        vm.openEditProfileDialog(gemini)
        advanceUntilIdle()
        assertEquals(AiReasoningEffort.MEDIUM, vm.uiState.value.editorForm?.reasoningEffort)
        assertFalse(vm.uiState.value.editorForm.toString().contains("sk-gemini-67890"))
        vm.dismissProfileDialog()

        // Test connection against MockWebServer via saved profile card
        val mockProfile = AiModelProfile(
            id = "mock-1",
            name = "Mock",
            baseUrl = server.url("/v1").toString(),
            apiKey = "sk-mock-key",
            modelName = "gpt-4o-mini",
            supportsVision = true,
        )
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"model":"gpt-4o-mini","choices":[{"message":{"role":"assistant","content":"OK"}}]}"""),
        )
        vm.testProfileConnection(mockProfile)
        // Wait for OkHttp background callback to resume coroutine
        var waited = 0
        while (vm.uiState.value.profileTestStatuses[mockProfile.id]?.isTesting != false && waited < 50) {
            Thread.sleep(20)
            advanceUntilIdle()
            waited++
        }
        val status = vm.uiState.value.profileTestStatuses[mockProfile.id]
        assertNotNull(status)
        assertEquals(true, status!!.succeeded)
        assertTrue(status.message.orEmpty().contains("连接正常"))

        // Delete DeepSeek promotes Gemini to default automatically
        vm.deleteProfile(deepseek.id)
        advanceUntilIdle()
        assertEquals(1, vm.uiState.value.config.profiles.size)
        assertEquals(gemini.id, vm.uiState.value.config.defaultProfileId)
    }

    @Test
    fun viewModel_handlesEditorTestCancellationEditVisionUnbindInvalidKeyAndCorruptionReset() = runTest(testDispatcher) {
        val dataStore = InMemoryPrefsDataStore()
        val initialStore = EncryptedSettingsStore(dataStore, InMemoryTinkCryptoProvider(), testDispatcher)
        initialStore.upsertAiProfile(
            AiModelProfile(
                id = "p1",
                name = "Vision Model",
                baseUrl = "https://api.openai.com/v1",
                apiKey = "sk-old-valid-key",
                modelName = "gpt-4o-mini",
                supportsVision = true,
            ),
        )

        // Rotated key simulates Keystore corruption -> ViewModel init clears & raises reset notice
        val rotatedStore = EncryptedSettingsStore(dataStore, InMemoryTinkCryptoProvider(), testDispatcher)
        val vm = AiModelSettingsViewModel(rotatedStore, client, fixedClock)
        advanceUntilIdle()
        assertTrue(vm.uiState.value.showDecryptionResetNotice)
        vm.acknowledgeDecryptionResetNotice()
        advanceUntilIdle()
        assertFalse(vm.uiState.value.showDecryptionResetNotice)

        // Invalid API key with whitespace is rejected
        vm.openAddProfileDialog(AiModelPreset.OPENAI)
        vm.updateFormApiKey("sk-invalid key")
        vm.saveEditorProfile()
        advanceUntilIdle()
        assertNotNull(vm.uiState.value.editorForm?.errorMessage)

        // Save valid vision profile, assign as dedicated vision, then edit supportsVision = false -> auto-unbinds
        vm.updateFormApiKey("sk-valid-key")
        vm.saveEditorProfile()
        advanceUntilIdle()
        val saved = vm.uiState.value.config.profiles.single()
        vm.setVisionProfile(saved.id)
        advanceUntilIdle()
        assertEquals(saved.id, vm.uiState.value.config.visionProfileId)

        vm.openEditProfileDialog(saved)
        vm.updateFormSupportsVision(false)
        vm.saveEditorProfile()
        advanceUntilIdle()
        assertNull(vm.uiState.value.config.visionProfileId)
        assertFalse(vm.uiState.value.config.profiles.single().supportsVision)

        // Setting non-vision profile as dedicated vision fails with error message & clearFeedback clears it
        vm.setVisionProfile(saved.id)
        advanceUntilIdle()
        assertNotNull(vm.uiState.value.errorMessage)
        vm.clearFeedback()
        advanceUntilIdle()
        assertNull(vm.uiState.value.errorMessage)
    }

    @Test
    fun viewModel_handlesEditorTestCancellationAndRetest() = runTest(testDispatcher) {
        val vm = AiModelSettingsViewModel(store, client, fixedClock)
        advanceUntilIdle()
        vm.openAddProfileDialog(AiModelPreset.CUSTOM)
        vm.updateFormName("Mock Relay")
        vm.updateFormBaseUrl(server.url("/v1").toString())
        vm.updateFormApiKey("sk-editor-test-1234567890")
        vm.selectModelFromList("deepseek-chat")
        advanceUntilIdle()
        assertEquals(false, vm.uiState.value.editorForm?.supportsVision)
        vm.selectModelFromList("gpt-5.6-luna")
        advanceUntilIdle()
        assertEquals(true, vm.uiState.value.editorForm?.supportsVision)

        // Enqueue delayed responses so cancellation & retest stay deterministic
        server.enqueue(
            MockResponse()
                .setBodyDelay(400, TimeUnit.MILLISECONDS)
                .setResponseCode(200)
                .setBody("""{"choices":[{"message":{"content":"STALE"}}]}"""),
        )
        server.enqueue(
            MockResponse()
                .setBodyDelay(50, TimeUnit.MILLISECONDS)
                .setResponseCode(200)
                .setBody("""{"model":"gpt-5.6-luna","choices":[{"message":{"content":"OK"}}]}"""),
        )
        vm.testEditorConnection()
        advanceUntilIdle()
        assertEquals(true, vm.uiState.value.editorForm?.isTesting)
        vm.cancelEditorTest()
        vm.testEditorConnection()
        advanceUntilIdle()
        var waited = 0
        while (vm.uiState.value.editorForm?.isTesting == true && waited < 80) {
            Thread.sleep(20)
            advanceUntilIdle()
            waited++
        }
        assertEquals(true, vm.uiState.value.editorForm?.testSucceeded)
    }

    @Test
    fun viewModel_fetchesModelsCancelsInFlightAndAutoFetchesOfficialPaste() = runTest(testDispatcher) {
        val vm = AiModelSettingsViewModel(store, client, fixedClock)
        advanceUntilIdle()
        vm.openAddProfileDialog(AiModelPreset.CUSTOM)
        vm.updateFormName("Mock Relay")
        vm.updateFormBaseUrl(server.url("/v1").toString())
        vm.updateFormApiKey("sk-editor-test-1234567890")

        // fetchModelsForEditor() auto-fills blank modelName & infers vision
        vm.updateFormModelName("")
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"data":[{"id":"deepseek-reasoner"},{"id":"deepseek-flash"}]}"""),
        )
        vm.fetchModelsForEditor()
        advanceUntilIdle()
        var waited = 0
        while (vm.uiState.value.editorForm?.isFetchingModels == true && waited < 80) {
            Thread.sleep(20)
            advanceUntilIdle()
            waited++
        }
        assertEquals(listOf("deepseek-flash", "deepseek-reasoner"), vm.uiState.value.editorForm?.fetchedModels)
        assertEquals("deepseek-flash", vm.uiState.value.editorForm?.modelName)
        assertEquals(true, vm.uiState.value.editorForm?.supportsVision)

        // In-flight cancelFetchModels clears isFetchingModels cleanly
        server.enqueue(
            MockResponse()
                .setBodyDelay(500, TimeUnit.MILLISECONDS)
                .setResponseCode(200)
                .setBody("""{"data":[{"id":"gpt-5.6-luna"}]}"""),
        )
        vm.fetchModelsForEditor()
        advanceUntilIdle()
        assertEquals(true, vm.uiState.value.editorForm?.isFetchingModels)
        vm.cancelFetchModels()
        advanceUntilIdle()
        assertEquals(false, vm.uiState.value.editorForm?.isFetchingModels)

        // Official endpoint paste (>=20 chars, delta >=12) triggers automatic /models fetch (intercepted offline)
        val offlineOfficialOkHttp = OkHttpClient.Builder()
            .addInterceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(
                        """{"data":[{"id":"gpt-5.6-luna"},{"id":"gpt-5.6-sol"}]}"""
                            .toResponseBody("application/json".toMediaType()),
                    )
                    .build()
            }
            .build()
        val officialVm = AiModelSettingsViewModel(
            store,
            OpenAiCompatibleClient(offlineOfficialOkHttp, allowInsecureHttpForTesting = false),
            fixedClock,
        )
        advanceUntilIdle()
        officialVm.openAddProfileDialog(AiModelPreset.OPENAI)
        advanceUntilIdle()
        assertEquals("gpt-5.6-luna", officialVm.uiState.value.editorForm?.modelName)
        officialVm.updateFormApiKey("sk-proj-official-key-1234567890")
        advanceUntilIdle()
        waited = 0
        while (officialVm.uiState.value.editorForm?.isFetchingModels == true && waited < 80) {
            Thread.sleep(20)
            advanceUntilIdle()
            waited++
        }
        assertEquals(listOf("gpt-5.6-luna", "gpt-5.6-sol"), officialVm.uiState.value.editorForm?.fetchedModels)
        assertEquals(false, officialVm.uiState.value.editorForm?.fetchModelsFailed)
    }

    private class InMemoryPrefsDataStore : DataStore<Preferences> {
        private val mutex = Mutex()
        private val state = MutableStateFlow<Preferences>(emptyPreferences())
        override val data: Flow<Preferences> = state
        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
            mutex.withLock {
                val updated = transform(state.value)
                state.value = updated
                updated
            }
    }
}
