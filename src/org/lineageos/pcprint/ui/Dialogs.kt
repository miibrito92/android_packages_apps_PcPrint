package org.lineageos.pcprint.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Print
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import org.lineageos.pcprint.AppDialog
import org.lineageos.pcprint.MainViewModel
import org.lineageos.pcprint.R
import org.lineageos.pcprint.core.AppCommand
import org.lineageos.pcprint.core.Origin
import org.lineageos.pcprint.core.Shortcuts

/** Every dialog of the window, by kind. */
private val DIALOGS: Map<Class<out AppDialog>, @Composable (MainViewModel, AppDialog) -> Unit> = mapOf(
    AppDialog.AddPrinter::class.java to { vm, _ -> AddPrinterDialog(vm) },
    AppDialog.RemovePrinter::class.java to { vm, d -> RemovePrinterDialog(vm, d as AppDialog.RemovePrinter) },
    AppDialog.TrustCertificate::class.java to { vm, d -> TrustDialog(vm, d as AppDialog.TrustCertificate) },
    AppDialog.CancelJob::class.java to { vm, d -> CancelJobDialog(vm, d as AppDialog.CancelJob) },
    AppDialog.ClearPages::class.java to { vm, d -> ClearPagesDialog(vm, d as AppDialog.ClearPages) },
    AppDialog.Shortcuts::class.java to { vm, _ -> ShortcutsDialog(vm) },
    AppDialog.InstallDrivers::class.java to { vm, _ -> InstallDriversDialog(vm) },
    AppDialog.RemoveDrivers::class.java to { vm, _ -> RemoveDriversDialog(vm) },
    AppDialog.AddDriverPrinter::class.java to { vm, _ -> AddDriverPrinterDialog(vm) },
)

@Composable
fun AppDialogs(vm: MainViewModel) {
    val dialog = vm.dialog ?: return
    DIALOGS.getValue(dialog.javaClass)(vm, dialog)
}

