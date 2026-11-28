package org.lineageos.pcprint.core.raster

import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.OutputStream
import java.nio.ByteBuffer

/** One page of 8-bit gray (1 byte a pixel) or sRGB (3 bytes a pixel) rows. */
data class RasterPage(
    val width: Int,
    val height: Int,
    val dpi: Int,
    val isColor: Boolean,
    val sides: String,
    val quality: Int,
    val mediaName: String,
    val crossFeed: Int = 1,
    val feed: Int = 1,
) {
    val bytesPerPixel: Int get() = if (isColor) 3 else 1
    val bytesPerLine: Int get() = width * bytesPerPixel
    val isTwoSided: Boolean get() = sides != "one-sided"
    val isTumble: Boolean get() = sides == "two-sided-short-edge"
}

/** Streams pages row by row, top to bottom. */
interface RasterWriter : Closeable {
    fun startPage(page: RasterPage)

    fun writeRow(row: ByteArray)

    fun endPage()
}

/**
 * The run-length compression of PWG raster and Apple raster: each line starts with a repeat count for
 * identical lines (0 to 255 means 1 to 256), then runs of pixels: 0 to 127 repeats the next pixel 1 to
 * 128 times, 257-n (129 to 255) is followed by n different pixels.
 */
class RowCompressor(private val out: OutputStream) {
    private var previous: ByteArray? = null
    private var repeats = 0
    private var bytesPerPixel = 1

    fun start(bytesPerPixel: Int) {
        this.bytesPerPixel = bytesPerPixel
        previous = null
        repeats = 0
    }

    fun add(row: ByteArray) {
        val last = previous
        if (last != null && repeats < MAX_LINE_REPEAT && last.contentEquals(row)) {
            repeats++
            return
        }
        flush()
        previous = row.copyOf()
        repeats = 1
    }

    fun flush() {
        val last = previous ?: return
        out.write(repeats - 1)
        out.write(encodeLine(last, bytesPerPixel))
        previous = null
        repeats = 0
    }

    companion object {
        private const val MAX_LINE_REPEAT = 256
        private const val MAX_RUN = 128

        fun encodeLine(row: ByteArray, bpp: Int): ByteArray {
            val pixels = row.size / bpp
            val out = ByteArrayOutputStream(row.size + row.size / MAX_RUN + 2)
            var i = 0
            while (i < pixels) {
                val run = countRun(row, bpp, i, pixels)
                if (run > 1) {
                    out.write(run - 1)
                    out.write(row, i * bpp, bpp)
                    i += run
                    continue
                }
                val literal = countLiteral(row, bpp, i, pixels)
                out.write(if (literal == 1) 0 else 257 - literal)
                out.write(row, i * bpp, literal * bpp)
                i += literal
            }
            return out.toByteArray()
        }

        private fun isSame(row: ByteArray, bpp: Int, a: Int, b: Int): Boolean {
            for (k in 0 until bpp) if (row[a * bpp + k] != row[b * bpp + k]) return false
            return true
        }

        private fun countRun(row: ByteArray, bpp: Int, start: Int, pixels: Int): Int {
            var n = 1
            while (start + n < pixels && n < MAX_RUN && isSame(row, bpp, start, start + n)) n++
            return n
        }

        /** Pixels up to the start of the next run (two equal neighbors), at most 128. */
        private fun countLiteral(row: ByteArray, bpp: Int, start: Int, pixels: Int): Int {
            var n = 1
            while (start + n < pixels && n < MAX_RUN && !(start + n + 1 < pixels && isSame(row, bpp, start + n, start + n + 1))) n++
            return n
        }
    }
}

/** PWG raster (PWG 5102.4): "RaS2", then a 1796-byte header and compressed rows for each page. */
class PwgRasterWriter(private val out: OutputStream, private val totalPages: Int) : RasterWriter {
    private val rows = RowCompressor(out)

    init {
        out.write("RaS2".toByteArray(Charsets.US_ASCII))
    }

    override fun startPage(page: RasterPage) {
        out.write(header(page))
        rows.start(page.bytesPerPixel)
    }

    override fun writeRow(row: ByteArray) = rows.add(row)

    override fun endPage() = rows.flush()

    override fun close() = out.flush()

