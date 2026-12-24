package com.finspark.app.quickentry

import android.content.ClipData
import android.content.Intent
import android.net.Uri
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class QuickEntryOverlayAndReminderTest {

    @Test
    fun `QuickScreenshotHolder consumes token once and enforces TTL`() {
        QuickScreenshotHolder.clear()
        val payload = byteArrayOf(1, 2, 3, 4)
        val token = QuickScreenshotHolder.put(payload, nowMillis = 1_000L)

        // Second consume must return null (single-use)
        val first = QuickScreenshotHolder.consume(token, nowMillis = 2_000L)
        assertNotNull(first)
        assertTrue(first!!.contentEquals(payload))
        assertNull(QuickScreenshotHolder.consume(token, nowMillis = 2_100L))

        // Expired token must return null
        val expiredToken = QuickScreenshotHolder.put(payload, nowMillis = 1_000L)
        assertNull(QuickScreenshotHolder.consume(expiredToken, nowMillis = 1_000L + 3 * 60_000L))
    }

    @Test
    fun `Overlay ACTION_SEND strictly accepts content URIs and supports ClipData fallback`() {
        val contentUri = Uri.parse("content://com.miui.gallery.open/raw/123")
        val fileUri = Uri.parse("file:///data/data/com.finspark.app/files/secret")

        assertTrue(QuickRecordOverlayActivity.isAllowedSharedUri(contentUri))
        assertFalse(QuickRecordOverlayActivity.isAllowedSharedUri(fileUri))
        assertFalse(QuickRecordOverlayActivity.isAllowedSharedUri(Uri.parse("https://example.com/a.png")))
        assertFalse(QuickRecordOverlayActivity.isAllowedSharedUri(null))

        val clipOnlyIntent = Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            clipData = ClipData.newRawUri("img", contentUri)
        }
        assertEquals(contentUri, QuickRecordOverlayActivity.extractSharedImageUri(clipOnlyIntent))

        val streamIntent = Intent(Intent.ACTION_SEND).apply {
            type = "image/jpeg"
            putExtra(Intent.EXTRA_STREAM, fileUri)
        }
        assertFalse(QuickRecordOverlayActivity.isAllowedSharedUri(QuickRecordOverlayActivity.extractSharedImageUri(streamIntent)))
    }

    @Test
    fun `EveningReminderScheduler computes next trigger and tomorrow strictly`() {
        val zone = ZoneId.of("Asia/Shanghai")
        // 2026-12-25 20:00 CST -> 21:30 same day
        val beforeMillis = ZonedDateTime.of(2026, 12, 25, 20, 0, 0, 0, zone).toInstant().toEpochMilli()
        val sameDayTrigger = EveningReminderScheduler.computeNextTriggerMillis(beforeMillis, zone, 21, 30)
        val sameDayZoned = Instant.ofEpochMilli(sameDayTrigger).atZone(zone)
        assertEquals(LocalDate.of(2026, 12, 25), sameDayZoned.toLocalDate())
        assertEquals(21, sameDayZoned.hour)
        assertEquals(30, sameDayZoned.minute)

        // 2026-12-25 21:29:30 CST (within 60s) -> pushes to tomorrow 21:30 to prevent double fire
        val almostMillis = ZonedDateTime.of(2026, 12, 25, 21, 29, 30, 0, zone).toInstant().toEpochMilli()
        val nextDayTrigger = EveningReminderScheduler.computeNextTriggerMillis(almostMillis, zone, 21, 30)
        val nextDayZoned = Instant.ofEpochMilli(nextDayTrigger).atZone(zone)
        assertEquals(LocalDate.of(2026, 12, 26), nextDayZoned.toLocalDate())

        // Explicit tomorrow helper
        val explicitTomorrow = EveningReminderScheduler.computeTriggerForDateMillis(
            date = LocalDate.of(2026, 12, 26),
            zoneId = zone,
            hour = 22,
            minute = 15,
        )
        val explicitZoned = Instant.ofEpochMilli(explicitTomorrow).atZone(zone)
        assertEquals(LocalDate.of(2026, 12, 26), explicitZoned.toLocalDate())
        assertEquals(22, explicitZoned.hour)
        assertEquals(15, explicitZoned.minute)
    }
}
