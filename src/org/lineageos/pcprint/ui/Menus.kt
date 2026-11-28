package org.lineageos.pcprint.ui

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DocumentScanner
import androidx.compose.material.icons.filled.Preview
import androidx.compose.material.icons.filled.Print
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.automirrored.filled.RotateRight
import androidx.compose.material3.DropdownMenu
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import org.lineageos.pcprint.AppDialog
import org.lineageos.pcprint.MainViewModel
import org.lineageos.pcprint.MenuTarget
import org.lineageos.pcprint.R
import org.lineageos.pcprint.core.AppCommand
import org.lineageos.pcprint.core.Origin
import org.lineageos.pcprint.core.PrinterEntry
import org.lineageos.pcprint.core.Shortcuts

/** The open context menu, at the click. */
@Composable
fun ContextMenuHost(vm: MainViewModel) {
    val request = vm.menu ?: return
    val context = LocalContext.current
    val entries = MENUS.getValue(request.target.javaClass)(vm, request.target, context)
    Box(Modifier.offset { request.position }) {
        DropdownMenu(expanded = true, onDismissRequest = { vm.menu = null }) {
            MenuRows(entries) { vm.menu = null }
        }
    }
}

private val MENUS: Map<Class<out MenuTarget>, (MainViewModel, MenuTarget, Context) -> List<MenuEntry?>> = mapOf(
    MenuTarget.Printer::class.java to { vm, t, c -> printerEntries(vm, (t as MenuTarget.Printer).entry, c) },
    MenuTarget.Scanner::class.java to { vm, t, c -> scannerEntries(vm, t as MenuTarget.Scanner, c) },
    MenuTarget.Page::class.java to { vm, t, c -> pageEntries(vm, t as MenuTarget.Page, c) },
    MenuTarget.Job::class.java to { vm, t, c -> jobEntries(vm, t as MenuTarget.Job, c) },
)

fun printerEntries(vm: MainViewModel, entry: PrinterEntry, context: Context): List<MenuEntry?> = listOf(
    MenuEntry(context.getString(R.string.action_test_page), Icons.Filled.Print, Shortcuts.labelFor(AppCommand.TEST_PAGE), enabled = !vm.isSendingTestPage) {
        vm.sendTestPage(entry)
    },
    MenuEntry(context.getString(R.string.action_refresh), Icons.Filled.Refresh) { vm.refreshPrinter(entry) },
    vm.webPageOf(entry)?.let { url -> MenuEntry(context.getString(R.string.action_web_page), Icons.AutoMirrored.Filled.OpenInNew) { vm.openWebPage(url) } },
    null,
    MenuEntry(context.getString(R.string.action_remove), Icons.Filled.Delete, Shortcuts.labelFor(AppCommand.REMOVE)) {
        vm.dialog = AppDialog.RemovePrinter(entry)
    }.takeIf { entry.origin in MainViewModel.REMOVABLE },
)

private fun scannerEntries(vm: MainViewModel, target: MenuTarget.Scanner, context: Context): List<MenuEntry?> {
    val state = vm.stateOf(target.entry)
    val isFree = state.caps != null && state.busy == null
    return listOf(
        MenuEntry(context.getString(R.string.action_preview), Icons.Filled.Preview, Shortcuts.labelFor(AppCommand.PREVIEW), enabled = isFree) {
            vm.select(org.lineageos.pcprint.DeviceRef.Scanner(target.entry.id))
            vm.preview(target.entry)
        },
        MenuEntry(context.getString(R.string.action_scan), Icons.Filled.DocumentScanner, Shortcuts.labelFor(AppCommand.SCAN), enabled = isFree) {
            vm.select(org.lineageos.pcprint.DeviceRef.Scanner(target.entry.id))
            vm.scan(target.entry)
        },
        null,
        MenuEntry(context.getString(R.string.action_refresh), Icons.Filled.Refresh) { vm.loadScanner(target.entry) },
    )
}

private fun pageEntries(vm: MainViewModel, target: MenuTarget.Page, context: Context): List<MenuEntry?> {
    val count = vm.stateOf(target.scanner).pages.pages.size
    return listOf(
        MenuEntry(context.getString(R.string.action_move_back), Icons.AutoMirrored.Filled.ArrowBack, Shortcuts.labelFor(AppCommand.MOVE_PAGE_BACK), enabled = target.index > 0) {
            vm.movePage(target.scanner, target.index, target.index - 1)
        },
        MenuEntry(context.getString(R.string.action_move_forward), Icons.AutoMirrored.Filled.ArrowForward, Shortcuts.labelFor(AppCommand.MOVE_PAGE_FORWARD), enabled = target.index < count - 1) {
            vm.movePage(target.scanner, target.index, target.index + 1)
        },
        MenuEntry(context.getString(R.string.action_rotate), Icons.AutoMirrored.Filled.RotateRight, Shortcuts.labelFor(AppCommand.ROTATE_PAGE)) {
            vm.rotatePage(target.scanner, target.index)
        },
        null,
        MenuEntry(context.getString(R.string.action_delete_page), Icons.Filled.Delete, Shortcuts.labelFor(AppCommand.DELETE_PAGE)) {
            vm.deletePage(target.scanner, target.index)
        },
    )
}

private fun jobEntries(vm: MainViewModel, target: MenuTarget.Job, context: Context): List<MenuEntry?> = listOf(
    MenuEntry(context.getString(R.string.action_cancel_job), Icons.Filled.Cancel) { vm.dialog = AppDialog.CancelJob(target.entry, target.job) },
)
