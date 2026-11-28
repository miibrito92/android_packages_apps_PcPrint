package org.lineageos.pcprint.core.ipp

import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import org.lineageos.pcprint.core.http.HttpBody
import org.lineageos.pcprint.core.http.HttpRequest
import org.lineageos.pcprint.core.http.HttpStatusException
import org.lineageos.pcprint.core.http.HttpTransport

/** The printer answered an IPP error status. */
class IppStatusException(val status: Int) : IOException("IPP status 0x%04x".format(status))

/** A job's state as Get-Job-Attributes reports it. */
data class JobStatus(
    val id: Int,
    val state: Int,
    val reasons: List<String>,
    val message: String,
    val name: String = "",
    val user: String = "",
    val impressions: Int = 0,
)

/** IPP job-state values (RFC 8011 5.3.7). */
object JobState {
    const val PENDING = 3
    const val PENDING_HELD = 4
    const val PROCESSING = 5
    const val PROCESSING_STOPPED = 6
    const val CANCELED = 7
    const val ABORTED = 8
    const val COMPLETED = 9

    fun isFinished(state: Int): Boolean = state >= CANCELED
}

/** The attributes a Print-Job carries in its job group, already as IPP values. */
class JobTicket(val name: String, val format: String, val attributes: List<IppAttribute>)

/**
 * IPP requests to one printer: the transport reaches the HTTP server, [path] is the printer's resource
 * (rp of its DNS-SD record, /ipp/print by default).
 */
class IppClient(
    private val transport: HttpTransport,
    private val path: String,
    private val userName: String,
    private val language: String,
) {
    val printerUri: String get() = "${transport.ippScheme}://${transport.authority}$path"

    fun getPrinterAttributes(requested: List<String> = ALL_ATTRIBUTES): IppGroup {
        val request = start(IppOperation.GET_PRINTER_ATTRIBUTES)
            .keyword("requested-attributes", *requested.toTypedArray())
            .build()
        return send(request).group(IppTag.PRINTER) ?: IppGroup(IppTag.PRINTER, emptyList())
    }

    /** Sends the whole document with its ticket; the job id the printer gave it. */
    fun printJob(ticket: JobTicket, document: File): Int {
        val builder = start(IppOperation.PRINT_JOB)
            .name("job-name", ticket.name.take(MAX_NAME))
            .mime("document-format", ticket.format)
        builder.group(IppTag.JOB)
        ticket.attributes.forEach { builder.add(it.tag, it.name, *it.values.toTypedArray()) }
        val head = IppCodec.encode(builder.build())
        val body = HttpBody(IPP_TYPE, head.size + document.length()) { out ->
            out.write(head)
            document.inputStream().use { it.copyTo(out, COPY_BUFFER) }
        }
        val reply = exchange(body)
        return reply.group(IppTag.JOB)?.get("job-id")?.int ?: throw IOException("no job-id")
    }

    fun getJob(id: Int): JobStatus {
        val request = start(IppOperation.GET_JOB_ATTRIBUTES)
            .integer("job-id", id)
            .keyword("requested-attributes", *JOB_ATTRIBUTES.toTypedArray())
            .build()
        val job = send(request).group(IppTag.JOB) ?: throw IOException("no job attributes")
        return toJobStatus(job, id)
    }

    /** The jobs still in the printer's queue. */
    fun getJobs(): List<JobStatus> {
        val request = start(IppOperation.GET_JOBS)
            .keyword("which-jobs", "not-completed")
            .keyword("requested-attributes", *JOB_ATTRIBUTES.toTypedArray())
            .build()
        return send(request).groupsOf(IppTag.JOB).map { toJobStatus(it, 0) }
    }

    /** CUPS-Get-Printers: every queue of a CUPS server, one printer group each. */
    fun cupsGetPrinters(): List<IppGroup> {
        val request = IppBuilder(CUPS_GET_PRINTERS, nextId.incrementAndGet())
            .operationStart(language)
            .name("requesting-user-name", userName)
            .keyword("requested-attributes", "printer-name", "printer-info", "printer-make-and-model", "printer-location", "printer-uuid", "printer-state")
            .build()
        return send(request).groupsOf(IppTag.PRINTER)
    }

    fun cancelJob(id: Int) {
        send(start(IppOperation.CANCEL_JOB).integer("job-id", id).build())
    }

    private fun toJobStatus(job: IppGroup, fallbackId: Int) = JobStatus(
        id = job["job-id"]?.int ?: fallbackId,
        state = job["job-state"]?.int ?: JobState.PENDING,
        reasons = job["job-state-reasons"]?.texts.orEmpty(),
        message = job["job-state-message"]?.text.orEmpty(),
        name = job["job-name"]?.text.orEmpty(),
        user = job["job-originating-user-name"]?.text.orEmpty(),
        impressions = job["job-impressions-completed"]?.int ?: 0,
    )

    private fun start(operation: Int): IppBuilder =
        IppBuilder(operation, nextId.incrementAndGet())
            .operationStart(language)
            .uri("printer-uri", printerUri)
            .name("requesting-user-name", userName)

    private fun send(message: IppMessage): IppMessage {
        val bytes = IppCodec.encode(message)
        return exchange(HttpBody.of(IPP_TYPE, bytes))
    }

    private fun exchange(body: HttpBody): IppMessage {
        val response = transport.exchange(HttpRequest("POST", path, body))
        if (!response.isSuccess) throw HttpStatusException(response.status)
        val reply = IppCodec.decode(response.body)
        if (!IppStatus.isSuccess(reply.code)) throw IppStatusException(reply.code)
        return reply
    }

    companion object {
        const val IPP_TYPE = "application/ipp"
        private const val CUPS_GET_PRINTERS = 0x4002
        private const val MAX_NAME = 255
        private const val COPY_BUFFER = 64 * 1024
        private val nextId = AtomicInteger(0)

        /** "all" leaves media-col-database out (RFC 8011 4.2.5.1.2); the margins of each size live there. */
        val ALL_ATTRIBUTES = listOf("all", "media-col-database")

        val STATUS_ATTRIBUTES = listOf(
            "printer-state", "printer-state-reasons", "printer-state-message", "printer-is-accepting-jobs",
            "marker-names", "marker-colors", "marker-levels", "marker-low-levels", "marker-high-levels", "marker-types",
            "queued-job-count",
        )

        private val JOB_ATTRIBUTES = listOf(
            "job-id", "job-state", "job-state-reasons", "job-state-message", "job-name", "job-originating-user-name",
            "job-impressions-completed",
        )
    }
}
