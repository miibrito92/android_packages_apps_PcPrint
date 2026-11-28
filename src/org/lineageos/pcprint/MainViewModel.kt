package org.lineageos.pcprint

import android.app.Activity
import android.app.Application
import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.lineageos.pcprint.core.AppCommand
import org.lineageos.pcprint.core.Endpoint
import org.lineageos.pcprint.core.Origin
import org.lineageos.pcprint.core.PrinterAddress
import org.lineageos.pcprint.core.PrinterEntry
import org.lineageos.pcprint.core.SavedPrinter
import org.lineageos.pcprint.core.ScanChoices
import org.lineageos.pcprint.core.ScanPlanner
import org.lineageos.pcprint.core.ScannerEntry
import org.lineageos.pcprint.core.Selection
import org.lineageos.pcprint.core.AreaPreset
import org.lineageos.pcprint.core.escl.ScanSource
import org.lineageos.pcprint.core.ipp.MediaNames
import org.lineageos.pcprint.core.ipp.PrintOptions
import org.lineageos.pcprint.core.ipp.PrinterDescription
import org.lineageos.pcprint.core.ipp.Sides
import org.lineageos.pcprint.drivers.DriverWizard
import org.lineageos.pcprint.print.JobSender
import org.lineageos.pcprint.render.TestPage
import org.lineageos.pcprint.scan.ScanJobs
import org.lineageos.pcprint.scan.ScanOutput

private const val TAG = "PcPrint"

/** The window: which device is shown, the scanners' sessions, dialogs, menus and messages. */
class MainViewModel(app: Application) : AndroidViewModel(app) {
    val services = app.services
    private val sender = JobSender(app, services.connections)
    private val scanJobs = ScanJobs(services.connections, File(app.cacheDir, "pages"))
    private val output = ScanOutput(app)

    var selected by mutableStateOf<DeviceRef?>(null)
        private set
    var dialog by mutableStateOf<AppDialog?>(null)
    var menu by mutableStateOf<MenuRequest?>(null)
    var addPrinter by mutableStateOf(AddPrinterState())
        private set
    var isTyping by mutableStateOf(false)
    var isSendingTestPage by mutableStateOf(false)
        private set
    private val scannerStates = mutableStateMapOf<String, ScannerState>()
    private var scanJob: Job? = null
    @Volatile private var isScanCancelled = false

    val messages = Channel<UiMessage>(Channel.BUFFERED)

    val driverWizard = DriverWizard(services, viewModelScope) { name ->
        dialog = null
        messages.trySend(UiMessage(R.string.message_printer_added, listOf(name)))
    }

    /** Things only the activity can do (start other apps). */
    val activityActions = Channel<(Activity) -> Unit>(Channel.BUFFERED)

    private val commands: Map<AppCommand, () -> Unit> = mapOf(
        AppCommand.REFRESH to ::refresh,
        AppCommand.ADD_PRINTER to ::openAddPrinter,
        AppCommand.TEST_PAGE to { selectedPrinter()?.let(::sendTestPage) },
        AppCommand.REMOVE to { selectedPrinter()?.takeIf { it.origin in REMOVABLE }?.let { dialog = AppDialog.RemovePrinter(it) } },
        AppCommand.PREVIEW to { selectedScanner()?.let(::preview) },
        AppCommand.SCAN to { selectedScanner()?.let(::scan) },
        AppCommand.SAVE to { selectedScanner()?.let(::save) },
        AppCommand.SHARE to { selectedScanner()?.let(::share) },
        AppCommand.DELETE_PAGE to { onSelectedPage { scanner, index -> deletePage(scanner, index) } },
        AppCommand.MOVE_PAGE_BACK to { onSelectedPage { scanner, index -> movePage(scanner, index, index - 1) } },
        AppCommand.MOVE_PAGE_FORWARD to { onSelectedPage { scanner, index -> movePage(scanner, index, index + 1) } },
        AppCommand.ROTATE_PAGE to { onSelectedPage { scanner, index -> rotatePage(scanner, index) } },
        AppCommand.NEXT_DEVICE to { stepDevice(1) },
        AppCommand.PREVIOUS_DEVICE to { stepDevice(-1) },
        AppCommand.SHORTCUTS to { dialog = AppDialog.Shortcuts },
        AppCommand.ESCAPE to ::escape,
    )

