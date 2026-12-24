package com.wineff.akonmoney.ui.feature.insights.scenarios

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation

private const val GROUP = 3
private const val SEPARATOR = ','
private const val DECIMAL = '.'

internal object GroupedDigits : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {
        val raw = text.text
        if (raw.contains(SEPARATOR)) return TransformedText(text, OffsetMapping.Identity)
        val out = StringBuilder()
        val toOut = IntArray(raw.length + 1)
        val runs = digitRuns(raw)
        raw.forEachIndexed { index, character ->
            toOut[index] = out.length
            val run = runs.firstOrNull { index in it }
            if (run != null && index != run.first && (run.last + 1 - index) % GROUP == 0) out.append(SEPARATOR)
            toOut[index] = out.length
            out.append(character)
        }
        toOut[raw.length] = out.length
        val toRaw = IntArray(out.length + 1)
        var source = 0
        for (target in 0..out.length) {
            while (source < raw.length && toOut[source] < target) source++
            toRaw[target] = source
        }
        val mapping =
            object : OffsetMapping {
                override fun originalToTransformed(offset: Int): Int = toOut[offset.coerceIn(0, raw.length)]

                override fun transformedToOriginal(offset: Int): Int = toRaw[offset.coerceIn(0, out.length)]
            }
        return TransformedText(AnnotatedString(out.toString()), mapping)
    }

    private fun digitRuns(raw: String): List<IntRange> {
        val runs = mutableListOf<IntRange>()
        var start = -1
        raw.forEachIndexed { index, character ->
            val digit = character.isDigit()
            if (digit && start < 0) start = index
            if (!digit && start >= 0) {
                runs += start until index
                start = -1
            }
        }
        if (start >= 0) runs += start until raw.length
        return runs.filterNot { run -> run.first > 0 && raw[run.first - 1] == DECIMAL }
    }
}
