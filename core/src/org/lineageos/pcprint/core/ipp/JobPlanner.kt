package org.lineageos.pcprint.core.ipp

/** Formats the app can send, best first. */
enum class DocumentFormat(val mime: String) {
    PDF("application/pdf"),
    PWG_RASTER("image/pwg-raster"),
    URF("image/urf"),
}

/** print-quality values. */
object Quality {
    const val DRAFT = 3
    const val NORMAL = 4
    const val HIGH = 5
}

object Sides {
    const val ONE = "one-sided"
    const val LONG_EDGE = "two-sided-long-edge"
    const val SHORT_EDGE = "two-sided-short-edge"
}

/**
 * What the person asked for in the print dialog (or for the test page). There is no orientation: the
 * pages of the PDF already have it, printers turn PDF pages to fit the paper, and the rasterizer turns
 * raster pages itself.
 */
data class PrintOptions(
    val media: String,
    val isColor: Boolean,
    val sides: String,
    val quality: Int?,
    val copies: Int,
)

/** How to rasterize when the printer takes no PDF. */
data class RasterPlan(
    val format: DocumentFormat,
    val dpi: Int,
    val isColor: Boolean,
    val sides: String,
    val sheetBack: String,
    val quality: Int,
)

/**
 * The format, the ticket, and how many copies the document itself must hold (when the printer cannot
 * make copies of the format on its own).
 */
data class JobPlan(val format: DocumentFormat, val attributes: List<IppAttribute>, val raster: RasterPlan?, val documentCopies: Int)

class UnsupportedFormatException : Exception("the printer takes no PDF, PWG raster or Apple raster")

object JobPlanner {
    private const val DEFAULT_DPI = 300

    /** Back side transforms of Apple raster (urf-supported DM1 to DM4). */
    private val URF_SHEET_BACK: Map<String, String> = mapOf("DM1" to "normal", "DM2" to "flipped", "DM3" to "rotated", "DM4" to "manual-tumble")

    private val FORMAT_RULES: List<Pair<DocumentFormat, (PrinterDescription) -> Boolean>> = listOf(
        DocumentFormat.PDF to { d -> DocumentFormat.PDF.mime in d.formats },
        DocumentFormat.PWG_RASTER to { d -> DocumentFormat.PWG_RASTER.mime in d.formats },
        DocumentFormat.URF to { d -> DocumentFormat.URF.mime in d.formats || d.urf.isNotEmpty() },
    )

    fun chooseFormat(description: PrinterDescription): DocumentFormat =
        FORMAT_RULES.firstOrNull { (_, accepts) -> accepts(description) }?.first ?: throw UnsupportedFormatException()

    fun plan(description: PrinterDescription, options: PrintOptions): JobPlan {
        val format = chooseFormat(description)
        // Printers make copies of a PDF; of a raster stream many cannot (they cannot read it twice) and
        // ignore "copies" (an Epson answers Validate-Job with ok-ignored), so raster copies are in the stream.
        val canCopy = format == DocumentFormat.PDF && options.copies > 1 && description.copiesMax >= options.copies
        val attributes = buildList {
            if (canCopy) add(integer("copies", options.copies))
            pick(options.sides, description.sides)?.let { add(keyword("sides", it)) }
            colorModeFor(description, options)?.let { add(keyword("print-color-mode", it)) }
            options.quality?.takeIf { it in description.qualities }?.let { add(enumOf("print-quality", it)) }
            add(keyword("media", options.media))
            if (format == DocumentFormat.PDF && "fit" in description.scalings) add(keyword("print-scaling", "fit"))
        }
        val raster = if (format == DocumentFormat.PDF) null else rasterPlan(description, options, format)
        return JobPlan(format, attributes, raster, if (canCopy) 1 else options.copies)
    }

    private fun pick(value: String, supported: List<String>): String? = value.takeIf { it in supported }

    private fun colorModeFor(description: PrinterDescription, options: PrintOptions): String? {
        val wanted = if (options.isColor) "color" else "monochrome"
        return wanted.takeIf { it in description.colorModes }
    }

