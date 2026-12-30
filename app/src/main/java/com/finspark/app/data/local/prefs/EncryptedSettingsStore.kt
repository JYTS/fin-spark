package com.finspark.app.data.local.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.security.GeneralSecurityException
import java.util.UUID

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

@Serializable
enum class AiReasoningEffort(
    val apiValue: String?,
    val displayLabel: String,
) {
    DEFAULT(null, "默认"),
    NONE("none", "关闭"),
    LOW("low", "低"),
    MEDIUM("medium", "中"),
    HIGH("high", "高"),
}

@Serializable
data class AiModelProfile(
    val id: String,
    val name: String,
    val baseUrl: String,
    val apiKey: String,
    val modelName: String,
    val supportsVision: Boolean = false,
    val reasoningEffort: AiReasoningEffort = AiReasoningEffort.DEFAULT,
    val createdAtEpochMillis: Long = 0L,
) {
    val isConfigured: Boolean
        get() = id.isNotBlank() &&
            name.isNotBlank() &&
            baseUrl.isNotBlank() &&
            apiKey.isNotBlank() &&
            modelName.isNotBlank()

    // Never leak API key via accidental toString() / logging
    override fun toString(): String =
        "AiModelProfile(id=$id, name=$name, baseUrl=$baseUrl, apiKey=***, modelName=$modelName, supportsVision=$supportsVision, reasoningEffort=$reasoningEffort, createdAt=$createdAtEpochMillis)"
}

@Serializable
data class AiProfilesConfig(
    val profiles: List<AiModelProfile> = emptyList(),
    val defaultProfileId: String? = null,
    val visionProfileId: String? = null,
) {
    fun resolveTextProfile(): AiModelProfile? {
        if (profiles.isEmpty()) return null
        return defaultProfileId?.let { id -> profiles.firstOrNull { it.id == id } }
            ?: profiles.firstOrNull()
    }

    /**
     * Screenshot routing rule:
     * 1. Dedicated visionProfileId (must exist and have supportsVision == true)
     * 2. Fallback to default/text profile if it supportsVision == true
     * 3. Otherwise null (UI prompts user to configure or assign a vision-capable model in Settings)
     */
    fun resolveVisionProfile(): AiModelProfile? {
        val dedicated = visionProfileId?.let { id ->
            profiles.firstOrNull { it.id == id && it.supportsVision }
        }
        if (dedicated != null) return dedicated
        return resolveTextProfile()?.takeIf { it.supportsVision }
    }

    fun dedicatedVisionProfile(): AiModelProfile? =
        visionProfileId?.let { id -> profiles.firstOrNull { it.id == id && it.supportsVision } }

    fun hasAnyVisionCapableProfile(): Boolean = profiles.any { it.supportsVision }
}

data class AiProfilesState(
    val config: AiProfilesConfig = AiProfilesConfig(),
    val isCorrupted: Boolean = false,
    val wasClearedDueToDecryptionFailure: Boolean = false,
)

data class AiChatMemoryConfig(
    val maxSavedMessages: Int = DEFAULT_MAX_SAVED_MESSAGES,
    val contextWindowMessages: Int = DEFAULT_CONTEXT_WINDOW_MESSAGES,
) {
    fun normalized(): AiChatMemoryConfig {
        val clampedSaved = maxSavedMessages.coerceIn(MIN_SAVED_MESSAGES, MAX_SAVED_MESSAGES)
        val maxContext = minOf(MAX_CONTEXT_WINDOW_MESSAGES, clampedSaved)
        val clampedContext = contextWindowMessages.coerceIn(MIN_CONTEXT_WINDOW_MESSAGES, maxContext)
        return AiChatMemoryConfig(
            maxSavedMessages = clampedSaved,
            contextWindowMessages = clampedContext,
        )
    }

    companion object {
        const val DEFAULT_MAX_SAVED_MESSAGES: Int = 20
        const val DEFAULT_CONTEXT_WINDOW_MESSAGES: Int = 10
        const val MIN_SAVED_MESSAGES: Int = 4
        const val MAX_SAVED_MESSAGES: Int = 100
        const val MIN_CONTEXT_WINDOW_MESSAGES: Int = 0
        const val MAX_CONTEXT_WINDOW_MESSAGES: Int = 50
    }
}

@Serializable
data class AiCustomRule(
    val id: String,
    val content: String,
    val enabled: Boolean = true,
    val createdAtEpochMillis: Long = 0L,
)

