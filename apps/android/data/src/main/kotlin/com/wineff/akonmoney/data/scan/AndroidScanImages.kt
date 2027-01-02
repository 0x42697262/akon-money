package com.wineff.akonmoney.data.scan

import ai.onnxruntime.OrtException
import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.media.ExifInterface
import android.net.Uri
import android.system.Os
import com.wineff.akonmoney.data.scan.ocr.OcrEngine
import com.wineff.akonmoney.data.scan.ocr.OcrVariant
import com.wineff.akonmoney.data.scan.ocr.Orientation
import com.wineff.akonmoney.data.scan.ocr.OrtRuntime
import com.wineff.akonmoney.data.scan.ocr.PageReader
import com.wineff.akonmoney.data.scan.ocr.Point
import com.wineff.akonmoney.data.scan.ocr.RgbImage
import com.wineff.akonmoney.data.scan.ocr.WorkingImage
import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.model.OcrPage
import com.wineff.akonmoney.domain.model.ScanCrop
import com.wineff.akonmoney.domain.model.ScanPreview
import com.wineff.akonmoney.domain.scan.ScanImages
import com.wineff.akonmoney.domain.scan.ScanReader
import com.wineff.akonmoney.domain.sync.ThirdPartyNotice
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

internal class AndroidScanImages(
    context: Context,
    private val dispatcher: CoroutineDispatcher,
    private val now: () -> Long,
    readerFactory: (() -> PageReader)? = null,
) : ScanImages {
    private val appContext = context.applicationContext
    private val readerHolder = lazy { readerFactory?.invoke() ?: defaultReader() }
    private val reader: PageReader by readerHolder
    private val captures = File(appContext.cacheDir, CAPTURE_DIR)
    private val counter = AtomicLong()
    private val made: MutableSet<String> = ConcurrentHashMap.newKeySet()

    init {
        captures.listFiles()?.filter { now() - it.lastModified() > STALE_MILLIS }?.forEach { it.delete() }
    }

    private fun defaultReader(): PageReader {
        val runtime = OrtRuntime(setEnv = { name, value -> Os.setenv(name, value, true) })
        return OcrEngine(
            models = { name -> appContext.assets.open(OCR_DIR + name).use { it.readBytes() } },
            environment = runtime::environment,
        )
    }

    override suspend fun preview(source: String, maxSide: Int): ScanPreview = io {
        val orientation = open(source).use(::orientationOf)
        val bitmap = open(source).use { decodeSampled(it, maxSide) }
        val oriented = oriented(bitmap, orientation, maxSide)
        val pixels = IntArray(oriented.width * oriented.height)
        oriented.getPixels(pixels, 0, oriented.width, 0, 0, oriented.width, oriented.height)
        val preview = ScanPreview(oriented.width, oriented.height, pixels)
        if (oriented !== bitmap) oriented.recycle()
        bitmap.recycle()
        preview
    }

    override suspend fun read(
        source: String,
        crop: ScanCrop,
        reader: ScanReader,
        onProgress: (Float) -> Unit,
    ): OcrPage = io {
        val started = now()
        val orientation = open(source).use(::orientationOf)
        val bounds = open(source).use(::boundsOf)
        val working = open(source).use { workingImage(it, crop, orientation) }
        val prepared = now()
        val page = reading { this.reader.read(working, variantOf(reader), onProgress) }
        val stats =
            page.stats?.copy(
                sourceWidth = bounds.outWidth,
                sourceHeight = bounds.outHeight,
                prepMillis =
                prepared - started,
            )
        page.copy(stats = stats)
    }

    private fun boundsOf(input: InputStream): BitmapFactory.Options =
        BitmapFactory.Options().apply { inJustDecodeBounds = true }.also { BitmapFactory.decodeStream(input, null, it) }

    override suspend fun readSample(reader: ScanReader, onProgress: (Float) -> Unit): OcrPage = io {
        val working = appContext.assets.open(SAMPLE).use { workingImage(it, ScanCrop.Full, Orientation.UPRIGHT) }
        reading { this.reader.read(working, variantOf(reader), onProgress) }
    }

    override fun newCaptureFile(): String {
        captures.mkdirs()
        val file = File(captures, CAPTURE_PREFIX + now() + DASH + counter.incrementAndGet() + CAPTURE_SUFFIX)
        made += file.name
        return file.path
    }

    override suspend fun discard(source: String) {
        withContext(dispatcher) {
            val file = File(source)
            if (file.parentFile?.canonicalPath == captures.canonicalPath) file.delete()
        }
    }

    override suspend fun discardEarlierCaptures() {
        withContext(dispatcher) { captures.listFiles()?.filter { it.name !in made }?.forEach { it.delete() } }
    }

    override fun notices(): List<ThirdPartyNotice> = ScanNotices.load()

    internal fun variantOf(reader: ScanReader): OcrVariant = when (reader) {
        ScanReader.Small -> OcrVariant.Small
        ScanReader.Tiny -> OcrVariant.Tiny
        ScanReader.Automatic -> if (lowMemory()) OcrVariant.Tiny else OcrVariant.Small
    }

    private fun lowMemory(): Boolean {
        val manager = appContext.getSystemService(ActivityManager::class.java) ?: return false
        val info = ActivityManager.MemoryInfo().also(manager::getMemoryInfo)
        return manager.isLowRamDevice || info.totalMem < LOW_MEMORY_BYTES
    }

    private fun workingImage(input: InputStream, crop: ScanCrop, orientation: Orientation): RgbImage {
        val bitmap = decodeSampled(input, READ_SIDE)
        val corners = crop.corners.map { Point(it.x.toDouble(), it.y.toDouble()) }
        val plan = WorkingImage.plan(bitmap.width, bitmap.height, corners, orientation.turnedBy(crop.quarterTurns))
        val target = Bitmap.createBitmap(plan.width, plan.height, Bitmap.Config.ARGB_8888)
        val matrix = Matrix()
        val source = plan.corners.flatMap { listOf(it.x.toFloat(), it.y.toFloat()) }.toFloatArray()
        val width = plan.width.toFloat()
        val height = plan.height.toFloat()
        val destination = floatArrayOf(0f, 0f, width, 0f, width, height, 0f, height)
        if (!matrix.setPolyToPoly(source, 0, destination, 0, CORNER_COUNT)) {
            bitmap.recycle()
            throw IllegalArgumentException(DEGENERATE)
        }
        Canvas(target).drawBitmap(bitmap, matrix, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
        bitmap.recycle()
        val pixels = IntArray(plan.width * plan.height)
        target.getPixels(pixels, 0, plan.width, 0, 0, plan.width, plan.height)
        target.recycle()
        return RgbImage(plan.width, plan.height, pixels)
    }

    private fun open(source: String): InputStream =
        if (source.startsWith(CONTENT_SCHEME) || source.startsWith(FILE_SCHEME)) {
            appContext.contentResolver.openInputStream(Uri.parse(source)) ?: throw IOException(UNREADABLE)
        } else {
            File(source).inputStream()
        }

    private fun decodeSampled(input: InputStream, side: Int): Bitmap {
        val bytes = input.readBytes()
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw IOException(UNREADABLE)
        val longSide = maxOf(bounds.outWidth, bounds.outHeight)
        var sample = 1
        while (longSide / (sample * 2) >= side) sample *= 2
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) ?: throw IOException(UNREADABLE)
    }

    private fun oriented(bitmap: Bitmap, orientation: Orientation, side: Int): Bitmap {
        val scale = minOf(1f, side.toFloat() / maxOf(bitmap.width, bitmap.height))
        val matrix =
            Matrix().apply {
                postScale(if (orientation.mirrored) -scale else scale, scale)
                postRotate(orientation.quarterTurns * QUARTER_DEGREES)
            }
        if (matrix.isIdentity) return bitmap
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    }

    private fun orientationOf(input: InputStream): Orientation = Orientation.ofExif(
        ExifInterface(input).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL),
    )

    private suspend fun <T> io(block: () -> T): T = withContext(dispatcher) {
        try {
            block()
        } catch (error: IOException) {
            throw DomainError.Storage(error.javaClass.name, error, ErrorCode.FileFailed)
        } catch (error: SecurityException) {
            throw DomainError.Storage(error.javaClass.name, error, ErrorCode.FileFailed)
        } catch (error: OutOfMemoryError) {
            throw DomainError.Storage(error.javaClass.name, error, ErrorCode.ScanReaderFailed)
        } catch (error: IllegalArgumentException) {
            throw DomainError.Storage(error.javaClass.name, error, ErrorCode.ScanReaderFailed)
        } catch (error: IllegalStateException) {
            throw DomainError.Storage(error.javaClass.name, error, ErrorCode.ScanReaderFailed)
        }
    }

    private fun <T> reading(block: () -> T): T = try {
        block()
    } catch (error: OrtException) {
        throw DomainError.Storage(error.javaClass.name, error, ErrorCode.ScanReaderFailed)
    } finally {
        if (readerHolder.isInitialized()) reader.release()
    }

    private companion object {
        const val OCR_DIR = "ocr/"
        const val SAMPLE = "scan/sample-receipt.jpg"
        const val CAPTURE_DIR = "scan"
        const val CAPTURE_PREFIX = "capture-"
        const val CAPTURE_SUFFIX = ".jpg"
        const val DASH = "-"
        const val CONTENT_SCHEME = "content:"
        const val FILE_SCHEME = "file:"
        const val UNREADABLE = "image unreadable"
        const val DEGENERATE = "degenerate crop"
        const val READ_SIDE = 2600
        const val CORNER_COUNT = 4
        const val QUARTER_DEGREES = 90f
        const val STALE_MILLIS = 15L * 60 * 1000
        const val LOW_MEMORY_BYTES = 3L * 1024 * 1024 * 1024
    }
}
