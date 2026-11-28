package org.lineageos.pcprint

import android.app.Activity
import android.graphics.Bitmap
import androidx.compose.ui.unit.IntOffset
import org.lineageos.pcprint.core.PageList
import org.lineageos.pcprint.core.PrinterEntry
import org.lineageos.pcprint.core.ScanChoices
import org.lineageos.pcprint.core.ScannerEntry
import org.lineageos.pcprint.core.ipp.JobStatus
import org.lineageos.pcprint.core.ipp.PrinterDescription
import org.lineageos.pcprint.core.escl.ScannerCaps
import org.lineageos.pcprint.core.Endpoint
import org.lineageos.pcprint.scan.ScanPage

/** What the main pane shows. */
sealed interface DeviceRef {
    val id: String

    data class Printer(override val id: String) : DeviceRef

    data class Scanner(override val id: String) : DeviceRef

    /** The optional printer drivers (CUPS in a Linux container). */
    data object Drivers : DeviceRef {
        override val id: String = "drivers"
    }
}

sealed interface AppDialog {
    data object AddPrinter : AppDialog

    data class RemovePrinter(val entry: PrinterEntry) : AppDialog

    data class TrustCertificate(val key: String, val name: String) : AppDialog

    data class CancelJob(val entry: PrinterEntry, val job: JobStatus) : AppDialog

    data class ClearPages(val scanner: ScannerEntry) : AppDialog

    data object Shortcuts : AppDialog

    data object InstallDrivers : AppDialog

    data object RemoveDrivers : AppDialog

    data object AddDriverPrinter : AppDialog
}

sealed interface MenuTarget {
    data class Printer(val entry: PrinterEntry) : MenuTarget

    data class Scanner(val entry: ScannerEntry) : MenuTarget

    data class Page(val scanner: ScannerEntry, val index: Int) : MenuTarget

    data class Job(val entry: PrinterEntry, val job: JobStatus) : MenuTarget
}

data class MenuRequest(val target: MenuTarget, val position: IntOffset)

/** A snackbar text, with an optional button (Open, Share). */
class UiMessage(val text: Int, val args: List<Any> = emptyList(), val action: Int? = null, val onAction: (Activity) -> Unit = {})

/** The add printer dialog: what was typed, and what the printer at that address answered. */
data class AddPrinterState(
    val address: String = "",
    val isChecking: Boolean = false,
    val found: PrinterDescription? = null,
    val endpoint: Endpoint.Network? = null,
    val error: Int? = null,
)

/** What the scanner is busy with. */
enum class ScanBusy { CAPABILITIES, PREVIEW, SCAN, SAVE, SHARE }

data class ScannerState(
    val caps: ScannerCaps? = null,
    val error: DeviceError? = null,
    val certificateKey: String? = null,
    val choices: ScanChoices? = null,
    val preview: Bitmap? = null,
    val busy: ScanBusy? = null,
    val pages: PageList<ScanPage> = PageList(),
    val selectedPage: Int? = null,
    val feederHasPaper: Boolean? = null,
)
