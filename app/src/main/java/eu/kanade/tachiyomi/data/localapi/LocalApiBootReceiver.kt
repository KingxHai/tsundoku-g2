package eu.kanade.tachiyomi.data.localapi

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dev.zacsweers.metro.Inject
import mihon.app.di.appGraph

/** Starts the local API after a reboot or an app update, when it is enabled. */
class LocalApiBootReceiver : BroadcastReceiver() {

    @Inject private lateinit var controller: LocalApiController

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED -> {
                context.appGraph.inject(this)
                if (controller.preferences.enabled.get()) controller.start(context)
            }
        }
    }
}