    fun run(command: AppCommand) = commands[command]?.invoke()

    // Devices.

    fun select(ref: DeviceRef) {
        selected = ref
        if (ref is DeviceRef.Scanner) scannerFor(ref.id)?.let { if (stateOf(it).caps == null) loadScanner(it) }
    }

    fun selectById(id: String) {
        val isScanner = services.scanners.value.any { it.id == id }
        select(if (isScanner) DeviceRef.Scanner(id) else DeviceRef.Printer(id))
    }

    fun printerFor(id: String): PrinterEntry? = services.printers.value.firstOrNull { it.id == id }

    fun scannerFor(id: String): ScannerEntry? = services.scanners.value.firstOrNull { it.id == id }

    fun selectedPrinter(): PrinterEntry? = (selected as? DeviceRef.Printer)?.let { printerFor(it.id) }

    fun selectedScanner(): ScannerEntry? = (selected as? DeviceRef.Scanner)?.let { scannerFor(it.id) }

    private fun stepDevice(step: Int) {
        val all: List<DeviceRef> = services.printers.value.map { DeviceRef.Printer(it.id) } + services.scanners.value.map { DeviceRef.Scanner(it.id) }
        if (all.isEmpty()) return
        val index = all.indexOf(selected)
        select(all[((if (index < 0) 0 else index + step) + all.size) % all.size])
    }

    fun refresh() {
        services.refreshDiscovery()
        selectedPrinter()?.let { refreshPrinter(it) }
        selectedScanner()?.let(::loadScanner)
    }

    private fun escape() {
        if (menu != null) {
            menu = null
            return
        }
        dialog = null
    }

    // Printers.

    fun refreshPrinter(entry: PrinterEntry) {
        viewModelScope.launch { services.status.refresh(entry) }
    }

    fun sendTestPage(entry: PrinterEntry) {
        if (isSendingTestPage) return
        isSendingTestPage = true
        viewModelScope.launch {
            try {
                val description = services.status.refresh(entry, withJobs = false) ?: return@launch showError(R.string.error_unreachable)
                withContext(Dispatchers.IO) { printTestPage(entry, description) }
                messages.trySend(UiMessage(R.string.message_test_page_sent, listOf(entry.name)))
                services.status.refresh(entry)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Test page failed", e)
                showError(Texts.jobErrorOf(e))
            } finally {
                isSendingTestPage = false
            }
        }
    }

    private fun printTestPage(entry: PrinterEntry, description: PrinterDescription) {
        val app = getApplication<Application>()
        val media = description.mediaDefault ?: TEST_PAGE_SIZES.firstOrNull { it in description.media } ?: TEST_PAGE_SIZES.first()
        val dims = MediaNames.parse(media) ?: return
        val pdf = File.createTempFile("test", ".pdf", app.cacheDir)
        try {
            TestPage.build(app, entry.name, description, media, dims, pdf)
            val options = PrintOptions(media, description.isColor, Sides.ONE, null, 1)
            val name = app.getString(R.string.test_page_job_name)
            val prepared = sender.prepare(description, options, pdf, name, { false }) {}
            try {
                sender.send(entry, prepared)
            } finally {
                prepared.discard()
            }
        } finally {
            pdf.delete()
        }
    }

    fun cancelJob(entry: PrinterEntry, jobId: Int) {
        viewModelScope.launch {
            val result = runCatching { withContext(Dispatchers.IO) { services.connections.withPrinter(entry) { it.cancelJob(jobId) } } }
            if (result.isFailure) showError(R.string.error_cancel_job)
            services.status.refresh(entry)
        }
    }

