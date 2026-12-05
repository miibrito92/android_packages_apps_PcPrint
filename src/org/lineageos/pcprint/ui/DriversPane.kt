package org.lineageos.pcprint.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Print
import androidx.compose.material.icons.filled.RadioButtonUnchecked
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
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
    ScrollingPage {
        PageHeader(
            stringResource(R.string.drivers_title),
            stringResource(R.string.drivers_hint),
            leading = { IconTile(Icons.Filled.Extension, Accent.TERTIARY, size = 56.dp) },
            actions = { HeaderActions(vm, null) },
        )
        DriversBody(vm, state, queues)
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
    ContentCard {
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 3.dp)
            Text(text, style = MaterialTheme.typography.titleMedium)
        }
    }
}

@Composable
private fun Absent(vm: MainViewModel) {
    ContentCard {
        EmptyState(
            Icons.Filled.Download,
            stringResource(R.string.drivers_absent_title),
            body = stringResource(R.string.drivers_absent_text),
            accent = Accent.TERTIARY,
        ) {
            FilledTonalButton(onClick = { vm.dialog = AppDialog.InstallDrivers }) {
                Icon(Icons.Filled.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.action_install_drivers))
            }
        }
    }
}

@Composable
private fun Installing(state: DriversState.Installing) {
    SectionCard(stringResource(R.string.drivers_installing_title), icon = Icons.Filled.Download, accent = Accent.TERTIARY) {
        INSTALL_STEPS.forEach { (step, text) -> InstallStepRow(stringResource(text), isDone = step.ordinal < state.step.ordinal, isCurrent = step == state.step) }
        Spacer(Modifier.size(4.dp))
        val fraction = state.fraction
        val bar = Modifier.fillMaxWidth().clip(PILL_SHAPE)
        if (fraction == null) LinearProgressIndicator(bar) else LinearProgressIndicator(progress = { fraction }, modifier = bar)
        Text(stringResource(R.string.drivers_installing_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun InstallStepRow(text: String, isDone: Boolean, isCurrent: Boolean) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().clip(TILE_SHAPE).padding(horizontal = 4.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
            when {
                isDone -> Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = statusColors().ok)
                isCurrent -> CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.5.dp)
                else -> Icon(Icons.Filled.RadioButtonUnchecked, contentDescription = null, tint = colors.outlineVariant)
            }
        }
        Text(
            text,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.SemiBold.takeIf { isCurrent } ?: FontWeight.Normal,
            color = colors.onSurface.takeIf { isCurrent || isDone } ?: colors.onSurfaceVariant,
        )
    }
}

@Composable
private fun Failed(vm: MainViewModel, state: DriversState.Failed) {
    val canInstall = state.error != DriversError.NO_LINUX && state.error != DriversError.START
    Banner(
        Icons.Filled.Error,
        stringResource(DRIVER_ERRORS.getValue(state.error)),
        action = {
            BannerAction(stringResource(R.string.action_try_again)) {
                if (canInstall) vm.dialog = AppDialog.InstallDrivers else vm.services.refreshDrivers()
            }
        },
    )
}

@Composable
private fun Ready(vm: MainViewModel, state: DriversState.Ready, queues: List<PrinterEntry>) {
    val locale = LocalConfiguration.current.locales[0]
    if (!state.isRunning) Banner(Icons.Filled.Error, stringResource(R.string.drivers_not_running), accent = Accent.TERTIARY)
    SectionCard(stringResource(R.string.drivers_ready_title), icon = Icons.Filled.CheckCircle, accent = Accent.TERTIARY) {
        FactRow(stringResource(R.string.drivers_space), state.diskBytes?.let { ByteSizes.format(it, locale) } ?: "-")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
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
    ContentCard(title = stringResource(R.string.drivers_queues_title), icon = Icons.Filled.Print, inset = 12.dp) {
        if (queues.isEmpty()) EmptyState(Icons.Filled.Print, stringResource(R.string.drivers_queues_empty), isCompact = true)
        queues.forEach { entry -> QueueRow(vm, entry) }
    }
}

@Composable
private fun QueueRow(vm: MainViewModel, entry: PrinterEntry) {
    HoverRow {
        IconTile(Icons.Filled.Print, Accent.TERTIARY, size = 40.dp, shape = androidx.compose.foundation.shape.RoundedCornerShape(12.dp))
        Column(Modifier.weight(1f)) {
            Text(entry.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (entry.model.isNotBlank()) Text(entry.model, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        IconButton(onClick = { vm.dialog = AppDialog.RemovePrinter(entry) }) {
            Icon(Icons.Filled.Delete, contentDescription = stringResource(R.string.action_remove))
        }
    }
}

/** The icon of a printer that needs a driver, in the add dialog. */
fun targetIconOf(isUsb: Boolean) = if (isUsb) Icons.Filled.Usb else Icons.Filled.Print
