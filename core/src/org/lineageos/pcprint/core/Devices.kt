package org.lineageos.pcprint.core

/** How the app reaches a device. */
sealed interface Endpoint {
    /** A key that stays the same for the same device across restarts (printer ids, certificate pins). */
    val key: String

    /** The resource on the device's HTTP server: /ipp/print, /eSCL. */
    val path: String

    /** IPP or eSCL over the network: [path] is the resource (rp or rs of the DNS-SD record). */
    data class Network(val host: String, val port: Int, override val path: String, val isTls: Boolean) : Endpoint {
        override val key: String get() = "net:$host:$port$path"
    }

    /** IPP-over-USB (USB class 7/1/4): [deviceKey] is vendor:product:serial. */
    data class Usb(val deviceKey: String, override val path: String) : Endpoint {
        override val key: String get() = "usb:$deviceKey$path"
    }
}

/** Where a device came from: found on the network, plugged in, added by address, or a queue of the drivers' CUPS. */
enum class Origin { NETWORK, USB, ADDED, DRIVER }

/** A printer as the lists show it before its attributes are read. */
data class PrinterEntry(
    val id: String,
    val name: String,
    val model: String,
    val location: String,
    val endpoints: List<Endpoint>,
    val origin: Origin,
    val uuid: String? = null,
    val adminUrl: String? = null,
) {
    /** TLS first: a printer that offers both gets the encrypted channel. */
    val preferredEndpoints: List<Endpoint> get() = endpoints.sortedByDescending { (it as? Endpoint.Network)?.isTls == true }
}

data class ScannerEntry(
    val id: String,
    val name: String,
    val model: String,
    val endpoints: List<Endpoint>,
    val origin: Origin,
    val uuid: String? = null,
) {
    val preferredEndpoints: List<Endpoint> get() = endpoints.sortedByDescending { (it as? Endpoint.Network)?.isTls == true }
}

/** One DNS-SD service as the resolver reported it. */
data class ServiceRecord(
    val type: String,
    val instance: String,
    val host: String,
    val port: Int,
    val txt: Map<String, String>,
)

/** Groups the services a device announces (_ipp, _ipps, _uscan, _uscans) into printers and scanners. */
object ServiceRecords {
    const val IPP = "_ipp._tcp"
    const val IPPS = "_ipps._tcp"
    const val USCAN = "_uscan._tcp"
    const val USCANS = "_uscans._tcp"

    private val TLS_TYPES = setOf(IPPS, USCANS)
    private val PRINT_TYPES = setOf(IPP, IPPS)
    private val SCAN_TYPES = setOf(USCAN, USCANS)

    fun normalizeType(type: String): String = type.trim('.').removeSuffix(".local").trim('.')

    /** The same device under one id: its UUID when it has one, else the instance name. */
    fun deviceIdOf(record: ServiceRecord): String =
        record.txt["UUID"]?.lowercase()?.removePrefix("urn:uuid:")?.takeIf { it.isNotBlank() }?.let { "uuid:$it" }
            ?: "name:${record.instance.lowercase()}"

    private fun endpointOf(record: ServiceRecord, pathKey: String, defaultPath: String): Endpoint.Network {
        val raw = record.txt[pathKey]?.trim('/') ?: defaultPath
        return Endpoint.Network(record.host, record.port, "/$raw".trimEnd('/').ifEmpty { "/" }, normalizeType(record.type) in TLS_TYPES)
    }

    fun printersOf(records: List<ServiceRecord>): List<PrinterEntry> =
        records.filter { normalizeType(it.type) in PRINT_TYPES }.groupBy(::deviceIdOf).map { (id, group) ->
            val first = group.first()
            PrinterEntry(
                id = id,
                name = first.instance,
                model = first.txt["ty"].orEmpty(),
                location = first.txt["note"].orEmpty(),
                endpoints = group.map { endpointOf(it, "rp", "ipp/print") }.distinct(),
                origin = Origin.NETWORK,
                uuid = first.txt["UUID"],
                adminUrl = first.txt["adminurl"],
            )
        }

