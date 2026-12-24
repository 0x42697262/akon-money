package com.wineff.akonmoney.ui.feature.insights.scenarios

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.layout.Layout

@Composable
internal fun SideOrStack(nameShare: Float, name: @Composable () -> Unit, amount: @Composable () -> Unit) {
    Layout(content = {
        Box { name() }
        Box { amount() }
    }) { measurables, constraints ->
        val (nameMeasurable, amountMeasurable) = measurables
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val end = amountMeasurable.measure(loose)
        val share = (constraints.maxWidth * nameShare).toInt()
        val nameNeeds = minOf(nameMeasurable.maxIntrinsicWidth(constraints.maxHeight), share)
        if (end.width + nameNeeds <= constraints.maxWidth) {
            val room = constraints.maxWidth - end.width
            val start = nameMeasurable.measure(loose.copy(minWidth = room, maxWidth = room))
            val height = maxOf(start.height, end.height)
            layout(constraints.maxWidth, height) {
                start.placeRelative(0, (height - start.height) / 2)
                end.placeRelative(room, (height - end.height) / 2)
            }
        } else {
            val start = nameMeasurable.measure(loose)
            layout(constraints.maxWidth, start.height + end.height) {
                start.placeRelative(0, 0)
                end.placeRelative(constraints.maxWidth - end.width, start.height)
            }
        }
    }
}
