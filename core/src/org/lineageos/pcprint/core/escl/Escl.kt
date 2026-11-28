package org.lineageos.pcprint.core.escl

import java.io.ByteArrayInputStream
import java.io.IOException
import javax.xml.parsers.DocumentBuilderFactory
import org.lineageos.pcprint.core.http.HttpBody
import org.lineageos.pcprint.core.http.HttpRequest
import org.lineageos.pcprint.core.http.HttpStatusException
import org.lineageos.pcprint.core.http.HttpTransport
import org.w3c.dom.Element
import org.w3c.dom.Node

/** Where the paper is: the glass, or the document feeder (one or both sides). */
enum class ScanSource(val esclName: String) {
    FLATBED("Platen"),
    FEEDER("Feeder"),
    FEEDER_DUPLEX("Feeder"),
}

enum class ColorMode(val esclName: String) {
    COLOR("RGB24"),
    GRAY("Grayscale8"),
    BLACK_WHITE("BlackAndWhite1"),
}

/** What one input source can do; sizes in 300ths of an inch. */
data class InputCaps(
    val minWidth: Int,
    val maxWidth: Int,
    val minHeight: Int,
    val maxHeight: Int,
    val colorModes: List<ColorMode>,
    val resolutions: List<Int>,
    val formats: List<String>,
)

/** ScannerCapabilities of an eSCL (AirScan) scanner. */
data class ScannerCaps(
    val makeAndModel: String,
    val version: String,
    val uuid: String?,
    val adminUri: String?,
    val iconUri: String?,
    val sources: Map<ScanSource, InputCaps>,
) {
    companion object {
        fun parse(xml: ByteArray): ScannerCaps {
            val root = Xml.parse(xml)
            val sources = buildMap {
                Xml.find(root, "Platen")?.let { Xml.find(it, "PlatenInputCaps") }?.let { put(ScanSource.FLATBED, parseInput(it)) }
                val adf = Xml.find(root, "Adf")
                adf?.let { Xml.find(it, "AdfSimplexInputCaps") }?.let { put(ScanSource.FEEDER, parseInput(it)) }
                adf?.let { Xml.find(it, "AdfDuplexInputCaps") }?.let { put(ScanSource.FEEDER_DUPLEX, parseInput(it)) }
                if (adf != null && !containsKey(ScanSource.FEEDER_DUPLEX) && Xml.findAll(adf, "AdfOption").any { Xml.text(it) == "Duplex" }) {
                    get(ScanSource.FEEDER)?.let { put(ScanSource.FEEDER_DUPLEX, it) }
                }
            }
            return ScannerCaps(
                makeAndModel = Xml.childText(root, "MakeAndModel").orEmpty(),
                version = Xml.childText(root, "Version") ?: "2.0",
                uuid = Xml.childText(root, "UUID"),
                adminUri = Xml.childText(root, "AdminURI"),
                iconUri = Xml.childText(root, "IconURI"),
                sources = sources,
            )
        }

        private val COLOR_NAMES: Map<String, ColorMode> = ColorMode.entries.associateBy { it.esclName }

        private fun parseInput(caps: Element): InputCaps {
            val profiles = Xml.findAll(caps, "SettingProfile")
            val modes = profiles.flatMap { Xml.findAll(it, "ColorMode") }.mapNotNull { COLOR_NAMES[Xml.text(it)] }.distinct()
            val formats = profiles.flatMap { Xml.findAll(it, "DocumentFormatExt") + Xml.findAll(it, "DocumentFormat") }
                .map { Xml.text(it) }.distinct()
            return InputCaps(
                minWidth = Xml.childInt(caps, "MinWidth") ?: 16,
                maxWidth = Xml.childInt(caps, "MaxWidth") ?: 2550,
                minHeight = Xml.childInt(caps, "MinHeight") ?: 16,
                maxHeight = Xml.childInt(caps, "MaxHeight") ?: 3508,
                colorModes = modes.ifEmpty { listOf(ColorMode.COLOR) },
                resolutions = readResolutions(profiles).ifEmpty { listOf(300) },
                formats = formats.ifEmpty { listOf("image/jpeg") },
            )
        }

        private val COMMON_RESOLUTIONS = listOf(75, 100, 150, 200, 300, 600, 1200)

        private fun readResolutions(profiles: List<Element>): List<Int> {
            val discrete = profiles.flatMap { Xml.findAll(it, "DiscreteResolution") }.mapNotNull { Xml.childInt(it, "XResolution") }
            val ranges = profiles.flatMap { Xml.findAll(it, "XResolutionRange") }.flatMap { range ->
                val min = Xml.childInt(range, "Min") ?: return@flatMap emptyList()
                val max = Xml.childInt(range, "Max") ?: return@flatMap emptyList()
                COMMON_RESOLUTIONS.filter { it in min..max }
            }
            return (discrete + ranges).distinct().sorted()
        }
    }
}

