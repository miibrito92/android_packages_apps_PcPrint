package org.lineageos.pcprint

import android.app.Application
import android.content.Context
import android.provider.Settings
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import org.lineageos.pcprint.core.Endpoint
import org.lineageos.pcprint.core.Origin
import org.lineageos.pcprint.core.PrinterEntry
import org.lineageos.pcprint.core.ScannerEntry
import org.lineageos.pcprint.core.ServiceRecords
import org.lineageos.pcprint.core.escl.EsclClient
import android.hardware.usb.UsbManager
import org.lineageos.pcprint.drivers.CupsDrivers
import org.lineageos.pcprint.drivers.DriversState
import org.lineageos.pcprint.net.NetworkDiscovery
import org.lineageos.pcprint.usb.UsbBridge
import org.lineageos.pcprint.usb.UsbIppDevice
import org.lineageos.pcprint.usb.UsbPrinters

class PrintApplication : Application() {
    lateinit var services: PrintServices
        private set

    override fun onCreate() {
        super.onCreate()
        services = PrintServices(this)
        // The USB bridges as soon as the process runs (BootReceiver starts it with the session).
        services.refreshDrivers()
    }
}

val Context.services: PrintServices get() = (applicationContext as PrintApplication).services

/**
 * What the app's windows and the print service share: the devices found on the network and on USB,
 * the printers added by address, connections and the last known state of each printer.
 */
class PrintServices(val app: Application) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val settings = PrintSettings(app)
    val network = NetworkDiscovery(app)
    val usb = UsbPrinters(app)
    val connections = Connections(usb, settings, ::userName, ::language)
    val status = PrinterStatusRepository(connections)
    val drivers = CupsDrivers(app, settings::portForUsb, ::userName)
    val usbBridge = UsbBridge(app.getSystemService(UsbManager::class.java), settings::portForUsb, usb::ensurePermission)

    /** USB printers whose eSCL server answered: they scan too. */
    private val usbScanners = MutableStateFlow<Set<String>>(emptySet())
    private val probedUsb = java.util.Collections.synchronizedSet(mutableSetOf<String>())

    val printers: StateFlow<List<PrinterEntry>> = combine(network.records, usb.devices, settings.saved, drivers.queues) { records, devices, saved, queues ->
        val found = ServiceRecords.printersOf(records.values.toList())
        val foundKeys = found.flatMap { it.endpoints }.map { it.key }.toSet()
        val added = saved.filterNot { it.endpoint.key in foundKeys }.map { it.toEntry() }
        (devices.map(::usbPrinterOf) + found + added + queues).sortedWith(compareBy({ it.origin != Origin.USB }, { it.name.lowercase() }))
    }.stateIn(scope, SharingStarted.Eagerly, emptyList())

    val scanners: StateFlow<List<ScannerEntry>> = combine(network.records, usb.devices, usbScanners) { records, devices, scanning ->
        val found = ServiceRecords.scannersOf(records.values.toList())
        val usbFound = devices.filter { it.key in scanning }.map(::usbScannerOf)
        (usbFound + found).sortedWith(compareBy({ it.origin != Origin.USB }, { it.name.lowercase() }))
    }.stateIn(scope, SharingStarted.Eagerly, emptyList())

    private var users = 0

    init {
        usb.devices.onEach { devices -> devices.filter { probedUsb.add(it.key) }.forEach(::probeUsbScanner) }.launchIn(scope)
    }

    /** The app's windows and the print service each start discovery while they need it. */
    @Synchronized
    fun startDiscovery() {
        users++
        if (users > 1) return
        network.start()
        usb.start()
        refreshDrivers()
    }

    /** Reads the drivers' state and queues, and keeps a USB bridge for every USB printer with a queue. */
    fun refreshDrivers() {
        scope.launch(Dispatchers.IO) {
            drivers.refresh()
            val keys = if (drivers.state.value is DriversState.Ready) settings.usbPorts().keys else emptySet()
            usbBridge.serve(keys)
        }
    }

    @Synchronized
    fun stopDiscovery() {
        users = (users - 1).coerceAtLeast(0)
        if (users == 0) network.stop()
    }

    fun refreshDiscovery() {
        network.restart()
        usb.refresh()
        refreshDrivers()
    }

    private fun usbPrinterOf(device: UsbIppDevice) = PrinterEntry(
        id = "usb:${device.key}",
        name = device.name.ifBlank { device.maker },
        model = listOf(device.maker, device.name).filter { it.isNotBlank() }.joinToString(" "),
        location = "",
        endpoints = listOf(Endpoint.Usb(device.key, "/ipp/print")),
        origin = Origin.USB,
    )

    private fun usbScannerOf(device: UsbIppDevice) = ScannerEntry(
        id = "usbscan:${device.key}",
        name = device.name.ifBlank { device.maker },
        model = listOf(device.maker, device.name).filter { it.isNotBlank() }.joinToString(" "),
        endpoints = listOf(Endpoint.Usb(device.key, "/eSCL")),
        origin = Origin.USB,
    )

    private fun probeUsbScanner(device: UsbIppDevice) {
        scope.launch(Dispatchers.IO) {
            val transport = usb.transportFor(device.key) ?: return@launch
            val hasScanner = runCatching { EsclClient(transport, "/eSCL").capabilities() }.isSuccess
            if (hasScanner) usbScanners.value = usbScanners.value + device.key
        }
    }

    /** The computer's name: printers show it as the owner of each job. */
    fun userName(): String = Settings.Global.getString(app.contentResolver, Settings.Global.DEVICE_NAME)?.takeIf { it.isNotBlank() } ?: "LineageOS"

    fun language(): String = Locale.getDefault().toLanguageTag().lowercase()
}
