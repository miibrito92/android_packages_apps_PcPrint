package org.lineageos.pcprint.core.drivers

import org.lineageos.pcprint.core.Endpoint
import org.lineageos.pcprint.core.Origin
import org.lineageos.pcprint.core.PrinterEntry
import org.lineageos.pcprint.core.ServiceRecord
import org.lineageos.pcprint.core.ServiceRecords
import org.lineageos.pcprint.core.ipp.IppGroup

/**
 * Printer drivers for printers that are not driverless: CUPS with the drivers Debian packages, in a
 * Linux container of pc-containerd. The container shares the host network, so its CUPS listens on the
 * loopback only, on a port of its own, and its queues are ordinary IPP printers for the print service.
 */
object CupsSetup {
    const val CONTAINER = "printers"
    const val USER = "user"
    const val HOST = "127.0.0.1"
    const val PORT = 8631
    const val WEB_PAGE = "http://$HOST:$PORT/"

    /** Without these the drivers are useless; the extras are tried one by one. */
    private val CORE_PACKAGES = listOf("cups", "cups-client", "cups-filters", "ghostscript", "printer-driver-all")
    private val EXTRA_PACKAGES = listOf("hplip", "foomatic-db-compressed-ppds", "openprinting-ppds", "printer-driver-cups-pdf", "poppler-utils")

    private const val APT = "apt-get -q -y -o APT::Status-Fd=1 -o Dpkg::Progress-Fancy=0 -o APT::Color=0"
    private const val EXIT_MARK = "__PCPRINT_EXIT="

    /** Debian starts services from package scripts; with no init system that only fails, so it is turned off. */
    private val INSTALL_STEPS = listOf(
        "export DEBIAN_FRONTEND=noninteractive",
        "printf '#!/bin/sh\\nexit 101\\n' > /usr/sbin/policy-rc.d",
        "chmod 755 /usr/sbin/policy-rc.d",
        "$APT update",
        "$APT --no-install-recommends install ${CORE_PACKAGES.joinToString(" ")}",
    )

    /** CUPS on the loopback, a port of its own, no announcing on the network. */
    private val CONFIGURE_STEPS = listOf(
        "sed -i -e '/^Listen localhost:631/d' -e '/^Port 631/d' -e 's/^Browsing .*/Browsing No/' /etc/cups/cupsd.conf",
        "grep -q '^Listen $HOST:$PORT' /etc/cups/cupsd.conf || echo 'Listen $HOST:$PORT' >> /etc/cups/cupsd.conf",
        "grep -q '^ServerAlias' /etc/cups/cupsd.conf || echo 'ServerAlias *' >> /etc/cups/cupsd.conf",
        "mkdir -p /run/cups",
    )

    /**
     * Receipt printers (58 and 80 mm ESC/POS rolls: Zijiang, Xprinter, the "POS58"/"POS80" ones) have no
     * driver in Debian. The zj-58 project's CUPS filter (rastertozj, BSD-2-Clause) is built from one pinned
     * commit with a compiler that is removed again afterwards, and its PPDs go in with the roll length of a
     * page (297 mm) and the cutter on as defaults, so a page from any app prints as one strip, cut at the end.
     */
    private const val RECEIPT_REPO = "https://github.com/klirichek/zj-58.git"
    private const val RECEIPT_COMMIT = "64743565df4379098b68a197d074c86617a8fc0a"
    private const val RECEIPT_SRC = "/tmp/zj-58"
    private const val RECEIPT_PPD_DIR = "/usr/share/ppd/receipt"
    private val RECEIPT_BUILD_PACKAGES = listOf("git", "ca-certificates", "gcc", "libc6-dev", "libcups2-dev", "libcupsimage2-dev")
    private val RECEIPT_TEMPORARY_PACKAGES = listOf("git", "gcc", "libc6-dev", "libcups2-dev", "libcupsimage2-dev")

    /** width in mm to the PPD of zj-58 that has it. */
    private val RECEIPT_PPDS = mapOf(80 to "zj80.ppd", 58 to "zj58.ppd")

    private fun receiptPpdStep(width: Int, ppd: String): String {
        val size = "X${width - 10}MMY297MM"
        val edits = listOf(
            "s/^\\*Default\\(PageSize\\|PageRegion\\|ImageableArea\\|PaperDimension\\): .*/*Default\\1: $size/",
            "s/^\\*DefaultCutMedia: .*/*DefaultCutMedia: EndOfJob/",
            "s/^\\*DefaultOptionCutter: .*/*DefaultOptionCutter: True/",
            "s/^\\*NickName: .*/*NickName: \"Receipt printer ${width}mm ESC\\/POS (Zijiang ZJ-$width compatible)\"/",
            "s/^\\*ShortNickName: .*/*ShortNickName: \"Receipt ${width}mm\"/",
        ).joinToString(" ") { "-e ${quote(it)}" }
        return "sed $edits $RECEIPT_SRC/$ppd > $RECEIPT_PPD_DIR/receipt$width.ppd"
    }

