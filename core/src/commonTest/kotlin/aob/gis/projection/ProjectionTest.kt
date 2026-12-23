package aob.gis.projection

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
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
    fun pointsOutsideTheProjectionBecomeNaN() {
        val outside = listOf(
            WebMercator to doubleArrayOf(0.0, 89.0),
            TransverseMercator.utm(35, north = true) to doubleArrayOf(80.0, 40.0),
            PolarStereographic.ARCTIC to doubleArrayOf(0.0, -10.0),
            PolarStereographic.ANTARCTIC to doubleArrayOf(0.0, 10.0),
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
