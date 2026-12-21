package com.finspark.app.domain.calculator

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AmountCalculatorTest {

    @Test
    fun reducer_handlesDigitsLeadingZerosAndDecimalPrecision() {
        var expr = ""
        expr = AmountInputReducer.appendDigit(expr, '0')
        assertEquals("0", expr)
        expr = AmountInputReducer.appendDigit(expr, '0')
        assertEquals("0", expr)
        expr = AmountInputReducer.appendDigit(expr, '5')
        assertEquals("5", expr)

        expr = AmountInputReducer.appendDot(expr)
        assertEquals("5.", expr)
        expr = AmountInputReducer.appendDot(expr)
        assertEquals("5.", expr)

        expr = AmountInputReducer.appendDigit(expr, '2')
        expr = AmountInputReducer.appendDigit(expr, '8')
        expr = AmountInputReducer.appendDigit(expr, '9') // 3rd decimal digit rejected
        assertEquals("5.28", expr)
    }

    @Test
    fun reducer_handlesLeadingDotAndOperatorTransitions() {
        assertEquals("0.", AmountInputReducer.appendDot(""))
        assertEquals("", AmountInputReducer.appendOperator("", '+'))
        assertEquals("", AmountInputReducer.appendOperator("", '-'))
        assertEquals("18+", AmountInputReducer.appendOperator("18.", '+'))
        assertEquals("18-", AmountInputReducer.appendOperator("18+", '−'))
        assertEquals("18+0.", AmountInputReducer.appendDot("18+"))
        assertEquals("18", AmountInputReducer.backspace("18+"))
    }

    @Test
    fun reducer_fromCentsProducesPlainEditableStrings() {
        assertEquals("", AmountInputReducer.fromCents(0L))
        assertEquals("", AmountInputReducer.fromCents(-100L))
        assertEquals("28", AmountInputReducer.fromCents(2800L))
        assertEquals("28.5", AmountInputReducer.fromCents(2850L))
        assertEquals("28.05", AmountInputReducer.fromCents(2805L))
        assertEquals("0.01", AmountInputReducer.fromCents(1L))
    }

    @Test
    fun evaluator_computesValidExpressionsStrictlyInCents() {
        assertEquals(AmountEvalResult.Valid(2450L), AmountExpressionEvaluator.evaluate("18.5+6"))
        assertEquals(AmountEvalResult.Valid(9055L), AmountExpressionEvaluator.evaluate("100-12.50+3.05"))
        assertEquals(AmountEvalResult.Valid(3750L), AmountExpressionEvaluator.evaluate("50−12.5"))
        assertEquals(AmountEvalResult.Valid(1850L), AmountExpressionEvaluator.evaluate("18.5+"))
        assertEquals(AmountEvalResult.Valid(1850L), AmountExpressionEvaluator.evaluate("18.5-"))
        assertEquals(AmountEvalResult.Valid(1800L), AmountExpressionEvaluator.evaluate("18."))
        assertEquals(AmountEvalResult.Valid(1850L), AmountExpressionEvaluator.evaluate("18.5+."))
        assertEquals(AmountEvalResult.Valid(4000L), AmountExpressionEvaluator.evaluate("10-20+50"))
        assertEquals(
            AmountEvalResult.Valid(AmountExpressionEvaluator.MAX_AMOUNT_CENTS),
            AmountExpressionEvaluator.evaluate("99999999.99"),
        )
    }

    @Test
    fun evaluator_rejectsEmptyNonPositiveInvalidSyntaxAndOverflow() {
        assertEquals(AmountEvalResult.Empty, AmountExpressionEvaluator.evaluate(""))
        assertEquals(AmountEvalResult.Empty, AmountExpressionEvaluator.evaluate("   "))
        assertEquals(AmountEvalResult.Empty, AmountExpressionEvaluator.evaluate("+"))
        assertEquals(AmountEvalResult.NonPositive, AmountExpressionEvaluator.evaluate("0"))
        assertEquals(AmountEvalResult.NonPositive, AmountExpressionEvaluator.evaluate("0.00"))
        assertEquals(AmountEvalResult.NonPositive, AmountExpressionEvaluator.evaluate("10-10"))
        assertEquals(AmountEvalResult.NonPositive, AmountExpressionEvaluator.evaluate("10-20"))
        assertEquals(AmountEvalResult.InvalidSyntax, AmountExpressionEvaluator.evaluate("12.345"))
        assertEquals(AmountEvalResult.InvalidSyntax, AmountExpressionEvaluator.evaluate("12..3"))
        assertEquals(AmountEvalResult.InvalidSyntax, AmountExpressionEvaluator.evaluate("10++2"))
        assertEquals(AmountEvalResult.InvalidSyntax, AmountExpressionEvaluator.evaluate("10++"))
        assertEquals(AmountEvalResult.InvalidSyntax, AmountExpressionEvaluator.evaluate("10+-"))
        assertEquals(AmountEvalResult.InvalidSyntax, AmountExpressionEvaluator.evaluate("abc"))
        assertEquals(AmountEvalResult.Overflow, AmountExpressionEvaluator.evaluate("100000000"))
        assertEquals(AmountEvalResult.Overflow, AmountExpressionEvaluator.evaluate("99999999.99+0.01"))
        assertEquals(AmountEvalResult.Overflow, AmountExpressionEvaluator.evaluate("99999999999999999999"))
    }

    @Test
    fun hasExpressionOperator_detectsInfixOperators() {
        assertFalse(AmountExpressionEvaluator.hasExpressionOperator(""))
        assertFalse(AmountExpressionEvaluator.hasExpressionOperator("18.50"))
        assertTrue(AmountExpressionEvaluator.hasExpressionOperator("18.5+"))
        assertTrue(AmountExpressionEvaluator.hasExpressionOperator("18.5−6"))
    }
}
