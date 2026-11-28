package org.lineageos.pcprint.core.http

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager

/** The certificate fingerprints seen for each printer (trust on first use): printers sign their own. */
interface CertificatePins {
    fun pinFor(key: String): String?

    fun savePin(key: String, fingerprint: String)
}

class CertificateChangedException(val key: String) : CertificateException("certificate changed for $key")

/**
 * Accepts the certificate a printer showed the first time and only that one afterwards. Printers and
 * scanners use self-signed certificates, so a CA check would refuse every one of them.
 */
class PinnedTrustManager(private val key: String, private val pins: CertificatePins) : X509TrustManager {
    override fun checkClientTrusted(chain: Array<out X509Certificate>, authType: String) = throw CertificateException()

    override fun checkServerTrusted(chain: Array<out X509Certificate>, authType: String) {
        val leaf = chain.firstOrNull() ?: throw CertificateException("no certificate")
        val fingerprint = fingerprintOf(leaf)
        val pinned = pins.pinFor(key) ?: return pins.savePin(key, fingerprint)
        if (pinned != fingerprint) throw CertificateChangedException(key)
    }

    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()

    companion object {
        fun fingerprintOf(cert: X509Certificate): String =
            MessageDigest.getInstance("SHA-256").digest(cert.encoded).joinToString("") { "%02x".format(it) }
    }
}

/** A new TCP (or TLS) connection per request, closed after the answer. */
class SocketTransport(
    private val host: String,
    private val port: Int,
    private val isTls: Boolean,
    private val pins: CertificatePins?,
    private val timeoutMs: Int = DEFAULT_TIMEOUT_MS,
) : HttpTransport {
    override val authority: String = Authorities.build(host, port)
    override val ippScheme: String = if (isTls) "ipps" else "ipp"

    override fun exchange(request: HttpRequest): HttpResponse = open().use { socket ->
        socket.soTimeout = timeoutMs
        val out = BufferedOutputStream(socket.getOutputStream(), BUFFER)
        HttpWire.write(request, authority, keepAlive = false, out)
        HttpWire.read(BufferedInputStream(socket.getInputStream(), BUFFER), request.method)
    }

    private fun open(): Socket {
        val plain = Socket()
        plain.connect(InetSocketAddress(host, port), CONNECT_TIMEOUT_MS)
        if (!isTls) return plain
        val context = SSLContext.getInstance("TLS")
        val trust = PinnedTrustManager("$host:$port", pins ?: NO_PINS)
        context.init(null, arrayOf(trust), SecureRandom())
        val tls = context.socketFactory.createSocket(plain, host, port, true) as SSLSocket
        tls.soTimeout = timeoutMs
        tls.startHandshake()
        return tls
    }

    companion object {
        const val DEFAULT_TIMEOUT_MS = 30_000
        private const val CONNECT_TIMEOUT_MS = 5_000
        private const val BUFFER = 64 * 1024

        /** Without a store every certificate is new: accepted for this connection only. */
        private val NO_PINS = object : CertificatePins {
            override fun pinFor(key: String): String? = null

            override fun savePin(key: String, fingerprint: String) = Unit
        }
    }
}

object Authorities {
    /** host:port, with brackets around an IPv6 literal (and its zone escaped as %25). */
    fun build(host: String, port: Int): String {
        if (!host.contains(':')) return "$host:$port"
        return "[${host.replace("%", "%25")}]:$port"
    }
}
