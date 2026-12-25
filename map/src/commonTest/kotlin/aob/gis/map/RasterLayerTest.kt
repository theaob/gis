package aob.gis.map

import aob.gis.geometry.Bounds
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
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class RasterLayerTest {
    /** Answers at once, and draws nothing. */
    private open class TestSource(override val grid: TileGrid) : TileSource {
        val requests = ArrayList<Triple<Int, Int, Int>>()
        override suspend fun load(zoom: Int, column: Int, row: Int): RasterImage? {
            requests += Triple(zoom, column, row)
            return image(zoom)
        }

        open fun image(zoom: Int): RasterImage? = PixelImage(1, 1, IntArray(1))
    }

    private fun scene(layer: RasterLayer, projection: Projection, width: Int = 1000, height: Int = 800) =
        MapScene(MapView(projection, width, height), emptyList(), MovingItems(0)).apply { addRaster(layer) }

    /** Draws until everything has arrived, and returns the triangles of the last frame. */
    private fun MapScene.draw(layer: RasterLayer): List<Pair<FloatArray, FloatArray>> {
        val mesh = MeshBuilder(this)
        val shapes = ArrayList<Pair<FloatArray, FloatArray>>()
        repeat(100) {
            shapes.clear()
            mesh.buildRaster(layer, 0) { _, corners, picture -> shapes += corners.copyOf() to picture.copyOf() }
        }
        assertEquals(0, layer.loadingTiles)
        return shapes
    }

    /** How many triangles cover a pixel. */
    private fun List<Pair<FloatArray, FloatArray>>.coverage(x: Float, y: Float): Int = sumOf { (corners, _) ->
        (0 until corners.size / 6).count { triangle ->
            fun side(a: Int, b: Int): Float {
                val from = triangle * 6 + 2 * a
                val to = triangle * 6 + 2 * b
                return (corners[to] - corners[from]) * (y - corners[from + 1]) - (corners[to + 1] - corners[from + 1]) * (x - corners[from])
            }
            val sides = listOf(side(0, 1), side(1, 2), side(2, 0))
            sides.all { it > 0 } || sides.all { it < 0 }
        }
    }

    @Test
    fun everyPixelIsCoveredExactlyOnce() {
        for (grid in listOf(TileGrid.webMercator(), TileGrid.geographic())) {
            for (projection in listOf(WebMercator, Equirectangular, TransverseMercator.utm(35, north = true), PolarStereographic.ARCTIC, LambertConformalConic.around(29.0, 41.0), AzimuthalEquidistant(10.0, 41.0), Mercator(), Gnomonic(10.0, 41.0))) {
                val layer = RasterLayer(TestSource(grid))
                val scene = scene(layer, projection)
                scene.view.lookAt(29.3, 60.7, 3111.0)
                val shapes = scene.draw(layer)
                for (x in 3 until 1000 step 37) for (y in 3 until 800 step 41) {
                    val count = shapes.coverage(x + 0.37f, y + 0.41f)
                    assertEquals(1, count, "${projection.name}, pixel $x, $y")
                }
            }
        }
    }

    @Test
    fun anEqualAreaMapIsCoveredExactlyOnce() {
        for (grid in listOf(TileGrid.webMercator(), TileGrid.geographic(), TileGrid.world(LambertCylindrical(30.0)))) {
            val layer = RasterLayer(TestSource(grid))
            val scene = scene(layer, LambertCylindrical())
            scene.view.lookAt(29.3, 40.7, 3111.0)
            val shapes = scene.draw(layer)
            for (x in 3 until 1000 step 37) for (y in 3 until 800 step 41) {
                assertEquals(1, shapes.coverage(x + 0.37f, y + 0.41f), "${grid.projection.name}, pixel $x, $y")
            }
        }
    }

    @Test
    fun theWholeWorldIsCoveredAcrossItsSeam() {
        for (longitude in listOf(0.0, 100.0, 179.0, -179.9)) {
            val layer = RasterLayer(TestSource(TileGrid.webMercator()))
            val scene = scene(layer, WebMercator, 700, 700)
            scene.view.lookAt(longitude, 0.0)
            val shapes = scene.draw(layer)
            for (x in 1 until 700 step 23) for (y in 1 until 700 step 29) {
                assertEquals(1, shapes.coverage(x + 0.37f, y + 0.41f), "from $longitude, pixel $x, $y")
            }
        }
    }

    @Test
    fun tilesThatReachBeyondTheWorldShowOnlyTheirPartInIt() {
        val degree = Equirectangular.METRES_PER_DEGREE
        // As NASA's servers have it: tiles of 288, 144 and 72 degrees, from the top left of the world.
        val grid = TileGrid(
            Equirectangular, -180 * degree, 90 * degree, 288 * degree, 512, 0, 7, Equirectangular.bounds,
        )
        for (projection in listOf(LambertCylindrical(), Equirectangular, WebMercator)) for (width in listOf(300, 700, 1300, 2400)) {
            val layer = RasterLayer(TestSource(grid))
            val scene = scene(layer, projection, width, 800)
            val shapes = scene.draw(layer)
            for (x in 1 until width step 23) for (y in 1 until 800 step 29) {
                val pixelX = x + 0.37f
                val pixelY = y + 0.41f
                val (longitude, latitude) = scene.view.toGeographic(pixelX.toDouble(), pixelY.toDouble())
                // Beside a world that is narrower than the screen, both renderers cut off the other copies.
                if (abs(longitude) > 180.0) continue
                val isOnMap = abs(latitude) < 90.0
                // Web Mercator ends before the poles, and the cells there only follow its edge closely.
                if (projection === WebMercator && abs(latitude) > 84.0) continue
                assertEquals(if (isOnMap) 1 else 0, shapes.coverage(pixelX, pixelY), "${projection.name}, width $width, pixel $x, $y")
            }
        }
    }

    @Test
    fun aGlobeHasNoHolesAtThePoles() {
        // A few levels are enough for the other grid, which reaches the poles by itself.
        for (grid in listOf(TileGrid.webMercator(), TileGrid.geographic(maxZoom = 5))) {
            for ((latitude, scale) in listOf(90.0 to 20_000.0, -90.0 to 20_000.0, 86.0 to 300.0, -89.9 to 10.0, 60.0 to 9_000.0)) {
                val source = TestSource(grid)
                val layer = RasterLayer(source)
                val scene = scene(layer, WebMercator)
                scene.showGlobe()
                scene.view.lookAt(29.3, latitude, scale)
                val shapes = scene.draw(layer)
                val name = "${grid.projection.name}, $latitude, scale $scale"
                for (x in 3 until 1000 step 37) for (y in 3 until 800 step 41) {
                    val pixelX = x + 0.37f
                    val pixelY = y + 0.41f
                    if (hypot(pixelX - 500, pixelY - 400) > scene.view.globeRadius * 0.98) continue
                    assertEquals(1, shapes.coverage(pixelX, pixelY), "$name, pixel $x, $y")
                }
                // What reaches from all columns to the pole must not load each of them in full detail.
                if (grid.projection === WebMercator) assertTrue(source.requests.size < 150, "$name: ${source.requests.size} tiles")
            }
        }
    }

    @Test
    fun thePolesFillGraduallyWhenAFlatMapBecomesAGlobe() {
        val layer = RasterLayer(TestSource(TileGrid.webMercator()))
        val scene = scene(layer, WebMercator, 700, 700)
        val before = scene.draw(layer).maxOf { (corners, _) -> corners.max() }
        scene.showGlobe(1000)
        scene.advanceGlobe(0)
        scene.advanceGlobe(10)
        val after = scene.draw(layer).maxOf { (corners, _) -> corners.max() }
        assertEquals(before, after, 2f)
    }

    @Test
    fun aSourceThatEndsBeforeThePoleIsNotStretchedToIt() {
        val source = TestSource(TileGrid.webMercator(area = Bounds(0.0, 0.0, 2e6, 2e6)))
        val layer = RasterLayer(source)
        val scene = scene(layer, WebMercator)
        scene.showGlobe()
        scene.view.lookAt(5.0, 89.0, 100.0)
        assertEquals(0, scene.draw(layer).size)
        assertEquals(0, source.requests.size)
    }

    @Test
    fun nothingRepeatsAboveTheTopOfTheWorld() {
        val layer = RasterLayer(TestSource(TileGrid.webMercator()))
        val scene = scene(layer, WebMercator, 700, 700)
        scene.view.pan(0.0, 10_000.0)
        val shapes = scene.draw(layer)
        assertEquals(0, shapes.coverage(100.4f, 200.3f))
        assertEquals(1, shapes.coverage(100.4f, 500.3f))
    }

    @Test
    fun picturesLieWhereTheProjectionPutsThem() {
        val grid = TileGrid.webMercator(maxZoom = 3)
        for (projection in listOf(PolarStereographic.ARCTIC, TransverseMercator.utm(35, north = true), Equirectangular, LambertConformalConic.around(29.0, 41.0), AzimuthalEquidistant(10.0, 41.0), Mercator(), Gnomonic(10.0, 41.0))) {
            val layer = RasterLayer(TestSource(grid))
            val scene = scene(layer, projection)
            scene.view.lookAt(27.0, 55.0, 8000.0)
            repeat(100) { layer.update(scene.view, 0) }
            var checked = 0
            for (shape in layer.shapes) {
                shape.buildCells(grid, projection, scene.grid)
                val bounds = grid.bounds(shape.zoom, shape.column, shape.row)
                for (cell in 0 until shape.cellCount) {
                    // The middle of a cell, where a flat mesh is furthest from the true curve.
                    val at = cell * RasterTile.CELL_SIZE
                    val u = Float.fromBits(shape.cells[at + 8]) + Float.fromBits(shape.cells[at + 10]) / 2
                    val v = Float.fromBits(shape.cells[at + 9]) + Float.fromBits(shape.cells[at + 11]) / 2
                    val point = doubleArrayOf(bounds.minX + u * bounds.width, bounds.maxY - v * bounds.height)
                    WebMercator.inverse(point, 0, point, 0, 1)
                    projection.forward(point, 0, point, 0, 1)
                    if (point[0].isNaN()) continue
                    val x = shape.cells[at] + (shape.cells[at + 2].toDouble() + shape.cells[at + 4]) / 2
                    val y = shape.cells[at + 1] + (shape.cells[at + 3].toDouble() + shape.cells[at + 5]) / 2
                    val error = hypot(x - scene.grid.toUnitsX(point[0]), y - scene.grid.toUnitsY(point[1])) /
                        scene.grid.unitsPerMetre / scene.view.metresPerPixel
                    assertTrue(error < 1.0, "${projection.name}: off by $error pixels")
                    checked++
                }
            }
            assertTrue(checked > 10)
        }
    }

    @Test
    fun picturesEndAtTheEdgeOfAWholeMap() {
        for (grid in listOf(TileGrid.webMercator(), TileGrid.geographic())) {
            for (projection in listOf(LambertConformalConic.around(29.0, 41.0), LambertConformalConic.around(-170.0, -70.0), AzimuthalEquidistant(29.0, 41.0), AzimuthalEquidistant(-179.0, 0.0))) {
                val layer = RasterLayer(TestSource(grid))
                val scene = scene(layer, projection)
                val shapes = scene.draw(layer)
                var wrong = 0
                var checked = 0
                for (x in 3 until 1000 step 37) for (y in 3 until 800 step 41) {
                    val place = scene.view.toGeographic(x + 0.37, y + 0.41)
                    // Web Mercator has no pictures of the poles.
                    if (abs(place[1]) > 84.0) continue
                    val isOnMap = scene.view.toPixel(place[0], place[1]).let { hypot(it[0] - x - 0.37, it[1] - y - 0.41) < 1 }
                    checked++
                    if (shapes.coverage(x + 0.37f, y + 0.41f) != if (isOnMap) 1 else 0) wrong++
                }
                // The cells only follow the edge closely.
                assertTrue(checked > 400 && wrong <= checked / 50, "${projection.name}: $wrong of $checked")
            }
        }
    }

    @Test
    fun aProjectionChangeLoadsNothingTwice() {
        val source = TestSource(TileGrid.webMercator())
        val layer = RasterLayer(source)
        val scene = scene(layer, WebMercator)
        scene.view.lookAt(29.0, 60.0, 2000.0)
        scene.draw(layer)
        for (projection in listOf(TransverseMercator.utm(35, north = true), PolarStereographic.ARCTIC, WebMercator)) {
            scene.changeProjection(projection)
            // Something is there in the very first frame.
            var shapes = 0
            MeshBuilder(scene).buildRaster(layer, 0) { _, _, _ -> shapes++ }
            assertTrue(shapes > 0, projection.name)
            scene.draw(layer)
        }
        assertEquals(source.requests.size, source.requests.toSet().size)
    }

    @Test
    fun theFirstFrameAfterAChangeIsNotEmpty() {
        for (scale in 25_000..75_000 step 1_000) for (globe in listOf(true, false)) {
            val layer = RasterLayer(TestSource(TileGrid.webMercator()))
            val scene = scene(layer, WebMercator, 700, 500)
            scene.view.lookAt(10.0, 5.0, scale.toDouble())
            scene.draw(layer)
            if (globe) scene.showGlobe(1000) else scene.changeProjection(Equirectangular)
            val shapes = ArrayList<Pair<FloatArray, FloatArray>>()
            MeshBuilder(scene).buildRaster(layer, 0) { _, corners, picture -> shapes += corners.copyOf() to picture.copyOf() }
            assertEquals(1, shapes.coverage(350.37f, 250.41f), "$scale, globe $globe")
        }
    }

    @Test
    fun asksOnlyForWhatTheScreenNeeds() {
        val source = TestSource(TileGrid.webMercator(maxZoom = 6))
        val layer = RasterLayer(source)
        val scene = scene(layer, WebMercator)
        scene.view.lookAt(29.0, 41.0, 1200.0)
        scene.draw(layer)
        // A pixel on level 7 is 1223 m, but the source ends at level 6.
        assertTrue(source.requests.all { it.first == 6 }, "${source.requests}")
        assertTrue(source.requests.size <= 12)
        layer.isVisible = false
        scene.view.lookAt(-100.0, 41.0, 1200.0)
        val before = source.requests.size
        assertEquals(0, scene.draw(layer).size)
        assertEquals(before, source.requests.size)
    }

    @Test
    fun staysInsideTheAreaOfTheSource() {
        val source = TestSource(TileGrid.webMercator(area = Bounds(0.0, 0.0, 2e6, 2e6)))
        val scene = scene(RasterLayer(source), WebMercator)
        scene.view.lookAt(-20.0, -10.0, 5000.0)
        scene.draw(scene.rasters[0])
        val outside = source.requests.filter { (zoom, column, row) ->
            source.grid.bounds(zoom, column, row).let { it.maxX <= 0 || it.maxY <= 0 || it.minX >= 2e6 || it.minY >= 2e6 }
        }
        assertEquals(emptyList(), outside)
    }

    @Test
    fun aFailedTileIsTriedAgainLater() {
        var fails = true
        val source = object : TestSource(TileGrid.webMercator(maxZoom = 0)) {
            override fun image(zoom: Int): RasterImage? = if (fails) error("no network") else super.image(zoom)
        }
        val layer = RasterLayer(source)
        val scene = scene(layer, WebMercator)
        repeat(10) { layer.update(scene.view, 0) }
        assertEquals(1, source.requests.size)
        assertEquals("no network", assertNotNull(layer.lastError).message)
        fails = false
        repeat(2) { layer.update(scene.view, 60_000) }
        assertEquals(2, source.requests.size)
        assertTrue(layer.shapes.isNotEmpty())
    }

    @Test
    fun picturesAreFreedAndTheirTexturesUsedAgain() {
        val device = CountingDevice()
        val layer = RasterLayer(TestSource(TileGrid.webMercator()), cachedTiles = 60)
        val scene = scene(layer, WebMercator)
        val renderer = MapRenderer(device, scene, 0)
        repeat(1500) {
            if (it % 15 == 0) scene.view.lookAt(-170.0 + it * 0.2, 30.0, 1000.0)
            renderer.draw(it * 16, 10f)
        }
        assertTrue(device.textures <= 80, "${device.textures} textures")
        assertTrue(device.buffers < 400, "${device.buffers} buffers")
        val before = device.textures
        scene.removeRaster(layer)
        scene.addRaster(layer)
        repeat(20) { renderer.draw(it * 16, 10f) }
        assertEquals(before, device.textures)
    }

    private class CountingDevice : GraphicsDevice {
        var textures = 0
        var buffers = 0
        override fun createPipeline(
            vertexShader: String, fragmentShader: String, attributes: List<Attribute>, blends: Boolean,
        ) = 0
        override fun createBuffer(pipeline: Int) = buffers++
        override fun resizeBuffer(buffer: Int, size: Int) = Unit
        override fun writeBuffer(buffer: Int, data: IntArray, from: Int, to: Int) = Unit
        override fun createTexture(mipmaps: Boolean) = textures++
        override fun resizeTexture(texture: Int, width: Int, height: Int) = Unit
        override fun writeTexture(
            texture: Int, x: Int, y: Int, width: Int, height: Int, pixels: IntArray, from: Int,
        ) = Unit
        override fun writeTexture(texture: Int, image: RasterImage) = check(texture < textures)
        override fun bindTexture(texture: Int) = check(texture in 0 until textures)
        override fun beginFrame(width: Int, height: Int, rgb: Int) = Unit
        override fun beginGroup() = Unit
        override fun endGroup() = 0
        override fun draw(pipeline: Int, buffer: Int, instances: Int, ints: IntArray, floats: FloatArray) = Unit
    }
}
