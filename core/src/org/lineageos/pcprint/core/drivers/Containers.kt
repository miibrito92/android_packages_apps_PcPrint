package org.lineageos.pcprint.core.drivers

import java.io.IOException

/**
 * The few pc-containerd requests the printer drivers need (PcTerminal's containerd/PROTOCOL.md): list,
 * create, start, delete, exec with a pty, stats. [F] is how the platform holds a file descriptor.
 * Implementations block; call them off the main thread.
 */
interface ContainerTransport<F> {
    fun send(line: String, fd: F?)

    /** The next line without its newline, or null when the daemon hung up. */
    fun readLine(): String?

    /** The fd that came with the last line read, once. */
    fun takeFd(): F?
}

/** pc-containerd's error codes, plus UNREACHABLE when it cannot be talked to. */
enum class ContainerError(val code: String) {
    BAD_REQUEST("bad_request"),
    NOT_FOUND("not_found"),
    EXISTS("exists"),
    NO_SPACE("no_space"),
    BAD_ARCHIVE("bad_archive"),
    START_FAILED("start_failed"),
    EXEC_FAILED("exec_failed"),
    IO("io"),
    UNREACHABLE("unreachable"),
    ;

    companion object {
        fun of(code: Any?): ContainerError = entries.firstOrNull { it.code == code } ?: IO
    }
}

class ContainerException(val error: ContainerError) : IOException("pc-containerd: ${error.code}")

data class ContainerInfo(val name: String, val distro: String, val release: String, val isRunning: Boolean)

class ContainerClient<F>(private val transport: ContainerTransport<F>) {
    private var nextId = 1L

    fun list(): List<ContainerInfo> = request(mapOf("cmd" to "list")) { reply ->
        (reply["containers"] as? List<*>).orEmpty().mapNotNull { (it as? Map<*, *>)?.let(::toInfo) }
    }

    fun create(name: String, distro: String, release: String, user: String, source: F, onProgress: (Long) -> Unit) {
        request(
            mapOf("cmd" to "create", "name" to name, "distro" to distro, "release" to release, "user" to user),
            fd = source,
            onEvent = { onProgress((it["bytes"] as? Number)?.toLong() ?: 0) },
        ) { }
    }

    fun start(name: String, dns: List<String>) {
        request(mapOf("cmd" to "start", "name" to name) + (if (dns.isEmpty()) emptyMap() else mapOf("dns" to dns))) { }
    }

    fun delete(name: String) {
        request(mapOf("cmd" to "delete", "name" to name)) { }
    }

    /** Runs argv as root on a pty; the pty master, which reads the output and ends when the command does. */
    fun execAsRoot(name: String, argv: List<String>): F = request(
        mapOf("cmd" to "exec", "name" to name, "argv" to argv, "user" to "root", "cwd" to "/root", "pty" to true, "rows" to 50, "cols" to 200),
    ) { transport.takeFd() ?: throw IOException("no pty") }

    /** Bytes the container's files take. */
    fun diskBytes(name: String): Long? = request(mapOf("cmd" to "stats", "name" to name)) { (it["disk_bytes"] as? Number)?.toLong() }

    private fun <T> request(fields: Map<String, Any?>, fd: F? = null, onEvent: (Map<*, *>) -> Unit = {}, build: (Map<*, *>) -> T): T {
        transport.send(Json.write(mapOf("id" to nextId++) + fields) + "\n", fd)
        while (true) {
            val line = transport.readLine() ?: throw ContainerException(ContainerError.UNREACHABLE)
            val reply = Json.parseOrNull(line) as? Map<*, *> ?: throw ContainerException(ContainerError.IO)
            if (reply.containsKey("event")) {
                onEvent(reply)
                continue
            }
            if (reply["ok"] != true) throw ContainerException(ContainerError.of(reply["error"]))
            return build(reply)
        }
    }

    private fun toInfo(map: Map<*, *>): ContainerInfo? {
        val name = map["name"] as? String ?: return null
        return ContainerInfo(name, map["distro"] as? String ?: "", map["release"] as? String ?: "", map["state"] == "running")
    }
}

/** One rootfs of images.linuxcontainers.org (index-system lines: distro;release;arch;variant;serial;path). */
data class RootfsImage(val release: String, val serial: String, val path: String) {
    val rootfsUrl: String get() = "${RootfsImages.SERVER}${path}rootfs.tar.xz"
    val sumsUrl: String get() = "${RootfsImages.SERVER}${path}SHA256SUMS"
}

object RootfsImages {
    const val SERVER = "https://images.linuxcontainers.org"
    const val INDEX_URL = "$SERVER/meta/1.0/index-system"

    /** Debian stable first: the drivers are packaged there and the release stays put. */
    private val RELEASES = listOf("trixie", "bookworm")

    fun pickDebian(index: String): RootfsImage? {
        val builds = index.lineSequence().map { it.trim().split(';') }
            .filter { it.size == 6 && it[0] == "debian" && it[2] == "amd64" && it[3] == "default" }
            .map { RootfsImage(it[1], it[4], it[5]) }
            .toList()
        return RELEASES.firstNotNullOfOrNull { release -> builds.filter { it.release == release }.maxByOrNull { it.serial } }
    }

    fun findRootfsSum(sums: String): String? = sums.lineSequence()
        .map { it.trim().split(Regex("\\s+")) }
        .firstOrNull { it.size == 2 && it[1] == "rootfs.tar.xz" }
        ?.first()
}
