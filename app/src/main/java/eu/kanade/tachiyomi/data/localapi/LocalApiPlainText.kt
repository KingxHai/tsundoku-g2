package eu.kanade.tachiyomi.data.localapi

import eu.kanade.tachiyomi.ui.reader.viewer.text.shared.HtmlUtils
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import org.jsoup.select.NodeTraversor
import org.jsoup.select.NodeVisitor

/**
 * Turns chapter content into the plain text the local API serves: markup stripped, entities decoded,
 * images and other media dropped, one paragraph per line of text, paragraphs separated by one blank
 * line, no leading or trailing whitespace.
 */
object LocalApiPlainText {

    /**
     * [raw] is chapter content as a source or a download returns it: HTML, Markdown or plain text.
     * It is detected the same way the novel reader does it, from [chapterUrl] and the content.
     */
    fun fromChapterContent(raw: String, chapterUrl: String?): String =
        fromHtml(HtmlUtils.normalizeContentForHtml(raw, chapterUrl))

    fun fromHtml(html: String): String {
        val body = Jsoup.parse(html).body()
        body.select(DROPPED_TAGS).remove()

        val out = StringBuilder()
        NodeTraversor.traverse(
            object : NodeVisitor {
                override fun head(node: Node, depth: Int) {
                    when (node) {
                        is TextNode -> {
                            val text = node.wholeText
                            out.append(if (node.isInPre()) text else text.replace('\n', ' '))
                        }
                        is Element -> if (node.normalName() in BLOCK_TAGS) out.append('\n')
                    }
                }

                override fun tail(node: Node, depth: Int) {
                    if (node is Element && node.normalName() in BLOCK_TAGS) out.append('\n')
                }
            },
            body,
        )
        return joinParagraphs(out)
    }

    /** One paragraph per non-blank line, whitespace inside a line collapsed. */
    internal fun joinParagraphs(text: CharSequence): String =
        text.lineSequence()
            .map { line -> line.replace(INVISIBLE, "").replace(SPACES, " ").trim() }
            .filter { it.isNotEmpty() }
            .joinToString("\n\n")

    private fun TextNode.isInPre(): Boolean {
        var parent = parentNode()
        while (parent is Element) {
            if (parent.normalName() == "pre" || parent.normalName() == "textarea") return true
            parent = parent.parentNode()
        }
        return false
    }

    private const val DROPPED_TAGS =
        "script, style, noscript, template, head, title, img, image, picture, svg, video, audio, source, " +
            "track, iframe, object, embed, canvas, map, button, input, select, textarea, form, rt, rp"

    private val BLOCK_TAGS = setOf(
        "address", "article", "aside", "blockquote", "br", "center", "dd", "details", "dialog", "div", "dl",
        "dt", "fieldset", "figcaption", "figure", "footer", "h1", "h2", "h3", "h4", "h5", "h6", "header", "hr",
        "li", "main", "nav", "ol", "p", "pre", "section", "summary", "table", "tbody", "td", "tfoot", "th",
        "thead", "tr", "ul", "body",
    )

    private val SPACES = Regex("[\\s\\u00A0\\u2000-\\u200A\\u202F\\u205F\\u3000]+")
    private val INVISIBLE = Regex("[\\u200B\\uFEFF\\u00AD]")
}
