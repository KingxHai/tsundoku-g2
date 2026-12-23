package eu.kanade.tachiyomi.data.localapi

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import logcat.LogPriority
import mihon.core.metro.AppCoroutineScope
import tachiyomi.core.common.util.system.logcat

/**
 * Starts and stops [LocalApiService] to follow the settings, and holds the server status the settings
 * screen shows.
 */
@Inject
@SingleIn(AppScope::class)
class LocalApiController(
    private val context: Context,
    val preferences: LocalApiPreferences,
    @AppCoroutineScope private val scope: CoroutineScope,
) {

    sealed interface Status {
        data object Stopped : Status
        data class Running(val host: String, val port: Int) : Status
        data class Failed(val message: String) : Status
    }

    private val mutableStatus = MutableStateFlow<Status>(Status.Stopped)
    val status: StateFlow<Status> = mutableStatus.asStateFlow()

    internal fun setStatus(status: Status) {
        mutableStatus.value = status
    }

    private val mutableLastRequest = MutableStateFlow<LocalApiRequestInfo?>(null)

    /** The last request the server answered since the app process started; kept in memory only. */
    val lastRequest: StateFlow<LocalApiRequestInfo?> = mutableLastRequest.asStateFlow()

    internal fun recordRequest(request: LocalApiRequestInfo) {
        mutableLastRequest.value = request
    }

    /** Called once from the application's main process: (re)starts the service whenever the settings change. */
    fun init() {
        val appContext = context.applicationContext
        combine(
            preferences.enabled.changes(),
            preferences.port.changes(),
            preferences.allowLan.changes(),
        ) { enabled, port, allowLan -> Triple(enabled, port, allowLan) }
            .distinctUntilChanged()
            .onEach { (enabled) -> if (enabled) start(appContext) else stop(appContext) }
            .launchIn(scope)

        // A start refused while the app was in the background is retried once the app is visible.
        ProcessLifecycleOwner.get().lifecycle.addObserver(
            object : DefaultLifecycleObserver {
                override fun onStart(owner: LifecycleOwner) {
                    if (preferences.enabled.get() && status.value !is Status.Running) start(appContext)
                }
            },
        )
    }

    fun start(context: Context = this.context) {
        preferences.ensureToken()
        try {
            ContextCompat.startForegroundService(context, Intent(context, LocalApiService::class.java))
        } catch (e: Exception) {
            // Android refuses to start a foreground service while the app is in the background (for
            // example when the process was started for a background job). It starts on the next launch.
            logcat(LogPriority.WARN, e) { "Local API: could not start the service" }
            setStatus(Status.Failed(e.message ?: e.javaClass.simpleName))
        }
    }

    fun stop(context: Context = this.context) {
        context.stopService(Intent(context, LocalApiService::class.java))
        setStatus(Status.Stopped)
    }
}