    private fun rasterPlan(description: PrinterDescription, options: PrintOptions, format: DocumentFormat): RasterPlan {
        val quality = options.quality ?: description.qualityDefault ?: Quality.NORMAL
        val isUrf = format == DocumentFormat.URF
        val dpis = if (isUrf) urfResolutions(description.urf) else description.rasterResolutions.map { it.dpi }
        val canColor = if (isUrf) description.urf.any { it.startsWith("SRGB24") || it.startsWith("RGB24") } else "srgb_8" in description.rasterTypes
        val sheetBack = if (isUrf) urfSheetBack(description.urf) else description.rasterSheetBack ?: "normal"
        return RasterPlan(
            format = format,
            dpi = chooseDpi(dpis, quality),
            isColor = options.isColor && canColor,
            sides = pick(options.sides, description.sides) ?: Sides.ONE,
            sheetBack = sheetBack,
            quality = quality,
        )
    }

    /** "RS300-600" lists the resolutions of Apple raster. */
    private fun urfResolutions(urf: List<String>): List<Int> =
        urf.firstOrNull { it.startsWith("RS") }?.removePrefix("RS")?.split('-')?.mapNotNull { it.toIntOrNull() }.orEmpty()

    private fun urfSheetBack(urf: List<String>): String = urf.firstNotNullOfOrNull { URF_SHEET_BACK[it] } ?: "normal"

    /** Draft takes the lowest, high the highest up to 600, normal 300 or the closest to it. */
    fun chooseDpi(dpis: List<Int>, quality: Int): Int {
        if (dpis.isEmpty()) return DEFAULT_DPI
        val choosers: Map<Int, (List<Int>) -> Int> = mapOf(
            Quality.DRAFT to { list -> list.min() },
            Quality.HIGH to { list -> list.filter { it <= 600 }.maxOrNull() ?: list.min() },
        )
        val chooser = choosers[quality] ?: { list -> list.minBy { kotlin.math.abs(it - DEFAULT_DPI) } }
        return chooser(dpis)
    }

    private fun integer(name: String, value: Int) = IppAttribute(IppTag.INTEGER, name, listOf(IppValue.Integer(value)))

    private fun enumOf(name: String, value: Int) = IppAttribute(IppTag.ENUM, name, listOf(IppValue.Integer(value)))

    private fun keyword(name: String, value: String) = IppAttribute(IppTag.KEYWORD, name, listOf(IppValue.Text(value)))
}

/**
 * The page sequence of a rasterized job: pages repeated for each copy the printer cannot make, with a
 * blank back side between copies of a two-sided job with an odd page count (null is a blank page).
 */
object PageSequence {
    fun build(pageCount: Int, copies: Int, isTwoSided: Boolean): List<Int?> {
        val one: List<Int?> = (0 until pageCount).toList()
        val needsBlank = isTwoSided && pageCount % 2 == 1
        return (1..copies).flatMap { copy -> if (needsBlank && copy < copies) one + null else one }
    }
}

/**
 * How the back side of a two-sided raster page is turned before it is sent (PWG 5102.4, the
 * pwg-raster-document-sheet-back values): -1 flips that direction.
 */
object SheetBack {
    data class Transform(val crossFeed: Int, val feed: Int)

    private val NONE = Transform(1, 1)
    private val ROTATED = Transform(-1, -1)

    private val LONG_EDGE: Map<String, Transform> = mapOf(
        "normal" to NONE, "flipped" to Transform(1, -1), "rotated" to ROTATED, "manual-tumble" to NONE,
    )
    private val SHORT_EDGE: Map<String, Transform> = mapOf(
        "normal" to ROTATED, "flipped" to Transform(-1, 1), "rotated" to NONE, "manual-tumble" to ROTATED,
    )
    private val BY_SIDES: Map<String, Map<String, Transform>> = mapOf(Sides.LONG_EDGE to LONG_EDGE, Sides.SHORT_EDGE to SHORT_EDGE)

    /** pageIndex counts from 0: odd pages are back sides. */
    fun transformFor(sides: String, sheetBack: String, pageIndex: Int): Transform {
        if (pageIndex % 2 == 0) return NONE
        return BY_SIDES[sides]?.get(sheetBack) ?: NONE
    }
}
