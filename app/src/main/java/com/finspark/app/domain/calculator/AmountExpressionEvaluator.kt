package com.finspark.app.domain.calculator

sealed interface AmountEvalResult {
    data class Valid(val amountCents: Long) : AmountEvalResult
    data object Empty : AmountEvalResult
    data object InvalidSyntax : AmountEvalResult
    data object NonPositive : AmountEvalResult
    data object Overflow : AmountEvalResult
}

/**
 * Evaluates addition/subtraction money expressions strictly in integer Long cents.
 * Never uses Double or Float.
 */
object AmountExpressionEvaluator {
    const val MAX_AMOUNT_CENTS: Long = 9_999_999_999L // ¥99,999,999.99

    fun evaluate(rawExpression: String): AmountEvalResult {
        val normalized = rawExpression
            .replace('−', '-')
            .replace(" ", "")
            .trim()
        if (normalized.isEmpty()) return AmountEvalResult.Empty

        val expr = if (normalized.last() == '+' || normalized.last() == '-') {
            normalized.dropLast(1)
        } else {
            normalized
        }
        if (expr.isEmpty()) return AmountEvalResult.Empty
        if (expr.last() == '+' || expr.last() == '-') return AmountEvalResult.InvalidSyntax
        var index = 0
        var totalCents = 0L

        while (index < expr.length) {
            var sign = 1L
            if (expr[index] == '+' || expr[index] == '-') {
                sign = if (expr[index] == '-') -1L else 1L
                index++
                if (index >= expr.length) return AmountEvalResult.InvalidSyntax
                if (expr[index] == '+' || expr[index] == '-') return AmountEvalResult.InvalidSyntax
            }

            val termStart = index
            while (index < expr.length && expr[index] != '+' && expr[index] != '-') {
                index++
            }
            val term = expr.substring(termStart, index)
            val termCents = parseTermToCents(term) ?: return AmountEvalResult.InvalidSyntax
            if (termCents == Long.MIN_VALUE) return AmountEvalResult.Overflow

            totalCents = try {
                if (sign > 0L) {
                    Math.addExact(totalCents, termCents)
                } else {
                    Math.subtractExact(totalCents, termCents)
                }
            } catch (_: ArithmeticException) {
                return AmountEvalResult.Overflow
            }
        }

        return when {
            totalCents <= 0L -> AmountEvalResult.NonPositive
            totalCents > MAX_AMOUNT_CENTS -> AmountEvalResult.Overflow
            else -> AmountEvalResult.Valid(totalCents)
        }
    }

    fun hasExpressionOperator(rawExpression: String): Boolean {
        val normalized = rawExpression.replace('−', '-').trim()
        if (normalized.length <= 1) return false
        return normalized.indexOf('+', startIndex = 1) >= 0 ||
            normalized.indexOf('-', startIndex = 1) >= 0
    }

    /**
     * Parses a single unsigned decimal term (up to 2 decimal places) into cents.
     * Returns null on syntax error, or Long.MIN_VALUE on overflow.
     */
    private fun parseTermToCents(term: String): Long? {
        if (term.isEmpty()) return null
        if (term == ".") return 0L

        val dotIndex = term.indexOf('.')
        if (dotIndex != term.lastIndexOf('.')) return null

        val wholePart = if (dotIndex >= 0) term.substring(0, dotIndex) else term
        val fracPart = if (dotIndex >= 0) term.substring(dotIndex + 1) else ""

        if (fracPart.length > 2) return null
        if (wholePart.any { it !in '0'..'9' } || fracPart.any { it !in '0'..'9' }) return null

        val wholeValue = if (wholePart.isEmpty()) {
            0L
        } else {
            wholePart.toLongOrNull() ?: return Long.MIN_VALUE
        }

        val fracCents = when (fracPart.length) {
            0 -> 0L
            1 -> (fracPart[0] - '0') * 10L
            2 -> (fracPart[0] - '0') * 10L + (fracPart[1] - '0')
            else -> return null
        }

        return try {
            val wholeCents = Math.multiplyExact(wholeValue, 100L)
            Math.addExact(wholeCents, fracCents)
        } catch (_: ArithmeticException) {
            Long.MIN_VALUE
        }
    }
}