/** ScannerStatus: whether it is free and whether the feeder has paper. */
data class ScannerStatus(val state: String, val adfState: String?) {
    val isIdle: Boolean get() = state == "Idle"
    val hasPaperInFeeder: Boolean get() = adfState == "ScannerAdfLoaded"

    companion object {
        fun parse(xml: ByteArray): ScannerStatus {
            val root = Xml.parse(xml)
            return ScannerStatus(Xml.childText(root, "State") ?: "Idle", Xml.childText(root, "AdfState"))
        }
    }
}

/** A region in 300ths of an inch from the top left corner of the glass. */
data class ScanRegion(val x: Int, val y: Int, val width: Int, val height: Int)

data class ScanSettings(
    val source: ScanSource,
    val colorMode: ColorMode,
    val resolution: Int,
    val format: String,
    val region: ScanRegion,
) {
    fun toXml(): String = buildString {
        append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
        append("<scan:ScanSettings xmlns:scan=\"$SCAN_NS\" xmlns:pwg=\"$PWG_NS\">")
        append("<pwg:Version>2.0</pwg:Version>")
        append("<pwg:ScanRegions><pwg:ScanRegion>")
        append("<pwg:Height>${region.height}</pwg:Height>")
        append("<pwg:ContentRegionUnits>escl:ThreeHundredthsOfInches</pwg:ContentRegionUnits>")
        append("<pwg:Width>${region.width}</pwg:Width>")
        append("<pwg:XOffset>${region.x}</pwg:XOffset>")
        append("<pwg:YOffset>${region.y}</pwg:YOffset>")
        append("</pwg:ScanRegion></pwg:ScanRegions>")
        append("<pwg:InputSource>${source.esclName}</pwg:InputSource>")
        if (source == ScanSource.FEEDER_DUPLEX) append("<scan:Duplex>true</scan:Duplex>")
        append("<scan:ColorMode>${colorMode.esclName}</scan:ColorMode>")
        append("<scan:XResolution>$resolution</scan:XResolution>")
        append("<scan:YResolution>$resolution</scan:YResolution>")
        append("<pwg:DocumentFormat>$format</pwg:DocumentFormat>")
        append("<scan:DocumentFormatExt>$format</scan:DocumentFormatExt>")
        append("</scan:ScanSettings>")
    }

    companion object {
        const val SCAN_NS = "http://schemas.hp.com/imaging/escl/2011/05/03"
        const val PWG_NS = "http://www.pwg.org/schemas/2010/12/sm"
    }
}

/** A scanned document: its bytes and type (image/jpeg, image/png or application/pdf). */
class ScannedDocument(val bytes: ByteArray, val type: String)

/** The feeder ran out of paper or the job has no more pages. */
class NoMorePagesException : IOException("no more pages")

/**
 * eSCL requests (Mopria/Apple AirScan): capabilities, status, a scan job and its pages. [root] is the
 * resource path of the DNS-SD record (rs), /eSCL by default.
 */
