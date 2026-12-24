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

    /** Square metres and a ring. From tools/geodesic_reference.py. */
    private val areas = listOf(
        93.4353 to doubleArrayOf(29.0, 41.0, 29.0001, 41.0, 29.0001, 41.0001, 29.0, 41.0001),
        20549111.0567 to doubleArrayOf(29.0, 41.0, 29.05, 41.01, 29.04, 41.06, 28.99, 41.03),
        93362100042.7720 to doubleArrayOf(8.0, 60.0, 12.0, 60.0, 12.0, 64.0, 8.0, 64.0),
        4010468286129.3784 to doubleArrayOf(170.0, -20.0, -170.0, -25.0, -175.0, 10.0),
        149480133384390.0000 to doubleArrayOf(-60.0, -50.0, 60.0, -35.0, 100.0, 50.0, 0.0, 20.0, -80.0, 40.0),
        7138035654964.0625 to doubleArrayOf(0.0, 70.0, 90.0, 75.0, 180.0, 65.0, -90.0, 80.0),
        63758202715511.0547 to doubleArrayOf(0.0, 0.0, 90.0, 0.0, 0.0, 90.0),
        51319680.6562 to doubleArrayOf(10.0, 89.95, 130.0, 89.9, -110.0, 89.97),
        81402386505763.9062 to doubleArrayOf(0.0, -30.0, 120.0, -30.0, -120.0, -30.0),
        940283397127.2500 to doubleArrayOf(0.0, 85.0, 179.0, 85.0, 150.0, 60.0),
        122951189961.3962 to doubleArrayOf(20.0, -5.0, 21.0, 5.0, 22.0, -5.0),
        6982014517.9078 to doubleArrayOf(156.451811, 58.869459, 157.213105, 58.869527, 157.97478, 58.468428, 157.21146, 58.072722, 156.451811, 57.644471),
        303002595.4988 to doubleArrayOf(-109.754938, -12.111974, -109.678141, -12.127451, -109.589568, -12.202978, -109.698809, -12.258224, -109.754938, -12.281434, -109.857188, -12.303553),
        2929820899.9912 to doubleArrayOf(-79.044044, 5.830115, -78.705154, 5.878748, -78.782082, 5.539429, -78.645034, 5.139293, -79.044044, 5.073431),
        3104926205.4244 to doubleArrayOf(-21.185296, -50.32755, -20.801401, -50.361211, -20.485558, -50.605315, -20.942723, -50.761021, -21.185296, -50.813842, -21.468435, -50.786562, -21.823056, -50.605671),
        129249837.1373 to doubleArrayOf(41.555547, -41.874987, 41.650227, -41.942527, 41.753757, -42.013082, 41.658249, -42.089705),
        47080874730.4659 to doubleArrayOf(167.210895, -33.379596, 168.282029, -33.386999, 169.825683, -34.262316, 168.870972, -35.634476, 167.210895, -35.722115),
    )

    @Test
    fun areasMatchGeographicLib() {
        for ((expected, ring) in areas) {
            val area = Geodesic.area(ring)
            // The reference itself is only good to about 0.1 square metres for each point.
            assertTrue(abs(area - expected) < 1.0 + expected * 1e-9, "$expected became $area")
            val reversed = DoubleArray(ring.size) { ring[ring.size - 2 - it / 2 * 2 + it % 2] }
            assertTrue(abs(Geodesic.area(reversed) - area) <= 1.0 + area * 1e-12)
            assertTrue(abs(Geodesic.area(ring + doubleArrayOf(ring[0], ring[1])) - area) <= 1.0 + area * 1e-12, "closed ring")
        }
    }

    @Test
    fun smallAreasKeepTheirDigits() {
        // 10 m to each side, far from the equator.
        val ring = DoubleArray(8)
        for (i in 0 until 4) Geodesic.destination(25.0, 65.0, 45.0 + 90.0 * i, 10.0, ring, i)
        assertEquals(200.0, Geodesic.area(ring), 1e-6)
        assertEquals(0.0, Geodesic.area(doubleArrayOf(1.0, 2.0, 3.0, 4.0)))
    }
}
