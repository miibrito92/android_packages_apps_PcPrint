package org.lineageos.pcprint.scan

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.time.LocalDateTime
import org.lineageos.pcprint.core.SaveFormat
import org.lineageos.pcprint.core.ScanNames

/** Where saved scans went: the first item is what to open. */
class SavedScan(val uris: List<Uri>, val folder: String, val format: SaveFormat)

/**
 * Writes the pages as one PDF in Documents/Scans or as images in Pictures/Scans, through MediaStore for
 * the user the app runs as; or into the cache to share without keeping a copy.
 */
class ScanOutput(private val context: Context) {
    private val shareDir get() = File(context.cacheDir, "shared").apply { mkdirs() }

    fun save(pages: List<ScanPage>, format: SaveFormat): SavedScan {
        val base = baseName()
        val target = TARGETS.getValue(format)
        val uris = if (format == SaveFormat.PDF) {
            listOf(insert(target, "$base.pdf", format.mime) { writePdf(pages, it) })
        } else {
            pages.mapIndexed { i, page ->
                insert(target, ScanNames.forPage(base, i, pages.size, format), format.mime) { writeImage(page, format, it) }
            }
        }
        return SavedScan(uris, target.folder, format)
    }

    /** Files in the cache for the share sheet; ShareProvider serves them. */
    fun writeForSharing(pages: List<ScanPage>, format: SaveFormat): List<File> {
        shareDir.listFiles()?.forEach { it.delete() }
        val base = baseName()
        if (format == SaveFormat.PDF) return listOf(File(shareDir, "$base.pdf").also { file -> file.outputStream().use { writePdf(pages, it) } })
        return pages.mapIndexed { i, page ->
            File(shareDir, ScanNames.forPage(base, i, pages.size, format)).also { file -> file.outputStream().use { writeImage(page, format, it) } }
        }
    }

    private fun baseName(): String {
        val now = LocalDateTime.now()
        return ScanNames.base(now.year, now.monthValue, now.dayOfMonth, now.hour, now.minute)
    }

    private class Target(val collection: Uri, val folder: String)

    private fun insert(target: Target, name: String, mime: String, write: (OutputStream) -> Unit): Uri {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, target.folder)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(target.collection, values) ?: throw IOException("cannot create $name")
        try {
            resolver.openOutputStream(uri)?.use(write) ?: throw IOException("cannot write $name")
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            return uri
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
    }

    /** One page per scan, each the size of the paper it came from (pixels at the scan's dpi). */
    private fun writePdf(pages: List<ScanPage>, out: OutputStream) {
        val document = PdfDocument()
        try {
            pages.forEachIndexed { index, page ->
                val bitmap = Images.rotate(Images.decodeScaled(page.file, PDF_MAX_SIDE) ?: throw IOException("cannot read a page"), page.rotation)
                val width = (if (page.isTurned) page.height else page.width) * POINTS_PER_INCH / page.dpi
                val height = (if (page.isTurned) page.width else page.height) * POINTS_PER_INCH / page.dpi
                val pdfPage = document.startPage(PdfDocument.PageInfo.Builder(width.coerceAtLeast(1), height.coerceAtLeast(1), index + 1).create())
                pdfPage.canvas.drawBitmap(bitmap, Rect(0, 0, bitmap.width, bitmap.height), RectF(0f, 0f, width.toFloat(), height.toFloat()), Paint(Paint.FILTER_BITMAP_FLAG))
                document.finishPage(pdfPage)
                bitmap.recycle()
            }
            document.writeTo(out)
        } finally {
            document.close()
        }
    }

    /** The scanner's own bytes when nothing changes; decoded, turned and encoded again otherwise. */
    private fun writeImage(page: ScanPage, format: SaveFormat, out: OutputStream) {
        if (page.rotation % 4 == 0 && page.type == format.mime) {
            page.file.inputStream().use { it.copyTo(out) }
            return
        }
        val bitmap = Images.rotate(android.graphics.BitmapFactory.decodeFile(page.file.path) ?: throw IOException("cannot read a page"), page.rotation)
        bitmap.compress(COMPRESS.getValue(format), QUALITY, out)
        bitmap.recycle()
    }

    companion object {
        private const val POINTS_PER_INCH = 72
        private const val PDF_MAX_SIDE = 4200
        private const val QUALITY = 92
        private val COMPRESS = mapOf(SaveFormat.JPEG to Bitmap.CompressFormat.JPEG, SaveFormat.PNG to Bitmap.CompressFormat.PNG)
        private val TARGETS: Map<SaveFormat, Target> = mapOf(
            SaveFormat.PDF to Target(MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), "${Environment.DIRECTORY_DOCUMENTS}/Scans"),
            SaveFormat.JPEG to Target(MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), "${Environment.DIRECTORY_PICTURES}/Scans"),
            SaveFormat.PNG to Target(MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), "${Environment.DIRECTORY_PICTURES}/Scans"),
        )
    }
}
