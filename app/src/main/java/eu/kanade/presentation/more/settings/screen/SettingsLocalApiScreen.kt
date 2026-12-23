package eu.kanade.presentation.more.settings.screen

import android.text.format.DateUtils
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import eu.kanade.presentation.more.settings.Preference
import eu.kanade.tachiyomi.data.localapi.LocalApi
import eu.kanade.tachiyomi.data.localapi.LocalApiController
import eu.kanade.tachiyomi.data.localapi.LocalApiPreferences
import eu.kanade.tachiyomi.util.system.copyToClipboard
import eu.kanade.tachiyomi.util.system.toast
import mihon.app.di.appGraph
import kotlinx.coroutines.delay
import tachiyomi.i18n.novel.TDMR
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.collectAsState as collectPreferenceAsState

object SettingsLocalApiScreen : SearchableSettings {

    @ReadOnlyComposable
    @Composable
    override fun getTitleRes() = TDMR.strings.local_api_title

    @Composable
    override fun getPreferences(): List<Preference> {
        val context = LocalContext.current
        val controller = remember { context.appGraph.localApiController }
        val preferences = controller.preferences
        val port by preferences.port.collectPreferenceAsState()
        val token by preferences.token.collectPreferenceAsState()
        val status by controller.status.collectAsState()
        val lastRequest by controller.lastRequest.collectAsState()

        // Ticks so "2 minutes ago" keeps up while the screen is open.
        var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
        LaunchedEffect(Unit) {
            while (true) {
                now = System.currentTimeMillis()
                delay(15_000)
            }
        }

        val portNumber = LocalApiPreferences.parsePort(port) ?: LocalApiPreferences.DEFAULT_PORT
        val statusText = when (val s = status) {
            LocalApiController.Status.Stopped -> stringResource(TDMR.strings.local_api_status_stopped)
            is LocalApiController.Status.Running ->
                stringResource(TDMR.strings.local_api_status_running, "${s.host}:${s.port}")
            is LocalApiController.Status.Failed -> stringResource(TDMR.strings.local_api_status_failed, s.message)
        }
        val lastRequestText = when (val r = lastRequest) {
            null -> stringResource(TDMR.strings.local_api_last_request_none)
            else -> {
                val ago = if (now - r.atMillis < DateUtils.MINUTE_IN_MILLIS) {
                    stringResource(TDMR.strings.local_api_last_request_just_now)
                } else {
                    DateUtils.getRelativeTimeSpanString(r.atMillis, now, DateUtils.MINUTE_IN_MILLIS).toString()
                }
                stringResource(TDMR.strings.local_api_last_request_value, ago, r.describe())
            }
        }

        return listOf(
            Preference.PreferenceGroup(
                title = stringResource(TDMR.strings.local_api_title),
                preferenceItems = listOf(
                    Preference.PreferenceItem.SwitchPreference(
                        preference = preferences.enabled,
                        title = stringResource(TDMR.strings.local_api_enabled),
                        subtitle = stringResource(TDMR.strings.local_api_enabled_summary),
                        onValueChanged = { newValue ->
                            if (newValue) preferences.ensureToken()
                            true
                        },
                    ),
                    Preference.PreferenceItem.TextPreference(
                        title = stringResource(TDMR.strings.local_api_status),
                        subtitle = statusText,
                    ),
                    Preference.PreferenceItem.TextPreference(
                        title = stringResource(TDMR.strings.local_api_last_request),
                        subtitle = lastRequestText,
                    ),
                    Preference.PreferenceItem.EditTextPreference(
                        preference = preferences.port,
                        title = stringResource(TDMR.strings.local_api_port),
                        onValueChanged = { newValue ->
                            val valid = LocalApiPreferences.parsePort(newValue) != null
                            if (!valid) context.toast(TDMR.strings.local_api_port_invalid)
                            valid
                        },
                    ),
                    Preference.PreferenceItem.SwitchPreference(
                        preference = preferences.allowLan,
                        title = stringResource(TDMR.strings.local_api_allow_lan),
                        subtitle = stringResource(TDMR.strings.local_api_allow_lan_summary),
                    ),
                    Preference.PreferenceItem.TextPreference(
                        title = stringResource(TDMR.strings.local_api_token),
                        subtitle = token.takeIf { it.isNotEmpty() }
                            ?.let { stringResource(TDMR.strings.local_api_token_copy, it) },
                        // upstream dropped `enabled` from TextPreference: no click handler while there is no token
                        onClick = if (token.isEmpty()) null else {
                            { context.copyToClipboard(context.getString(android.R.string.copy), preferences.token.get()) }
                        },
                    ),
                    Preference.PreferenceItem.TextPreference(
                        title = stringResource(TDMR.strings.local_api_token_regenerate),
                        subtitle = stringResource(TDMR.strings.local_api_token_regenerate_summary),
                        onClick = {
                            preferences.regenerateToken()
                            context.toast(TDMR.strings.local_api_token_regenerated)
                        },
                    ),
                    Preference.PreferenceItem.InfoPreference(
                        stringResource(
                            TDMR.strings.local_api_info,
                            "http://127.0.0.1:$portNumber${LocalApi.BASE_PATH}",
                        ),
                    ),
                ),
            ),
        )
    }
}
