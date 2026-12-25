package aob.gis.map

import aob.gis.geometry.Bounds
import aob.gis.geometry.GeometryBuilder
import aob.gis.geometry.GeometryType
import aob.gis.geometry.PartType
import aob.gis.projection.AzimuthalEquidistant
import aob.gis.projection.Equirectangular
import aob.gis.projection.Gnomonic
import aob.gis.projection.LambertConformalConic
import aob.gis.projection.LambertCylindrical
import aob.gis.projection.Mercator
import aob.gis.projection.PolarStereographic
import aob.gis.projection.Projection
import aob.gis.projection.TransverseMercator
import aob.gis.projection.WebMercator
import aob.gis.projection.forward
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MapSceneTest {
    private val projections = listOf(
        WebMercator,
        TransverseMercator.utm(35, north = true),
        PolarStereographic.ARCTIC,
        PolarStereographic.ANTARCTIC,
        LambertCylindrical(),
        Equirectangular,
        LambertConformalConic.around(29.0, 41.0),
        AzimuthalEquidistant(29.0, 41.0),
        Mercator(),
        Gnomonic(29.0, 41.0),
    )

    private fun scene(items: MovingItems, projection: Projection = WebMercator) =
        MapScene(MapView(projection, 1000, 800), emptyList(), items)

    private fun line(vararg coordinates: Double) = GeometryBuilder().apply {
        beginGeometry(GeometryType.LINE_STRING)
        beginPart(PartType.LINE_STRING)
        beginRing()
        for (i in coordinates.indices step 2) point(coordinates[i], coordinates[i + 1])
    }.build()

    @Test
    fun aChangedProjectionGivesTheSameRecordsAsAFreshMap() {
        val random = Random(3)
        fun fill(items: MovingItems, random: Random) = repeat(items.capacity) {
            items.setColor(it, random.nextInt(0xFFFFFF))
            items.update(it, random.nextDouble(-180.0, 180.0), random.nextDouble(-89.0, 89.0), 45f, 200f, it)
        }
        val seed = random.nextInt()
        val changed = MovingItems(1000)
        val scene = scene(changed)
        fill(changed, Random(seed))
        for (projection in projections + projections.reversed()) {
            scene.changeProjection(projection)
            val fresh = MovingItems(1000)
            scene(fresh, projection)
            fill(fresh, Random(seed))
            assertTrue(fresh.records.contentEquals(changed.records), projection.name)
        }
    }

    @Test
    fun updatesJustAfterAChangeAreKept() {
        val items = MovingItems(10)
        val scene = scene(items)
        items.setColor(4, 0xFF0000)
        items.update(4, 29.0, 41.0, 0f, 0f, 1000)
        scene.changeProjection(PolarStereographic.ARCTIC)
        items.update(4, 30.0, 70.0, 0f, 0f, 2000)
        scene.changeProjection(WebMercator)
        assertEquals(30.0, items.longitude(4))
        assertEquals(2000, items.records[4 * MovingItems.RECORD_SIZE + MovingItems.TIME])
    }

    @Test
    fun itemsKeepMovingAtTheirRealSpeedInEveryProjection() {
        for (projection in projections) {
            val items = MovingItems(1)
            val scene = scene(items, projection)
            val latitude = if (projection == PolarStereographic.ANTARCTIC) -70.0 else 70.0
            items.setColor(0, 0xFFFFFF)
            items.update(0, 28.0, latitude, 30f, 300f, 0)
            // 300 m/s for 10 s, compared with a point 3 km away on course 30 degrees.
            val east = 3000 * 0.5 / (6378137.0 / kotlin.math.sqrt(1 - 0.00669438 * 0.883022) * 0.342020)
            val north = 3000 * 0.8660254 / 6392033.0
            val degrees = 180 / kotlin.math.PI
            val expected = projection.forward(doubleArrayOf(28.0 + east * degrees, latitude + north * degrees))
            val record = items.records
            val x = record[MovingItems.X] + Float.fromBits(record[MovingItems.VELOCITY_X]) * 10.0
            val y = record[MovingItems.Y] + Float.fromBits(record[MovingItems.VELOCITY_Y]) * 10.0
            val error = hypot(x - scene.grid.toUnitsX(expected[0]), y - scene.grid.toUnitsY(expected[1]))
            assertTrue(error / scene.grid.unitsPerMetre < 10.0, "${projection.name}: off by $error units")
        }
    }

    @Test
    fun itemsOutsideTheProjectionAreHiddenAndComeBack() {
        val items = MovingItems(1)
        val scene = scene(items)
        items.setColor(0, 0x336699)
        items.update(0, 10.0, -50.0, 0f, 0f, 0)
        scene.changeProjection(PolarStereographic.ARCTIC)
        assertEquals(0, items.records[MovingItems.COLOR])
        scene.changeProjection(WebMercator)
        assertEquals(0xFF996633.toInt(), items.records[MovingItems.COLOR])
    }

    @Test
    fun theViewKeepsItsPlaceAndScale() {
        val view = MapView(WebMercator, 1000, 800)
        view.lookAt(29.0, 60.0, 200.0)
        view.changeProjection(PolarStereographic.ARCTIC)
        val center = view.toGeographic(500.0, 400.0)
        assertTrue(abs(center[0] - 29.0) < 1e-9 && abs(center[1] - 60.0) < 1e-9)
        view.changeProjection(WebMercator)
        assertTrue(abs(view.metresPerPixel - 200.0) < 1e-3, "scale became ${view.metresPerPixel}")
        view.changeProjection(PolarStereographic.ANTARCTIC)
        assertTrue(abs(view.toGeographic(500.0, 400.0)[1] + 90.0) < 1e-9, "shows all of the Antarctic")
    }

    @Test
    fun theScaleStaysWhereAProjectionStretchesTheMap() {
        val view = MapView(WebMercator, 1000, 800)
        for (latitude in listOf(5.0, 41.0, -75.0)) {
            view.changeProjection(WebMercator)
            view.lookAt(29.0, latitude, 200.0)
            for (projection in listOf(LambertCylindrical(), Equirectangular, PolarStereographic.ups(latitude >= 0), LambertConformalConic.around(20.0, latitude), AzimuthalEquidistant(0.0, 10.0), Mercator(), Gnomonic(20.0, latitude / 2), WebMercator)) {
                view.changeProjection(projection)
                val center = view.toGeographic(500.0, 400.0)
                assertTrue(abs(center[1] - latitude) < 1e-9, "${projection.name} moved to ${center[1]}")
            }
            assertEquals(200.0, view.metresPerPixel, 0.01)
        }
    }

    @Test
    fun aViewBesideTheMapFindsTheWayBack() {
        val cone = LambertConformalConic.around(29.0, 41.0)
        for (projection in listOf(cone, AzimuthalEquidistant(29.0, 41.0))) for (next in listOf(WebMercator, null)) {
            val view = MapView(projection, 1000, 800)
            view.zoom(4.0, 500.0, 400.0)
            // Into the gap of the fan, or the corner beside the round map.
            view.pan(if (projection === cone) 0.0 else 1e5, 1e5)
            assertTrue(view.toGeographic(500.0, 400.0)[0].isNaN(), projection.name)
            assertTrue(!projection.forward(view.middle())[0].isNaN(), projection.name)
            if (next != null) view.changeProjection(next) else view.enterGlobe()
            assertTrue(!view.toGeographic(500.0, 400.0)[0].isNaN(), projection.name)
        }
    }

    @Test
    fun aViewOfThePoleKeepsItsScale() {
        val view = MapView(PolarStereographic.ARCTIC, 1000, 800)
        view.lookAt(0.0, 90.0, 1000.0)
        view.changeProjection(LambertCylindrical())
        assertTrue(view.metresPerPixel in 500.0..2000.0, "scale became ${view.metresPerPixel}")
        view.changeProjection(PolarStereographic.ARCTIC)
        assertEquals(1000.0, view.metresPerPixel, 1.0)
    }

    @Test
    fun aZoomedOutViewStaysZoomedOutWhenTheScreenChanges() {
        val view = MapView(WebMercator, 1000, 800)
        view.resize(500, 1000)
        assertTrue(view.isZoomedOut)
        assertEquals(WebMercator.bounds.width / 500, view.metresPerPixel)
        view.lookAt(29.0, 41.0, 100.0)
        view.resize(1000, 1000)
        assertEquals(100.0, view.metresPerPixel)
    }

    @Test
    fun zoomKeepsThePlaceUnderThePointer() {
        val view = MapView(WebMercator, 1000, 800)
        view.lookAt(29.0, 41.0, 5000.0)
        val before = view.toGeographic(900.0, 100.0)
        view.zoom(3.0, 900.0, 100.0)
        val after = view.toGeographic(900.0, 100.0)
        assertTrue(abs(before[0] - after[0]) < 1e-9 && abs(before[1] - after[1]) < 1e-9)
    }

    @Test
    fun anAreaOfAnotherProjectionFillsTheScreen() {
        val view = MapView(WebMercator, 1000, 800)
        val utm = TransverseMercator.utm(35, north = true)
        assertTrue(view.showArea(Bounds(400_000.0, 4_500_000.0, 600_000.0, 4_600_000.0), utm))
        val center = view.toGeographic(500.0, 400.0)
        assertTrue(abs(center[0] - 27.0) < 0.01 && abs(center[1] - 41.1) < 0.1, center.joinToString())
        // 200 km on the ground are about 265 km in Web Mercator at this latitude.
        assertTrue(view.metresPerPixel in 260.0..270.0, "${view.metresPerPixel}")
        view.changeProjection(PolarStereographic.ANTARCTIC)
        assertTrue(!view.showArea(Bounds(400_000.0, 4_500_000.0, 600_000.0, 4_600_000.0), utm))
    }

    @Test
    fun longLinesFollowTheCurveOfTheProjection() {
        // The 80th parallel is a circle around the pole.
        val parallel = LineLayer(line(-180.0, 80.0, 0.0, 80.0, 180.0, 80.0), 0, 1f)
        val scene = MapScene(MapView(PolarStereographic.ARCTIC, 100, 100), listOf(parallel), MovingItems(0))
        val radius = PolarStereographic.ARCTIC.forward(doubleArrayOf(0.0, 80.0)).let { hypot(it[0], it[1]) }
        assertTrue(parallel.segmentCount > 100)
        for (i in 0 until parallel.segmentCount) {
            val x = (parallel.segments[i * 4].toDouble() + parallel.segments[i * 4 + 2]) / 2
            val y = (parallel.segments[i * 4 + 1].toDouble() + parallel.segments[i * 4 + 3]) / 2
            val error = abs(hypot(x, y) / scene.grid.unitsPerMetre - radius)
            assertTrue(error < 21.0, "$error m from the circle")
        }
    }

    @Test
    fun linesStopNearTheEdgeOfTheMap() {
        val meridian = LineLayer(line(10.0, -60.0, 10.0, 60.0), 0, 1f)
        val scene = MapScene(MapView(PolarStereographic.ARCTIC, 100, 100), listOf(meridian), MovingItems(0))
        val equator = scene.grid.toUnitsX(PolarStereographic.ARCTIC.bounds.maxX)
        val longest = (0 until meridian.segmentCount).maxOf {
            hypot(meridian.segments[it * 4].toDouble(), meridian.segments[it * 4 + 1].toDouble())
        }
        assertTrue(longest / equator in 0.995..1.000001, "the line ends at ${longest / equator} of the radius")
    }

    @Test
    fun cutLinesOfTheMapDataAreNotDrawn() {
        val layer = LineLayer(line(180.0, 60.0, 180.0, 70.0, -180.0, 70.0, -90.0, 90.0, 180.0, 90.0), 0, 1f)
        MapScene(MapView(PolarStereographic.ARCTIC, 100, 100), listOf(layer), MovingItems(0))
        val withoutCuts = LineLayer(line(-180.0, 70.0, -90.0, 90.0), 0, 1f)
        MapScene(MapView(PolarStereographic.ARCTIC, 100, 100), listOf(withoutCuts), MovingItems(0))
        assertEquals(withoutCuts.segmentCount, layer.segmentCount)
    }

    @Test
    fun linesTakeTheShortWayAcrossLongitude180() {
        for (projection in listOf(WebMercator, PolarStereographic.ARCTIC)) {
            for (layer in listOf(line(179.0, 60.0, -179.0, 60.0), line(-179.0, 60.0, 179.0, 60.0)).map { LineLayer(it, 0, 1f) }) {
                val scene = MapScene(MapView(projection, 100, 100), listOf(layer), MovingItems(0))
                val length = (0 until layer.segmentCount).sumOf {
                    // The subtraction wraps around, as it does on the graphics card.
                    val x = layer.segments[it * 4 + 2] - layer.segments[it * 4]
                    val y = layer.segments[it * 4 + 3] - layer.segments[it * 4 + 1]
                    hypot(x.toDouble(), y.toDouble())
                } / scene.grid.unitsPerMetre
                assertTrue(length in 80_000.0..250_000.0, "${projection.name}: $length m")
            }
        }
    }

    @Test
    fun theWorldWrapsAroundInWebMercator() {
        val view = MapView(WebMercator, 1000, 800)
        view.lookAt(179.9, 0.0, 1000.0)
        val items = MovingItems(1)
        val scene = MapScene(view, emptyList(), items)
        items.setColor(0, 0xFFFFFF)
        items.update(0, -179.9, 0.0, 0f, 0f, 0)
        val mesh = MeshBuilder(scene)
        assertEquals(1, mesh.buildItems(0, 10f))
        // 0.2 degrees at 1 km per pixel is about 22 pixels to the right of the middle.
        assertTrue(abs(mesh.positions[2] - 522.3f) < 0.5f, "the tip is at ${mesh.positions[2]}")
    }
}