    private fun receiptScript(): String {
        val build = listOf(
            "$APT --no-install-recommends install ${RECEIPT_BUILD_PACKAGES.joinToString(" ")}",
            "rm -rf $RECEIPT_SRC",
            "git init -q $RECEIPT_SRC",
            "git -C $RECEIPT_SRC fetch -q --depth 1 $RECEIPT_REPO $RECEIPT_COMMIT",
            "git -C $RECEIPT_SRC checkout -q FETCH_HEAD",
            "cc -O2 -o /usr/lib/cups/filter/rastertozj $RECEIPT_SRC/rastertozj.c -lcupsimage -lcups",
            "chmod 755 /usr/lib/cups/filter/rastertozj",
            "mkdir -p $RECEIPT_PPD_DIR",
        ) + RECEIPT_PPDS.map { (width, ppd) -> receiptPpdStep(width, ppd) }
        // The filter links libcupsimage, which came in for the -dev package only: kept before the autoremove.
        val cleanup = listOf(
            "apt-mark manual \$(dpkg-query -W -f='\${db:Status-Abbrev} \${Package}\\n' 'libcupsimage2*' 'libcups2*' 2>/dev/null | awk '/^ii/ && \$2 !~ /-dev\$/ {print \$2}')",
            "$APT purge ${RECEIPT_TEMPORARY_PACKAGES.joinToString(" ")}",
            "$APT autoremove --purge",
            "rm -rf $RECEIPT_SRC",
        )
        return "{ ${build.joinToString(" && ")}; } ; ${cleanup.joinToString("; ")}; true"
    }

    fun installScript(): String {
        val extras = EXTRA_PACKAGES.joinToString("; ") { "$APT --no-install-recommends install $it || true" }
        return (INSTALL_STEPS.joinToString(" && ") + " && { $extras; } && { ${receiptScript()}; } && " +
            CONFIGURE_STEPS.joinToString(" && ") + " && $APT clean")
    }

    /** cupsd goes to the background on its own; a second one would fail to take the port, harmlessly. */
    fun startScript(): String = "mkdir -p /run/cups && cupsd"

    fun listDriversScript(): String = "lpinfo -m"

    fun suggestDriversScript(deviceId: String): String = "lpinfo --device-id ${quote(deviceId)} -m"

    fun addQueueScript(queue: String, uri: String, driver: String, info: String): String = listOf(
        "lpadmin -p ${quote(queue)} -E -v ${quote(uri)} -m ${quote(driver)} -D ${quote(info)} -o printer-error-policy=retry-job",
        "cupsenable ${quote(queue)}",
        "cupsaccept ${quote(queue)}",
    ).joinToString(" && ")

    fun removeQueueScript(queue: String): String = "lpadmin -x ${quote(queue)}"

    /** The argv of a script run with a mark of its exit status at the end of its output. */
    fun argvOf(script: String): List<String> = listOf("/bin/sh", "-c", "( $script ); echo $EXIT_MARK$?")

    /** The exit status the mark reports, or null when the output was cut before it. */
    fun exitStatusOf(output: String): Int? =
        output.lineSequence().map { it.trim('\r', ' ') }.lastOrNull { it.startsWith(EXIT_MARK) }?.removePrefix(EXIT_MARK)?.toIntOrNull()

    fun quote(text: String): String = "'" + text.replace("'", "'\\''") + "'"

    /** A CUPS queue name from a model: letters, digits, - and _, not taken yet. */
    fun queueNameOf(model: String, taken: Set<String>): String {
        val base = model.map { if (it.isLetterOrDigit() && it.code < 128) it else '_' }.joinToString("")
            .replace(Regex("_+"), "_").trim('_').take(MAX_QUEUE).ifEmpty { "printer" }
        if (base !in taken) return base
        return (2..99).map { "${base}_$it" }.first { it !in taken }
    }

    private const val MAX_QUEUE = 100

    fun queuePath(queue: String): String = "/printers/$queue"

    /** CUPS-Get-Printers groups to the print service's printers. */
    fun entriesOf(groups: List<IppGroup>): List<PrinterEntry> = groups.mapNotNull { group ->
        val name = group["printer-name"]?.text ?: return@mapNotNull null
        PrinterEntry(
            id = "cups:$name",
            name = group["printer-info"]?.text?.ifBlank { null } ?: name,
            model = group["printer-make-and-model"]?.text.orEmpty(),
            location = group["printer-location"]?.text.orEmpty(),
            endpoints = listOf(Endpoint.Network(HOST, PORT, queuePath(name), isTls = false)),
            origin = Origin.DRIVER,
            uuid = group["printer-uuid"]?.text,
        )
    }
}

/** Where a printer that needs a driver is: plugged in (through the USB bridge) or on the network. */
sealed interface DriverTarget {
    val model: String
    val deviceId: String

    data class Usb(val key: String, override val model: String, override val deviceId: String) : DriverTarget

    /** [scheme] is socket (AppSocket, raw port 9100), lpd or ipp. */
    data class Network(val scheme: String, val host: String, val port: Int, val path: String, override val model: String) : DriverTarget {
        override val deviceId: String get() = ""
    }
}

