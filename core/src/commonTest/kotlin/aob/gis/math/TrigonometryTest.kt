package aob.gis.math

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TrigonometryTest {
    @Test
    fun theFastFunctionsAgreeWithTheStandardLibrary() {
        val random = Random(4)
        for (i in 0 until 200_000) {
            val angle = random.nextDouble(-1.0, 1.0) * if (i % 2 == 0) PI else 5000.0
            assertTrue(abs(fastSin(angle) - sin(angle)) < 1e-15, "sin $angle")
            assertTrue(abs(fastCos(angle) - cos(angle)) < 1e-15, "cos $angle")
        }
        for (quarter in -8..8) {
            assertEquals(sin(quarter * PI / 2), fastSin(quarter * PI / 2), 1e-16)
            assertEquals(cos(quarter * PI / 2), fastCos(quarter * PI / 2), 1e-16)
        }
        assertTrue(fastSin(Double.NaN).isNaN())
    }
}