    fun removePrinter(entry: PrinterEntry) {
        if (selected?.id == entry.id) selected = null
        if (entry.origin != Origin.DRIVER) {
            services.settings.removePrinter(entry.id)
            messages.trySend(UiMessage(R.string.message_printer_removed, listOf(entry.name)))
            return
        }
        viewModelScope.launch {
            val result = runCatching { withContext(Dispatchers.IO) { services.drivers.removeQueue(entry) } }
            messages.trySend(UiMessage(if (result.isSuccess) R.string.message_printer_removed else R.string.drivers_error_remove_queue, listOf(entry.name)))
        }
    }

    // Printer drivers.

    fun openDrivers() {
        select(DeviceRef.Drivers)
        services.refreshDrivers()
    }

    fun installDrivers() {
        viewModelScope.launch(Dispatchers.IO) {
            services.drivers.install()
            services.refreshDrivers()
        }
    }

    fun removeDrivers() {
        viewModelScope.launch(Dispatchers.IO) {
            services.drivers.uninstall()
            services.settings.forgetUsbPorts()
            services.refreshDrivers()
        }
        messages.trySend(UiMessage(R.string.message_drivers_removing))
    }

    fun openAddDriverPrinter() {
        driverWizard.open()
        dialog = AppDialog.AddDriverPrinter
    }

    fun trustCertificate(key: String) {
        services.connections.trustAgain(key)
        refresh()
    }

    /** The printer's own web page: printer-more-info, the adminurl of its record, or its address. */
    fun webPageOf(entry: PrinterEntry): String? {
        val description = services.status.statusOf(entry.id).description
        description?.moreInfo?.takeIf { it.startsWith("http") }?.let { return it }
        entry.adminUrl?.takeIf { it.startsWith("http") }?.let { return it }
        val network = entry.endpoints.filterIsInstance<Endpoint.Network>().firstOrNull() ?: return null
        val host = if (network.host.contains(':')) "[${network.host.substringBefore('%')}]" else network.host
        return "${if (network.isTls) "https" else "http"}://$host:${network.port}/"
    }

    fun openWebPage(url: String) = activityActions.trySend { activity ->
        runCatching { activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }.onFailure { showError(R.string.error_no_browser) }
    }

    // Adding a printer by address.

    fun openAddPrinter() {
        addPrinter = AddPrinterState()
        dialog = AppDialog.AddPrinter
    }

    fun setAddress(text: String) {
        addPrinter = AddPrinterState(address = text)
    }

    fun checkAddress() {
        val typed = addPrinter.address
        val endpoint = PrinterAddress.parse(typed) ?: return run { addPrinter = addPrinter.copy(error = R.string.add_error_address) }
        val hasPath = typed.substringAfter("://").contains('/')
        val hasScheme = typed.contains("://")
        addPrinter = addPrinter.copy(isChecking = true, error = null, found = null)
        viewModelScope.launch {
            val paths = if (hasPath) listOf(endpoint) else PATH_GUESSES.map { endpoint.copy(path = it) }
            val candidates = if (hasScheme) paths else paths + paths.map { it.copy(isTls = true) }
            val found = withContext(Dispatchers.IO) { candidates.firstNotNullOfOrNull(::probe) }
            if (addPrinter.address != typed) return@launch
            addPrinter = found?.let { (e, d) -> addPrinter.copy(isChecking = false, found = d, endpoint = e) }
                ?: addPrinter.copy(isChecking = false, error = R.string.add_error_no_printer)
        }
    }

    private fun probe(endpoint: Endpoint.Network): Pair<Endpoint.Network, PrinterDescription>? = runCatching {
        val client = services.connections.ippClientFor(endpoint) ?: return null
        endpoint to PrinterDescription.parse(client.getPrinterAttributes())
    }.getOrNull()

    fun confirmAddPrinter() {
        val endpoint = addPrinter.endpoint ?: return
        val description = addPrinter.found ?: return
        val name = description.info.ifBlank { description.name }.ifBlank { description.makeAndModel }.ifBlank { endpoint.host }
        val saved = SavedPrinter(endpoint, name)
        services.settings.addPrinter(saved)
        dialog = null
        select(DeviceRef.Printer(saved.id))
        messages.trySend(UiMessage(R.string.message_printer_added, listOf(name)))
    }

