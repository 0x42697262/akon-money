package com.wineff.akonmoney.data.scan.ocr

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import com.wineff.akonmoney.domain.model.OcrLine
import com.wineff.akonmoney.domain.model.OcrPage
import com.wineff.akonmoney.domain.model.OcrPoint
import java.nio.FloatBuffer
import kotlin.math.roundToInt

internal fun interface OcrModels {
    fun bytes(name: String): ByteArray
}

internal enum class OcrVariant(val detector: String, val recognizer: String, val dictionary: String) {
    Small("det-small.onnx", "rec-small.onnx", "dict-small.txt"),
    Tiny("det-tiny.onnx", "rec-tiny.onnx", "dict-tiny.txt"),
}

internal class OcrEngine(private val models: OcrModels, private val threads: Int = DEFAULT_THREADS) {
    private val environment: OrtEnvironment by lazy { OrtEnvironment.getEnvironment() }
    private val sessions = mutableMapOf<String, OrtSession>()
    private val decoders = mutableMapOf<OcrVariant, CtcDecoder>()
    private val boxes = TextBoxes()

    @Synchronized
    fun read(image: RgbImage, variant: OcrVariant, onProgress: (Float) -> Unit): OcrPage {
        onProgress(0f)
        val quads = detect(image, variant)
        onProgress(DETECTED)
        val crops = quads.map { TextCrops.crop(image, it) }
        val upright = classify(crops)
        onProgress(CLASSIFIED)
        val texts = recognize(upright, variant) { done -> onProgress(CLASSIFIED + (1f - CLASSIFIED) * done) }
        val lines =
            quads.indices.mapNotNull { index ->
                val text = texts[index]
                if (text.text.isBlank() || text.score < TEXT_SCORE) {
                    null
                } else {
                    OcrLine(text.text, text.score, quads[index].corners.map { OcrPoint(it.x, it.y) })
                }
            }
        onProgress(1f)
        return OcrPage(image.width, image.height, lines)
    }

    @Synchronized
    fun close() {
        sessions.values.forEach { it.close() }
        sessions.clear()
    }

    private fun detect(image: RgbImage, variant: OcrVariant): List<Quad> {
        val (width, height) = boxes.detectorSize(image.width, image.height)
        val input = Tensors.detector(image.resized(width, height))
        val shape = longArrayOf(1, Tensors.CHANNELS.toLong(), height.toLong(), width.toLong())
        val map = run(session(variant.detector), input, shape) { output -> flat(output.value) }
        return boxes.boxes(map, width, height, image.width, image.height)
    }

    private fun classify(crops: List<RgbImage>): List<RgbImage> {
        if (crops.isEmpty()) return crops
        val session = session(CLASSIFIER)
        val out = crops.toMutableList()
        crops.indices.chunked(BATCH).forEach { batch ->
            val images = batch.map { crops[it] }
            val shape =
                longArrayOf(
                    images.size.toLong(),
                    Tensors.CHANNELS.toLong(),
                    Tensors.CLS_HEIGHT.toLong(),
                    Tensors.CLS_WIDTH.toLong(),
                )
            val scores = run(session, Tensors.classifier(images), shape) { output -> rows(output.value) }
            batch.forEachIndexed { position, index ->
                val probabilities = Tensors.softmaxed(scores[position])
                if (probabilities.size > 1 && probabilities[1] > probabilities[0] && probabilities[1] > CLS_THRESH) {
                    out[index] = crops[index].rotatedQuarterTurns(2)
                }
            }
        }
        return out
    }

    private fun recognize(crops: List<RgbImage>, variant: OcrVariant, onProgress: (Float) -> Unit): List<Recognized> {
        val results = Array(crops.size) { Recognized("", 0.0) }
        if (crops.isEmpty()) return results.toList()
        val session = session(variant.recognizer)
        val decoder = decoder(variant)
        val order = crops.indices.sortedBy { crops[it].width.toDouble() / crops[it].height }
        order.chunked(BATCH).forEachIndexed { batchIndex, batch ->
            val images = batch.map { crops[it] }
            val width = Tensors.recognizerWidth(images)
            val shape =
                longArrayOf(
                    images.size.toLong(),
                    Tensors.CHANNELS.toLong(),
                    Tensors.REC_HEIGHT.toLong(),
                    width.toLong(),
                )
            val decoded =
                run(session, Tensors.recognizer(images, width), shape) { output ->
                    steps(output.value).map { sequence -> best(sequence, decoder) }
                }
            batch.forEachIndexed { position, index -> results[index] = decoded[position] }
            onProgress(((batchIndex + 1) * BATCH).coerceAtMost(crops.size).toFloat() / crops.size)
        }
        return results.toList()
    }

