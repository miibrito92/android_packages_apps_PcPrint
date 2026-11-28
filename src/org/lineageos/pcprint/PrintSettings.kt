package org.lineageos.pcprint

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.lineageos.pcprint.core.SavedPrinter
import org.lineageos.pcprint.core.SavedPrinters
import org.lineageos.pcprint.core.http.CertificatePins

/** What the app keeps between runs: printers added by address and the certificates printers showed. */
class PrintSettings(context: Context) : CertificatePins {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val pins = context.getSharedPreferences("certificates", Context.MODE_PRIVATE)
    private val _saved = MutableStateFlow(SavedPrinters.decode(prefs.getString(KEY_SAVED, "").orEmpty()))
    val saved: StateFlow<List<SavedPrinter>> = _saved

    fun addPrinter(printer: SavedPrinter) = savePrinters(_saved.value.filterNot { it.id == printer.id } + printer)

    fun removePrinter(id: String) = savePrinters(_saved.value.filterNot { it.id == id })

    private fun savePrinters(list: List<SavedPrinter>) {
        _saved.value = list
        prefs.edit().putString(KEY_SAVED, SavedPrinters.encode(list)).apply()
    }

    override fun pinFor(key: String): String? = pins.getString(key, null)

    override fun savePin(key: String, fingerprint: String) {
        pins.edit().putString(key, fingerprint).apply()
    }

    /** After the person accepts a printer's new certificate. */
    fun forgetPin(key: String) {
        pins.edit().remove(key).apply()
    }

    companion object {
        private const val KEY_SAVED = "saved_printers"
    }
}
