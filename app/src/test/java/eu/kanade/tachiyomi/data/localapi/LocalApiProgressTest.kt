package eu.kanade.tachiyomi.data.localapi

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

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
}
