package com.wineff.akonmoney.ui.core.components.addbutton

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

class NotchedBarShape(
    private val notchRadius: Dp,
    private val centerAboveEdge: Dp,
    private val insetLeft: Dp = 0.dp,
    private val insetRight: Dp = 0.dp,
) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val radius = with(density) { notchRadius.toPx() }
        val above = with(density) { centerAboveEdge.toPx() }
        val left = with(density) { insetLeft.toPx() }
        val right = with(density) { insetRight.toPx() }
        if (radius <= above) return Outline.Rectangle(Rect(Offset.Zero, size))
        val bar = Path().apply { addRect(Rect(Offset.Zero, size)) }
        val notch = Path().apply { addOval(Rect(Offset(left + (size.width - left - right) / 2, -above), radius)) }
        return Outline.Generic(Path.combine(PathOperation.Difference, bar, notch))
    }

    override fun equals(other: Any?): Boolean = other is NotchedBarShape &&
        other.notchRadius == notchRadius &&
        other.centerAboveEdge == centerAboveEdge &&
        other.insetLeft == insetLeft &&
        other.insetRight == insetRight

    override fun hashCode(): Int = listOf(notchRadius, centerAboveEdge, insetLeft, insetRight).fold(0) { hash, value ->
        hash * HASH_PRIME + value.hashCode()
    }

    private companion object {
        const val HASH_PRIME = 31
    }
}