/** Network printers for a driver queue, from the DNS-SD records: raw (pdl-datastream), LPD and IPP. */
object DriverTargets {
    const val PDL = "_pdl-datastream._tcp"
    const val LPD = "_printer._tcp"
    private const val RAW_PORT = 9100
    private val SCHEMES: Map<String, String> = mapOf(PDL to "socket", LPD to "lpd", ServiceRecords.IPP to "ipp")

    fun of(records: List<ServiceRecord>): List<DriverTarget.Network> = records.mapNotNull { record ->
        val scheme = SCHEMES[ServiceRecords.normalizeType(record.type)] ?: return@mapNotNull null
        val path = if (scheme == "socket") "" else "/" + record.txt["rp"].orEmpty().trim('/')
        DriverTarget.Network(scheme, record.host, record.port, path, record.txt["ty"]?.ifBlank { null } ?: record.instance)
    }.distinctBy { listOf(it.scheme, it.host, it.port) }

    /** An address typed by the person: raw printing on port 9100 unless another port is given. */
    fun ofAddress(text: String): DriverTarget.Network? {
        val typed = text.trim()
        if (typed.isEmpty() || typed.any { it.isWhitespace() } || "://" in typed) return null
        val isBracketed = typed.startsWith("[")
        val host = if (isBracketed) typed.substringAfter('[').substringBefore(']') else typed.substringBefore(':')
        val portText = if (isBracketed) typed.substringAfter("]:", "") else typed.substringAfter(':', "")
        val port = portText.ifEmpty { "$RAW_PORT" }.toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
        return host.takeIf { it.isNotEmpty() }?.let { DriverTarget.Network("socket", it, port, "", it) }
    }
}

/** A driver of `lpinfo -m`: the name lpadmin takes and the make and model people read. */
data class DriverChoice(val name: String, val makeAndModel: String) {
    val make: String get() = makeAndModel.substringBefore(' ').ifEmpty { makeAndModel }
}

object Drivers {
    /** "drv:///hpcups.drv/hp-laserjet_p1005.ppd HP LaserJet p1005, hpcups 3.25.6" lines. */
    fun parse(output: String): List<DriverChoice> = output.lineSequence()
        .map { it.trim('\r', ' ') }
        .filter { it.isNotEmpty() && ' ' in it && !it.startsWith("__PCPRINT_EXIT=") && !it.startsWith("lpinfo:") }
        .map { DriverChoice(it.substringBefore(' '), it.substringAfter(' ').trim()) }
        .distinctBy { it.name }
        .sortedBy { it.makeAndModel.lowercase() }
        .toList()

    /** Every word of the query is in the make and model, ignoring case. */
    fun search(drivers: List<DriverChoice>, query: String): List<DriverChoice> {
        val words = query.lowercase().split(' ').filter { it.isNotBlank() }
        return drivers.filter { d -> words.all { it in d.makeAndModel.lowercase() } }
    }
}

/** The IEEE 1284 device id a USB printer gives: "MFG:HP;MDL:LaserJet P1005;CMD:..." */
object DeviceIds {
    fun parse(id: String): Map<String, String> = id.split(';').mapNotNull { part ->
        val key = part.substringBefore(':', "").trim().uppercase()
        val value = part.substringAfter(':', "").trim()
        (KEY_ALIASES[key] ?: key).takeIf { it.isNotEmpty() && value.isNotEmpty() }?.let { it to value }
    }.toMap()

    private val KEY_ALIASES = mapOf("MANUFACTURER" to "MFG", "MODEL" to "MDL", "COMMAND SET" to "CMD")

    /** The short form lpinfo --device-id matches on. */
    fun shortForm(fields: Map<String, String>): String =
        listOfNotNull(fields["MFG"]?.let { "MFG:$it;" }, fields["MDL"]?.let { "MDL:$it;" }, fields["CMD"]?.let { "CMD:$it;" }).joinToString("")

    fun modelOf(fields: Map<String, String>): String = listOfNotNull(fields["MFG"], fields["MDL"]).joinToString(" ")
}

/**
 * apt-get's status lines (APT::Status-Fd): "dlstatus:3:45.2:Retrieving..." while downloading,
 * "pmstatus:cups:72.0:Installing cups" while installing; downloading is the first 40 %.
 */
object AptProgress {
    private const val DOWNLOAD_SHARE = 0.4f

    fun fractionOf(line: String): Float? {
        val parts = line.trim('\r', ' ').split(':')
        if (parts.size < 3) return null
        val percent = parts[2].toFloatOrNull()?.coerceIn(0f, 100f) ?: return null
        val shares: Map<String, (Float) -> Float> = mapOf(
            "dlstatus" to { p -> p / 100f * DOWNLOAD_SHARE },
            "pmstatus" to { p -> DOWNLOAD_SHARE + p / 100f * (1 - DOWNLOAD_SHARE) },
        )
        return shares[parts[0]]?.invoke(percent)
    }
}