@Serializable
data class AiCustomRulesConfig(
    val rules: List<AiCustomRule> = emptyList(),
) {
    val enabledRules: List<AiCustomRule>
        get() = rules.filter { it.enabled && sanitizeContent(it.content).isNotEmpty() }

    fun normalized(): AiCustomRulesConfig {
        val seenIds = mutableSetOf<String>()
        val seenContents = mutableSetOf<String>()
        val sanitized = mutableListOf<AiCustomRule>()
        for (rule in rules) {
            val cleanId = rule.id.trim()
            val cleanContent = sanitizeContent(rule.content)
            if (cleanId.isEmpty() || cleanContent.isEmpty()) continue
            val dupKey = normalizeForDuplicateCheck(cleanContent)
            if (!seenIds.add(cleanId) || !seenContents.add(dupKey)) continue
            sanitized.add(rule.copy(id = cleanId, content = cleanContent))
            if (sanitized.size >= MAX_RULES) break
        }
        return AiCustomRulesConfig(rules = sanitized)
    }

    companion object {
        const val MAX_RULES: Int = 20
        const val MAX_RULE_LENGTH: Int = 120

        private val WHITESPACE_CONTROL_REGEX = Regex("[\\r\\n\\t]+")
        private val MULTI_SPACE_REGEX = Regex(" {2,}")

        fun sanitizeContent(raw: String): String =
            raw.replace(WHITESPACE_CONTROL_REGEX, " ")
                .replace(MULTI_SPACE_REGEX, " ")
                .trim()
                .take(MAX_RULE_LENGTH)
                .trimEnd()

        fun normalizeForDuplicateCheck(raw: String): String =
            sanitizeContent(raw).lowercase()
    }
}

sealed interface AiRuleMutationResult {
    data class Success(val rule: AiCustomRule) : AiRuleMutationResult
    data object BlankContent : AiRuleMutationResult
    data class AlreadyExists(val existing: AiCustomRule) : AiRuleMutationResult
    data class LimitReached(val maxRules: Int) : AiRuleMutationResult
    data object NotFound : AiRuleMutationResult
}

sealed interface AiRulesBatchAddResult {
    data class Success(val addedRules: List<AiCustomRule>) : AiRulesBatchAddResult
    data class Failure(val message: String) : AiRulesBatchAddResult
}

sealed interface AiRulesBatchDeleteResult {
    data class Success(val deletedRules: List<AiCustomRule>) : AiRulesBatchDeleteResult
    data class Conflict(val message: String) : AiRulesBatchDeleteResult
}

@Serializable
data class AutoCaptureConfig(
    val enabled: Boolean = false,
    val enableWeChat: Boolean = true,
    val enableAlipay: Boolean = true,
    val enableUnionPay: Boolean = true,
    val enableBankAndSms: Boolean = true,
    val enableEcommerceAndLife: Boolean = true,
    val enableAiFallback: Boolean = false,
    val showNotificationQuickActions: Boolean = false,
    val autoCommitLocalRule: Boolean = false,
    val crossSourceAutoDropSeconds: Int = DEFAULT_CROSS_SOURCE_AUTO_DROP_SECONDS,
    val enableKeepAliveForegroundService: Boolean = false,
    val customPackages: Map<String, String> = emptyMap(),
) {
    companion object {
        const val DEFAULT_CROSS_SOURCE_AUTO_DROP_SECONDS: Int = 30
        val ALLOWED_AUTO_DROP_SECONDS: List<Int> = listOf(0, 10, 15, 30, 60)
    }
}

@Serializable
enum class HomeHeroDisplayMode(val storageValue: String) {
    DONUT("donut"),
    HEATMAP("heatmap"),
    ;

    companion object {
        fun fromStorageValue(raw: String?): HomeHeroDisplayMode =
            entries.firstOrNull { it.storageValue == raw } ?: DONUT
    }
}

@Serializable
data class QuickEntryConfig(
    val enableQuickRecordBar: Boolean = false,
    val enableEveningReminder: Boolean = false,
    val eveningReminderHour: Int = DEFAULT_EVENING_HOUR,
    val eveningReminderMinute: Int = DEFAULT_EVENING_MINUTE,
    val enableQuickScreenshot: Boolean = false,
) {
    fun normalized(): QuickEntryConfig = copy(
        eveningReminderHour = eveningReminderHour.coerceIn(0, 23),
        eveningReminderMinute = eveningReminderMinute.coerceIn(0, 59),
    )

    companion object {
        const val DEFAULT_EVENING_HOUR: Int = 21
        const val DEFAULT_EVENING_MINUTE: Int = 30
    }
}

/**
 * Encrypted local configuration store using Jetpack DataStore + Google Tink AES256_GCM.
 * Gracefully clears corrupted credentials on Keystore/decryption errors without crashing.
 */
