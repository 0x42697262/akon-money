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

class NotchedBarShape(private val notchRadius: Dp, private val centerAboveEdge: Dp) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val radius = with(density) { notchRadius.toPx() }
        val above = with(density) { centerAboveEdge.toPx() }
        if (radius <= above) return Outline.Rectangle(Rect(Offset.Zero, size))
        val bar = Path().apply { addRect(Rect(Offset.Zero, size)) }
        val notch = Path().apply { addOval(Rect(Offset(size.width / 2, -above), radius)) }
        return Outline.Generic(Path.combine(PathOperation.Difference, bar, notch))
    }

    override fun equals(other: Any?): Boolean =
        other is NotchedBarShape && other.notchRadius == notchRadius && other.centerAboveEdge == centerAboveEdge

    override fun hashCode(): Int = notchRadius.hashCode() * HASH_PRIME + centerAboveEdge.hashCode()

    private companion object {
        const val HASH_PRIME = 31
    }
}
