package org.lineageos.pcprint.print

import android.print.PrintAttributes
import android.print.PrintAttributes.MediaSize
import android.print.PrinterCapabilitiesInfo
import android.print.PrinterId
import org.lineageos.pcprint.core.ipp.IppValue
import org.lineageos.pcprint.core.ipp.MediaNames
import org.lineageos.pcprint.core.ipp.PrinterDescription
import org.lineageos.pcprint.core.ipp.Sides
import org.lineageos.pcprint.core.ipp.hundredthsOfMmToMils

/** A printer's description in the print framework's terms, and the job options back in IPP's. */
object Capabilities {
    /** PWG names of the sizes Android knows by name; other sizes get their own MediaSize. */
    private val KNOWN_SIZES: Map<String, MediaSize> = mapOf(
        "iso_a3_297x420mm" to MediaSize.ISO_A3,
        "iso_a4_210x297mm" to MediaSize.ISO_A4,
        "iso_a5_148x210mm" to MediaSize.ISO_A5,
        "iso_a6_105x148mm" to MediaSize.ISO_A6,
        "iso_b5_176x250mm" to MediaSize.ISO_B5,
        "iso_c5_162x229mm" to MediaSize.ISO_C5,
        "iso_c6_114x162mm" to MediaSize.ISO_C6,
        "jis_b5_182x257mm" to MediaSize.JIS_B5,
        "na_letter_8.5x11in" to MediaSize.NA_LETTER,
        "na_legal_8.5x14in" to MediaSize.NA_LEGAL,
        "na_ledger_11x17in" to MediaSize.NA_LEDGER,
        "na_executive_7.25x10.5in" to MediaSize("na_executive_7.25x10.5in", "Executive", 7250, 10500),
        "na_govt-letter_8x10in" to MediaSize.NA_GOVT_LETTER,
        "na_index-4x6_4x6in" to MediaSize.NA_INDEX_4X6,
        "na_index-5x8_5x8in" to MediaSize.NA_INDEX_5X8,
        "na_index-3x5_3x5in" to MediaSize.NA_INDEX_3X5,
        "na_monarch_3.875x7.5in" to MediaSize.NA_MONARCH,
        "na_foolscap_8.5x13in" to MediaSize.NA_FOOLSCAP,
        "oe_photo-l_3.5x5in" to MediaSize.JPN_OE_PHOTO_L,
        "na_5x7_5x7in" to MediaSize("na_5x7_5x7in", "5 x 7 in", 5000, 7000),
    )
    private val PWG_BY_ID: Map<String, String> = KNOWN_SIZES.entries.associate { (name, size) -> size.id to name }
    private val PREFERRED_DEFAULTS = listOf("iso_a4_210x297mm", "na_letter_8.5x11in")
    private const val DEFAULT_DPI = 300

    fun mediaSizeOf(name: String): MediaSize? {
        KNOWN_SIZES[name]?.let { return it }
        val dims = MediaNames.parse(name) ?: return null
        return MediaSize(name, MediaNames.labelOf(name), dims.widthMils, dims.heightMils)
    }

    /** The PWG name a print job's size goes to the printer with. */
    fun pwgNameOf(size: MediaSize): String = PWG_BY_ID[size.asPortrait().id] ?: PWG_BY_ID[size.id] ?: size.asPortrait().id

    fun build(id: PrinterId, d: PrinterDescription): PrinterCapabilitiesInfo {
        val builder = PrinterCapabilitiesInfo.Builder(id)
        val media = d.media.ifEmpty { PREFERRED_DEFAULTS }
        val default = d.mediaDefault?.takeIf { it in media } ?: PREFERRED_DEFAULTS.firstOrNull { it in media } ?: media.first()
        media.mapNotNull { name -> mediaSizeOf(name)?.let { name to it } }.distinctBy { it.second.id }.forEach { (name, size) ->
            builder.addMediaSize(size, name == default)
        }
        val resolutions = (d.resolutions.ifEmpty { d.rasterResolutions }).ifEmpty { listOf(IppValue.Resolution(DEFAULT_DPI, DEFAULT_DPI, IppValue.Resolution.UNITS_DPI)) }
        val defaultResolution = d.resolutionDefault?.takeIf { it in resolutions } ?: resolutions.first()
        resolutions.distinctBy { it.dpi }.forEach { r ->
            builder.addResolution(PrintAttributes.Resolution("${r.dpi}", "${r.dpi} dpi", r.dpi, r.dpi), r.dpi == defaultResolution.dpi)
        }
        val margins = d.margins
        builder.setMinMargins(
            PrintAttributes.Margins(
                hundredthsOfMmToMils(margins.left), hundredthsOfMmToMils(margins.top),
                hundredthsOfMmToMils(margins.right), hundredthsOfMmToMils(margins.bottom),
            ),
        )
        val (colors, defaultColor) = colorModesOf(d)
        builder.setColorModes(colors, defaultColor)
        val (duplex, defaultDuplex) = duplexModesOf(d)
        builder.setDuplexModes(duplex, defaultDuplex)
        return builder.build()
    }

    private fun colorModesOf(d: PrinterDescription): Pair<Int, Int> {
        val mono = PrintAttributes.COLOR_MODE_MONOCHROME
        if (!d.isColor) return mono to mono
        val all = PrintAttributes.COLOR_MODE_COLOR or mono
        return all to (if (d.colorModeDefault == "monochrome") mono else PrintAttributes.COLOR_MODE_COLOR)
    }

    private val DUPLEX_BY_SIDES: Map<String, Int> = mapOf(
        Sides.ONE to PrintAttributes.DUPLEX_MODE_NONE,
        Sides.LONG_EDGE to PrintAttributes.DUPLEX_MODE_LONG_EDGE,
        Sides.SHORT_EDGE to PrintAttributes.DUPLEX_MODE_SHORT_EDGE,
    )
    val SIDES_BY_DUPLEX: Map<Int, String> = DUPLEX_BY_SIDES.entries.associate { (k, v) -> v to k }

    private fun duplexModesOf(d: PrinterDescription): Pair<Int, Int> {
        val all = d.sides.mapNotNull { DUPLEX_BY_SIDES[it] }.fold(PrintAttributes.DUPLEX_MODE_NONE) { acc, mode -> acc or mode }
        val default = d.sidesDefault?.let { DUPLEX_BY_SIDES[it] }?.takeIf { it and all != 0 } ?: PrintAttributes.DUPLEX_MODE_NONE
        return all to default
    }
}
