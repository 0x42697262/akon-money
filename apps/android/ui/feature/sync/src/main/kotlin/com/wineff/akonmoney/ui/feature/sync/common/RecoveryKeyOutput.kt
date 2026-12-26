package com.wineff.akonmoney.ui.feature.sync.common

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.os.PersistableBundle
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.PrintManager
import android.print.pdf.PrintedPdfDocument
import android.text.StaticLayout
import android.text.TextPaint
import java.io.FileOutputStream
import java.io.IOException

private const val MARGIN = 54f
private const val TITLE_SIZE = 20f
private const val TEXT_SIZE = 11f
private const val KEY_SIZE = 18f
private const val NUMBER_SIZE = 8f
private const val LINE_GAP = 6f
private const val SECTION_GAP = 18f
private const val GROUPS_PER_ROW = 4
private const val KEY_ROW_HEIGHT = 40f
private const val PRINT_FILE_NAME = "akon-money-recovery-key.pdf"
private const val CLIP_LABEL = "akon-money recovery key"

class RecoveryKeySheet(
    val title: String,
    val details: List<String>,
    val groups: List<String>,
    val instructions: List<String>,
)

fun printRecoveryKey(context: Context, jobName: String, sheet: RecoveryKeySheet) {
    val manager = context.getSystemService(PrintManager::class.java) ?: return
    val attributes =
        PrintAttributes
            .Builder()
            .setMediaSize(PrintAttributes.MediaSize.ISO_A4)
            .setColorMode(PrintAttributes.COLOR_MODE_MONOCHROME)
            .build()
    startPrintJob(manager, jobName, RecoveryKeyPrintAdapter(context.applicationContext, sheet), attributes)
}

fun copyRecoveryKey(context: Context, groups: List<String>) {
    val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return
    val clip = ClipData.newPlainText(CLIP_LABEL, groups.joinToString(GROUP_JOIN))
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        clip.description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
    }
    clipboard.setPrimaryClip(clip)
}

fun clearCopiedRecoveryKey(context: Context) {
    val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return
    if (clipboard.primaryClipDescription?.label != CLIP_LABEL) return
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        clipboard.clearPrimaryClip()
    } else {
        clipboard.setPrimaryClip(ClipData.newPlainText(EMPTY, EMPTY))
    }
}

private const val GROUP_JOIN = "-"

private val startPrintJob: (PrintManager, String, PrintDocumentAdapter, PrintAttributes?) -> Unit =
    { manager, name, adapter, attributes -> PrintManager::print.invoke(manager, name, adapter, attributes) }
private const val EMPTY = ""

private class RecoveryKeyPrintAdapter(private val context: Context, private val sheet: RecoveryKeySheet) :
    PrintDocumentAdapter() {
    private var attributes: PrintAttributes? = null

    override fun onLayout(
        oldAttributes: PrintAttributes?,
        newAttributes: PrintAttributes,
        cancellationSignal: CancellationSignal,
        callback: LayoutResultCallback,
        extras: Bundle?,
    ) {
        if (cancellationSignal.isCanceled) {
            callback.onLayoutCancelled()
            return
        }
        attributes = newAttributes
        val info =
            PrintDocumentInfo
                .Builder(PRINT_FILE_NAME)
                .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT)
                .setPageCount(1)
                .build()
        callback.onLayoutFinished(info, newAttributes != oldAttributes)
    }

    override fun onWrite(
        pages: Array<out PageRange>,
        destination: ParcelFileDescriptor,
        cancellationSignal: CancellationSignal,
        callback: WriteResultCallback,
    ) {
        val document = PrintedPdfDocument(context, attributes ?: PrintAttributes.Builder().build())
        try {
            val page = document.startPage(0)
            drawSheet(page.canvas, page.info.pageWidth.toFloat(), sheet)
            document.finishPage(page)
            FileOutputStream(destination.fileDescriptor).use { stream -> document.writeTo(stream) }
            callback.onWriteFinished(arrayOf(PageRange.ALL_PAGES))
        } catch (failure: IOException) {
            callback.onWriteFailed(failure.javaClass.simpleName)
        } finally {
            document.close()
        }
    }
}

private fun drawSheet(canvas: Canvas, width: Float, sheet: RecoveryKeySheet) {
    val text = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = TEXT_SIZE }
    val title = TextPaint(text).apply {
        textSize = TITLE_SIZE
        typeface = Typeface.DEFAULT_BOLD
    }
    val key = TextPaint(text).apply {
        textSize = KEY_SIZE
        typeface = Typeface.MONOSPACE
    }
    val number = TextPaint(text).apply { textSize = NUMBER_SIZE }
    val lineWidth = width - MARGIN * 2
    var top = MARGIN
    top += canvas.drawWrapped(sheet.title, title, top, lineWidth) + SECTION_GAP
    sheet.details.forEach { line -> top += canvas.drawWrapped(line, text, top, lineWidth) + LINE_GAP }
    top += SECTION_GAP
    val column = lineWidth / GROUPS_PER_ROW
    val rows = sheet.groups.chunked(GROUPS_PER_ROW)
    rows.forEachIndexed { row, groups ->
        val baseline = top + KEY_SIZE + row * KEY_ROW_HEIGHT
        groups.forEachIndexed { index, group ->
            val left = MARGIN + index * column
            canvas.drawText(group, left, baseline, key)
            val label = (row * GROUPS_PER_ROW + index + 1).toString()
            canvas.drawText(label, left, baseline + NUMBER_SIZE + LINE_GAP, number)
        }
    }
    top += KEY_ROW_HEIGHT * rows.size + SECTION_GAP
    sheet.instructions.forEach { line -> top += canvas.drawWrapped(line, text, top, lineWidth) + LINE_GAP }
}

private fun Canvas.drawWrapped(value: String, paint: TextPaint, top: Float, width: Float): Float {
    val layout = StaticLayout.Builder.obtain(value, 0, value.length, paint, width.toInt()).build()
    translate(MARGIN, top)
    layout.draw(this)
    translate(-MARGIN, -top)
    return layout.height.toFloat()
}
