package org.lineageos.pcprint.ui

import android.app.Activity
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.DocumentScanner
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Print
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import org.lineageos.pcprint.DeviceRef
import org.lineageos.pcprint.MainViewModel
import org.lineageos.pcprint.MenuRequest
import org.lineageos.pcprint.MenuTarget
import org.lineageos.pcprint.PrinterStatus
import org.lineageos.pcprint.R
import org.lineageos.pcprint.Texts
import org.lineageos.pcprint.UiMessage
import org.lineageos.pcprint.core.AppCommand
import org.lineageos.pcprint.core.Origin
import org.lineageos.pcprint.core.PrinterEntry
import org.lineageos.pcprint.core.ScannerEntry
import org.lineageos.pcprint.core.Shortcuts
import org.lineageos.pcprint.core.ipp.PrinterState
import org.lineageos.pcprint.core.ipp.StateReasons
import org.lineageos.pcprint.drivers.DriversState

private val ROW_SHAPE = RoundedCornerShape(10.dp)
private const val SIDEBAR_WIDTH = 288
private const val STATUS_REFRESH_MS = 60_000L

/** Status colors that read well on both themes. */
class StatusColors(val ok: Color, val warning: Color, val error: Color, val unknown: Color)

@Composable
fun statusColors(): StatusColors {
    val scheme = MaterialTheme.colorScheme
    return if (isSystemInDarkTheme()) {
        StatusColors(Color(0xFF81C995), Color(0xFFFDD663), scheme.error, scheme.outline)
    } else {
        StatusColors(Color(0xFF1E8E3E), Color(0xFFE37400), scheme.error, scheme.outline)
    }
}

@Composable
fun PrintScreen(vm: MainViewModel) {
    val context = LocalContext.current
    val activity = context as Activity
    val snackbar = remember { SnackbarHostState() }
    val printers by vm.services.printers.collectAsState()

    LaunchedEffect(Unit) { for (action in vm.activityActions) action(activity) }
    LaunchedEffect(Unit) { for (message in vm.messages) showMessage(snackbar, activity, message) }
    LaunchedEffect(printers.map { it.id }) {
        while (true) {
            printers.filter { vm.services.status.statusOf(it.id).description == null }.forEach(vm::refreshPrinter)
            delay(STATUS_REFRESH_MS)
            printers.forEach(vm::refreshPrinter)
        }
    }

    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainer).onPreviewKeyEvent { handleKey(vm, it) }) {
        Row(Modifier.fillMaxSize()) {
            Sidebar(vm)
            Column(Modifier.weight(1f).fillMaxHeight().padding(top = 4.dp, end = 4.dp, bottom = 4.dp)) {
                HeaderBar(vm)
                Box(Modifier.fillMaxSize().clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surface)) {
                    MainPane(vm)
                }
            }
        }
        ContextMenuHost(vm)
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
    }
    AppDialogs(vm)
}

private suspend fun showMessage(snackbar: SnackbarHostState, activity: Activity, message: UiMessage) {
    val text = activity.getString(message.text, *message.args.toTypedArray())
    val result = snackbar.showSnackbar(text, actionLabel = message.action?.let { activity.getString(it) })
    if (result == SnackbarResult.ActionPerformed) message.onAction(activity)
}

private fun handleKey(vm: MainViewModel, event: KeyEvent): Boolean {
    if (event.type != KeyEventType.KeyDown) return false
    val command = event.toChord()?.let { Shortcuts.commandFor(it, vm.isTyping || vm.dialog != null) } ?: return false
    if (vm.dialog != null && command != AppCommand.ESCAPE) return false
    vm.run(command)
    return true
}