    fun scannersOf(records: List<ServiceRecord>): List<ScannerEntry> =
        records.filter { normalizeType(it.type) in SCAN_TYPES }.groupBy(::deviceIdOf).map { (id, group) ->
            val first = group.first()
            ScannerEntry(
                id = id,
                name = first.instance,
                model = first.txt["ty"].orEmpty(),
                endpoints = group.map { endpointOf(it, "rs", "eSCL") }.distinct(),
                origin = Origin.NETWORK,
                uuid = first.txt["UUID"],
            )
        }
}

/** An address typed by the person: ipp://, ipps://, http(s)://, host or host:port. */
object PrinterAddress {
    private const val IPP_PORT = 631
    private const val DEFAULT_PATH = "/ipp/print"
    private val SCHEMES: Map<String, Pair<Boolean, Int>> = mapOf(
        "ipp" to (false to IPP_PORT),
        "ipps" to (true to IPP_PORT),
        "http" to (false to IPP_PORT),
        "https" to (true to IPP_PORT),
    )

    fun parse(text: String): Endpoint.Network? {
        val typed = text.trim()
        if (typed.isEmpty() || typed.any { it.isWhitespace() }) return null
        val scheme = typed.substringBefore("://", missingDelimiterValue = "").lowercase()
        val (isTls, defaultPort) = if (scheme.isEmpty()) false to IPP_PORT else SCHEMES[scheme] ?: return null
        val rest = typed.substringAfter("://")
        val authority = rest.substringBefore('/')
        val path = rest.substringAfter('/', missingDelimiterValue = "").let { if (it.isEmpty()) DEFAULT_PATH else "/$it" }
        val (host, port) = splitAuthority(authority, defaultPort) ?: return null
        return Endpoint.Network(host, port, path, isTls)
    }

    private fun splitAuthority(authority: String, defaultPort: Int): Pair<String, Int>? {
        if (authority.isEmpty()) return null
        if (authority.startsWith("[")) {
            val host = authority.substringAfter('[').substringBefore(']').ifEmpty { return null }
            val port = authority.substringAfter("]:", missingDelimiterValue = "").ifEmpty { "$defaultPort" }.toIntOrNull()
            return port?.takeIf { it in 1..65535 }?.let { host to it }
        }
        val colons = authority.count { it == ':' }
        if (colons > 1) return authority to defaultPort
        val host = authority.substringBefore(':')
        val port = authority.substringAfter(':', missingDelimiterValue = "$defaultPort").toIntOrNull() ?: return null
        if (host.isEmpty() || port !in 1..65535) return null
        return host to port
    }

    fun display(endpoint: Endpoint.Network): String {
        val scheme = if (endpoint.isTls) "ipps" else "ipp"
        val host = if (endpoint.host.contains(':')) "[${endpoint.host}]" else endpoint.host
        return "$scheme://$host:${endpoint.port}${endpoint.path}"
    }
}

/** A printer added by address, and the name it gave when it was added. */
data class SavedPrinter(val endpoint: Endpoint.Network, val name: String) {
    val id: String get() = "added:${endpoint.key}"

    fun toEntry(): PrinterEntry = PrinterEntry(
        id = id,
        name = name.ifBlank { endpoint.host },
        model = "",
        location = "",
        endpoints = listOf(endpoint),
        origin = Origin.ADDED,
    )
}

/** Saved printers, one per line: address, a tab, the name. */
object SavedPrinters {
    fun encode(printers: List<SavedPrinter>): String =
        printers.joinToString("\n") { "${PrinterAddress.display(it.endpoint)}\t${it.name.replace('\t', ' ').replace('\n', ' ')}" }

    fun decode(text: String): List<SavedPrinter> = text.lines().mapNotNull { line ->
        val endpoint = PrinterAddress.parse(line.substringBefore('\t')) ?: return@mapNotNull null
        SavedPrinter(endpoint, line.substringAfter('\t', missingDelimiterValue = ""))
    }
}
