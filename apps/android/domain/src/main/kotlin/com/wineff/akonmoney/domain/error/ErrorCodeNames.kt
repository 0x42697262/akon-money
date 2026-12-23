package com.wineff.akonmoney.domain.error

private val camelBoundary = Regex("([a-z0-9])([A-Z])")
private const val PARAMS_START = '('
private const val SNAKE_BOUNDARY = "$1_$2"

fun ErrorCode.logName(): String =
    toString().substringBefore(PARAMS_START).replace(camelBoundary, SNAKE_BOUNDARY).lowercase()
