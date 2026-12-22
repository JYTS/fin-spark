package com.finspark.app.ai

import android.app.Application
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.finspark.app.data.local.db.FinSparkDatabase
import com.finspark.app.data.local.db.PrepopulateCallback
import com.finspark.app.data.local.prefs.AiModelProfile
import com.finspark.app.data.local.prefs.AiReasoningEffort
import com.finspark.app.data.local.prefs.EncryptedSettingsStore
import com.finspark.app.data.local.prefs.InMemoryTinkCryptoProvider
import com.finspark.app.data.local.prefs.WebDavConfig
import com.finspark.app.data.repository.CategoryRepository
import com.finspark.app.data.repository.NewTransactionDraft
import com.finspark.app.data.repository.SaveBatchResult
import com.finspark.app.data.repository.SaveTransactionResult
import com.finspark.app.data.repository.TransactionRepository
import com.finspark.app.domain.model.TransactionSource
import com.finspark.app.domain.model.TransactionType
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class AiProfilesAndBatchRepoTest {

    private val zone = ZoneId.of("Asia/Shanghai")
    private val fixedClock = Clock.fixed(Instant.parse("2026-12-22T04:00:00Z"), zone)

    private lateinit var database: FinSparkDatabase
    private lateinit var categoryRepo: CategoryRepository
    private lateinit var txRepo: TransactionRepository

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        database = Room.inMemoryDatabaseBuilder(context, FinSparkDatabase::class.java)
            .addCallback(PrepopulateCallback())
            .setQueryExecutor { it.run() }
            .setTransactionExecutor { it.run() }
            .allowMainThreadQueries()
            .build()
        categoryRepo = CategoryRepository(database)
        txRepo = TransactionRepository(database, fixedClock)
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun encryptedStore_managesMultiProfilesDefaultVisionRoutingAndIsolatedCorruption() = runTest {
        val dataStore = InMemoryPrefsDataStore()
        val crypto1 = InMemoryTinkCryptoProvider()
        val store = EncryptedSettingsStore(dataStore, crypto1)

        val deepseek = AiModelProfile(
            id = "ds",
            name = "DeepSeek",
            baseUrl = "https://api.deepseek.com",
            apiKey = "sk-secret-deepseek-key",
            modelName = "deepseek-chat",
            supportsVision = false,
            reasoningEffort = AiReasoningEffort.LOW,
            createdAtEpochMillis = 1_000L,
        )
        // toString() must never expose apiKey
        assertFalse(deepseek.toString().contains("sk-secret-deepseek-key"))
        assertTrue(deepseek.toString().contains("apiKey=***"))
        assertTrue(deepseek.toString().contains("reasoningEffort=LOW"))

        // First profile automatically becomes default; vision resolution is null since supportsVision=false
        store.upsertAiProfile(deepseek)
        var state = store.observeAiProfiles().first()
        assertEquals("ds", state.config.defaultProfileId)
        assertEquals("ds", state.config.resolveTextProfile()?.id)
        assertEquals(AiReasoningEffort.LOW, state.config.resolveTextProfile()?.reasoningEffort)
        assertNull(state.config.resolveVisionProfile())

        // Add vision-capable Gemini profile and assign as dedicated vision model
        val gemini = AiModelProfile(
            id = "gem",
            name = "Gemini Flash",
            baseUrl = "https://generativelanguage.googleapis.com/v1beta/openai",
            apiKey = "sk-secret-gemini-key",
            modelName = "gemini-2.5-flash",
            supportsVision = true,
            createdAtEpochMillis = 2_000L,
        )
        store.upsertAiProfile(gemini)
        assertFalse(store.setVisionAiProfile("ds")) // non-vision rejected
        assertTrue(store.setVisionAiProfile("gem"))

        state = store.observeAiProfiles().first()
        assertEquals("ds", state.config.resolveTextProfile()?.id)
        assertEquals("gem", state.config.resolveVisionProfile()?.id)

        // Clearing dedicated vision override returns to following default (which is non-vision)
        assertTrue(store.setVisionAiProfile(null))
        state = store.observeAiProfiles().first()
        assertNull(state.config.visionProfileId)
        assertNull(state.config.resolveVisionProfile())

        // Switching default to vision-capable Gemini allows screenshot fallback automatically
        assertTrue(store.setDefaultAiProfile("gem"))
        assertEquals("gem", store.observeAiProfiles().first().config.resolveVisionProfile()?.id)

        // Setting dedicated vision and then disabling supportsVision unbinds visionProfileId cleanly
        assertTrue(store.setVisionAiProfile("gem"))
        store.upsertAiProfile(gemini.copy(supportsVision = false))
        state = store.observeAiProfiles().first()
        assertNull(state.config.visionProfileId)

        // Isolated Keystore corruption notice: WebDAV and AI notices stay independent
        store.saveWebDavConfig(WebDavConfig("https://dav.example.com", "FinSpark", "user", "pass"))
        val rotatedCryptoStore = EncryptedSettingsStore(dataStore, InMemoryTinkCryptoProvider())
        val corruptedAi = rotatedCryptoStore.observeAiProfiles().first()
        assertTrue(corruptedAi.isCorrupted)
        assertTrue(rotatedCryptoStore.clearCorruptedAiProfilesIfNeeded())
        val recoveredAi = rotatedCryptoStore.observeAiProfiles().first()
        assertFalse(recoveredAi.isCorrupted)
        assertTrue(recoveredAi.wasClearedDueToDecryptionFailure)
        assertTrue(recoveredAi.config.profiles.isEmpty())
        rotatedCryptoStore.acknowledgeAiDecryptionResetNotice()
        assertFalse(rotatedCryptoStore.observeAiProfiles().first().wasClearedDueToDecryptionFailure)
    }

    @Test
    fun batchInsert_isAtomicOnFailureAndStripsRawContentForAiImage() = runTest {
        val expenseCats = categoryRepo.observeActiveByType(TransactionType.EXPENSE).first()
        val incomeCats = categoryRepo.observeActiveByType(TransactionType.INCOME).first()
        val food = expenseCats[0]
        val transit = expenseCats[1]
        val salary = incomeCats[0]
        val now = fixedClock.millis()

        // Failure on 2nd draft (type mismatch: EXPENSE with INCOME category) must roll back 1st draft!
        val failedBatch = txRepo.createTransactionsBatch(
            listOf(
                NewTransactionDraft(
                    amountCents = 3_200L,
                    type = TransactionType.EXPENSE,
                    categoryId = food.id,
                    note = "应被回滚的牛肉面",
                    occurredAt = now,
                    source = TransactionSource.AI_TEXT,
                    rawContent = "牛肉面 32",
                ),
                NewTransactionDraft(
                    amountCents = 1_800L,
                    type = TransactionType.EXPENSE,
                    categoryId = salary.id, // mismatch!
                    note = "错误类型",
                    occurredAt = now,
                    source = TransactionSource.AI_TEXT,
                ),
            ),
        )
        assertTrue(failedBatch is SaveBatchResult.Failure)
        val fail = failedBatch as SaveBatchResult.Failure
        assertEquals(1, fail.failedIndex)
        assertEquals(SaveTransactionResult.CategoryTypeMismatch, fail.reason)

        // Verify zero rows committed after rollback
        val afterRollback = txRepo.observeByRange(0L, Long.MAX_VALUE).first()
        assertTrue(afterRollback.isEmpty())

        // Valid multi-draft batch commits atomically and forces AI_IMAGE rawContent = null
        val okBatch = txRepo.createTransactionsBatch(
            listOf(
                NewTransactionDraft(
                    amountCents = 3_200L,
                    type = TransactionType.EXPENSE,
                    categoryId = food.id,
                    note = " 牛肉面 ",
                    occurredAt = now,
                    source = TransactionSource.AI_TEXT,
                    rawContent = "午饭牛肉面 32，下午打车 18",
                ),
                NewTransactionDraft(
                    amountCents = 1_800L,
                    type = TransactionType.EXPENSE,
                    categoryId = transit.id,
                    note = "打车",
                    occurredAt = now + 1000L,
                    source = TransactionSource.AI_IMAGE,
                    rawContent = "data:image/jpeg;base64,MUST_BE_STRIPPED",
                ),
            ),
        )
        assertTrue(okBatch is SaveBatchResult.Success)
        val ids = (okBatch as SaveBatchResult.Success).transactionIds
        assertEquals(2, ids.size)

        val savedFirst = txRepo.getById(ids[0])
        val savedSecond = txRepo.getById(ids[1])
        assertNotNull(savedFirst)
        assertNotNull(savedSecond)
        assertEquals("牛肉面", savedFirst!!.note)
        assertEquals("午饭牛肉面 32，下午打车 18", savedFirst.rawContent)
        assertEquals(TransactionSource.AI_IMAGE, savedSecond!!.source)
        assertNull(savedSecond.rawContent)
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