    // Scanners.

    fun stateOf(entry: ScannerEntry): ScannerState = scannerStates[entry.id] ?: ScannerState()

    private fun update(entry: ScannerEntry, change: (ScannerState) -> ScannerState) {
        scannerStates[entry.id] = change(stateOf(entry))
    }

    fun loadScanner(entry: ScannerEntry) {
        update(entry) { it.copy(busy = ScanBusy.CAPABILITIES, error = null) }
        viewModelScope.launch {
            try {
                val caps = withContext(Dispatchers.IO) { scanJobs.capabilities(entry) }
                val status = withContext(Dispatchers.IO) { runCatching { services.connections.withScanner(entry) { it.status() } }.getOrNull() }
                update(entry) { s ->
                    val choices = s.choices?.let { c -> caps.sources[c.source]?.let { ScanPlanner.fitTo(it, c) } } ?: ScanPlanner.defaultsFor(caps)
                    s.copy(caps = caps, choices = choices, busy = null, feederHasPaper = status?.adfState?.let { status.hasPaperInFeeder })
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Scanner did not answer", e)
                update(entry) { it.copy(busy = null, error = DeviceErrors.of(e), certificateKey = DeviceErrors.certificateKeyOf(e)) }
            }
        }
    }

    fun setChoices(entry: ScannerEntry, choices: ScanChoices) {
        val caps = stateOf(entry).caps ?: return
        val input = caps.sources[choices.source] ?: return
        update(entry) { it.copy(choices = ScanPlanner.fitTo(input, choices)) }
    }

    fun setSelection(entry: ScannerEntry, selection: Selection) {
        val choices = stateOf(entry).choices ?: return
        val normalized = selection.normalized()
        val area = if (normalized.isUsable) AreaPreset.CUSTOM else AreaPreset.FULL
        update(entry) { it.copy(choices = choices.copy(area = area, selection = if (normalized.isUsable) normalized else Selection.ALL)) }
    }

    fun preview(entry: ScannerEntry) {
        val state = stateOf(entry)
        val caps = state.caps ?: return
        val choices = state.choices ?: return
        if (state.busy != null) return
        update(entry) { it.copy(busy = ScanBusy.PREVIEW) }
        viewModelScope.launch {
            try {
                val bitmap = withContext(Dispatchers.IO) { scanJobs.preview(entry, caps, choices) }
                update(entry) { it.copy(preview = bitmap, busy = null) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Preview failed", e)
                update(entry) { it.copy(busy = null) }
                showError(R.string.scan_error_preview)
            }
        }
    }

    fun scan(entry: ScannerEntry) {
        val state = stateOf(entry)
        val caps = state.caps ?: return
        val choices = state.choices ?: return
        if (state.busy != null) return
        isScanCancelled = false
        update(entry) { it.copy(busy = ScanBusy.SCAN) }
        scanJob = viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    scanJobs.scan(entry, caps, choices, { isScanCancelled }) { page ->
                        viewModelScope.launch { update(entry) { s -> s.copy(pages = s.pages.add(listOf(page)), selectedPage = s.pages.pages.size) } }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Scan failed", e)
                if (!isScanCancelled) showError(scanErrorOf(choices, e))
            } finally {
                update(entry) { it.copy(busy = null) }
            }
        }
    }

    private fun scanErrorOf(choices: ScanChoices, e: Exception): Int {
        val isFeeder = choices.source != ScanSource.FLATBED
        if (isFeeder && e is org.lineageos.pcprint.scan.NoPagesException) return R.string.scan_error_feeder_empty
        return Texts.DEVICE_ERRORS[DeviceErrors.of(e)] ?: R.string.scan_error
    }

    fun cancelScan() {
        isScanCancelled = true
        scanJob?.cancel()
    }

    fun selectPage(entry: ScannerEntry, index: Int?) = update(entry) { it.copy(selectedPage = index) }

    fun deletePage(entry: ScannerEntry, index: Int) {
        val page = stateOf(entry).pages.pages.getOrNull(index) ?: return
        update(entry) { s ->
            val pages = s.pages.remove(index)
            s.copy(pages = pages, selectedPage = s.selectedPage?.coerceAtMost(pages.pages.lastIndex)?.takeIf { it >= 0 })
        }
        page.file.delete()
    }

    fun movePage(entry: ScannerEntry, from: Int, to: Int) {
        val pages = stateOf(entry).pages
        if (to !in pages.pages.indices) return
        update(entry) { it.copy(pages = pages.move(from, to), selectedPage = to) }
    }

    fun rotatePage(entry: ScannerEntry, index: Int) {
        val page = stateOf(entry).pages.pages.getOrNull(index) ?: return
        update(entry) { it.copy(pages = it.pages.replace(index, page.copy(rotation = (page.rotation + 1) % 4))) }
    }

    fun clearPages(entry: ScannerEntry) {
        stateOf(entry).pages.pages.forEach { it.file.delete() }
        update(entry) { it.copy(pages = org.lineageos.pcprint.core.PageList(), selectedPage = null) }
    }

    private fun onSelectedPage(action: (ScannerEntry, Int) -> Unit) {
        val entry = selectedScanner() ?: return
        val index = stateOf(entry).selectedPage ?: return
        action(entry, index)
    }

    fun save(entry: ScannerEntry) {
        val state = stateOf(entry)
        val format = state.choices?.saveFormat ?: return
        if (state.pages.isEmpty || state.busy != null) return
        update(entry) { it.copy(busy = ScanBusy.SAVE) }
        viewModelScope.launch {
            try {
                val saved = withContext(Dispatchers.IO) { output.save(state.pages.pages, format) }
                val first = saved.uris.first()
                messages.trySend(
                    UiMessage(R.string.message_scan_saved, listOf(saved.folder), R.string.action_open) { activity ->
                        runCatching {
                            activity.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(first, format.mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                        }
                    },
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Save failed", e)
                showError(R.string.scan_error_save)
            } finally {
                update(entry) { it.copy(busy = null) }
            }
        }
    }

    fun share(entry: ScannerEntry) {
        val state = stateOf(entry)
        val format = state.choices?.saveFormat ?: return
        if (state.pages.isEmpty || state.busy != null) return
        update(entry) { it.copy(busy = ScanBusy.SHARE) }
        viewModelScope.launch {
            try {
                val files = withContext(Dispatchers.IO) { output.writeForSharing(state.pages.pages, format) }
                activityActions.trySend { activity -> activity.startActivity(shareIntentOf(files, format.mime)) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Share failed", e)
                showError(R.string.scan_error_save)
            } finally {
                update(entry) { it.copy(busy = null) }
            }
        }
    }

    private fun shareIntentOf(files: List<File>, mime: String): Intent {
        val uris = files.map(ShareProvider::uriFor)
        val intent = if (uris.size == 1) {
            Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris.first())
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
        }
        intent.type = mime
        intent.clipData = ClipData.newRawUri(null, uris.first()).apply { uris.drop(1).forEach { addItem(ClipData.Item(it)) } }
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        return Intent.createChooser(intent, null)
    }

    private fun showError(text: Int) {
        messages.trySend(UiMessage(text))
    }

    override fun onCleared() {
        scannerStates.values.forEach { state -> state.pages.pages.forEach { it.file.delete() } }
        super.onCleared()
    }

    companion object {
        private val TEST_PAGE_SIZES = listOf("iso_a4_210x297mm", "na_letter_8.5x11in")

        /** Printers the person put there: added by address, or a queue of the drivers. */
        val REMOVABLE = setOf(Origin.ADDED, Origin.DRIVER)

        /** Resources printers use for IPP when the person typed only an address. */
        private val PATH_GUESSES = listOf("/ipp/print", "/ipp/printer", "/ipp", "/")
    }
}
