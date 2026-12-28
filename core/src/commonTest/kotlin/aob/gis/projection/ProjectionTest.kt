package aob.gis.projection

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Expected values come from PROJ, through pyproj, as listed in tools/projection_reference.py. */
class ProjectionTest {
    private class Case(val longitude: Double, val latitude: Double, val x: Double, val y: Double)

    private fun check(projection: Projection, vararg cases: Case) {
        for (case in cases) {
            val projected = projection.forward(doubleArrayOf(case.longitude, case.latitude))
            assertNear(case.x, projected[0], 1e-3, projection.name)
            assertNear(case.y, projected[1], 1e-3, projection.name)
            assertTrue(projection.bounds.contains(projected[0], projected[1]), "${projection.name} bounds")
            // At a pole every longitude is the same place.
            if (abs(case.latitude) < 90.0) {
                val back = projection.inverse(projected)
                assertNear(case.longitude, back[0], 1e-9, projection.name)
                assertNear(case.latitude, back[1], 1e-9, projection.name)
            }
        }
    }

    private fun assertNear(expected: Double, actual: Double, tolerance: Double, label: String) =
        assertTrue(abs(expected - actual) <= tolerance, "$label: expected $expected but was $actual")

    @Test
    fun webMercatorMatchesProj() = check(
        WebMercator,
        Case(0.0, 0.0, 0.000000, 0.000000),
        Case(29.0, 41.0, 3228265.233005, 5012341.663848),
        Case(-122.4194, 37.7749, -13627665.271218, 4547675.354341),
        Case(179.9, 85.0, 20026376.393710, 19971868.880409),
        Case(-70.5, -54.2, -7848024.100926, -7208125.260901),
    )

    @Test
    fun lambertCylindricalMatchesProj() = check(
        LambertCylindrical(),
        Case(0.0, 0.0, 0.000000, 0.000000),
        Case(29.0, 41.0, 3228265.233005, 4164427.009332),
        Case(-122.4194, 37.7749, -13627665.271218, 3887355.754453),
        Case(179.9, 89.0, 20026376.393710, 6362907.365886),
        Case(-70.5, -54.2, -7848024.100926, -5153591.199094),
        Case(10.0, 90.0, 1113194.907933, 6363885.331926),
    )

    @Test
    fun equalAreaGridOfEpsg6933MatchesProj() = check(
        assertNotNull(Epsg.projection(6933)),
        Case(0.0, 0.0, 0.000000, 0.000000),
        Case(29.0, 41.0, 2798102.127276, 4804640.544947),
        Case(-122.4194, 37.7749, -11811792.536547, 4484974.050121),
        Case(179.9, 89.0, 17357881.817136, 7341101.823941),
        Case(-70.5, -54.2, -6802282.757688, -5945872.786764),
        Case(10.0, 90.0, 964862.802509, 7342230.136499),
    )

    @Test
    fun lambertCylindricalComesBackFromEveryLatitude() {
        for (standardParallel in listOf(0.0, 30.0, 55.0)) {
            val projection = LambertCylindrical(standardParallel)
            for (step in -8999..8999) {
                val latitude = step / 100.0
                val back = projection.inverse(projection.forward(doubleArrayOf(12.0, latitude)))
                assertNear(latitude, back[1], 1e-9, projection.name)
            }
        }
    }

    @Test
    fun placesBeyondThePolesAreNotOnTheMap() {
        for (projection in listOf(LambertCylindrical(), Equirectangular)) {
            val top = projection.bounds.maxY
            assertNear(90.0, projection.inverse(doubleArrayOf(0.0, top))[1], 1e-6, projection.name)
            val beyond = projection.inverse(doubleArrayOf(0.0, top + 1000.0, 0.0, -top - 1000.0))
            assertTrue(beyond[1] > 90.0 && beyond[3] < -90.0, projection.name)
            assertTrue(projection.forward(beyond).all { it.isNaN() }, projection.name)
        }
    }

    @Test
    fun utmNorthMatchesProj() = check(
        TransverseMercator.utm(35, north = true),
        Case(27.0, 0.0, 500000.000000, 0.000000),
        Case(29.0, 41.0, 668207.885194, 4540683.529277),
        Case(32.5, 39.9, 970291.193047, 4431161.754294),
        Case(24.1, 60.2, 339256.778978, 6677216.248767),
        Case(27.0, 83.9, 500000.000000, 9316930.154067),
        Case(7.0, 45.0, -1075750.235110, 5181473.169330),
        Case(57.0, 30.0, 3458646.329613, 3730073.897082),
    )

    @Test
    fun utmSouthMatchesProj() = check(
        TransverseMercator.utm(35, north = false),
        Case(28.05, -26.2, 604906.587058, 7101742.687038),
        Case(24.5, -79.5, 449154.584310, 1173130.082481),
    )

