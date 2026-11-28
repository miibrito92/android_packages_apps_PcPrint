package org.lineageos.pcprint.drivers

import android.content.Context
import android.net.ConnectivityManager
import android.os.ParcelFileDescriptor
import android.util.Log
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InterruptedIOException
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import java.security.MessageDigest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.lineageos.pcprint.core.PrinterEntry
import org.lineageos.pcprint.core.drivers.AptProgress
import org.lineageos.pcprint.core.drivers.ContainerError
import org.lineageos.pcprint.core.drivers.ContainerException
import org.lineageos.pcprint.core.drivers.CupsSetup
import org.lineageos.pcprint.core.drivers.DriverChoice
import org.lineageos.pcprint.core.drivers.DriverTarget
import org.lineageos.pcprint.core.drivers.Drivers
import org.lineageos.pcprint.core.drivers.RootfsImages
import org.lineageos.pcprint.core.http.SocketTransport
import org.lineageos.pcprint.core.ipp.IppClient
import org.tukaani.xz.XZInputStream

private const val TAG = "PcPrint"

enum class InstallStep { DOWNLOAD, EXTRACT, PACKAGES, CONFIGURE }

enum class DriversError { NO_LINUX, DOWNLOAD, SPACE, PACKAGES, START, COMMAND }

class DriversException(val error: DriversError, cause: Throwable? = null) : IOException(error.name, cause)

/** Whether the drivers are there, and what is being done with them. */
sealed interface DriversState {
    data object Checking : DriversState

    data object Absent : DriversState

    data class Installing(val step: InstallStep, val fraction: Float?) : DriversState

    data class Ready(val diskBytes: Long?, val isRunning: Boolean) : DriversState

    data object Removing : DriversState

    data class Failed(val error: DriversError) : DriversState
}

/**
 * Printer drivers in a Linux container: installs Debian with CUPS and the drivers it packages through
 * pc-containerd, keeps its CUPS running, adds and removes queues with lpadmin, and lists the queues as
 * printers. Every call blocks; run them off the main thread.
 */
class CupsDrivers(private val context: Context, private val portForUsb: (String) -> Int, private val userName: () -> String) {
    private val _state = MutableStateFlow<DriversState>(DriversState.Checking)
    val state: StateFlow<DriversState> = _state
    private val _queues = MutableStateFlow<List<PrinterEntry>>(emptyList())
    val queues: StateFlow<List<PrinterEntry>> = _queues
    private val driversCache get() = File(context.filesDir, "drivers.txt")
    @Volatile private var drivers: List<DriverChoice>? = null

    /** Looks for the container; when it is there, starts CUPS if needed and reads its queues. */
    @Synchronized
    fun refresh() {
        if (_state.value is DriversState.Installing || _state.value is DriversState.Removing) return
        try {
            val container = ContainerConnection.withClient { c -> c.list().firstOrNull { it.name == CupsSetup.CONTAINER } }
            if (container == null) {
                _state.value = DriversState.Absent
                _queues.value = emptyList()
                return
            }
            val isRunning = ensureRunning()
            _queues.value = if (isRunning) readQueues() else emptyList()
            _state.value = DriversState.Ready(runCatching { ContainerConnection.withClient { it.diskBytes(CupsSetup.CONTAINER) } }.getOrNull(), isRunning)
        } catch (e: ContainerException) {
            Log.w(TAG, "Linux containers not available", e)
            _state.value = DriversState.Failed(if (e.error == ContainerError.UNREACHABLE) DriversError.NO_LINUX else DriversError.START)
        }
    }

    // Installing and removing.

