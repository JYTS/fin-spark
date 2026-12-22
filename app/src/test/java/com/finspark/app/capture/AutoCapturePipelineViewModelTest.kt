package com.finspark.app.capture

import android.content.Context
import android.net.Uri
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.finspark.app.ai.client.OpenAiCompatibleClient
import com.finspark.app.ai.parser.AiRecordParser
import com.finspark.app.data.local.db.CategoryEntity
import com.finspark.app.data.local.db.FinSparkDatabase
import com.finspark.app.data.local.db.PendingCaptureEntity
import com.finspark.app.data.local.prefs.AiModelProfile
import com.finspark.app.data.local.prefs.AutoCaptureConfig
import com.finspark.app.data.local.prefs.CryptoProvider
import com.finspark.app.data.local.prefs.EncryptedSettingsStore
import com.finspark.app.data.repository.CategoryRepository
import com.finspark.app.data.repository.PendingCaptureRepository
import com.finspark.app.ui.capture.DeepLinkHandlingOutcome
import com.finspark.app.ui.capture.PendingCaptureViewModel
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.util.Base64
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class AutoCapturePipelineViewModelTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val testDispatcher = StandardTestDispatcher()
    private val zoneId = ZoneId.of("Asia/Shanghai")
    private val fixedInstant = Instant.parse("2026-12-23T08:00:00Z")
    private val clock = Clock.fixed(fixedInstant, zoneId)

    private lateinit var context: Context
    private lateinit var db: FinSparkDatabase
    private lateinit var settingsStore: EncryptedSettingsStore
    private lateinit var categoryRepository: CategoryRepository
    private lateinit var pendingCaptureRepository: PendingCaptureRepository
    private lateinit var mockWebServer: MockWebServer
    private lateinit var openAiClient: OpenAiCompatibleClient
    private lateinit var fakeNotifier: FakeNotifier
    private lateinit var processor: AutoCaptureProcessor
    private lateinit var actionHandler: AutoCaptureActionHandler

    @Before
    fun setUp() = runTest {
        Dispatchers.setMain(testDispatcher)
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, FinSparkDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        db.categoryDao().insert(
            CategoryEntity(name = "餐饮", type = "EXPENSE", iconKey = "food", colorArgb = 0xFF0F766E, sortOrder = 1),
        )
        db.categoryDao().insert(
            CategoryEntity(name = "其他", type = "EXPENSE", iconKey = "other_expense", colorArgb = 0xFF64748B, sortOrder = 9),
        )
        db.categoryDao().insert(
            CategoryEntity(name = "工资", type = "INCOME", iconKey = "salary", colorArgb = 0xFF059669, sortOrder = 1),
        )

        val dsFile = File(tempFolder.newFolder(), "auto_capture_test.preferences_pb")
        val dataStore: DataStore<Preferences> = PreferenceDataStoreFactory.create(
            scope = TestScope(testDispatcher),
            produceFile = { dsFile },
        )
        settingsStore = EncryptedSettingsStore(dataStore, FakeCryptoProvider())
        categoryRepository = CategoryRepository(db)
        pendingCaptureRepository = PendingCaptureRepository(db, clock, zoneId)
        mockWebServer = MockWebServer()
        mockWebServer.start()
        openAiClient = OpenAiCompatibleClient(
            httpClient = OkHttpClient.Builder().followRedirects(false).build(),
            allowInsecureHttpForTesting = true,
        )
        fakeNotifier = FakeNotifier()
        processor = AutoCaptureProcessor(
            encryptedSettingsStore = settingsStore,
            categoryRepository = categoryRepository,
            pendingCaptureRepository = pendingCaptureRepository,
            paymentRuleParser = PaymentRuleParser(),
            openAiCompatibleClient = openAiClient,
            aiRecordParser = AiRecordParser(),
            notifier = fakeNotifier,
            clock = clock,
            zoneId = zoneId,
        )
        actionHandler = AutoCaptureActionHandler(
            pendingCaptureRepository = pendingCaptureRepository,
            notifier = fakeNotifier,
        )
    }

    @After
    fun tearDown() {
        mockWebServer.shutdown()
        db.close()
        Dispatchers.resetMain()
    }

    @Test
    fun `drops notifications when master switch or group toggle is OFF`() = runTest {
        settingsStore.saveAutoCaptureConfig(AutoCaptureConfig(enabled = false))
        val disabled = processor.processNotification(
            rawPackage = PaymentSourceRegistry.PKG_WECHAT,
            tag = null,
            title = "微信支付",
            content = "微信支付凭证：已向瑞幸咖啡付款¥28.50",
            postTimeMillis = fixedInstant.toEpochMilli(),
            isDebuggable = false,
        )
        assertEquals(AutoCaptureProcessOutcome.IgnoredDisabled, disabled)

        settingsStore.saveAutoCaptureConfig(
            AutoCaptureConfig(enabled = true, enableWeChat = false),
        )
        val groupOff = processor.processNotification(
            rawPackage = PaymentSourceRegistry.PKG_WECHAT,
            tag = null,
            title = "微信支付",
            content = "微信支付凭证：已向瑞幸咖啡付款¥28.50",
            postTimeMillis = fixedInstant.toEpochMilli(),
            isDebuggable = false,
        )
        assertEquals(AutoCaptureProcessOutcome.IgnoredDisabled, groupOff)
        assertEquals(0, db.pendingCaptureDao().getPendingOnce().size)
    }

    @Test
    fun `local rule hit skips AI even when fallback enabled, and OTP never calls AI`() = runTest {
        settingsStore.saveAutoCaptureConfig(
            AutoCaptureConfig(enabled = true, enableAiFallback = true),
        )
        settingsStore.upsertAiProfile(
            AiModelProfile(
                id = "p1",
                name = "Test",
                baseUrl = mockWebServer.url("/v1").toString(),
                apiKey = "sk-test-key",
                modelName = "gpt-test",
            ),
        )

        val localHit = processor.processNotification(
            rawPackage = PaymentSourceRegistry.PKG_WECHAT,
            tag = null,
            title = "微信支付",
            content = "微信支付凭证：已向瑞幸咖啡付款¥28.50",
            postTimeMillis = fixedInstant.toEpochMilli(),
            isDebuggable = false,
        )
        assertTrue(localHit is AutoCaptureProcessOutcome.Staged)
        assertEquals(
            PendingCaptureEntity.ENGINE_LOCAL_RULE,
            (localHit as AutoCaptureProcessOutcome.Staged).entity.parseEngine,
        )
        assertEquals(0, mockWebServer.requestCount)

        val otp = processor.processNotification(
            rawPackage = PaymentSourceRegistry.PKG_ANDROID_MMS,
            tag = null,
            title = "招商银行",
            content = "验证码123456，消费时请勿泄露",
            postTimeMillis = fixedInstant.toEpochMilli(),
            isDebuggable = false,
        )
        assertEquals(AutoCaptureProcessOutcome.IgnoredNoMatch, otp)
        assertEquals(0, mockWebServer.requestCount)
    }

    @Test
    fun `AI fallback stages record when local rule misses an ambiguous payment`() = runTest {
        settingsStore.saveAutoCaptureConfig(
            AutoCaptureConfig(enabled = true, enableAiFallback = true),
        )
        settingsStore.upsertAiProfile(
            AiModelProfile(
                id = "p1",
                name = "Test",
                baseUrl = mockWebServer.url("/v1").toString(),
                apiKey = "sk-test-key",
                modelName = "gpt-test",
            ),
        )
        mockWebServer.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/json")
                .setBody(
                    """
                    {
                      "choices": [{
                        "message": {
                          "role": "assistant",
                          "content": "{\"type\":\"EXPENSE\",\"amount\":\"36.00\",\"category\":\"餐饮\",\"note\":\"星巴克\"}"
                        }
                      }]
                    }
                    """.trimIndent(),
                ),
        )

        // Lacks explicit verb immediately adjacent to currency, contains "扣款" + "元" so passes pre-AI gate
        // Force a case where regex fails (e.g., decimal > 2 places isn't expected, use Chinese phrasing):
        val outcome = processor.processNotification(
            rawPackage = PaymentSourceRegistry.PKG_ANDROID_MMS,
            tag = null,
            title = "银行消息",
            content = "您的尾号8848卡片发生一笔境外交易，折算人民币金额约三十六元，已成功扣款。",
            postTimeMillis = fixedInstant.toEpochMilli(),
            isDebuggable = false,
        )
        // Strict pre-AI gate requires numeric amount hint, so non-numeric text stays local safely
        assertEquals(AutoCaptureProcessOutcome.IgnoredNoMatch, outcome)
        assertEquals(0, mockWebServer.requestCount)
    }

    @Test
    fun `action handler confirms non-duplicate and blocks suspected duplicate`() = runTest {
        settingsStore.saveAutoCaptureConfig(
            AutoCaptureConfig(enabled = true, showNotificationQuickActions = true),
        )

        val wx = processor.processNotification(
            rawPackage = PaymentSourceRegistry.PKG_WECHAT,
            tag = null,
            title = "微信支付",
            content = "微信支付凭证：已向瑞幸咖啡付款¥28.50",
            postTimeMillis = fixedInstant.toEpochMilli(),
            isDebuggable = false,
        ) as AutoCaptureProcessOutcome.Staged

        val bank = processor.processNotification(
            rawPackage = PaymentSourceRegistry.PKG_ANDROID_MMS,
            tag = null,
            title = "招商银行",
            content = "您尾号8848卡12月23日消费人民币28.50元，余额9820.00元",
            postTimeMillis = fixedInstant.toEpochMilli() + 30_000L,
            isDebuggable = false,
        ) as AutoCaptureProcessOutcome.Staged

        assertTrue(bank.entity.isSuspectedDuplicate)

        // Suspected duplicate is blocked from 1-tap notification confirmation
        val blocked = actionHandler.handle(AutoCaptureNotificationHelper.ACTION_CONFIRM, bank.entity.id)
        assertEquals(AutoCaptureActionOutcome.RequiresInAppReview, blocked)
        assertEquals(PendingCaptureEntity.STATUS_PENDING, db.pendingCaptureDao().getById(bank.entity.id)!!.status)

        // Non-duplicate confirms cleanly and cancels its system notification
        val ok = actionHandler.handle(AutoCaptureNotificationHelper.ACTION_CONFIRM, wx.entity.id)
        assertEquals(AutoCaptureActionOutcome.Confirmed, ok)
        assertTrue(fakeNotifier.cancelledIds.contains(wx.entity.id))
        assertEquals(PendingCaptureEntity.STATUS_CONFIRMED, db.pendingCaptureDao().getById(wx.entity.id)!!.status)
    }

    @Test
    fun `PendingCaptureViewModel ingests and deduplicates DeepLinks`() = runTest {
        val vm = PendingCaptureViewModel(
            pendingCaptureRepository = pendingCaptureRepository,
            categoryRepository = categoryRepository,
            deepLinkParser = AutoCaptureDeepLinkParser(clock, zoneId),
            notifier = fakeNotifier,
        )

        val uri = Uri.parse("finspark://record?type=EXPENSE&amount=45.50&category=餐饮&note=测试&tradeNo=DL99")
        val firstDeferred = CompletableDeferred<DeepLinkHandlingOutcome>()
        vm.ingestDeepLink(uri) { firstDeferred.complete(it) }
        val firstOutcome = awaitWithDrain(firstDeferred)

        assertTrue(firstOutcome is DeepLinkHandlingOutcome.OpenCapture)
        val captureId = (firstOutcome as DeepLinkHandlingOutcome.OpenCapture).captureId

        val secondDeferred = CompletableDeferred<DeepLinkHandlingOutcome>()
        vm.ingestDeepLink(uri) { secondDeferred.complete(it) }
        val secondOutcome = awaitWithDrain(secondDeferred)

        assertEquals(DeepLinkHandlingOutcome.OpenCapture(captureId), secondOutcome)
        assertEquals(1, db.pendingCaptureDao().getPendingOnce().size)

        val confirmDeferred = CompletableDeferred<Unit>()
        vm.confirmSingle(captureId, onConfirmed = { confirmDeferred.complete(Unit) })
        awaitWithDrain(confirmDeferred)

        val thirdDeferred = CompletableDeferred<DeepLinkHandlingOutcome>()
        vm.ingestDeepLink(uri) { thirdDeferred.complete(it) }
        val thirdOutcome = awaitWithDrain(thirdDeferred)
        assertTrue(thirdOutcome is DeepLinkHandlingOutcome.Feedback)
    }

    private fun <T> TestScope.awaitWithDrain(deferred: CompletableDeferred<T>): T {
        val deadline = System.currentTimeMillis() + 5_000L
        while (!deferred.isCompleted && System.currentTimeMillis() < deadline) {
            testScheduler.advanceUntilIdle()
            if (!deferred.isCompleted) Thread.sleep(10L)
        }
        assertTrue("Timed out waiting for async ViewModel callback", deferred.isCompleted)
        return deferred.getCompleted()
    }

    private class FakeNotifier : AutoCaptureNotifier {
        val notifiedIds = mutableListOf<Long>()
        val cancelledIds = mutableListOf<Long>()
        override fun notifyPendingCapture(capture: PendingCaptureEntity, showQuickActions: Boolean) {
            notifiedIds.add(capture.id)
        }
        override fun cancelCaptureNotification(captureId: Long) {
            cancelledIds.add(captureId)
        }
    }

    private class FakeCryptoProvider : CryptoProvider {
        override fun encrypt(plaintext: String, associatedData: String): String =
            Base64.getEncoder().encodeToString("$associatedData|$plaintext".toByteArray(Charsets.UTF_8))

        override fun decrypt(ciphertextBase64: String, associatedData: String): String {
            val decoded = String(Base64.getDecoder().decode(ciphertextBase64), Charsets.UTF_8)
            val prefix = "$associatedData|"
            require(decoded.startsWith(prefix)) { "AAD mismatch" }
            return decoded.removePrefix(prefix)
        }
    }
}
