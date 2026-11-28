package org.lineageos.pcprint

import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import org.lineageos.pcprint.core.PrinterEntry
import org.lineageos.pcprint.core.http.CertificateChangedException
import org.lineageos.pcprint.core.http.HttpStatusException
import org.lineageos.pcprint.core.ipp.IppStatusException
import org.lineageos.pcprint.core.ipp.JobStatus
import org.lineageos.pcprint.core.ipp.PrinterDescription

/** Why a printer or scanner could not be asked. */
enum class DeviceError { UNREACHABLE, CERTIFICATE_CHANGED, REFUSED, BAD_ANSWER }

/** What the app last learned from a printer. */
data class PrinterStatus(
    val description: PrinterDescription? = null,
    val jobs: List<JobStatus> = emptyList(),
    val error: DeviceError? = null,
    val certificateKey: String? = null,
    val isLoading: Boolean = false,
)

object DeviceErrors {
    /** The first matching exception type names the error. */
    private val RULES: List<Pair<Class<out Throwable>, DeviceError>> = listOf(
        CertificateChangedException::class.java to DeviceError.CERTIFICATE_CHANGED,
        UnreachableException::class.java to DeviceError.UNREACHABLE,
        IppStatusException::class.java to DeviceError.REFUSED,
        HttpStatusException::class.java to DeviceError.REFUSED,
        IOException::class.java to DeviceError.BAD_ANSWER,
    )

    fun of(error: Throwable): DeviceError = RULES.firstOrNull { (type, _) -> type.isInstance(error) }?.second ?: DeviceError.BAD_ANSWER

    fun certificateKeyOf(error: Throwable): String? = (error as? CertificateChangedException)?.key
}

/** The attributes and queue of each printer, read on demand (when a window shows it, or before a job). */
class PrinterStatusRepository(private val connections: Connections) {
    private val _states = MutableStateFlow<Map<String, PrinterStatus>>(emptyMap())
    val states: StateFlow<Map<String, PrinterStatus>> = _states

    fun statusOf(id: String): PrinterStatus = _states.value[id] ?: PrinterStatus()

    /** Reads everything about a printer; withJobs also reads its queue. Null when it did not answer. */
    suspend fun refresh(entry: PrinterEntry, withJobs: Boolean = true): PrinterDescription? = withContext(Dispatchers.IO) {
        update(entry.id) { it.copy(isLoading = true) }
        try {
            val (description, jobs) = connections.withPrinter(entry) { client ->
                val description = PrinterDescription.parse(client.getPrinterAttributes())
                val jobs = if (withJobs) runCatching { client.getJobs() }.getOrDefault(emptyList()) else statusOf(entry.id).jobs
                description to jobs
            }
            update(entry.id) { PrinterStatus(description, jobs) }
            description
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            update(entry.id) { it.copy(error = DeviceErrors.of(e), certificateKey = DeviceErrors.certificateKeyOf(e), isLoading = false) }
            null
        }
    }

    /** The description to plan a job with: the cached one, or a fresh read. */
    suspend fun descriptionFor(entry: PrinterEntry): PrinterDescription? = statusOf(entry.id).description ?: refresh(entry, withJobs = false)

    @Synchronized
    private fun update(id: String, change: (PrinterStatus) -> PrinterStatus) {
        _states.value = _states.value + (id to change(statusOf(id)))
    }
}
