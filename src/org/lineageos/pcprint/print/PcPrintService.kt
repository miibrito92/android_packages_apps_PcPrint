package org.lineageos.pcprint.print

import android.app.PendingIntent
import android.content.Intent
import android.print.PrintAttributes
import android.print.PrintJobId
import android.print.PrinterId
import android.print.PrinterInfo
import android.printservice.PrintJob
import android.printservice.PrintService
import android.printservice.PrinterDiscoverySession
import android.util.Log
import java.io.File
import java.io.FileInputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.lineageos.pcprint.MainActivity
import org.lineageos.pcprint.PrintServices
import org.lineageos.pcprint.R
import org.lineageos.pcprint.Texts
import org.lineageos.pcprint.UnreachableException
import org.lineageos.pcprint.core.PrinterEntry
import org.lineageos.pcprint.core.ipp.IppClient
import org.lineageos.pcprint.core.ipp.JobState
import org.lineageos.pcprint.core.ipp.JobStatus
import org.lineageos.pcprint.core.ipp.PrintOptions
import org.lineageos.pcprint.core.ipp.PrinterDescription
import org.lineageos.pcprint.core.ipp.PrinterState
import org.lineageos.pcprint.core.ipp.Problem
import org.lineageos.pcprint.core.ipp.Sides
import org.lineageos.pcprint.core.ipp.StateReasons
import org.lineageos.pcprint.services

private const val TAG = "PcPrint"

/**
 * The print service behind Settings > Printing and every app's print dialog: lists the printers the app
 * knows, gives the dialog their paper sizes and options, and sends and follows the jobs.
 */
