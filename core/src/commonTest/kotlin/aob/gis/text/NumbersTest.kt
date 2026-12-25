package aob.gis.text

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class NumbersTest {
    @Test
    fun readsTheSameNumbersAsKotlin() {
        val random = Random(1)
        repeat(20_000) {
            val text = when (it % 3) {
                0 -> Double.fromBits(random.nextLong()).toString()
                1 -> "${random.nextInt(-1000, 1000)}.${random.nextLong(Long.MAX_VALUE)}"
                else -> List(random.nextInt(1, 6)) { "0123456789+-.eE".random(random) }.joinToString("")
            }
            if (text != "NaN") assertEquals(text.toDoubleOrNull(), text.toNumberOrNull(), text)
        }
    }

    @Test
    fun readsNothingElse() {
        for (text in listOf("", " ", ".", "-", "1,5", "0x10", "0b1", "NaN", "Infinity", "1f", "1 2", "1e", "ten")) {
            assertNull(text.toNumberOrNull(), text)
            assertFailsWith<NumberFormatException> { text.toNumber() }
        }
        assertEquals(-2.5, " -2.5\n".toNumber())
    }
}
