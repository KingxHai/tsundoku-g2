package eu.kanade.tachiyomi.data.localapi

import fi.iki.elonen.NanoHTTPD
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import java.io.ByteArrayInputStream

/**
 * Thin NanoHTTPD adapter around [LocalApi]. Every connection gets its own thread from NanoHTTPD; the
 * API call runs blocking on it, on the IO dispatcher.
 */
class LocalApiHttpServer(
    val host: String,
    val port: Int,
    private val api: LocalApi,
    private val onRequest: (LocalApiRequestInfo) -> Unit = {},
) : NanoHTTPD(host, port) {

    /** Starts listening; throws (e.g. [java.net.BindException]) when the port cannot be bound. */
    fun startServer() {
        start(SOCKET_READ_TIMEOUT_MS, true)
    }

    override fun serve(session: IHTTPSession): Response {
        val method = session.method?.name ?: "GET"
        val body = if (session.method == Method.PUT || session.method == Method.POST) readBody(session) else null
        val result = if (body == null && session.method == Method.PUT) {
            LocalApiResponse(413, LocalApi.json.encodeToString(LocalApiError("too_large", "Body too large")))
        } else {
            runBlocking(Dispatchers.IO) {
                api.handle(method, session.uri.orEmpty(), session.headers["authorization"], body)
            }
        }
        if (session.method != Method.OPTIONS) {
            onRequest(
                LocalApiRequestInfo.of(
                    method = method,
                    uri = session.uri.orEmpty(),
                    status = result.status,
                    remoteAddress = session.remoteIpAddress,
                ),
            )
        }
        val bytes = result.body.toByteArray(Charsets.UTF_8)
        val response = newFixedLengthResponse(
            status(result.status),
            result.contentType,
            ByteArrayInputStream(bytes),
            bytes.size.toLong(),
        )
        result.headers.forEach { (name, value) -> response.addHeader(name, value) }
        return response
    }

    /** The request body, or null when it is larger than [MAX_BODY_BYTES]. */
    private fun readBody(session: IHTTPSession): String? {
        val length = session.headers["content-length"]?.toIntOrNull() ?: return ""
        if (length <= 0) return ""
        if (length > MAX_BODY_BYTES) return null
        val buffer = ByteArray(length)
        var read = 0
        val input = session.inputStream
        while (read < length) {
            val n = input.read(buffer, read, length - read)
            if (n < 0) break
            read += n
        }
        return String(buffer, 0, read, Charsets.UTF_8)
    }

    private fun status(code: Int): Response.IStatus =
        Response.Status.lookup(code) ?: object : Response.IStatus {
            override fun getDescription(): String = "$code ${REASONS[code] ?: "Error"}"
            override fun getRequestStatus(): Int = code
        }

    companion object {
        private const val SOCKET_READ_TIMEOUT_MS = 30_000
        private const val MAX_BODY_BYTES = 64 * 1024
        private val REASONS = mapOf(413 to "Payload Too Large", 502 to "Bad Gateway", 504 to "Gateway Timeout")
    }
}
