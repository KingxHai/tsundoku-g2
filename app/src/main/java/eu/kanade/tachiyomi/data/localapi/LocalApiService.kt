package eu.kanade.tachiyomi.data.localapi

import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import dev.zacsweers.metro.Inject
import eu.kanade.tachiyomi.BuildConfig
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.util.system.notificationBuilder
import logcat.LogPriority
import mihon.app.di.appGraph
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.core.common.util.system.logcat
import tachiyomi.i18n.novel.TDMR
import java.net.BindException

/**
 * Foreground service that keeps the local API's HTTP server running while the app is in the
 * background or the screen is off.
 */
class LocalApiService : Service() {

    @Inject private lateinit var controller: LocalApiController

    @Inject private lateinit var backend: LibraryLocalApiBackend

    private var server: LocalApiHttpServer? = null

    override fun onCreate() {
        super.onCreate()
        applicationContext.appGraph.inject(this)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val preferences = controller.preferences
        val host = if (preferences.allowLan.get()) "0.0.0.0" else "127.0.0.1"
        val port = preferences.portNumber()
        val running = server
        // Every start must call startForeground, even when the server is already up.
        if (running != null && running.isAlive && running.host == host && running.port == port) {
            startInForeground(stringResource(TDMR.strings.local_api_notification_running, "$host:$port"))
            return START_STICKY
        }
        startInForeground(stringResource(TDMR.strings.local_api_notification_starting))
        if (!preferences.enabled.get()) {
            // Restarted by the system after the feature was turned off.
            stopSelfNow()
            return START_NOT_STICKY
        }

        running?.stop()
        server = null
        val api = LocalApi(
            backend = backend,
            token = { preferences.token.get() },
            appName = BuildConfig.LOCAL_API_APP,
            appVersion = BuildConfig.VERSION_NAME,
        )
        try {
            server = LocalApiHttpServer(host, port, api, controller::recordRequest).also { it.startServer() }
            controller.setStatus(LocalApiController.Status.Running(host, port))
            startInForeground(stringResource(TDMR.strings.local_api_notification_running, "$host:$port"))
        } catch (e: Exception) {
            logcat(LogPriority.ERROR, e) { "Local API: could not listen on $host:$port" }
            val message = if (e is BindException) {
                stringResource(TDMR.strings.local_api_status_port_in_use, port)
            } else {
                e.message ?: e.javaClass.simpleName
            }
            controller.setStatus(LocalApiController.Status.Failed(message))
            stopSelfNow()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    override fun onDestroy() {
        server?.stop()
        server = null
        if (controller.status.value is LocalApiController.Status.Running) {
            controller.setStatus(LocalApiController.Status.Stopped)
        }
        super.onDestroy()
    }

    private fun stopSelfNow() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun startInForeground(text: String) {
        NotificationManagerCompat.from(this).createNotificationChannel(
            NotificationChannelCompat.Builder(CHANNEL_ID, NotificationManagerCompat.IMPORTANCE_LOW)
                .setName(stringResource(TDMR.strings.local_api_notification_channel))
                .setShowBadge(false)
                .build(),
        )
        val openApp = packageManager.getLaunchIntentForPackage(packageName)?.let {
            PendingIntent.getActivity(this, 0, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }
        val notification = notificationBuilder(CHANNEL_ID) {
            setSmallIcon(R.drawable.ic_mihon)
            setContentTitle(stringResource(TDMR.strings.local_api_title))
            setContentText(text)
            setOngoing(true)
            setOnlyAlertOnce(true)
            setShowWhen(false)
            setContentIntent(openApp)
        }.build()
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, type)
    }

    companion object {
        private const val CHANNEL_ID = "local_api_channel"
        private const val NOTIFICATION_ID = -1801
    }
}
