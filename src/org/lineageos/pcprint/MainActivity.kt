package org.lineageos.pcprint

import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.view.WindowInsetsController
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

    // These activities declare uiMode in configChanges, so a theme switch does not recreate them and the
    // caption the shell draws (it reads the window's light/dark system bars appearance, set once from
    // the theme at creation) would keep the old color. Update it by hand on a live switch.
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val isNight = newConfig.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        val light = WindowInsetsController.APPEARANCE_LIGHT_CAPTION_BARS or
            WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
            WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
        window.insetsController?.setSystemBarsAppearance(if (isNight) 0 else light, light)
    }
}
