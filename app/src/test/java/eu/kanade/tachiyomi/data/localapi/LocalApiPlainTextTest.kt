package eu.kanade.tachiyomi.data.localapi

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class LocalApiPlainTextTest {

    @Test
    fun `paragraphs are separated by one blank line`() {
        LocalApiPlainText.fromHtml("<p>First paragraph.</p>\n<p>Second paragraph.</p>") shouldBe
            "First paragraph.\n\nSecond paragraph."
    }

    @Test
    fun `entities are decoded and whitespace collapsed`() {
        LocalApiPlainText.fromHtml("<p>  Tom &amp; Jerry&nbsp;&nbsp;said\n &ldquo;hi&rdquo; &#8212; ok  </p>") shouldBe
            "Tom & Jerry said “hi” — ok"
    }

    @Test
    fun `images, scripts and styles are dropped`() {
        val html = """
            <html><head><title>T</title><style>p{color:red}</style></head><body>
            <p>Before<img src="a.jpg" alt="picture"></p>
            <script>alert(1)</script>
            <figure><img src="b.png"><figcaption>Caption</figcaption></figure>
            <p>After</p>
            </body></html>
        """.trimIndent()
        LocalApiPlainText.fromHtml(html) shouldBe "Before\n\nCaption\n\nAfter"
    }

    @Test
    fun `line breaks and nested blocks split paragraphs without empty ones`() {
        val html = "<div><div>One<br>Two<br><br><br>Three</div><p>&nbsp;</p><p><span>Four</span> <b>five</b></p></div>"
        LocalApiPlainText.fromHtml(html) shouldBe "One\n\nTwo\n\nThree\n\nFour five"
    }

    @Test
    fun `inline markup does not split words`() {
        LocalApiPlainText.fromHtml("<p>He<i>llo</i> <em>wor</em>ld</p>") shouldBe "Hello world"
    }

    @Test
    fun `zero width characters are removed`() {
        LocalApiPlainText.fromHtml("<p>a​b﻿</p><p>​</p>") shouldBe "ab"
    }

    @Test
    fun `plain text chapters keep one paragraph per line`() {
        val raw = "\r\nFirst line.\r\n\r\nSecond line &amp; more.\nThird   line.\n\n"
        LocalApiPlainText.fromChapterContent(raw, "chapter-1.txt") shouldBe
            "First line.\n\nSecond line & more.\n\nThird line."
    }

    @Test
    fun `plain text without markup is detected from the content`() {
        LocalApiPlainText.fromChapterContent("Line one\nLine two", "https://example.org/novel/1") shouldBe
            "Line one\n\nLine two"
    }

    @Test
    fun `markdown chapters are rendered then stripped`() {
        LocalApiPlainText.fromChapterContent("# Title\n\nSome *bold* text.\n\n- item", "chapter.md") shouldBe
            "Title\n\nSome bold text.\n\nitem"
    }

    @Test
    fun `html chapters go through unchanged markup detection`() {
        LocalApiPlainText.fromChapterContent("<p>A &lt;tag&gt; in text</p>", "https://example.org/c/2") shouldBe
            "A <tag> in text"
    }

    @Test
    fun `empty content gives empty text`() {
        LocalApiPlainText.fromHtml("<p> </p><br>") shouldBe ""
    }
}