class PcPrintService : PrintService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var shared: PrintServices
    private lateinit var sender: JobSender
    private val running = mutableMapOf<PrintJobId, RunningJob>()

    /** A job being sent or followed: its coroutine, and the printer job ids once accepted. */
    private class RunningJob {
        var job: Job? = null
        var client: IppClient? = null
        var printerJobs: List<Int> = emptyList()
        @Volatile var isCancelled = false
    }

    override fun onCreate() {
        super.onCreate()
        shared = services
        sender = JobSender(this, shared.connections)
    }

    override fun onConnected() = shared.startDiscovery()

    override fun onDisconnected() = shared.stopDiscovery()

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    override fun onCreatePrinterDiscoverySession(): PrinterDiscoverySession = Session()

    override fun onPrintJobQueued(printJob: PrintJob) {
        val runningJob = RunningJob()
        running[printJob.id] = runningJob
        runningJob.job = scope.launch { runJob(printJob, runningJob) }
    }

    override fun onRequestCancelPrintJob(printJob: PrintJob) {
        val runningJob = running.remove(printJob.id)
        runningJob?.isCancelled = true
        runningJob?.job?.cancel()
        val client = runningJob?.client
        val ids = runningJob?.printerJobs.orEmpty()
        if (client != null && ids.isNotEmpty()) {
            shared.scope.launch(Dispatchers.IO) { ids.forEach { runCatching { client.cancelJob(it) } } }
        }
        printJob.cancel()
    }

    // Jobs.

    private suspend fun runJob(printJob: PrintJob, holder: RunningJob) {
        val entry = entryFor(printJob.info.printerId)
        if (entry == null) {
            fail(printJob, R.string.job_error_printer_gone)
            return
        }
        printJob.start()
        printJob.setStatus(R.string.job_status_preparing)
        val document = printJob.document.data
        if (document == null) {
            fail(printJob, R.string.job_error_no_document)
            return
        }
        val pdf = File.createTempFile("print", ".pdf", cacheDir)
        try {
            withContext(Dispatchers.IO) { document.use { FileInputStream(it.fileDescriptor).use { input -> pdf.outputStream().use { out -> input.copyTo(out) } } } }
            sendAndFollow(printJob, entry, pdf, holder)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Print job failed", e)
            if (!holder.isCancelled) fail(printJob, Texts.jobErrorOf(e))
        } finally {
            pdf.delete()
            running.remove(printJob.id)
        }
    }

    private suspend fun sendAndFollow(printJob: PrintJob, entry: PrinterEntry, pdf: File, holder: RunningJob) {
        val description = shared.status.descriptionFor(entry) ?: throw UnreachableException()
        val options = optionsOf(printJob, description)
        // PrintJob may only be read on the main thread: take the label before going to IO.
        val label = printJob.info.label
        val prepared = withContext(Dispatchers.IO) {
            sender.prepare(description, options, pdf, label, { holder.isCancelled }) { progress ->
                scope.launch { printJob.setProgress(progress * PREPARE_SHARE) }
            }
        }
        printJob.setStatus(R.string.job_status_sending)
        val sent = try {
            withContext(Dispatchers.IO) { sender.send(entry, prepared) }
        } finally {
            prepared.discard()
        }
        holder.client = sent.client
        holder.printerJobs = sent.ids
        printJob.setProgress(PREPARE_SHARE)
        val finals = sent.ids.map { id ->
            withContext(Dispatchers.IO) { sender.follow(sent.client, id) { status -> scope.launch { showProgress(printJob, entry, status) } } }
        }
        finish(printJob, finals)
    }

    private fun showProgress(printJob: PrintJob, entry: PrinterEntry, status: JobStatus) {
        if (!printJob.isStarted && !printJob.isBlocked) return
        // A stopped job is usually a stopped printer (no paper, a jam): its reasons say why.
        val isStopped = status.state == JobState.PROCESSING_STOPPED || status.reasons.any { it.startsWith("printer-stopped") }
        if (isStopped) shared.scope.launch { shared.status.refresh(entry, withJobs = false) }
        val printerReasons = if (isStopped) shared.status.statusOf(entry.id).description?.stateReasons.orEmpty() else emptyList()
        val issues = StateReasons.issuesOf(status.reasons + printerReasons)
        val blocking = issues.firstOrNull { it.isError }
        if (isStopped || blocking != null) {
            printJob.block(getString(Texts.PROBLEMS.getValue((blocking ?: issues.firstOrNull())?.problem ?: Problem.OTHER)))
            return
        }
        if (printJob.isBlocked) printJob.start()
        printJob.setStatus(Texts.JOB_STATES[status.state] ?: R.string.job_printing)
    }

    private fun finish(printJob: PrintJob, finals: List<JobStatus>) {
        val worst = finals.minByOrNull { FINISH_ORDER.indexOf(it.state).takeIf { i -> i >= 0 } ?: 0 }
        val outcomes: Map<Int, () -> Unit> = mapOf(
            JobState.COMPLETED to { printJob.complete() },
            JobState.CANCELED to { printJob.cancel() },
            JobState.ABORTED to { printJob.fail(getString(R.string.job_error_aborted)) },
        )
        (outcomes[worst?.state] ?: { printJob.complete() })()
    }

    private fun fail(printJob: PrintJob, text: Int) {
        if (printJob.isQueued) printJob.start()
        printJob.fail(getString(text))
    }

    private fun optionsOf(printJob: PrintJob, description: PrinterDescription): PrintOptions {
        val attributes = printJob.info.attributes
        val size = attributes.mediaSize ?: PrintAttributes.MediaSize.ISO_A4
        val quality = printJob.getAdvancedIntOption(OPTION_QUALITY).takeIf { printJob.hasAdvancedOption(OPTION_QUALITY) && it > 0 }
        return PrintOptions(
            media = Capabilities.pwgNameOf(size),
            isColor = attributes.colorMode == PrintAttributes.COLOR_MODE_COLOR && description.isColor,
            sides = Capabilities.SIDES_BY_DUPLEX[attributes.duplexMode] ?: Sides.ONE,
            quality = quality,
            copies = printJob.info.copies.coerceAtLeast(1),
        )
    }

    private fun entryFor(id: PrinterId?): PrinterEntry? = id?.let { printerId -> shared.printers.value.firstOrNull { it.id == printerId.localId } }

    // Discovery.

    /** One print dialog (or Settings page): the printers it lists and the ones it shows in detail. */
    private inner class Session : PrinterDiscoverySession() {
        private val sessionScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        private var listing: Job? = null
        private val tracking = mutableMapOf<PrinterId, Job>()

        override fun onStartPrinterDiscovery(priorityList: List<PrinterId>) {
            listing?.cancel()
            listing = sessionScope.launch {
                shared.printers.collectLatest { entries -> publish(entries) }
            }
        }

        private fun publish(entries: List<PrinterEntry>) {
            if (isDestroyed) return
            val ids = entries.map { generatePrinterId(it.id) }.toSet()
            val gone = printers.map { it.id }.filter { it !in ids }
            if (gone.isNotEmpty()) removePrinters(gone)
            val known = printers.associateBy { it.id }
            val fresh = entries.filter { known[generatePrinterId(it.id)] == null }.map { infoOf(it, withCapabilities = false) }
            if (fresh.isNotEmpty()) addPrinters(fresh)
        }

        override fun onStopPrinterDiscovery() {
            listing?.cancel()
            listing = null
        }

        override fun onValidatePrinters(printerIds: List<PrinterId>) {
            printerIds.forEach { id -> sessionScope.launch { refresh(id) } }
        }

        override fun onStartPrinterStateTracking(printerId: PrinterId) {
            tracking.remove(printerId)?.cancel()
            tracking[printerId] = sessionScope.launch {
                while (isActive) {
                    refresh(printerId)
                    delay(TRACK_MS)
                }
            }
        }

        override fun onStopPrinterStateTracking(printerId: PrinterId) {
            tracking.remove(printerId)?.cancel()
        }

        override fun onDestroy() {
            sessionScope.cancel()
            tracking.clear()
        }

        private suspend fun refresh(id: PrinterId) {
            val entry = entryFor(id) ?: return
            shared.status.refresh(entry, withJobs = false)
            if (isDestroyed) return
            addPrinters(listOf(infoOf(entry, withCapabilities = true)))
        }

        private fun infoOf(entry: PrinterEntry, withCapabilities: Boolean): PrinterInfo {
            val id = generatePrinterId(entry.id)
            val status = shared.status.statusOf(entry.id)
            val description = status.description
            val builder = PrinterInfo.Builder(id, entry.name.ifBlank { description?.name.orEmpty() }.ifBlank { entry.id }, statusOf(entry))
                .setDescription(listOf(entry.model.ifBlank { description?.makeAndModel.orEmpty() }, entry.location).filter { it.isNotBlank() }.joinToString(" · "))
                .setIconResourceId(R.drawable.ic_printer)
                .setInfoIntent(infoIntentOf(entry))
            if (withCapabilities && description != null) {
                runCatching { Capabilities.build(id, description) }
                    .onSuccess { builder.setCapabilities(it) }
                    .onFailure { Log.w(TAG, "Bad capabilities of ${entry.id}", it) }
            }
            return builder.build()
        }

        private fun statusOf(entry: PrinterEntry): Int {
            val status = shared.status.statusOf(entry.id)
            if (status.error != null) return PrinterInfo.STATUS_UNAVAILABLE
            return PRINTER_STATUSES[status.description?.state] ?: PrinterInfo.STATUS_IDLE
        }

        private fun infoIntentOf(entry: PrinterEntry): PendingIntent {
            val intent = Intent(this@PcPrintService, MainActivity::class.java)
                .putExtra(MainActivity.EXTRA_DEVICE, entry.id)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            return PendingIntent.getActivity(this@PcPrintService, entry.id.hashCode(), intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }
    }

    companion object {
        const val OPTION_QUALITY = "print-quality"
        private const val PREPARE_SHARE = 0.5f
        private const val TRACK_MS = 15_000L
        private val FINISH_ORDER = listOf(JobState.ABORTED, JobState.CANCELED, JobState.COMPLETED)
        private val PRINTER_STATUSES: Map<PrinterState?, Int> = mapOf(
            PrinterState.IDLE to PrinterInfo.STATUS_IDLE,
            PrinterState.PROCESSING to PrinterInfo.STATUS_BUSY,
            PrinterState.STOPPED to PrinterInfo.STATUS_BUSY,
        )
    }
}
