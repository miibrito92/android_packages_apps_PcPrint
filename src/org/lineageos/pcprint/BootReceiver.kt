package org.lineageos.pcprint

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Starts the app's process when the user's session starts: PrintApplication then opens the USB bridges,
 * so apps that print to 127.0.0.1:<port> themselves (receipt printers in a point of sale app) find the
 * printer without the print dialog or this app's window having been opened first.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = Unit
}
