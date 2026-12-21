package com.finspark.app.domain.calculator

import com.finspark.app.domain.model.Category
import com.finspark.app.domain.model.LedgerTransaction
import com.finspark.app.domain.model.TransactionSource
import com.finspark.app.domain.model.TransactionType
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Test

class LedgerPeriodAndDateTest {

    @Test
    fun datePickerUtcConversion_roundTripsAcrossNegativePositiveAndLeapDates() {
        val dates = listOf(
            LocalDate.of(2024, 2, 29),
            LocalDate.of(2026, 1, 1),
            LocalDate.of(2026, 3, 8), // US DST spring-forward
            LocalDate.of(2026, 11, 1), // US DST fall-back
            LocalDate.of(2026, 12, 31),
        )
        for (date in dates) {
            val utcMillis = LedgerDateTimeHelper.localDateToUtcPickerMillis(date)
            assertEquals(date, LedgerDateTimeHelper.utcPickerMillisToLocalDate(utcMillis))
        }
    }

    @Test
    fun combineDateWithReferenceTime_preservesWallClockInNegativeAndPositiveTimezones() {
        val zones = listOf(
            ZoneId.of("America/Los_Angeles"),
            ZoneId.of("Asia/Shanghai"),
            ZoneId.of("UTC"),
        )
        for (zone in zones) {
            val refInstant = LocalDate.of(2026, 12, 22)
                .atTime(LocalTime.of(14, 35, 12))
                .atZone(zone)
                .toInstant()
            val targetDate = LocalDate.of(2026, 12, 1)
            val combined = LedgerDateTimeHelper.combineDateWithReferenceTime(targetDate, refInstant, zone)
            val zoned = Instant.ofEpochMilli(combined).atZone(zone)
            assertEquals(targetDate, zoned.toLocalDate())
            assertEquals(LocalTime.of(14, 35, 12), zoned.toLocalTime())
        }
    }

    @Test
    fun monthRangeMillis_isStrictHalfOpenRange() {
        val zone = ZoneId.of("Asia/Shanghai")
        val ym = YearMonth.of(2026, 12)
        val (start, endExclusive) = LedgerDateTimeHelper.monthRangeMillis(ym, zone)

        assertEquals(LocalDate.of(2026, 12, 1), LedgerDateTimeHelper.epochMillisToLocalDate(start, zone))
        assertEquals(LocalDate.of(2026, 12, 31), LedgerDateTimeHelper.epochMillisToLocalDate(endExclusive - 1L, zone))
        assertEquals(LocalDate.of(2027, 1, 1), LedgerDateTimeHelper.epochMillisToLocalDate(endExclusive, zone))
    }

    @Test
    fun buildMonthSummary_groupsByLocalDateAndCalculatesTotalsDeterministically() {
        val zone = ZoneId.of("Asia/Shanghai")
        val food = Category(1L, "餐饮", TransactionType.EXPENSE, "food", 0xFF0F766E, 1, false)
        val salary = Category(2L, "工资", TransactionType.INCOME, "salary", 0xFF059669, 1, false)

        val day22Early = LocalDate.of(2026, 12, 22).atTime(9, 0).atZone(zone).toInstant().toEpochMilli()
        val day22Late = LocalDate.of(2026, 12, 22).atTime(18, 0).atZone(zone).toInstant().toEpochMilli()
        val day20 = LocalDate.of(2026, 12, 20).atTime(10, 0).atZone(zone).toInstant().toEpochMilli()

        val (monthStart, monthEndExclusive) = LedgerDateTimeHelper.monthRangeMillis(YearMonth.of(2026, 12), zone)
        val txs = listOf(
            sampleTx(id = 1L, amountCents = 2500L, type = TransactionType.EXPENSE, category = food, occurredAt = day22Early),
            sampleTx(id = 2L, amountCents = 3000L, type = TransactionType.EXPENSE, category = food, occurredAt = day22Late),
            sampleTx(id = 3L, amountCents = 1000L, type = TransactionType.EXPENSE, category = food, occurredAt = day22Late),
            sampleTx(id = 4L, amountCents = 50000L, type = TransactionType.INCOME, category = salary, occurredAt = day20),
            // Out-of-month boundary items must be excluded defensively
            sampleTx(id = 5L, amountCents = 9999L, type = TransactionType.EXPENSE, category = food, occurredAt = monthStart - 1L),
            sampleTx(id = 6L, amountCents = 8888L, type = TransactionType.INCOME, category = salary, occurredAt = monthEndExclusive),
        )

        val summary = LedgerPeriodCalculator.buildMonthSummary(YearMonth.of(2026, 12), txs, zone)
        assertEquals(6500L, summary.totalExpenseCents)
        assertEquals(50000L, summary.totalIncomeCents)
        assertEquals(43500L, summary.balanceCents)
        assertEquals(2, summary.dayGroups.size)

        val group1 = summary.dayGroups[0]
        assertEquals(LocalDate.of(2026, 12, 22), group1.date)
        assertEquals(6500L, group1.expenseCents)
        assertEquals(0L, group1.incomeCents)
        // Same timestamp tie-break orders by id DESC: id 3 before id 2, then id 1
        assertEquals(listOf(3L, 2L, 1L), group1.transactions.map { it.id })

        val group2 = summary.dayGroups[1]
        assertEquals(LocalDate.of(2026, 12, 20), group2.date)
        assertEquals(0L, group2.expenseCents)
        assertEquals(50000L, group2.incomeCents)
    }

    private fun sampleTx(
        id: Long,
        amountCents: Long,
        type: TransactionType,
        category: Category,
        occurredAt: Long,
    ): LedgerTransaction = LedgerTransaction(
        id = id,
        amountCents = amountCents,
        type = type,
        category = category,
        note = "",
        occurredAt = occurredAt,
        createdAt = occurredAt,
        updatedAt = occurredAt,
        source = TransactionSource.MANUAL,
        rawContent = null,
        externalId = null,
        tags = emptyList(),
    )
}
