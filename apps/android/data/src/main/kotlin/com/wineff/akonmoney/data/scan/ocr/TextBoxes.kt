package com.wineff.akonmoney.data.scan.ocr

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

internal data class DetectorSettings(
    val limitSide: Int = 960,
    val thresh: Float = 0.3f,
    val boxThresh: Float = 0.5f,
    val unclipRatio: Double = 1.6,
    val maxCandidates: Int = 1000,
    val minSize: Double = 3.0,
)

internal class TextBoxes(private val settings: DetectorSettings = DetectorSettings()) {
    fun detectorSize(width: Int, height: Int): Pair<Int, Int> {
        val shortSide = minOf(width, height)
        val ratio = if (shortSide < settings.limitSide) settings.limitSide.toDouble() / shortSide else 1.0
        val targetWidth = (roundToMultiple(width * ratio)).coerceAtLeast(STRIDE)
        val targetHeight = (roundToMultiple(height * ratio)).coerceAtLeast(STRIDE)
        return targetWidth to targetHeight
    }

    fun boxes(probability: FloatArray, mapWidth: Int, mapHeight: Int, destWidth: Int, destHeight: Int): List<Quad> {
        val mask = dilated(probability, mapWidth, mapHeight)
        val found = mutableListOf<Quad>()
        for (component in Components.of(mask, mapWidth, mapHeight).take(settings.maxCandidates)) {
            val rect = MinAreaRect.of(component) ?: continue
            if (rect.shortSide < settings.minSize) continue
            val score = meanInside(probability, mapWidth, mapHeight, rect.corners())
            if (score < settings.boxThresh) continue
            val grown = rect.expandedBy(rect.area * settings.unclipRatio / rect.perimeter)
            if (grown.shortSide < settings.minSize + 2) continue
            val scaled =
                grown.corners().map { corner ->
                    Point(
                        (corner.x / mapWidth * destWidth).roundToInt().coerceIn(0, destWidth).toDouble(),
                        (corner.y / mapHeight * destHeight).roundToInt().coerceIn(0, destHeight).toDouble(),
                    )
                }
            val ordered = orderedClockwise(scaled).map { clipped(it, destWidth, destHeight) }
            val quad = Quad(ordered)
            if (ordered[0].distanceTo(ordered[1]).toInt() <= MIN_SIDE ||
                ordered[0].distanceTo(ordered[3]).toInt() <= MIN_SIDE
            ) {
                continue
            }
            found += quad
        }
        return readingOrder(found)
    }

    private fun dilated(probability: FloatArray, width: Int, height: Int): BooleanArray {
        val binary = BooleanArray(probability.size) { probability[it] > settings.thresh }
        val out = BooleanArray(binary.size)
        for (y in 0 until height) {
            for (x in 0 until width) {
                out[y * width + x] =
                    binary[y * width + x] ||
                    (x > 0 && binary[y * width + x - 1]) ||
                    (y > 0 && binary[(y - 1) * width + x]) ||
                    (x > 0 && y > 0 && binary[(y - 1) * width + x - 1])
            }
        }
        return out
    }

    private fun meanInside(probability: FloatArray, width: Int, height: Int, corners: List<Point>): Double {
        val truncated = corners.map { Point(it.x.toInt().toDouble(), it.y.toInt().toDouble()) }
        val left = floor(corners.minOf { it.x }).toInt().coerceIn(0, width - 1)
        val right = ceil(corners.maxOf { it.x }).toInt().coerceIn(0, width - 1)
        val top = floor(corners.minOf { it.y }).toInt().coerceIn(0, height - 1)
        val bottom = ceil(corners.maxOf { it.y }).toInt().coerceIn(0, height - 1)
        var sum = 0.0
        var count = 0
        for (y in top..bottom) {
            for (x in left..right) {
                if (Polygon.contains(truncated, x.toDouble(), y.toDouble())) {
                    sum += probability[y * width + x]
                    count++
                }
            }
        }
        return if (count == 0) 0.0 else sum / count
    }

