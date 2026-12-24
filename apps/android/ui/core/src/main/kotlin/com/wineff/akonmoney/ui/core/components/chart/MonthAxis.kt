package com.wineff.akonmoney.ui.core.components.chart

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import com.wineff.akonmoney.ui.core.util.currentLocale
import java.time.YearMonth
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.roundToInt

private val LabelGap = 4.dp
private const val HALF = 0.5f

fun monthAxisLabels(
    months: List<YearMonth>,
    locale: Locale,
    slotWidth: Float,
    widthOf: (String) -> Float,
): List<String?> {
    val full = months.map { it.month.getDisplayName(TextStyle.FULL, locale) }
    return if (slotWidth > 0f && full.all { widthOf(it) <= slotWidth }) {
        full
    } else {
        thinnedShortLabels(months, locale, slotWidth, widthOf)
    }
}

private fun thinnedShortLabels(
    months: List<YearMonth>,
    locale: Locale,
    slotWidth: Float,
    widthOf: (String) -> Float,
): List<String?> {
    val short = months.map { monthAxisLabel(it, locale) }
    val widest = short.maxOfOrNull(widthOf) ?: 0f
    val newest = months.lastIndex
    val stride =
        if (slotWidth > 0f) ceil(widest / slotWidth).toInt().coerceIn(1, months.size.coerceAtLeast(1)) else months.size
    return short.mapIndexed { index, text -> text.takeIf { (newest - index) % stride == 0 } }
}

@Composable
fun MonthAxis(
    months: List<YearMonth>,
    modifier: Modifier = Modifier,
    color: (YearMonth) -> Color = { Color.Unspecified },
) {
    val style = MaterialTheme.typography.labelSmall
    val measurer = rememberTextMeasurer()
    val locale = currentLocale()
    val density = LocalDensity.current
    val fallback = MaterialTheme.colorScheme.onSurfaceVariant
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val gap = with(density) { LabelGap.toPx() }
        val slot = with(density) { maxWidth.toPx() } / months.size.coerceAtLeast(1)
        val labels =
            remember(months, locale, slot, style) {
                monthAxisLabels(months, locale, slot - gap) { measurer.measure(it, style).size.width.toFloat() }
            }
        val shown = labels.withIndex().filter { it.value != null }
        Layout(
            modifier = Modifier.fillMaxWidth(),
            content = {
                shown.forEach { (index, text) ->
                    val month = months[index]
                    Text(
                        text = text.orEmpty(),
                        style = style,
                        color = color(month).takeUnless { it == Color.Unspecified } ?: fallback,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            },
        ) { measurables, constraints ->
            val width = constraints.maxWidth
            val placeables = measurables.map { it.measure(Constraints()) }
            val lefts =
                placeables.mapIndexed { order, placeable ->
                    val center = (shown[order].index + HALF) * slot
                    (center - placeable.width / 2f).coerceIn(0f, (width - placeable.width).coerceAtLeast(0).toFloat())
                }
            val kept = mutableListOf<Int>()
            var limit = Float.MAX_VALUE
            for (order in placeables.indices.reversed()) {
                val right = lefts[order] + placeables[order].width
                if (right + gap <= limit || kept.isEmpty()) {
                    kept += order
                    limit = lefts[order]
                }
            }
            val height = placeables.maxOfOrNull { it.height } ?: 0
            layout(width, height) {
                kept.forEach { order -> placeables[order].placeRelative(lefts[order].roundToInt(), 0) }
            }
        }
    }
}
