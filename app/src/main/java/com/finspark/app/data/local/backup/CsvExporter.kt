package com.finspark.app.data.local.backup

import com.finspark.app.data.local.db.FinSparkDatabase
import com.finspark.app.data.repository.toDomain
import com.finspark.app.domain.model.LedgerCurrency
import com.finspark.app.domain.model.TransactionType
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

data class CsvExportResult(
    val contentWithBom: String,
    val fileName: String,
    val rowCount: Int,
)

/**
 * Exports all ledger transactions to UTF-8 BOM CSV (Excel compatible) using pure Long cents formatting.
 */
class CsvExporter(
    private val database: FinSparkDatabase,
    private val clock: Clock,
    private val zoneId: ZoneId,
) {
    private val backupDao = database.backupDao()

    suspend fun exportCsv(): CsvExportResult {
        val rows = backupDao.getAllTransactionsWithDetails().map { it.toDomain() }
        val sb = StringBuilder()
        sb.append(UTF8_BOM)
        sb.append("日期,时间,类型,分类,金额(元),币种,标签,备注,来源,周期固定\r\n")

        for (tx in rows) {
            val zoned = Instant.ofEpochMilli(tx.occurredAt).atZone(zoneId)
            val dateStr = zoned.format(DATE_FORMATTER)
            val timeStr = zoned.format(TIME_FORMATTER)
            val typeLabel = if (tx.type == TransactionType.EXPENSE) "支出" else "收入"
            val amountYuan = LedgerCurrency.formatCents(tx.amountCents, includeSymbol = false)
            val tagsText = tx.tags.joinToString("|") { it.name }

            val fields = listOf(
                dateStr,
                timeStr,
                typeLabel,
                tx.category.name,
                amountYuan,
                LedgerCurrency.CODE,
                tagsText,
                tx.note,
                tx.source.dbValue,
                if (tx.isPeriodicFixed) "是" else "否",
            )
            sb.append(fields.joinToString(",") { escapeCsvField(it) })
            sb.append("\r\n")
        }

        val timestamp = clock.instant().atZone(zoneId).format(FILE_TIMESTAMP_FORMAT)
        return CsvExportResult(
            contentWithBom = sb.toString(),
            fileName = "finspark_ledger_$timestamp.csv",
            rowCount = rows.size,
        )
    }

    companion object {
        const val UTF8_BOM: Char = '\uFEFF'
        private val DATE_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd")
        private val TIME_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss")
        private val FILE_TIMESTAMP_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss")

        private val NUMERIC_NEGATIVE_REGEX = Regex("^-[0-9]+(?:\\.[0-9]+)?$")

        internal fun escapeCsvField(value: String): String {
            val trimmed = value.trimStart(' ')
            val firstChar = value.firstOrNull()
            val firstNonSpace = trimmed.firstOrNull()
            val isFormulaRisk =
                firstChar == '=' || firstChar == '+' || firstChar == '@' ||
                    firstChar == '\t' || firstChar == '\r' ||
                    firstNonSpace == '=' || firstNonSpace == '+' || firstNonSpace == '@' ||
                    firstNonSpace == '\t' || firstNonSpace == '\r' ||
                    ((firstChar == '-' || firstNonSpace == '-') && !NUMERIC_NEGATIVE_REGEX.matches(trimmed))
            val safeValue = if (isFormulaRisk) "'$value" else value
            val needsQuotes = safeValue.any { it == ',' || it == '"' || it == '\n' || it == '\r' }
            return if (needsQuotes) {
                "\"${safeValue.replace("\"", "\"\"")}\""
            } else {
                safeValue
            }
        }
    }
}