    fun install() {
        _state.value = DriversState.Installing(InstallStep.DOWNLOAD, null)
        val archive = File(context.cacheDir, "printers-rootfs.tar.xz")
        try {
            val index = readText(RootfsImages.INDEX_URL)
            val image = RootfsImages.pickDebian(index) ?: throw DriversException(DriversError.DOWNLOAD)
            val expected = RootfsImages.findRootfsSum(readText(image.sumsUrl)) ?: throw DriversException(DriversError.DOWNLOAD)
            if (download(image.rootfsUrl, archive) != expected) throw DriversException(DriversError.DOWNLOAD)
            _state.value = DriversState.Installing(InstallStep.EXTRACT, null)
            createContainer(archive, image.release)
            archive.delete()
            ContainerConnection.withClient { it.start(CupsSetup.CONTAINER, dnsServers()) }
            _state.value = DriversState.Installing(InstallStep.PACKAGES, 0f)
            val status = run(CupsSetup.installScript()) { line ->
                AptProgress.fractionOf(line)?.let { _state.value = DriversState.Installing(InstallStep.PACKAGES, it) }
            }.first
            if (status != 0) throw DriversException(DriversError.PACKAGES)
            _state.value = DriversState.Installing(InstallStep.CONFIGURE, null)
            _state.value = DriversState.Checking
            refresh()
            loadDrivers()
        } catch (e: Exception) {
            Log.w(TAG, "Installing the printer drivers failed", e)
            archive.delete()
            val error = (e as? DriversException)?.error ?: errorOf(e)
            runCatching { ContainerConnection.withClient { it.delete(CupsSetup.CONTAINER) } }
            _state.value = DriversState.Failed(error)
        }
    }

    fun uninstall() {
        _state.value = DriversState.Removing
        runCatching { ContainerConnection.withClient { it.delete(CupsSetup.CONTAINER) } }.onFailure { Log.w(TAG, "Removing the drivers failed", it) }
        driversCache.delete()
        drivers = null
        _queues.value = emptyList()
        _state.value = DriversState.Checking
        refresh()
    }

    private fun errorOf(e: Exception): DriversError {
        val container = e as? ContainerException ?: return DriversError.DOWNLOAD
        val errors = mapOf(ContainerError.NO_SPACE to DriversError.SPACE, ContainerError.UNREACHABLE to DriversError.NO_LINUX)
        return errors[container.error] ?: DriversError.START
    }

    private fun createContainer(archive: File, release: String) {
        val (read, write) = ParcelFileDescriptor.createPipe()
        val total = archive.length().coerceAtLeast(1)
        val feeder = Thread {
            ParcelFileDescriptor.AutoCloseOutputStream(write).use { out ->
                runCatching { XZInputStream(BufferedInputStream(FileInputStream(archive))).use { it.copyTo(out, BUFFER) } }
            }
        }.apply { start() }
        try {
            read.use {
                ContainerConnection.withClient { client ->
                    // The tar is about three times the archive: a rough fraction is better than none.
                    client.create(CupsSetup.CONTAINER, "debian", release, CupsSetup.USER, read.fileDescriptor) { bytes ->
                        _state.value = DriversState.Installing(InstallStep.EXTRACT, (bytes.toFloat() / (total * 3)).coerceAtMost(0.99f))
                    }
                }
            }
        } finally {
            feeder.join()
        }
    }

