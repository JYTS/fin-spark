package com.finspark.app.ui.settings

import android.app.Application
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.finspark.app.data.local.backup.CsvExporter
import com.finspark.app.data.local.backup.JsonBackupManager
import com.finspark.app.data.local.backup.WebDavClient
import com.finspark.app.data.local.db.FinSparkDatabase
import com.finspark.app.data.local.db.PrepopulateCallback
import com.finspark.app.data.local.prefs.EncryptedSettingsStore
import com.finspark.app.data.local.prefs.InMemoryTinkCryptoProvider
import com.finspark.app.data.local.prefs.WebDavConfig
import com.finspark.app.data.repository.CategoryRepository
import com.finspark.app.data.repository.TransactionRepository
import com.finspark.app.domain.model.TransactionType
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class BackupSettingsViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private val zone = ZoneId.of("Asia/Shanghai")
    private val fixedClock = Clock.fixed(Instant.parse("2026-12-22T04:15:30Z"), zone)

    private lateinit var database: FinSparkDatabase

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        val context = ApplicationProvider.getApplicationContext<Application>()
        database = Room.inMemoryDatabaseBuilder(context, FinSparkDatabase::class.java)
            .addCallback(PrepopulateCallback())
            .setQueryExecutor { it.run() }
            .setTransactionExecutor { it.run() }
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        database.close()
        Dispatchers.resetMain()
    }

    @Test
    fun backupViewModel_enforcesHttpsInterceptsEmptyUploadAndRestoresLocalJson() = runTest(testDispatcher) {
        val dataStore = InMemoryPreferencesDataStore()
        val store = EncryptedSettingsStore(dataStore, InMemoryTinkCryptoProvider())
        val jsonManager = JsonBackupManager(database, fixedClock, zone)
        val csvExporter = CsvExporter(database, fixedClock, zone)
        val webDavClient = WebDavClient()

        val vm = BackupSettingsViewModel(store, jsonManager, csvExporter, webDavClient, fixedClock, zone)
        advanceUntilIdle()

        // HTTP URL rejected
        vm.updateServerUrl("http://dav.example.com/dav")
        vm.updateUsername("alice")
        vm.updatePassword("secret")
        vm.saveWebDavConfig()
        advanceUntilIdle()
        assertEquals("出于安全策略，WebDAV 仅支持 HTTPS 地址", vm.uiState.value.feedbackMessage)

        // Valid HTTPS config saves encrypted
        vm.updateServerUrl("https://dav.jianguoyun.com/dav/")
        vm.saveWebDavConfig()
        advanceUntilIdle()
        assertEquals("WebDAV 配置已使用 Tink 加密保存", vm.uiState.value.feedbackMessage)

        // Empty ledger upload triggers confirmation dialog instead of uploading directly
        vm.requestWebDavUpload()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.pendingEmptyUploadConfirm)
        vm.dismissEmptyUploadConfirm()
        assertFalse(vm.uiState.value.pendingEmptyUploadConfirm)

        // Local JSON export + restore round-trip
        val categoryRepo = CategoryRepository(database)
        val txRepo = TransactionRepository(database, fixedClock)
        val food = categoryRepo.observeActiveByType(TransactionType.EXPENSE).first().first()
        txRepo.createTransaction(3_600L, TransactionType.EXPENSE, food.id, "本地备份测试", fixedClock.millis())

        var exportedJson: String? = null
        vm.prepareLocalJsonExport { _, content -> exportedJson = content }
        advanceUntilIdle()
        assertNotNull(exportedJson)

        var exportedCsv: String? = null
        vm.prepareLocalCsvExport { _, content -> exportedCsv = content }
        advanceUntilIdle()
        assertTrue(exportedCsv!!.startsWith(CsvExporter.UTF8_BOM))

        // Request & confirm local JSON restore
        vm.requestLocalJsonRestore(exportedJson!!)
        assertNotNull(vm.uiState.value.pendingLocalRestoreJson)
        vm.confirmLocalJsonRestore()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.feedbackMessage!!.contains("恢复成功"))
    }

    @Test
    fun backupViewModel_handlesCorruptedKeyResetBannerAndClearConfig() = runTest(testDispatcher) {
        val dataStore = InMemoryPreferencesDataStore()
        val originalStore = EncryptedSettingsStore(dataStore, InMemoryTinkCryptoProvider())
        originalStore.saveWebDavConfig(
            WebDavConfig(
                serverUrl = "https://dav.example.com/dav/",
                remoteDir = "FinSpark",
                username = "alice",
                password = "secret",
            ),
        )

        // New Tink key simulates Keystore wipe
        val rotatedStore = EncryptedSettingsStore(dataStore, InMemoryTinkCryptoProvider())
        val vm = BackupSettingsViewModel(
            rotatedStore,
            JsonBackupManager(database, fixedClock, zone),
            CsvExporter(database, fixedClock, zone),
            WebDavClient(WebDavClient.defaultHttpClient(), allowHttpForTesting = true),
            fixedClock,
            zone,
        )
        advanceUntilIdle()
        assertTrue(vm.uiState.value.decryptionResetBanner)

        vm.dismissDecryptionResetBanner()
        advanceUntilIdle()
        assertFalse(vm.uiState.value.decryptionResetBanner)

        vm.updateServerUrl("https://dav.example.com/dav/")
        vm.updateUsername("alice")
        vm.updatePassword("wrong")
        vm.clearWebDavConfig()
        advanceUntilIdle()
        assertEquals("", vm.uiState.value.password)
        assertEquals("", vm.uiState.value.serverUrl)
    }

    private class InMemoryPreferencesDataStore : DataStore<Preferences> {
        private val state = MutableStateFlow(emptyPreferences())
        override val data: Flow<Preferences> = state

        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences {
            val updated = transform(state.value)
            state.value = updated
            return updated
        }
    }
}
