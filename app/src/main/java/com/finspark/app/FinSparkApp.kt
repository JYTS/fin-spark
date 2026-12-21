package com.finspark.app

import android.app.Application
import java.time.Clock
import java.time.ZoneId

class AppContainer(
    val clock: Clock = Clock.systemDefaultZone(),
    val zoneId: ZoneId = ZoneId.systemDefault(),
)

class FinSparkApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer()
    }
}
