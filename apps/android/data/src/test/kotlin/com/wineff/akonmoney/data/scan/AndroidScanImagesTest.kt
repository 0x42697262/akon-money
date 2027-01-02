package com.wineff.akonmoney.data.scan

import ai.onnxruntime.OrtException
import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.media.ExifInterface
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wineff.akonmoney.data.scan.ocr.OcrVariant
import com.wineff.akonmoney.data.scan.ocr.PageReader
import com.wineff.akonmoney.data.scan.ocr.RgbImage
import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.model.OcrModel
import com.wineff.akonmoney.domain.model.OcrPage
import com.wineff.akonmoney.domain.model.OcrStats
import com.wineff.akonmoney.domain.model.ScanCorner
import com.wineff.akonmoney.domain.model.ScanCrop
import com.wineff.akonmoney.domain.scan.ScanReader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private const val NOW = 1_800_000_000_000L
private const val MINUTE = 60_000L
private const val GIGABYTE = 1024L * 1024 * 1024

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class AndroidScanImagesTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val read = mutableListOf<RgbImage>()
    private var built = 0
    private var released = 0
    private var failure: OrtException? = null
    private var readerStats: OcrStats? = null
    private val reader =
        object : PageReader {
            override fun read(image: RgbImage, variant: OcrVariant, onProgress: (Float) -> Unit): OcrPage {
                read += image
                failure?.let { throw it }
                return OcrPage(image.width, image.height, emptyList(), readerStats)
            }

            override fun release() {
                released++
            }
        }

    private fun images(now: Long = NOW) = AndroidScanImages(context, Dispatchers.Unconfined, { now }) {
        built++
        reader
    }

    private fun halves(width: Int, height: Int, orientation: Int): File {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.BLUE)
        canvas.drawRect(0f, 0f, width / 2f, height.toFloat(), Paint().apply { color = Color.RED })
        val file = File(context.cacheDir, "halves-$orientation.jpg")
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, QUALITY, it) }
        if (orientation != ExifInterface.ORIENTATION_NORMAL) {
            ExifInterface(file.path).apply {
                setAttribute(ExifInterface.TAG_ORIENTATION, orientation.toString())
                saveAttributes()
            }
        }
        return file
    }

    private fun RgbImage.isRed(x: Int, y: Int): Boolean {
        val pixel = pixels[y * width + x]
        return Color.red(pixel) > Color.blue(pixel)
    }

    private fun readAll(file: File): RgbImage {
        runBlocking { images().read(file.path, ScanCrop.Full, ScanReader.Small) {} }
        return read.last()
    }

    @Test
    fun `an upright photo reads as stored`() {
        val image = readAll(halves(WIDE, TALL, ExifInterface.ORIENTATION_NORMAL))
        assertEquals(WIDE to TALL, image.width to image.height)
        assertTrue(image.isRed(1, 1) && !image.isRed(WIDE - 2, 1))
    }

    @Test
    fun `an EXIF quarter turn is undone, so the red left half ends on top`() {
        val image = readAll(halves(WIDE, TALL, ExifInterface.ORIENTATION_ROTATE_90))
        assertEquals(TALL to WIDE, image.width to image.height)
        assertTrue(image.isRed(1, 1), "top is red")
        assertFalse(image.isRed(1, WIDE - 2), "bottom is blue")
    }

    @Test
    fun `mirrored EXIF orientations are mirrored back`() {
        val flipped = readAll(halves(WIDE, TALL, ExifInterface.ORIENTATION_FLIP_HORIZONTAL))
        assertFalse(flipped.isRed(1, 1), "a horizontal flip puts blue on the left")
        val transposed = readAll(halves(WIDE, TALL, ExifInterface.ORIENTATION_TRANSPOSE))
        assertEquals(TALL to WIDE, transposed.width to transposed.height)
        assertTrue(transposed.isRed(1, 1), "transpose: the left half becomes the top")
        val transverse = readAll(halves(WIDE, TALL, ExifInterface.ORIENTATION_TRANSVERSE))
        assertFalse(transverse.isRed(1, 1), "transverse: the left half becomes the bottom")
        assertTrue(transverse.isRed(1, WIDE - 2))
    }

    @Test
    fun `the preview is oriented the same way as the reading`() {
        val file = halves(WIDE, TALL, ExifInterface.ORIENTATION_ROTATE_90)
        val preview = runBlocking { images().preview(file.path, PREVIEW_SIDE) }
        assertEquals(TALL to WIDE, preview.width to preview.height)
    }

    @Test
    fun `a very large photo is warped down to the working size from one decoded bitmap`() {
        val image = readAll(halves(HUGE_WIDE, HUGE_TALL, ExifInterface.ORIENTATION_ROTATE_90))
        assertTrue(maxOf(image.width, image.height) <= WORKING_SIDE, "${image.width}×${image.height}")
        assertTrue(image.height > image.width)
    }

    @Test
    fun `a crop squeezed onto one point is a reader failure, not a hang`() {
        val file = halves(WIDE, TALL, ExifInterface.ORIENTATION_NORMAL)
        val point = ScanCorner(0.5f, 0.5f)
        val error =
            assertFailsWith<DomainError> {
                runBlocking { images().read(file.path, ScanCrop(List(CORNERS) { point }, 0), ScanReader.Small) {} }
            }
        assertEquals(ErrorCode.ScanReaderFailed, error.code)
    }

    @Test
    fun `automatic reads with tiny only on a low-memory phone`() {
        val manager = context.getSystemService(ActivityManager::class.java)
        val shadow = shadowOf(manager)
        shadow.setMemoryInfo(ActivityManager.MemoryInfo().apply { totalMem = EIGHT * GIGABYTE })
        shadow.setIsLowRamDevice(false)
        assertEquals(OcrVariant.Small, images().variantOf(ScanReader.Automatic))
        shadow.setMemoryInfo(ActivityManager.MemoryInfo().apply { totalMem = 2 * GIGABYTE })
        assertEquals(OcrVariant.Tiny, images().variantOf(ScanReader.Automatic))
        shadow.setMemoryInfo(ActivityManager.MemoryInfo().apply { totalMem = EIGHT * GIGABYTE })
        shadow.setIsLowRamDevice(true)
        assertEquals(OcrVariant.Tiny, images().variantOf(ScanReader.Automatic))
        assertEquals(OcrVariant.Small, images().variantOf(ScanReader.Small))
    }

    @Test
    fun `discard deletes a camera photo and never a file outside the capture folder`() {
        val scans = images()
        val capture = File(scans.newCaptureFile()).apply { writeText("photo") }
        val outside = File(context.cacheDir, "keep.jpg").apply { writeText("not ours") }
        runBlocking {
            scans.discard(capture.path)
            scans.discard(outside.path)
        }
        assertFalse(capture.exists())
        assertTrue(outside.exists())
    }

    @Test
    fun `a fresh capture survives a restart, a stale one is deleted`() {
        val first = images()
        val fresh = File(first.newCaptureFile()).apply { writeText("photo") }
        val stale = File(first.newCaptureFile()).apply { writeText("old photo") }
        fresh.setLastModified(NOW - MINUTE)
        stale.setLastModified(NOW - STALE_MINUTES * MINUTE)
        images()
        assertTrue(fresh.exists(), "the photo of an open crop survives process death")
        assertFalse(stale.exists(), "a forgotten photo is deleted at the next start")
    }

    @Test
    fun `a fresh start deletes every earlier capture whatever its age, and keeps this run's photos`() {
        val earlier = images(NOW - MINUTE)
        val orphan = File(earlier.newCaptureFile()).apply { writeText("photo of a crop left by process death") }
        orphan.setLastModified(NOW - MINUTE)
        val scans = images()
        val current = File(scans.newCaptureFile()).apply { writeText("photo being read") }
        val outside = File(context.cacheDir, "keep.jpg").apply { writeText("not ours") }
        runBlocking { scans.discardEarlierCaptures() }
        assertFalse(orphan.exists(), "a photo is never kept past the next fresh start")
        assertTrue(current.exists(), "a photo of this run may still be in the crop or the reader")
        assertTrue(outside.exists())
    }

    @Test
    fun `the reader frees its models after every scan, test speed and failed read`() {
        val scans = images()
        val file = halves(WIDE, TALL, ExifInterface.ORIENTATION_NORMAL)
        runBlocking { scans.read(file.path, ScanCrop.Full, ScanReader.Small) {} }
        assertEquals(1, released)
        runBlocking { scans.readSample(ScanReader.Small) {} }
        assertEquals(2, released)
        failure = OrtException("reader stopped")
        assertFailsWith<DomainError> { runBlocking { scans.read(file.path, ScanCrop.Full, ScanReader.Small) {} } }
        assertEquals(3, released)
        assertEquals(1, built, "the reader object stays; only its models are freed")
    }

    @Test
    fun `the reader's numbers reach the page with the photo's own size`() {
        readerStats = OcrStats(0, 0, DETECTOR_SIDE, 0, DETECT_MILLIS, 0, OcrModel.Tiny, 2)
        val file = halves(WIDE, TALL, ExifInterface.ORIENTATION_NORMAL)
        val page = runBlocking { images().read(file.path, ScanCrop.Full, ScanReader.Small) {} }
        assertEquals(OcrStats(WIDE, TALL, DETECTOR_SIDE, 0, DETECT_MILLIS, 0, OcrModel.Tiny, 2), page.stats)
    }

    @Test
    fun `the reader and its native library load only when a photo is read`() {
        val scans = images()
        scans.notices()
        scans.newCaptureFile()
        runBlocking { scans.discard("/nowhere.jpg") }
        assertEquals(0, built)
        readAll(halves(WIDE, TALL, ExifInterface.ORIENTATION_NORMAL))
        assertEquals(1, built)
    }

    private companion object {
        const val WIDE = 40
        const val TALL = 20
        const val HUGE_WIDE = 6000
        const val HUGE_TALL = 4000
        const val QUALITY = 95
        const val PREVIEW_SIDE = 1600
        const val WORKING_SIDE = 2000
        const val CORNERS = 4
        const val EIGHT = 8L
        const val STALE_MINUTES = 20L
        const val DETECTOR_SIDE = 736
        const val DETECT_MILLIS = 900L
    }
}
