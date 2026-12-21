package com.finspark.app.domain.calculator

/**
 * Pure Kotlin state reducer for the custom 4x4 ledger calculator keypad.
 * Keeps expression input well-formed without floating-point arithmetic.
 */
object AmountInputReducer {
    const val MAX_INTEGER_DIGITS: Int = 8
    const val MAX_DECIMAL_DIGITS: Int = 2
    const val MAX_EXPRESSION_LENGTH: Int = 48

    fun appendDigit(current: String, digit: Char): String {
        if (digit !in '0'..'9') return current
        if (current.length >= MAX_EXPRESSION_LENGTH) return current

        val lastOpIndex = current.lastIndexOfAny(charArrayOf('+', '-'))
        val term = current.substring(lastOpIndex + 1)
        val dotIndex = term.indexOf('.')

        return if (dotIndex >= 0) {
            val decimalLen = term.length - dotIndex - 1
            if (decimalLen >= MAX_DECIMAL_DIGITS) current else current + digit
        } else {
            if (term == "0") {
                if (digit == '0') current else current.dropLast(1) + digit
            } else if (term.length >= MAX_INTEGER_DIGITS) {
                current
            } else {
                current + digit
            }
        }
    }

    fun appendDot(current: String): String {
        if (current.length >= MAX_EXPRESSION_LENGTH) return current
        val lastOpIndex = current.lastIndexOfAny(charArrayOf('+', '-'))
        val term = current.substring(lastOpIndex + 1)
        if (term.contains('.')) return current
        return if (term.isEmpty()) {
            if (current.length + 2 > MAX_EXPRESSION_LENGTH) current else "${current}0."
        } else {
            "$current."
        }
    }

    fun appendOperator(current: String, operator: Char): String {
        val normalized = if (operator == '−') '-' else operator
        if (normalized != '+' && normalized != '-') return current
        if (current.isEmpty()) return current

        val trimmed = when (current.last()) {
            '+', '-' -> current.dropLast(1)
            '.' -> current.dropLast(1)
            else -> current
        }
        if (trimmed.isEmpty()) return current
        if (trimmed.length >= MAX_EXPRESSION_LENGTH) return current
        return trimmed + normalized
    }

    fun backspace(current: String): String =
        if (current.isEmpty()) current else current.dropLast(1)

    fun clear(): String = ""

    /**
     * Converts positive integer cents into a plain editable expression string without symbols or grouping.
     */
    fun fromCents(amountCents: Long): String {
        if (amountCents <= 0L) return ""
        val whole = amountCents / 100L
        val cents = amountCents % 100L
        return when {
            cents == 0L -> whole.toString()
            cents % 10L == 0L -> "$whole.${cents / 10L}"
            else -> "$whole.${cents.toString().padStart(2, '0')}"
        }
    }
}
