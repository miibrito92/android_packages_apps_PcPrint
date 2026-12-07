package org.lineageos.pcprint.core.ipp

/** A paper size in thousandths of an inch (mils), as Android's print framework measures it. */
data class MediaDimensions(val widthMils: Int, val heightMils: Int)

/**
 * PWG 5101.1 self-describing media names: class_name_WxHunit, such as iso_a4_210x297mm or
 * na_letter_8.5x11in. CUPS names every PPD size outside its standard table custom_WxHmm_WxHmm (the
 * 80 mm rolls of receipt printers): those are sizes. The ranges custom_min_... and custom_max_... are not.
 */
object MediaNames {
    private val PATTERN = Regex("^[a-z0-9-]+_[^_]+_([0-9.]+)x([0-9.]+)(mm|in)$")
    private val UNIT_MILS: Map<String, Double> = mapOf("mm" to 1000.0 / 25.4, "in" to 1000.0)

    fun parse(name: String): MediaDimensions? {
        if (name.startsWith("custom_min_") || name.startsWith("custom_max_")) return null
        val match = PATTERN.find(name) ?: return null
        val (w, h, unit) = match.destructured
        val factor = UNIT_MILS.getValue(unit)
        val width = w.toDoubleOrNull() ?: return null
        val height = h.toDoubleOrNull() ?: return null
        return MediaDimensions((width * factor).toInt(), (height * factor).toInt())
    }

    /** The size in the name's own unit, for a label: "210 x 297 mm". */
    fun describe(name: String): String? {
        val match = PATTERN.find(name) ?: return null
        val (w, h, unit) = match.destructured
        return "$w x $h $unit"
    }

    /** Short names people know; the rest are shown by their measures. */
    val KNOWN_LABELS: Map<String, String> = mapOf(
        "iso_a3_297x420mm" to "A3",
        "iso_a4_210x297mm" to "A4",
        "iso_a5_148x210mm" to "A5",
        "iso_a6_105x148mm" to "A6",
        "iso_b5_176x250mm" to "B5",
        "jis_b5_182x257mm" to "JIS B5",
        "na_letter_8.5x11in" to "Letter",
        "na_legal_8.5x14in" to "Legal",
        "na_executive_7.25x10.5in" to "Executive",
        "na_ledger_11x17in" to "Tabloid",
        "na_govt-letter_8x10in" to "8 x 10 in",
        "na_index-4x6_4x6in" to "4 x 6 in",
        "na_5x7_5x7in" to "5 x 7 in",
        "na_index-3x5_3x5in" to "3 x 5 in",
        "na_number-10_4.125x9.5in" to "Envelope #10",
        "iso_dl_110x220mm" to "Envelope DL",
        "iso_c5_162x229mm" to "Envelope C5",
        "iso_c6_114x162mm" to "Envelope C6",
        "na_monarch_3.875x7.5in" to "Envelope Monarch",
        "oe_photo-l_3.5x5in" to "L (3.5 x 5 in)",
        "om_small-photo_100x150mm" to "10 x 15 cm",
        "na_foolscap_8.5x13in" to "Foolscap",
        "om_folio_210x330mm" to "Folio",
    )

    fun labelOf(name: String): String = KNOWN_LABELS[name] ?: describe(name) ?: name
}

/** The smallest margins the printer can print with, in hundredths of a millimeter. */
data class MediaMargins(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    companion object {
        val ZERO = MediaMargins(0, 0, 0, 0)

        /** A safe default when the printer says nothing: 3 mm on every side. */
        val DEFAULT = MediaMargins(300, 300, 300, 300)
    }
}

/** Hundredths of a millimeter to mils. */
fun hundredthsOfMmToMils(value: Int): Int = (value * 1000L / 2540).toInt()
