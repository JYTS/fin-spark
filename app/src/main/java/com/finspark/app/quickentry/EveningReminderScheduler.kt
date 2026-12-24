package com.finspark.app.quickentry

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.finspark.app.data.local.prefs.QuickEntryConfig
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * Schedules daily evening reminder alarms via `AlarmManager.setAndAllowWhileIdle`
 * (zero `SCHEDULE_EXACT_ALARM` permission required, DST-safe via `ZonedDateTime`).
 */
class EveningReminderScheduler(
    private val context: Context,
    private val clock: Clock = Clock.systemDefaultZone(),
    private val zoneId: ZoneId = ZoneId.systemDefault(),
) {
    private val appContext: Context = context.applicationContext

    fun sync(config: QuickEntryConfig) {
        if (config.enableEveningReminder) {
            scheduleNext(config.eveningReminderHour, config.eveningReminderMinute)
        } else {
            cancel()
        }
    }

    fun scheduleNext(hour: Int, minute: Int): Long {
        val triggerAtMillis = computeNextTriggerMillis(
            nowMillis = clock.millis(),
            zoneId = zoneId,
            hour = hour,
            minute = minute,
        )
        scheduleAt(triggerAtMillis)
        return triggerAtMillis
    }

    fun scheduleForTomorrow(hour: Int, minute: Int): Long {
        val today = Instant.ofEpochMilli(clock.millis()).atZone(zoneId).toLocalDate()
        val triggerAtMillis = computeTriggerForDateMillis(
            date = today.plusDays(1),
            zoneId = zoneId,
            hour = hour,
            minute = minute,
        )
        scheduleAt(triggerAtMillis)
        return triggerAtMillis
    }

    fun cancel() {
        val alarmManager = appContext.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        alarmManager.cancel(buildAlarmPendingIntent(appContext))
    }

    private fun scheduleAt(triggerAtMillis: Long) {
        val alarmManager = appContext.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val pi = buildAlarmPendingIntent(appContext)
        alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pi)
    }

    companion object {
        fun buildAlarmPendingIntent(context: Context): PendingIntent {
            val intent = Intent(context, EveningReminderReceiver::class.java).apply {
                action = QuickEntryConstants.ACTION_EVENING_REMINDER
            }
            return PendingIntent.getBroadcast(
                context,
                QuickEntryConstants.REQUEST_CODE_EVENING_ALARM,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }

        fun computeNextTriggerMillis(
            nowMillis: Long,
            zoneId: ZoneId,
            hour: Int,
            minute: Int,
        ): Long {
            val nowZoned = Instant.ofEpochMilli(nowMillis).atZone(zoneId)
            val safeTime = LocalTime.of(hour.coerceIn(0, 23), minute.coerceIn(0, 59))
            var candidate = ZonedDateTime.of(nowZoned.toLocalDate(), safeTime, zoneId)
            if (!candidate.toInstant().isAfter(nowZoned.toInstant().plusSeconds(60))) {
                candidate = ZonedDateTime.of(nowZoned.toLocalDate().plusDays(1), safeTime, zoneId)
            }
            return candidate.toInstant().toEpochMilli()
        }

        fun computeTriggerForDateMillis(
            date: LocalDate,
            zoneId: ZoneId,
            hour: Int,
            minute: Int,
        ): Long {
            val safeTime = LocalTime.of(hour.coerceIn(0, 23), minute.coerceIn(0, 59))
            return ZonedDateTime.of(date, safeTime, zoneId).toInstant().toEpochMilli()
        }
    }
}
