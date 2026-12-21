package com.finspark.app.domain.model

import kotlinx.serialization.Serializable

/**
 * Phase 1 currency contract: single-currency CNY (¥) backed strictly by integer Long cents.
 */
object LedgerCurrency {
    const val CODE: String = "CNY"
    const val SYMBOL: String = "¥"

    /**
     * Formats integer cents into a decimal yuan string (e.g. 2850 -> "¥28.50") using pure integer math.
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
}

@Serializable
data class CurrencySpec(
    val code: String = LedgerCurrency.CODE,
    val symbol: String = LedgerCurrency.SYMBOL,
)
