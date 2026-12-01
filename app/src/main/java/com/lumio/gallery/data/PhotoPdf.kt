package com.lumio.gallery.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.pdf.PdfDocument
import android.net.Uri
import java.io.File
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal suspend fun writePhotoPdf(
    context: Context, destination: Uri, count: Int, render: suspend (Int, Int) -> Bitmap
) {
    require(count > 0)
    // PdfDocument retains native pages until it is written. Bound both total pixels and page count.
    require(count <= 200) { "Choose at most 200 photos per PDF" }
    val budget = minOf(26_000_000L, Runtime.getRuntime().maxMemory() / 20)
    val maxSide = minOf(2400, sqrt(budget.toDouble() / count).toInt())
    val pages = mutableListOf<Bitmap>()
    val scratch = File.createTempFile("photo_pdf_", ".pdf", context.cacheDir)
    try {
        val document = PdfDocument()
        try {
            repeat(count) { index ->
                currentCoroutineContext().ensureActive()
                val bitmap = render(index, maxSide).also(pages::add)
                val scale = minOf(1f, maxSide.toFloat() / maxOf(bitmap.width, bitmap.height))
                val width = (bitmap.width * scale).roundToInt().coerceAtLeast(1)
                val height = (bitmap.height * scale).roundToInt().coerceAtLeast(1)
                val page = document.startPage(PdfDocument.PageInfo.Builder(width, height, index + 1).create())
                try {
                    page.canvas.drawColor(Color.WHITE)
                    page.canvas.drawBitmap(bitmap, null, Rect(0, 0, width, height), Paint(Paint.FILTER_BITMAP_FLAG))
                } finally { document.finishPage(page) }
            }
            scratch.outputStream().use(document::writeTo)
        } finally { document.close() }
        currentCoroutineContext().ensureActive()
        checkNotNull(context.contentResolver.openOutputStream(destination, "wt")).use { output ->
            scratch.inputStream().use { it.copyTo(output) }
        }
    } finally {
        pages.forEach(Bitmap::recycle)
        scratch.delete()
    }
}
