package com.finspark.app.data.local.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

private val Context.encryptedSettingsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = EncryptedSettingsStore.DATASTORE_NAME,
)

@Serializable
data class WebDavConfig(
    val serverUrl: String = "",
    val remoteDir: String = "FinSpark",
    val username: String = "",
    val password: String = "",
    val lastBackupAtEpochMillis: Long? = null,
) {
    val isConfigured: Boolean
        get() = serverUrl.isNotBlank() && username.isNotBlank() && password.isNotBlank()

    // Never leak password via accidental toString() / logging
    override fun toString(): String =
        "WebDavConfig(serverUrl=$serverUrl, remoteDir=$remoteDir, username=$username, password=***, lastBackupAt=$lastBackupAtEpochMillis)"
}

data class WebDavConfigState(
    val config: WebDavConfig? = null,
    val isCorrupted: Boolean = false,
    val wasClearedDueToDecryptionFailure: Boolean = false,
)

/**
 * Encrypted local configuration store using Jetpack DataStore + Google Tink AES256_GCM.
 * Gracefully clears corrupted credentials on Keystore/decryption errors without crashing.
 */
class EncryptedSettingsStore(
    private val dataStore: DataStore<Preferences>,
    private val cryptoProvider: CryptoProvider,
) {
    constructor(
        context: Context,
        cryptoProvider: CryptoProvider,
    ) : this(
        dataStore = context.applicationContext.encryptedSettingsDataStore,
        cryptoProvider = cryptoProvider,
    )

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val clearedNoticeFlow = MutableStateFlow(false)

    /**
     * Pure reactive observation with zero write side effects inside [map].
     * Call [clearCorruptedWebDavConfigIfNeeded] when [WebDavConfigState.isCorrupted] is true.
     */
    fun observeWebDavConfig(): Flow<WebDavConfigState> =
        combine(
            dataStore.data.map { prefs -> decodeWebDavFromPrefs(prefs) },
            clearedNoticeFlow,
        ) { decoded, clearedNotice ->
            when (decoded) {
                DecodedConfig.Missing -> WebDavConfigState(
                    config = null,
                    isCorrupted = false,
                    wasClearedDueToDecryptionFailure = clearedNotice,
                )
                is DecodedConfig.Valid -> WebDavConfigState(
                    config = decoded.config,
                    isCorrupted = false,
                    wasClearedDueToDecryptionFailure = false,
                )
                DecodedConfig.Corrupted -> WebDavConfigState(
                    config = null,
                    isCorrupted = true,
                    wasClearedDueToDecryptionFailure = true,
                )
            }
        }

    /**
     * Reads current WebDAV config and gently clears corrupted ciphertext if decryption fails.
     */
    suspend fun getWebDavConfig(): WebDavConfigState {
        val current = observeWebDavConfig().first()
        if (current.isCorrupted) {
            clearCorruptedWebDavConfigIfNeeded()
            return WebDavConfigState(
                config = null,
                isCorrupted = false,
                wasClearedDueToDecryptionFailure = true,
            )
        }
        return current
    }

    /**
     * Removes corrupted encrypted WebDAV ciphertext atomically and keeps the notice flag raised
     * until [acknowledgeDecryptionResetNotice] or [saveWebDavConfig] is called.
     */
    suspend fun clearCorruptedWebDavConfigIfNeeded(): Boolean {
        var cleared = false
        dataStore.edit { prefs ->
            if (decodeWebDavFromPrefs(prefs) == DecodedConfig.Corrupted) {
                prefs.remove(KEY_WEBDAV_CONFIG_ENC)
                cleared = true
            }
        }
        if (cleared) {
            clearedNoticeFlow.value = true
        }
        return cleared
    }

    fun acknowledgeDecryptionResetNotice() {
        clearedNoticeFlow.value = false
    }

    suspend fun saveWebDavConfig(config: WebDavConfig) {
        dataStore.edit { prefs ->
            val existing = (decodeWebDavFromPrefs(prefs) as? DecodedConfig.Valid)?.config
            val preservedLastBackup = config.lastBackupAtEpochMillis ?: existing?.lastBackupAtEpochMillis
            val sanitized = config.copy(
                serverUrl = config.serverUrl.trim(),
                remoteDir = config.remoteDir.trim().trim('/'),
                username = config.username.trim(),
                lastBackupAtEpochMillis = preservedLastBackup,
            )
            val encodedJson = json.encodeToString(sanitized)
            prefs[KEY_WEBDAV_CONFIG_ENC] = cryptoProvider.encrypt(encodedJson, AAD_WEBDAV_CONFIG)
        }
        clearedNoticeFlow.value = false
    }

    /**
     * Atomically updates lastBackupAt inside a single DataStore edit transaction so concurrent
     * edits or clears are never overwritten by a stale snapshot.
     */
    suspend fun updateWebDavLastBackupTime(epochMillis: Long) {
        dataStore.edit { prefs ->
            val decoded = decodeWebDavFromPrefs(prefs)
            if (decoded is DecodedConfig.Valid) {
                val updated = decoded.config.copy(lastBackupAtEpochMillis = epochMillis)
                val encodedJson = json.encodeToString(updated)
                prefs[KEY_WEBDAV_CONFIG_ENC] = cryptoProvider.encrypt(encodedJson, AAD_WEBDAV_CONFIG)
            }
        }
    }

    suspend fun clearWebDavConfig() {
        dataStore.edit { prefs ->
            prefs.remove(KEY_WEBDAV_CONFIG_ENC)
        }
        clearedNoticeFlow.value = false
    }

    private fun decodeWebDavFromPrefs(prefs: Preferences): DecodedConfig {
        val encrypted = prefs[KEY_WEBDAV_CONFIG_ENC]
        if (encrypted.isNullOrBlank()) return DecodedConfig.Missing
        return try {
            val decrypted = cryptoProvider.decrypt(encrypted, AAD_WEBDAV_CONFIG)
            val decoded = json.decodeFromString<WebDavConfig>(decrypted)
            DecodedConfig.Valid(decoded)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            DecodedConfig.Corrupted
        }
    }

    private sealed interface DecodedConfig {
        data object Missing : DecodedConfig
        data class Valid(val config: WebDavConfig) : DecodedConfig
        data object Corrupted : DecodedConfig
    }

    companion object {
        const val DATASTORE_NAME: String = "finspark_encrypted_settings"
        internal val KEY_WEBDAV_CONFIG_ENC = stringPreferencesKey("webdav_config_enc_v1")
        private const val AAD_WEBDAV_CONFIG: String = "finspark:webdav_config:v1"
    }
}