    private fun header(page: RasterPage): ByteArray {
        val b = ByteBuffer.allocate(HEADER_SIZE)
        putString(b, 0, "PwgRaster")
        b.putInt(272, if (page.isTwoSided) 1 else 0)
        b.putInt(276, page.dpi)
        b.putInt(280, page.dpi)
        b.putInt(340, 1)
        b.putInt(352, page.width * POINTS_PER_INCH / page.dpi)
        b.putInt(356, page.height * POINTS_PER_INCH / page.dpi)
        b.putInt(368, if (page.isTumble) 1 else 0)
        b.putInt(372, page.width)
        b.putInt(376, page.height)
        b.putInt(384, 8)
        b.putInt(388, page.bytesPerPixel * 8)
        b.putInt(392, page.bytesPerLine)
        b.putInt(396, 0)
        b.putInt(400, if (page.isColor) COLOR_SPACE_SRGB else COLOR_SPACE_SGRAY)
        b.putInt(420, page.bytesPerPixel)
        b.putInt(452, totalPages)
        b.putInt(456, page.crossFeed)
        b.putInt(460, page.feed)
        b.putInt(464, 0)
        b.putInt(468, 0)
        b.putInt(472, page.width)
        b.putInt(476, page.height)
        b.putInt(480, WHITE)
        b.putInt(484, page.quality)
        putString(b, 1732, page.mediaName)
        return b.array()
    }

    private fun putString(b: ByteBuffer, offset: Int, text: String) {
        val bytes = text.toByteArray(Charsets.US_ASCII).take(STRING_FIELD - 1).toByteArray()
        bytes.forEachIndexed { i, v -> b.put(offset + i, v) }
    }

    companion object {
        const val HEADER_SIZE = 1796
        private const val STRING_FIELD = 64
        private const val POINTS_PER_INCH = 72
        private const val COLOR_SPACE_SGRAY = 18
        private const val COLOR_SPACE_SRGB = 19
        private const val WHITE = 0x00ffffff
    }
}

/** Apple raster ("UNIRAST"): a page count, then a 32-byte header and compressed rows for each page. */
class UrfWriter(private val out: OutputStream, totalPages: Int) : RasterWriter {
    private val rows = RowCompressor(out)

    init {
        out.write("UNIRAST".toByteArray(Charsets.US_ASCII))
        out.write(0)
        out.write(ByteBuffer.allocate(4).putInt(totalPages).array())
    }

    override fun startPage(page: RasterPage) {
        val b = ByteBuffer.allocate(PAGE_HEADER)
        b.put(0, (page.bytesPerPixel * 8).toByte())
        b.put(1, (if (page.isColor) COLOR_SPACE_SRGB else COLOR_SPACE_SGRAY).toByte())
        b.put(2, duplexOf(page).toByte())
        b.put(3, page.quality.toByte())
        b.putInt(12, page.width)
        b.putInt(16, page.height)
        b.putInt(20, page.dpi)
        out.write(b.array())
        rows.start(page.bytesPerPixel)
    }

    override fun writeRow(row: ByteArray) = rows.add(row)

    override fun endPage() = rows.flush()

    override fun close() = out.flush()

    private fun duplexOf(page: RasterPage): Int = when {
        !page.isTwoSided -> DUPLEX_NONE
        page.isTumble -> DUPLEX_SHORT_EDGE
        else -> DUPLEX_LONG_EDGE
    }

    companion object {
        private const val PAGE_HEADER = 32
        private const val COLOR_SPACE_SGRAY = 0
        private const val COLOR_SPACE_SRGB = 1
        private const val DUPLEX_NONE = 1
        private const val DUPLEX_SHORT_EDGE = 2
        private const val DUPLEX_LONG_EDGE = 3
    }
}

/** ARGB pixels (Android's Bitmap.getPixels) to raster rows. */
object PixelRows {
    fun toGray(argb: IntArray, offset: Int, width: Int, out: ByteArray) {
        for (x in 0 until width) {
            val p = argb[offset + x]
            val r = p shr 16 and 0xff
            val g = p shr 8 and 0xff
            val b = p and 0xff
            out[x] = ((r * 299 + g * 587 + b * 114) / 1000).toByte()
        }
    }

    fun toRgb(argb: IntArray, offset: Int, width: Int, out: ByteArray) {
        for (x in 0 until width) {
            val p = argb[offset + x]
            out[x * 3] = (p shr 16).toByte()
            out[x * 3 + 1] = (p shr 8).toByte()
            out[x * 3 + 2] = p.toByte()
        }
    }

    /** Mirrors a row in place (the cross-feed flip of a back side). */
    fun mirror(row: ByteArray, bpp: Int) {
        val pixels = row.size / bpp
        for (i in 0 until pixels / 2) {
            val j = pixels - 1 - i
            for (k in 0 until bpp) {
                val t = row[i * bpp + k]
                row[i * bpp + k] = row[j * bpp + k]
                row[j * bpp + k] = t
            }
        }
    }
}
