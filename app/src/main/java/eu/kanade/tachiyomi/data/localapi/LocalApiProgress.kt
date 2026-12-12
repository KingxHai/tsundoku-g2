package eu.kanade.tachiyomi.data.localapi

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
 */
object LocalApiProgress {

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
