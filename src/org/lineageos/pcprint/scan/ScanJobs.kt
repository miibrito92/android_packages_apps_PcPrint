package org.lineageos.pcprint.scan

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import java.io.File
import java.io.IOException
import java.util.UUID
import org.lineageos.pcprint.Connections
import org.lineageos.pcprint.core.ScanChoices
import org.lineageos.pcprint.core.ScanPlanner
import org.lineageos.pcprint.core.ScannerEntry
import org.lineageos.pcprint.core.escl.ColorMode
import org.lineageos.pcprint.core.escl.EsclClient
import org.lineageos.pcprint.core.escl.NoMorePagesException
import org.lineageos.pcprint.core.escl.ScanSettings
import org.lineageos.pcprint.core.escl.ScanSource
import org.lineageos.pcprint.core.escl.ScannedDocument
import org.lineageos.pcprint.core.escl.ScannerCaps

/**
 * A scanned page: the full image in the app's cache and a small copy for the screen. [rotation] is in
 * quarter turns, applied when saving.
 */
data class ScanPage(
    val id: String,
    val file: File,
    val type: String,
    val thumbnail: Bitmap,
    val width: Int,
    val height: Int,
    val dpi: Int,
    val rotation: Int = 0,
) {
    val isTurned: Boolean get() = rotation % 2 == 1
}

/** The job ended before the first page: an empty document feeder, most of the time. */
class NoPagesException : IOException("the scanner sent no page")

/** Scans with eSCL: the preview (low resolution, the whole glass) and the real scan, page by page. */
class ScanJobs(private val connections: Connections, private val pagesDir: File) {
    fun capabilities(entry: ScannerEntry): ScannerCaps = connections.withScanner(entry) { it.capabilities() }

    /** The whole glass at a low resolution, to mark the area to scan. */
    fun preview(entry: ScannerEntry, caps: ScannerCaps, choices: ScanChoices): Bitmap {
        val input = caps.sources[ScanSource.FLATBED] ?: caps.sources.getValue(choices.source)
        val source = if (caps.sources.containsKey(ScanSource.FLATBED)) ScanSource.FLATBED else choices.source
        val settings = ScanSettings(
            source = source,
            colorMode = input.colorModes.firstOrNull { it == ColorMode.COLOR } ?: input.colorModes.first(),
            resolution = ScanPlanner.closestResolution(input, ScanPlanner.PREVIEW_RESOLUTION),
            format = ScanPlanner.transferFormat(input, ColorMode.COLOR),
            region = org.lineageos.pcprint.core.escl.ScanRegion(0, 0, input.maxWidth, input.maxHeight),
        )
        return connections.withScanner(entry) { client ->
            val job = client.createJob(settings)
            try {
                decodeDocument(client.nextDocument(job), settings.resolution).first()
            } finally {
                client.deleteJob(job)
            }
        }
    }

    /** Scans every page the source gives (one on the glass), handing each over as soon as it arrives. */
    fun scan(entry: ScannerEntry, caps: ScannerCaps, choices: ScanChoices, isCancelled: () -> Boolean, onPage: (ScanPage) -> Unit) {
        val input = caps.sources.getValue(choices.source)
        val settings = ScanSettings(
            source = choices.source,
            colorMode = choices.colorMode,
            resolution = choices.resolution,
            format = ScanPlanner.transferFormat(input, choices.colorMode),
            region = ScanPlanner.regionFor(input, choices),
        )
        connections.withScanner(entry) { client -> runJob(client, settings, isCancelled, onPage) }
    }

    private fun runJob(client: EsclClient, settings: ScanSettings, isCancelled: () -> Boolean, onPage: (ScanPage) -> Unit) {
        val job = client.createJob(settings)
        try {
            var count = 0
            while (!isCancelled()) {
                val document = try {
                    client.nextDocument(job)
                } catch (e: NoMorePagesException) {
                    if (count == 0) throw NoPagesException()
                    break
                }
                pagesOf(document, settings.resolution).forEach(onPage)
                count++
                if (settings.source == ScanSource.FLATBED) break
            }
        } finally {
            client.deleteJob(job)
        }
    }

    /** Images are kept as they came; a PDF from the scanner is split into one PNG per page. */
    private fun pagesOf(document: ScannedDocument, dpi: Int): List<ScanPage> {
        if (document.type != PDF) return listOf(savePage(document.bytes, document.type, dpi))
        return decodeDocument(document, dpi).map { bitmap ->
            val bytes = java.io.ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
            bitmap.recycle()
            savePage(bytes, PNG, dpi)
        }
    }

    private fun savePage(bytes: ByteArray, type: String, dpi: Int): ScanPage {
        val id = UUID.randomUUID().toString()
        val file = File(pagesDir.apply { mkdirs() }, id)
        file.writeBytes(bytes)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        if (bounds.outWidth <= 0) {
            file.delete()
            throw IOException("the scanner sent an image that cannot be read")
        }
        val thumbnail = Images.decodeScaled(file, THUMBNAIL_SIZE) ?: throw IOException("cannot read the page")
        return ScanPage(id, file, type, thumbnail, bounds.outWidth, bounds.outHeight, dpi)
    }

    private fun decodeDocument(document: ScannedDocument, dpi: Int): List<Bitmap> {
        if (document.type != PDF) {
            return listOf(BitmapFactory.decodeByteArray(document.bytes, 0, document.bytes.size) ?: throw IOException("cannot read the preview"))
        }
        val file = File.createTempFile("scan", ".pdf", pagesDir.apply { mkdirs() })
        try {
            file.writeBytes(document.bytes)
            return renderPdf(file, dpi)
        } finally {
            file.delete()
        }
    }

    private fun renderPdf(file: File, dpi: Int): List<Bitmap> =
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
            PdfRenderer(fd).use { renderer ->
                (0 until renderer.pageCount).map { index ->
                    renderer.openPage(index).use { page ->
                        val scale = dpi / 72f
                        val bitmap = Bitmap.createBitmap((page.width * scale).toInt(), (page.height * scale).toInt(), Bitmap.Config.ARGB_8888)
                        bitmap.eraseColor(Color.WHITE)
                        page.render(bitmap, null, Matrix().apply { setScale(scale, scale) }, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        bitmap
                    }
                }
            }
        }

    companion object {
        const val PDF = "application/pdf"
        const val PNG = "image/png"
        private const val THUMBNAIL_SIZE = 480
    }
}

object Images {
    /** A copy whose longer side is at most [maxSide] pixels. */
    fun decodeScaled(file: File, maxSide: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        val longer = maxOf(bounds.outWidth, bounds.outHeight)
        if (longer <= 0) return null
        var sample = 1
        while (longer / (sample * 2) >= maxSide) sample *= 2
        return BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    fun rotate(bitmap: Bitmap, quarterTurns: Int): Bitmap {
        if (quarterTurns % 4 == 0) return bitmap
        val matrix = Matrix().apply { setRotate(90f * quarterTurns) }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    }
}
