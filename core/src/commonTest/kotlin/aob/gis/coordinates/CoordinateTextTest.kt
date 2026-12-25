package aob.gis.coordinates

import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class CoordinateTextTest {
    private fun assertPlace(text: String, longitude: Double, latitude: Double, tolerance: Double = 1e-9) {
        val place = CoordinateText.parse(text)
        assertTrue(
            abs(place.longitude - longitude) <= tolerance && abs(place.latitude - latitude) <= tolerance,
            "$text became ${place.longitude}, ${place.latitude}",
        )
    }

    @Test
    fun readsDegreesInManyForms() {
        for (text in listOf(
            "41.5 29.25", "41.5, 29.25", "41.5,29.25", "41.5; 29.25", "41,5 29,25", "41,5, 29,25", "41.5N 29.25E", "N41.5 E29.25",
            "29.25E 41.5N", "41°30' 29°15'", "41 30 00 29 15 00", "41°30'00.0\"N 29°15'00.0\"E", "41° 30′ N, 29° 15′ E", "n41 30 e29 15",
            "41.5°n / 29.25°e", "+41.5 +29.25",
        )) assertPlace(text, 29.25, 41.5)
        assertPlace("-41.5 -29.25", -29.25, -41.5)
        assertPlace("−0 30 0, −0 15 0", -0.25, -0.5)
        assertPlace("41 30 S 29 15 W", -29.25, -41.5)
        assertPlace("41 29", 29.0, 41.0)
    }

    @Test
    fun readsTheSameAsRegularExpressions() {
        val mgrs = Regex("[0-9]{0,2}[A-Z]{3}[0-9]*")
        val utm = Regex("(?:UTM\\s*)?([0-9]{1,2})\\s*([C-HJ-NP-X])\\s+([0-9]+(?:\\.[0-9]+)?)\\s*M?E?[\\s,;]+([0-9]+(?:\\.[0-9]+)?)\\s*M?N?")
        val comma = Regex("([0-9]),([0-9])")
        val token = Regex("[+-]?[0-9]+(?:\\.[0-9]*)?|[NSEW]")
        val random = Random(1)
        // Pieces of positions in any order, so that some of them are right.
        val pieces = listOf("UTM", "35", "7", "N", "T", "I", " ", " ", "  ", "668.5", "1.", ".", ",", ";", "M", "E", "ME", "MN", "+", "-", "S")
        var found = 0
        repeat(200_000) {
            val text = if (it % 2 == 0) {
                List(random.nextInt(1, 9)) { pieces.random(random) }.joinToString("").trim()
            } else {
                listOf("UTM", "35", " ", "N", " ", "500", " ", "M", "E", " ", "41.5", " ", "MN").joinToString("") { piece ->
                    if (random.nextInt(6) == 0) pieces.random(random) else if (random.nextInt(6) == 0) "" else piece
                }.trim()
            }
            assertEquals(mgrs.matches(text), CoordinateText.isMgrs(text), text)
            val parts = utm.matchEntire(text)?.groupValues?.drop(1)
            assertEquals(parts, CoordinateText.utmParts(text), text)
            assertEquals(comma.findAll(text).map { match -> match.range.first + 1 }.toList(), CoordinateText.decimalCommas(text), text)
            assertEquals(token.findAll(text).map { match -> match.value }.toList(), CoordinateText.tokens(text), text)
            if (parts != null) found++
        }
        assertTrue(found > 1000, "$found")
    }

    @Test
    fun saysWhatIsWrong() {
        for (text in listOf(
            "", "Ankara", "41.5", "41 60 29 0", "91 0", "0 181", "41.5 30 29.5 0", "41 N 29 N", "-41 S 29 E", "41 N 29", "1 2 3", "N E", "41 -5 29 5",
            "61N 500000 0", "35N 50000 0", "35T PF 123", "61T PF 1 1", "35I PF", "35TPI", "35TAF", "32X MH", "PF 11", "1.2.3 4",
        )) {
            val problem = assertFailsWith<CoordinateException>("“$text” was read") { CoordinateText.parse(text) }
            assertTrue(problem.message!!.length > 10)
        }
        assertTrue("latitude comes first" in assertFailsWith<CoordinateException> { CoordinateText.parse("120.5 41") }.message!!)
    }

    @Test
    fun writesAngles() {
        assertEquals("41.01234°N 029.00000°E", CoordinateText.format(29.0, 41.012341))
        assertEquals("41°00.740'S 029°30.000'W", CoordinateText.format(-29.5, -41.0123333, AngleStyle.MINUTES))
        assertEquals("41°00'44.4\"N 179°59'59.9\"E", CoordinateText.format(179.99997, 41.0123333, AngleStyle.SECONDS))
        // Rounding goes up to the next degree, and zero has no minus.
        assertEquals("42°00'00.0\"N 000°00'00.0\"E", CoordinateText.format(-1e-9, 41.999999999, AngleStyle.SECONDS))
        assertEquals("10.00000°N 170.00000°W", CoordinateText.format(190.0, 10.0))
        assertEquals("", CoordinateText.format(Double.NaN, 1.0))
    }

    @Test
    fun readsWhatItWrites() {
        for (style in AngleStyle.entries) {
            for (i in 0 until 200) {
                val longitude = -179.9 + i * 1.7999
                val latitude = -89.9 + i * 0.8999
                assertPlace(CoordinateText.format(longitude, latitude, style), longitude, latitude, 2e-5)
                val utm = CoordinateText.formatUtm(longitude, latitude)
                if (utm.isNotEmpty()) {
                    val east = CoordinateText.parse(utm).longitude
                    // Close to the ends of UTM, a metre is a larger part of a degree.
                    assertTrue(abs(east - longitude) < 1e-4, "$utm: $east for $longitude")
                }
            }
        }
    }

    @Test
    fun readsUtm() {
        for (text in listOf("35N 668208 4540684", "UTM 35N 668208 4540684", "35 T 668208 4540684", "35n 668208mE 4540684mN", "35N 668208, 4540684")) {
            val place = CoordinateText.parse(text)
            assertEquals("UTM 35N", place.kind)
            assertPlace(text, 29.0, 41.0, 1e-5)
        }
        assertEquals("35N 668208 4540684", CoordinateText.formatUtm(29.0, 41.0))
        assertEquals("UTM 35S", CoordinateText.parse("35S 604907 7101743").kind)
        assertEquals("", CoordinateText.formatUtm(0.0, 85.0))
    }

    @Test
    fun readsMgrs() {
        for (text in listOf("35T PF 68207 40683", "35TPF6820740683", "35tpf 6820740683")) {
            val place = CoordinateText.parse(text)
            assertEquals("MGRS", place.kind)
            assertEquals(1.0, place.size)
            assertPlace(text, 29.0, 41.0, 1e-5)
        }
        assertEquals("35T PF 68207 40683", Mgrs.format(29.0, 41.0))
        assertEquals("35TPF6840", Mgrs.format(29.0, 41.0, digits = 2, spaced = false))
        assertEquals("35T PF", Mgrs.format(29.0, 41.0, digits = 0))
        assertEquals("ZAH 00000 00000", Mgrs.format(0.0, 90.0).replaceFirst("Z AH", "ZAH"))
        assertEquals(1000, Mgrs.parse("35TPF6840").size)
        assertEquals("", Mgrs.format(0.0, 90.1))
    }

    /** The corner of a square belongs to it, in spite of rounding errors. */
    @Test
    fun squaresKeepTheirNames() {
        for (i in 0 until 2000) {
            val text = Mgrs.format(-180 + i * 0.18, -90 + i * 0.09, digits = i % 6)
            val square = Mgrs.parse(text)
            val name = Mgrs.format(square.middleLongitude, square.middleLatitude, i % 6)
            // The middle of a square on a border can be in the next zone or band.
            if (name.substringBefore(' ') == text.substringBefore(' ')) assertEquals(text, name)
        }
    }

    @Test
    fun justSouthOfTheEquatorIsInTheLastRow() {
        assertEquals("31M EV 00000 99999", Mgrs.format(3.0, -1e-13))
        assertEquals("31N EA 00000 00000", Mgrs.format(3.0, 0.0))
    }
}
