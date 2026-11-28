package org.lineageos.pcprint.core.ipp

/** printer-state (RFC 8011 5.4.11). */
enum class PrinterState(val value: Int) {
    IDLE(3),
    PROCESSING(4),
    STOPPED(5),
    ;

    companion object {
        fun of(value: Int?): PrinterState = entries.firstOrNull { it.value == value } ?: IDLE
    }
}

/** An ink or toner cartridge, drum or waste box. [level] is 0 to 100, or null when the printer does not know. */
data class Supply(val name: String, val colors: List<Int>, val level: Int?, val lowLevel: Int, val type: String) {
    val isLow: Boolean get() = level != null && level <= lowLevel
    val isEmpty: Boolean get() = level == 0
}

/** What a printer can do and how it is doing, from Get-Printer-Attributes. */
data class PrinterDescription(
    val name: String,
    val makeAndModel: String,
    val location: String,
    val info: String,
    val uuid: String?,
    val state: PrinterState,
    val stateReasons: List<String>,
    val stateMessage: String,
    val isAcceptingJobs: Boolean,
    val formats: List<String>,
    val media: List<String>,
    val mediaDefault: String?,
    val margins: MediaMargins,
    val hasBorderless: Boolean,
    val colorModes: List<String>,
    val colorModeDefault: String?,
    val sides: List<String>,
    val sidesDefault: String?,
    val qualities: List<Int>,
    val qualityDefault: Int?,
    val copiesMax: Int,
    val resolutions: List<IppValue.Resolution>,
    val resolutionDefault: IppValue.Resolution?,
    val rasterResolutions: List<IppValue.Resolution>,
    val rasterTypes: List<String>,
    val rasterSheetBack: String?,
    val urf: List<String>,
    val scalings: List<String>,
    val supplies: List<Supply>,
    val moreInfo: String?,
    val queuedJobs: Int,
) {
    val isColor: Boolean get() = colorModes.any { it in COLOR_MODES }
    val isDuplex: Boolean get() = sides.any { it.startsWith("two-sided") }

    companion object {
        private val COLOR_MODES = setOf("color", "auto")

        fun parse(group: IppGroup): PrinterDescription {
            val margins = readMargins(group)
            return PrinterDescription(
                name = group["printer-name"]?.text.orEmpty(),
                makeAndModel = group["printer-make-and-model"]?.text.orEmpty(),
                location = group["printer-location"]?.text.orEmpty(),
                info = group["printer-info"]?.text.orEmpty(),
                uuid = group["printer-uuid"]?.text?.removePrefix("urn:uuid:"),
                state = PrinterState.of(group["printer-state"]?.int),
                stateReasons = group["printer-state-reasons"]?.texts.orEmpty().filter { it != "none" },
                stateMessage = group["printer-state-message"]?.text.orEmpty(),
                isAcceptingJobs = group["printer-is-accepting-jobs"]?.bool ?: true,
                formats = group["document-format-supported"]?.texts.orEmpty(),
                media = readMedia(group),
                mediaDefault = group["media-default"]?.text?.takeIf { MediaNames.parse(it) != null },
                margins = margins,
                hasBorderless = margins == MediaMargins.ZERO || hasZeroMarginSize(group),
                colorModes = group["print-color-mode-supported"]?.texts ?: listOf("monochrome"),
                colorModeDefault = group["print-color-mode-default"]?.text,
                sides = group["sides-supported"]?.texts ?: listOf("one-sided"),
                sidesDefault = group["sides-default"]?.text,
                qualities = group["print-quality-supported"]?.ints.orEmpty(),
                qualityDefault = group["print-quality-default"]?.int,
                copiesMax = (group["copies-supported"]?.values?.firstOrNull() as? IppValue.Range)?.high ?: 1,
                resolutions = resolutionsOf(group, "printer-resolution-supported"),
                resolutionDefault = resolutionsOf(group, "printer-resolution-default").firstOrNull(),
                rasterResolutions = resolutionsOf(group, "pwg-raster-document-resolution-supported"),
                rasterTypes = group["pwg-raster-document-type-supported"]?.texts.orEmpty(),
                rasterSheetBack = group["pwg-raster-document-sheet-back"]?.text,
                urf = group["urf-supported"]?.texts.orEmpty(),
                scalings = group["print-scaling-supported"]?.texts.orEmpty(),
                supplies = readSupplies(group),
                moreInfo = group["printer-more-info"]?.text,
                queuedJobs = group["queued-job-count"]?.int ?: 0,
            )
        }

        private fun resolutionsOf(group: IppGroup, name: String): List<IppValue.Resolution> =
            group[name]?.values?.filterIsInstance<IppValue.Resolution>().orEmpty()

        /** media-supported, else the sizes of media-col-database; only sizes with known measures. */
        private fun readMedia(group: IppGroup): List<String> {
            val listed = group["media-supported"]?.texts.orEmpty()
            val fromDatabase = group["media-col-database"]?.collections.orEmpty().mapNotNull { it["media-size-name"]?.text }
            return (listed + fromDatabase).distinct().filter { MediaNames.parse(it) != null }
        }

        private fun readMargins(group: IppGroup): MediaMargins {
            val sides = listOf("left", "top", "right", "bottom").map { side ->
                group["media-$side-margin-supported"]?.ints?.minOrNull()
            }
            if (sides.all { it == null }) return MediaMargins.DEFAULT
            val (l, t, r, b) = sides.map { it ?: 0 }
            return MediaMargins(l, t, r, b)
        }

        private fun hasZeroMarginSize(group: IppGroup): Boolean =
            listOf("left", "top", "right", "bottom").all { side -> group["media-$side-margin-supported"]?.ints?.contains(0) == true }

        private fun readSupplies(group: IppGroup): List<Supply> {
            val names = group["marker-names"]?.texts.orEmpty()
            val colors = group["marker-colors"]?.texts.orEmpty()
            val levels = group["marker-levels"]?.ints.orEmpty()
            val lows = group["marker-low-levels"]?.ints.orEmpty()
            val types = group["marker-types"]?.texts.orEmpty()
            return names.indices.map { i ->
                Supply(
                    name = names[i],
                    colors = parseColors(colors.getOrNull(i).orEmpty()),
                    level = levels.getOrNull(i)?.takeIf { it in 0..100 },
                    lowLevel = lows.getOrNull(i)?.takeIf { it in 0..100 } ?: DEFAULT_LOW_LEVEL,
                    type = types.getOrNull(i).orEmpty(),
                )
            }
        }

        private const val DEFAULT_LOW_LEVEL = 10

        /** "#00FFFF" or several in a row ("#00FFFF#FF00FF"); "none" and "unknown" have no color. */
        fun parseColors(text: String): List<Int> =
            text.split('#').drop(1).mapNotNull { it.take(6).toIntOrNull(16)?.takeIf { _ -> it.length >= 6 } }
    }
}
