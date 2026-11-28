package org.lineageos.pcprint.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Print
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.lineageos.pcprint.AppDialog
import org.lineageos.pcprint.MainViewModel
import org.lineageos.pcprint.R
import org.lineageos.pcprint.core.ByteSizes
import org.lineageos.pcprint.core.PrinterEntry
import org.lineageos.pcprint.core.drivers.CupsSetup
import org.lineageos.pcprint.drivers.DriversError
import org.lineageos.pcprint.drivers.DriversState
import org.lineageos.pcprint.drivers.InstallStep

private const val PANE_WIDTH = 860

val INSTALL_STEPS: Map<InstallStep, Int> = mapOf(
    InstallStep.DOWNLOAD to R.string.drivers_step_download,
    InstallStep.EXTRACT to R.string.drivers_step_extract,
    InstallStep.PACKAGES to R.string.drivers_step_packages,
    InstallStep.CONFIGURE to R.string.drivers_step_configure,
)

val DRIVER_ERRORS: Map<DriversError, Int> = mapOf(
    DriversError.NO_LINUX to R.string.drivers_error_no_linux,
    DriversError.DOWNLOAD to R.string.drivers_error_download,
    DriversError.SPACE to R.string.drivers_error_space,
    DriversError.PACKAGES to R.string.drivers_error_packages,
    DriversError.START to R.string.drivers_error_start,
    DriversError.COMMAND to R.string.drivers_error_start,
)

/** The short state line of the sidebar entry. */
@Composable
fun driversSubtitle(state: DriversState): String = when (state) {
    DriversState.Checking -> stringResource(R.string.state_checking)
    DriversState.Absent -> stringResource(R.string.drivers_absent_short)
    is DriversState.Installing -> stringResource(R.string.drivers_installing_short)
    is DriversState.Ready -> stringResource(R.string.drivers_ready_short)
    DriversState.Removing -> stringResource(R.string.drivers_removing)
    is DriversState.Failed -> stringResource(DRIVER_ERRORS.getValue(state.error))
}

/** Printer drivers: install them, add printers that need one, remove them. */
@Composable
fun DriversPane(vm: MainViewModel) {
    val state by vm.services.drivers.state.collectAsState()
    val queues by vm.services.drivers.queues.collectAsState()
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier.widthIn(max = PANE_WIDTH.dp).fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            DriversHeader()
            DriversBody(vm, state, queues)
        }
    }
}

@Composable
private fun DriversHeader() {
    androidx.compose.material3.Surface(Modifier.fillMaxWidth(), shape = CARD_SHAPE, color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Row(Modifier.padding(24.dp), verticalAlignment = Alignment.CenterVertically) {
            IconBadge(Icons.Filled.Extension, size = 72)
            Spacer(Modifier.width(20.dp))
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.drivers_title), style = MaterialTheme.typography.headlineSmall)
                Text(stringResource(R.string.drivers_hint), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun DriversBody(vm: MainViewModel, state: DriversState, queues: List<PrinterEntry>) {
    when (state) {
        DriversState.Checking, DriversState.Removing -> Busy(driversSubtitle(state))
        DriversState.Absent -> Absent(vm)
        is DriversState.Installing -> Installing(state)
        is DriversState.Failed -> Failed(vm, state)
        is DriversState.Ready -> Ready(vm, state, queues)
    }
}

@Composable
private fun Busy(text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
        Spacer(Modifier.width(12.dp))
        Text(text, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun Absent(vm: MainViewModel) {
    SectionCard(stringResource(R.string.drivers_absent_title)) {
        Text(stringResource(R.string.drivers_absent_text), style = MaterialTheme.typography.bodyMedium)
        FilledTonalButton(onClick = { vm.dialog = AppDialog.InstallDrivers }) {
            Icon(Icons.Filled.Download, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.action_install_drivers))
        }
    }
}

@Composable
private fun Installing(state: DriversState.Installing) {
    SectionCard(stringResource(R.string.drivers_installing_title)) {
        INSTALL_STEPS.forEach { (step, text) ->
            val isCurrent = step == state.step
            val isDone = step.ordinal < state.step.ordinal
            Row(verticalAlignment = Alignment.CenterVertically) {
                StatusDot(if (isDone) statusColors().ok else if (isCurrent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant)
                Spacer(Modifier.width(12.dp))
                Text(stringResource(text), style = MaterialTheme.typography.bodyLarge, color = if (isCurrent || isDone) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        val fraction = state.fraction
        if (fraction == null) LinearProgressIndicator(Modifier.fillMaxWidth()) else LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
        Text(stringResource(R.string.drivers_installing_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun Failed(vm: MainViewModel, state: DriversState.Failed) {
    val colors = MaterialTheme.colorScheme
    Banner(Icons.Filled.Error, stringResource(DRIVER_ERRORS.getValue(state.error)), colors.errorContainer, colors.onErrorContainer)
    if (state.error != DriversError.NO_LINUX && state.error != DriversError.START) {
        FilledTonalButton(onClick = { vm.dialog = AppDialog.InstallDrivers }) { Text(stringResource(R.string.action_try_again)) }
    } else {
        FilledTonalButton(onClick = { vm.services.refreshDrivers() }) { Text(stringResource(R.string.action_try_again)) }
    }
}

@Composable
private fun Ready(vm: MainViewModel, state: DriversState.Ready, queues: List<PrinterEntry>) {
    val locale = LocalConfiguration.current.locales[0]
    SectionCard(stringResource(R.string.drivers_ready_title)) {
        FactRow(stringResource(R.string.drivers_space), state.diskBytes?.let { ByteSizes.format(it, locale) } ?: "-")
        if (!state.isRunning) Text(stringResource(R.string.drivers_not_running), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton(onClick = vm::openAddDriverPrinter, enabled = state.isRunning) {
                Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.action_add_driver_printer))
            }
            OutlinedButton(onClick = { vm.openWebPage(CupsSetup.WEB_PAGE) }, enabled = state.isRunning) {
                Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.action_cups_page))
            }
            OutlinedButton(onClick = { vm.dialog = AppDialog.RemoveDrivers }) {
                Icon(Icons.Filled.Delete, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.action_remove_drivers))
            }
        }
    }
    SectionCard(stringResource(R.string.drivers_queues_title)) {
        if (queues.isEmpty()) Text(stringResource(R.string.drivers_queues_empty), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        queues.forEach { entry -> QueueRow(vm, entry) }
    }
}

@Composable
private fun QueueRow(vm: MainViewModel, entry: PrinterEntry) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Filled.Print, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(entry.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (entry.model.isNotBlank()) Text(entry.model, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        IconButton(onClick = { vm.dialog = AppDialog.RemovePrinter(entry) }) {
            Icon(Icons.Filled.Delete, contentDescription = stringResource(R.string.action_remove))
        }
    }
}

/** The icon of a printer that needs a driver, in the add dialog. */
fun targetIconOf(isUsb: Boolean) = if (isUsb) Icons.Filled.Usb else Icons.Filled.Print
