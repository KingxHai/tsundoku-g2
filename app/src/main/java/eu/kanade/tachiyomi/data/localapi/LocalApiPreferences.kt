package eu.kanade.tachiyomi.data.localapi

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import java.security.SecureRandom
import kotlin.io.encoding.Base64

/**
 * Settings of the local API: an HTTP server on the phone that lets a companion app on the same device
 * read the novel library and sync reading progress.
 */
@Inject
@SingleIn(AppScope::class)
class LocalApiPreferences(
    private val preferenceStore: PreferenceStore,
) {

    val enabled: Preference<Boolean> = preferenceStore.getBoolean("local_api_enabled", false)

    /** Kept as text so the settings screen can edit it with a plain text field. */
    val port: Preference<String> = preferenceStore.getString("local_api_port", DEFAULT_PORT.toString())

    /** Off: the server only listens on 127.0.0.1. On: it listens on every interface. */
    val allowLan: Preference<Boolean> = preferenceStore.getBoolean("local_api_allow_lan", false)

    /** The bearer token. Private, so it never goes into a backup. */
    val token: Preference<String> = preferenceStore.getString(Preference.privateKey("local_api_token"), "")

    /**
     * The exact reading position the API last wrote for a chapter, as the small JSON object described in
     * [LocalApiProgress]. Kept here rather than in the chapter row, which upstream owns.
     */
    fun exactPosition(chapterId: Long): Preference<String> = preferenceStore.getString("local_api_exact_$chapterId", "")

    fun portNumber(): Int = parsePort(port.get()) ?: DEFAULT_PORT

    /** The token, creating one first if there is none yet. */
    fun ensureToken(): String = token.get().ifBlank { regenerateToken() }

    fun regenerateToken(): String = newToken().also(token::set)

    companion object {
        const val DEFAULT_PORT = 8765

        fun parsePort(value: String): Int? = value.trim().toIntOrNull()?.takeIf { it in 1024..65535 }

        fun newToken(): String {
            val bytes = ByteArray(24).also(SecureRandom()::nextBytes)
            return Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT).encode(bytes)
        }
    }
}
