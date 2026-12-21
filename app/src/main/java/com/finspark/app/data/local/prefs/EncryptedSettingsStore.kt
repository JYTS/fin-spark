package com.finspark.app.data.local.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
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

    fun observeWebDavConfig(): Flow<WebDavConfigState> =
        dataStore.data.map { prefs ->
            val encrypted = prefs[KEY_WEBDAV_CONFIG_ENC]
            if (encrypted.isNullOrBlank()) {
                WebDavConfigState(config = null, wasClearedDueToDecryptionFailure = false)
            } else {
                try {
                    val decrypted = cryptoProvider.decrypt(encrypted, AAD_WEBDAV_CONFIG)
                    val decoded = json.decodeFromString<WebDavConfig>(decrypted)
                    WebDavConfigState(config = decoded, wasClearedDueToDecryptionFailure = false)
                } catch (_: Exception) {
                    clearCorruptedKey(KEY_WEBDAV_CONFIG_ENC)
                    WebDavConfigState(config = null, wasClearedDueToDecryptionFailure = true)
                }
            }
        }

    suspend fun getWebDavConfig(): WebDavConfigState = observeWebDavConfig().first()

    suspend fun saveWebDavConfig(config: WebDavConfig) {
        val sanitized = config.copy(
            serverUrl = config.serverUrl.trim(),
            remoteDir = config.remoteDir.trim().trim('/'),
            username = config.username.trim(),
        )
        val encodedJson = json.encodeToString(sanitized)
        val encrypted = cryptoProvider.encrypt(encodedJson, AAD_WEBDAV_CONFIG)
        dataStore.edit { prefs ->
            prefs[KEY_WEBDAV_CONFIG_ENC] = encrypted
        }
    }

    suspend fun updateWebDavLastBackupTime(epochMillis: Long) {
        val current = getWebDavConfig().config ?: return
        saveWebDavConfig(current.copy(lastBackupAtEpochMillis = epochMillis))
    }

    suspend fun clearWebDavConfig() {
        dataStore.edit { prefs ->
            prefs.remove(KEY_WEBDAV_CONFIG_ENC)
        }
    }

    private suspend fun clearCorruptedKey(key: Preferences.Key<String>) {
        runCatching {
            dataStore.edit { prefs ->
                prefs.remove(key)
            }
        }
    }

    companion object {
        const val DATASTORE_NAME: String = "finspark_encrypted_settings"
        internal val KEY_WEBDAV_CONFIG_ENC = stringPreferencesKey("webdav_config_enc_v1")
        private const val AAD_WEBDAV_CONFIG: String = "finspark:webdav_config:v1"
    }
}
