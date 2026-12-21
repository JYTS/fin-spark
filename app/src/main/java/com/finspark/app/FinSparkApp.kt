package com.finspark.app

import android.app.Application
import android.content.Context
import com.finspark.app.data.local.db.FinSparkDatabase
import com.finspark.app.data.repository.CategoryRepository
import com.finspark.app.data.repository.TagRepository
import com.finspark.app.data.repository.TransactionRepository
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

    override val categoryRepository: CategoryRepository by lazy {
        CategoryRepository(database)
    }

    override val tagRepository: TagRepository by lazy {
        TagRepository(database)
    }

    override val transactionRepository: TransactionRepository by lazy {
        TransactionRepository(database = database, clock = clock)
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