class EncryptedSettingsStore(
    private val dataStore: DataStore<Preferences>,
    private val cryptoProvider: CryptoProvider,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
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

    private val webDavClearedNoticeFlow = MutableStateFlow(false)
    private val aiClearedNoticeFlow = MutableStateFlow(false)

    // region WebDAV Config

    /**
     * Pure reactive observation with zero write side effects inside [map].
     * Call [clearCorruptedWebDavConfigIfNeeded] when [WebDavConfigState.isCorrupted] is true.
     */
    fun observeWebDavConfig(): Flow<WebDavConfigState> =
        combine(
            dataStore.data.map { prefs -> decodeWebDavFromPrefs(prefs) },
            webDavClearedNoticeFlow,
        ) { decoded, clearedNotice ->
            when (decoded) {
                DecodedValue.Missing -> WebDavConfigState(
                    config = null,
                    isCorrupted = false,
                    wasClearedDueToDecryptionFailure = clearedNotice,
                )
                is DecodedValue.Valid -> WebDavConfigState(
                    config = decoded.value,
                    isCorrupted = false,
                    wasClearedDueToDecryptionFailure = false,
                )
                DecodedValue.Corrupted -> WebDavConfigState(
                    config = null,
                    isCorrupted = true,
                    wasClearedDueToDecryptionFailure = true,
                )
                DecodedValue.TransientError -> WebDavConfigState(
                    config = null,
                    isCorrupted = false,
                    wasClearedDueToDecryptionFailure = clearedNotice,
                )
            }
        }.flowOn(ioDispatcher)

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

    suspend fun clearCorruptedWebDavConfigIfNeeded(): Boolean {
        var cleared = false
        dataStore.edit { prefs ->
            if (decodeWebDavFromPrefs(prefs) == DecodedValue.Corrupted) {
                prefs.remove(KEY_WEBDAV_CONFIG_ENC)
                cleared = true
            }
        }
        if (cleared) {
            webDavClearedNoticeFlow.value = true
        }
        return cleared
    }

    fun acknowledgeDecryptionResetNotice() {
        webDavClearedNoticeFlow.value = false
    }

    suspend fun saveWebDavConfig(config: WebDavConfig) {
        dataStore.edit { prefs ->
            val existing = (decodeWebDavFromPrefs(prefs) as? DecodedValue.Valid)?.value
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
        webDavClearedNoticeFlow.value = false
    }

    suspend fun updateWebDavLastBackupTime(epochMillis: Long) {
        dataStore.edit { prefs ->
            val decoded = decodeWebDavFromPrefs(prefs)
            if (decoded is DecodedValue.Valid) {
                val updated = decoded.value.copy(lastBackupAtEpochMillis = epochMillis)
                val encodedJson = json.encodeToString(updated)
                prefs[KEY_WEBDAV_CONFIG_ENC] = cryptoProvider.encrypt(encodedJson, AAD_WEBDAV_CONFIG)
            }
        }
    }

    suspend fun clearWebDavConfig() {
        dataStore.edit { prefs ->
            prefs.remove(KEY_WEBDAV_CONFIG_ENC)
        }
        webDavClearedNoticeFlow.value = false
    }

    // endregion

    // region AI Model Profiles

    fun observeAiProfiles(): Flow<AiProfilesState> =
        combine(
            dataStore.data.map { prefs -> decodeAiProfilesFromPrefs(prefs) },
            aiClearedNoticeFlow,
        ) { decoded, clearedNotice ->
            when (decoded) {
                DecodedValue.Missing -> AiProfilesState(
                    config = AiProfilesConfig(),
                    isCorrupted = false,
                    wasClearedDueToDecryptionFailure = clearedNotice,
                )
                is DecodedValue.Valid -> AiProfilesState(
                    config = normalizeAiProfilesConfig(decoded.value),
                    isCorrupted = false,
                    wasClearedDueToDecryptionFailure = false,
                )
                DecodedValue.Corrupted -> AiProfilesState(
                    config = AiProfilesConfig(),
                    isCorrupted = true,
                    wasClearedDueToDecryptionFailure = true,
                )
                DecodedValue.TransientError -> AiProfilesState(
                    config = AiProfilesConfig(),
                    isCorrupted = false,
                    wasClearedDueToDecryptionFailure = clearedNotice,
                )
            }
        }.flowOn(ioDispatcher)

    suspend fun getAiProfiles(): AiProfilesState {
        val current = observeAiProfiles().first()
        if (current.isCorrupted) {
            clearCorruptedAiProfilesIfNeeded()
            return AiProfilesState(
                config = AiProfilesConfig(),
                isCorrupted = false,
                wasClearedDueToDecryptionFailure = true,
            )
        }
        return current
    }

    suspend fun clearCorruptedAiProfilesIfNeeded(): Boolean {
        var cleared = false
        dataStore.edit { prefs ->
            if (decodeAiProfilesFromPrefs(prefs) == DecodedValue.Corrupted) {
                prefs.remove(KEY_AI_PROFILES_ENC)
                cleared = true
            }
        }
        if (cleared) {
            aiClearedNoticeFlow.value = true
        }
        return cleared
    }

    fun acknowledgeAiDecryptionResetNotice() {
        aiClearedNoticeFlow.value = false
    }

    suspend fun upsertAiProfile(profile: AiModelProfile) {
        val sanitized = profile.copy(
            id = profile.id.trim(),
            name = profile.name.trim(),
            baseUrl = profile.baseUrl.trim(),
            apiKey = profile.apiKey.trim(),
            modelName = profile.modelName.trim(),
        )
        require(sanitized.isConfigured) { "AI profile must contain non-blank id, name, baseUrl, apiKey, and modelName" }

        dataStore.edit { prefs ->
            val current = (decodeAiProfilesFromPrefs(prefs) as? DecodedValue.Valid)?.value
                ?: AiProfilesConfig()
            val updatedList = current.profiles.toMutableList()
            val existingIdx = updatedList.indexOfFirst { it.id == sanitized.id }
            if (existingIdx >= 0) {
                val preservedCreatedAt = updatedList[existingIdx].createdAtEpochMillis
                updatedList[existingIdx] = sanitized.copy(
                    createdAtEpochMillis = if (sanitized.createdAtEpochMillis > 0L) {
                        sanitized.createdAtEpochMillis
                    } else {
                        preservedCreatedAt
                    },
                )
            } else {
                updatedList.add(sanitized)
            }

            // Auto-assign defaultProfileId if empty or pointing to a missing profile
            val nextDefaultId = current.defaultProfileId
                ?.takeIf { id -> updatedList.any { it.id == id } }
                ?: sanitized.id
            // Unbind visionProfileId if this profile disabled supportsVision
            val nextVisionId = current.visionProfileId
                ?.takeIf { id -> updatedList.any { it.id == id && it.supportsVision } }

            val normalized = AiProfilesConfig(
                profiles = updatedList,
                defaultProfileId = nextDefaultId,
                visionProfileId = nextVisionId,
            )
            prefs[KEY_AI_PROFILES_ENC] = cryptoProvider.encrypt(
                json.encodeToString(normalized),
                AAD_AI_PROFILES,
            )
        }
        aiClearedNoticeFlow.value = false
    }

    suspend fun deleteAiProfile(profileId: String) {
        dataStore.edit { prefs ->
            val current = (decodeAiProfilesFromPrefs(prefs) as? DecodedValue.Valid)?.value
                ?: return@edit
            val remaining = current.profiles.filterNot { it.id == profileId }
            if (remaining.isEmpty()) {
                prefs.remove(KEY_AI_PROFILES_ENC)
                return@edit
            }
            val normalized = normalizeAiProfilesConfig(
                current.copy(profiles = remaining),
            )
            prefs[KEY_AI_PROFILES_ENC] = cryptoProvider.encrypt(
                json.encodeToString(normalized),
                AAD_AI_PROFILES,
            )
        }
    }

    suspend fun setDefaultAiProfile(profileId: String): Boolean {
        var updated = false
        dataStore.edit { prefs ->
            val current = (decodeAiProfilesFromPrefs(prefs) as? DecodedValue.Valid)?.value
                ?: return@edit
            if (current.profiles.none { it.id == profileId }) return@edit
            val normalized = normalizeAiProfilesConfig(current.copy(defaultProfileId = profileId))
            prefs[KEY_AI_PROFILES_ENC] = cryptoProvider.encrypt(
                json.encodeToString(normalized),
                AAD_AI_PROFILES,
            )
            updated = true
        }
        return updated
    }

    /**
     * Assigns a dedicated vision profile (must exist and have `supportsVision == true`),
     * or passes `null` to clear the dedicated override and follow the default profile.
     */
    suspend fun setVisionAiProfile(profileId: String?): Boolean {
        var updated = false
        dataStore.edit { prefs ->
            val current = (decodeAiProfilesFromPrefs(prefs) as? DecodedValue.Valid)?.value
                ?: return@edit
            if (profileId != null && current.profiles.none { it.id == profileId && it.supportsVision }) {
                return@edit
            }
            val normalized = normalizeAiProfilesConfig(current.copy(visionProfileId = profileId))
            prefs[KEY_AI_PROFILES_ENC] = cryptoProvider.encrypt(
                json.encodeToString(normalized),
                AAD_AI_PROFILES,
            )
            updated = true
        }
        return updated
    }

    suspend fun clearAllAiProfiles() {
        dataStore.edit { prefs ->
            prefs.remove(KEY_AI_PROFILES_ENC)
        }
        aiClearedNoticeFlow.value = false
    }

    // region AI Chat Memory Config (non-sensitive preferences)

    fun observeAiChatMemoryConfig(): Flow<AiChatMemoryConfig> =
        dataStore.data.map { prefs -> decodeAiChatMemoryConfig(prefs) }

    suspend fun getAiChatMemoryConfig(): AiChatMemoryConfig =
        observeAiChatMemoryConfig().first()

    suspend fun saveAiChatMemoryConfig(config: AiChatMemoryConfig): AiChatMemoryConfig {
        val normalized = config.normalized()
        dataStore.edit { prefs ->
            prefs[KEY_AI_CHAT_MAX_SAVED] = normalized.maxSavedMessages
            prefs[KEY_AI_CHAT_CONTEXT_WINDOW] = normalized.contextWindowMessages
        }
        return normalized
    }

    private fun decodeAiChatMemoryConfig(prefs: Preferences): AiChatMemoryConfig {
        val saved = prefs[KEY_AI_CHAT_MAX_SAVED] ?: AiChatMemoryConfig.DEFAULT_MAX_SAVED_MESSAGES
        val window = prefs[KEY_AI_CHAT_CONTEXT_WINDOW] ?: AiChatMemoryConfig.DEFAULT_CONTEXT_WINDOW_MESSAGES
        return AiChatMemoryConfig(
            maxSavedMessages = saved,
            contextWindowMessages = window,
        ).normalized()
    }

    // endregion

    // region AI Persistent Custom Rules (non-sensitive preferences)

    fun observeAiCustomRules(): Flow<AiCustomRulesConfig> =
        dataStore.data
            .map { prefs -> decodeAiCustomRules(prefs) }
            .flowOn(ioDispatcher)

    suspend fun getAiCustomRules(): AiCustomRulesConfig =
        observeAiCustomRules().first()

    suspend fun addAiCustomRule(
        rawContent: String,
        createdAtEpochMillis: Long,
        explicitId: String? = null,
        enabled: Boolean = true,
    ): AiRuleMutationResult {
        val cleanContent = AiCustomRulesConfig.sanitizeContent(rawContent)
        if (cleanContent.isEmpty()) return AiRuleMutationResult.BlankContent
        val dupKey = AiCustomRulesConfig.normalizeForDuplicateCheck(cleanContent)
        var outcome: AiRuleMutationResult = AiRuleMutationResult.BlankContent

        dataStore.edit { prefs ->
            val current = decodeAiCustomRules(prefs).rules
            val existingDup = current.firstOrNull {
                AiCustomRulesConfig.normalizeForDuplicateCheck(it.content) == dupKey
            }
            if (existingDup != null) {
                outcome = AiRuleMutationResult.AlreadyExists(existingDup)
                return@edit
            }
            if (current.size >= AiCustomRulesConfig.MAX_RULES) {
                outcome = AiRuleMutationResult.LimitReached(AiCustomRulesConfig.MAX_RULES)
                return@edit
            }
            val ruleId = explicitId?.trim()?.takeIf { id -> id.isNotEmpty() && current.none { it.id == id } }
                ?: UUID.randomUUID().toString()
            val newRule = AiCustomRule(
                id = ruleId,
                content = cleanContent,
                enabled = enabled,
                createdAtEpochMillis = createdAtEpochMillis,
            )
            val updated = AiCustomRulesConfig(rules = current + newRule).normalized()
            prefs[KEY_AI_CUSTOM_RULES] = json.encodeToString(updated)
            outcome = AiRuleMutationResult.Success(newRule)
        }
        return outcome
    }

    suspend fun updateAiCustomRuleContent(
        ruleId: String,
        rawContent: String,
    ): AiRuleMutationResult {
        val cleanContent = AiCustomRulesConfig.sanitizeContent(rawContent)
        if (cleanContent.isEmpty()) return AiRuleMutationResult.BlankContent
        val dupKey = AiCustomRulesConfig.normalizeForDuplicateCheck(cleanContent)
        var outcome: AiRuleMutationResult = AiRuleMutationResult.NotFound

        dataStore.edit { prefs ->
            val current = decodeAiCustomRules(prefs).rules
            val targetIdx = current.indexOfFirst { it.id == ruleId }
            if (targetIdx < 0) {
                outcome = AiRuleMutationResult.NotFound
                return@edit
            }
            val existingDup = current.firstOrNull {
                it.id != ruleId && AiCustomRulesConfig.normalizeForDuplicateCheck(it.content) == dupKey
            }
            if (existingDup != null) {
                outcome = AiRuleMutationResult.AlreadyExists(existingDup)
                return@edit
            }
            val updatedRule = current[targetIdx].copy(content = cleanContent)
            val mutable = current.toMutableList()
            mutable[targetIdx] = updatedRule
            prefs[KEY_AI_CUSTOM_RULES] = json.encodeToString(AiCustomRulesConfig(rules = mutable))
            outcome = AiRuleMutationResult.Success(updatedRule)
        }
        return outcome
    }

    suspend fun setAiCustomRuleEnabled(
        ruleId: String,
        enabled: Boolean,
    ): Boolean {
        var updated = false
        dataStore.edit { prefs ->
            val current = decodeAiCustomRules(prefs).rules
            val targetIdx = current.indexOfFirst { it.id == ruleId }
            if (targetIdx < 0) return@edit
            if (current[targetIdx].enabled == enabled) {
                updated = true
                return@edit
            }
            val mutable = current.toMutableList()
            mutable[targetIdx] = mutable[targetIdx].copy(enabled = enabled)
            prefs[KEY_AI_CUSTOM_RULES] = json.encodeToString(AiCustomRulesConfig(rules = mutable))
            updated = true
        }
        return updated
    }

    suspend fun deleteAiCustomRule(ruleId: String): Boolean {
        var deleted = false
        dataStore.edit { prefs ->
            val current = decodeAiCustomRules(prefs).rules
            val remaining = current.filterNot { it.id == ruleId }
            if (remaining.size == current.size) return@edit
            prefs[KEY_AI_CUSTOM_RULES] = json.encodeToString(AiCustomRulesConfig(rules = remaining))
            deleted = true
        }
        return deleted
    }

    /**
     * Atomically validates and appends multiple AI custom rules inside a single DataStore edit.
     */
    suspend fun addAiCustomRulesBatch(
        entries: List<AiCustomRule>,
    ): AiRulesBatchAddResult {
        if (entries.isEmpty()) return AiRulesBatchAddResult.Success(emptyList())
        var outcome: AiRulesBatchAddResult = AiRulesBatchAddResult.Failure("规则写入失败")
        dataStore.edit { prefs ->
            val current = decodeAiCustomRules(prefs).rules
            val seenIds = current.mapTo(mutableSetOf()) { it.id }
            val seenDupKeys = current.mapTo(mutableSetOf()) {
                AiCustomRulesConfig.normalizeForDuplicateCheck(it.content)
            }
            val toAdd = mutableListOf<AiCustomRule>()
            for (entry in entries) {
                val clean = AiCustomRulesConfig.sanitizeContent(entry.content)
                if (clean.isEmpty()) {
                    outcome = AiRulesBatchAddResult.Failure("规则内容不能为空")
                    return@edit
                }
                val dupKey = AiCustomRulesConfig.normalizeForDuplicateCheck(clean)
                if (!seenDupKeys.add(dupKey)) {
                    outcome = AiRulesBatchAddResult.Failure("规则「$clean」已存在")
                    return@edit
                }
                val id = entry.id.trim().takeIf { it.isNotEmpty() && seenIds.add(it) }
                    ?: UUID.randomUUID().toString().also { seenIds.add(it) }
                toAdd.add(entry.copy(id = id, content = clean))
            }
            if (current.size + toAdd.size > AiCustomRulesConfig.MAX_RULES) {
                outcome = AiRulesBatchAddResult.Failure("最多支持 ${AiCustomRulesConfig.MAX_RULES} 条持久化 AI 规则")
                return@edit
            }
            val updated = AiCustomRulesConfig(rules = current + toAdd).normalized()
            prefs[KEY_AI_CUSTOM_RULES] = json.encodeToString(updated)
            outcome = AiRulesBatchAddResult.Success(toAdd)
        }
        return outcome
    }

    /**
     * Best-effort compensation helper: removes the specified rule IDs inside a single DataStore edit.
     */
    suspend fun deleteAiCustomRulesBatch(ruleIds: Collection<String>) {
        if (ruleIds.isEmpty()) return
        val targetSet = ruleIds.toSet()
        dataStore.edit { prefs ->
            val current = decodeAiCustomRules(prefs).rules
            val remaining = current.filterNot { it.id in targetSet }
            if (remaining.size != current.size) {
                prefs[KEY_AI_CUSTOM_RULES] = json.encodeToString(AiCustomRulesConfig(rules = remaining))
            }
        }
    }

    /**
     * Atomically verifies every expected `(ruleId -> content)` matches current state and deletes
     * them inside a single DataStore edit, eliminating TOCTOU races during undo.
     */
    suspend fun deleteAiCustomRulesIfUnchanged(
        expectedContentById: Map<String, String>,
    ): AiRulesBatchDeleteResult {
        if (expectedContentById.isEmpty()) return AiRulesBatchDeleteResult.Success(emptyList())
        var outcome: AiRulesBatchDeleteResult = AiRulesBatchDeleteResult.Conflict("撤销校验失败")
        dataStore.edit { prefs ->
            val current = decodeAiCustomRules(prefs).rules
            val currentById = current.associateBy { it.id }
            val deleted = mutableListOf<AiCustomRule>()
            for ((ruleId, expectedContent) in expectedContentById) {
                val found = currentById[ruleId]
                if (found == null) {
                    outcome = AiRulesBatchDeleteResult.Conflict("持久化 AI 规则「$expectedContent」已被手动删除")
                    return@edit
                }
                if (found.content != expectedContent) {
                    outcome = AiRulesBatchDeleteResult.Conflict("持久化 AI 规则「$expectedContent」已被手动修改，为避免覆盖已中止撤销")
                    return@edit
                }
                deleted.add(found)
            }
            val deleteIds = expectedContentById.keys
            val remaining = current.filterNot { it.id in deleteIds }
            prefs[KEY_AI_CUSTOM_RULES] = json.encodeToString(AiCustomRulesConfig(rules = remaining))
            outcome = AiRulesBatchDeleteResult.Success(deleted)
        }
        return outcome
    }

    /**
     * Restores previously deleted rules in a single DataStore edit (compensation if DB undo fails).
     */
    suspend fun restoreAiCustomRulesBatch(rulesToRestore: List<AiCustomRule>) {
        if (rulesToRestore.isEmpty()) return
        dataStore.edit { prefs ->
            val current = decodeAiCustomRules(prefs).rules
            val existingIds = current.mapTo(mutableSetOf()) { it.id }
            val existingDup = current.mapTo(mutableSetOf()) {
                AiCustomRulesConfig.normalizeForDuplicateCheck(it.content)
            }
            val toAdd = rulesToRestore.filter {
                it.id !in existingIds &&
                    AiCustomRulesConfig.normalizeForDuplicateCheck(it.content) !in existingDup
            }
            if (toAdd.isNotEmpty()) {
                val merged = AiCustomRulesConfig(rules = current + toAdd).normalized()
                prefs[KEY_AI_CUSTOM_RULES] = json.encodeToString(merged)
            }
        }
    }

    private fun decodeAiCustomRules(prefs: Preferences): AiCustomRulesConfig {
        val raw = prefs[KEY_AI_CUSTOM_RULES] ?: return AiCustomRulesConfig()
        return try {
            json.decodeFromString<AiCustomRulesConfig>(raw).normalized()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            AiCustomRulesConfig()
        }
    }

    // endregion

    // region Auto-Capture Config (non-sensitive preferences)

    fun observeAutoCaptureConfig(): Flow<AutoCaptureConfig> =
        dataStore.data.map { prefs -> decodeAutoCaptureConfig(prefs) }

    suspend fun getAutoCaptureConfig(): AutoCaptureConfig =
        observeAutoCaptureConfig().first()

    suspend fun saveAutoCaptureConfig(config: AutoCaptureConfig): AutoCaptureConfig {
        dataStore.edit { prefs ->
            prefs[KEY_AUTO_CAPTURE_CONFIG] = json.encodeToString(config)
        }
        return config
    }

    suspend fun updateAutoCaptureConfig(
        transform: (AutoCaptureConfig) -> AutoCaptureConfig,
    ): AutoCaptureConfig {
        var updated = AutoCaptureConfig()
        dataStore.edit { prefs ->
            val current = decodeAutoCaptureConfig(prefs)
            updated = transform(current)
            prefs[KEY_AUTO_CAPTURE_CONFIG] = json.encodeToString(updated)
        }
        return updated
    }

    private fun decodeAutoCaptureConfig(prefs: Preferences): AutoCaptureConfig {
        val raw = prefs[KEY_AUTO_CAPTURE_CONFIG] ?: return AutoCaptureConfig()
        return try {
            json.decodeFromString<AutoCaptureConfig>(raw)
        } catch (_: Exception) {
            AutoCaptureConfig()
        }
    }

    // endregion

    // region Quick-Entry Config (non-sensitive preferences)

    fun observeQuickEntryConfig(): Flow<QuickEntryConfig> =
        dataStore.data.map { prefs -> decodeQuickEntryConfig(prefs) }

    suspend fun getQuickEntryConfig(): QuickEntryConfig =
        observeQuickEntryConfig().first()

    suspend fun saveQuickEntryConfig(config: QuickEntryConfig): QuickEntryConfig {
        val normalized = config.normalized()
        dataStore.edit { prefs ->
            prefs[KEY_QUICK_ENTRY_CONFIG] = json.encodeToString(normalized)
        }
        return normalized
    }

    suspend fun updateQuickEntryConfig(
        transform: (QuickEntryConfig) -> QuickEntryConfig,
    ): QuickEntryConfig {
        var updated = QuickEntryConfig()
        dataStore.edit { prefs ->
            val current = decodeQuickEntryConfig(prefs)
            updated = transform(current).normalized()
            prefs[KEY_QUICK_ENTRY_CONFIG] = json.encodeToString(updated)
        }
        return updated
    }

    suspend fun getEveningReminderLastFiredDate(): String? =
        dataStore.data.map { prefs -> prefs[KEY_EVENING_REMINDER_LAST_FIRED] }.first()

    suspend fun setEveningReminderLastFiredDate(isoDate: String) {
        dataStore.edit { prefs ->
            prefs[KEY_EVENING_REMINDER_LAST_FIRED] = isoDate
        }
    }

    private fun decodeQuickEntryConfig(prefs: Preferences): QuickEntryConfig {
        val raw = prefs[KEY_QUICK_ENTRY_CONFIG] ?: return QuickEntryConfig()
        return try {
            json.decodeFromString<QuickEntryConfig>(raw).normalized()
        } catch (_: Exception) {
            QuickEntryConfig()
        }
    }

    // endregion

    // region Home Hero Display Mode

    fun observeHomeHeroMode(): Flow<HomeHeroDisplayMode> =
        dataStore.data
            .map { prefs -> HomeHeroDisplayMode.fromStorageValue(prefs[KEY_HOME_HERO_MODE]) }
            .flowOn(ioDispatcher)

    suspend fun setHomeHeroMode(mode: HomeHeroDisplayMode) {
        dataStore.edit { prefs ->
            prefs[KEY_HOME_HERO_MODE] = mode.storageValue
        }
    }

    // endregion

    // region Setup Guide Completion

    fun observeSetupGuideCompleted(): Flow<Boolean> =
        dataStore.data
            .map { prefs -> prefs[KEY_SETUP_GUIDE_COMPLETED] ?: false }
            .flowOn(ioDispatcher)

    suspend fun setSetupGuideCompleted(completed: Boolean) {
        dataStore.edit { prefs ->
            prefs[KEY_SETUP_GUIDE_COMPLETED] = completed
        }
    }

    // endregion

    private fun normalizeAiProfilesConfig(config: AiProfilesConfig): AiProfilesConfig {
        val list = config.profiles
        if (list.isEmpty()) return AiProfilesConfig()
        val validDefault = config.defaultProfileId
            ?.takeIf { id -> list.any { it.id == id } }
            ?: list.first().id
        val validVision = config.visionProfileId
            ?.takeIf { id -> list.any { it.id == id && it.supportsVision } }
        return AiProfilesConfig(
            profiles = list,
            defaultProfileId = validDefault,
            visionProfileId = validVision,
        )
    }

    // endregion

    private fun decodeWebDavFromPrefs(prefs: Preferences): DecodedValue<WebDavConfig> {
        val encrypted = prefs[KEY_WEBDAV_CONFIG_ENC]
        if (encrypted.isNullOrBlank()) return DecodedValue.Missing
        return try {
            val decrypted = cryptoProvider.decrypt(encrypted, AAD_WEBDAV_CONFIG)
            DecodedValue.Valid(json.decodeFromString<WebDavConfig>(decrypted))
        } catch (e: CancellationException) {
            throw e
        } catch (_: GeneralSecurityException) {
            DecodedValue.Corrupted
        } catch (_: IllegalArgumentException) {
            DecodedValue.Corrupted
        } catch (_: SerializationException) {
            DecodedValue.Corrupted
        } catch (_: Exception) {
            DecodedValue.TransientError
        }
    }

    private fun decodeAiProfilesFromPrefs(prefs: Preferences): DecodedValue<AiProfilesConfig> {
        val encrypted = prefs[KEY_AI_PROFILES_ENC]
        if (encrypted.isNullOrBlank()) return DecodedValue.Missing
        return try {
            val decrypted = cryptoProvider.decrypt(encrypted, AAD_AI_PROFILES)
            DecodedValue.Valid(json.decodeFromString<AiProfilesConfig>(decrypted))
        } catch (e: CancellationException) {
            throw e
        } catch (_: GeneralSecurityException) {
            DecodedValue.Corrupted
        } catch (_: IllegalArgumentException) {
            DecodedValue.Corrupted
        } catch (_: SerializationException) {
            DecodedValue.Corrupted
        } catch (_: Exception) {
            DecodedValue.TransientError
        }
    }

    private sealed interface DecodedValue<out T> {
        data object Missing : DecodedValue<Nothing>
        data class Valid<T>(val value: T) : DecodedValue<T>
        data object Corrupted : DecodedValue<Nothing>
        data object TransientError : DecodedValue<Nothing>
    }

    companion object {
        const val DATASTORE_NAME: String = "finspark_encrypted_settings"
        internal val KEY_WEBDAV_CONFIG_ENC = stringPreferencesKey("webdav_config_enc_v1")
        internal val KEY_AI_PROFILES_ENC = stringPreferencesKey("ai_profiles_enc_v1")
        internal val KEY_AI_CHAT_MAX_SAVED = intPreferencesKey("ai_chat_max_saved_v1")
        internal val KEY_AI_CHAT_CONTEXT_WINDOW = intPreferencesKey("ai_chat_context_window_v1")
        internal val KEY_AI_CUSTOM_RULES = stringPreferencesKey("ai_custom_rules_v1")
        internal val KEY_AUTO_CAPTURE_CONFIG = stringPreferencesKey("auto_capture_config_v1")
        internal val KEY_QUICK_ENTRY_CONFIG = stringPreferencesKey("quick_entry_config_v1")
        internal val KEY_EVENING_REMINDER_LAST_FIRED = stringPreferencesKey("evening_reminder_last_fired_date_v1")
        internal val KEY_HOME_HERO_MODE = stringPreferencesKey("home_hero_mode_v1")
        internal val KEY_SETUP_GUIDE_COMPLETED = booleanPreferencesKey("setup_guide_completed_v1")
        private const val AAD_WEBDAV_CONFIG: String = "finspark:webdav_config:v1"
        private const val AAD_AI_PROFILES: String = "finspark:ai_profiles:v1"
    }
}
