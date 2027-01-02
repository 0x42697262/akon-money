package com.wineff.akonmoney.data.scan.ocr

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import com.wineff.akonmoney.domain.model.OcrLine
import com.wineff.akonmoney.domain.model.OcrModel
import com.wineff.akonmoney.domain.model.OcrPage
import com.wineff.akonmoney.domain.model.OcrPoint
import com.wineff.akonmoney.domain.model.OcrStats
import java.nio.FloatBuffer
import kotlin.math.roundToInt

internal fun interface OcrModels {
    fun bytes(name: String): ByteArray
}

internal enum class OcrVariant(
    val detector: String,
    val recognizer: String,
    val dictionary: String,
    val model: OcrModel,
) {
    Small("det-small.onnx", "rec-small.onnx", "dict-small.txt", OcrModel.Small),
    Tiny("det-tiny.onnx", "rec-tiny.onnx", "dict-tiny.txt", OcrModel.Tiny),
}

internal fun interface PageReader {
    fun read(image: RgbImage, variant: OcrVariant, onProgress: (Float) -> Unit): OcrPage

    fun release() = Unit
}

internal class OcrEngine(
    private val models: OcrModels,
    private val threads: Int = DEFAULT_THREADS,
    environment: () -> OrtEnvironment,
    private val nanos: () -> Long = System::nanoTime,
) : PageReader {
    private val environment: OrtEnvironment by lazy(environment)
    private val sessions = mutableMapOf<String, OrtSession>()
    private val decoders = mutableMapOf<OcrVariant, CtcDecoder>()
    private val boxes = TextBoxes()

    @Synchronized
    override fun read(image: RgbImage, variant: OcrVariant, onProgress: (Float) -> Unit): OcrPage {
        onProgress(0f)
        val started = nanos()
        val quads = detect(image, variant)
        val detected = nanos()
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
        val recognized = nanos()
        onProgress(1f)
        val (detectorWidth, detectorHeight) = boxes.detectorSize(image.width, image.height)
        val stats =
            OcrStats(
                sourceWidth = image.width,
                sourceHeight = image.height,
                detectorSide = maxOf(detectorWidth, detectorHeight),
                prepMillis = 0L,
                detectMillis = (detected - started) / NANOS_PER_MILLI,
                recognizeMillis = (recognized - detected) / NANOS_PER_MILLI,
                model = variant.model,
                threads = threads,
            )
        return OcrPage(image.width, image.height, lines, stats)
    }

    val openSessions: Int
        @Synchronized get() = sessions.size

    override fun release() = close()

    @Synchronized
    fun close() {
        sessions.values.forEach { it.close() }
        sessions.clear()
    }

    private fun detect(image: RgbImage, variant: OcrVariant): List<Quad> {
        val (width, height) = boxes.detectorSize(image.width, image.height)
        val input = Tensors.detector(image.resized(width, height))
        val shape = longArrayOf(1, Tensors.CHANNELS.toLong(), height.toLong(), width.toLong())
        val map = run(session(variant.detector), input, shape) { output -> floats(output) }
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
            val scores =
                run(session, FloatBuffer.wrap(Tensors.classifier(images)), shape) { output -> rows(output.value) }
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
                run(session, FloatBuffer.wrap(Tensors.recognizer(images, width)), shape) { output ->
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

    private fun <T> run(session: OrtSession, input: FloatBuffer, shape: LongArray, read: (OnnxTensor) -> T): T =
        OnnxTensor.createTensor(environment, input, shape).use { tensor ->
            session.run(mapOf(session.inputNames.first() to tensor)).use { result ->
                read(result.get(0) as OnnxTensor)
            }
        }

    private fun session(name: String): OrtSession = sessions.getOrPut(name) {
        OrtSession.SessionOptions().use { options ->
            options.setIntraOpNumThreads(threads)
            options.setCPUArenaAllocator(false)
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

    private fun floats(output: OnnxTensor): FloatArray {
        val buffer = output.floatBuffer
        return FloatArray(buffer.remaining()).also { buffer.get(it) }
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
        private const val NANOS_PER_MILLI = 1_000_000L
    }
}

internal data class WorkingPlan(val corners: List<Point>, val width: Int, val height: Int)

internal object WorkingImage {
    const val MAX_SIDE = 2000

    fun of(image: RgbImage, corners: List<Point>, quarterTurns: Int): RgbImage {
        val plan = plan(image.width, image.height, corners, Orientation(quarterTurns, mirrored = false))
        return image.warped(plan.corners, plan.width, plan.height)
    }

    fun plan(width: Int, height: Int, corners: List<Point>, orientation: Orientation): WorkingPlan {
        val pixels =
            corners.map { corner ->
                val turned = toPixels(corner, width, height, orientation.quarterTurns)
                if (orientation.mirrored) Point(width - turned.x, turned.y) else turned
            }
        val sideWidth = QuadSides.width(pixels)
        val sideHeight = QuadSides.height(pixels)
        require(sideWidth >= MIN_SIDE && sideHeight >= MIN_SIDE) { DEGENERATE }
        val scale = minOf(1.0, MAX_SIDE / maxOf(sideWidth, sideHeight))
        return WorkingPlan(pixels, roundedSide(sideWidth * scale), roundedSide(sideHeight * scale))
    }

    private fun roundedSide(value: Double): Int = value.roundToInt().coerceIn(1, MAX_SIDE)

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
    private const val MIN_SIDE = 8.0
    private const val DEGENERATE = "degenerate crop"
}

internal data class Orientation(val quarterTurns: Int, val mirrored: Boolean) {
    fun turnedBy(turns: Int): Orientation = copy(quarterTurns = Math.floorMod(quarterTurns + turns, QUARTERS))

    companion object {
        private const val QUARTERS = 4
        private const val THREE = 3
        private const val FLIP_HORIZONTAL = 2
        private const val ROTATE_180 = 3
        private const val FLIP_VERTICAL = 4
        private const val TRANSPOSE = 5
        private const val ROTATE_90 = 6
        private const val TRANSVERSE = 7
        private const val ROTATE_270 = 8
        val UPRIGHT = Orientation(0, mirrored = false)

        fun ofExif(value: Int): Orientation = when (value) {
            FLIP_HORIZONTAL -> Orientation(0, mirrored = true)
            ROTATE_180 -> Orientation(2, mirrored = false)
            FLIP_VERTICAL -> Orientation(2, mirrored = true)
            TRANSPOSE -> Orientation(THREE, mirrored = true)
            ROTATE_90 -> Orientation(1, mirrored = false)
            TRANSVERSE -> Orientation(1, mirrored = true)
            ROTATE_270 -> Orientation(THREE, mirrored = false)
            else -> UPRIGHT
        }
    }
}
