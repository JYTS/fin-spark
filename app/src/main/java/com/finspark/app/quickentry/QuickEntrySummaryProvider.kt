package com.finspark.app.quickentry

import com.finspark.app.data.local.db.FinSparkDatabase
import java.time.Clock
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId

data class QuickEntrySummary(
    val todayExpenseCents: Long,
    val todayRecordCount: Int,
    val monthExpenseCents: Long,
)

/**
 * Lightweight aggregate summary provider for the persistent Quick-Record Bar
 * and evening reminder notifications. Uses pure `Long` cents and indexed range SQL.
 */
class QuickEntrySummaryProvider(
    private val database: FinSparkDatabase,
    private val clock: Clock,
    private val zoneId: ZoneId,
) {
    suspend fun loadSummary(): QuickEntrySummary {
        val nowInstant = Instant.ofEpochMilli(clock.millis())
        val today = nowInstant.atZone(zoneId).toLocalDate()
        val todayStart = today.atStartOfDay(zoneId).toInstant().toEpochMilli()
        val tomorrowStart = today.plusDays(1).atStartOfDay(zoneId).toInstant().toEpochMilli()

        val ym = YearMonth.from(today)
        val monthStart = ym.atDay(1).atStartOfDay(zoneId).toInstant().toEpochMilli()
        val nextMonthStart = ym.plusMonths(1).atDay(1).atStartOfDay(zoneId).toInstant().toEpochMilli()

        val dao = database.transactionDao()
        val todaySummary = dao.getExpenseRangeSummary(todayStart, tomorrowStart)
        val monthSummary = dao.getExpenseRangeSummary(monthStart, nextMonthStart)

        return QuickEntrySummary(
            todayExpenseCents = todaySummary.expenseCents,
            todayRecordCount = todaySummary.recordCount,
            monthExpenseCents = monthSummary.expenseCents,
        )
    }
}
