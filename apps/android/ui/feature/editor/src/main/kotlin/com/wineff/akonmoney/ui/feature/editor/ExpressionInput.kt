package com.wineff.akonmoney.ui.feature.editor

sealed interface KeypadKey {
    data class Digit(val digit: Char) : KeypadKey

    data object DoubleZero : KeypadKey

    data object Point : KeypadKey

    data class Operator(val symbol: Char) : KeypadKey

    data object Parenthesis : KeypadKey

    data object Backspace : KeypadKey
}

object ExpressionInput {
    fun apply(expression: String, key: KeypadKey): String {
        val next =
            when (key) {
                is KeypadKey.Digit -> expression + key.digit

                KeypadKey.DoubleZero -> if (lastNumber(expression).isEmpty()) {
                    expression
                } else {
                    expression +
                        EditorConstants.DOUBLE_ZERO
                }

                KeypadKey.Point -> point(expression)

                is KeypadKey.Operator -> operator(expression, key.symbol)

                KeypadKey.Parenthesis -> expression + parenthesis(expression)

                KeypadKey.Backspace -> expression.dropLast(1)
            }
        return if (next.length > EditorConstants.EXPRESSION_MAX_LENGTH) expression else next
    }

    fun hasOperator(expression: String): Boolean = expression.any {
        it in EditorConstants.OPERATORS || it == EditorConstants.OPEN_PAREN || it == EditorConstants.CLOSE_PAREN
    }

    private fun lastNumber(expression: String): String = expression.takeLastWhile {
        it.isDigit() || it == EditorConstants.DECIMAL_POINT
    }

    private fun point(expression: String): String {
        val number = lastNumber(expression)
        return when {
            number.contains(EditorConstants.DECIMAL_POINT) -> expression
            number.isEmpty() -> expression + "0" + EditorConstants.DECIMAL_POINT
            else -> expression + EditorConstants.DECIMAL_POINT
        }
    }

    private fun operator(expression: String, symbol: Char): String {
        val last = expression.lastOrNull() ?: return expression
        return when {
            last in EditorConstants.OPERATORS -> expression.dropLast(1) + symbol
            last == EditorConstants.OPEN_PAREN && symbol != EditorConstants.MINUS -> expression
            last == EditorConstants.DECIMAL_POINT -> expression.dropLast(1) + symbol
            else -> expression + symbol
        }
    }

    private fun parenthesis(expression: String): Char {
        val open = expression.count { it == EditorConstants.OPEN_PAREN }
        val close = expression.count { it == EditorConstants.CLOSE_PAREN }
        val last = expression.lastOrNull()
        val closes = open > close && last != null && (last.isDigit() || last == EditorConstants.CLOSE_PAREN)
        return if (closes) EditorConstants.CLOSE_PAREN else EditorConstants.OPEN_PAREN
    }
}
