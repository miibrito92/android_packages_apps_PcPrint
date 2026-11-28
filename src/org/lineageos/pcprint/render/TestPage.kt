package org.lineageos.pcprint.render

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import java.io.File
import java.text.DateFormat
import java.util.Date
import org.lineageos.pcprint.R
import org.lineageos.pcprint.core.ipp.MediaDimensions
import org.lineageos.pcprint.core.ipp.MediaNames
import org.lineageos.pcprint.core.ipp.PrinterDescription

/**
 * A one-page PDF that shows what a printer does well and badly: a frame at the printable edge, color
 * and gray bars, fine lines and text in several sizes, and what was printed on what.
 */
object TestPage {
    private const val MM = 72f / 25.4f
    private val COLOR_BARS = listOf(
        Color.CYAN, Color.MAGENTA, Color.YELLOW, Color.BLACK, Color.RED, Color.GREEN, Color.BLUE,
    )

    fun build(context: Context, printerName: String, description: PrinterDescription, mediaName: String, media: MediaDimensions, out: File) {
        val width = PdfRasterizer.pointsOf(media.widthMils)
        val height = PdfRasterizer.pointsOf(media.heightMils)
        val document = PdfDocument()
        val page = document.startPage(PdfDocument.PageInfo.Builder(width, height, 1).create())
        draw(context, page.canvas, width.toFloat(), height.toFloat(), printerName, description, mediaName)
        document.finishPage(page)
        out.outputStream().use { document.writeTo(it) }
        document.close()
    }

    private fun draw(context: Context, canvas: Canvas, width: Float, height: Float, printer: String, d: PrinterDescription, mediaName: String) {
        val margin = maxOf(10 * MM, d.margins.left / 100f * MM, d.margins.top / 100f * MM)
        val frame = RectF(margin, margin, width - margin, height - margin)
        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1f
            color = Color.BLACK
        }
        canvas.drawRoundRect(frame, 6 * MM, 6 * MM, stroke)
        var y = frame.top + 18 * MM
        val left = frame.left + 10 * MM
        y = drawText(canvas, context.getString(R.string.test_page_title), left, y, 22f, bold = true)
        y = drawText(canvas, context.getString(R.string.test_page_hint), left, y + 2 * MM, 11f)
        y += 8 * MM
        val facts = listOf(
            context.getString(R.string.test_page_printer, printer),
            context.getString(R.string.test_page_model, d.makeAndModel.ifBlank { "-" }),
            context.getString(R.string.test_page_paper, MediaNames.labelOf(mediaName)),
            context.getString(R.string.test_page_date, DateFormat.getDateTimeInstance().format(Date())),
            context.getString(R.string.test_page_system),
        )
        facts.forEach { y = drawText(canvas, it, left, y, 11f) }
        y += 8 * MM
        y = drawBars(canvas, left, y, frame.right - 10 * MM - left, d.isColor)
        y += 8 * MM
        y = drawGrayRamp(canvas, left, y, frame.right - 10 * MM - left)
        y += 8 * MM
        y = drawLines(canvas, left, y, frame.right - 10 * MM - left)
        y += 8 * MM
        listOf(6f, 8f, 10f, 12f, 16f).forEach { size ->
            y = drawText(canvas, context.getString(R.string.test_page_sample, size.toInt()), left, y, size)
        }
        drawCorners(canvas, frame, stroke)
    }

    private fun drawText(canvas: Canvas, text: String, x: Float, y: Float, size: Float, bold: Boolean = false): Float {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = size
            color = Color.BLACK
            typeface = Typeface.create(Typeface.SANS_SERIF, if (bold) Typeface.BOLD else Typeface.NORMAL)
        }
        canvas.drawText(text, x, y, paint)
        return y + size * 1.5f
    }

    private fun drawBars(canvas: Canvas, x: Float, y: Float, width: Float, isColor: Boolean): Float {
        val colors = if (isColor) COLOR_BARS else listOf(Color.BLACK, Color.DKGRAY, Color.GRAY, Color.LTGRAY)
        val barWidth = width / colors.size
        val paint = Paint()
        colors.forEachIndexed { i, color ->
            paint.color = color
            canvas.drawRect(x + i * barWidth, y, x + (i + 1) * barWidth - 2 * MM, y + 18 * MM, paint)
        }
        return y + 18 * MM
    }

    private fun drawGrayRamp(canvas: Canvas, x: Float, y: Float, width: Float): Float {
        val steps = 11
        val stepWidth = width / steps
        val paint = Paint()
        val outline = Paint().apply {
            style = Paint.Style.STROKE
            strokeWidth = 0.5f
            color = Color.BLACK
        }
        (0 until steps).forEach { i ->
            val level = 255 - i * 255 / (steps - 1)
            paint.color = Color.rgb(level, level, level)
            val rect = RectF(x + i * stepWidth, y, x + (i + 1) * stepWidth, y + 10 * MM)
            canvas.drawRect(rect, paint)
            canvas.drawRect(rect, outline)
        }
        return y + 10 * MM
    }

    private fun drawLines(canvas: Canvas, x: Float, y: Float, width: Float): Float {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK }
        listOf(0.25f, 0.5f, 1f, 2f).forEachIndexed { i, stroke ->
            paint.strokeWidth = stroke
            val lineY = y + i * 3 * MM
            canvas.drawLine(x, lineY, x + width, lineY, paint)
        }
        return y + 12 * MM
    }

    private fun drawCorners(canvas: Canvas, frame: RectF, paint: Paint) {
        val arm = 8 * MM
        val points = listOf(frame.left to frame.top, frame.right to frame.top, frame.left to frame.bottom, frame.right to frame.bottom)
        points.forEach { (cx, cy) ->
            canvas.drawLine(cx - arm / 2, cy, cx + arm / 2, cy, paint)
            canvas.drawLine(cx, cy - arm / 2, cx, cy + arm / 2, paint)
        }
    }
}
