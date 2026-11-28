package org.lineageos.pcprint.usb

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.util.Log
import java.io.BufferedInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.lineageos.pcprint.core.http.HttpRequest
import org.lineageos.pcprint.core.http.HttpResponse
import org.lineageos.pcprint.core.http.HttpTransport
import org.lineageos.pcprint.core.http.HttpWire

private const val TAG = "PcPrint"

/** A plugged-in printer that speaks IPP over USB. */
data class UsbIppDevice(val key: String, val name: String, val maker: String, val deviceName: String)

/**
 * IPP-over-USB printers (USB-IF "IPP over USB": interfaces of class 7, subclass 1, protocol 4). Each such
 * interface carries one HTTP connection on its bulk endpoints; the printer's IPP and eSCL servers answer
 * there. The app is privileged, so it grants itself access to the device instead of asking.
 */
class UsbPrinters(private val context: Context) {
    private val manager = context.getSystemService(UsbManager::class.java)
    private val _devices = MutableStateFlow<List<UsbIppDevice>>(emptyList())
    val devices: StateFlow<List<UsbIppDevice>> = _devices
    private val connections = mutableMapOf<String, UsbIppConnection>()
    private var isStarted = false

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val device = intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
            if (intent.action == UsbManager.ACTION_USB_DEVICE_DETACHED && device != null) close(device.deviceName)
            refresh()
        }
    }

    @Synchronized
    fun start() {
        if (isStarted) return
        isStarted = true
        val filter = IntentFilter().apply {
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
        }
        context.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
        refresh()
    }

    fun refresh() {
        _devices.value = manager.deviceList.values.filter { ippInterfacesOf(it).isNotEmpty() }.mapNotNull(::describe)
    }

    private fun describe(device: UsbDevice): UsbIppDevice? {
        if (!ensurePermission(device)) return null
        val serial = runCatching { device.serialNumber }.getOrNull() ?: device.deviceName
        val key = "%04x:%04x:%s".format(device.vendorId, device.productId, serial)
        return UsbIppDevice(key, device.productName.orEmpty(), device.manufacturerName.orEmpty(), device.deviceName)
    }

    private fun ensurePermission(device: UsbDevice): Boolean {
        if (manager.hasPermission(device)) return true
        return try {
            manager.grantPermission(device, context.packageName)
            manager.hasPermission(device)
        } catch (e: SecurityException) {
            Log.w(TAG, "Cannot use ${device.deviceName}", e)
            false
        }
    }

    /** The HTTP channel to a plugged-in printer, opened the first time it is needed. */
    @Synchronized
    fun transportFor(key: String): HttpTransport? {
        val info = _devices.value.firstOrNull { it.key == key } ?: return null
        connections[info.deviceName]?.takeIf { it.isOpen }?.let { return it }
        val device = manager.deviceList[info.deviceName] ?: return null
        val connection = UsbIppConnection.open(manager, device) ?: return null
        connections[info.deviceName] = connection
        return connection
    }

    @Synchronized
    private fun close(deviceName: String) {
        connections.remove(deviceName)?.shutdown()
    }

    companion object {
        private const val SUBCLASS_PRINTER = 1
        private const val PROTOCOL_IPP_USB = 4

        fun ippInterfacesOf(device: UsbDevice): List<UsbInterface> = (0 until device.interfaceCount).map { device.getInterface(it) }
            .filter { it.interfaceClass == UsbConstants.USB_CLASS_PRINTER && it.interfaceSubclass == SUBCLASS_PRINTER }
            .filter { it.interfaceProtocol == PROTOCOL_IPP_USB }
    }
}

/** One IPP-USB interface: an HTTP connection that stays open. */
private class UsbChannel(val connection: UsbDeviceConnection, val usbInterface: UsbInterface, inEndpoint: UsbEndpoint, outEndpoint: UsbEndpoint) {
    @Volatile var isClosed = false
    val input: InputStream = BufferedInputStream(BulkInput(connection, inEndpoint) { isClosed }, BUFFER)
    val output: OutputStream = BulkOutput(connection, outEndpoint) { isClosed }

    /** Leftovers of an answer read halfway (an error) would mix with the next one. */
    fun drain() {
        val buf = ByteArray(BUFFER)
        val inEp = (0 until usbInterface.endpointCount).map { usbInterface.getEndpoint(it) }.first { it.direction == UsbConstants.USB_DIR_IN }
        while (connection.bulkTransfer(inEp, buf, buf.size, DRAIN_TIMEOUT_MS) > 0) Unit
    }