@Composable
private fun MainPane(vm: MainViewModel) {
    val printers by vm.services.printers.collectAsState()
    val scanners by vm.services.scanners.collectAsState()
    val selected = vm.selected
    val printer = (selected as? DeviceRef.Printer)?.let { ref -> printers.firstOrNull { it.id == ref.id } }
    val scanner = (selected as? DeviceRef.Scanner)?.let { ref -> scanners.firstOrNull { it.id == ref.id } }
    if (printer != null) return PrinterPane(vm, printer)
    if (scanner != null) return ScannerPane(vm, scanner)
    if (selected == DeviceRef.Drivers) return DriversPane(vm)
    WelcomePane(vm, printers.isEmpty() && scanners.isEmpty())
}

@Composable
private fun WelcomePane(vm: MainViewModel, isEmpty: Boolean) {
    CenteredColumn {
        IconBadge(Icons.Filled.Print, size = 96)
        Spacer(Modifier.height(20.dp))
        Text(
            stringResource(if (isEmpty) R.string.welcome_searching else R.string.welcome_choose),
            style = MaterialTheme.typography.titleLarge,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            stringResource(if (isEmpty) R.string.welcome_searching_hint else R.string.welcome_choose_hint),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(20.dp))
        androidx.compose.material3.FilledTonalButton(onClick = vm::openAddPrinter) {
            Icon(Icons.Filled.Add, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.action_add_printer))
        }
    }
}

// Header.

@Composable
private fun HeaderBar(vm: MainViewModel) {
    val printer = vm.selectedPrinter()
    val scanner = vm.selectedScanner()
    val title = printer?.name ?: scanner?.name ?: stringResource(R.string.app_name)
    Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            title,
            style = MaterialTheme.typography.titleLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(start = 8.dp),
        )
        ToolButton(Icons.Filled.Refresh, R.string.action_refresh) { vm.run(AppCommand.REFRESH) }
        if (printer != null) {
            ToolButton(Icons.Filled.Print, R.string.action_test_page, enabled = !vm.isSendingTestPage) { vm.sendTestPage(printer) }
        }
        ToolButton(Icons.Filled.Add, R.string.action_add_printer) { vm.openAddPrinter() }
        HeaderMenu(vm, printer)
    }
}

@Composable
private fun HeaderMenu(vm: MainViewModel, printer: PrinterEntry?) {
    var isOpen by remember { mutableStateOf(false) }
    val context = LocalContext.current
    Box {
        ToolButton(Icons.Filled.MoreVert, R.string.action_more) { isOpen = true }
        DropdownMenu(expanded = isOpen, onDismissRequest = { isOpen = false }) {
            val entries = printer?.let { printerEntries(vm, it, context) }.orEmpty() + listOf(
                null,
                MenuEntry(context.getString(R.string.drivers_title), Icons.Filled.Extension) { vm.openDrivers() },
                MenuEntry(context.getString(R.string.action_shortcuts), Icons.Filled.Keyboard, Shortcuts.labelFor(AppCommand.SHORTCUTS)) {
                    vm.run(AppCommand.SHORTCUTS)
                },
            )
            MenuRows(entries) { isOpen = false }
        }
    }
}

// Sidebar.

@Composable
private fun Sidebar(vm: MainViewModel) {
    val printers by vm.services.printers.collectAsState()
    val scanners by vm.services.scanners.collectAsState()
    val states by vm.services.status.states.collectAsState()
    Column(
        Modifier.width(SIDEBAR_WIDTH.dp).fillMaxHeight().verticalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 12.dp),
    ) {
        Text(stringResource(R.string.app_name), style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(start = 12.dp, bottom = 12.dp))
        SectionTitle(stringResource(R.string.section_printers))
        if (printers.isEmpty()) SearchingRow(R.string.sidebar_no_printers)
        printers.forEach { entry ->
            DeviceRow(
                icon = if (entry.origin == Origin.USB) Icons.Filled.Usb else Icons.Filled.Print,
                name = entry.name,
                subtitle = printerSubtitle(states[entry.id]),
                dot = printerDot(states[entry.id]),
                isSelected = vm.selected == DeviceRef.Printer(entry.id),
                onClick = { vm.select(DeviceRef.Printer(entry.id)) },
                onMenu = { vm.menu = MenuRequest(MenuTarget.Printer(entry), it) },
            )
        }
        HorizontalDivider(Modifier.padding(horizontal = 12.dp, vertical = 10.dp))
        SectionTitle(stringResource(R.string.section_scanners))
        if (scanners.isEmpty()) SearchingRow(R.string.sidebar_no_scanners)
        scanners.forEach { entry -> ScannerRow(vm, entry) }
        HorizontalDivider(Modifier.padding(horizontal = 12.dp, vertical = 10.dp))
        val drivers by vm.services.drivers.state.collectAsState()
        DeviceRow(
            icon = Icons.Filled.Extension,
            name = stringResource(R.string.drivers_title),
            subtitle = driversSubtitle(drivers),
            dot = if (drivers is DriversState.Ready) statusColors().ok else statusColors().unknown,
            isSelected = vm.selected == DeviceRef.Drivers,
            onClick = vm::openDrivers,
            onMenu = {},
        )
    }
}

