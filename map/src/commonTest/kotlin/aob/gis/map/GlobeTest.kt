package aob.gis.map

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
import aob.gis.projection.TransverseMercator
import aob.gis.projection.WebMercator
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GlobeTest {
    private val view = MapView(WebMercator, 1000, 800)

    private fun scene(items: MovingItems = MovingItems(0), lines: List<LineLayer> = emptyList()) = MapScene(view, lines, items)

    private fun MapScene.showGlobeAt(longitude: Double, latitude: Double, metresPerPixel: Double) {
        showGlobe()
        view.lookAt(longitude, latitude, metresPerPixel)
    }

    @Test
    fun aPlaceIsWhereItIsOnABall() {
        scene().showGlobeAt(20.0, 40.0, 16_000.0)
        val radius = 6378137.0 / 16_000
        val radians = PI / 180
        for ((longitude, latitude) in listOf(20.0 to 40.0, 60.0 to 10.0, -30.0 to 70.0, 25.0 to 89.0)) {
            val pixel = view.toPixel(longitude, latitude)
            val east = (longitude - 20) * radians
            val x = cos(latitude * radians) * sin(east)
            val y = sin(latitude * radians) * cos(40 * radians) - cos(latitude * radians) * sin(40 * radians) * cos(east)
            assertEquals(500 + x * radius, pixel[0], 1e-6)
            assertEquals(400 - y * radius, pixel[1], 1e-6)
        }
        assertTrue(view.toPixel(-160.0, -40.0)[0].isNaN(), "the far side can't be seen")
        assertTrue(view.toGeographic(5.0, 5.0)[0].isNaN(), "space has no longitude")
    }

    @Test
    fun pixelsAndPlacesMatchAtEveryScale() {
        val scene = scene()
        for (latitude in listOf(-89.99, -60.0, 0.0, 41.0, 90.0)) for (scale in listOf(15_000.0, 1000.0, 10.0, 0.05)) {
            scene.showGlobeAt(179.99, latitude, scale)
            for ((x, y) in listOf(500.0 to 400.0, 620.0 to 300.0, 300.0 to 650.0)) {
                val place = view.toGeographic(x, y)
                val back = view.toPixel(place[0], place[1])
                assertEquals(x, back[0], 0.01, "$latitude, $scale")
                assertEquals(y, back[1], 0.01, "$latitude, $scale")
            }
        }
    }

    @Test
    fun theChangeStartsAndEndsWithTheFlatMap() {
        val flats = listOf(
            WebMercator to (29.0 to 41.0), Equirectangular to (29.0 to 41.0), LambertCylindrical(30.0) to (29.0 to 41.0),
            TransverseMercator.utmFor(29.0, 41.0) to (29.0 to 41.0), PolarStereographic.ARCTIC to (100.0 to 75.0),
            PolarStereographic.ANTARCTIC to (100.0 to -75.0),
            LambertConformalConic.around(29.0, 41.0) to (29.0 to 41.0), LambertConformalConic.around(29.0, 41.0) to (-60.0 to 20.0),
            LambertConformalConic.around(170.0, -41.0) to (-120.0 to -30.0),
            AzimuthalEquidistant(29.0, 41.0) to (29.0 to 41.0), AzimuthalEquidistant(29.0, 41.0) to (-60.0 to 20.0),
            AzimuthalEquidistant(29.0, 41.0) to (120.0 to 80.0), AzimuthalEquidistant(-170.0, -80.0) to (100.0 to 5.0),
            Mercator() to (29.0 to 41.0), Gnomonic(29.0, 41.0) to (29.0 to 41.0), Gnomonic(29.0, 41.0) to (-10.0 to 55.0),
            Gnomonic(-170.0, -80.0) to (100.0 to -50.0),
        )
        for ((flat, center) in flats) {
            val view = MapView(flat, 1000, 800)
            val scene = MapScene(view, emptyList(), MovingItems(0))
            view.lookAt(center.first, center.second, 2_000.0)
            val places = listOf(0.0 to 0.0, 4.0 to 2.0, -3.0 to -4.0).map { (x, y) -> center.first + x to center.second + y }
            val before = places.map { view.toPixel(it.first, it.second) }
            scene.showGlobe(1000)
            scene.advanceGlobe(5000)
            fun compare(message: String) = places.zip(before).forEach { (place, pixel) ->
                val now = view.toPixel(place.first, place.second)
                assertEquals(0.0, hypot(now[0] - pixel[0], now[1] - pixel[1]), 3.0, "${flat.name} $message")
            }
            compare("at the start")
            assertTrue(view.isGlobe)
            scene.advanceGlobe(6000)
            assertEquals(1.0, view.globeBend)
            scene.changeProjection(flat, 1000)
            assertFalse(scene.showsGlobe)
            scene.advanceGlobe(7000)
            scene.advanceGlobe(7999)
            compare("just before the end")
            scene.advanceGlobe(8000)
            assertFalse(view.isGlobe)
            compare("at the end")
            assertEquals(0.0, abs(before[0][0] - view.toPixel(places[0].first, places[0].second)[0]), 1e-3)
        }
    }

    @Test
    fun aWholeMapBecomesAWholeGlobeAndBack() {
        val scene = scene()
        val whole = view.metresPerPixel
        scene.showGlobe(1000)
        for (now in 0..1000 step 100) scene.advanceGlobe(now)
        assertTrue(view.isZoomedOut)
        assertTrue(2 * view.globeRadius in 600.0..800.0)
        view.pan(300.0, 100.0)
        scene.changeProjection(WebMercator, 1000)
        for (now in 2000..3000 step 100) scene.advanceGlobe(now)
        assertEquals(whole, view.metresPerPixel, 1e-6)
        assertEquals(0.0, view.centerX, 1.0)
    }

    @Test
    fun theUserCanMoveTheMapDuringTheChange() {
        val scene = scene()
        view.lookAt(10.0, 50.0, 1000.0)
        scene.showGlobe(1000)
        scene.advanceGlobe(0)
        scene.advanceGlobe(300)
        view.pan(-500.0, 0.0)
        val longitude = view.toGeographic(500.0, 400.0)[0]
        assertTrue(longitude > 11)
        scene.advanceGlobe(600)
        // The other way, before it was finished.
        scene.changeProjection(WebMercator, 1000)
        scene.advanceGlobe(700)
        scene.advanceGlobe(1700)
        assertFalse(view.isGlobe)
        assertEquals(longitude, view.toGeographic(500.0, 400.0)[0], 1e-6)
    }

    @Test
    fun zoomingKeepsThePlaceUnderThePointer() {
        scene().showGlobeAt(20.0, 40.0, 5_000.0)
        val place = view.toGeographic(700.0, 300.0)
        view.zoom(1.5, 700.0, 300.0)
        val pixel = view.toPixel(place[0], place[1])
        assertEquals(700.0, pixel[0], 0.5)
        assertEquals(300.0, pixel[1], 0.5)
    }

    @Test
    fun itemsOnTheFarSideAreNotFound() {
        val items = MovingItems(3)
        for ((item, longitude) in listOf(0.0, 80.0, 180.0).withIndex()) {
            items.setColor(item, 0xFFFFFF)
            items.update(item, longitude, 0.0, 90f, 100f, 0)
        }
        val scene = scene(items)
        scene.showGlobe()
        assertEquals(0, scene.itemAt(500f, 400f, 0, 5f))
        val place = ScreenPlacement(scene, 0)
        assertTrue(place.locate(1, 0f))
        place.locateHeading(items.records, MovingItems.RECORD_SIZE)
        assertEquals(1f, place.headingX, 1e-3f)
        assertFalse(place.locate(2, 0f))
    }

    @Test
    fun movingItemsAreAsFastAsInAnyProjection() {
        val items = MovingItems(1)
        items.setColor(0, 0xFFFFFF)
        items.update(0, 29.0, 60.0, 45f, 250f, 0)
        val scene = scene(items)
        scene.showGlobeAt(29.0, 60.0, 10.0)
        val place = ScreenPlacement(scene, 4000)
        place.locate(0, 1000f)
        // A thousand metres, and the ball differs a little from the ellipsoid.
        assertEquals(100f, hypot(place.x - 500, place.y - 400), 0.5f)
        assertEquals(1f, (400 - place.y) / (place.x - 500), 0.01f)
    }

    @Test
    fun aCrowdedGlobeDrawsTheTopItemOfEachPlace() {
        val random = Random(3)
        val items = MovingItems(120_000)
        for (item in 0 until items.capacity) {
            items.setColor(item, 0xFFFFFF)
            items.update(item, random.nextDouble(-180.0, 180.0), kotlin.math.asin(random.nextDouble(-1.0, 1.0)) * 180 / PI, 0f, 0f, 0)
        }
        val scene = scene(items)
        for (center in listOf(0.0, 50.0, 90.0)) for (scale in listOf(18_000.0, 5_000.0)) {
            scene.showGlobeAt(-179.0, center, scale)
            scene.refreshItems(0, 12f, 1f)
            val visible = scene.visibleItems
            val drawn = visible.items.take(visible.count)
            assertTrue(drawn.size in 1000..60_000, "${drawn.size}")
            // Every item on the screen lies under or next to one that is drawn.
            val squares = HashSet<Int>()
            val place = ScreenPlacement(scene, 0)
            for (item in drawn) if (place.locate(item, 20f)) squares += (place.y / 20).toInt() * 1000 + (place.x / 20).toInt()
            for (item in 0 until items.capacity step 7) {
                if (!place.locate(item, -20f)) continue
                val column = (place.x / 20).toInt()
                val row = (place.y / 20).toInt()
                assertTrue((-1..1).any { y -> (-1..1).any { x -> (row + y) * 1000 + column + x in squares } })
            }
        }
    }

    @Test
    fun groupsKeepTheirDistanceOnTheGlobe() {
        val random = Random(3)
        val items = MovingItems(5000)
        for (item in 0 until items.capacity) {
            items.setColor(item, 0xFFFFFF)
            items.update(item, random.nextDouble(-180.0, 180.0), random.nextDouble(55.0, 75.0), 0f, 0f, 0)
        }
        val scene = scene(items)
        val clustering = ItemClustering().also { scene.clustering = it }
        scene.showGlobeAt(0.0, 65.0, 8_000.0)
        scene.refreshItems(0, 12f, 1f)
        val markers = (0 until clustering.groupCount).map { clustering.screenX(it, 0) to clustering.screenY(it, 0) }
            .filter { !it.first.isNaN() && hypot(it.first - 500, it.second - 400) < 300 }
        assertTrue(markers.size in 10..60, "${markers.size}")
        for (a in markers.indices) for (b in 0 until a) {
            assertTrue(hypot(markers[a].first - markers[b].first, markers[a].second - markers[b].second) > 45)
        }
        assertEquals(5000, (0 until clustering.groupCount).sumOf { clustering.itemCount(it) } + clustering.singleCount)
        // Close to a pole, the cells must not run out of memory.
        scene.showGlobeAt(0.0, 90.0, 1.0)
        scene.refreshItems(1000, 12f, 1f)
    }

    @Test
    fun longLinesFollowTheBall() {
        val line = GeometryBuilder().apply {
            beginGeometry(GeometryType.LINE_STRING)
            beginPart(PartType.LINE_STRING)
            beginRing()
            point(0.0, 50.0)
            point(40.0, 50.0)
        }.build()
        val layer = LineLayer(line, 0xFFFFFF, 1f)
        val scene = scene(lines = listOf(layer))
        val flat = layer.segmentCount
        scene.showGlobe()
        assertTrue(layer.segmentCount >= 160)
        scene.changeProjection(WebMercator)
        assertEquals(flat, layer.segmentCount)
    }

    @Test
    fun largeAreasBendWithTheBallAndCanBeHit() {
        val shapes = ShapeLayer()
        val scene = scene()
        scene.addShapes(shapes)
        val area = shapes.add(Shape(PolygonForm(listOf(doubleArrayOf(-30.0, 10.0, 30.0, 10.0, 30.0, 50.0, -30.0, 50.0))), ShapeStyle(fillOpacity = 0.5f)))
        scene.showGlobeAt(0.0, 30.0, 15_000.0)
        assertEquals(area, scene.shapeAt(shapes, 500f, 400f, 2f))
        assertEquals(-1, scene.shapeAt(shapes, 500f, 60f, 2f))
        var longest = 0.0
        for (record in 0 until shapes.recordCount) {
            val at = record * ShapeTessellator.RECORD_SIZE
            if (shapes.records[at + ShapeTessellator.KIND] and ShapeTessellator.TYPE_MASK != ShapeTessellator.TRIANGLE) continue
            longest = maxOf(longest, abs(shapes.records[at + 3].toDouble() - shapes.records[at + 1]) * GlobeCamera.RADIANS_PER_UNIT)
        }
        assertTrue(longest < 0.06, "$longest")
        view.lookAt(180.0, -30.0)
        assertEquals(-1, scene.shapeAt(shapes, 500f, 400f, 2f), "it is on the far side")
    }

    @Test
    fun aMapAroundAPoleBendsWithoutTurning() {
        for (flat in listOf(PolarStereographic.ARCTIC, PolarStereographic.ANTARCTIC)) {
            val view = MapView(flat, 1000, 800)
            view.showAll()
            val latitude = if (flat.isNorth) 60.0 else -60.0
            val before = view.toPixel(flat.centralMeridian, latitude)
            MapScene(view, emptyList(), MovingItems(0)).showGlobe()
            val after = view.toPixel(flat.centralMeridian, latitude)
            assertEquals(500.0, before[0], 0.01)
            assertEquals(500.0, after[0], 0.01)
            assertTrue((before[1] > 400) == (after[1] > 400), "the map is upside down")
        }
    }

    @Test
    fun aStripStaysAStripWhenItBeginsToBend() {
        val view = MapView(TransverseMercator.utm(31, north = true), 1000, 800)
        view.showAll()
        val scene = MapScene(view, emptyList(), MovingItems(0))
        scene.showGlobe(1000)
        scene.advanceGlobe(0)
        val camera = GlobeCamera(view)
        val radians = PI / 180
        assertTrue(camera.locate(39 * radians, 0.0))
        assertFalse(camera.locate(41 * radians, 0.0))
        scene.advanceGlobe(1000)
        assertTrue(GlobeCamera(view).locate(80 * radians, 0.0))
    }
}