    private fun best(sequence: Array<FloatArray>, decoder: CtcDecoder): Recognized {
        val indices = IntArray(sequence.size)
        val probabilities = FloatArray(sequence.size)
        sequence.forEachIndexed { step, scores ->
            var bestIndex = 0
            for (index in 1 until minOf(scores.size, decoder.size)) {
                if (scores[index] > scores[bestIndex]) bestIndex = index
            }
            indices[step] = bestIndex
            probabilities[step] = scores[bestIndex]
        }
        return decoder.decode(indices, probabilities)
    }

    private fun <T> run(session: OrtSession, input: FloatArray, shape: LongArray, read: (OnnxTensor) -> T): T =
        OnnxTensor.createTensor(environment, FloatBuffer.wrap(input), shape).use { tensor ->
            session.run(mapOf(session.inputNames.first() to tensor)).use { result ->
                read(result.get(0) as OnnxTensor)
            }
        }

    private fun session(name: String): OrtSession = sessions.getOrPut(name) {
        OrtSession.SessionOptions().use { options ->
            options.setIntraOpNumThreads(threads)
            options.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
            environment.createSession(models.bytes(name), options)
        }
    }

    private fun decoder(variant: OcrVariant): CtcDecoder = decoders.getOrPut(variant) {
        CtcDecoder(
            models.bytes(variant.dictionary).toString(Charsets.UTF_8).split(NEWLINE).dropLastWhile {
                it.isEmpty()
            },
        )
    }

    private fun flat(value: Any?): FloatArray {
        @Suppress("UNCHECKED_CAST")
        val batch = value as Array<Array<Array<FloatArray>>>
        val map = batch[0][0]
        val width = map[0].size
        val out = FloatArray(map.size * width)
        map.forEachIndexed { row, values -> values.copyInto(out, row * width) }
        return out
    }

    @Suppress("UNCHECKED_CAST")
    private fun rows(value: Any?): Array<FloatArray> = value as Array<FloatArray>

    @Suppress("UNCHECKED_CAST")
    private fun steps(value: Any?): Array<Array<FloatArray>> = value as Array<Array<FloatArray>>

    companion object {
        const val CLASSIFIER = "cls.onnx"
        private const val DEFAULT_THREADS = 4
        private const val BATCH = 6
        private const val TEXT_SCORE = 0.5
        private const val CLS_THRESH = 0.9f
        private const val DETECTED = 0.3f
        private const val CLASSIFIED = 0.4f
        private const val NEWLINE = "\n"
    }
}

internal object WorkingImage {
    const val MAX_SIDE = 2000

    fun of(image: RgbImage, corners: List<Point>, quarterTurns: Int): RgbImage {
        val pixels = corners.map { toPixels(it, image.width, image.height, quarterTurns) }
        val (p0, p1, p2, p3) = pixels
        val width = maxOf(p0.distanceTo(p1), p2.distanceTo(p3))
        val height = maxOf(p0.distanceTo(p3), p1.distanceTo(p2))
        val scale = minOf(1.0, MAX_SIDE / maxOf(width, height))
        val targetWidth = roundedSide(width * scale)
        val targetHeight = roundedSide(height * scale)
        return image.warped(listOf(p0, p1, p2, p3), targetWidth, targetHeight)
    }

    private fun roundedSide(value: Double): Int = if (value <= MAX_SIDE) {
        value.roundToInt().coerceAtLeast(1)
    } else {
        MAX_SIDE
    }

    fun toPixels(corner: Point, width: Int, height: Int, quarterTurns: Int): Point {
        val (u, v) = corner
        return when (Math.floorMod(quarterTurns, QUARTERS)) {
            1 -> Point(v * width, (1 - u) * height)
            2 -> Point((1 - u) * width, (1 - v) * height)
            THREE -> Point((1 - v) * width, u * height)
            else -> Point(u * width, v * height)
        }
    }

    private const val QUARTERS = 4
    private const val THREE = 3
}
