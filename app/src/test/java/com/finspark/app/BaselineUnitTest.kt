package com.finspark.app

import com.finspark.app.domain.model.CurrencySpec
import com.finspark.app.domain.model.LedgerCurrency
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Test

class BaselineUnitTest {

    @Test
    fun formatCents_handlesPositiveZeroNegativeAndLargeLongValues() {
        assertEquals("¥0.00", LedgerCurrency.formatCents(0L))
        assertEquals("¥0.05", LedgerCurrency.formatCents(5L))
        assertEquals("¥28.50", LedgerCurrency.formatCents(2850L))
        assertEquals("28.50", LedgerCurrency.formatCents(2850L, includeSymbol = false))
        assertEquals("-¥12.09", LedgerCurrency.formatCents(-1209L))
        assertEquals("¥90071992547409.93", LedgerCurrency.formatCents(9_007_199_254_740_993L))
        assertEquals("-¥92233720368547758.08", LedgerCurrency.formatCents(Long.MIN_VALUE))
    }

    @Test
    fun formatCentsGrouped_addsThousandsSeparatorsWithoutFloats() {
        assertEquals("¥0.00", LedgerCurrency.formatCentsGrouped(0L))
        assertEquals("¥999.99", LedgerCurrency.formatCentsGrouped(99_999L))
        assertEquals("¥1,000.00", LedgerCurrency.formatCentsGrouped(100_000L))
        assertEquals("¥12,800.50", LedgerCurrency.formatCentsGrouped(1_280_050L))
        assertEquals("-¥1,234,567.08", LedgerCurrency.formatCentsGrouped(-123_456_708L))
        assertEquals("1,280.00", LedgerCurrency.formatCentsGrouped(128_000L, includeSymbol = false))
    }

    @Test
    fun currencySpec_roundTripsWithKotlinxSerialization() {
        val json = Json { encodeDefaults = true }
        val encoded = json.encodeToString(CurrencySpec())
        val decoded = json.decodeFromString<CurrencySpec>(encoded)
        assertEquals(CurrencySpec(code = "CNY", symbol = "¥"), decoded)
    }

    @Test
    fun timeConfig_acceptsInjectedClockAndZoneId() {
        val fixedZone = ZoneId.of("Asia/Shanghai")
        val fixedClock = Clock.fixed(Instant.parse("2026-12-22T00:00:00Z"), fixedZone)
        val timeConfig = TimeConfig(clock = fixedClock, zoneId = fixedZone)
        assertEquals(fixedClock, timeConfig.clock)
        assertEquals(fixedZone, timeConfig.zoneId)
    }
}
