package aob.gis.map

import aob.gis.geometry.Bounds
import aob.gis.projection.AzimuthalEquidistant
import aob.gis.projection.Equirectangular
import aob.gis.projection.Gnomonic
import aob.gis.projection.LambertConformalConic
import aob.gis.projection.LambertCylindrical
import aob.gis.projection.Mercator
import aob.gis.projection.PolarStereographic
import aob.gis.projection.TransverseMercator
import aob.gis.projection.WebMercator
import kotlin.math.floor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class VisibleAreaTest {
    private fun assertCoversScreen(view: MapView, message: String): Bounds {
        val area = view.visibleArea()
        for (x in 0..view.width step 13) for (y in 0..view.height step 11) {
            val (longitude, latitude) = view.toGeographic(x.toDouble(), y.toDouble())
            if (longitude.isNaN() || latitude !in -90.0..90.0) continue
            val across = longitude - area.minX - 360 * floor((longitude - area.minX) / 360)
            assertTrue(across <= area.width + 1e-9 || across > 360 - 1e-9, "$message: longitude $longitude is not in $area")
            assertTrue(latitude in area.minY - 1e-9..area.maxY + 1e-9, "$message: latitude $latitude is not in $area")
        }
        return area
    }

    @Test
    fun holdsEverythingOnTheScreen() {
        val projections = listOf(
            WebMercator, Equirectangular, LambertCylindrical(), TransverseMercator.utm(35, north = true),
            PolarStereographic.ARCTIC, PolarStereographic.ANTARCTIC,
            LambertConformalConic.around(27.0, 40.0), LambertConformalConic.around(180.0, 40.0),
            LambertConformalConic.around(-90.0, -30.0), AzimuthalEquidistant(27.0, 40.0), AzimuthalEquidistant(179.0, -60.0),
            Mercator(), Gnomonic(27.0, 40.0), Gnomonic(179.0, -60.0), Gnomonic(0.0, 90.0),
        )
        for (projection in projections) for (scale in listOf(100.0, 3_000.0, 20_000.0)) {
            for ((longitude, latitude) in listOf(27.0 to 40.0, 179.5 to 60.0, -179.5 to -65.0, 0.0 to 89.0)) {
                val view = MapView(projection, 1000, 700)
                view.lookAt(longitude, latitude, scale)
                assertCoversScreen(view, "${projection.name} at $longitude, $latitude, $scale")
            }
        }
    }

    @Test
    fun isNotMuchLargerThanTheScreen() {
        val view = MapView(WebMercator, 1000, 700)
        view.lookAt(29.0, 41.0, 100.0)
        val area = view.visibleArea()
        assertTrue(area.width in 0.9..1.02, "${area.width}")
        assertTrue(area.contains(29.0, 41.0))
        view.lookAt(180.0, 0.0, 1000.0)
        val seam = view.visibleArea()
        assertTrue(seam.minX in 174.0..176.0 && seam.maxX in 184.0..186.0, "$seam")
    }

    @Test
    fun aPoleMeansEveryLongitude() {
        val view = MapView(PolarStereographic.ARCTIC, 1000, 700)
        view.lookAt(0.0, 89.0, 2000.0)
        val area = view.visibleArea()
        assertEquals(360.0, area.width)
        assertEquals(90.0, area.maxY)
        val world = MapView(WebMercator, 1000, 700).visibleArea()
        assertEquals(-180.0 to 180.0, world.minX to world.maxX)
    }

    @Test
    fun aPoleBesideTheGapOfAFanIsFound() {
        // Longitude 0 lies in the gap of the first map, and longitude 90 in that of the second.
        // The pole is just below the upper edge of the screen.
        for (longitude in listOf(180.0, -90.0)) {
            val view = MapView(LambertConformalConic.around(longitude, 45.0), 1000, 700)
            view.lookAt(longitude, 80.0, 6200.0)
            val area = view.visibleArea()
            assertEquals(360.0, area.width)
            assertEquals(90.0, area.maxY)
        }
    }

    @Test
    fun worksOnTheGlobe() {
        val scene = MapScene(MapView(WebMercator, 1000, 700), emptyList(), MovingItems(1))
        scene.showGlobe()
        for (place in listOf(29.0 to 41.0, 175.0 to -20.0, 10.0 to 85.0)) for (scale in listOf(500.0, 5_000.0, 20_000.0)) {
            scene.view.lookAt(place.first, place.second, scale)
            assertCoversScreen(scene.view, "globe at $place, $scale")
        }
    }
}
