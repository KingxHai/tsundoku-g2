package eu.kanade.tachiyomi.data.localapi

import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat
import java.security.MessageDigest

/** What the local API reads and changes; implemented on top of the app's interactors. */
interface LocalApiBackend {
    suspend fun library(): LocalApiLibrary
    suspend fun chapters(novelId: Long): LocalApiChapterList
    suspend fun continueChapter(novelId: Long): LocalApiContinue
    suspend fun chapterText(chapterId: Long): LocalApiChapterText
    suspend fun setProgress(chapterId: Long, update: LocalApiProgressUpdate)
}

data class LocalApiResponse(
    val status: Int,
    val body: String,
    val headers: Map<String, String> = LocalApi.CORS_HEADERS,
) {
    val contentType: String? get() = if (body.isEmpty()) null else LocalApi.JSON_CONTENT_TYPE
}

/**
 * Routing, auth and CORS of the local API, independent of the HTTP server so it can be tested without
 * sockets or Android. Paths are under [BASE_PATH]; see `docs` of the companion app for the contract.
 */
class LocalApi(
    private val backend: LocalApiBackend,
    private val token: () -> String,
    private val appName: String,
    private val appVersion: String,
) {

    suspend fun handle(method: String, path: String, authorization: String?, body: String?): LocalApiResponse {
        if (method.equals("OPTIONS", ignoreCase = true)) return LocalApiResponse(204, "")
        if (!isAuthorized(authorization)) {
            return error(401, "unauthorized", "Missing or wrong bearer token")
        }
        return try {
            route(method.uppercase(), path.substringBefore('?').trimEnd('/'), body)
        } catch (e: LocalApiException) {
            error(e.status, e.code, e.message.orEmpty())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logcat(LogPriority.ERROR, e) { "Local API: $method $path failed" }
            error(500, "internal_error", e.message ?: e.javaClass.simpleName)
        }
    }

    private suspend fun route(method: String, path: String, body: String?): LocalApiResponse {
        if (!path.startsWith(BASE_PATH)) return notFound()
        val segments = path.removePrefix(BASE_PATH).split('/').filter { it.isNotEmpty() }

        return when {
            segments == listOf("ping") -> get(method) { ok(LocalApiPing(appName, appVersion, API_VERSION)) }
            segments == listOf("library") -> get(method) { ok(backend.library()) }
            segments.size == 3 && segments[0] == "novels" && segments[2] == "chapters" ->
                get(method) { ok(backend.chapters(segments[1].toId())) }
            segments.size == 3 && segments[0] == "novels" && segments[2] == "continue" ->
                get(method) { ok(backend.continueChapter(segments[1].toId())) }
            segments.size == 3 && segments[0] == "chapters" && segments[2] == "text" ->
                get(method) { ok(backend.chapterText(segments[1].toId())) }
            segments.size == 3 && segments[0] == "chapters" && segments[2] == "progress" -> {
                if (method != "PUT") return methodNotAllowed()
                val chapterId = segments[1].toId()
                backend.setProgress(chapterId, parseProgress(body))
                ok(LocalApiOk())
            }
            else -> notFound()
        }
    }

    private inline fun get(method: String, block: () -> LocalApiResponse): LocalApiResponse =
        if (method == "GET") block() else methodNotAllowed()

    private fun parseProgress(body: String?): LocalApiProgressUpdate {
        if (body.isNullOrBlank()) throw LocalApiException(400, "bad_request", "Body is required")
        val update = try {
            json.decodeFromString<LocalApiProgressUpdate>(body)
        } catch (e: SerializationException) {
            throw LocalApiException(400, "bad_request", "Expected {\"progress\":0..1,\"read\":bool}", e)
        } catch (e: IllegalArgumentException) {
            throw LocalApiException(400, "bad_request", "Expected {\"progress\":0..1,\"read\":bool}", e)
        }
        if (update.progress.isNaN() || update.progress < 0.0 || update.progress > 1.0) {
            throw LocalApiException(400, "bad_request", "progress must be between 0 and 1")
        }
        return update
    }

    private fun isAuthorized(header: String?): Boolean {
        val expected = token()
        if (expected.isEmpty() || header == null) return false
        val given = header.trim()
        if (!given.startsWith("Bearer ", ignoreCase = true)) return false
        return MessageDigest.isEqual(
            given.substring(7).trim().toByteArray(),
            expected.toByteArray(),
        )
    }

    private fun String.toId(): Long =
        toLongOrNull() ?: throw LocalApiException(400, "bad_request", "Invalid id: $this")

    private inline fun <reified T> ok(value: T) = LocalApiResponse(200, json.encodeToString(value))

    private fun notFound() = error(404, "not_found", "No such endpoint")

    private fun methodNotAllowed() = error(405, "method_not_allowed", "Method not allowed")

    private fun error(status: Int, code: String, message: String) =
        LocalApiResponse(status, json.encodeToString(LocalApiError(code, message)))

    companion object {
        const val BASE_PATH = "/api/v1"
        const val API_VERSION = 1
        const val JSON_CONTENT_TYPE = "application/json; charset=utf-8"

        val CORS_HEADERS = mapOf(
            "Access-Control-Allow-Origin" to "*",
            "Access-Control-Allow-Headers" to "Authorization, Content-Type",
            "Access-Control-Allow-Methods" to "GET, PUT, OPTIONS",
            "Access-Control-Allow-Private-Network" to "true",
        )

        internal val json = Json {
            encodeDefaults = true
            explicitNulls = true
            ignoreUnknownKeys = true
        }
    }
}
