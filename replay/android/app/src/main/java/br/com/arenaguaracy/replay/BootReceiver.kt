package br.com.arenaguaracy.replay

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Liga o Arena Replay sozinho quando a TV Box é ligada, ou quando a placa USB é conectada. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action in ACTIONS) ReplayService.start(context)
    }

    private companion object {
        val ACTIONS = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            "android.hardware.usb.action.USB_DEVICE_ATTACHED",
        )
    }
}
