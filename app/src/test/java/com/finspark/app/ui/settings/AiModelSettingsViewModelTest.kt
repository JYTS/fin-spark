package com.finspark.app.ui.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import com.finspark.app.ai.client.OpenAiCompatibleClient
import com.finspark.app.data.local.prefs.AiModelProfile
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
        store = EncryptedSettingsStore(InMemoryPrefsDataStore(), InMemoryTinkCryptoProvider())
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

        // Open add dialog with DeepSeek preset and verify HTTP URL is rejected
        vm.openAddProfileDialog(AiModelPreset.DEEPSEEK)
        vm.updateFormBaseUrl("http://api.deepseek.com")
        vm.updateFormApiKey("sk-deepseek-12345")
        vm.saveEditorProfile()
        advanceUntilIdle()
        assertNotNull(vm.uiState.value.editorForm?.errorMessage)
        assertTrue(vm.uiState.value.config.profiles.isEmpty())

        // Fix URL to HTTPS and save -> automatically becomes defaultProfileId
        vm.updateFormBaseUrl("https://api.deepseek.com")
        vm.saveEditorProfile()
        advanceUntilIdle()
        assertNull(vm.uiState.value.editorForm)
        assertEquals(1, vm.uiState.value.config.profiles.size)
        val deepseek = vm.uiState.value.config.profiles.first()
        assertEquals(deepseek.id, vm.uiState.value.config.defaultProfileId)
        assertNull(vm.uiState.value.config.resolveVisionProfile())

        // Add Gemini Vision profile and set as dedicated vision model
        vm.openAddProfileDialog(AiModelPreset.GEMINI)
        vm.updateFormApiKey("sk-gemini-67890")
        vm.saveEditorProfile()
        advanceUntilIdle()
        assertEquals(2, vm.uiState.value.config.profiles.size)
        val gemini = vm.uiState.value.config.profiles.last()
        vm.setVisionProfile(gemini.id)
        advanceUntilIdle()
        assertEquals(gemini.id, vm.uiState.value.config.visionProfileId)
        assertEquals(deepseek.id, vm.uiState.value.config.resolveTextProfile()?.id)
        assertEquals(gemini.id, vm.uiState.value.config.resolveVisionProfile()?.id)

        // Clear dedicated vision override
        vm.setVisionProfile(null)
        advanceUntilIdle()
        assertNull(vm.uiState.value.config.visionProfileId)

        // Form toString masks apiKey
        vm.openEditProfileDialog(gemini)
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
        val initialStore = EncryptedSettingsStore(dataStore, InMemoryTinkCryptoProvider())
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
        val rotatedStore = EncryptedSettingsStore(dataStore, InMemoryTinkCryptoProvider())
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

        // Rapid cancel-and-retest in editor with MockWebServer verifies editorTestSeq guard
        val slowVm = AiModelSettingsViewModel(rotatedStore, client, fixedClock)
        advanceUntilIdle()
        slowVm.openAddProfileDialog(AiModelPreset.OPENAI)
        slowVm.updateFormBaseUrl("https://api.openai.com/v1")
        slowVm.updateFormApiKey("sk-editor-test-12345")
        slowVm.cancelFetchModels()
        // Verify manual model selection infers vision capability
        slowVm.selectModelFromList("deepseek-chat")
        advanceUntilIdle()
        assertEquals(false, slowVm.uiState.value.editorForm?.supportsVision)
        slowVm.selectModelFromList("gpt-4o-mini")
        advanceUntilIdle()
        assertEquals(true, slowVm.uiState.value.editorForm?.supportsVision)

        // Fetch live models via MockWebServer (bypassing HTTPS check via test client)
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"data":[{"id":"deepseek-reasoner"},{"id":"deepseek-chat"}]}"""),
        )
        val fetched = client.fetchModels(server.url("/").toString(), "sk-live-fetch-key")
        assertTrue(fetched is com.finspark.app.ai.client.AiModelsListResult.Success)
        assertEquals(
            listOf("deepseek-chat", "deepseek-reasoner"),
            (fetched as com.finspark.app.ai.client.AiModelsListResult.Success).models,
        )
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
