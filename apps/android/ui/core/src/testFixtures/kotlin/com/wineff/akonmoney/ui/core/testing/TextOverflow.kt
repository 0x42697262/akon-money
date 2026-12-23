package com.wineff.akonmoney.ui.core.testing

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.text.TextLayoutResult

fun SemanticsNodeInteraction.textOverflows(singleLine: Boolean): Boolean {
    val results = mutableListOf<TextLayoutResult>()
    val action = fetchSemanticsNode().config.getOrNull(SemanticsActions.GetTextLayoutResult)
    action?.action?.invoke(results)
    return results.any { result ->
        result.didOverflowHeight || result.multiParagraph.didExceedMaxLines || (singleLine && result.lineCount > 1)
    }
}
