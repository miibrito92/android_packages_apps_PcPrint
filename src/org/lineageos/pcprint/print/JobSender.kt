package org.lineageos.pcprint.print

import android.content.Context
import java.io.File
import java.io.IOException
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlin.coroutines.coroutineContext
import org.lineageos.pcprint.Connections
import org.lineageos.pcprint.core.PrinterEntry
import org.lineageos.pcprint.core.ipp.IppClient
import org.lineageos.pcprint.core.ipp.IppStatus
import org.lineageos.pcprint.core.ipp.IppStatusException
import org.lineageos.pcprint.core.ipp.JobPlanner
import org.lineageos.pcprint.core.ipp.JobState
import org.lineageos.pcprint.core.ipp.JobStatus
import org.lineageos.pcprint.core.ipp.JobTicket
import org.lineageos.pcprint.core.ipp.MediaNames
import org.lineageos.pcprint.core.ipp.PrintOptions
import org.lineageos.pcprint.core.ipp.PrinterDescription
import org.lineageos.pcprint.render.PdfRasterizer

/** The document in the format the printer takes, and how many times to send it. */
class PreparedJob(val ticket: JobTicket, val file: File, val sends: Int, private val isTemporary: Boolean) {
    fun discard() {
        if (isTemporary) file.delete()
    }
}

/** Jobs the printer accepted, and the client that reached it (to follow and cancel them). */
class SentJobs(val client: IppClient, val ids: List<Int>)

/**
 * Turns a PDF into a job for a printer: PDF as is when the printer takes it, PWG or Apple raster
 * otherwise. Shared by the print service and the app's test page.
 */
class JobSender(private val context: Context, private val connections: Connections) {
    private val jobsDir get() = File(context.cacheDir, "jobs").apply { mkdirs() }

    fun prepare(
        description: PrinterDescription,
        options: PrintOptions,
        pdf: File,
        jobName: String,
        isCancelled: () -> Boolean,
        onProgress: (Float) -> Unit,
    ): PreparedJob {
        val plan = JobPlanner.plan(description, options)
        val ticket = JobTicket(jobName, plan.format.mime, plan.attributes)
        val raster = plan.raster ?: return PreparedJob(ticket, pdf, plan.documentCopies, isTemporary = false)
        val media = MediaNames.parse(options.media) ?: throw IOException("unknown paper size ${options.media}")
        val out = File.createTempFile("job", ".ras", jobsDir)
        try {
            PdfRasterizer.rasterize(pdf, raster, media, options.media, plan.documentCopies, out, isCancelled, onProgress)
        } catch (e: Exception) {
            out.delete()
            throw e
        }
        return PreparedJob(ticket, out, 1, isTemporary = true)
    }

    fun send(entry: PrinterEntry, job: PreparedJob): SentJobs = connections.withPrinter(entry) { client ->
        SentJobs(client, (1..job.sends).map { client.printJob(job.ticket, job.file) })
    }

    /**
     * Asks for the job's state every [POLL_MS] until it ends; [onUpdate] gets each state. A job the
     * printer no longer knows (some forget finished jobs at once) counts as completed.
     */
    suspend fun follow(client: IppClient, id: Int, onUpdate: (JobStatus) -> Unit): JobStatus {
        var failures = 0
        while (coroutineContext.isActive) {
            val status = try {
                client.getJob(id).also { failures = 0 }
            } catch (e: IppStatusException) {
                if (e.status == IppStatus.CLIENT_ERROR_NOT_FOUND) return JobStatus(id, JobState.COMPLETED, emptyList(), "")
                throw e
            } catch (e: IOException) {
                if (++failures > MAX_FAILURES) throw e
                null
            }
            status?.let(onUpdate)
            if (status != null && JobState.isFinished(status.state)) return status
            delay(POLL_MS)
        }
        return JobStatus(id, JobState.CANCELED, emptyList(), "")
    }

    companion object {
        private const val POLL_MS = 2000L
        private const val MAX_FAILURES = 15
    }
}
