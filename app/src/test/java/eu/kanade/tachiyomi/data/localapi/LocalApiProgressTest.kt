package eu.kanade.tachiyomi.data.localapi

import io.kotest.matchers.shouldBe
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import tachiyomi.core.common.preference.InMemoryPreferenceStore
import tachiyomi.domain.chapter.model.Chapter

class LocalApiProgressTest {

    @Test
    fun `stored percent becomes a fraction`() {
        LocalApiProgress.toFraction(0, read = false) shouldBe 0.0
        LocalApiProgress.toFraction(37, read = false) shouldBe 0.37
        LocalApiProgress.toFraction(100, read = true) shouldBe 1.0
    }

    @Test
    fun `read chapter without a position is complete`() {
        LocalApiProgress.toFraction(0, read = true) shouldBe 1.0
    }

    @Test
    fun `read chapter keeps its stored position`() {
        LocalApiProgress.toFraction(96, read = true) shouldBe 0.96
    }

    @Test
    fun `out of range stored values are clamped`() {
        LocalApiProgress.toFraction(250, read = false) shouldBe 1.0
        LocalApiProgress.toFraction(-3, read = false) shouldBe 0.0
    }

    @Test
    fun `fraction becomes the rounded percent`() {
        LocalApiProgress.toPercent(0.0) shouldBe 0
        LocalApiProgress.toPercent(0.62) shouldBe 62
        LocalApiProgress.toPercent(0.624) shouldBe 62
        LocalApiProgress.toPercent(0.625) shouldBe 63
        LocalApiProgress.toPercent(0.999) shouldBe 100
        LocalApiProgress.toPercent(1.0) shouldBe 100
        LocalApiProgress.toPercent(1.5) shouldBe 100
        LocalApiProgress.toPercent(-0.1) shouldBe 0
    }

    @Test
    fun `round trip from percent is exact`() {
        for (percent in 0L..100L) {
            LocalApiProgress.toPercent(LocalApiProgress.toFraction(percent, read = false)) shouldBe percent.toInt()
        }
    }

    @Test
    fun `nan is rejected`() {
        assertThrows<IllegalArgumentException> { LocalApiProgress.toPercent(Double.NaN) }
    }

    @Test
    fun `exact fraction is kept while the stored percent is unchanged`() {
        val memo = LocalApiProgress.withExact(JsonObject(emptyMap()), 0.4273)
        LocalApiProgress.fraction(43, read = false, memo = memo) shouldBe 0.4273
        LocalApiProgress.exactFraction(memo, 43) shouldBe 0.4273
    }

    @Test
    fun `stored percent wins once the reader moved`() {
        val memo = LocalApiProgress.withExact(JsonObject(emptyMap()), 0.4273)
        LocalApiProgress.fraction(44, read = false, memo = memo) shouldBe 0.44
        LocalApiProgress.fraction(12, read = false, memo = memo) shouldBe 0.12
        LocalApiProgress.exactFraction(memo, 44) shouldBe null
    }

    @Test
    fun `without an exact position the percent is used`() {
        LocalApiProgress.fraction(37, read = false, memo = JsonObject(emptyMap())) shouldBe 0.37
        LocalApiProgress.fraction(0, read = true, memo = JsonObject(emptyMap())) shouldBe 1.0
    }

    @Test
    fun `read chapter without a position stays complete even with a tiny exact value`() {
        val memo = LocalApiProgress.withExact(JsonObject(emptyMap()), 0.003)
        LocalApiProgress.fraction(0, read = true, memo = memo) shouldBe 1.0
        LocalApiProgress.fraction(0, read = false, memo = memo) shouldBe 0.003
    }

    @Test
    fun `exact position is stored with its percent`() {
        val memo = LocalApiProgress.withExact(JsonObject(emptyMap()), 0.625)
        val entry = memo.getValue(LocalApiProgress.MEMO_KEY).jsonObject
        entry["progress"] shouldBe JsonPrimitive(0.625)
        entry["pct"] shouldBe JsonPrimitive(63)
    }

    @Test
    fun `memo merge keeps other keys and replaces only its own`() {
        val memo = buildJsonObject {
            put("mihon.extra", "keep me")
            putJsonObject("source") { put("id", 5) }
            putJsonObject(LocalApiProgress.MEMO_KEY) {
                put("progress", 0.1)
                put("pct", 10)
            }
        }
        val updated = LocalApiProgress.withExact(memo, 0.8)
        updated["mihon.extra"] shouldBe JsonPrimitive("keep me")
        updated["source"] shouldBe memo["source"]
        updated.keys shouldBe memo.keys
        LocalApiProgress.exactFraction(updated, 80) shouldBe 0.8
    }

    @Test
    fun `inconsistent or malformed entries are ignored`() {
        fun memo(progress: Any?, pct: Any?) = buildJsonObject {
            putJsonObject(LocalApiProgress.MEMO_KEY) {
                when (progress) {
                    is Number -> put("progress", progress)
                    is String -> put("progress", progress)
                }
                when (pct) {
                    is Number -> put("pct", pct)
                    is String -> put("pct", pct)
                }
            }
        }
        LocalApiProgress.exactFraction(memo(0.9, 43), 43) shouldBe null
        LocalApiProgress.exactFraction(memo(1.5, 100), 100) shouldBe null
        LocalApiProgress.exactFraction(memo("x", 43), 43) shouldBe null
        LocalApiProgress.exactFraction(memo(0.43, null), 43) shouldBe null
        LocalApiProgress.exactFraction(buildJsonObject { put(LocalApiProgress.MEMO_KEY, "0.43") }, 43) shouldBe null
    }

    @Test
    fun `exact position round trips through the preferences`() {
        val preferences = LocalApiPreferences(InMemoryPreferenceStore())
        LocalApiProgress.stored(preferences, 7) shouldBe JsonObject(emptyMap())

        preferences.exactPosition(7).set(LocalApiProgress.withExact(JsonObject(emptyMap()), 0.4273).toString())
        LocalApiProgress.fraction(43, read = false, memo = LocalApiProgress.stored(preferences, 7)) shouldBe 0.4273
        LocalApiProgress.exactRatio(preferences, chapter(7, lastPageRead = 43)) shouldBe 0.4273f
        // Another chapter has no exact position, and a moved reader falls back to the percent.
        LocalApiProgress.stored(preferences, 8) shouldBe JsonObject(emptyMap())
        LocalApiProgress.exactRatio(preferences, chapter(7, lastPageRead = 50)) shouldBe null
    }

    @Test
    fun `unreadable stored positions are ignored`() {
        LocalApiProgress.parse("") shouldBe JsonObject(emptyMap())
        LocalApiProgress.parse("not json") shouldBe JsonObject(emptyMap())
        LocalApiProgress.parse("[1,2]") shouldBe JsonObject(emptyMap())
        val preferences = LocalApiPreferences(InMemoryPreferenceStore())
        preferences.exactPosition(3).set("{broken")
        LocalApiProgress.exactRatio(preferences, chapter(3, lastPageRead = 10)) shouldBe null
    }

    private fun chapter(id: Long, lastPageRead: Int) = Chapter.create().copy(id = id, lastPageRead = lastPageRead)
}