class EsclClient(private val transport: HttpTransport, root: String, private val sleep: (Long) -> Unit = Thread::sleep) {
    private val root = "/" + root.trim('/')

    fun capabilities(): ScannerCaps = ScannerCaps.parse(get("$root/ScannerCapabilities"))

    fun status(): ScannerStatus = ScannerStatus.parse(get("$root/ScannerStatus"))

    /** The job's path, from the Location of the 201 answer. */
    fun createJob(settings: ScanSettings): String {
        val body = HttpBody.of("text/xml", settings.toXml().toByteArray(Charsets.UTF_8))
        val response = retryBusy { transport.exchange(HttpRequest("POST", "$root/ScanJobs", body)) }
        if (response.status != 201 && !response.isSuccess) throw HttpStatusException(response.status)
        val location = response.header("location") ?: throw IOException("no job location")
        return pathOf(location)
    }

    /** The next page; [NoMorePagesException] when there is none (404). */
    fun nextDocument(jobPath: String): ScannedDocument {
        val response = retryBusy(attempts = PAGE_ATTEMPTS) { transport.exchange(HttpRequest("GET", "$jobPath/NextDocument")) }
        if (response.status == 404) throw NoMorePagesException()
        if (!response.isSuccess) throw HttpStatusException(response.status)
        val type = response.header("content-type")?.substringBefore(';')?.trim() ?: "image/jpeg"
        return ScannedDocument(response.body, type)
    }

    fun deleteJob(jobPath: String) {
        runCatching { transport.exchange(HttpRequest("DELETE", jobPath)) }
    }

    private fun get(path: String): ByteArray {
        val response = retryBusy { transport.exchange(HttpRequest("GET", path)) }
        if (!response.isSuccess) throw HttpStatusException(response.status)
        return response.body
    }

    /** 503 means the scanner is still warming up or busy: wait and ask again. */
    private fun retryBusy(attempts: Int = BUSY_ATTEMPTS, call: () -> org.lineageos.pcprint.core.http.HttpResponse): org.lineageos.pcprint.core.http.HttpResponse {
        repeat(attempts - 1) {
            val response = call()
            if (response.status != 503) return response
            sleep(BUSY_WAIT_MS)
        }
        return call()
    }

    companion object {
        private const val BUSY_ATTEMPTS = 10
        private const val PAGE_ATTEMPTS = 120
        private const val BUSY_WAIT_MS = 1000L

        /** http://host:port/eSCL/ScanJobs/abc to /eSCL/ScanJobs/abc. */
        fun pathOf(location: String): String {
            val afterScheme = location.substringAfter("://", missingDelimiterValue = "")
            if (afterScheme.isEmpty()) return location
            return "/" + afterScheme.substringAfter('/', missingDelimiterValue = "")
        }
    }
}

/** Namespace-blind DOM helpers: eSCL scanners differ in their prefixes. */
internal object Xml {
    fun parse(bytes: ByteArray): Element {
        val factory = DocumentBuilderFactory.newInstance()
        factory.isNamespaceAware = true
        factory.setExpandEntityReferences(false)
        return factory.newDocumentBuilder().parse(ByteArrayInputStream(bytes)).documentElement
    }

    private fun localName(node: Node): String = node.localName ?: node.nodeName.substringAfter(':')

    fun findAll(element: Element, name: String): List<Element> {
        val out = mutableListOf<Element>()
        fun walk(node: Node) {
            val children = node.childNodes
            for (i in 0 until children.length) {
                val child = children.item(i) as? Element ?: continue
                if (localName(child) == name) out += child
                walk(child)
            }
        }
        walk(element)
        return out
    }

    fun find(element: Element, name: String): Element? = findAll(element, name).firstOrNull()

    fun text(element: Element): String = element.textContent.trim()

    /** A direct or nested child's text. */
    fun childText(element: Element, name: String): String? = find(element, name)?.let(::text)

    fun childInt(element: Element, name: String): Int? = childText(element, name)?.toIntOrNull()
}
