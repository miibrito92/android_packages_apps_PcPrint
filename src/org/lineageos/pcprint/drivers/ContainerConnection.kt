package org.lineageos.pcprint.drivers

import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.system.Os
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.FileDescriptor
import java.io.IOException
import org.lineageos.pcprint.core.drivers.ContainerClient
import org.lineageos.pcprint.core.drivers.ContainerError
import org.lineageos.pcprint.core.drivers.ContainerException
import org.lineageos.pcprint.core.drivers.ContainerTransport

/**
 * One connection to /dev/socket/pc-containerd (PcTerminal's daemon); fds ride on the lines both ways
 * (SCM_RIGHTS). The same transport as PcTerminal's.
 */
private class LocalSocketTransport(private val socket: LocalSocket) : ContainerTransport<FileDescriptor>, Closeable {
    private val input = socket.inputStream
    private val pending = ByteArrayOutputStream()
    private val buffer = ByteArray(BUFFER)
    private var buffered = 0
    private val received = ArrayDeque<FileDescriptor>()

    override fun send(line: String, fd: FileDescriptor?) {
        socket.setFileDescriptorsForSend(fd?.let { arrayOf(it) })
        socket.outputStream.write(line.toByteArray(Charsets.UTF_8))
        socket.outputStream.flush()
        socket.setFileDescriptorsForSend(null)
    }

    override fun readLine(): String? {
        while (true) {
            val newline = (0 until buffered).firstOrNull { buffer[it] == '\n'.code.toByte() }
            if (newline != null) return takeLine(newline)
            if (buffered == buffer.size) {
                pending.write(buffer, 0, buffered)
                buffered = 0
            }
            val n = input.read(buffer, buffered, buffer.size - buffered)
            if (n < 0) return null
            socket.ancillaryFileDescriptors?.let { received.addAll(it) }
            buffered += n
        }
    }

    override fun takeFd(): FileDescriptor? = received.removeFirstOrNull()

    override fun close() {
        received.forEach { runCatching { Os.close(it) } }
        socket.close()
    }

    private fun takeLine(newline: Int): String {
        pending.write(buffer, 0, newline)
        val line = pending.toString(Charsets.UTF_8.name())
        pending.reset()
        System.arraycopy(buffer, newline + 1, buffer, 0, buffered - newline - 1)
        buffered -= newline + 1
        return line
    }

    companion object {
        const val BUFFER = 64 * 1024
    }
}

/** A connection per task; pc-containerd runs from boot and trusts the system uid (this app). */
object ContainerConnection {
    private const val SOCKET = "pc-containerd"

    fun <T> withClient(block: (ContainerClient<FileDescriptor>) -> T): T {
        val socket = LocalSocket()
        try {
            socket.connect(LocalSocketAddress(SOCKET, LocalSocketAddress.Namespace.RESERVED))
        } catch (e: IOException) {
            socket.close()
            throw ContainerException(ContainerError.UNREACHABLE)
        }
        return LocalSocketTransport(socket).use { block(ContainerClient(it)) }
    }
}
