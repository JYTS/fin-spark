package com.finspark.app

import android.app.Application
import android.content.Context
import com.finspark.app.ai.client.OpenAiCompatibleClient
import com.finspark.app.ai.image.ScreenshotProcessor
import com.finspark.app.ai.parser.AiRecordParser
import com.finspark.app.ai.report.AiReportPromptBuilder
import com.finspark.app.ai.tools.AiMutationEngine
import com.finspark.app.ai.tools.LedgerToolExecutor
import com.finspark.app.data.local.backup.CsvExporter
import com.finspark.app.data.local.backup.JsonBackupManager
import com.finspark.app.data.local.backup.WebDavClient
import com.finspark.app.data.local.db.FinSparkDatabase
import com.finspark.app.data.local.prefs.CryptoProvider
import com.finspark.app.data.local.prefs.EncryptedSettingsStore
import com.finspark.app.data.local.prefs.TinkCryptoManager
import com.finspark.app.data.repository.AiRepository
import com.finspark.app.data.repository.CategoryRepository
import com.finspark.app.data.repository.TagRepository
import com.finspark.app.data.repository.TransactionRepository
import com.finspark.app.domain.calculator.SpendingPatternAnalyzer
import java.time.Clock
import java.time.ZoneId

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

    override val transactionRepository: TransactionRepository by lazy {
        TransactionRepository(database = database, clock = clock)
    }

    override val encryptedSettingsStore: EncryptedSettingsStore by lazy {
        EncryptedSettingsStore(appContext, cryptoProvider)
    }

    override val jsonBackupManager: JsonBackupManager by lazy {
        JsonBackupManager(database = database, clock = clock, zoneId = zoneId)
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
        )
    }

    override val ledgerToolExecutor: LedgerToolExecutor by lazy {
        LedgerToolExecutor(
            database = database,
            spendingPatternAnalyzer = spendingPatternAnalyzer,
            clock = clock,
            zoneId = zoneId,
        )
    }

    override val aiReportPromptBuilder: AiReportPromptBuilder by lazy {
        AiReportPromptBuilder()
    }
}

class FinSparkApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = DefaultAppContainer(this)
    }
}
