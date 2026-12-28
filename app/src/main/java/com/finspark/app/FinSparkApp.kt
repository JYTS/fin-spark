package com.finspark.app

import android.app.Application
import android.content.Context
import com.finspark.app.ai.client.OpenAiCompatibleClient
import com.finspark.app.ai.image.ScreenshotProcessor
import com.finspark.app.ai.parser.AiRecordParser
import com.finspark.app.ai.report.AiReportPromptBuilder
import com.finspark.app.ai.tools.AiMutationEngine
import com.finspark.app.ai.tools.LedgerToolExecutor
import com.finspark.app.capture.AutoCaptureActionHandler
import com.finspark.app.capture.AutoCaptureDeepLinkParser
import com.finspark.app.capture.AutoCaptureKeepAliveService
import com.finspark.app.capture.AutoCaptureNotificationHelper
import com.finspark.app.capture.AutoCaptureNotifier
import com.finspark.app.capture.AutoCaptureProcessor
import com.finspark.app.capture.PaymentRuleParser
import com.finspark.app.quickentry.EveningReminderScheduler
import com.finspark.app.quickentry.PersistentBarCoordinator
import com.finspark.app.quickentry.QuickEntryActionReceiver
import com.finspark.app.quickentry.QuickEntrySummaryProvider
import com.finspark.app.quickentry.QuickReplyProcessor
import com.finspark.app.quickentry.QuickScreenshotAccessibilityService
import com.finspark.app.quickentry.QuickTextRecordParser
import com.finspark.app.data.local.backup.CsvExporter
import com.finspark.app.data.local.backup.JsonBackupManager
import com.finspark.app.data.local.backup.WebDavClient
import com.finspark.app.data.local.db.FinSparkDatabase
import com.finspark.app.data.local.prefs.CryptoProvider
import com.finspark.app.data.local.prefs.EncryptedSettingsStore
import com.finspark.app.data.local.prefs.TinkCryptoManager
import com.finspark.app.data.repository.AiRepository
import com.finspark.app.data.repository.CategoryRepository
import com.finspark.app.data.repository.PendingCaptureRepository
import com.finspark.app.data.repository.TagRepository
import com.finspark.app.data.repository.TransactionRepository
import com.finspark.app.domain.calculator.SpendingPatternAnalyzer
import java.time.Clock
import java.time.ZoneId
import kotlinx.coroutines.launch

data class TimeConfig(
    val clock: Clock = Clock.systemDefaultZone(),
    val zoneId: ZoneId = ZoneId.systemDefault(),
)

interface AppContainer {
    val clock: Clock
    val zoneId: ZoneId
    val categoryRepository: CategoryRepository
    val tagRepository: TagRepository
    val transactionRepository: TransactionRepository
    val encryptedSettingsStore: EncryptedSettingsStore
    val jsonBackupManager: JsonBackupManager
    val csvExporter: CsvExporter
    val webDavClient: WebDavClient
    val openAiCompatibleClient: OpenAiCompatibleClient
    val screenshotProcessor: ScreenshotProcessor
    val aiRecordParser: AiRecordParser
    val aiRepository: AiRepository
    val spendingPatternAnalyzer: SpendingPatternAnalyzer
    val aiMutationEngine: AiMutationEngine
    val ledgerToolExecutor: LedgerToolExecutor
    val aiReportPromptBuilder: AiReportPromptBuilder
    val pendingCaptureRepository: PendingCaptureRepository
    val paymentRuleParser: PaymentRuleParser
    val autoCaptureDeepLinkParser: AutoCaptureDeepLinkParser
    val autoCaptureNotifier: AutoCaptureNotifier
    val autoCaptureProcessor: AutoCaptureProcessor
    val autoCaptureActionHandler: AutoCaptureActionHandler
    val quickEntrySummaryProvider: QuickEntrySummaryProvider
    val quickTextRecordParser: QuickTextRecordParser
    val persistentBarCoordinator: PersistentBarCoordinator
    val quickReplyProcessor: QuickReplyProcessor
    val eveningReminderScheduler: EveningReminderScheduler
}

