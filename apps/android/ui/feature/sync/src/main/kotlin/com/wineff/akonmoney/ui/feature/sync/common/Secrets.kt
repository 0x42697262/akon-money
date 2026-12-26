package com.wineff.akonmoney.ui.feature.sync.common

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.delete
import androidx.compose.runtime.Stable
import androidx.compose.ui.text.intl.Locale

private const val BLANK = '\u0000'
private const val KEY_LOCALE_TAG = "en-US"

val KeyInputLocale: Locale = Locale(KEY_LOCALE_TAG)

fun TextFieldState.copyChars(): CharArray {
    val current = text
    return CharArray(current.length) { index -> current[index] }
}

fun TextFieldState.wipe() {
    val size = text.length
    if (size > 0) {
        edit {
            replace(0, length, BLANK.toString().repeat(size))
            delete(0, length)
        }
    }
    undoState.clearHistory()
}

fun TextFieldState.sameText(other: TextFieldState): Boolean = text.contentEquals(other.text)

fun TextFieldState.isEmpty(): Boolean = text.isEmpty()

internal inline fun <T> CharArray.consume(block: (CharArray) -> T): T = try {
    block(this)
} finally {
    fill(BLANK)
}

@Stable
class RecoveryKey(private val chars: CharArray) {
    fun groups(): List<String> = String(chars).split(GROUP_SEPARATOR)

    fun wipe() = chars.fill(BLANK)

    private companion object {
        const val GROUP_SEPARATOR = '-'
    }
}
