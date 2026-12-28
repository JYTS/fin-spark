package com.finspark.app.data.local.prefs

import android.content.Context
import android.util.Base64
import androidx.core.content.edit
import com.google.crypto.tink.Aead
import com.google.crypto.tink.KeyTemplates
import com.google.crypto.tink.KeysetHandle
import com.google.crypto.tink.RegistryConfiguration
import com.google.crypto.tink.aead.AeadConfig
import com.google.crypto.tink.aead.PredefinedAeadParameters
import com.google.crypto.tink.integration.android.AndroidKeysetManager
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.security.GeneralSecurityException
import java.security.KeyStore

interface CryptoProvider {
    fun encrypt(plaintext: String, associatedData: String): String
    fun decrypt(ciphertextBase64: String, associatedData: String): String
}

/**
 * Google Tink AES256_GCM manager backed by Android Keystore.
 * Uses SharedPreferences file "finspark_tink_keyset" which is explicitly excluded in
 * backup_rules.xml and data_extraction_rules.xml.
 */
class TinkCryptoManager(
    context: Context,
) : CryptoProvider {
    private val appContext: Context = context.applicationContext
    private val lock = Any()

    @Volatile
    private var cachedAead: Aead? = null

    override fun encrypt(plaintext: String, associatedData: String): String {
        val aead = getOrCreateAead()
        val encrypted = aead.encrypt(
            plaintext.toByteArray(StandardCharsets.UTF_8),
            associatedData.toByteArray(StandardCharsets.UTF_8),
        )
        return Base64.encodeToString(encrypted, Base64.NO_WRAP)
    }

    override fun decrypt(ciphertextBase64: String, associatedData: String): String {
        val aead = getOrCreateAead()
        val ciphertext = Base64.decode(ciphertextBase64, Base64.NO_WRAP)
        val plainBytes = aead.decrypt(
            ciphertext,
            associatedData.toByteArray(StandardCharsets.UTF_8),
        )
        return String(plainBytes, StandardCharsets.UTF_8)
    }

    private fun getOrCreateAead(): Aead {
        cachedAead?.let { return it }
        synchronized(lock) {
            cachedAead?.let { return it }
            AeadConfig.register()
            val aead = try {
                buildAead()
            } catch (e: Exception) {
                if (!isPermanentKeysetCorruption(e)) {
                    throw e
                }
                // Keystore corruption/reset recovery: clear broken keyset and regenerate cleanly
                resetBrokenKeyset()
                buildAead()
            }
            cachedAead = aead
            return aead
        }
    }

    private fun buildAead(): Aead {
        val handle = AndroidKeysetManager.Builder()
            .withSharedPref(appContext, KEYSET_NAME, PREF_FILE_NAME)
            .withKeyTemplate(KeyTemplates.get("AES256_GCM"))
            .withMasterKeyUri(MASTER_KEY_URI)
            .build()
            .keysetHandle
        return handle.getPrimitive(RegistryConfiguration.get(), Aead::class.java)
    }

    private fun resetBrokenKeyset() {
        appContext.getSharedPreferences(PREF_FILE_NAME, Context.MODE_PRIVATE)
            .edit(commit = true) {
                clear()
            }
        runCatching {
            val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE)
            keyStore.load(null)
            if (keyStore.containsAlias(MASTER_KEY_ALIAS)) {
                keyStore.deleteEntry(MASTER_KEY_ALIAS)
            }
        }
    }

    companion object {
        const val PREF_FILE_NAME: String = "finspark_tink_keyset"
        const val KEYSET_NAME: String = "finspark_master_keyset"
        const val MASTER_KEY_ALIAS: String = "finspark_master_key"
        const val MASTER_KEY_URI: String = "android-keystore://$MASTER_KEY_ALIAS"
        private const val ANDROID_KEYSTORE: String = "AndroidKeyStore"

        internal fun isPermanentKeysetCorruption(e: Exception): Boolean {
            if (e is GeneralSecurityException || e is IllegalArgumentException) {
                return true
            }
            if (e is IOException) {
                val name = e.javaClass.simpleName
                return name.contains("InvalidProtocolBuffer") ||
                    name.contains("Json") ||
                    name.contains("Malformed")
            }
            return false
        }
    }
}

/**
 * Real Tink AES256_GCM provider backed by an in-memory KeysetHandle for deterministic JVM/Robolectric tests.
 */
class InMemoryTinkCryptoProvider : CryptoProvider {
    private val aead: Aead

    init {
        AeadConfig.register()
        val handle = KeysetHandle.generateNew(PredefinedAeadParameters.AES256_GCM)
        aead = handle.getPrimitive(RegistryConfiguration.get(), Aead::class.java)
    }

    override fun encrypt(plaintext: String, associatedData: String): String {
        val bytes = aead.encrypt(
            plaintext.toByteArray(StandardCharsets.UTF_8),
            associatedData.toByteArray(StandardCharsets.UTF_8),
        )
        return java.util.Base64.getEncoder().encodeToString(bytes)
    }

    override fun decrypt(ciphertextBase64: String, associatedData: String): String {
        val cipher = java.util.Base64.getDecoder().decode(ciphertextBase64)
        val plain = aead.decrypt(
            cipher,
            associatedData.toByteArray(StandardCharsets.UTF_8),
        )
        return String(plain, StandardCharsets.UTF_8)
    }
}
