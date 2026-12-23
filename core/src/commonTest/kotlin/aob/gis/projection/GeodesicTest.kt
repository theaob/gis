package aob.gis.projection

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class GeodesicTest {
    /** Longitude, latitude, bearing and distance, then where that leads. From tools/geodesic_reference.py. */
    private val cases = listOf(
        doubleArrayOf(29.0, 41.0, 12.5, 1.0, 29.0000025725, 41.0000087912),
        doubleArrayOf(29.0, 41.0, 200.0, 250000.0, 28.0148120485, 38.8799317293),
        doubleArrayOf(-70.0, -33.0, 301.0, 9000000.0, -134.1681062487, 20.1266405270),
        doubleArrayOf(179.9, 10.0, 90.0, 50000.0, -179.6439597029, 9.9996876057),
        doubleArrayOf(10.0, 89.9, 0.0, 30000.0, -170.0000000000, 89.8314089731),
        doubleArrayOf(0.0, 0.0, 90.0, 10000000.0, 89.8315284120, 0.0000000000),
        doubleArrayOf(0.0, 90.0, 45.0, 2000000.0, 135.0000000000, 72.0881500201),
        doubleArrayOf(25.0, 60.0, 270.0, 9999999.0, -64.8589749689, -0.0176161217),
        doubleArrayOf(-95.023, -67.462, 142.58, 85.1, -95.0217914988, -67.4626059999),
        doubleArrayOf(-156.055, -16.73, 330.46, 634912.8, -158.9229153419, -11.7190774662),
        doubleArrayOf(95.459, -47.272, 193.2, 457.2, 95.4576201790, -47.2760037293),
        doubleArrayOf(-117.841, -66.949, 77.18, 3671586.7, -67.5444396932, -46.4585755267),
        doubleArrayOf(118.411, 52.131, 288.16, 144.7, 118.4089921289, 52.1314052939),
        doubleArrayOf(-68.454, 21.586, 263.48, 1342425.4, -81.1883680847, 19.7281313294),
        doubleArrayOf(136.818, -70.258, 218.11, 107203.4, 134.9971881286, -71.0051498231),
        doubleArrayOf(2.143, -54.776, 170.49, 34.4, 2.1430883231, -54.7763047737),
    )

    @Test
    fun destinationsMatchGeographicLib() {
        val place = DoubleArray(2)
        for (case in cases) {
            Geodesic.destination(case[0], case[1], case[2], case[3], place)
            val turn = abs(place[0] - case[4]) % 360.0
            assertTrue(minOf(turn, 360 - turn) < 1e-8 && abs(place[1] - case[5]) < 1e-8, "${case[2]}: ${place.toList()}")
        }
    }

    @Test
    fun distancesAndBearingsMatchGeographicLib() {
        for (case in cases) {
            val way = Geodesic.between(case[0], case[1], case[4], case[5])
            assertTrue(abs(way.distance - case[3]) < 0.001, "${case[3]} m became ${way.distance}")
            val turn = abs(way.bearing - case[2]) % 360.0
            // The reference has ten digits, which is about 0.01 mm.
            assertTrue(minOf(turn, 360 - turn) * case[3] < 0.01 || abs(case[1]) == 90.0, "${case[2]} became ${way.bearing}")
        }
    }

    @Test
    fun specialPlacesWork() {
        assertEquals(0.0, Geodesic.between(5.0, 6.0, 5.0, 6.0).distance)
        assertTrue(abs(Geodesic.between(0.0, 0.0, 180.0, 0.0).distance - 20003931.0) < 120_000)
        assertTrue(abs(Geodesic.between(181.0, 10.0, -179.0, 10.0).distance) < 1e-6)
        assertTrue(abs(Geodesic.between(0.0, 90.0, 0.0, -90.0).distance - 20003931.459) < 120_000)
    }
}
