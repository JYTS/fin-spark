package com.finspark.app.data.local.prefs

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class EncryptedSettingsStoreTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun saveAndReadWebDavConfig_encryptsAtRestAndMasksToString() = runTest {
        val dsFile = File(tempFolder.root, "enc_settings_1.preferences_pb")
        val dataStore = PreferenceDataStoreFactory.create(scope = backgroundScope) { dsFile }
        val crypto = InMemoryTinkCryptoProvider()
        val store = EncryptedSettingsStore(dataStore, crypto)

        val config = WebDavConfig(
            serverUrl = " https://dav.jianguoyun.com/dav/ ",
            remoteDir = "/FinSpark/Backups/",
            username = " user@example.com ",
            password = "super-secret-app-password",
            lastBackupAtEpochMillis = 1_766_361_600_000L,
        )
        assertFalse(config.toString().contains("super-secret-app-password"))

        store.saveWebDavConfig(config)

        // Raw DataStore value must be ciphertext, never plaintext
        val rawPrefs = dataStore.data.first()
        val rawStored = rawPrefs[EncryptedSettingsStore.KEY_WEBDAV_CONFIG_ENC]!!
        assertFalse(rawStored.contains("super-secret-app-password"))
        assertFalse(rawStored.contains("user@example.com"))

        // Decrypted round-trip matches sanitized values
        val loaded = store.getWebDavConfig()
        assertFalse(loaded.wasClearedDueToDecryptionFailure)
        assertEquals("https://dav.jianguoyun.com/dav/", loaded.config?.serverUrl)
        assertEquals("FinSpark/Backups", loaded.config?.remoteDir)
        assertEquals("user@example.com", loaded.config?.username)
        assertEquals("super-secret-app-password", loaded.config?.password)
        assertEquals(1_766_361_600_000L, loaded.config?.lastBackupAtEpochMillis)
    }

    @Test
    fun corruptedOrKeyRotatedCiphertext_clearsGracefullyWithoutCrashing() = runTest {
        val dsFile = File(tempFolder.root, "enc_settings_2.preferences_pb")
        val dataStore = PreferenceDataStoreFactory.create(scope = backgroundScope) { dsFile }
        val originalCrypto = InMemoryTinkCryptoProvider()
        val store1 = EncryptedSettingsStore(dataStore, originalCrypto)

        store1.saveWebDavConfig(
            WebDavConfig(
                serverUrl = "https://dav.example.com/dav",
                remoteDir = "FinSpark",
                username = "alice",
                password = "secret",
            ),
        )

        // Simulate Keystore reset: new Tink key cannot decrypt old ciphertext
        val rotatedStore = EncryptedSettingsStore(dataStore, InMemoryTinkCryptoProvider())

        // Continuous reactive observation must keep wasClearedDueToDecryptionFailure=true even after cleanup
        val emissions = mutableListOf<WebDavConfigState>()
        val job = backgroundScope.launch {
            rotatedStore.observeWebDavConfig().collect { emissions.add(it) }
        }
        val firstObserved = rotatedStore.observeWebDavConfig().first()
        assertTrue(firstObserved.isCorrupted)
        assertTrue(firstObserved.wasClearedDueToDecryptionFailure)
        assertNull(firstObserved.config)

        assertTrue(rotatedStore.clearCorruptedWebDavConfigIfNeeded())
        val afterClear = rotatedStore.observeWebDavConfig().first()
        assertNull(afterClear.config)
        assertFalse(afterClear.isCorrupted)
        assertTrue(afterClear.wasClearedDueToDecryptionFailure)

        // Only after explicit acknowledgement does the reset notice clear
        rotatedStore.acknowledgeDecryptionResetNotice()
        val afterAck = rotatedStore.observeWebDavConfig().first()
        assertFalse(afterAck.wasClearedDueToDecryptionFailure)

        // Atomic lastBackupAt update works cleanly
        rotatedStore.saveWebDavConfig(
            WebDavConfig("https://dav.example.com/dav", "FinSpark", "bob", "pw2"),
        )
        rotatedStore.updateWebDavLastBackupTime(9_999_999L)
        assertEquals(9_999_999L, rotatedStore.getWebDavConfig().config?.lastBackupAtEpochMillis)

        // Also handle garbage non-Base64 data cleanly via getWebDavConfig()
        dataStore.edit { it[EncryptedSettingsStore.KEY_WEBDAV_CONFIG_ENC] = "!!!not-valid-base64!!!" }
        val garbageRecover = rotatedStore.getWebDavConfig()
        assertNull(garbageRecover.config)
        assertTrue(garbageRecover.wasClearedDueToDecryptionFailure)
        job.cancel()
    }

    @Test
    fun homeHeroDisplayMode_defaultsToDonutAndPersistsSelection() = runTest {
        val dsFile = File(tempFolder.root, "enc_settings_hero.preferences_pb")
        val dataStore = PreferenceDataStoreFactory.create(scope = backgroundScope) { dsFile }
        val store = EncryptedSettingsStore(dataStore, InMemoryTinkCryptoProvider())

        assertEquals(HomeHeroDisplayMode.DONUT, store.observeHomeHeroMode().first())

        store.setHomeHeroMode(HomeHeroDisplayMode.HEATMAP)
        assertEquals(HomeHeroDisplayMode.HEATMAP, store.observeHomeHeroMode().first())

        store.setHomeHeroMode(HomeHeroDisplayMode.DONUT)
        assertEquals(HomeHeroDisplayMode.DONUT, store.observeHomeHeroMode().first())
    }

    @Test
    fun setupGuideCompleted_defaultsFalseAndPersistsTrue() = runTest {
        val dsFile = File(tempFolder.root, "enc_settings_setup.preferences_pb")
        val dataStore = PreferenceDataStoreFactory.create(scope = backgroundScope) { dsFile }
        val store = EncryptedSettingsStore(dataStore, InMemoryTinkCryptoProvider())

        assertFalse(store.observeSetupGuideCompleted().first())

        store.setSetupGuideCompleted(true)
        assertTrue(store.observeSetupGuideCompleted().first())

        store.setSetupGuideCompleted(false)
        assertFalse(store.observeSetupGuideCompleted().first())
    }
}
