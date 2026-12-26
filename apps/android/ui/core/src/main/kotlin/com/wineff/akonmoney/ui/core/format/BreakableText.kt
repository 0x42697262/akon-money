package com.wineff.akonmoney.ui.core.format

private const val ZERO_WIDTH_SPACE = "\u200B"
private val BREAK_AFTER = Regex("(?<=[-.])(?=.)")

fun breakableFileName(name: String): String = name.replace(BREAK_AFTER, ZERO_WIDTH_SPACE)
