package com.wineff.akonmoney.data.scan.ocr

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.ceil
import kotlin.math.exp

internal data class Recognized(val text: String, val score: Double)

internal class CtcDecoder(dictionary: List<String>) {
    private val characters: List<String> = listOf(BLANK) + dictionary + SPACE

    val size: Int get() = characters.size

    fun decode(indices: IntArray, probabilities: FloatArray): Recognized {
        val text = StringBuilder()
        var sum = 0.0
        var kept = 0
        for (step in indices.indices) {
            val index = indices[step]
            if (index == 0 || (step > 0 && indices[step - 1] == index)) continue
            text.append(characters.getOrElse(index) { "" })
            sum += probabilities[step]
            kept++
        }
        return Recognized(text.toString(), if (kept == 0) 0.0 else sum / kept)
    }

    private companion object {
        const val BLANK = ""
        const val SPACE = " "
    }
}

internal object TextCrops {
    private const val TALL_RATIO = 1.5

    fun crop(image: RgbImage, quad: Quad): RgbImage {
        val width = QuadSides.width(quad.corners).toInt().coerceAtLeast(1)
        val height = QuadSides.height(quad.corners).toInt().coerceAtLeast(1)
        val warped = image.warped(quad.corners, width, height)
        return if (height.toDouble() / width >= TALL_RATIO) warped.rotatedQuarterTurns(-1) else warped
    }
}

internal object Tensors {
    const val REC_HEIGHT = 48
    const val REC_WIDTH = 320
    const val CLS_WIDTH = 160
    const val CLS_HEIGHT = 80
    private const val SCALE = 1f / 255f
    private const val HALF = 0.5f
    private val IMAGENET_MEAN = floatArrayOf(0.485f, 0.456f, 0.406f)
    private val IMAGENET_STD = floatArrayOf(0.229f, 0.224f, 0.225f)
    private val BGR_SHIFTS = intArrayOf(RgbImage.BLUE_SHIFT, RgbImage.GREEN_SHIFT, RgbImage.RED_SHIFT)

    fun detector(image: RgbImage): FloatBuffer {
        val plane = image.width * image.height
        val buffer =
            ByteBuffer.allocateDirect(
                plane * CHANNELS * Float.SIZE_BYTES,
            ).order(ByteOrder.nativeOrder()).asFloatBuffer()
        for (channel in 0 until CHANNELS) {
            for (index in 0 until plane) {
                val value = (image.pixels[index] ushr BGR_SHIFTS[channel] and RgbImage.BYTE_MASK) * SCALE
                buffer.put(channel * plane + index, (value - IMAGENET_MEAN[channel]) / IMAGENET_STD[channel])
            }
        }
        return buffer
    }

    fun classifier(images: List<RgbImage>): FloatArray {
        val plane = CLS_WIDTH * CLS_HEIGHT * CHANNELS
        val out = FloatArray(plane * images.size)
        images.forEachIndexed { index, image ->
            planes(image.resized(CLS_WIDTH, CLS_HEIGHT), IMAGENET_MEAN, IMAGENET_STD).copyInto(out, index * plane)
        }
        return out
    }

    fun recognizerWidth(images: List<RgbImage>): Int {
        val ratio = images.maxOf { it.width.toDouble() / it.height }.coerceAtLeast(REC_WIDTH.toDouble() / REC_HEIGHT)
        return (REC_HEIGHT * ratio).toInt()
    }

    fun recognizer(images: List<RgbImage>, width: Int): FloatArray {
        val plane = REC_HEIGHT * width
        val out = FloatArray(plane * CHANNELS * images.size)
        images.forEachIndexed { index, image ->
            val ratio = image.width.toDouble() / image.height
            val resizedWidth = ceil(REC_HEIGHT * ratio).toInt().coerceIn(1, width)
            val resized = image.resized(resizedWidth, REC_HEIGHT)
            val base = index * plane * CHANNELS
            for (channel in 0 until CHANNELS) {
                for (y in 0 until REC_HEIGHT) {
                    for (x in 0 until resizedWidth) {
                        val value = resized.channel(x, y, BGR_SHIFTS[channel]) * SCALE
                        out[base + channel * plane + y * width + x] = (value - HALF) / HALF
                    }
                }
            }
        }
        return out
    }

    private fun planes(image: RgbImage, mean: FloatArray, std: FloatArray): FloatArray {
        val plane = image.width * image.height
        val out = FloatArray(plane * CHANNELS)
        for (index in 0 until plane) {
            val pixel = image.pixels[index]
            for (channel in 0 until CHANNELS) {
                val value = (pixel ushr BGR_SHIFTS[channel] and RgbImage.BYTE_MASK) * SCALE
                out[channel * plane + index] = (value - mean[channel]) / std[channel]
            }
        }
        return out
    }

    fun softmaxed(scores: FloatArray): FloatArray {
        val sum = scores.sum()
        if (scores.all { it in 0f..1f } && Math.abs(sum - 1f) < SOFTMAX_TOLERANCE) return scores
        val max = scores.max()
        val exps = scores.map { exp((it - max).toDouble()) }
        val total = exps.sum()
        return FloatArray(scores.size) { (exps[it] / total).toFloat() }
    }

    const val CHANNELS = 3
    private const val SOFTMAX_TOLERANCE = 1e-3f
}
