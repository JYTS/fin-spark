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
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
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
    private lateinit var server: MockWebServer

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
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
        database.close()
        Dispatchers.resetMain()
    }

    @Test
    fun backupViewModel_enforcesHttpsMasksToStringAndRestoresLocalJson() = runTest(testDispatcher) {
        val dataStore = InMemoryPreferencesDataStore()
        val store = EncryptedSettingsStore(dataStore, InMemoryTinkCryptoProvider(), testDispatcher)
        val jsonManager = JsonBackupManager(database, fixedClock, zone)
        val csvExporter = CsvExporter(database, fixedClock, zone)
        val webDavClient = WebDavClient()

        val vm = BackupSettingsViewModel(store, jsonManager, csvExporter, webDavClient, fixedClock, zone)
        advanceUntilIdle()

        // HTTP URL rejected in production mode
        vm.updateServerUrl("http://dav.example.com/dav")
        vm.updateUsername("alice")
        vm.updatePassword("secret-pass")
        assertFalse(vm.uiState.value.toString().contains("secret-pass"))

        vm.saveWebDavConfig()
        advanceUntilIdle()
        assertEquals("出于安全策略，WebDAV 仅支持 HTTPS 地址", vm.uiState.value.feedbackMessage)

        // Valid HTTPS config saves encrypted
        vm.updateServerUrl("https://dav.jianguoyun.com/dav/")
        vm.saveWebDavConfig()
        advanceUntilIdle()
        assertEquals("WebDAV 配置已使用 Tink 加密保存", vm.uiState.value.feedbackMessage)

        // Empty ledger upload triggers confirmation dialog
        vm.requestWebDavUpload()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.pendingEmptyUploadConfirm)
        vm.dismissEmptyUploadConfirm()
        assertFalse(vm.uiState.value.pendingEmptyUploadConfirm)

        // Local JSON restore round-trip
        val categoryRepo = CategoryRepository(database)
        val txRepo = TransactionRepository(database, fixedClock)
        val food = categoryRepo.observeActiveByType(TransactionType.EXPENSE).first().first()
        txRepo.createTransaction(3_600L, TransactionType.EXPENSE, food.id, "本地备份测试", fixedClock.millis())
        val exportedJson = jsonManager.exportJson().json
        assertEquals("finspark_backup_20261222_121530.json", vm.suggestJsonBackupFileName())
        assertEquals("finspark_ledger_20261222_121530.csv", vm.suggestCsvExportFileName())

        vm.requestLocalJsonRestore(exportedJson)
        assertNotNull(vm.uiState.value.pendingLocalRestoreJson)
        vm.confirmLocalJsonRestore()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.feedbackMessage!!.contains("恢复成功"))
    }

    @Test
    fun backupViewModel_webDavConnectUploadListRestoreAndPreserveLastBackupAt() = runTest(testDispatcher) {
        val dataStore = InMemoryPreferencesDataStore()
        val store = EncryptedSettingsStore(dataStore, InMemoryTinkCryptoProvider(), testDispatcher)
        val jsonManager = JsonBackupManager(database, fixedClock, zone)
        val csvExporter = CsvExporter(database, fixedClock, zone)
        val webDavClient = WebDavClient(WebDavClient.defaultHttpClient(), allowHttpForTesting = true)

        val vm = BackupSettingsViewModel(
            encryptedSettingsStore = store,
            jsonBackupManager = jsonManager,
            csvExporter = csvExporter,
            webDavClient = webDavClient,
            clock = fixedClock,
            zoneId = zone,
            allowHttpForTesting = true,
        )
        advanceUntilIdle()

        vm.updateServerUrl(server.url("/dav").toString())
        vm.updateRemoteDir("FinSpark")
        vm.updateUsername("alice")
        vm.updatePassword("app-secret")

        // 1. Test connection
        server.enqueue(MockResponse().setResponseCode(207))
        vm.testWebDavConnection()
        val tested = vm.uiState.first { !it.isBusy && it.feedbackMessage?.contains("连接成功") == true }
        assertNotNull(tested.feedbackMessage)

        // 2. Empty upload confirm -> MKCOL + PUT + PROPFIND
        val propfindXml = """
            <?xml version="1.0" encoding="utf-8"?>
            <d:multistatus xmlns:d="DAV:">
              <d:response>
                <d:href>/dav/FinSpark/finspark_backup_20261222_121530.json</d:href>
                <d:propstat><d:prop><d:getcontentlength>1024</d:getcontentlength></d:prop></d:propstat>
              </d:response>
            </d:multistatus>
        """.trimIndent()
        vm.requestWebDavUpload()
        vm.uiState.first { it.pendingEmptyUploadConfirm }

        server.enqueue(MockResponse().setResponseCode(201)) // MKCOL
        server.enqueue(MockResponse().setResponseCode(201)) // PUT
        server.enqueue(MockResponse().setResponseCode(207).setBody(propfindXml)) // PROPFIND
        vm.confirmEmptyWebDavUpload()
        val afterUpload = vm.uiState.first { !it.isBusy && it.lastBackupAtText != null }
        assertEquals("2026-12-22 12:15", afterUpload.lastBackupAtText)
        assertEquals(1, afterUpload.remoteSnapshots.size)

        // 3. Re-saving config must preserve lastBackupAtText!
        vm.saveWebDavConfig()
        val afterResave = vm.uiState.first { !it.isBusy && it.feedbackMessage == "WebDAV 配置已使用 Tink 加密保存" }
        assertEquals("2026-12-22 12:15", afterResave.lastBackupAtText)

        // 4. Refresh snapshots and restore remote snapshot
        val snapshotPayload = jsonManager.exportJson().json
        server.enqueue(MockResponse().setResponseCode(207).setBody(propfindXml))
        vm.refreshRemoteSnapshots()
        val listed = vm.uiState.first { !it.isBusy && it.feedbackMessage?.contains("已加载 1 个远端快照") == true }
        val target = listed.remoteSnapshots.single()

        vm.requestWebDavRestore(target)
        assertEquals(target, vm.uiState.value.pendingRestoreSnapshot)
        server.enqueue(MockResponse().setResponseCode(200).setBody(snapshotPayload))
        vm.confirmWebDavRestore()
        val restored = vm.uiState.first { !it.isBusy && it.feedbackMessage?.contains("已从云端恢复") == true }
        assertTrue(restored.feedbackMessage!!.contains("0 笔流水"))
    }

    @Test
    fun backupViewModel_handlesCorruptedKeyResetBannerAndClearConfig() = runTest(testDispatcher) {
        val dataStore = InMemoryPreferencesDataStore()
        val originalStore = EncryptedSettingsStore(dataStore, InMemoryTinkCryptoProvider(), testDispatcher)
        originalStore.saveWebDavConfig(
            WebDavConfig(
                serverUrl = "https://dav.example.com/dav/",
                remoteDir = "FinSpark",
                username = "alice",
                password = "secret",
            ),
        )

        // New Tink key simulates Keystore wipe
        val rotatedStore = EncryptedSettingsStore(dataStore, InMemoryTinkCryptoProvider(), testDispatcher)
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
