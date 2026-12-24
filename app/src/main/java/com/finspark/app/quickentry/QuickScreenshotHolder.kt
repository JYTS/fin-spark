package com.finspark.app.quickentry

import java.util.UUID

/**
 * Thread-safe, single-use in-memory JPEG buffer bridging Option C
 * `QuickScreenshotAccessibilityService` to `QuickRecordOverlayActivity`.
 *
 * Security & hygiene:
 * - Zero disk files written and zero gallery pollution.
 * - Single slot (max 1 screenshot), single-consume token, and 2-minute TTL.
 */
object QuickScreenshotHolder {
    private const val TTL_MILLIS: Long = 2 * 60_000L

    private data class Entry(
        val token: String,
        val bytes: ByteArray,
        val createdAtMillis: Long,
    )

    @Volatile
    private var current: Entry? = null

    private val lock = Any()

    fun put(
        bytes: ByteArray,
        nowMillis: Long = System.currentTimeMillis(),
    ): String = synchronized(lock) {
        val token = UUID.randomUUID().toString()
        current = Entry(token = token, bytes = bytes, createdAtMillis = nowMillis)
        token
    }

    fun consume(
        token: String,
        nowMillis: Long = System.currentTimeMillis(),
    ): ByteArray? = synchronized(lock) {
        val entry = current ?: return@synchronized null
        if (nowMillis - entry.createdAtMillis > TTL_MILLIS) {
            current = null
            return@synchronized null
        }
        if (entry.token != token) {
            return@synchronized null
        }
        current = null
        entry.bytes
    }

    fun clear() = synchronized(lock) {
        current = null
    }
}
