package org.lineageos.pcprint.render

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import java.io.BufferedOutputStream
import java.io.File
import java.io.InterruptedIOException
import java.io.OutputStream
import org.lineageos.pcprint.core.ipp.DocumentFormat
import org.lineageos.pcprint.core.ipp.MediaDimensions
import org.lineageos.pcprint.core.ipp.PageSequence
import org.lineageos.pcprint.core.ipp.RasterPlan
import org.lineageos.pcprint.core.ipp.SheetBack
import org.lineageos.pcprint.core.ipp.Sides
import org.lineageos.pcprint.core.raster.PixelRows
import org.lineageos.pcprint.core.raster.PwgRasterWriter
import org.lineageos.pcprint.core.raster.RasterPage
import org.lineageos.pcprint.core.raster.RasterWriter
import org.lineageos.pcprint.core.raster.UrfWriter

/**
 * Renders a PDF into PWG raster or Apple raster for printers that take no PDF. Pages are drawn in
 * bands so a 600 dpi page never needs the whole bitmap in memory; each page is fitted to the paper and
 * turned when its orientation differs from the paper's.
 */
object PdfRasterizer {
    private const val BAND_ROWS = 256
    private const val POINTS_PER_INCH = 72f

    private val WRITERS: Map<DocumentFormat, (OutputStream, Int) -> RasterWriter> = mapOf(
        DocumentFormat.PWG_RASTER to ::PwgRasterWriter,
        DocumentFormat.URF to ::UrfWriter,
    )

    fun rasterize(
        pdf: File,
        plan: RasterPlan,
        media: MediaDimensions,
        mediaName: String,
        copies: Int,
        out: File,
        isCancelled: () -> Boolean,
        onProgress: (Float) -> Unit,
    ) {
        val width = media.widthMils * plan.dpi / 1000
        val height = media.heightMils * plan.dpi / 1000
        ParcelFileDescriptor.open(pdf, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
            PdfRenderer(fd).use { renderer ->
                val sequence = PageSequence.build(renderer.pageCount, copies, plan.sides != Sides.ONE)
                BufferedOutputStream(out.outputStream(), 256 * 1024).use { stream ->
                    val writer = WRITERS.getValue(plan.format)(stream, sequence.size)
                    sequence.forEachIndexed { index, pageIndex ->
                        if (isCancelled()) throw InterruptedIOException("cancelled")
                        val transform = SheetBack.transformFor(plan.sides, plan.sheetBack, index)
                        val page = RasterPage(width, height, plan.dpi, plan.isColor, plan.sides, plan.quality, mediaName, transform.crossFeed, transform.feed)
                        writer.startPage(page)
                        renderPage(renderer, pageIndex, page, writer)
                        writer.endPage()
                        onProgress((index + 1f) / sequence.size)
                    }
                    writer.close()
                }
            }
        }
    }

    private fun renderPage(renderer: PdfRenderer, pageIndex: Int?, page: RasterPage, writer: RasterWriter) {
        if (pageIndex == null) return writeBlank(page, writer)
        renderer.openPage(pageIndex).use { pdfPage ->
            val base = fitMatrix(pdfPage.width.toFloat(), pdfPage.height.toFloat(), page.width.toFloat(), page.height.toFloat())
            val band = Bitmap.createBitmap(page.width, BAND_ROWS, Bitmap.Config.ARGB_8888)
            val pixels = IntArray(page.width * BAND_ROWS)
            val row = ByteArray(page.bytesPerLine)
            val bandStarts = (0 until page.height step BAND_ROWS).toList().let { if (page.feed < 0) it.reversed() else it }
            bandStarts.forEach { top ->
                val rows = minOf(BAND_ROWS, page.height - top)
                band.eraseColor(Color.WHITE)
                val matrix = Matrix(base).apply { postTranslate(0f, -top.toFloat()) }
                pdfPage.render(band, null, matrix, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                band.getPixels(pixels, 0, page.width, 0, 0, page.width, rows)
                val order = (0 until rows).let { if (page.feed < 0) it.reversed() else it }
                order.forEach { y -> writeRow(pixels, y * page.width, page, row, writer) }
            }
            band.recycle()
        }
    }

    private fun writeRow(pixels: IntArray, offset: Int, page: RasterPage, row: ByteArray, writer: RasterWriter) {
        if (page.isColor) PixelRows.toRgb(pixels, offset, page.width, row) else PixelRows.toGray(pixels, offset, page.width, row)
        if (page.crossFeed < 0) PixelRows.mirror(row, page.bytesPerPixel)
        writer.writeRow(row)
    }

    private fun writeBlank(page: RasterPage, writer: RasterWriter) {
        val white = ByteArray(page.bytesPerLine) { 0xff.toByte() }
        repeat(page.height) { writer.writeRow(white) }
    }

    /** Page points to raster pixels: fitted, centered, and turned a quarter when the orientations differ. */
    private fun fitMatrix(pageWidth: Float, pageHeight: Float, width: Float, height: Float): Matrix {
        val isTurned = (pageWidth > pageHeight) != (width > height)
        val contentWidth = if (isTurned) pageHeight else pageWidth
        val contentHeight = if (isTurned) pageWidth else pageHeight
        val scale = minOf(width / contentWidth, height / contentHeight)
        val dx = (width - contentWidth * scale) / 2
        val dy = (height - contentHeight * scale) / 2
        return Matrix().apply {
            setScale(scale, scale)
            if (isTurned) {
                postRotate(90f)
                postTranslate(pageHeight * scale, 0f)
            }
            postTranslate(dx, dy)
        }
    }

    /** Paper size in PDF points, for documents the app draws itself. */
    fun pointsOf(mils: Int): Int = (mils * POINTS_PER_INCH / 1000).toInt()
}
