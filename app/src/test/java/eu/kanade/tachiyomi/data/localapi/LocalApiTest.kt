package eu.kanade.tachiyomi.data.localapi

import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.jupiter.api.Test

class LocalApiTest {

    private val backend = FakeBackend()
    private val api = LocalApi(backend, token = { TOKEN }, appName = "tsundoku", appVersion = "1.2.3")

    private suspend fun call(
        method: String,
        path: String,
        auth: String? = "Bearer $TOKEN",
        body: String? = null,
    ) = api.handle(method, path, auth, body)

    private fun LocalApiResponse.json() = Json.parseToJsonElement(body).jsonObject

    @Test
    fun `ping answers with app and api version`() = runTest {
        val res = call("GET", "/api/v1/ping")
        res.status shouldBe 200
        res.body shouldBe """{"app":"tsundoku","appVersion":"1.2.3","apiVersion":1}"""
        res.contentType shouldBe "application/json; charset=utf-8"
    }

    @Test
    fun `missing or wrong token is unauthorized`() = runTest {
        for (auth in listOf(null, "", "Bearer nope", TOKEN, "Basic $TOKEN", "Bearer ${TOKEN}x")) {
            val res = call("GET", "/api/v1/library", auth = auth)
            res.status shouldBe 401
            res.json()["error"]!!.jsonPrimitive.content shouldBe "unauthorized"
        }
    }

    @Test
    fun `empty configured token never authorizes`() = runTest {
        val open = LocalApi(backend, token = { "" }, appName = "a", appVersion = "b")
        open.handle("GET", "/api/v1/ping", "Bearer ", null).status shouldBe 401
    }

    @Test
    fun `options needs no token and carries cors headers`() = runTest {
        val res = call("OPTIONS", "/api/v1/chapters/5/progress", auth = null)
        res.status shouldBe 204
        res.body shouldBe ""
        res.contentType shouldBe null
        res.headers["Access-Control-Allow-Origin"] shouldBe "*"
        res.headers["Access-Control-Allow-Headers"] shouldBe "Authorization, Content-Type"
        res.headers["Access-Control-Allow-Methods"] shouldBe "GET, PUT, OPTIONS"
        res.headers["Access-Control-Allow-Private-Network"] shouldBe "true"
    }

    @Test
    fun `errors carry cors headers too`() = runTest {
        call("GET", "/api/v1/library", auth = null).headers shouldBe LocalApi.CORS_HEADERS
        call("GET", "/nope").headers shouldBe LocalApi.CORS_HEADERS
    }

    @Test
    fun `routes reach the backend`() = runTest {
        call("GET", "/api/v1/library").json()["novels"].toString() shouldContain "\"id\":12"
        call("GET", "/api/v1/novels/12/chapters").json()["novelId"]!!.jsonPrimitive.long shouldBe 12
        call("GET", "/api/v1/novels/12/continue").body shouldBe """{"chapterId":9002}"""
        val text = call("GET", "/api/v1/chapters/9002/text").json()
        text["text"]!!.jsonPrimitive.content shouldBe "A.\n\nB."
        text["prevId"]!!.jsonPrimitive.long shouldBe 9001
        text["nextId"] shouldBe JsonNull
    }

    @Test
    fun `query strings and trailing slashes are ignored`() = runTest {
        call("GET", "/api/v1/ping/?x=1").status shouldBe 200
    }

    @Test
    fun `progress is parsed and passed on`() = runTest {
        val res = call("PUT", "/api/v1/chapters/9002/progress", body = """{"progress":0.62,"read":false}""")
        res.status shouldBe 200
        res.body shouldBe """{"ok":true}"""
        backend.lastProgress shouldBe (9002L to LocalApiProgressUpdate(0.62, false))
    }

    @Test
    fun `read defaults to false and unknown keys are ignored`() = runTest {
        call("PUT", "/api/v1/chapters/7/progress", body = """{"progress":1,"extra":"x"}""").status shouldBe 200
        backend.lastProgress shouldBe (7L to LocalApiProgressUpdate(1.0, false))
    }

    @Test
    fun `bad progress bodies are rejected`() = runTest {
        for (body in listOf(
            null,
            "",
            "nope",
            "{}",
            """{"progress":"a"}""",
            """{"progress":1.2}""",
            """{"progress":-0.1}""",
        )) {
            val res = call("PUT", "/api/v1/chapters/7/progress", body = body)
            res.status shouldBe 400
            res.json()["error"]!!.jsonPrimitive.content shouldBe "bad_request"
        }
        backend.lastProgress shouldBe null
    }

    @Test
    fun `unknown paths, bad ids and wrong methods`() = runTest {
        call("GET", "/api/v1/nope").status shouldBe 404
        call("GET", "/api/v2/ping").status shouldBe 404
        call("GET", "/api/v1/novels/abc/chapters").status shouldBe 400
        call("PUT", "/api/v1/library").status shouldBe 405
        call("GET", "/api/v1/chapters/1/progress").status shouldBe 405
    }

    @Test
    fun `backend errors map to their status`() = runTest {
        val res = call("GET", "/api/v1/novels/404/continue")
        res.status shouldBe 404
        res.json()["error"]!!.jsonPrimitive.content shouldBe "nothing_to_read"
        call("GET", "/api/v1/chapters/502/text").status shouldBe 502
        val crash = call("GET", "/api/v1/novels/500/chapters")
        crash.status shouldBe 500
        crash.json()["message"]!!.jsonPrimitive.content shouldBe "boom"
    }

    @Test
    fun `library lists categories per novel and overall`() = runTest {
        val body = call("GET", "/api/v1/library").json()
        body["categories"].toString() shouldBe "[\"Reading\"]"
        body["novels"].toString() shouldContain "\"categories\":[\"Reading\"]"
    }

    @Test
    fun `progress fraction is encoded as a number`() = runTest {
        call("GET", "/api/v1/novels/12/chapters").json()["chapters"].toString() shouldContain "\"progress\":0.5"
        call("GET", "/api/v1/chapters/9002/text").json()["progress"]!!.jsonPrimitive.double shouldBe 0.37
    }

    private class FakeBackend : LocalApiBackend {
        var lastProgress: Pair<Long, LocalApiProgressUpdate>? = null

        override suspend fun library() = LocalApiLibrary(
            listOf(LocalApiNovel(12, "Novel", "Author", "Source", 340, 12, 1765500000000, listOf("Reading"))),
            listOf("Reading"),
        )

        override suspend fun chapters(novelId: Long): LocalApiChapterList {
            if (novelId == 500L) error("boom")
            return LocalApiChapterList(
                novelId,
                "Novel",
                listOf(LocalApiChapter(9001, "Chapter 1", 1.0, read = false, progress = 0.5, downloaded = true)),
            )
        }

        override suspend fun continueChapter(novelId: Long): LocalApiContinue {
            if (novelId == 404L) throw LocalApiException(404, "nothing_to_read", "Every chapter is read")
            return LocalApiContinue(9002)
        }

        override suspend fun chapterText(chapterId: Long): LocalApiChapterText {
            if (chapterId == 502L) throw LocalApiException(502, "source_error", "down")
            return LocalApiChapterText(chapterId, 12, "Novel", "Chapter 2", "A.\n\nB.", 0.37, false, 9001, null)
        }

        override suspend fun setProgress(chapterId: Long, update: LocalApiProgressUpdate) {
            lastProgress = chapterId to update
        }
    }

    companion object {
        private const val TOKEN = "s3cret-token"
    }
}
