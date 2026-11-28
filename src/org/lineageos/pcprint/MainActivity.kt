package org.lineageos.pcprint

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.lifecycle.ViewModelProvider
import org.lineageos.pcprint.ui.PrintScreen
import org.lineageos.pcprint.ui.PrintTheme

/**
 * "Printers & scanners": one window. Opened from the launcher, from Settings > Printing ("Add printer"
 * opens it as [ADD_PRINTER_ALIAS]) and from the print dialog's info button of a printer ([EXTRA_DEVICE]).
 */
class MainActivity : ComponentActivity() {
    private lateinit var viewModel: MainViewModel

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        viewModel = ViewModelProvider(this)[MainViewModel::class.java]
        if (savedInstanceState == null) route(intent)
        setContent {
            PrintTheme {
                PrintScreen(viewModel)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        route(intent)
    }

    override fun onStart() {
        super.onStart()
        services.startDiscovery()
    }

    override fun onStop() {
        services.stopDiscovery()
        super.onStop()
    }

    private fun route(intent: Intent) {
        intent.getStringExtra(EXTRA_DEVICE)?.let { viewModel.selectById(it) }
        if (intent.component?.className == ADD_PRINTER_ALIAS) viewModel.openAddPrinter()
    }

    companion object {
        const val EXTRA_DEVICE = "org.lineageos.pcprint.extra.DEVICE"
        const val ADD_PRINTER_ALIAS = "org.lineageos.pcprint.AddPrinterActivity"
    }
}
