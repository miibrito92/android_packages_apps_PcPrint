package org.lineageos.pcprint.core

import org.lineageos.pcprint.core.escl.ColorMode
import org.lineageos.pcprint.core.escl.InputCaps
import org.lineageos.pcprint.core.escl.ScanRegion
import org.lineageos.pcprint.core.escl.ScanSource
import org.lineageos.pcprint.core.escl.ScannerCaps

/** What the person keeps: one PDF with every page, or one image per page. */
enum class SaveFormat(val mime: String, val extension: String) {
    PDF("application/pdf", "pdf"),
    JPEG("image/jpeg", "jpg"),
    PNG("image/png", "png"),
}

/** The area to scan: the whole glass, a paper size, or what was marked on the preview. */
enum class AreaPreset(val widthMm: Double, val heightMm: Double) {
    FULL(0.0, 0.0),
    A4(210.0, 297.0),
    LETTER(215.9, 279.4),
    A5(148.0, 210.0),
    PHOTO_10X15(100.0, 150.0),
    CUSTOM(0.0, 0.0),
}

/** The marked area of the preview, as fractions (0 to 1) of the glass. */
data class Selection(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val isUsable: Boolean get() = right - left > MIN_FRACTION && bottom - top > MIN_FRACTION

    fun normalized(): Selection = Selection(
        minOf(left, right).coerceIn(0f, 1f), minOf(top, bottom).coerceIn(0f, 1f),
        maxOf(left, right).coerceIn(0f, 1f), maxOf(top, bottom).coerceIn(0f, 1f),
    )

    companion object {
        private const val MIN_FRACTION = 0.02f
        val ALL = Selection(0f, 0f, 1f, 1f)
    }
}

data class ScanChoices(
    val source: ScanSource,
    val colorMode: ColorMode,
    val resolution: Int,
    val saveFormat: SaveFormat,
    val area: AreaPreset,
    val selection: Selection = Selection.ALL,
)

object ScanPlanner {
    private const val UNITS_PER_INCH = 300.0
    private const val MM_PER_INCH = 25.4
    const val PREVIEW_RESOLUTION = 75

    /** The best transfer format: JPEG for photos and color, PNG for black and white when the scanner has it. */
    fun transferFormat(caps: InputCaps, colorMode: ColorMode): String {
        val preferred = if (colorMode == ColorMode.BLACK_WHITE) listOf("image/png", "image/jpeg") else listOf("image/jpeg", "image/png")
        return (preferred + "application/pdf").firstOrNull { it in caps.formats } ?: caps.formats.first()
    }

    fun regionFor(caps: InputCaps, choices: ScanChoices): ScanRegion {
        val full = ScanRegion(0, 0, caps.maxWidth, caps.maxHeight)
        if (choices.area == AreaPreset.FULL) return full
        if (choices.area == AreaPreset.CUSTOM) return regionOf(caps, choices.selection.normalized())
        val width = (choices.area.widthMm / MM_PER_INCH * UNITS_PER_INCH).toInt().coerceIn(caps.minWidth, caps.maxWidth)
        val height = (choices.area.heightMm / MM_PER_INCH * UNITS_PER_INCH).toInt().coerceIn(caps.minHeight, caps.maxHeight)
        return ScanRegion(0, 0, width, height)
    }

    private fun regionOf(caps: InputCaps, s: Selection): ScanRegion {
        val x = (s.left * caps.maxWidth).toInt()
        val y = (s.top * caps.maxHeight).toInt()
        val width = ((s.right - s.left) * caps.maxWidth).toInt().coerceIn(caps.minWidth, caps.maxWidth - x)
        val height = ((s.bottom - s.top) * caps.maxHeight).toInt().coerceIn(caps.minHeight, caps.maxHeight - y)
        return ScanRegion(x, y, width, height)
    }

    /** The resolution closest to what was asked that the source offers. */
    fun closestResolution(caps: InputCaps, wanted: Int): Int = caps.resolutions.minByOrNull { kotlin.math.abs(it - wanted) } ?: wanted

    /** Sensible first choices for a scanner: the glass, color, 300 dpi, PDF, the whole area. */
    fun defaultsFor(caps: ScannerCaps): ScanChoices? {
        val source = listOf(ScanSource.FLATBED, ScanSource.FEEDER, ScanSource.FEEDER_DUPLEX).firstOrNull { it in caps.sources } ?: return null
        val input = caps.sources.getValue(source)
        return ScanChoices(
            source = source,
            colorMode = input.colorModes.firstOrNull { it == ColorMode.COLOR } ?: input.colorModes.first(),
            resolution = closestResolution(input, 300),
            saveFormat = SaveFormat.PDF,
            area = AreaPreset.FULL,
        )
    }

    /** Fits the choices to another source (the feeder may lack some modes or resolutions). */
    fun fitTo(caps: InputCaps, choices: ScanChoices): ScanChoices = choices.copy(
        colorMode = choices.colorMode.takeIf { it in caps.colorModes } ?: caps.colorModes.first(),
        resolution = closestResolution(caps, choices.resolution),
    )
}

/** The scanned pages kept for saving, in order. Pure list operations; the images live in the app. */
data class PageList<T>(val pages: List<T> = emptyList()) {
    fun add(items: List<T>) = PageList(pages + items)

    fun remove(index: Int) = PageList(pages.filterIndexed { i, _ -> i != index })

    fun move(from: Int, to: Int): PageList<T> {
        if (from !in pages.indices || to !in pages.indices || from == to) return this
        val list = pages.toMutableList()
        list.add(to, list.removeAt(from))
        return PageList(list)
    }

    fun replace(index: Int, item: T) = PageList(pages.mapIndexed { i, p -> if (i == index) item else p })

    val isEmpty: Boolean get() = pages.isEmpty()
}

/** File names for saved scans: Scan 2026-11-27 14.05.pdf, and Scan ... (2).jpg for more pages. */
object ScanNames {
    fun base(year: Int, month: Int, day: Int, hour: Int, minute: Int): String =
        "Scan %04d-%02d-%02d %02d.%02d".format(year, month, day, hour, minute)

    fun forPage(base: String, index: Int, count: Int, format: SaveFormat): String =
        if (count <= 1) "$base.${format.extension}" else "$base (${index + 1}).${format.extension}"
}
