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
