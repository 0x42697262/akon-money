package com.wineff.akonmoney.ui.feature.sync.common

import androidx.compose.foundation.text.input.OutputTransformation

private const val ZERO_WIDTH_SPACE = "\u200B"
private const val GROUP_SEPARATOR = '-'

val KeyGroupBreaks = OutputTransformation {
    for (index in length - 1 downTo 0) {
        if (asCharSequence()[index] == GROUP_SEPARATOR) replace(index + 1, index + 1, ZERO_WIDTH_SPACE)
    }
}
