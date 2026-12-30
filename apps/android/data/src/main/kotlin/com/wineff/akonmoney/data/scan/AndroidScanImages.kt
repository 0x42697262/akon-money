package com.wineff.akonmoney.data.scan

import ai.onnxruntime.OrtException
import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.ExifInterface
import android.net.Uri
import com.wineff.akonmoney.data.scan.ocr.OcrEngine
import com.wineff.akonmoney.data.scan.ocr.OcrVariant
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
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.roundToInt

internal class AndroidScanImages(
    context: Context,
    private val dispatcher: CoroutineDispatcher,
    private val engine: OcrEngine = OcrEngine({ name -> context.assets.open(OCR_DIR + name).use { it.readBytes() } }),
) : ScanImages {
    private val appContext = context.applicationContext
    private val captures = File(appContext.cacheDir, CAPTURE_DIR)
    private val counter = AtomicLong()

    init {
        captures.listFiles()?.forEach { it.delete() }
    }

    override suspend fun preview(source: String, maxSide: Int): ScanPreview = io {
        val image = decode(source, maxSide, cap = true)
        ScanPreview(image.width, image.height, image.pixels)
    }

    override suspend fun read(
        source: String,
        crop: ScanCrop,
        reader: ScanReader,
        onProgress: (Float) -> Unit,
    ): OcrPage = io {
        val image = decode(source, READ_SIDE, cap = false)
        val working = WorkingImage.of(
            image,
            crop.corners.map {
                Point(it.x.toDouble(), it.y.toDouble())
            },
            crop.quarterTurns,
        )
        reading { engine.read(working, variantOf(reader), onProgress) }
    }

    override suspend fun readSample(reader: ScanReader, onProgress: (Float) -> Unit): OcrPage = io {
        val image = appContext.assets.open(SAMPLE).use { decodeStream(it, READ_SIDE, 0, cap = false) }
        val working = WorkingImage.of(image, FULL, 0)
        reading { engine.read(working, variantOf(reader), onProgress) }
    }

    override fun newCaptureFile(): String {
        captures.mkdirs()
        return File(captures, CAPTURE_PREFIX + counter.incrementAndGet() + CAPTURE_SUFFIX).path
    }

    override suspend fun discard(source: String) {
        withContext(dispatcher) {
            val file = File(source)
            if (file.parentFile?.canonicalPath == captures.canonicalPath) file.delete()
        }
    }

    override fun notices(): List<ThirdPartyNotice> = ScanNotices.load()

    private fun variantOf(reader: ScanReader): OcrVariant = when (reader) {
        ScanReader.Small -> OcrVariant.Small
        ScanReader.Tiny -> OcrVariant.Tiny
        ScanReader.Automatic -> if (lowMemory()) OcrVariant.Tiny else OcrVariant.Small
    }

    private fun lowMemory(): Boolean {
        val manager = appContext.getSystemService(ActivityManager::class.java) ?: return false
        val info = ActivityManager.MemoryInfo().also(manager::getMemoryInfo)
        return manager.isLowRamDevice || info.totalMem < LOW_MEMORY_BYTES
    }

    private fun decode(source: String, side: Int, cap: Boolean): RgbImage {
        val rotation = open(source).use(::rotationOf)
        return open(source).use { decodeStream(it, side, rotation, cap) }
    }

    private fun open(source: String): InputStream =
        if (source.startsWith(CONTENT_SCHEME) || source.startsWith(FILE_SCHEME)) {
            appContext.contentResolver.openInputStream(Uri.parse(source)) ?: throw IOException(source)
        } else {
            File(source).inputStream()
        }

    private fun decodeStream(input: InputStream, side: Int, rotation: Int, cap: Boolean): RgbImage {
        val bytes = input.readBytes()
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw IOException(UNREADABLE)
        val longSide = maxOf(bounds.outWidth, bounds.outHeight)
        var sample = 1
        while (longSide / (sample * 2) >= side) sample *= 2
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) ?: throw IOException(UNREADABLE)
        val bitmap = if (cap) scaled(decoded, side) else decoded
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        val image = RgbImage(bitmap.width, bitmap.height, pixels)
        bitmap.recycle()
        if (bitmap !== decoded) decoded.recycle()
        return image.rotatedQuarterTurns(rotation)
    }

    private fun scaled(bitmap: Bitmap, side: Int): Bitmap {
        val scale = side.toDouble() / maxOf(bitmap.width, bitmap.height)
        if (scale >= 1.0) return bitmap
        val width = (bitmap.width * scale).roundToInt().coerceAtLeast(1)
        val height = (bitmap.height * scale).roundToInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(bitmap, width, height, true)
    }

    private fun rotationOf(input: InputStream): Int =
        when (ExifInterface(input).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
            ExifInterface.ORIENTATION_ROTATE_90, ExifInterface.ORIENTATION_TRANSPOSE -> 1
            ExifInterface.ORIENTATION_ROTATE_180, ExifInterface.ORIENTATION_FLIP_VERTICAL -> 2
            ExifInterface.ORIENTATION_ROTATE_270, ExifInterface.ORIENTATION_TRANSVERSE -> THREE_TURNS
            else -> 0
        }

    private suspend fun <T> io(block: () -> T): T = withContext(dispatcher) {
        try {
            block()
        } catch (error: IOException) {
            throw DomainError.Storage(error.javaClass.name, error, ErrorCode.FileFailed)
        } catch (error: OutOfMemoryError) {
            throw DomainError.Storage(error.javaClass.name, error, ErrorCode.ScanReaderFailed)
        } catch (error: SecurityException) {
            throw DomainError.Storage(error.javaClass.name, error, ErrorCode.FileFailed)
        }
    }

    private fun <T> reading(block: () -> T): T = try {
        block()
    } catch (error: OrtException) {
        throw DomainError.Storage(error.javaClass.name, error, ErrorCode.ScanReaderFailed)
    } catch (error: IllegalArgumentException) {
        throw DomainError.Storage(error.javaClass.name, error, ErrorCode.ScanReaderFailed)
    } catch (error: IllegalStateException) {
        throw DomainError.Storage(error.javaClass.name, error, ErrorCode.ScanReaderFailed)
    }

    private companion object {
        const val OCR_DIR = "ocr/"
        const val SAMPLE = "scan/sample-receipt.jpg"
        const val CAPTURE_DIR = "scan"
        const val CAPTURE_PREFIX = "capture-"
        const val CAPTURE_SUFFIX = ".jpg"
        const val CONTENT_SCHEME = "content:"
        const val FILE_SCHEME = "file:"
        const val UNREADABLE = "image unreadable"
        const val READ_SIDE = 2600
        const val THREE_TURNS = 3
        const val LOW_MEMORY_BYTES = 3L * 1024 * 1024 * 1024
        val FULL = listOf(Point(0.0, 0.0), Point(1.0, 0.0), Point(1.0, 1.0), Point(0.0, 1.0))
    }
}
