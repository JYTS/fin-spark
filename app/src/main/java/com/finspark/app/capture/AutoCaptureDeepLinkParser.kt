package com.finspark.app.capture

import android.net.Uri
import com.finspark.app.ai.parser.AiRecordParser
import com.finspark.app.domain.model.TransactionType
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

data class ParsedDeepLinkRecord(
    val type: TransactionType,
    val amountCents: Long,
    val categoryName: String?,
    val note: String,
    val occurredAt: Long,
    val sourceLabel: String,
    val explicitExternalId: String?,
)

sealed interface DeepLinkParseResult {
    data class Success(val record: ParsedDeepLinkRecord) : DeepLinkParseResult
    data class Invalid(val userMessage: String) : DeepLinkParseResult
}

/**
 * Parses `finspark://record?...` DeepLinks (AutoAccounting / Tasker / MacroDroid compatible).
 * Strictly validates amount (`Long` cents > 0) and transaction type; never logs query params.
 */
class AutoCaptureDeepLinkParser(
    private val clock: Clock,
    private val zoneId: ZoneId,
) {
    fun parse(uri: Uri): DeepLinkParseResult {
        if (!SCHEME.equals(uri.scheme, ignoreCase = true) || !HOST.equals(uri.host, ignoreCase = true)) {
            return DeepLinkParseResult.Invalid("不支持的链接格式，仅支持 finspark://record")
        }

        val rawAmount = firstNonBlank(
            uri.getQueryParameter("amount"),
            uri.getQueryParameter("money"),
        ) ?: return DeepLinkParseResult.Invalid("缺少金额参数（amount）")

        val amountCents = AiRecordParser.parseAmountCentsStrict(
            rawAmount.replace("元", "").trim(),
        ) ?: return DeepLinkParseResult.Invalid("金额格式无效，请输入大于 0 的金额（最多两位小数）")

        val rawType = uri.getQueryParameter("type")?.trim()
        val type = when {
            rawType.isNullOrBlank() -> TransactionType.EXPENSE
            else -> parseType(rawType)
                ?: return DeepLinkParseResult.Invalid("不支持的收支类型（type），请使用 EXPENSE 或 INCOME")
        }

        val categoryName = firstNonBlank(
            uri.getQueryParameter("category"),
            uri.getQueryParameter("cate"),
        )?.take(MAX_CATEGORY_NAME_LENGTH)

        val note = buildNote(
            explicitNote = firstNonBlank(
                uri.getQueryParameter("note"),
                uri.getQueryParameter("remark"),
            ),
            shopName = uri.getQueryParameter("shopName")?.trim(),
            shopItem = uri.getQueryParameter("shopItem")?.trim(),
        )

        val rawTime = firstNonBlank(
            uri.getQueryParameter("time"),
            uri.getQueryParameter("occurredAt"),
        )
        val occurredAt = parseTimeMillis(rawTime) ?: clock.millis()

        val sourceLabel = firstNonBlank(
            uri.getQueryParameter("source"),
            uri.getQueryParameter("app"),
        )?.take(MAX_SOURCE_LABEL_LENGTH) ?: DEFAULT_SOURCE_LABEL

        val explicitExternalId = firstNonBlank(
            uri.getQueryParameter("externalId"),
            uri.getQueryParameter("id"),
            uri.getQueryParameter("tradeNo"),
        )?.take(MAX_EXTERNAL_ID_LENGTH)

        return DeepLinkParseResult.Success(
            ParsedDeepLinkRecord(
                type = type,
                amountCents = amountCents,
                categoryName = categoryName,
                note = note,
                occurredAt = occurredAt,
                sourceLabel = sourceLabel,
                explicitExternalId = explicitExternalId,
            ),
        )
    }

    private fun parseType(raw: String): TransactionType? = when (raw.lowercase()) {
        "expense", "out", "0", "支出" -> TransactionType.EXPENSE
        "income", "in", "1", "收入" -> TransactionType.INCOME
        else -> null
    }

    private fun buildNote(
        explicitNote: String?,
        shopName: String?,
        shopItem: String?,
    ): String {
        if (!explicitNote.isNullOrBlank()) return explicitNote.take(MAX_NOTE_LENGTH)
        val parts = listOfNotNull(
            shopName?.takeIf { it.isNotBlank() },
            shopItem?.takeIf { it.isNotBlank() },
        )
        return parts.joinToString(" · ").take(MAX_NOTE_LENGTH)
    }

    private fun parseTimeMillis(raw: String?): Long? {
        if (raw.isNullOrBlank()) return null
        val trimmed = raw.trim()

        // Numeric epoch timestamp (seconds < 100_000_000_000L, millis otherwise)
        trimmed.toLongOrNull()?.let { num ->
            if (num <= 0L) return null
            return if (num < EPOCH_SECONDS_THRESHOLD) num * 1000L else num
        }

        // ISO-8601 instant / offset datetime / local datetime / local date
        return runCatching { Instant.parse(trimmed).toEpochMilli() }.getOrNull()
            ?: runCatching { OffsetDateTime.parse(trimmed).toInstant().toEpochMilli() }.getOrNull()
            ?: runCatching {
                LocalDateTime.parse(trimmed.replace(' ', 'T'), DateTimeFormatter.ISO_LOCAL_DATE_TIME)
                    .atZone(zoneId)
                    .toInstant()
                    .toEpochMilli()
            }.getOrNull()
            ?: runCatching {
                LocalDate.parse(trimmed.replace('/', '-').take(10), DateTimeFormatter.ISO_LOCAL_DATE)
                    .atStartOfDay(zoneId)
                    .toInstant()
                    .toEpochMilli()
            }.getOrNull()
    }

    private fun firstNonBlank(vararg values: String?): String? =
        values.firstOrNull { !it.isNullOrBlank() }?.trim()

    companion object {
        const val SCHEME: String = "finspark"
        const val HOST: String = "record"
        const val DEFAULT_SOURCE_LABEL: String = "外部链接"
        private const val EPOCH_SECONDS_THRESHOLD: Long = 100_000_000_000L
        private const val MAX_NOTE_LENGTH: Int = 120
        private const val MAX_CATEGORY_NAME_LENGTH: Int = 24
        private const val MAX_SOURCE_LABEL_LENGTH: Int = 32
        private const val MAX_EXTERNAL_ID_LENGTH: Int = 120
    }
}