    @Test
    fun upsMatchesProj() = check(
        PolarStereographic.ups(north = true),
        Case(0.0, 90.0, 2000000.000000, 2000000.000000),
        Case(29.0, 75.0, 2811838.043498, 535405.399984),
        Case(-150.0, 60.0, 297059.641314, 4949579.223503),
        Case(100.0, 10.0, 12455018.538857, 3843501.852208),
    )

    @Test
    fun arcticMatchesProj() = check(
        PolarStereographic.ARCTIC,
        Case(-45.0, 80.0, 0.000000, -1085920.297393),
        Case(29.0, 70.0, 2103171.042736, -603074.591966),
        Case(170.0, 65.5, -1544973.191397, 2206450.383764),
    )

    @Test
    fun antarcticMatchesProj() = check(
        PolarStereographic.ANTARCTIC,
        Case(0.0, -71.0, 0.000000, 2082760.108543),
        Case(166.7, -77.85, 304792.096544, -1289361.303218),
        Case(-60.0, -62.0, -2686281.161174, 1550925.151523),
    )

    @Test
    fun lambertConformalConicMatchesProj() {
        // The parameters of EPSG:3034, for Europe.
        check(
            LambertConformalConic(10.0, 52.0, 35.0, 65.0, 4_000_000.0, 2_800_000.0),
            Case(10.0, 52.0, 4000000.000000, 2800000.000000),
            Case(29.0, 41.0, 5547970.235328, 1814409.502943),
            Case(-122.4194, 37.7749, -2282479.062964, 9114421.716155),
            Case(-139.0, -29.0, -11138003.241867, 14932210.981198),
            Case(159.0, 89.0, 4256199.289847, 7823794.574147),
            Case(10.0, 90.0, 4000000.000000, 7701418.870147),
        )
        check(
            LambertConformalConic(175.0, -33.0, -23.0, -43.0),
            Case(175.0, -33.0, 0.000000, 0.000000),
            Case(-170.0, -45.0, 1187077.777421, -1406783.506096),
            Case(29.5, 20.0, -16037703.143402, -6706021.627832),
            Case(151.2, -33.9, -2149516.817850, -343796.830964),
        )
        check(
            LambertConformalConic(29.0, 41.0, 41.0),
            Case(29.0, 41.0, 0.000000, 0.000000),
            Case(44.0, 37.0, 1331788.358890, -329763.453783),
            Case(-10.0, 65.0, -1980053.574281, 3212573.335829),
        )
    }

    @Test
    fun aConeForAPlaceSuitsItsHemisphere() {
        val istanbul = LambertConformalConic.around(28.97, 41.01)
        assertEquals("Lambert conformal conic 29°E, 31°N and 51°N", istanbul.name)
        assertEquals("Lambert conformal conic 180°E, 53°S and 33°S", LambertConformalConic.around(179.8, -43.2).name)
        assertEquals("Lambert conformal conic 0°, 10°N and 30°N", LambertConformalConic.around(0.0, 0.0).name)
        for (latitude in listOf(-90.0, -41.0, -3.0, 0.0, 41.0, 90.0)) for (longitude in listOf(0.0, 100.0, -180.0)) {
            val projection = LambertConformalConic.around(longitude, latitude)
            assertEquals(latitude >= 0.0, projection.isNorth)
            val point = projection.forward(doubleArrayOf(longitude, latitude))
            assertTrue(projection.bounds.contains(point[0], point[1]), "${projection.name} shows $longitude, $latitude")
        }
    }

    @Test
    fun azimuthalEquidistantMatchesProj() {
        check(
            AzimuthalEquidistant(29.0, 41.0),
            Case(29.0, 41.0, 0.000000, 0.000000),
            Case(29.001, 41.001, 84.133913, 111.054399),
            Case(-122.4194, 37.7749, -4113452.201636, 9998073.641021),
            Case(-70.5, -54.2, -10257677.124256, -9717674.072893),
        )
        check(
            AzimuthalEquidistant(-179.0, 0.0),
            Case(29.0, 41.0, -6949009.918739, 12912726.554170),
            Case(-122.4194, 37.7749, 5240922.998132, 4841044.862672),
            Case(-70.5, -54.2, 6332875.403671, -9238544.050014),
            Case(179.9, -10.0, -121213.641972, -1105922.670850),
        )
        check(
            AzimuthalEquidistant(-45.0, 90.0),
            Case(29.0, 41.0, 5249827.357216, -1505363.770712),
            Case(179.9, -10.0, -7840694.747302, 7868111.814748),
        )
        check(
            AzimuthalEquidistant(0.0, -90.0),
            Case(29.0, 41.0, 7050362.819967, 12719191.219210),
            Case(-70.5, -54.2, -3764710.584522, 1333153.938182),
        )
        check(
            AzimuthalEquidistant(100.25, -62.5),
            Case(29.0, 41.0, -10622106.387325, 7664252.090826),
            Case(-70.5, -54.2, -741921.513658, -6998726.354004),
            Case(179.9, -10.0, 8468295.127296, 654738.617545),
        )
    }