    private fun roundToMultiple(value: Double): Int = (value.toInt() / STRIDE.toDouble()).roundToInt() * STRIDE

    private fun clipped(point: Point, width: Int, height: Int): Point = Point(
        point.x.coerceIn(0.0, (width - 1).toDouble()).toInt().toDouble(),
        point.y.coerceIn(0.0, (height - 1).toDouble()).toInt().toDouble(),
    )

    companion object {
        const val STRIDE = 32
        private const val MIN_SIDE = 3
        private const val LINE_GAP = 10.0

        fun orderedClockwise(points: List<Point>): List<Point> {
            val byX = points.sortedBy { it.x }
            val (topLeft, bottomLeft) = byX.take(2).sortedBy { it.y }
            val (topRight, bottomRight) = byX.drop(2).sortedBy { it.y }
            return listOf(topLeft, topRight, bottomRight, bottomLeft)
        }

        fun readingOrder(quads: List<Quad>): List<Quad> {
            val byY = quads.sortedBy { it.corners[0].y }
            var line = 0
            val lines = IntArray(byY.size)
            for (index in 1 until byY.size) {
                if (byY[index].corners[0].y - byY[index - 1].corners[0].y >= LINE_GAP) line++
                lines[index] = line
            }
            return byY.indices.sortedWith(compareBy({ lines[it] }, { byY[it].corners[0].x })).map { byY[it] }
        }
    }
}

internal data class Quad(val corners: List<Point>)

internal object Polygon {
    private const val EDGE = 1e-6

    fun contains(polygon: List<Point>, x: Double, y: Double): Boolean {
        var inside = false
        var previous = polygon.last()
        for (current in polygon) {
            if (onSegment(previous, current, x, y)) return true
            val crosses = (current.y > y) != (previous.y > y)
            if (crosses && x < (previous.x - current.x) * (y - current.y) / (previous.y - current.y) + current.x) {
                inside = !inside
            }
            previous = current
        }
        return inside
    }

    private fun onSegment(start: Point, end: Point, x: Double, y: Double): Boolean {
        val cross = (end.x - start.x) * (y - start.y) - (end.y - start.y) * (x - start.x)
        if (Math.abs(cross) > EDGE * maxOf(1.0, start.distanceTo(end))) return false
        return x in minOf(start.x, end.x) - EDGE..maxOf(start.x, end.x) + EDGE &&
            y in minOf(start.y, end.y) - EDGE..maxOf(start.y, end.y) + EDGE
    }
}

internal object Components {
    fun of(mask: BooleanArray, width: Int, height: Int): Sequence<List<Point>> = sequence {
        val seen = BooleanArray(mask.size)
        val stack = IntArray(mask.size)
        for (start in mask.indices) {
            if (!mask[start] || seen[start]) continue
            val boundary = mutableListOf<Point>()
            var size = 0
            stack[size++] = start
            seen[start] = true
            while (size > 0) {
                val index = stack[--size]
                val x = index % width
                val y = index / width
                if (isBoundary(mask, width, height, x, y)) boundary += Point(x.toDouble(), y.toDouble())
                for ((nx, ny) in neighbors(x, y)) {
                    if (nx !in 0 until width || ny !in 0 until height) continue
                    val next = ny * width + nx
                    if (mask[next] && !seen[next]) {
                        seen[next] = true
                        stack[size++] = next
                    }
                }
            }
            yield(boundary)
        }
    }

    private fun neighbors(x: Int, y: Int): List<Pair<Int, Int>> = listOf(
        x - 1 to y - 1,
        x to y - 1,
        x + 1 to y - 1,
        x - 1 to y,
        x + 1 to y,
        x - 1 to y + 1,
        x to y + 1,
        x + 1 to y + 1,
    )

    private fun isBoundary(mask: BooleanArray, width: Int, height: Int, x: Int, y: Int): Boolean =
        x == 0 || y == 0 || x == width - 1 || y == height - 1 ||
            !mask[y * width + x - 1] || !mask[y * width + x + 1] ||
            !mask[(y - 1) * width + x] || !mask[(y + 1) * width + x]
}

