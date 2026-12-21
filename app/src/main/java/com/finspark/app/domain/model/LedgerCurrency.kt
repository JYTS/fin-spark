package com.finspark.app.domain.model

import kotlinx.serialization.Serializable

/**
 * Phase 1 currency contract: single-currency CNY (¥) backed strictly by integer Long cents.
 */
object LedgerCurrency {
    const val CODE: String = "CNY"
    const val SYMBOL: String = "¥"

    /**
     * Formats integer cents into a plain decimal yuan string (e.g. 2850 -> "¥28.50") using pure integer math.
     */
    fun formatCents(amountCents: Long, includeSymbol: Boolean = true): String {
        val isNegative = amountCents < 0L
        val wholeYuan = if (isNegative) -(amountCents / 100L) else amountCents / 100L
        val remainderCents = if (isNegative) -(amountCents % 100L) else amountCents % 100L
        val prefix = buildString {
            if (isNegative) append('-')
            if (includeSymbol) append(SYMBOL)
        }
        val centsText = remainderCents.toString().padStart(2, '0')
        return "$prefix$wholeYuan.$centsText"
    }

    /**
     * Formats integer cents with thousands grouping (e.g. 1280000 -> "¥12,800.00") using pure integer math.
     */
    fun formatCentsGrouped(amountCents: Long, includeSymbol: Boolean = true): String {
        val isNegative = amountCents < 0L
        val wholeYuan = if (isNegative) -(amountCents / 100L) else amountCents / 100L
        val remainderCents = if (isNegative) -(amountCents % 100L) else amountCents % 100L
        val groupedWhole = insertThousandsSeparators(wholeYuan.toString())
        val prefix = buildString {
            if (isNegative) append('-')
            if (includeSymbol) append(SYMBOL)
        }
        val centsText = remainderCents.toString().padStart(2, '0')
        return "$prefix$groupedWhole.$centsText"
    }

    private fun insertThousandsSeparators(digits: String): String {
        if (digits.length <= 3) return digits
        val sb = StringBuilder(digits.length + digits.length / 3)
        val firstGroupLen = digits.length % 3
        if (firstGroupLen > 0) {
            sb.append(digits, 0, firstGroupLen)
        }
        var index = firstGroupLen
        while (index < digits.length) {
            if (sb.isNotEmpty()) sb.append(',')
            sb.append(digits, index, index + 3)
            index += 3
        }
        return sb.toString()
    }
}

@Serializable
data class CurrencySpec(
    val code: String = LedgerCurrency.CODE,
    val symbol: String = LedgerCurrency.SYMBOL,
)
