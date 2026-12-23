package com.wineff.akonmoney.domain.error

private val camelBoundary = Regex("([a-z0-9])([A-Z])")
private const val PARAMS_START = '('

fun ErrorCode.logName(): String = toString().substringBefore(PARAMS_START).replace(camelBoundary, "$1_$2").lowercase()