@Composable
private fun AddPrinterDialog(vm: MainViewModel) {
    val state = vm.addPrinter
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    DisposableEffect(Unit) { onDispose { vm.isTyping = false } }
    val found = state.found
    DialogFrame(
        onDismiss = { vm.dialog = null },
        icon = Icons.Filled.Print,
        title = stringResource(R.string.add_title),
        modifier = Modifier.widthIn(min = 440.dp),
        confirm = {
            if (found == null) {
                DialogButton(stringResource(R.string.action_find), enabled = state.address.isNotBlank() && !state.isChecking, onClick = vm::checkAddress)
            } else {
                DialogButton(stringResource(R.string.action_add), onClick = vm::confirmAddPrinter)
            }
        },
        dismiss = { TextButton(onClick = { vm.dialog = null }) { Text(stringResource(R.string.action_cancel)) } },
    ) {
        Text(stringResource(R.string.add_hint), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(
            value = state.address,
            onValueChange = vm::setAddress,
            singleLine = true,
            shape = FIELD_SHAPE,
            label = { Text(stringResource(R.string.add_address)) },
            placeholder = { Text("ipp://192.168.0.20/ipp/print") },
            isError = state.error != null,
            supportingText = state.error?.let { error -> { Text(stringResource(error)) } },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
            keyboardActions = KeyboardActions(onGo = { if (found == null) vm.checkAddress() else vm.confirmAddPrinter() }),
            modifier = Modifier.fillMaxWidth().focusRequester(focus).onFocusChanged { vm.isTyping = it.isFocused },
        )
        if (state.isChecking) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                Text(stringResource(R.string.add_checking), style = MaterialTheme.typography.bodyMedium)
            }
        }
        found?.let { description ->
            Row(
                Modifier.fillMaxWidth().clip(TILE_SHAPE).background(MaterialTheme.colorScheme.surfaceContainerLow).padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                IconTile(Icons.Filled.CheckCircle, Accent.PRIMARY, size = 40.dp, shape = CircleShape)
                Column {
                    Text(description.info.ifBlank { description.name }.ifBlank { description.makeAndModel }, style = MaterialTheme.typography.titleSmall)
                    if (description.makeAndModel.isNotBlank()) {
                        Text(description.makeAndModel, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@Composable
private fun RemovePrinterDialog(vm: MainViewModel, dialog: AppDialog.RemovePrinter) {
    ConfirmDialog(
        vm,
        icon = Icons.Filled.Delete,
        title = stringResource(R.string.remove_title, dialog.entry.name),
        text = stringResource(if (dialog.entry.origin == Origin.DRIVER) R.string.remove_queue_text else R.string.remove_text),
        confirm = stringResource(R.string.action_remove),
        isDanger = true,
    ) { vm.removePrinter(dialog.entry) }
}

@Composable
private fun TrustDialog(vm: MainViewModel, dialog: AppDialog.TrustCertificate) {
    ConfirmDialog(
        vm,
        icon = Icons.Filled.Lock,
        title = stringResource(R.string.trust_title, dialog.name),
        text = stringResource(R.string.trust_text),
        confirm = stringResource(R.string.action_trust),
        isDanger = true,
    ) { vm.trustCertificate(dialog.key) }
}

@Composable
private fun CancelJobDialog(vm: MainViewModel, dialog: AppDialog.CancelJob) {
    ConfirmDialog(
        vm,
        icon = Icons.Filled.Close,
        title = stringResource(R.string.cancel_job_title),
        text = stringResource(R.string.cancel_job_text, dialog.job.name.ifBlank { stringResource(R.string.job_untitled, dialog.job.id) }, dialog.entry.name),
        confirm = stringResource(R.string.action_cancel_job),
        isDanger = true,
    ) { vm.cancelJob(dialog.entry, dialog.job.id) }
}

@Composable
private fun ClearPagesDialog(vm: MainViewModel, dialog: AppDialog.ClearPages) {
    val count = vm.stateOf(dialog.scanner).pages.pages.size
    ConfirmDialog(
        vm,
        icon = Icons.Filled.DeleteSweep,
        title = pluralStringResource(R.plurals.clear_pages_title, count, count),
        text = stringResource(R.string.clear_pages_text),
        confirm = stringResource(R.string.action_clear_pages),
        isDanger = true,
    ) { vm.clearPages(dialog.scanner) }
}

@Composable
private fun InstallDriversDialog(vm: MainViewModel) {
    ConfirmDialog(
        vm,
        icon = Icons.Filled.Download,
        title = stringResource(R.string.install_drivers_title),
        text = stringResource(R.string.install_drivers_text),
        confirm = stringResource(R.string.action_install_drivers),
        isDanger = false,
    ) { vm.installDrivers() }
}

@Composable
private fun RemoveDriversDialog(vm: MainViewModel) {
    ConfirmDialog(
        vm,
        icon = Icons.Filled.Delete,
        title = stringResource(R.string.remove_drivers_title),
        text = stringResource(R.string.remove_drivers_text),
        confirm = stringResource(R.string.action_remove_drivers),
        isDanger = true,
    ) { vm.removeDrivers() }
}

@Composable
private fun ConfirmDialog(vm: MainViewModel, icon: ImageVector, title: String, text: String, confirm: String, isDanger: Boolean, onConfirm: () -> Unit) {
    DialogFrame(
        onDismiss = { vm.dialog = null },
        icon = icon,
        title = title,
        accent = Accent.ERROR.takeIf { isDanger } ?: Accent.PRIMARY,
        modifier = Modifier.widthIn(min = 380.dp),
        confirm = {
            DialogButton(confirm, isDanger = isDanger) {
                vm.dialog = null
                onConfirm()
            }
        },
        dismiss = { TextButton(onClick = { vm.dialog = null }) { Text(stringResource(R.string.action_cancel)) } },
    ) {
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
    }
}

/** The keyboard shortcuts, from the same table the window uses. */
private val SHORTCUT_NAMES: Map<AppCommand, Int> = mapOf(
    AppCommand.REFRESH to R.string.action_refresh,
    AppCommand.ADD_PRINTER to R.string.action_add_printer,
    AppCommand.TEST_PAGE to R.string.action_test_page,
    AppCommand.REMOVE to R.string.action_remove,
    AppCommand.PREVIEW to R.string.action_preview,
    AppCommand.SCAN to R.string.action_scan,
    AppCommand.SAVE to R.string.action_save,
    AppCommand.SHARE to R.string.action_share,
    AppCommand.DELETE_PAGE to R.string.action_delete_page,
    AppCommand.MOVE_PAGE_BACK to R.string.action_move_back,
    AppCommand.MOVE_PAGE_FORWARD to R.string.action_move_forward,
    AppCommand.ROTATE_PAGE to R.string.action_rotate,
    AppCommand.NEXT_DEVICE to R.string.shortcut_next_device,
    AppCommand.PREVIOUS_DEVICE to R.string.shortcut_previous_device,
    AppCommand.SHORTCUTS to R.string.action_shortcuts,
)

@Composable
private fun ShortcutsDialog(vm: MainViewModel) {
    DialogFrame(
        onDismiss = { vm.dialog = null },
        icon = Icons.Filled.Keyboard,
        title = stringResource(R.string.action_shortcuts),
        modifier = Modifier.widthIn(min = 440.dp),
        confirm = { DialogButton(stringResource(R.string.action_close)) { vm.dialog = null } },
    ) {
        Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            SHORTCUT_NAMES.forEach { (command, name) ->
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp, horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(name), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Shortcuts.labelFor(command).orEmpty().split("+").filter { it.isNotBlank() }.forEach { KeyCap(it) }
                    }
                }
            }
        }
    }
}
