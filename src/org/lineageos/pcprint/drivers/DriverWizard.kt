package org.lineageos.pcprint.drivers

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.lineageos.pcprint.PrintServices
import org.lineageos.pcprint.R
import org.lineageos.pcprint.core.drivers.DriverChoice
import org.lineageos.pcprint.core.drivers.DriverTarget
import org.lineageos.pcprint.core.drivers.DriverTargets
import org.lineageos.pcprint.core.drivers.Drivers

/** The steps of adding a printer that needs a driver. */
enum class WizardStep { DEVICE, DRIVER, NAME }

data class WizardState(
    val step: WizardStep = WizardStep.DEVICE,
    val targets: List<DriverTarget> = emptyList(),
    val isLoadingTargets: Boolean = true,
    val address: String = "",
    val target: DriverTarget? = null,
    val drivers: List<DriverChoice> = emptyList(),
    val suggested: List<DriverChoice> = emptyList(),
    val isLoadingDrivers: Boolean = false,
    val query: String = "",
    val driver: DriverChoice? = null,
    val name: String = "",
    val isAdding: Boolean = false,
    val error: Int? = null,
) {
    val shownDrivers: List<DriverChoice> get() = Drivers.search(drivers, query).take(MAX_SHOWN)

    companion object {
        private const val MAX_SHOWN = 300
    }
}

/** The add-a-printer-with-a-driver dialog: pick the printer, its driver, then its name. */
class DriverWizard(private val services: PrintServices, private val scope: CoroutineScope, private val onDone: (String) -> Unit) {
    var state by mutableStateOf(WizardState())
        private set

    fun open() {
        state = WizardState()
        scope.launch {
            val usb = withContext(Dispatchers.IO) { services.usbBridge.findPrinters(services.usb::ensurePermission) }
            val network = DriverTargets.of(services.network.records.value.values.toList())
            val targets: List<DriverTarget> = usb.map { DriverTarget.Usb(it.key, it.model, it.deviceId) } + network
            state = state.copy(targets = targets, isLoadingTargets = false, target = targets.firstOrNull())
        }
    }

    fun chooseTarget(target: DriverTarget) {
        state = state.copy(target = target, address = "", error = null)
    }

    fun setAddress(text: String) {
        state = state.copy(address = text, target = DriverTargets.ofAddress(text), error = null)
    }

    fun setQuery(text: String) {
        state = state.copy(query = text)
    }

    fun chooseDriver(driver: DriverChoice) {
        state = state.copy(driver = driver)
    }

    fun setName(text: String) {
        state = state.copy(name = text)
    }

    fun back() {
        val previous = mapOf(WizardStep.DRIVER to WizardStep.DEVICE, WizardStep.NAME to WizardStep.DRIVER)
        previous[state.step]?.let { state = state.copy(step = it, error = null) }
    }

    fun next() {
        val actions: Map<WizardStep, () -> Unit> = mapOf(
            WizardStep.DEVICE to ::goToDrivers,
            WizardStep.DRIVER to { state = state.copy(step = WizardStep.NAME, name = state.name.ifBlank { state.target?.model.orEmpty() }) },
            WizardStep.NAME to ::add,
        )
        actions.getValue(state.step)()
    }

    private fun goToDrivers() {
        val target = state.target ?: return run { state = state.copy(error = R.string.drivers_error_address) }
        state = state.copy(step = WizardStep.DRIVER, isLoadingDrivers = true, query = state.query.ifBlank { target.model.substringBefore(' ') })
        scope.launch {
            try {
                val drivers = withContext(Dispatchers.IO) { services.drivers.loadDrivers() }
                val suggested = withContext(Dispatchers.IO) { runCatching { services.drivers.suggestDrivers(target.deviceId) }.getOrDefault(emptyList()) }
                state = state.copy(drivers = drivers, suggested = suggested, isLoadingDrivers = false, driver = suggested.firstOrNull() ?: state.driver)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                state = state.copy(isLoadingDrivers = false, error = R.string.drivers_error_list)
            }
        }
    }

    private fun add() {
        val target = state.target ?: return
        val driver = state.driver ?: return
        val name = state.name.trim().ifBlank { target.model }
        state = state.copy(isAdding = true, error = null)
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    services.drivers.addQueue(target, driver, name)
                }
                services.refreshDrivers()
                onDone(name)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                state = state.copy(isAdding = false, error = R.string.drivers_error_add)
            }
        }
    }
}
