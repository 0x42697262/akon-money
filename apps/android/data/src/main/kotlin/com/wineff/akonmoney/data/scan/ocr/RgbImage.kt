package com.wineff.akonmoney.data.scan.ocr

import kotlin.math.floor

internal class RgbImage(val width: Int, val height: Int, val pixels: IntArray) {
    init {
        require(width > 0 && height > 0 && pixels.size == width * height)
    }

    fun channel(x: Int, y: Int, shift: Int): Int = (pixels[y * width + x] ushr shift) and BYTE_MASK

    fun resized(targetWidth: Int, targetHeight: Int): RgbImage {
        if (targetWidth == width && targetHeight == height) return this
        val out = IntArray(targetWidth * targetHeight)
        val scaleX = width.toDouble() / targetWidth
        val scaleY = height.toDouble() / targetHeight
        for (y in 0 until targetHeight) {
            val sourceY = ((y + HALF) * scaleY - HALF).coerceIn(0.0, (height - 1).toDouble())
            for (x in 0 until targetWidth) {
                val sourceX = ((x + HALF) * scaleX - HALF).coerceIn(0.0, (width - 1).toDouble())
                out[y * targetWidth + x] = sample(sourceX, sourceY)
            }
        }
        return RgbImage(targetWidth, targetHeight, out)
    }

    fun rotatedQuarterTurns(turns: Int): RgbImage {
        val normalized = Math.floorMod(turns, QUARTERS)
        if (normalized == 0) return this
        val turned =
            if (normalized % 2 == 0) {
                RgbImage(width, height, IntArray(pixels.size))
            } else {
                RgbImage(height, width, IntArray(pixels.size))
            }
        for (y in 0 until height) {
            for (x in 0 until width) {
                val target =
                    when (normalized) {
                        1 -> x * turned.width + (height - 1 - y)
                        2 -> (height - 1 - y) * width + (width - 1 - x)
                        else -> (width - 1 - x) * turned.width + y
                    }
                turned.pixels[target] = pixels[y * width + x]
            }
        }
        return turned
    }

    fun warped(corners: List<Point>, targetWidth: Int, targetHeight: Int): RgbImage {
        val target =
            listOf(
                Point(0.0, 0.0),
                Point(targetWidth.toDouble(), 0.0),
                Point(targetWidth.toDouble(), targetHeight.toDouble()),
                Point(0.0, targetHeight.toDouble()),
            )
        val inverse = Homography.between(target, corners)
        val out = IntArray(targetWidth * targetHeight)
        for (y in 0 until targetHeight) {
            for (x in 0 until targetWidth) {
                val source = inverse.map(x.toDouble(), y.toDouble())
                out[y * targetWidth + x] =
                    sample(
                        source.x.coerceIn(0.0, (width - 1).toDouble()),
                        source.y.coerceIn(0.0, (height - 1).toDouble()),
                    )
            }
        }
        return RgbImage(targetWidth, targetHeight, out)
    }

    private fun sample(x: Double, y: Double): Int {
        val left = floor(x).toInt().coerceIn(0, width - 1)
        val top = floor(y).toInt().coerceIn(0, height - 1)
        val right = (left + 1).coerceAtMost(width - 1)
        val bottom = (top + 1).coerceAtMost(height - 1)
        val fx = x - left
        val fy = y - top
        val topLeft = pixels[top * width + left]
        val topRight = pixels[top * width + right]
        val bottomLeft = pixels[bottom * width + left]
        val bottomRight = pixels[bottom * width + right]
        var result = OPAQUE
        for (shift in CHANNEL_SHIFTS) {
            val upper = lerp(topLeft ushr shift and BYTE_MASK, topRight ushr shift and BYTE_MASK, fx)
            val lower = lerp(bottomLeft ushr shift and BYTE_MASK, bottomRight ushr shift and BYTE_MASK, fx)
            val value = (upper + (lower - upper) * fy + HALF).toInt().coerceIn(0, BYTE_MASK)
            result = result or (value shl shift)
        }
        return result
    }

    private fun lerp(from: Int, to: Int, fraction: Double): Double = from + (to - from) * fraction

    companion object {
        const val RED_SHIFT = 16
        const val GREEN_SHIFT = 8
        const val BLUE_SHIFT = 0
        const val BYTE_MASK = 0xFF
        private const val HALF = 0.5
        private const val QUARTERS = 4
        private const val OPAQUE = -0x1000000
        private val CHANNEL_SHIFTS = intArrayOf(RED_SHIFT, GREEN_SHIFT, BLUE_SHIFT)
    }
}

internal data class Point(val x: Double, val y: Double) {
    fun distanceTo(other: Point): Double = Math.hypot(other.x - x, other.y - y)
}

internal class Homography private constructor(private val matrix: DoubleArray) {
    fun map(x: Double, y: Double): Point {
        val denominator = matrix[G] * x + matrix[H] * y + 1.0
        return Point(
            (matrix[A] * x + matrix[B] * y + matrix[C]) / denominator,
            (matrix[D] * x + matrix[E] * y + matrix[F]) / denominator,
        )
    }

    companion object {
        private const val A = 0
        private const val B = 1
        private const val C = 2
        private const val D = 3
        private const val E = 4
        private const val F = 5
        private const val G = 6
        private const val H = 7
        private const val UNKNOWNS = 8
        private const val SINGULAR = 1e-12

        fun between(from: List<Point>, to: List<Point>): Homography {
            require(from.size == CORNERS && to.size == CORNERS)
            val rows = Array(UNKNOWNS) { DoubleArray(UNKNOWNS + 1) }
            for (index in 0 until CORNERS) {
                val (x, y) = from[index]
                val (u, v) = to[index]
                rows[index * 2] = doubleArrayOf(x, y, 1.0, 0.0, 0.0, 0.0, -u * x, -u * y, u)
                rows[index * 2 + 1] = doubleArrayOf(0.0, 0.0, 0.0, x, y, 1.0, -v * x, -v * y, v)
            }
            return Homography(solve(rows))
        }

        private fun solve(rows: Array<DoubleArray>): DoubleArray {
            for (column in 0 until UNKNOWNS) {
                val pivot = (column until UNKNOWNS).maxBy { Math.abs(rows[it][column]) }
                require(Math.abs(rows[pivot][column]) > SINGULAR) { SINGULAR_MESSAGE }
                val swap = rows[column]
                rows[column] = rows[pivot]
                rows[pivot] = swap
                eliminate(rows, column)
            }
            return DoubleArray(UNKNOWNS) { rows[it][UNKNOWNS] / rows[it][it] }
        }

        private fun eliminate(rows: Array<DoubleArray>, column: Int) {
            for (row in 0 until UNKNOWNS) {
                if (row == column) continue
                val factor = rows[row][column] / rows[column][column]
                for (index in column..UNKNOWNS) rows[row][index] -= factor * rows[column][index]
            }
        }

        private const val SINGULAR_MESSAGE = "degenerate corners"
    }
}

internal const val CORNERS = 4
