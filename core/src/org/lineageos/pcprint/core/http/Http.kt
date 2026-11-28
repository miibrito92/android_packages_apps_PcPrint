package org.lineageos.pcprint.core.http

import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** What a request sends after its headers: [length] bytes that [write] puts on the stream. */
class HttpBody(val type: String, val length: Long, val write: (OutputStream) -> Unit) {
    companion object {
        fun of(type: String, bytes: ByteArray) = HttpBody(type, bytes.size.toLong()) { it.write(bytes) }
    }
}

class HttpRequest(
    val method: String,
    val path: String,
    val body: HttpBody? = null,
    val headers: Map<String, String> = emptyMap(),
)

/** An answer; header names are lower case. */
class HttpResponse(val status: Int, val headers: Map<String, String>, val body: ByteArray) {
    fun header(name: String): String? = headers[name.lowercase()]

    val isSuccess: Boolean get() = status in 200..299
}

class HttpStatusException(val status: Int) : IOException("HTTP $status")

/**
 * One way to reach an HTTP server: a TCP or TLS connection per request, or an IPP-over-USB interface
 * that stays open. Implementations block; call them off the main thread.
 */
interface HttpTransport : Closeable {
    /** Host header and authority of the URIs the server expects (host:port, or localhost over USB). */
    val authority: String

    /** ipp or ipps, for printer-uri. */
    val ippScheme: String

    fun exchange(request: HttpRequest): HttpResponse

    override fun close() {}
}

/** HTTP/1.1 on a byte stream: requests with Content-Length, answers with Content-Length, chunks or EOF. */
object HttpWire {
    private const val MAX_BODY = 256L * 1024 * 1024
    private const val MAX_LINE = 16 * 1024
    private val NO_BODY_STATUSES = setOf(204, 304)

    fun write(request: HttpRequest, authority: String, keepAlive: Boolean, out: OutputStream) {
        val head = StringBuilder()
        head.append("${request.method} ${request.path} HTTP/1.1\r\n")
        head.append("Host: $authority\r\n")
        head.append("User-Agent: LineageOS-PcPrint/1.0\r\n")
        head.append("Connection: ${if (keepAlive) "keep-alive" else "close"}\r\n")
        request.headers.forEach { (k, v) -> head.append("$k: $v\r\n") }
        request.body?.let {
            head.append("Content-Type: ${it.type}\r\n")
            head.append("Content-Length: ${it.length}\r\n")
        }
        if (request.body == null && request.method in setOf("POST", "PUT")) head.append("Content-Length: 0\r\n")
        head.append("\r\n")
        out.write(head.toString().toByteArray(Charsets.ISO_8859_1))
        request.body?.write?.invoke(out)
        out.flush()
    }

    fun read(input: InputStream, method: String): HttpResponse {
        var status = readStatus(input)
        var headers = readHeaders(input)
        while (status == 100) {
            status = readStatus(input)
            headers = readHeaders(input)
        }
        val body = if (method == "HEAD" || status in NO_BODY_STATUSES) ByteArray(0) else readBody(input, headers)
        return HttpResponse(status, headers, body)
    }

    private fun readStatus(input: InputStream): Int {
        val line = readLine(input) ?: throw IOException("connection closed")
        val parts = line.split(' ')
        return parts.getOrNull(1)?.toIntOrNull()?.takeIf { parts[0].startsWith("HTTP/") } ?: throw IOException("bad status line")
    }

    private fun readHeaders(input: InputStream): Map<String, String> {
        val headers = mutableMapOf<String, String>()
        while (true) {
            val line = readLine(input) ?: throw IOException("connection closed")
            if (line.isEmpty()) return headers
            val colon = line.indexOf(':').takeIf { it > 0 } ?: continue
            headers[line.substring(0, colon).trim().lowercase()] = line.substring(colon + 1).trim()
        }
    }

    private fun readBody(input: InputStream, headers: Map<String, String>): ByteArray {
        if (headers["transfer-encoding"]?.lowercase()?.contains("chunked") == true) return readChunked(input)
        val length = headers["content-length"]?.toLongOrNull()
        if (length != null) return readExactly(input, length)
        return readToEnd(input)
    }

    private fun readChunked(input: InputStream): ByteArray {
        val out = ByteArrayOutputStream()
        while (true) {
            val sizeLine = readLine(input) ?: throw IOException("connection closed")
            val size = sizeLine.substringBefore(';').trim().toLongOrNull(16) ?: throw IOException("bad chunk")
            if (size == 0L) break
            if (out.size() + size > MAX_BODY) throw IOException("answer too large")
            out.write(readExactly(input, size))
            readLine(input)
        }
        while (readLine(input)?.isNotEmpty() == true) Unit
        return out.toByteArray()
    }

    private fun readExactly(input: InputStream, length: Long): ByteArray {
        if (length > MAX_BODY) throw IOException("answer too large")
        val buf = ByteArray(length.toInt())
        var done = 0
        while (done < buf.size) {
            val n = input.read(buf, done, buf.size - done)
            if (n < 0) throw IOException("connection closed")
            done += n
        }
        return buf
    }

    private fun readToEnd(input: InputStream): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(64 * 1024)
        while (true) {
            val n = input.read(buf)
            if (n < 0) return out.toByteArray()
            out.write(buf, 0, n)
            if (out.size() > MAX_BODY) throw IOException("answer too large")
        }
    }

    /** A CRLF (or LF) terminated line, without it; null at EOF before any byte. */
    private fun readLine(input: InputStream): String? {
        val out = ByteArrayOutputStream()
        while (true) {
            val b = input.read()
            if (b < 0) return if (out.size() == 0) null else out.toString(Charsets.ISO_8859_1.name())
            if (b == '\n'.code) return out.toString(Charsets.ISO_8859_1.name()).trimEnd('\r')
            out.write(b)
            if (out.size() > MAX_LINE) throw IOException("line too long")
        }
    }
}
