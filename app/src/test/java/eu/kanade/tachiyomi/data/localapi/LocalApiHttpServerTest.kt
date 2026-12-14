package eu.kanade.tachiyomi.data.localapi

import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.net.BindException
import java.net.HttpURLConnection
import java.net.URI

class LocalApiHttpServerTest {

    private var received: LocalApiProgressUpdate? = null
    private val requests = java.util.concurrent.CopyOnWriteArrayList<LocalApiRequestInfo>()

    private val backend = object : LocalApiBackend {
        override suspend fun library() = LocalApiLibrary(
            listOf(LocalApiNovel(1, "Ünïcødé “title”", "", "Local", 2, 1, 0)),
        )
        override suspend fun chapters(novelId: Long) = throw LocalApiException(404, "not_found", "No such novel")
        override suspend fun continueChapter(novelId: Long) = LocalApiContinue(3)
        override suspend fun chapterText(chapterId: Long) = throw LocalApiException(502, "source_error", "down")
        override suspend fun setProgress(chapterId: Long, update: LocalApiProgressUpdate) {
            received = update
        }
    }

    private lateinit var server: LocalApiHttpServer
    private val base get() = "http://127.0.0.1:${server.listeningPort}/api/v1"

    @BeforeEach
    fun start() {
        server = LocalApiHttpServer("127.0.0.1", 0, LocalApi(backend, { TOKEN }, "tsundoku", "9.9"), requests::add)
        server.startServer()
    }

    @AfterEach
    fun stop() {
        server.stop()
    }

    private fun request(
        method: String,
        path: String,
        token: String? = TOKEN,
        body: String? = null,
        headers: Map<String, String> = emptyMap(),
    ): Triple<Int, String, HttpURLConnection> {
        val conn = URI("$base$path").toURL().openConnection() as HttpURLConnection
        conn.requestMethod = method
        token?.let { conn.setRequestProperty("Authorization", "Bearer $it") }
        headers.forEach(conn::setRequestProperty)
        if (body != null) {
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            conn.outputStream.use { it.write(body.toByteArray()) }
        }
        val status = conn.responseCode
        val text = (if (status >= 400) conn.errorStream else conn.inputStream)?.use { it.readBytes().decodeToString() }
        return Triple(status, text.orEmpty(), conn)
    }

    @Test
    fun `get returns utf-8 json with cors headers`() {
        val (status, body, conn) = request("GET", "/library")
        status shouldBe 200
        body shouldContain "Ünïcødé “title”"
        conn.getHeaderField("Content-Type") shouldBe "application/json; charset=utf-8"
        conn.getHeaderField("Access-Control-Allow-Origin") shouldBe "*"
        conn.getHeaderField("Access-Control-Allow-Private-Network") shouldBe "true"
    }

    @Test
    fun `preflight without token`() {
        val (status, _, conn) = request(
            "OPTIONS",
            "/chapters/3/progress",
            token = null,
            headers = mapOf(
                "Origin" to "https://example.org",
                "Access-Control-Request-Method" to "PUT",
                "Access-Control-Request-Private-Network" to "true",
            ),
        )
        status shouldBe 204
        conn.getHeaderField("Access-Control-Allow-Methods") shouldBe "GET, PUT, OPTIONS"
        conn.getHeaderField("Access-Control-Allow-Headers") shouldBe "Authorization, Content-Type"
    }

    @Test
    fun `put body reaches the backend`() {
        val (status, body) = request("PUT", "/chapters/3/progress", body = """{"progress":0.25,"read":true}""")
        status shouldBe 200
        body shouldBe """{"ok":true}"""
        received shouldBe LocalApiProgressUpdate(0.25, true)
    }

    @Test
    fun `error statuses including 502 come through`() {
        request("GET", "/ping", token = "wrong").first shouldBe 401
        request("GET", "/novels/1/chapters").first shouldBe 404
        val (status, body) = request("GET", "/chapters/1/text")
        status shouldBe 502
        body shouldBe """{"error":"source_error","message":"down"}"""
    }

    @Test
    fun `answered requests are reported without query or preflights`() {
        request("GET", "/library?token=secret")
        request("OPTIONS", "/library", token = null)
        request("PUT", "/chapters/3/progress", token = "wrong", body = "{}")
        requests.map { it.describe() } shouldBe listOf("GET /library", "PUT /chapters/3/progress · 401")
        requests.all { it.remoteAddress == null } shouldBe true
    }

    @Test
    fun `request info keeps remote clients and short paths`() {
        LocalApiRequestInfo.of("get", "/api/v1", 200, "192.168.1.20", atMillis = 5).let {
            it.path shouldBe "/"
            it.describe() shouldBe "GET / · 192.168.1.20"
        }
        LocalApiRequestInfo.of("GET", "/favicon.ico", 404, "::1").describe() shouldBe "GET /favicon.ico · 404"
    }

    @Test
    fun `binding a used port fails`() {
        val other = LocalApiHttpServer("127.0.0.1", server.listeningPort, LocalApi(backend, { TOKEN }, "a", "b"))
        assertThrows<BindException> { other.startServer() }
    }

    companion object {
        private const val TOKEN = "t0ken"
    }
}
