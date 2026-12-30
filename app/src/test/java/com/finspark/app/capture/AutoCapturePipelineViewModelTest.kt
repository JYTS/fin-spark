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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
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
    private lateinit var dataStoreScope: CoroutineScope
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

        dataStoreScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val dsFile = File(tempFolder.newFolder(), "auto_capture_test.preferences_pb")
        val dataStore: DataStore<Preferences> = PreferenceDataStoreFactory.create(
            scope = dataStoreScope,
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
        dataStoreScope.cancel()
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
    fun `AI fallback stages record when local rule misses an ambiguous payment`() = runBlocking {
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

        // Local regex misses gap between verb "支付" and amount "36.00元", yet pre-AI gate passes
        val outcome = processor.processNotification(
            rawPackage = PaymentSourceRegistry.PKG_ANDROID_MMS,
            tag = null,
            title = "银行消息",
            content = "您的卡片于本日完成支付，账单折算36.00元",
            postTimeMillis = fixedInstant.toEpochMilli(),
            isDebuggable = false,
        )
        assertTrue("Expected Staged but got $outcome (requests=${mockWebServer.requestCount})", outcome is AutoCaptureProcessOutcome.Staged)
        val staged = (outcome as AutoCaptureProcessOutcome.Staged).entity
        assertEquals(PendingCaptureEntity.ENGINE_AI_FALLBACK, staged.parseEngine)
        assertEquals(3600L, staged.amountCents)
        assertEquals("星巴克", staged.note)
        assertEquals(1, mockWebServer.requestCount)
        assertTrue(fakeNotifier.notifiedIds.contains(staged.id))
    }

    @Test
    fun `PendingCaptureViewModel confirmAllNonDuplicates cancels only confirmedIds and dismissSingle cancels target`() = runTest {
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
        val alipay = processor.processNotification(
            rawPackage = PaymentSourceRegistry.PKG_ALIPAY,
            tag = null,
            title = "支付宝",
            content = "你已成功付款¥15.00，商户：滴滴出行",
            postTimeMillis = fixedInstant.toEpochMilli() + 1_000L,
            isDebuggable = false,
        ) as AutoCaptureProcessOutcome.Staged
        val bankDup = processor.processNotification(
            rawPackage = PaymentSourceRegistry.PKG_ANDROID_MMS,
            tag = null,
            title = "招商银行",
            content = "您尾号8848卡12月23日消费人民币28.50元，余额9820.00元",
            postTimeMillis = fixedInstant.toEpochMilli() + 45_000L,
            isDebuggable = false,
        ) as AutoCaptureProcessOutcome.Staged

        val vm = PendingCaptureViewModel(
            pendingCaptureRepository = pendingCaptureRepository,
            categoryRepository = categoryRepository,
            deepLinkParser = AutoCaptureDeepLinkParser(clock, zoneId),
            notifier = fakeNotifier,
        )

        // Note: no active uiState collector -> verifies cancellation uses repository confirmedIds (not stale uiState.value)
        val batchDeferred = CompletableDeferred<com.finspark.app.data.repository.BatchConfirmResult>()
        vm.confirmAllNonDuplicates { batchDeferred.complete(it) }
        val batch = awaitWithDrain(batchDeferred)

        assertEquals(2, batch.confirmedCount)
        assertEquals(1, batch.skippedDuplicateCount)
        assertTrue(batch.confirmedIds.containsAll(listOf(wx.entity.id, alipay.entity.id)))
        assertTrue(fakeNotifier.cancelledIds.containsAll(listOf(wx.entity.id, alipay.entity.id)))
        assertTrue(!fakeNotifier.cancelledIds.contains(bankDup.entity.id))

        val dismissDeferred = CompletableDeferred<Unit>()
        vm.dismissSingle(bankDup.entity.id) { dismissDeferred.complete(Unit) }
        awaitWithDrain(dismissDeferred)
        assertTrue(fakeNotifier.cancelledIds.contains(bankDup.entity.id))
        assertEquals(0, db.pendingCaptureDao().getPendingOnce().size)
    }

    @Test
    fun `AutoCaptureNotificationHelper uses unique requestCodes and hides quick actions on duplicates`() {
        val rc0 = AutoCaptureNotificationHelper.requestCodeFor(10L, 0)
        val rc1 = AutoCaptureNotificationHelper.requestCodeFor(10L, 1)
        val rc2 = AutoCaptureNotificationHelper.requestCodeFor(10L, 2)
        val other = AutoCaptureNotificationHelper.requestCodeFor(11L, 0)
        val crc0 = AutoCaptureNotificationHelper.committedRequestCodeFor(10L, 0)
        val crc1 = AutoCaptureNotificationHelper.committedRequestCodeFor(10L, 1)
        assertEquals(6, setOf(rc0, rc1, rc2, other, crc0, crc1).size)
        assertTrue(AutoCaptureNotificationHelper.notificationIdFor(10L) != AutoCaptureNotificationHelper.notificationIdFor(11L))
        assertTrue(AutoCaptureNotificationHelper.notificationIdFor(10L) != AutoCaptureNotificationHelper.committedNotificationIdFor(10L))
    }

    @Test
    fun `supports ecommerce toggle and custom package add remove with master gate`() = runTest {
        settingsStore.saveAutoCaptureConfig(
            AutoCaptureConfig(
                enabled = true,
                enableEcommerceAndLife = false,
                customPackages = mapOf("com.example.localbank" to "地方农商行"),
            ),
        )

        val ecOff = processor.processNotification(
            rawPackage = PaymentSourceRegistry.PKG_MEITUAN,
            tag = null,
            title = "美团",
            content = "美团支付成功，已付款¥32.80，商户：老乡鸡",
            postTimeMillis = fixedInstant.toEpochMilli(),
            isDebuggable = false,
        )
        assertEquals(AutoCaptureProcessOutcome.IgnoredDisabled, ecOff)

        val customStaged = processor.processNotification(
            rawPackage = "com.example.localbank",
            tag = null,
            title = "地方农商行",
            content = "您尾号6611卡消费人民币58.00元",
            postTimeMillis = fixedInstant.toEpochMilli(),
            isDebuggable = false,
        )
        assertTrue(customStaged is AutoCaptureProcessOutcome.Staged)
        assertEquals("地方农商行", (customStaged as AutoCaptureProcessOutcome.Staged).entity.sourceAppLabel)
        assertEquals(5800L, customStaged.entity.amountCents)

        // Turn master switch OFF -> custom package also blocked
        settingsStore.updateAutoCaptureConfig { it.copy(enabled = false) }
        val masterOff = processor.processNotification(
            rawPackage = "com.example.localbank",
            tag = null,
            title = "地方农商行",
            content = "您尾号6611卡消费人民币99.00元",
            postTimeMillis = fixedInstant.toEpochMilli() + 60_000L,
            isDebuggable = false,
        )
        assertEquals(AutoCaptureProcessOutcome.IgnoredDisabled, masterOff)

        // Remove custom package with master ON -> ignored as unknown source
        settingsStore.updateAutoCaptureConfig {
            it.copy(enabled = true, enableEcommerceAndLife = true, customPackages = emptyMap())
        }
        val removed = processor.processNotification(
            rawPackage = "com.example.localbank",
            tag = null,
            title = "地方农商行",
            content = "您尾号6611卡消费人民币99.00元",
            postTimeMillis = fixedInstant.toEpochMilli() + 120_000L,
            isDebuggable = false,
        )
        assertEquals(AutoCaptureProcessOutcome.IgnoredSource, removed)

        val ecOn = processor.processNotification(
            rawPackage = PaymentSourceRegistry.PKG_MEITUAN,
            tag = null,
            title = "美团",
            content = "美团支付成功，已付款¥32.80，商户：老乡鸡",
            postTimeMillis = fixedInstant.toEpochMilli() + 180_000L,
            isDebuggable = false,
        )
        assertTrue(ecOn is AutoCaptureProcessOutcome.Staged)
        assertEquals("美团", (ecOn as AutoCaptureProcessOutcome.Staged).entity.sourceAppLabel)
    }

    @Test
    fun `AutoCaptureSettingsViewModel validates custom package syntax and ignores builtin or self`() {
        val vm = com.finspark.app.ui.settings.AutoCaptureSettingsViewModel(
            encryptedSettingsStore = settingsStore,
            pendingCaptureRepository = pendingCaptureRepository,
        )
        assertTrue(!vm.addCustomPackage("com.finspark.app", "FinSpark"))
        assertTrue(!vm.addCustomPackage(PaymentSourceRegistry.PKG_WECHAT, "微信"))
        assertTrue(!vm.addCustomPackage("1.5元", "bad"))
        assertTrue(!vm.addCustomPackage("a.b.", "bad"))
        assertTrue(vm.addCustomPackage("com.example.creditbank", "某信用卡"))
    }

    @Test
    fun `decodes legacy AutoCaptureConfig JSON missing new fields with safe defaults`() {
        val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
        val legacy = """{"enabled":true,"enableWeChat":false,"enableAlipay":true,"enableUnionPay":true,"enableBankAndSms":true,"enableAiFallback":false,"showNotificationQuickActions":false}"""
        val decoded = json.decodeFromString<AutoCaptureConfig>(legacy)
        assertTrue(decoded.enabled)
        assertTrue(!decoded.enableWeChat)
        assertTrue(decoded.enableEcommerceAndLife)
        assertTrue(!decoded.autoCommitLocalRule)
        assertEquals(30, decoded.crossSourceAutoDropSeconds)
        assertTrue(!decoded.enableKeepAliveForegroundService)
        assertTrue(decoded.customPackages.isEmpty())
    }

    @Test
    fun `keep-alive toggle syncs foreground service only when master switch is ON`() = runTest {
        val vm = com.finspark.app.ui.settings.AutoCaptureSettingsViewModel(
            encryptedSettingsStore = settingsStore,
            pendingCaptureRepository = pendingCaptureRepository,
        )
        val syncHistory = mutableListOf<Boolean>()
        val firstDeferred = CompletableDeferred<Boolean>()
        vm.setKeepAliveForegroundServiceEnabled(true) {
            syncHistory.add(it)
            firstDeferred.complete(it)
        }
        assertTrue(!awaitWithDrain(firstDeferred))

        val secondDeferred = CompletableDeferred<Boolean>()
        vm.setEnabled(true) {
            syncHistory.add(it)
            secondDeferred.complete(it)
        }
        assertTrue(awaitWithDrain(secondDeferred))

        val thirdDeferred = CompletableDeferred<Boolean>()
        vm.setEnabled(false) {
            syncHistory.add(it)
            thirdDeferred.complete(it)
        }
        assertTrue(!awaitWithDrain(thirdDeferred))
        assertEquals(listOf(false, true, false), syncHistory)
    }

    @Test
    fun `keep-alive helpers propagate permissions fallback intents and guard ungranted rebind`() = runBlocking {
        Dispatchers.setMain(Dispatchers.Unconfined)
        // Without notification listener permission, requestRebindSafely must return false
        assertTrue(!PaymentNotificationListener.requestRebindSafely(context))

        // Without OEM manager installed in Robolectric, fallback intent points to App Details Settings
        val autoStartIntent = NotificationPermissionHelper.buildOemAutoStartIntent(context)
        assertEquals(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, autoStartIntent.action)

        // ViewModel propagates battery optimization status
        val vm = com.finspark.app.ui.settings.AutoCaptureSettingsViewModel(
            encryptedSettingsStore = settingsStore,
            pendingCaptureRepository = pendingCaptureRepository,
        )
        vm.refreshPermissionStatus(
            listenerGranted = true,
            postNotificationsGranted = true,
            batteryOptimizationIgnored = true,
        )
        val state = withTimeout(5_000L) {
            vm.uiState.first { it.isBatteryOptimizationIgnored }
        }
        assertTrue(state.isBatteryOptimizationIgnored)
    }

    @Test
    fun `autoCommitLocalRule commits only local non-duplicate and supports notification undo`() = runTest {
        settingsStore.saveAutoCaptureConfig(
            AutoCaptureConfig(
                enabled = true,
                autoCommitLocalRule = true,
                crossSourceAutoDropSeconds = 10,
            ),
        )

        val autoOutcome = processor.processNotification(
            rawPackage = PaymentSourceRegistry.PKG_WECHAT,
            tag = null,
            title = "微信支付",
            content = "微信支付凭证：已向瑞幸咖啡付款¥28.50",
            postTimeMillis = fixedInstant.toEpochMilli(),
            isDebuggable = false,
        )
        assertTrue(autoOutcome is AutoCaptureProcessOutcome.AutoCommitted)
        val committedTxId = (autoOutcome as AutoCaptureProcessOutcome.AutoCommitted).transactionId
        assertTrue(fakeNotifier.committedNotifiedIds.contains(committedTxId))
        assertEquals(0, db.pendingCaptureDao().getPendingOnce().size)

        // Bank > 10s later MUST still stage as suspected duplicate (never auto-commit!)
        val dupOutcome = processor.processNotification(
            rawPackage = PaymentSourceRegistry.PKG_ANDROID_MMS,
            tag = null,
            title = "招商银行",
            content = "您尾号8848卡12月23日消费人民币28.50元，余额9820.00元",
            postTimeMillis = fixedInstant.toEpochMilli() + 20_000L,
            isDebuggable = false,
        )
        assertTrue(dupOutcome is AutoCaptureProcessOutcome.Staged)
        assertTrue((dupOutcome as AutoCaptureProcessOutcome.Staged).entity.isSuspectedDuplicate)

        // Undo action deletes auto-committed transaction and cancels committed notification
        val undoOutcome = actionHandler.handle(
            action = AutoCaptureNotificationHelper.ACTION_UNDO_COMMITTED,
            targetId = committedTxId,
        )
        assertEquals(AutoCaptureActionOutcome.Undone, undoOutcome)
        assertTrue(fakeNotifier.committedCancelledIds.contains(committedTxId))
        assertEquals(null, db.transactionDao().getEntityById(committedTxId))
    }

    @Test
    fun `autoCommitLocalRule falls back to Staged when notifications denied and refreshes enriched bank tx`() = runTest {
        settingsStore.saveAutoCaptureConfig(
            AutoCaptureConfig(
                enabled = true,
                autoCommitLocalRule = true,
                crossSourceAutoDropSeconds = 10,
            ),
        )

        // When notification permission is denied, must NOT silently commit
        fakeNotifier.canPost = false
        val deniedOutcome = processor.processNotification(
            rawPackage = PaymentSourceRegistry.PKG_WECHAT,
            tag = null,
            title = "微信支付",
            content = "微信支付凭证：已向星巴克付款¥42.00",
            postTimeMillis = fixedInstant.toEpochMilli(),
            isDebuggable = false,
        )
        assertTrue(deniedOutcome is AutoCaptureProcessOutcome.Staged)
        assertTrue(fakeNotifier.committedNotifiedIds.isEmpty())

        // With notification permission granted: bank SMS auto-commits, then Meituan 4s later enriches it in-place
        fakeNotifier.canPost = true
        val bankOutcome = processor.processNotification(
            rawPackage = PaymentSourceRegistry.PKG_ANDROID_MMS,
            tag = null,
            title = "招商银行",
            content = "您尾号8848卡12月23日消费人民币32.80元，余额9820.00元",
            postTimeMillis = fixedInstant.toEpochMilli() + 60_000L,
            isDebuggable = false,
        )
        assertTrue(bankOutcome is AutoCaptureProcessOutcome.AutoCommitted)
        val bankTxId = (bankOutcome as AutoCaptureProcessOutcome.AutoCommitted).transactionId
        fakeNotifier.committedNotifiedIds.clear()

        val enrichOutcome = processor.processNotification(
            rawPackage = PaymentSourceRegistry.PKG_MEITUAN,
            tag = null,
            title = "美团",
            content = "美团支付成功，已付款¥32.80，商户：老乡鸡",
            postTimeMillis = fixedInstant.toEpochMilli() + 64_000L,
            isDebuggable = false,
        )
        assertTrue(enrichOutcome is AutoCaptureProcessOutcome.EnrichedTransaction)
        assertEquals(bankTxId, (enrichOutcome as AutoCaptureProcessOutcome.EnrichedTransaction).transactionId)
        assertTrue(fakeNotifier.committedNotifiedIds.contains(bankTxId))
    }

    @Test
    fun `InstalledAppScanner safely returns list without crashing`() {
        val apps = InstalledAppScanner.loadSelectableApps(context)
        assertTrue(apps.none { it.packageName == context.packageName })
        assertTrue(apps.none { it.packageName in PaymentSourceRegistry.ALL_BUILTIN_PACKAGES })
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
            postTimeMillis = fixedInstant.toEpochMilli() + 45_000L,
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
    fun `PendingCaptureViewModel resolves conflicts reactively and merges pending capture into existing tx`() = runTest {
        settingsStore.saveAutoCaptureConfig(
            AutoCaptureConfig(enabled = true, crossSourceAutoDropSeconds = 30),
        )
        val otherCat = db.categoryDao().getByTypeAndName("EXPENSE", "其他")!!
        val roughTxId = db.transactionDao().insert(
            com.finspark.app.data.local.db.TransactionEntity(
                amountCents = 3800L,
                type = "EXPENSE",
                categoryId = otherCat.id,
                note = "招商银行 · 银行消费",
                occurredAt = fixedInstant.toEpochMilli(),
                createdAt = fixedInstant.toEpochMilli(),
                updatedAt = fixedInstant.toEpochMilli(),
                source = com.finspark.app.domain.model.TransactionSource.AUTO_NOTIFICATION.dbValue,
                externalId = "auto:com.android.mms:vm38:1",
            ),
        )
        val suspected = processor.processNotification(
            rawPackage = PaymentSourceRegistry.PKG_WECHAT,
            tag = null,
            title = "微信支付",
            content = "微信支付凭证：已向海底捞付款¥38.00",
            postTimeMillis = fixedInstant.toEpochMilli() + 60_000L,
            isDebuggable = false,
        ) as AutoCaptureProcessOutcome.Staged
        assertTrue(suspected.entity.isSuspectedDuplicate)

        val vm = PendingCaptureViewModel(
            pendingCaptureRepository = pendingCaptureRepository,
            categoryRepository = categoryRepository,
            deepLinkParser = AutoCaptureDeepLinkParser(clock, zoneId),
            notifier = fakeNotifier,
        )
        val job = backgroundScope.launch { vm.uiState.collect {} }
        var attempts = 0
        while (vm.uiState.value.conflictsByCaptureId[suspected.entity.id] == null && attempts < 50) {
            testDispatcher.scheduler.advanceUntilIdle()
            kotlinx.coroutines.yield()
            Thread.sleep(20)
            attempts++
        }
        val conflict = vm.uiState.value.conflictsByCaptureId[suspected.entity.id]
        assertTrue(conflict != null && conflict.targetTransactionId == roughTxId && conflict.canMergeIntoTarget)

        val mergedDeferred = CompletableDeferred<String>()
        vm.mergeIntoExisting(
            captureId = suspected.entity.id,
            targetTransactionId = roughTxId,
            onMessage = { mergedDeferred.complete(it) },
        )
        val msg = awaitWithDrain(mergedDeferred)
        assertTrue(msg.contains("已合并补全"))
        assertTrue(fakeNotifier.cancelledIds.contains(suspected.entity.id))
        assertEquals("海底捞", db.transactionDao().getEntityById(roughTxId)!!.note)

        // Second suspected capture: deleting target tx reactively clears conflictsByCaptureId,
        // and stale mergeIntoExisting reports TargetTransactionMissing without dismissing capture
        val suspected2 = processor.processNotification(
            rawPackage = PaymentSourceRegistry.PKG_ALIPAY,
            tag = null,
            title = "支付宝",
            content = "你已成功付款¥38.00，商户：海底捞",
            postTimeMillis = fixedInstant.toEpochMilli() + 90_000L,
            isDebuggable = false,
        ) as AutoCaptureProcessOutcome.Staged
        attempts = 0
        while (vm.uiState.value.conflictsByCaptureId[suspected2.entity.id] == null && attempts < 50) {
            testDispatcher.scheduler.advanceUntilIdle()
            kotlinx.coroutines.yield()
            Thread.sleep(20)
            attempts++
        }
        assertEquals(roughTxId, vm.uiState.value.conflictsByCaptureId[suspected2.entity.id]?.targetTransactionId)

        db.transactionDao().deleteById(roughTxId)
        attempts = 0
        while (vm.uiState.value.conflictsByCaptureId[suspected2.entity.id] != null && attempts < 50) {
            testDispatcher.scheduler.advanceUntilIdle()
            kotlinx.coroutines.yield()
            Thread.sleep(20)
            attempts++
        }
        assertEquals(null, vm.uiState.value.conflictsByCaptureId[suspected2.entity.id])

        val missingDeferred = CompletableDeferred<String>()
        vm.mergeIntoExisting(
            captureId = suspected2.entity.id,
            targetTransactionId = roughTxId,
            onMessage = { missingDeferred.complete(it) },
        )
        val missingMsg = awaitWithDrain(missingDeferred)
        assertTrue(missingMsg.contains("已不存在"))
        assertEquals(PendingCaptureEntity.STATUS_PENDING, db.pendingCaptureDao().getById(suspected2.entity.id)!!.status)
        job.cancel()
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
        var canPost: Boolean = true
        val notifiedIds = mutableListOf<Long>()
        val cancelledIds = mutableListOf<Long>()
        val committedNotifiedIds = mutableListOf<Long>()
        val committedCancelledIds = mutableListOf<Long>()

        override fun canPostNotifications(): Boolean = canPost

        override fun notifyPendingCapture(capture: PendingCaptureEntity, showQuickActions: Boolean) {
            notifiedIds.add(capture.id)
        }

        override fun cancelCaptureNotification(captureId: Long) {
            cancelledIds.add(captureId)
        }

        override fun notifyAutoCommitted(
            transactionId: Long,
            sourceLabel: String,
            amountCents: Long,
            type: com.finspark.app.domain.model.TransactionType,
            categoryName: String?,
            note: String,
        ) {
            committedNotifiedIds.add(transactionId)
        }

        override fun cancelCommittedNotification(transactionId: Long) {
            committedCancelledIds.add(transactionId)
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
