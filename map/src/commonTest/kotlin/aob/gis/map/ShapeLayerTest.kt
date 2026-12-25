package aob.gis.map

import aob.gis.projection.AzimuthalEquidistant
import aob.gis.projection.Equirectangular
import aob.gis.projection.Geodesic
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
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ShapeLayerTest {
    private val projections = listOf(
        WebMercator, Equirectangular, TransverseMercator.utm(35, true), TransverseMercator.utm(1, false),
        PolarStereographic.ARCTIC, PolarStereographic.ANTARCTIC, LambertCylindrical(),
        LambertConformalConic.around(29.0, 41.0), LambertConformalConic.around(-170.0, -70.0),
        AzimuthalEquidistant(29.0, 41.0), AzimuthalEquidistant(179.0, -20.0), AzimuthalEquidistant(-100.0, 90.0),
        Mercator(), Gnomonic(29.0, 41.0), Gnomonic(179.0, -20.0),
    )
    private val noOutline = ShapeStyle(lineWidth = 0f)

    private fun scene(projection: Projection, vararg layers: ShapeLayer) =
        MapScene(MapView(projection, 1000, 800), emptyList(), MovingItems(0)).also { layers.forEach(it::addShapes) }

    /** Counts the triangles over a place, as the graphics card would. */
    private fun trianglesAt(layer: ShapeLayer, scene: MapScene, longitude: Double, latitude: Double): Int {
        val point = doubleArrayOf(longitude, latitude)
        scene.view.projection.forward(point, 0, point, 0, 1)
        val x = WorldGrid.wrap(scene.grid.toUnitsX(point[0]))
        val y = scene.grid.toUnitsY(point[1])
        var count = 0
        for (record in 0 until layer.recordCount) {
            val at = record * ShapeTessellator.RECORD_SIZE
            if (layer.records[at + ShapeTessellator.KIND] and 3 != ShapeTessellator.TRIANGLE) continue
            val right = (x - layer.records[at]).toUInt().toDouble()
            val xs = DoubleArray(3) { (layer.records[at + 2 * it] - layer.records[at]).toDouble() - right }
            if (!scene.view.projection.wrapsAround) for (i in 0..2) xs[i] = layer.records[at + 2 * i].toDouble() - x
            val ys = DoubleArray(3) { layer.records[at + 2 * it + 1] - y }
            val sides = List(3) { val j = (it + 1) % 3; xs[it] * ys[j] - xs[j] * ys[it] }
            if (sides.all { it > 0 } || sides.all { it < 0 }) count++
        }
        return count
    }

    /** Compares a filled form with a test that knows nothing about projections. */
    private fun checkInside(
        form: ShapeForm, name: String, projections: List<Projection> = this.projections, isInside: (Double, Double) -> Boolean?,
    ) {
        val random = Random(1)
        for (projection in projections) {
            val layer = ShapeLayer()
            val scene = scene(projection, layer)
            layer.add(Shape(form, noOutline))
            layer.update()
            var tested = 0
            var insides = 0
            while (tested < 1500) {
                val longitude = random.nextDouble(projection.area.minX, projection.area.maxX)
                val latitude = random.nextDouble(projection.area.minY, projection.area.maxY)
                if (projection.forward(doubleArrayOf(longitude, latitude))[0].isNaN()) continue
                val normal = degreesBetween(0.0, longitude)
                val expected = isInside(normal, latitude) ?: continue
                tested++
                if (expected) insides++
                assertEquals(
                    if (expected) 1 else 0, trianglesAt(layer, scene, longitude, latitude),
                    "$name in ${projection.name} at $normal, $latitude",
                )
            }
        }
    }

    private fun checkSector(form: SectorForm, name: String, on: List<Projection> = projections) = checkInside(form, name, on) { longitude, latitude ->
        val way = Geodesic.between(form.longitude, form.latitude, longitude, latitude)
        val turn = (way.bearing - form.startBearing).mod(360.0)
        val margin = form.outerRadius * 0.01
        when {
            abs(way.distance - form.outerRadius) < margin || abs(way.distance - form.innerRadius) < margin -> null
            form.sweep < 360 && (abs(turn - form.sweep) < 1.5 || turn < 1.5 || turn > 358.5) -> null
            else -> way.distance < form.outerRadius && way.distance > form.innerRadius && turn < form.sweep
        }
    }

    @Test
    fun circlesCoverTheRightPlacesInEveryProjection() {
        val places = listOf(
            27.0 to 41.0, 179.0 to -20.0, -178.0 to 66.0, 12.0 to 89.0, -100.0 to -80.0, 60.0 to 2.0, 27.0 to 50.0,
        )
        for ((longitude, latitude) in places) for (radius in listOf(1_500_000.0, 5_500_000.0)) {
            checkSector(SectorForm(longitude, latitude, 0.0, radius, 0.0, 360.0), "circle $longitude $latitude $radius")
        }
    }

    @Test
    fun ringsAndSectorsCoverTheRightPlacesInEveryProjection() {
        for ((longitude, latitude) in listOf(27.0 to 41.0, 179.0 to 85.0, -60.0 to -88.0)) {
            checkSector(SectorForm(longitude, latitude, 2_000_000.0, 5_000_000.0, 0.0, 360.0), "ring $longitude $latitude")
            checkSector(SectorForm(longitude, latitude, 1_000_000.0, 5_000_000.0, 300.0, 100.0), "sector $longitude $latitude")
        }
    }

    @Test
    fun polygonsWithHolesCoverTheRightPlacesInEveryProjection() {
        // Edges between longitudes and latitudes, on both sides of 180.
        val outer = doubleArrayOf(150.0, 10.0, -140.0, 10.0, -140.0, 75.0, 150.0, 75.0, 150.0, 10.0)
        val hole = doubleArrayOf(-170.0, 30.0, -170.0, 60.0, 170.0, 60.0, 170.0, 30.0)
        checkInside(PolygonForm(listOf(outer, hole)), "polygon") { longitude, latitude ->
            val x = longitude.mod(360.0)
            val edges = listOf(abs(x - 150), abs(x - 220), abs(x - 170), abs(x - 190), abs(latitude - 10), abs(latitude - 75), abs(latitude - 30), abs(latitude - 60))
            if (edges.any { it < 0.2 }) null
            else x in 150.0..220.0 && latitude in 10.0..75.0 && !(x in 170.0..190.0 && latitude in 30.0..60.0)
        }
    }

    @Test
    fun areasAtTheEdgeOfADiscOrAFanEndThere() {
        val ending = projections.filter { it is AzimuthalEquidistant || it is Gnomonic || it is PolarStereographic || it is LambertConformalConic }
        // Around the opposite side of the earth from 29, 41, which the round map leaves out.
        checkSector(SectorForm(-151.0, -41.0, 0.0, 8_000_000.0, 0.0, 360.0), "opposite circle", ending)
        checkSector(SectorForm(-151.0, -41.0, 0.0, 3_000_000.0, 0.0, 360.0), "hidden circle", ending)
        checkSector(SectorForm(-151.0, -41.0, 3_000_000.0, 8_000_000.0, 0.0, 360.0), "ring with a hidden hole", ending)
        checkSector(SectorForm(-151.0, -41.0, 6_000_000.0, 9_000_000.0, 0.0, 360.0), "ring", ending)
        checkSector(SectorForm(-151.0, -41.0, 2_000_000.0, 9_000_000.0, 100.0, 200.0), "sector", ending)
        // This one used to take a minute on a fan.
        checkSector(SectorForm(-43.8, -46.1, 0.0, 7_185_000.0, 0.0, 360.0), "southern circle", ending)
        checkSector(SectorForm(-120.0, -60.0, 4_000_000.0, 9_900_000.0, 0.0, 360.0), "ring across the edge", ending)
    }

    @Test
    fun editsGiveTheSameRecordsAsAFreshLayer() {
        val random = Random(11)
        fun shape(): Shape {
            val x = random.nextDouble(-180.0, 180.0)
            val y = random.nextDouble(-70.0, 70.0)
            val style = ShapeStyle(lineRgb = random.nextInt(0xFFFFFF))
            return when (random.nextInt(4)) {
                0 -> Shape(PointForm(x, y), style)
                1 -> Shape(EllipseForm(x, y, 1e5, 2e5, 30.0), style)
                2 -> Shape(LineForm(doubleArrayOf(x, y, x + 1, y + 1, x + 2, y)), style.copy(endArrow = true))
                else -> Shape(PolygonForm(x, y, x + 1, y, x + 1, y + 1), style)
            }
        }
        val layer = ShapeLayer()
        val scene = scene(WebMercator, layer)
        // What a graphics card would have after every upload.
        var uploaded = IntArray(0)
        repeat(400) { round ->
            repeat(random.nextInt(1, 4)) {
                val ids = layer.ids
                when (if (ids.isEmpty()) 0 else random.nextInt(7)) {
                    0, 1 -> layer.add(shape())
                    2 -> layer[ids.random(random)] = shape()
                    3 -> ids.random(random).let { layer[it] = layer[it]!!.copy(style = ShapeStyle(lineRgb = round)) }
                    4 -> if (ids.size > 12) layer.remove(ids.random(random))
                    5 -> layer.move(ids.random(random), random.nextInt(ids.size))
                    else -> ids.random(random).let { layer.setHidden(it, !layer.isHidden(it)) }
                }
            }
            if (round % 50 == 49) scene.changeProjection(projections[round / 50 % projections.size])
            layer.update()
            if (uploaded.size != layer.records.size) {
                uploaded = layer.records.copyOf()
            } else {
                val size = ShapeTessellator.RECORD_SIZE
                layer.records.copyInto(uploaded, layer.changedFrom * size, layer.changedFrom * size, layer.changedTo * size)
            }
            layer.clearChanges()

            val fresh = ShapeLayer()
            scene(scene.view.projection, fresh)
            for (id in layer.ids) fresh.add(layer[id]!!).let { fresh.setHidden(it, layer.isHidden(id)) }
            fresh.update()
            assertEquals(fresh.recordCount, layer.recordCount)
            val used = layer.recordCount * ShapeTessellator.RECORD_SIZE
            assertContentEquals(fresh.records.copyOf(used), uploaded.copyOf(used), "round $round")
        }
    }

    @Test
    fun aRemovedShapeCanComeBackAtItsPlace() {
        val layer = ShapeLayer()
        val shape = Shape(PointForm(1.0, 2.0))
        val ids = List(3) { layer.add(shape) }
        assertTrue(layer.remove(ids[1]))
        assertFalse(layer.remove(ids[1]))
        layer.insert(ids[1], shape, 1)
        assertEquals(ids, layer.ids)
        assertEquals(ids.max() + 1, layer.add(shape))
    }

    @Test
    fun theTopmostShapeIsHitOnItsLineOrFilledInside() {
        for (center in listOf(29.0, 180.0, -180.0)) {
            val layer = ShapeLayer()
            val scene = scene(WebMercator, layer)
            scene.view.lookAt(center, 41.0, 500.0)
            val below = layer.add(Shape(EllipseForm(center, 41.0, 100_000.0)))
            val empty = layer.add(Shape(EllipseForm(center, 41.0, 30_000.0), ShapeStyle(fillOpacity = 0f)))
            assertEquals(below, scene.shapeAt(layer, 500f, 400f, 3f))
            // 30 km are about 80 pixels here.
            assertEquals(empty, scene.shapeAt(layer, 500f + 79.6f, 400f, 3f))
            assertEquals(below, scene.shapeAt(layer, 500f + 200f, 400f, 3f))
            assertEquals(-1, scene.shapeAt(layer, 500f + 300f, 400f, 3f))
            layer.setHidden(below, true)
            assertEquals(-1, scene.shapeAt(layer, 500f, 400f, 3f))
        }
    }

    @Test
    fun linesStopWhereTheMapStops() {
        val layer = ShapeLayer()
        scene(PolarStereographic.ARCTIC, layer)
        layer.add(Shape(LineForm(doubleArrayOf(10.0, -60.0, 10.0, 60.0)), ShapeStyle(startArrow = true, endArrow = true)))
        layer.update()
        val kinds = List(layer.recordCount) { layer.records[it * ShapeTessellator.RECORD_SIZE + ShapeTessellator.KIND] }
        assertEquals(1, kinds.count { it and 3 == ShapeTessellator.ARROW }, "the start is off the map")
        assertEquals(0, kinds.count { it and ShapeTessellator.START_ARROW != 0 })
        assertEquals(1, kinds.count { it and ShapeTessellator.END_ARROW != 0 })
    }

    @Test
    fun rectanglesHaveTheirCornersWhereTheyWereDrawn() {
        val random = Random(5)
        repeat(100) {
            val x = random.nextDouble(-180.0, 180.0)
            val y = random.nextDouble(-60.0, 60.0)
            val toX = x + random.nextDouble(-10.0, 10.0)
            val toY = y + random.nextDouble(-10.0, 10.0)
            val form = RectangleForm.between(x, y, toX, toY, random.nextDouble(0.0, 90.0))
            for (corner in listOf(x to y, toX to toY)) {
                val ring = form.rings()[0]
                val nearest = (0 until ring.size / 2).minOf {
                    Geodesic.between(ring[2 * it], ring[2 * it + 1], corner.first, corner.second).distance
                }
                assertTrue(nearest < 0.01, "$nearest m from the corner")
            }
        }
    }

    @Test
    fun corridorsKeepTheirWidth() {
        val points = doubleArrayOf(20.0, 40.0, 25.0, 41.0, 26.0, 38.0, 31.0, 39.0)
        val ring = CorridorForm(points, 40_000.0).rings()[0]
        val line = Shape(LineForm(points), greatCircle = true)
        val layer = ShapeLayer()
        val scene = scene(TransverseMercator.utm(35, true), layer)
        layer.add(line)
        layer.update()
        for (i in 0 until ring.size / 2) {
            val point = doubleArrayOf(ring[2 * i], ring[2 * i + 1])
            scene.view.projection.forward(point, 0, point, 0, 1)
            val x = scene.grid.toUnitsX(point[0])
            val y = scene.grid.toUnitsY(point[1])
            val distance = (0 until layer.recordCount).minOf {
                val at = it * ShapeTessellator.RECORD_SIZE
                val ax = layer.records[at].toDouble()
                val ay = layer.records[at + 1].toDouble()
                val alongX = layer.records[at + 2] - ax
                val alongY = layer.records[at + 3] - ay
                val part = (((x - ax) * alongX + (y - ay) * alongY) / (alongX * alongX + alongY * alongY)).coerceIn(0.0, 1.0)
                hypot(ax + alongX * part - x, ay + alongY * part - y)
            } / scene.grid.unitsPerMetre
            assertTrue(abs(distance - 20_000) < 100, "$distance m at point $i")
        }
    }

    @Test
    fun formsKeepTheirSizeWhenTheyMove() {
        val form = PolygonForm(20.0, 40.0, 22.0, 40.0, 21.0, 42.0)
        val moved = form.moved(doubleArrayOf(21.0, 41.0), doubleArrayOf(-60.0, 70.0))
        for (i in 0..2) {
            val j = (i + 1) % 3
            fun length(ring: DoubleArray) = Geodesic.between(ring[2 * i], ring[2 * i + 1], ring[2 * j], ring[2 * j + 1]).distance
            assertTrue(abs(length(form.rings()[0]) / length(moved.rings()[0]) - 1) < 0.001)
        }
        assertEquals(Shape(form).form, form)
    }

    @Test
    fun textsNeedRoom() {
        val font = object : LabelFont {
            override val lineHeight = 15f
            override val ascent = 12f
            override fun draw(codePoint: Int) = Glyph(IconImage(7, 10, IntArray(70) { -1 }, 0f, 10f), 7f)
        }
        val layer = ShapeLayer(font)
        val scene = scene(WebMercator, layer)
        layer.add(Shape(EllipseForm(29.0, 41.0, 30_000.0), text = "Zone A"))
        scene.view.lookAt(29.0, 41.0, 500.0)
        val mesh = MeshBuilder(scene)
        val nothing = object : ShapePainter {
            override fun fill(triangles: FloatArray, argb: Int, pattern: FillPattern) = Unit
            override fun line(points: FloatArray, argb: Int, width: Float, dash: LineDash) = Unit
        }
        mesh.buildShapes(layer, nothing)
        assertEquals(7, mesh.buildShapeTexts(layer), "a box and a picture for each letter")
        scene.view.lookAt(29.0, 41.0, 5000.0)
        assertEquals(0, mesh.buildShapeTexts(layer))
    }

    @Test
    fun thePainterGetsWholeLinesAndTheirFill() {
        val layer = ShapeLayer()
        val scene = scene(WebMercator, layer)
        scene.view.lookAt(180.0, 0.0, 1000.0)
        layer.add(Shape(RectangleForm(180.0, 0.0, 200_000.0, 100_000.0), ShapeStyle(dash = LineDash.DOTTED)))
        layer.add(Shape(PointForm(0.0, 0.0)))
        var lines = 0
        var area = 0.0
        MeshBuilder(scene).buildShapes(layer, object : ShapePainter {
            override fun fill(triangles: FloatArray, argb: Int, pattern: FillPattern) {
                for (i in triangles.indices step 6) {
                    area += abs(
                        (triangles[i + 2] - triangles[i]) * (triangles[i + 5] - triangles[i + 1]) -
                            (triangles[i + 4] - triangles[i]) * (triangles[i + 3] - triangles[i + 1]),
                    ) / 2
                }
            }

            override fun line(points: FloatArray, argb: Int, width: Float, dash: LineDash) {
                lines++
                assertEquals(LineDash.DOTTED, dash)
                assertEquals(points[0], points[points.size - 2], 0.1f)
                assertEquals(400f, points.filterIndexed { i, _ -> i % 2 == 0 }.min(), 1f)
                assertEquals(600f, points.filterIndexed { i, _ -> i % 2 == 0 }.max(), 1f)
            }
        })
        assertEquals(1, lines)
        assertTrue(abs(area - 20_000) < 300, "$area")
    }

    @Test
    fun takesSeveralShapesAway() {
        val layer = ShapeLayer()
        val scene = scene(Equirectangular, layer)
        val ids = List(5) { layer.add(Shape(PolygonForm(listOf(doubleArrayOf(10.0 * it, 0.0, 10.0 * it + 5, 0.0, 10.0 * it + 5, 5.0))), noOutline)) }
        layer.update()
        layer.removeAll(listOf(ids[1], ids[3], 99))
        layer.update()
        assertEquals(listOf(ids[0], ids[2], ids[4]), layer.ids)
        assertEquals(listOf(1, 0, 1, 0, 1), List(5) { trianglesAt(layer, scene, 10.0 * it + 4, 1.0) })
    }
}