internal data class RotatedRect(val center: Point, val width: Double, val height: Double, val axis: Point) {
    val shortSide: Double get() = minOf(width, height)
    val area: Double get() = width * height
    val perimeter: Double get() = 2 * (width + height)

    fun expandedBy(distance: Double): RotatedRect = copy(width = width + 2 * distance, height = height + 2 * distance)

    fun corners(): List<Point> {
        val normal = Point(-axis.y, axis.x)
        val halfWidth = width / 2
        val halfHeight = height / 2
        val raw =
            listOf(-1.0 to -1.0, 1.0 to -1.0, 1.0 to 1.0, -1.0 to 1.0).map { (along, across) ->
                Point(
                    center.x + axis.x * halfWidth * along + normal.x * halfHeight * across,
                    center.y + axis.y * halfWidth * along + normal.y * halfHeight * across,
                )
            }
        return miniBoxOrder(raw)
    }

    private fun miniBoxOrder(points: List<Point>): List<Point> {
        val sorted = points.sortedBy { it.x }
        val (first, fourth) = if (sorted[1].y > sorted[0].y) sorted[0] to sorted[1] else sorted[1] to sorted[0]
        val (second, third) = if (sorted[3].y > sorted[2].y) sorted[2] to sorted[3] else sorted[3] to sorted[2]
        return listOf(first, second, third, fourth)
    }
}

internal object MinAreaRect {
    fun of(points: List<Point>): RotatedRect? {
        val hull = convexHull(points)
        if (hull.isEmpty()) return null
        if (hull.size < 3) return degenerate(hull)
        var best: RotatedRect? = null
        for (index in hull.indices) {
            val start = hull[index]
            val end = hull[(index + 1) % hull.size]
            val length = start.distanceTo(end)
            if (length == 0.0) continue
            val axis = Point((end.x - start.x) / length, (end.y - start.y) / length)
            val candidate = enclosing(hull, axis)
            if (best == null || candidate.area < best.area) best = candidate
        }
        return best
    }

    private fun enclosing(hull: List<Point>, axis: Point): RotatedRect {
        val normal = Point(-axis.y, axis.x)
        val along = hull.map { it.x * axis.x + it.y * axis.y }
        val across = hull.map { it.x * normal.x + it.y * normal.y }
        val midAlong = (along.min() + along.max()) / 2
        val midAcross = (across.min() + across.max()) / 2
        val center =
            Point(axis.x * midAlong + normal.x * midAcross, axis.y * midAlong + normal.y * midAcross)
        return RotatedRect(center, along.max() - along.min(), across.max() - across.min(), axis)
    }

    private fun degenerate(hull: List<Point>): RotatedRect {
        val start = hull.first()
        val end = hull.last()
        val length = start.distanceTo(end)
        val axis = if (length == 0.0) Point(1.0, 0.0) else Point((end.x - start.x) / length, (end.y - start.y) / length)
        val center = Point((start.x + end.x) / 2, (start.y + end.y) / 2)
        return RotatedRect(center, length, 0.0, axis)
    }

    fun convexHull(points: List<Point>): List<Point> {
        val sorted = points.distinct().sortedWith(compareBy({ it.x }, { it.y }))
        if (sorted.size < 3) return sorted
        val lower = mutableListOf<Point>()
        for (point in sorted) {
            while (lower.size >= 2 &&
                cross(lower[lower.size - 2], lower.last(), point) <= 0
            ) {
                lower.removeAt(lower.lastIndex)
            }
            lower += point
        }
        val upper = mutableListOf<Point>()
        for (point in sorted.asReversed()) {
            while (upper.size >= 2 &&
                cross(upper[upper.size - 2], upper.last(), point) <= 0
            ) {
                upper.removeAt(upper.lastIndex)
            }
            upper += point
        }
        return lower.dropLast(1) + upper.dropLast(1)
    }

    private fun cross(origin: Point, first: Point, second: Point): Double =
        (first.x - origin.x) * (second.y - origin.y) - (first.y - origin.y) * (second.x - origin.x)
}
