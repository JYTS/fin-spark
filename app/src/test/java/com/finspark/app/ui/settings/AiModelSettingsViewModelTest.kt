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
