package org.lineageos.pcprint

import java.io.IOException
import java.io.InterruptedIOException
import org.lineageos.pcprint.core.http.CertificateChangedException
import org.lineageos.pcprint.core.ipp.IppStatus
import org.lineageos.pcprint.core.ipp.IppStatusException
import org.lineageos.pcprint.core.ipp.JobState
import org.lineageos.pcprint.core.ipp.PrinterState
import org.lineageos.pcprint.core.ipp.Problem
import org.lineageos.pcprint.core.ipp.UnsupportedFormatException

/** The user texts of printer problems, errors and states, shared by the windows and the print service. */
object Texts {
    val PROBLEMS: Map<Problem, Int> = mapOf(
        Problem.MEDIA_EMPTY to R.string.problem_media_empty,
        Problem.MEDIA_JAM to R.string.problem_media_jam,
        Problem.MEDIA_LOW to R.string.problem_media_low,
        Problem.MEDIA_NEEDED to R.string.problem_media_needed,
        Problem.TONER_EMPTY to R.string.problem_toner_empty,
        Problem.TONER_LOW to R.string.problem_toner_low,
        Problem.INK_EMPTY to R.string.problem_ink_empty,
        Problem.INK_LOW to R.string.problem_ink_low,
        Problem.DOOR_OPEN to R.string.problem_door_open,
        Problem.OUTPUT_FULL to R.string.problem_output_full,
        Problem.INPUT_TRAY_MISSING to R.string.problem_tray_missing,
        Problem.OFFLINE to R.string.problem_offline,
        Problem.PAUSED to R.string.problem_paused,
        Problem.SHUTDOWN to R.string.problem_shutdown,
        Problem.WASTE_FULL to R.string.problem_waste_full,
        Problem.OTHER to R.string.problem_other,
    )

    val DEVICE_ERRORS: Map<DeviceError, Int> = mapOf(
        DeviceError.UNREACHABLE to R.string.error_unreachable,
        DeviceError.CERTIFICATE_CHANGED to R.string.error_certificate,
        DeviceError.REFUSED to R.string.error_refused,
        DeviceError.BAD_ANSWER to R.string.error_bad_answer,
    )

    val PRINTER_STATES: Map<PrinterState, Int> = mapOf(
        PrinterState.IDLE to R.string.state_idle,
        PrinterState.PROCESSING to R.string.state_printing,
        PrinterState.STOPPED to R.string.state_stopped,
    )

    val JOB_STATES: Map<Int, Int> = mapOf(
        JobState.PENDING to R.string.job_pending,
        JobState.PENDING_HELD to R.string.job_held,
        JobState.PROCESSING to R.string.job_printing,
        JobState.PROCESSING_STOPPED to R.string.job_stopped,
        JobState.CANCELED to R.string.job_canceled,
        JobState.ABORTED to R.string.job_aborted,
        JobState.COMPLETED to R.string.job_completed,
    )

    /** IPP refusals that have their own text. */
    private val REFUSALS: Map<Int, Int> = mapOf(
        IppStatus.CLIENT_ERROR_DOCUMENT_FORMAT_NOT_SUPPORTED to R.string.job_error_format,
        IppStatus.SERVER_ERROR_NOT_ACCEPTING_JOBS to R.string.job_error_not_accepting,
        IppStatus.SERVER_ERROR_BUSY to R.string.job_error_busy,
        IppStatus.CLIENT_ERROR_NOT_AUTHORIZED to R.string.job_error_not_authorized,
    )

    /** The first matching type names the error of a print job. */
    private val JOB_ERRORS: List<Pair<Class<out Throwable>, (Throwable) -> Int>> = listOf(
        UnsupportedFormatException::class.java to { _ -> R.string.job_error_format },
        CertificateChangedException::class.java to { _ -> R.string.error_certificate },
        UnreachableException::class.java to { _ -> R.string.error_unreachable },
        IppStatusException::class.java to { e -> REFUSALS[(e as IppStatusException).status] ?: R.string.job_error_refused },
        InterruptedIOException::class.java to { _ -> R.string.job_error_connection },
        IOException::class.java to { _ -> R.string.job_error_connection },
    )

    fun jobErrorOf(error: Throwable): Int =
        JOB_ERRORS.firstOrNull { (type, _) -> type.isInstance(error) }?.second?.invoke(error) ?: R.string.job_error_other
}
