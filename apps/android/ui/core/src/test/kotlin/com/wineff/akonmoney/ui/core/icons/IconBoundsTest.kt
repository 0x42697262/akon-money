package com.wineff.akonmoney.ui.core.icons

import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathNode
import androidx.compose.ui.graphics.vector.VectorGroup
import androidx.compose.ui.graphics.vector.VectorPath
import kotlin.test.Test
import kotlin.test.assertTrue

class IconBoundsTest {
    private data class Point(val x: Float, val y: Float)

    private class Walker(private val offsetX: Float, private val offsetY: Float) {
        val points = mutableListOf<Point>()
        private var x = 0f
        private var y = 0f
        private var startX = 0f
        private var startY = 0f

        private fun add(px: Float, py: Float) {
            points += Point(px + offsetX, py + offsetY)
        }

        private fun moveTo(px: Float, py: Float) {
            x = px
            y = py
            startX = px
            startY = py
            add(px, py)
        }

        private fun lineTo(px: Float, py: Float) {
            x = px
            y = py
            add(px, py)
        }

        fun walk(node: PathNode) {
            when (node) {
                is PathNode.Close -> {
                    x = startX
                    y = startY
                }

                is PathNode.MoveTo -> moveTo(node.x, node.y)

                is PathNode.RelativeMoveTo -> moveTo(x + node.dx, y + node.dy)

                is PathNode.LineTo -> lineTo(node.x, node.y)

                is PathNode.RelativeLineTo -> lineTo(x + node.dx, y + node.dy)

                is PathNode.HorizontalTo -> lineTo(node.x, y)

                is PathNode.RelativeHorizontalTo -> lineTo(x + node.dx, y)

                is PathNode.VerticalTo -> lineTo(x, node.y)

                is PathNode.RelativeVerticalTo -> lineTo(x, y + node.dy)

                is PathNode.CurveTo -> {
                    add(node.x1, node.y1)
                    add(node.x2, node.y2)
                    lineTo(node.x3, node.y3)
                }

                is PathNode.RelativeCurveTo -> {
                    add(x + node.dx1, y + node.dy1)
                    add(x + node.dx2, y + node.dy2)
                    lineTo(x + node.dx3, y + node.dy3)
                }

                is PathNode.ReflectiveCurveTo -> {
                    add(node.x1, node.y1)
                    lineTo(node.x2, node.y2)
                }

                is PathNode.RelativeReflectiveCurveTo -> {
                    add(x + node.dx1, y + node.dy1)
                    lineTo(x + node.dx2, y + node.dy2)
                }

                is PathNode.QuadTo -> {
                    add(node.x1, node.y1)
                    lineTo(node.x2, node.y2)
                }

                is PathNode.RelativeQuadTo -> {
                    add(x + node.dx1, y + node.dy1)
                    lineTo(x + node.dx2, y + node.dy2)
                }

                is PathNode.ReflectiveQuadTo -> lineTo(node.x, node.y)

                is PathNode.RelativeReflectiveQuadTo -> lineTo(x + node.dx, y + node.dy)

                is PathNode.ArcTo -> lineTo(node.arcStartX, node.arcStartY)

                is PathNode.RelativeArcTo -> lineTo(x + node.arcStartDx, y + node.arcStartDy)
            }
        }
    }

    private fun collect(group: VectorGroup, offsetX: Float, offsetY: Float, out: MutableList<Point>) {
        val groupX = offsetX + group.translationX
        val groupY = offsetY + group.translationY
        group.forEach { child ->
            when (child) {
                is VectorGroup -> collect(child, groupX, groupY, out)

                is VectorPath -> {
                    val walker = Walker(groupX, groupY)
                    child.pathData.forEach(walker::walk)
                    out += walker.points
                }
            }
        }
    }

    private fun vectorsOf(holder: Any): List<ImageVector> = holder.javaClass.methods
        .filter { it.parameterCount == 0 && it.returnType == ImageVector::class.java }
        .map { it.invoke(holder) as ImageVector }

    private val allIcons: List<ImageVector> =
        listOf(AkonIcons, DataIcons, InsightIcons, SettingsIcons).flatMap(::vectorsOf)

    @Test
    fun `every icon set is discovered`() {
        assertTrue(allIcons.any { it.name == "Insights" })
        assertTrue(allIcons.any { it.name == "Backup" })
        assertTrue(allIcons.any { it.name == "TrendingUp" })
        assertTrue(allIcons.any { it.name == "Tune" })
    }

    @Test
    fun `every icon path lies inside its viewport`() {
        val outside = allIcons.mapNotNull { icon ->
            val points = mutableListOf<Point>()
            collect(icon.root, 0f, 0f, points)
            val stray = points.firstOrNull { point ->
                point.x !in 0f..icon.viewportWidth || point.y !in 0f..icon.viewportHeight
            }
            stray?.let { "${icon.name} has $it outside ${icon.viewportWidth}x${icon.viewportHeight}" }
        }
        assertTrue(outside.isEmpty(), outside.joinToString("\n"))
    }

    @Test
    fun `every icon draws something visible`() {
        val empty = allIcons.filter { icon ->
            val points = mutableListOf<Point>()
            collect(icon.root, 0f, 0f, points)
            points.distinct().size <= 2
        }
        assertTrue(empty.isEmpty(), empty.joinToString { it.name })
    }
}
