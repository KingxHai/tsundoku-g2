package eu.kanade.tachiyomi.data.localapi

import kotlinx.serialization.Serializable

@Serializable
data class LocalApiPing(
    val app: String,
    val appVersion: String,
    val apiVersion: Int,
)

@Serializable
data class LocalApiLibrary(
    val novels: List<LocalApiNovel>,
    /** User categories that contain at least one novel, in the library's order. */
    val categories: List<String> = emptyList(),
)

@Serializable
data class LocalApiNovel(
    val id: Long,
    val title: String,
    val author: String,
    val source: String,
    val totalChapters: Long,
    val unreadChapters: Long,
    val lastReadAt: Long,
    /** Names of the user categories this novel is in; empty when uncategorized. */
    val categories: List<String> = emptyList(),
)

@Serializable
data class LocalApiChapterList(
    val novelId: Long,
    val title: String,
    val chapters: List<LocalApiChapter>,
)

@Serializable
data class LocalApiChapter(
    val id: Long,
    val name: String,
    val number: Double,
    val read: Boolean,
    val progress: Double,
    val downloaded: Boolean,
)

@Serializable
data class LocalApiContinue(
    val chapterId: Long,
)

@Serializable
data class LocalApiChapterText(
    val id: Long,
    val novelId: Long,
    val novelTitle: String,
    val name: String,
    val text: String,
    val progress: Double,
    val read: Boolean,
    val prevId: Long?,
    val nextId: Long?,
)

@Serializable
data class LocalApiProgressUpdate(
    val progress: Double,
    val read: Boolean = false,
)

@Serializable
data class LocalApiOk(
    val ok: Boolean = true,
)

@Serializable
data class LocalApiError(
    val error: String,
    val message: String,
)

/** A failure with the HTTP status and error code the API answers with. */
class LocalApiException(
    val status: Int,
    val code: String,
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)

/**
 * What the settings screen shows about the last request: when, which endpoint and how it ended. Never
 * the token, the query string or a body.
 */
data class LocalApiRequestInfo(
    val atMillis: Long,
    val method: String,
    /** Path below [LocalApi.BASE_PATH], without the query string, e.g. `/library`. */
    val path: String,
    val status: Int,
    /** The client's address when it is not this device, otherwise null. */
    val remoteAddress: String?,
) {
    /** E.g. `GET /library`, `PUT /chapters/12/progress · 401`, `GET /library · 192.168.1.20`. */
    fun describe(): String = buildString {
        append(method).append(' ').append(path)
        if (status >= 400) append(" · ").append(status)
        remoteAddress?.let { append(" · ").append(it) }
    }

    companion object {
        private val LOOPBACK = setOf("127.0.0.1", "::1", "0:0:0:0:0:0:0:1", "localhost")

        fun of(
            method: String,
            uri: String,
            status: Int,
            remoteAddress: String?,
            atMillis: Long = System.currentTimeMillis(),
        ): LocalApiRequestInfo {
            val path = uri.substringBefore('?').let {
                if (it.startsWith(LocalApi.BASE_PATH)) it.removePrefix(LocalApi.BASE_PATH) else it
            }.ifEmpty { "/" }.take(MAX_PATH_LENGTH)
            return LocalApiRequestInfo(
                atMillis = atMillis,
                method = method.uppercase().take(MAX_METHOD_LENGTH),
                path = path,
                status = status,
                remoteAddress = remoteAddress?.takeUnless { it.isBlank() || it in LOOPBACK },
            )
        }

        private const val MAX_PATH_LENGTH = 80
        private const val MAX_METHOD_LENGTH = 10
    }
}
