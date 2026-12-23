package eu.kanade.tachiyomi.data.localapi

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import tachiyomi.domain.chapter.model.Chapter
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import kotlin.math.roundToInt

/**
 * Converts between the novel reader's stored chapter position and the API's progress fraction.
 *
 * What the app stores: for novel chapters, `chapters.last_page_read` holds a whole percent, 0..100.
 * Both novel viewers (TextView and WebView) write it through `ReaderViewModel.saveNovelProgress` as
 * `round(scrollY / (contentHeight - viewportHeight) * 100)`, snapping ratios >= 0.99 to 100
 * (`NovelProgress.snapProgress` / `progressToPercent`), and restore it by scrolling to the same ratio.
 * TTS saves `chunkIndex / chunkCount` as a percent into the same field. Separately the `read` flag is
 * set once the percent reaches the "mark as read" threshold (default 95).
 *
 * What the API uses: the fraction 0..1 of the chapter's plain text, by characters, that has been read.
 *
 * Mapping: percent = round(fraction * 100), fraction = percent / 100. This treats the character
 * fraction and the scroll ratio as the same thing, which holds as long as text is spread evenly over the
 * rendered height. Images, headings, very short chapters and differing font settings make it approximate
 * (within a few percent for normal prose); the 1% granularity adds at most half a percent. A read chapter
 * whose stored percent is 0 (for example marked read from the chapter list) reports 1.0.
 *
 * Exact position: the percent alone loses up to half a percent per sync, which on a long chapter is a
 * good part of a screen. So a position written through the API is also kept as the exact fraction, in
 * the API's own preferences per chapter ([LocalApiPreferences.exactPosition]), under [MEMO_KEY] together
 * with the percent it was saved as: `{"localapi":{"progress":0.4273,"pct":43}}`. (It used to live in the
 * chapter's `memo`; upstream made that source-owned in r8351.) The exact value only counts while `last_page_read` still equals that percent; once the
 * in-app reader saves a different percent, the stored percent is used again ([fraction]). The novel
 * readers restore from the exact value under the same rule ([exactRatio]).
 */
object LocalApiProgress {

    /** Key of the exact position in a chapter's memo. */
    const val MEMO_KEY = "localapi"
    private const val PROGRESS = "progress"
    private const val PERCENT = "pct"

    /**
     * The API's fraction for a chapter: the exact fraction from [memo] while [lastPageRead] still equals
     * the percent it was saved with, otherwise [toFraction] of the stored percent.
     */
    fun fraction(lastPageRead: Long, read: Boolean, memo: JsonObject): Double {
        if (read && lastPageRead <= 0L) return 1.0
        return exactFraction(memo, lastPageRead) ?: toFraction(lastPageRead, read)
    }

    /** The exact fraction kept in [memo], or null when there is none or [lastPageRead] has moved since. */
    fun exactFraction(memo: JsonObject, lastPageRead: Long): Double? {
        val entry = memo[MEMO_KEY] as? JsonObject ?: return null
        val percent = (entry[PERCENT] as? JsonPrimitive)?.longOrNull ?: return null
        val progress = (entry[PROGRESS] as? JsonPrimitive)?.doubleOrNull ?: return null
        if (percent != lastPageRead || progress.isNaN() || progress !in 0.0..1.0) return null
        // Written by hand or by an older version: only trust it when it agrees with its own percent.
        if (toPercent(progress).toLong() != percent) return null
        return progress
    }

    /** [memo] with the exact [fraction] (and the percent it is stored as) set, other keys kept. */
    fun withExact(memo: JsonObject, fraction: Double): JsonObject {
        val value = fraction.coerceIn(0.0, 1.0)
        val entry = buildJsonObject {
            put(PROGRESS, value)
            put(PERCENT, toPercent(value))
        }
        return JsonObject(memo + (MEMO_KEY to entry))
    }

    /**
     * The memo a source just sent, with the exact position carried over from the stored [dbMemo]. Sources
     * own the rest of the memo and know nothing about this key; without this every library update would
     * see a changed memo and drop the position.
     */
    fun keepExact(dbMemo: JsonObject, sourceMemo: JsonObject): JsonObject {
        val entry = dbMemo[MEMO_KEY] ?: return sourceMemo
        if (sourceMemo[MEMO_KEY] == entry) return sourceMemo
        return JsonObject(sourceMemo + (MEMO_KEY to entry))
    }

    /** The stored exact position of a chapter as a JSON object (empty when none or unreadable). */
    fun stored(preferences: LocalApiPreferences, chapterId: Long): JsonObject = parse(preferences.exactPosition(chapterId).get())

    fun parse(text: String): JsonObject =
        if (text.isBlank()) JsonObject(emptyMap()) else runCatching { Json.parseToJsonElement(text) as? JsonObject }.getOrNull() ?: JsonObject(emptyMap())

    /** For the novel readers: the scroll ratio to restore [chapter] to, when an exact one is valid. */
    fun exactRatio(chapter: Chapter): Float? = runCatching {
        exactFraction(stored(LocalApiPreferences(Injekt.get()), chapter.id), chapter.lastPageRead.toLong())?.toFloat()
    }.getOrNull()

    /** The stored percent ([lastPageRead]) as the API's fraction. */
    fun toFraction(lastPageRead: Long, read: Boolean): Double {
        val percent = lastPageRead.coerceIn(0, 100)
        if (read && percent == 0L) return 1.0
        return percent / 100.0
    }

    /** The API's [fraction] as the percent the reader stores in `last_page_read`. */
    fun toPercent(fraction: Double): Int {
        require(!fraction.isNaN()) { "progress is not a number" }
        return (fraction.coerceIn(0.0, 1.0) * 100).roundToInt()
    }
}
