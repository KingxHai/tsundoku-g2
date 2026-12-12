package eu.kanade.tachiyomi.data.localapi

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Starts the local API after a reboot or an app update, when it is enabled. */
class LocalApiBootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED -> {
                if (LocalApiController.preferences.enabled.get()) LocalApiController.start(context)
            }
        }
    }
}
