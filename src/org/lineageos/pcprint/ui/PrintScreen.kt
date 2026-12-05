package org.lineageos.pcprint.ui

import android.app.Activity
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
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
import androidx.compose.ui.res.pluralStringResource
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
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val isCompact = maxWidth < COMPACT_WINDOW
            Row(Modifier.fillMaxSize()) {
                Sidebar(vm, isCompact)
                Box(Modifier.weight(1f).fillMaxHeight()) { MainPane(vm) }
            }
        }
        ContextMenuHost(vm)
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(16.dp))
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
    ScrollingPage {
        PageHeader(
            stringResource(R.string.app_name),
            null,
            leading = { IconTile(Icons.Filled.Print, size = 56.dp) },
            actions = { HeaderActions(vm, null) },
        )
        ContentCard {
            EmptyState(
                Icons.Filled.Print,
                stringResource(if (isEmpty) R.string.welcome_searching else R.string.welcome_choose),
                body = stringResource(if (isEmpty) R.string.welcome_searching_hint else R.string.welcome_choose_hint),
                accent = Accent.PRIMARY,
            ) {
                FilledTonalButton(onClick = vm::openAddPrinter) {
                    Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.action_add_printer))
                }
            }
        }
    }
}

// Header.

/** The actions on the right of every page title: refresh and the menu. */
@Composable
fun RowScope.HeaderActions(vm: MainViewModel, printer: PrinterEntry?) {
    ToolButton(Icons.Filled.Refresh, R.string.action_refresh) { vm.run(AppCommand.REFRESH) }
    HeaderMenu(vm, printer)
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

/** A device's icon tile with its state light on the corner. */
@Composable
fun DeviceIcon(icon: ImageVector, dot: Color, accent: Accent, size: Int = 56) {
    Box {
        IconTile(icon, accent, size = size.dp)
        StatusBadge(dot, MaterialTheme.colorScheme.surfaceContainer, Modifier.align(Alignment.BottomEnd))
    }
}

// Sidebar.

private class DeviceItem(
    val icon: ImageVector,
    val name: String,
    val subtitle: String,
    val dot: Color,
    val isSelected: Boolean,
    val onClick: () -> Unit,
    val onMenu: (IntOffset) -> Unit,
)

@Composable
private fun Sidebar(vm: MainViewModel, isCompact: Boolean) {
    val printers by vm.services.printers.collectAsState()
    val scanners by vm.services.scanners.collectAsState()
    val states by vm.services.status.states.collectAsState()
    val drivers by vm.services.drivers.state.collectAsState()
    Column(
        Modifier.width(RAIL_WIDTH.takeIf { isCompact } ?: SIDEBAR_WIDTH).fillMaxHeight().verticalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally.takeIf { isCompact } ?: Alignment.Start,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        SidebarTitle(vm, isCompact)
        SectionTitle(stringResource(R.string.section_printers), isCompact)
        if (printers.isEmpty()) SearchingRow(R.string.sidebar_no_printers, isCompact)
        printers.forEach { entry ->
            DeviceItemRow(
                DeviceItem(
                    icon = Icons.Filled.Usb.takeIf { entry.origin == Origin.USB } ?: Icons.Filled.Print,
                    name = entry.name,
                    subtitle = printerSubtitle(states[entry.id]),
                    dot = printerDot(states[entry.id]),
                    isSelected = vm.selected == DeviceRef.Printer(entry.id),
                    onClick = { vm.select(DeviceRef.Printer(entry.id)) },
                    onMenu = { vm.menu = MenuRequest(MenuTarget.Printer(entry), it) },
                ),
                isCompact,
            )
        }
        SectionTitle(stringResource(R.string.section_scanners), isCompact)
        if (scanners.isEmpty()) SearchingRow(R.string.sidebar_no_scanners, isCompact)
        scanners.forEach { entry -> DeviceItemRow(scannerItem(vm, entry), isCompact) }
        SectionTitle(stringResource(R.string.drivers_title), isCompact, isLabelShown = false)
        DeviceItemRow(
            DeviceItem(
                icon = Icons.Filled.Extension,
                name = stringResource(R.string.drivers_title),
                subtitle = driversSubtitle(drivers),
                dot = statusColors().ok.takeIf { drivers is DriversState.Ready } ?: statusColors().unknown,
                isSelected = vm.selected == DeviceRef.Drivers,
                onClick = vm::openDrivers,
                onMenu = {},
            ),
            isCompact,
        )
    }
}

@Composable
private fun SidebarTitle(vm: MainViewModel, isCompact: Boolean) {
    Row(
        Modifier.padding(start = 8.dp.takeUnless { isCompact } ?: 0.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        IconTile(Icons.Filled.Print, Accent.PRIMARY, size = 40.dp, shape = androidx.compose.foundation.shape.RoundedCornerShape(12.dp))
        if (!isCompact) {
            Text(
                stringResource(R.string.app_name),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
    if (isCompact) {
        FilledTonalIconButton(onClick = vm::openAddPrinter) { Icon(Icons.Filled.Add, contentDescription = stringResource(R.string.action_add_printer)) }
        return
    }
    FilledTonalButton(onClick = vm::openAddPrinter, modifier = Modifier.fillMaxWidth().height(48.dp)) {
        Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(8.dp))
        Text(stringResource(R.string.action_add_printer))
    }
}

@Composable
private fun scannerItem(vm: MainViewModel, entry: ScannerEntry): DeviceItem {
    val state = vm.stateOf(entry)
    val colors = statusColors()
    return DeviceItem(
        icon = Icons.Filled.Usb.takeIf { entry.origin == Origin.USB } ?: Icons.Filled.DocumentScanner,
        name = entry.name,
        subtitle = when {
            state.error != null -> stringResource(Texts.DEVICE_ERRORS.getValue(state.error))
            state.pages.pages.isNotEmpty() -> pluralStringResource(R.plurals.pages_count, state.pages.pages.size, state.pages.pages.size)
            else -> entry.model.ifBlank { stringResource(R.string.scanner_ready) }
        },
        dot = if (state.error != null) colors.error else colors.ok.takeIf { state.caps != null } ?: colors.unknown,
        isSelected = vm.selected == DeviceRef.Scanner(entry.id),
        onClick = { vm.select(DeviceRef.Scanner(entry.id)) },
        onMenu = { vm.menu = MenuRequest(MenuTarget.Scanner(entry), it) },
    )
}

@Composable
private fun SectionTitle(text: String, isCompact: Boolean, isLabelShown: Boolean = true) {
    if (isCompact || !isLabelShown) return Spacer(Modifier.height(8.dp))
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 12.dp, top = 14.dp, bottom = 4.dp),
    )
}

@Composable
private fun SearchingRow(text: Int, isCompact: Boolean) {
    if (isCompact) return CircularProgressIndicator(Modifier.padding(vertical = 8.dp).size(20.dp), strokeWidth = 2.dp)
    Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
        Spacer(Modifier.width(12.dp))
        Text(stringResource(text), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun DeviceItemRow(item: DeviceItem, isCompact: Boolean) {
    val interaction = remember { MutableInteractionSource() }
    val isHovered by interaction.collectIsHoveredAsState()
    val colors = MaterialTheme.colorScheme
    val target = listOf(item.isSelected to colors.secondaryContainer, isHovered to colors.surfaceContainerHighest)
        .firstOrNull { it.first }?.second ?: Color.Transparent
    val background by animateColorAsState(target, label = "device")
    val content = colors.onSecondaryContainer.takeIf { item.isSelected } ?: colors.onSurface
    val accent = Accent.PRIMARY.takeIf { item.isSelected } ?: Accent.NEUTRAL
    val frame = Modifier.fillMaxWidth().clip(ROW_SHAPE).background(background).hoverable(interaction)
        .clickable(interactionSource = interaction, indication = ripple(), onClick = item.onClick).onRightClick(item.onMenu)
    if (isCompact) {
        Column(frame.padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Box {
                IconTile(item.icon, accent, size = 40.dp)
                StatusBadge(item.dot, background.takeIf { it != Color.Transparent } ?: colors.surfaceContainer, Modifier.align(Alignment.BottomEnd))
            }
            Text(
                item.name,
                Modifier.padding(top = 4.dp),
                style = MaterialTheme.typography.labelSmall,
                color = content,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        return
    }
    Row(frame.padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box {
            IconTile(item.icon, accent, size = 40.dp)
            StatusBadge(item.dot, background.takeIf { it != Color.Transparent } ?: colors.surfaceContainer, Modifier.align(Alignment.BottomEnd))
        }
        Column(Modifier.weight(1f)) {
            Text(
                item.name,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold.takeIf { item.isSelected } ?: FontWeight.Medium,
                color = content,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(item.subtitle, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** How well a printer is: the light and the tone of its page follow it. */
enum class PrinterLevel { OK, WARNING, ERROR, UNKNOWN }

fun printerLevelOf(status: PrinterStatus?): PrinterLevel {
    if (status?.error != null) return PrinterLevel.ERROR
    val description = status?.description ?: return PrinterLevel.UNKNOWN
    val issues = StateReasons.issuesOf(description.stateReasons)
    if (issues.any { it.isError } || description.state == PrinterState.STOPPED) return PrinterLevel.ERROR
    if (issues.isNotEmpty()) return PrinterLevel.WARNING
    return PrinterLevel.OK
}

val LEVEL_ACCENTS: Map<PrinterLevel, Accent> = mapOf(
    PrinterLevel.OK to Accent.PRIMARY,
    PrinterLevel.WARNING to Accent.TERTIARY,
    PrinterLevel.ERROR to Accent.ERROR,
    PrinterLevel.UNKNOWN to Accent.NEUTRAL,
)

@Composable
fun printerDot(status: PrinterStatus?): Color {
    val colors = statusColors()
    return mapOf(
        PrinterLevel.OK to colors.ok,
        PrinterLevel.WARNING to colors.warning,
        PrinterLevel.ERROR to colors.error,
        PrinterLevel.UNKNOWN to colors.unknown,
    ).getValue(printerLevelOf(status))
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