    private fun download(url: String, file: File): String {
        val connection = open(url)
        val total = connection.contentLengthLong
        val digest = MessageDigest.getInstance("SHA-256")
        connection.inputStream.use { input ->
            file.outputStream().use { output ->
                val buffer = ByteArray(BUFFER)
                var done = 0L
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    digest.update(buffer, 0, n)
                    output.write(buffer, 0, n)
                    done += n
                    _state.value = DriversState.Installing(InstallStep.DOWNLOAD, if (total > 0) done.toFloat() / total else null)
                }
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun readText(url: String): String = open(url).inputStream.use { it.readBytes().toString(Charsets.UTF_8) }

    private fun open(url: String): HttpURLConnection {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = HTTP_TIMEOUT_MS
        connection.readTimeout = HTTP_TIMEOUT_MS
        if (connection.responseCode != HttpURLConnection.HTTP_OK) throw IOException("HTTP ${connection.responseCode}")
        return connection
    }

    private fun dnsServers(): List<String> {
        val connectivity = context.getSystemService(ConnectivityManager::class.java) ?: return emptyList()
        val properties = connectivity.activeNetwork?.let(connectivity::getLinkProperties) ?: return emptyList()
        return properties.dnsServers.mapNotNull { it.hostAddress }.filterNot { '%' in it }.take(MAX_DNS)
    }

    // CUPS.

    /** CUPS answers on its port; otherwise the container and cupsd are started, and the port waited for. */
    private fun ensureRunning(): Boolean {
        if (isCupsAnswering()) return true
        runCatching {
            ContainerConnection.withClient { it.start(CupsSetup.CONTAINER, dnsServers()) }
            run(CupsSetup.startScript())
        }.onFailure { Log.w(TAG, "Cannot start CUPS", it) }
        repeat(START_TRIES) {
            if (isCupsAnswering()) return true
            Thread.sleep(START_WAIT_MS)
        }
        return false
    }

    private fun isCupsAnswering(): Boolean = runCatching {
        Socket().use { it.connect(InetSocketAddress(CupsSetup.HOST, CupsSetup.PORT), PROBE_TIMEOUT_MS) }
    }.isSuccess

    private fun client() = IppClient(SocketTransport(CupsSetup.HOST, CupsSetup.PORT, false, null), "/", userName(), "en")

    private fun readQueues(): List<PrinterEntry> =
        runCatching { CupsSetup.entriesOf(client().cupsGetPrinters()) }.onFailure { Log.w(TAG, "Cannot list the queues", it) }.getOrDefault(emptyList())

    /** Every driver CUPS has (lpinfo -m takes a while: kept after the first time). */
    fun loadDrivers(): List<DriverChoice> {
        drivers?.let { return it }
        driversCache.takeIf { it.exists() }?.readText()?.let(Drivers::parse)?.takeIf { it.isNotEmpty() }?.let { cached ->
            drivers = cached
            return cached
        }
        val (status, output) = run(CupsSetup.listDriversScript())
        if (status != 0) throw DriversException(DriversError.COMMAND)
        val parsed = Drivers.parse(output)
        driversCache.writeText(output)
        drivers = parsed
        return parsed
    }

    /** The drivers CUPS matches to a USB printer's device id, best first. */
    fun suggestDrivers(deviceId: String): List<DriverChoice> {
        if (deviceId.isBlank()) return emptyList()
        val (status, output) = run(CupsSetup.suggestDriversScript(deviceId))
        return if (status == 0) Drivers.parse(output) else emptyList()
    }

    fun addQueue(target: DriverTarget, driver: DriverChoice, info: String) {
        val taken = _queues.value.map { it.id.removePrefix("cups:") }.toSet()
        val queue = CupsSetup.queueNameOf(info.ifBlank { target.model }, taken)
        val (status, _) = run(CupsSetup.addQueueScript(queue, uriOf(target), driver.name, info.ifBlank { target.model }))
        if (status != 0) throw DriversException(DriversError.COMMAND)
        _queues.value = readQueues()
    }

    fun removeQueue(entry: PrinterEntry) {
        val (status, _) = run(CupsSetup.removeQueueScript(entry.id.removePrefix("cups:")))
        if (status != 0) throw DriversException(DriversError.COMMAND)
        _queues.value = readQueues()
    }

    private fun uriOf(target: DriverTarget): String = when (target) {
        is DriverTarget.Usb -> "socket://${CupsSetup.HOST}:${portForUsb(target.key)}"
        is DriverTarget.Network -> "${target.scheme}://${hostOf(target.host)}:${target.port}${target.path}"
    }

    private fun hostOf(host: String): String = if (':' in host) "[${host.substringBefore('%')}]" else host

    /** Runs a script as the container's root on a pty; its exit status (null when cut short) and its output. */
    private fun run(script: String, onLine: (String) -> Unit = {}): Pair<Int?, String> {
        val pty = ContainerConnection.withClient { it.execAsRoot(CupsSetup.CONTAINER, CupsSetup.argvOf(script)) }
        val output = StringBuilder()
        val line = StringBuilder()
        FileInputStream(pty).use { input ->
            val buffer = ByteArray(BUFFER)
            while (true) {
                val n = try {
                    input.read(buffer)
                } catch (e: InterruptedIOException) {
                    throw e
                } catch (e: IOException) {
                    -1 // EIO: the command ended and the terminal hung up
                }
                if (n < 0) break
                val text = String(buffer, 0, n, Charsets.UTF_8)
                output.append(text)
                text.forEach { c ->
                    if (c == '\n') {
                        onLine(line.toString())
                        line.setLength(0)
                    } else {
                        line.append(c)
                    }
                }
            }
        }
        return CupsSetup.exitStatusOf(output.toString()) to output.toString()
    }

    companion object {
        private const val BUFFER = 64 * 1024
        private const val HTTP_TIMEOUT_MS = 30_000
        private const val MAX_DNS = 3
        private const val START_TRIES = 20
        private const val START_WAIT_MS = 500L
        private const val PROBE_TIMEOUT_MS = 300
    }
}
