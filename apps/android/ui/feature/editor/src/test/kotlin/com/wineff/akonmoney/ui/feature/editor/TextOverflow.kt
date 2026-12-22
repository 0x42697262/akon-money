package com.wineff.akonmoney.ui.feature.editor

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.text.TextLayoutResult

fun SemanticsNodeInteraction.textOverflows(): Boolean {
    val results = mutableListOf<TextLayoutResult>()
    val action = fetchSemanticsNode().config.getOrNull(SemanticsActions.GetTextLayoutResult)
    action?.action?.invoke(results)
    return results.any { it.didOverflowHeight || it.multiParagraph.didExceedMaxLines || it.lineCount > 1 }
}
