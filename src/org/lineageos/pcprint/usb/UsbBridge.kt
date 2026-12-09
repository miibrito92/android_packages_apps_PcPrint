package org.lineageos.pcprint.usb

import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.util.Log
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread
import org.lineageos.pcprint.core.drivers.DeviceIds

private const val TAG = "PcPrint"

/** A plugged-in printer that needs a driver (USB printer class without IPP over USB). */
data class UsbDriverPrinter(val key: String, val name: String, val deviceId: String) {
    val model: String get() = DeviceIds.modelOf(DeviceIds.parse(deviceId)).ifBlank { name }
}

/**
 * USB printers that need a driver reach the drivers' CUPS through a TCP bridge on the loopback: CUPS
 * prints to socket://127.0.0.1:<port> and the bridge copies the bytes to the printer's bulk OUT endpoint
 * (and the printer's answers back). Android keeps the USB device; the container never sees it.
 */
class UsbBridge(
    private val manager: UsbManager,
    private val portFor: (String) -> Int,
    /** Gives the app access to the device; Android forgets that grant when it is unplugged or restarts. */
    private val grant: (UsbDevice) -> Boolean,
) {
    private val servers = mutableMapOf<String, ServerSocket>()

    /** Printers of class 7 subclass 1 that offer no IPP over USB (protocol 4) interface. */
    fun findPrinters(grant: (UsbDevice) -> Boolean): List<UsbDriverPrinter> =
        manager.deviceList.values.filter { printerInterfaceOf(it) != null && UsbPrinters.ippInterfacesOf(it).isEmpty() }
            .filter(grant)
            .map { device ->
                val serial = runCatching { device.serialNumber }.getOrNull() ?: device.deviceName
                UsbDriverPrinter(keyOf(device, serial), device.productName.orEmpty().ifBlank { device.manufacturerName.orEmpty() }, readDeviceId(device).orEmpty())
            }

    /** Listens for every printer key CUPS has a queue for; a key whose printer is unplugged refuses the data. */
    @Synchronized
    fun serve(keys: Collection<String>) {
        (servers.keys - keys.toSet()).forEach { servers.remove(it)?.close() }
        keys.filter { it !in servers }.forEach { key ->
            val server = runCatching { ServerSocket(portFor(key), BACKLOG, InetAddress.getByName(LOOPBACK)) }
                .onFailure { Log.w(TAG, "Cannot listen for $key", it) }.getOrNull() ?: return@forEach
            servers[key] = server
            thread(isDaemon = true, name = "usb-bridge-$key") { accept(server, key) }
        }
    }

    private fun accept(server: ServerSocket, key: String) {
        while (!server.isClosed) {
            val client = runCatching { server.accept() }.getOrNull() ?: continue
            runCatching { forward(client, key) }.onFailure { Log.w(TAG, "USB bridge of $key", it) }
            runCatching { client.close() }
        }
    }

    /** One CUPS job: everything that comes in goes to the printer, until CUPS closes the connection. */
    private fun forward(client: Socket, key: String) {
        val device = manager.deviceList.values.firstOrNull { keyMatches(it, key) } ?: throw IOException("printer unplugged")
        val usbInterface = printerInterfaceOf(device) ?: throw IOException("no printer interface")
        val endpoints = (0 until usbInterface.endpointCount).map { usbInterface.getEndpoint(it) }.filter { it.type == UsbConstants.USB_ENDPOINT_XFER_BULK }
        val out = endpoints.firstOrNull { it.direction == UsbConstants.USB_DIR_OUT } ?: throw IOException("no bulk out")
        val inEp = endpoints.firstOrNull { it.direction == UsbConstants.USB_DIR_IN }
        if (!grant(device)) throw IOException("no permission for the printer")
        val connection = manager.openDevice(device) ?: throw IOException("cannot open the printer")
        try {
            if (!connection.claimInterface(usbInterface, true)) throw IOException("printer busy")
            if (usbInterface.alternateSetting != 0) connection.setInterface(usbInterface)
            val reader = inEp?.let { ep ->
                thread(isDaemon = true) {
                    val buf = ByteArray(BUFFER)
                    val back = runCatching { client.getOutputStream() }.getOrNull() ?: return@thread
                    while (!client.isClosed) {
                        val n = connection.bulkTransfer(ep, buf, buf.size, READ_TIMEOUT_MS)
                        if (n > 0) runCatching { back.write(buf, 0, n) }.onFailure { return@thread }
                    }
                }
            }
            val input = client.getInputStream()
            val buf = ByteArray(BUFFER)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                writeAll(connection, out, buf, n)
            }
            client.shutdownOutput()
            reader?.join(READ_TIMEOUT_MS.toLong())
        } finally {
            runCatching { connection.releaseInterface(usbInterface) }
            connection.close()
        }
    }

    private fun writeAll(connection: android.hardware.usb.UsbDeviceConnection, out: android.hardware.usb.UsbEndpoint, buf: ByteArray, length: Int) {
        var done = 0
        var stalls = 0
        while (done < length) {
            val n = connection.bulkTransfer(out, buf, done, length - done, WRITE_TIMEOUT_MS)
            if (n > 0) {
                done += n
                stalls = 0
                continue
            }
            // A printer that is busy (warming up, out of paper) stops taking data for a while.
            if (++stalls > MAX_STALLS) throw IOException("the printer stopped taking data")
        }
    }

    /** IEEE 1284 GET_DEVICE_ID (USB printer class, request 0): a 2-byte big-endian length, then the id. */
    private fun readDeviceId(device: UsbDevice): String? {
        val usbInterface = printerInterfaceOf(device) ?: return null
        val connection = manager.openDevice(device) ?: return null
        return try {
            if (!connection.claimInterface(usbInterface, true)) return null
            val buf = ByteArray(DEVICE_ID_MAX)
            val index = (usbInterface.id shl 8) or usbInterface.alternateSetting
            val n = connection.controlTransfer(REQUEST_TYPE_CLASS_IN_INTERFACE, GET_DEVICE_ID, 0, index, buf, buf.size, CONTROL_TIMEOUT_MS)
            connection.releaseInterface(usbInterface)
            if (n < 2) return null
            val length = ((buf[0].toInt() and 0xff) shl 8 or (buf[1].toInt() and 0xff)).coerceIn(2, n)
            String(buf, 2, length - 2, Charsets.ISO_8859_1).trim()
        } finally {
            connection.close()
        }
    }

    private fun keyMatches(device: UsbDevice, key: String): Boolean {
        val serial = runCatching { device.serialNumber }.getOrNull() ?: device.deviceName
        return keyOf(device, serial) == key
    }

    companion object {
        private const val LOOPBACK = "127.0.0.1"
        private const val BACKLOG = 2
        private const val BUFFER = 16 * 1024
        private const val READ_TIMEOUT_MS = 500
        private const val WRITE_TIMEOUT_MS = 5000
        private const val MAX_STALLS = 120
        private const val CONTROL_TIMEOUT_MS = 2000
        private const val DEVICE_ID_MAX = 1024
        private const val REQUEST_TYPE_CLASS_IN_INTERFACE = 0xA1
        private const val GET_DEVICE_ID = 0
        private const val SUBCLASS_PRINTER = 1
        private val RAW_PROTOCOLS = setOf(1, 2, 3)

        fun keyOf(device: UsbDevice, serial: String): String = "%04x:%04x:%s".format(device.vendorId, device.productId, serial)

        /** The bidirectional (2) interface first, else unidirectional (1) or IEEE 1284.4 (3). */
        fun printerInterfaceOf(device: UsbDevice): UsbInterface? = (0 until device.interfaceCount).map { device.getInterface(it) }
            .filter { it.interfaceClass == UsbConstants.USB_CLASS_PRINTER && it.interfaceSubclass == SUBCLASS_PRINTER && it.interfaceProtocol in RAW_PROTOCOLS }
            .sortedBy { listOf(2, 1, 3).indexOf(it.interfaceProtocol) }
            .firstOrNull()
    }
}