    @Test
    fun mercatorMatchesProj() = check(
        assertNotNull(Epsg.projection(3395)),
        Case(0.0, 0.0, 0.000000, 0.000000),
        Case(29.0, 41.0, 3228265.233005, 4984302.519220),
        Case(-122.4194, 37.7749, -13627665.271218, 4521498.498932),
        Case(179.9, 84.9, 20026376.393710, 19802778.172089),
        Case(-70.5, -54.2, -7848024.100926, -7173443.754191),
    )

    /** PROJ's own gnomonic projection differs on the ellipsoid, so these come from its topocentric coordinates. */
    @Test
    fun gnomonicMatchesTheViewFromTheCentreOfTheEarth() {
        assertEquals("Gnomonic 41°N 29°E", Gnomonic(29.0, 41.0).name)
        check(
            Gnomonic(29.0, 41.0),
            Case(29.0, 41.0, 0.000000, 0.000000),
            Case(29.001, 41.001, 84.133914, 111.054394),
            Case(-10.0, 65.0, -2020189.511908, 3545206.496509),
            Case(85.0, 20.0, 8009657.583592, -887101.946348),
        )
        check(
            Gnomonic(-179.0, 0.0),
            Case(-150.0, 20.0, 3535459.070506, 2636473.106324),
            Case(179.9, -10.0, -122466.486764, -1117314.795616),
        )
        check(
            Gnomonic(-45.0, 90.0),
            Case(29.0, 41.0, 7076703.180203, -2029211.983308),
            Case(179.9, 60.0, -2608059.292822, 2617179.063434),
        )
        check(
            Gnomonic(100.25, -62.5),
            Case(18.4, -34.0, -9544616.992190, -1788009.176718),
            Case(151.2, -33.9, 5595035.398901, 1788002.641639),
        )
    }

    @Test
    fun theShortestWayIsStraightOnAGnomonicMap() {
        // Yokohama to San Francisco, New York to Lisbon, Cape Town to Fremantle.
        for (way in listOf(doubleArrayOf(139.8, 35.4, -122.5, 37.7), doubleArrayOf(-74.0, 40.5, -9.5, 38.7), doubleArrayOf(18.4, -34.0, 115.7, -32.0))) {
            val geodesic = Geodesic.between(way[0], way[1], way[2], way[3])
            val places = DoubleArray(42)
            for (i in 0..20) Geodesic.destination(way[0], way[1], geodesic.bearing, geodesic.distance * i / 20, places, i)
            val points = Gnomonic(places[20], places[21]).forward(places)
            val x = points[40] - points[0]
            val y = points[41] - points[1]
            for (i in 0..20) {
                val beside = (x * (points[2 * i + 1] - points[1]) - y * (points[2 * i] - points[0])) / hypot(x, y)
                assertTrue(abs(beside) < 6_000.0, "$beside m beside the line")
            }
        }
    }

    @Test
    fun aConstantBearingIsStraightOnAMercatorMap() {
        // A short way on course 60 degrees goes in that direction on the map, wherever it starts.
        for (latitude in listOf(-60.0, 0.0, 41.0, 75.0)) {
            val places = doubleArrayOf(29.0, latitude, 0.0, 0.0)
            Geodesic.destination(29.0, latitude, 60.0, 10.0, places, 1)
            val points = Mercator().forward(places)
            assertNear(60.0, atan2(points[2] - points[0], points[3] - points[1]) * RADIANS_TO_DEGREES, 1e-3, "bearing")
        }
    }

    @Test
    fun distancesAndDirectionsFromTheMiddleAreTrue() {
        val projection = AzimuthalEquidistant(29.0, 41.0)
        assertEquals("Azimuthal equidistant 41°N 29°E", projection.name)
        assertEquals("Azimuthal equidistant 41.01°N 71.06°W", AzimuthalEquidistant(-71.0589, 41.007).name)
        for ((longitude, latitude) in listOf(32.9 to 39.9, -0.1 to 51.5, -74.0 to 40.7, 151.2 to -33.9, 209.0 to 80.0)) {
            val way = Geodesic.between(29.0, 41.0, longitude, latitude)
            val point = projection.forward(doubleArrayOf(longitude, latitude))
            assertNear(way.distance, hypot(point[0], point[1]), 1e-5, "distance")
            val bearing = atan2(point[0], point[1]) * RADIANS_TO_DEGREES
            assertNear(0.0, longitudeDifference(bearing, normalizeLongitude(way.bearing)), 1e-9, "bearing")
        }
    }