    companion object {
        const val BUFFER = 16 * 1024
        private const val DRAIN_TIMEOUT_MS = 50
    }
}

/** Reads bulk IN transfers; waits through timeouts while the printer works, up to [WAIT_MS]. */
private class BulkInput(private val connection: UsbDeviceConnection, private val endpoint: UsbEndpoint, private val isClosed: () -> Boolean) : InputStream() {
    private val one = ByteArray(1)

    override fun read(): Int = if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xff

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        val deadline = System.currentTimeMillis() + WAIT_MS
        while (true) {
            if (isClosed()) throw IOException("USB device closed")
            val n = connection.bulkTransfer(endpoint, b, off, len, TRANSFER_TIMEOUT_MS)
            if (n > 0) return n
            if (System.currentTimeMillis() > deadline) throw IOException("USB read timed out")
        }
    }

    companion object {
        private const val TRANSFER_TIMEOUT_MS = 1000
        private const val WAIT_MS = 5 * 60 * 1000L
    }
}

private class BulkOutput(private val connection: UsbDeviceConnection, private val endpoint: UsbEndpoint, private val isClosed: () -> Boolean) : OutputStream() {
    override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)

    override fun write(b: ByteArray, off: Int, len: Int) {
        var done = 0
        var stalls = 0
        while (done < len) {
            if (isClosed()) throw IOException("USB device closed")
            val n = connection.bulkTransfer(endpoint, b, off + done, minOf(len - done, CHUNK), TRANSFER_TIMEOUT_MS)
            if (n > 0) {
                done += n
                stalls = 0
                continue
            }
            if (++stalls > MAX_STALLS) throw IOException("USB write timed out")
        }
    }

    companion object {
        private const val CHUNK = 16 * 1024
        private const val TRANSFER_TIMEOUT_MS = 2000
        private const val MAX_STALLS = 150
    }
}

/**
 * The IPP-USB interfaces of one printer, each a keep-alive HTTP connection; a request waits for a free one.
 * IPP-USB answers at "localhost".
 */
class UsbIppConnection private constructor(private val connection: UsbDeviceConnection, private val channels: List<UsbChannel>) : HttpTransport {
    private val free = LinkedBlockingQueue(channels)
    @Volatile var isOpen = true
        private set

    override val authority: String = "localhost"
    override val ippScheme: String = "ipp"

    override fun exchange(request: HttpRequest): HttpResponse {
        if (!isOpen) throw IOException("USB printer unplugged")
        val channel = free.poll(WAIT_FOR_CHANNEL_S, TimeUnit.SECONDS) ?: throw IOException("USB printer busy")
        try {
            HttpWire.write(request, authority, keepAlive = true, channel.output)
            return HttpWire.read(channel.input, request.method)
        } catch (e: IOException) {
            runCatching { channel.drain() }
            throw e
        } finally {
            free.put(channel)
        }
    }

    fun shutdown() {
        isOpen = false
        channels.forEach {
            it.isClosed = true
            runCatching { connection.releaseInterface(it.usbInterface) }
        }
        runCatching { connection.close() }
    }

    companion object {
        private const val WAIT_FOR_CHANNEL_S = 120L

        fun open(manager: UsbManager, device: UsbDevice): UsbIppConnection? {
            val connection = manager.openDevice(device) ?: return null
            val channels = UsbPrinters.ippInterfacesOf(device).distinctBy { it.id }.mapNotNull { openChannel(connection, it) }
            if (channels.isEmpty()) {
                connection.close()
                return null
            }
            channels.forEach { runCatching { it.drain() } }
            return UsbIppConnection(connection, channels)
        }

        private fun openChannel(connection: UsbDeviceConnection, usbInterface: UsbInterface): UsbChannel? {
            val endpoints = (0 until usbInterface.endpointCount).map { usbInterface.getEndpoint(it) }
                .filter { it.type == UsbConstants.USB_ENDPOINT_XFER_BULK }
            val inEp = endpoints.firstOrNull { it.direction == UsbConstants.USB_DIR_IN } ?: return null
            val outEp = endpoints.firstOrNull { it.direction == UsbConstants.USB_DIR_OUT } ?: return null
            if (!connection.claimInterface(usbInterface, true)) return null
            if (usbInterface.alternateSetting != 0 && !connection.setInterface(usbInterface)) {
                connection.releaseInterface(usbInterface)
                return null
            }
            return UsbChannel(connection, usbInterface, inEp, outEp)
        }
    }
}