class DefaultAppContainer(
    context: Context,
    timeConfig: TimeConfig = TimeConfig(),
) : AppContainer {
    private val appContext: Context = context.applicationContext

    override val clock: Clock = timeConfig.clock
    override val zoneId: ZoneId = timeConfig.zoneId

    private val database: FinSparkDatabase by lazy {
        FinSparkDatabase.create(appContext)
    }

    private val cryptoProvider: CryptoProvider by lazy {
        TinkCryptoManager(appContext)
    }

    override val categoryRepository: CategoryRepository by lazy {
        CategoryRepository(database)
    }

    override val tagRepository: TagRepository by lazy {
        TagRepository(database)
    }

    private val onLedgerChanged: () -> Unit = {
        persistentBarCoordinator.scheduleSummaryRefresh()
    }

    override val transactionRepository: TransactionRepository by lazy {
        TransactionRepository(
            database = database,
            clock = clock,
            onLedgerChanged = onLedgerChanged,
        )
    }

    override val encryptedSettingsStore: EncryptedSettingsStore by lazy {
        EncryptedSettingsStore(appContext, cryptoProvider)
    }

    override val jsonBackupManager: JsonBackupManager by lazy {
        JsonBackupManager(
            database = database,
            clock = clock,
            zoneId = zoneId,
            onLedgerChanged = onLedgerChanged,
        )
    }

    override val csvExporter: CsvExporter by lazy {
        CsvExporter(database = database, clock = clock, zoneId = zoneId)
    }

    override val webDavClient: WebDavClient by lazy {
        WebDavClient()
    }

    override val openAiCompatibleClient: OpenAiCompatibleClient by lazy {
        OpenAiCompatibleClient()
    }

    override val screenshotProcessor: ScreenshotProcessor by lazy {
        ScreenshotProcessor(appContext.contentResolver)
    }

    override val aiRecordParser: AiRecordParser by lazy {
        AiRecordParser()
    }

    override val aiRepository: AiRepository by lazy {
        AiRepository(
            database = database,
            encryptedSettingsStore = encryptedSettingsStore,
            clock = clock,
        )
    }

    override val spendingPatternAnalyzer: SpendingPatternAnalyzer by lazy {
        SpendingPatternAnalyzer()
    }

    override val aiMutationEngine: AiMutationEngine by lazy {
        AiMutationEngine(
            database = database,
            clock = clock,
            onLedgerChanged = onLedgerChanged,
            encryptedSettingsStore = encryptedSettingsStore,
        )
    }

    override val ledgerToolExecutor: LedgerToolExecutor by lazy {
        LedgerToolExecutor(
            database = database,
            spendingPatternAnalyzer = spendingPatternAnalyzer,
            clock = clock,
            zoneId = zoneId,
            encryptedSettingsStore = encryptedSettingsStore,
        )
    }

    override val aiReportPromptBuilder: AiReportPromptBuilder by lazy {
        AiReportPromptBuilder()
    }

    override val pendingCaptureRepository: PendingCaptureRepository by lazy {
        PendingCaptureRepository(
            database = database,
            clock = clock,
            zoneId = zoneId,
            onLedgerChanged = onLedgerChanged,
        )
    }

    override val paymentRuleParser: PaymentRuleParser by lazy {
        PaymentRuleParser()
    }

    override val autoCaptureDeepLinkParser: AutoCaptureDeepLinkParser by lazy {
        AutoCaptureDeepLinkParser(
            clock = clock,
            zoneId = zoneId,
        )
    }

    override val autoCaptureNotifier: AutoCaptureNotifier by lazy {
        AutoCaptureNotificationHelper(appContext)
    }

    override val autoCaptureProcessor: AutoCaptureProcessor by lazy {
        AutoCaptureProcessor(
            encryptedSettingsStore = encryptedSettingsStore,
            categoryRepository = categoryRepository,
            pendingCaptureRepository = pendingCaptureRepository,
            paymentRuleParser = paymentRuleParser,
            openAiCompatibleClient = openAiCompatibleClient,
            aiRecordParser = aiRecordParser,
            notifier = autoCaptureNotifier,
            clock = clock,
            zoneId = zoneId,
        )
    }

    override val autoCaptureActionHandler: AutoCaptureActionHandler by lazy {
        AutoCaptureActionHandler(
            pendingCaptureRepository = pendingCaptureRepository,
            notifier = autoCaptureNotifier,
        )
    }

    override val quickEntrySummaryProvider: QuickEntrySummaryProvider by lazy {
        QuickEntrySummaryProvider(
            database = database,
            clock = clock,
            zoneId = zoneId,
        )
    }

    override val quickTextRecordParser: QuickTextRecordParser by lazy {
        QuickTextRecordParser()
    }

    override val persistentBarCoordinator: PersistentBarCoordinator by lazy {
        PersistentBarCoordinator(
            context = appContext,
            encryptedSettingsStore = encryptedSettingsStore,
            summaryProvider = quickEntrySummaryProvider,
        )
    }

    override val quickReplyProcessor: QuickReplyProcessor by lazy {
        QuickReplyProcessor(
            encryptedSettingsStore = encryptedSettingsStore,
            categoryRepository = categoryRepository,
            pendingCaptureRepository = pendingCaptureRepository,
            quickTextRecordParser = quickTextRecordParser,
            openAiCompatibleClient = openAiCompatibleClient,
            aiRecordParser = aiRecordParser,
            notifier = autoCaptureNotifier,
            fallbackNotifier = persistentBarCoordinator,
            clock = clock,
            zoneId = zoneId,
        )
    }

    override val eveningReminderScheduler: EveningReminderScheduler by lazy {
        EveningReminderScheduler(
            context = appContext,
            clock = clock,
            zoneId = zoneId,
        )
    }
}

class FinSparkApp : Application() {
    lateinit var container: AppContainer
        private set

    private val appScope = kotlinx.coroutines.CoroutineScope(
        kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO,
    )

    override fun onCreate() {
        super.onCreate()
        container = DefaultAppContainer(this)
        PersistentBarCoordinator.quickScreenshotAvailabilityProvider = {
            QuickScreenshotAccessibilityService.isAvailable()
        }
        QuickEntryActionReceiver.onQuickScreenshotTriggered = { app ->
            QuickScreenshotAccessibilityService.triggerFromReceiver(app)
        }
        appScope.launch {
            runCatching {
                container.persistentBarCoordinator.sync(allowStartFgs = true)
                val quickConfig = container.encryptedSettingsStore.getQuickEntryConfig()
                container.eveningReminderScheduler.sync(quickConfig)
            }
        }
    }
}