    @Test
    fun everyPlaceOnAnAzimuthalMapComesBack() {
        val random = Random(8)
        for (middle in listOf(0.0, 41.0, -89.9, 90.0)) {
            val projection = AzimuthalEquidistant(29.0, middle)
            repeat(20_000) {
                val place = doubleArrayOf(29.0, middle, 0.0, 0.0)
                val distance = random.nextDouble(AzimuthalEquidistant.MAX_DISTANCE)
                Geodesic.destination(29.0, middle, random.nextDouble(360.0), distance, place, 1)
                val point = projection.forward(place)
                assertNear(distance, hypot(point[2], point[3]), 1e-4, "distance from $middle to ${place[2]}, ${place[3]}")
            }
            // Clearly farther away than the edge.
            assertTrue(projection.forward(doubleArrayOf(-151.0, -middle))[0].isNaN())
        }
    }

    @Test
    fun placesBesideTheMapDontExist() {
        val cone = LambertConformalConic.around(29.0, 41.0)
        // Straight above the tip, between the two sides of the fan.
        val tip = cone.forward(doubleArrayOf(29.0, 90.0))
        assertTrue(cone.inverse(doubleArrayOf(tip[0], tip[1] + 1e6)).all { it.isNaN() })
        assertNear(90.0, cone.inverse(tip)[1], 1e-9, "tip")
        assertTrue(AzimuthalEquidistant(29.0, 41.0).inverse(doubleArrayOf(-1.5e7, 1.5e7)).all { it.isNaN() })
        assertFailsWith<IllegalArgumentException> { LambertConformalConic(0.0, 0.0, 20.0, -20.0) }
        assertFailsWith<IllegalArgumentException> { AzimuthalEquidistant(0.0, 91.0) }
        assertFailsWith<IllegalArgumentException> { Gnomonic(0.0, 91.0) }
    }

    @Test
    fun pointsOutsideTheProjectionBecomeNaN() {
        val outside = listOf(
            WebMercator to doubleArrayOf(0.0, 89.0),
            TransverseMercator.utm(35, north = true) to doubleArrayOf(80.0, 40.0),
            PolarStereographic.ARCTIC to doubleArrayOf(0.0, -10.0),
            PolarStereographic.ANTARCTIC to doubleArrayOf(0.0, 10.0),
            LambertConformalConic.around(29.0, 41.0) to doubleArrayOf(-150.9, 41.0),
            LambertConformalConic.around(29.0, 41.0) to doubleArrayOf(29.0, -31.0),
            LambertConformalConic.around(29.0, -41.0) to doubleArrayOf(29.0, 31.0),
            AzimuthalEquidistant(29.0, 41.0) to doubleArrayOf(-151.0, -41.0),
            AzimuthalEquidistant(29.0, 41.0) to doubleArrayOf(-140.0, -20.0),
            AzimuthalEquidistant(29.0, 41.0) to doubleArrayOf(29.0, 90.5),
            Mercator() to doubleArrayOf(0.0, 86.0),
            Gnomonic(29.0, 41.0) to doubleArrayOf(29.0, -20.0),
            Gnomonic(29.0, 41.0) to doubleArrayOf(-151.0, -41.0),
            Gnomonic(29.0, 41.0) to doubleArrayOf(29.0, 90.5),
            Gnomonic(29.0, 41.0) to doubleArrayOf(Double.NaN, Double.NaN),
            AzimuthalEquidistant(29.0, 41.0) to doubleArrayOf(Double.NaN, Double.NaN),
            LambertConformalConic.around(29.0, 41.0) to doubleArrayOf(Double.NaN, Double.NaN),
        )
        for ((projection, point) in outside) {
            assertTrue(projection.forward(point).all { it.isNaN() }, projection.name)
        }
    }

    @Test
    fun utmCrossesTheAntimeridian() {
        val zone = TransverseMercator.utm(1, north = true)
        val x = zone.forward(doubleArrayOf(179.0, 10.0, -181.0, 10.0))
        assertNear(x[0], x[2], 1e-6, "same place, written two ways")
        assertNear(179.0, zone.inverse(x)[0], 1e-9, "longitude")
    }

    @Test
    fun utmZonesFollowTheNorwegianExceptions() {
        assertEquals(35, TransverseMercator.utmZone(29.0, 41.0))
        assertEquals(1, TransverseMercator.utmZone(-180.0, 0.0))
        assertEquals(60, TransverseMercator.utmZone(180.0, 0.0))
        assertEquals(32, TransverseMercator.utmZone(5.0, 60.0))
        assertEquals(31, TransverseMercator.utmZone(5.0, 55.0))
        assertEquals(33, TransverseMercator.utmZone(10.0, 78.0))
    }
}
