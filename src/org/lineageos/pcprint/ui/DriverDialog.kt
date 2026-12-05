package org.lineageos.pcprint.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.lineageos.pcprint.MainViewModel
import org.lineageos.pcprint.R
import org.lineageos.pcprint.core.drivers.DriverChoice
import org.lineageos.pcprint.core.drivers.DriverTarget
import org.lineageos.pcprint.drivers.WizardState
import org.lineageos.pcprint.drivers.WizardStep

private val STEP_TITLES: Map<WizardStep, Int> = mapOf(
    WizardStep.DEVICE to R.string.wizard_device_title,
    WizardStep.DRIVER to R.string.wizard_driver_title,
    WizardStep.NAME to R.string.wizard_name_title,
)

private val STEP_BODIES: Map<WizardStep, @Composable (MainViewModel, WizardState) -> Unit> = mapOf(
    WizardStep.DEVICE to { vm, s -> DeviceStep(vm, s) },
    WizardStep.DRIVER to { vm, s -> DriverStep(vm, s) },
    WizardStep.NAME to { vm, s -> NameStep(vm, s) },
)

/** Add a printer that needs a driver: which printer, which driver, which name. */
@Composable
fun AddDriverPrinterDialog(vm: MainViewModel) {
    val wizard = vm.driverWizard
    val state = wizard.state
    DisposableEffect(Unit) { onDispose { vm.isTyping = false } }
    val canGoOn = mapOf(
        WizardStep.DEVICE to (state.target != null),
        WizardStep.DRIVER to (state.driver != null && !state.isLoadingDrivers),
        WizardStep.NAME to !state.isAdding,
    ).getValue(state.step)
    DialogFrame(
        onDismiss = { if (!state.isAdding) vm.dialog = null },
        icon = Icons.Filled.Extension,
        title = stringResource(STEP_TITLES.getValue(state.step)),
        accent = Accent.TERTIARY,
        modifier = Modifier.widthIn(min = 500.dp),
        confirm = {
            DialogButton(stringResource(if (state.step == WizardStep.NAME) R.string.action_add else R.string.action_next), enabled = canGoOn, onClick = wizard::next)
        },
        dismiss = {
            Row {
                if (state.step != WizardStep.DEVICE) TextButton(onClick = wizard::back, enabled = !state.isAdding) { Text(stringResource(R.string.action_back)) }
                TextButton(onClick = { vm.dialog = null }, enabled = !state.isAdding) { Text(stringResource(R.string.action_cancel)) }
            }
        },
    ) {
        StepIndicator(state.step)
        STEP_BODIES.getValue(state.step)(vm, state)
        state.error?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
    }
}

/** Three segments, filled up to the current step, and its number. */
@Composable
private fun StepIndicator(step: WizardStep) {
    val colors = MaterialTheme.colorScheme
    val steps = WizardStep.entries
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            steps.forEach { item ->
                Box(
                    Modifier.weight(1f).height(4.dp).clip(PILL_SHAPE)
                        .background(colors.primary.takeIf { item.ordinal <= step.ordinal } ?: colors.surfaceContainerHighest),
                )
            }
        }
        Text(stringResource(R.string.wizard_step, step.ordinal + 1, steps.size), style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
    }
}

@Composable
private fun DeviceStep(vm: MainViewModel, state: WizardState) {
    val wizard = vm.driverWizard
    Text(stringResource(R.string.wizard_device_hint), style = MaterialTheme.typography.bodyMedium)
    if (state.isLoadingTargets) return Loading(R.string.wizard_looking)
    if (state.targets.isEmpty()) {
        Text(stringResource(R.string.wizard_no_devices), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Column(Modifier.heightIn(max = 260.dp)) {
        LazyColumn {
            items(state.targets) { target ->
                ChoiceRow(state.target == target && state.address.isBlank(), { wizard.chooseTarget(target) }) {
                    Icon(targetIconOf(target is DriverTarget.Usb), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(target.model, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(whereOf(target), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
    OutlinedTextField(
        value = state.address,
        onValueChange = wizard::setAddress,
        singleLine = true,
        shape = FIELD_SHAPE,
        label = { Text(stringResource(R.string.wizard_address)) },
        placeholder = { Text("192.168.0.30") },
        modifier = Modifier.fillMaxWidth().onFocusChanged { vm.isTyping = it.isFocused },
    )
}

@Composable
private fun whereOf(target: DriverTarget): String = when (target) {
    is DriverTarget.Usb -> stringResource(R.string.connection_usb)
    is DriverTarget.Network -> stringResource(R.string.wizard_network_at, target.host)
}

@Composable
private fun DriverStep(vm: MainViewModel, state: WizardState) {
    val wizard = vm.driverWizard
    if (state.isLoadingDrivers) return Loading(R.string.wizard_loading_drivers)
    OutlinedTextField(
        value = state.query,
        onValueChange = wizard::setQuery,
        singleLine = true,
        shape = FIELD_SHAPE,
        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
        label = { Text(stringResource(R.string.wizard_search)) },
        modifier = Modifier.fillMaxWidth().onFocusChanged { vm.isTyping = it.isFocused },
    )
    val suggested = state.suggested
    LazyColumn(Modifier.heightIn(max = 340.dp)) {
        if (suggested.isNotEmpty() && state.query.isBlank()) {
            item { ListLabel(R.string.wizard_suggested) }
            items(suggested, key = { "s:" + it.name }) { DriverRow(vm, state, it) }
            item { HorizontalDivider(Modifier.padding(vertical = 6.dp)) }
        }
        item { ListLabel(R.string.wizard_all_drivers) }
        items(state.shownDrivers, key = { it.name }) { DriverRow(vm, state, it) }
    }
    if (state.shownDrivers.isEmpty()) Text(stringResource(R.string.wizard_no_drivers), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun DriverRow(vm: MainViewModel, state: WizardState, driver: DriverChoice) {
    ChoiceRow(state.driver == driver, { vm.driverWizard.chooseDriver(driver) }) {
        Text(driver.makeAndModel, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun NameStep(vm: MainViewModel, state: WizardState) {
    Text(stringResource(R.string.wizard_name_hint), style = MaterialTheme.typography.bodyMedium)
    OutlinedTextField(
        value = state.name,
        onValueChange = vm.driverWizard::setName,
        singleLine = true,
        shape = FIELD_SHAPE,
        label = { Text(stringResource(R.string.wizard_name)) },
        enabled = !state.isAdding,
        modifier = Modifier.fillMaxWidth().onFocusChanged { vm.isTyping = it.isFocused },
    )
    state.driver?.let { Text(stringResource(R.string.wizard_driver_chosen, it.makeAndModel), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    if (state.isAdding) Loading(R.string.wizard_adding)
}

@Composable
private fun ListLabel(text: Int) {
    Text(stringResource(text), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(vertical = 6.dp))
}

@Composable
private fun ChoiceRow(isSelected: Boolean, onClick: () -> Unit, content: @Composable RowScope.() -> Unit) {
    HoverRow(onClick = onClick, isSelected = isSelected, padding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)) {
        RadioButton(selected = isSelected, onClick = null)
        content()
    }
}

@Composable
private fun Loading(text: Int) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
        Spacer(Modifier.width(12.dp))
        Text(stringResource(text), style = MaterialTheme.typography.bodyMedium)
    }
}
