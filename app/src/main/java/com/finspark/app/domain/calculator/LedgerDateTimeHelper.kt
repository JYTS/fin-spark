package com.finspark.app.domain.calculator

import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * Timezone-safe date/time utilities for Material 3 DatePicker (UTC midnight) and half-open ledger ranges.
 */
object LedgerDateTimeHelper {

    fun localDateToUtcPickerMillis(date: LocalDate): Long =
        date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

    fun utcPickerMillisToLocalDate(utcMillis: Long): LocalDate =
        Instant.ofEpochMilli(utcMillis).atZone(ZoneOffset.UTC).toLocalDate()

    /**
     * Combines a selected calendar [date] with the local wall-clock time of [referenceInstant] in [zoneId].
     */
    fun combineDateWithReferenceTime(
        date: LocalDate,
        referenceInstant: Instant,
        zoneId: ZoneId,
    ): Long {
        val localTime = referenceInstant.atZone(zoneId).toLocalTime()
        return date.atTime(localTime).atZone(zoneId).toInstant().toEpochMilli()
    }

    /**
     * Returns half-open epoch millis range [startInclusive, endExclusive) for [yearMonth] in [zoneId].
     */
    fun monthRangeMillis(yearMonth: YearMonth, zoneId: ZoneId): Pair<Long, Long> {
        val start = yearMonth.atDay(1).atStartOfDay(zoneId).toInstant().toEpochMilli()
        val endExclusive = yearMonth.plusMonths(1).atDay(1).atStartOfDay(zoneId).toInstant().toEpochMilli()
        return start to endExclusive
    }

    fun epochMillisToLocalDate(epochMillis: Long, zoneId: ZoneId): LocalDate =
        Instant.ofEpochMilli(epochMillis).atZone(zoneId).toLocalDate()

    fun epochMillisToYearMonth(epochMillis: Long, zoneId: ZoneId): YearMonth =
        YearMonth.from(epochMillisToLocalDate(epochMillis, zoneId))
}