@Composable
private fun ScannerRow(vm: MainViewModel, entry: ScannerEntry) {
    val state = vm.stateOf(entry)
    val colors = statusColors()
    DeviceRow(
        icon = if (entry.origin == Origin.USB) Icons.Filled.Usb else Icons.Filled.DocumentScanner,
        name = entry.name,
        subtitle = when {
            state.error != null -> stringResource(Texts.DEVICE_ERRORS.getValue(state.error))
            state.pages.pages.isNotEmpty() -> androidx.compose.ui.res.pluralStringResource(R.plurals.pages_count, state.pages.pages.size, state.pages.pages.size)
            else -> entry.model.ifBlank { stringResource(R.string.scanner_ready) }
        },
        dot = if (state.error != null) colors.error else colors.ok.takeIf { state.caps != null } ?: colors.unknown,
        isSelected = vm.selected == DeviceRef.Scanner(entry.id),
        onClick = { vm.select(DeviceRef.Scanner(entry.id)) },
        onMenu = { vm.menu = MenuRequest(MenuTarget.Scanner(entry), it) },
    )
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 12.dp, top = 4.dp, bottom = 6.dp),
    )
}

@Composable
private fun SearchingRow(text: Int) {
    Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
        Spacer(Modifier.width(12.dp))
        Text(stringResource(text), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun DeviceRow(
    icon: ImageVector,
    name: String,
    subtitle: String,
    dot: Color,
    isSelected: Boolean,
    onClick: () -> Unit,
    onMenu: (IntOffset) -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val isHovered by interaction.collectIsHoveredAsState()
    val colors = MaterialTheme.colorScheme
    val background = listOf(isSelected to colors.secondaryContainer, isHovered to colors.surfaceContainerHighest)
        .firstOrNull { it.first }?.second ?: Color.Transparent
    Row(
        Modifier.fillMaxWidth().clip(ROW_SHAPE).background(background).hoverable(interaction).clickable(onClick = onClick)
            .onRightClick(onMenu).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box {
            Icon(icon, contentDescription = null, tint = colors.onSurfaceVariant, modifier = Modifier.size(24.dp))
            StatusDot(dot, Modifier.align(Alignment.BottomEnd))
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                name,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
fun printerSubtitle(status: PrinterStatus?): String {
    val error = status?.error
    if (error != null) return stringResource(Texts.DEVICE_ERRORS.getValue(error))
    val description = status?.description ?: return stringResource(R.string.state_checking)
    val issue = StateReasons.issuesOf(description.stateReasons).firstOrNull()
    if (issue != null) return stringResource(Texts.PROBLEMS.getValue(issue.problem))
    return stringResource(Texts.PRINTER_STATES.getValue(description.state))
}

@Composable
fun printerDot(status: PrinterStatus?): Color {
    val colors = statusColors()
    if (status?.error != null) return colors.error
    val description = status?.description ?: return colors.unknown
    val issues = StateReasons.issuesOf(description.stateReasons)
    if (issues.any { it.isError } || description.state == PrinterState.STOPPED) return colors.error
    if (issues.isNotEmpty()) return colors.warning
    return colors.ok
}
