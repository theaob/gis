package aob.gis.map

import aob.gis.geometry.GeometryBuilder
import aob.gis.geometry.GeometryType
import aob.gis.geometry.PartType
import aob.gis.projection.WebMercator
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MapLayerTest {
    private val line = LineLayer(
        GeometryBuilder().apply {
            beginGeometry(GeometryType.LINE_STRING)
            beginPart(PartType.LINE_STRING)
            beginRing()
            point(0.0, 0.0)
            point(1.0, 0.0)
        }.build(), 0xFFFFFF, 1f,
    )
    private val items = MovingItems(3).also(::fill)
    private fun fill(items: MovingItems) = repeat(items.capacity) {
        items.setColor(it, 0xFFFFFF)
        items.update(it, 0.0, 0.0, 0f, 0f, 0)
    }

    private val scene = MapScene(MapView(WebMercator, 800, 600), listOf(line), items).also { it.view.lookAt(0.0, 0.0, 1000.0) }
    private val shapes = ShapeLayer(aboveItems = true).also {
        it.add(Shape(EllipseForm(0.0, 0.0, 50_000.0)))
        scene.addShapes(it)
    }
    private val device = LoggingDevice()
    private val renderer = MapRenderer(device, scene, 0)

    /** The names of what the last frame drew, in order. */
    private fun draw(): List<String> {
        device.log.clear()
        renderer.draw(0, 10f)
        return device.log.toList()
    }

    @Test
    fun layersStartInTheUsualOrder() {
        val below = ShapeLayer().also(scene::addShapes)
        val first = RasterLayer(EmptySource).also(scene::addRaster)
        val second = RasterLayer(EmptySource).also(scene::addRaster)
        val lowest = RasterLayer(EmptySource).also { scene.addRaster(it, 0) }
        assertEquals(listOf(lowest, first, second, line, below, scene.itemLayer, shapes), scene.layers)
        assertEquals(listOf(lowest, first, second), scene.rasters)
        assertEquals(listOf(below, shapes), scene.shapes)
        scene.removeRaster(first)
        scene.removeShapes(below)
        assertEquals(listOf(lowest, second, line, scene.itemLayer, shapes), scene.layers)
    }

    @Test
    fun aMovedLayerIsDrawnInItsNewPlace() {
        assertEquals(listOf("line", "item", "shape"), draw())
        scene.moveLayer(scene.itemLayer, 2)
        assertEquals(listOf("line", "shape", "item"), draw())
        scene.moveLayer(line, 2)
        assertEquals(listOf("shape", "item", "line"), draw())
        assertFailsWith<IllegalArgumentException> { scene.moveLayer(line, 3) }
        assertFailsWith<IllegalArgumentException> { scene.moveLayer(ShapeLayer(), 0) }
    }

    @Test
    fun aLayerThatIsPartlyTransparentIsDrawnAsAGroup() {
        scene.itemLayer.opacity = 0.5f
        assertEquals(listOf("line", "begin", "item", "end", "group 0.5", "shape"), draw())
        scene.itemLayer.opacity = 0f
        assertEquals(listOf("line", "shape"), draw())
        scene.itemLayer.opacity = 7f
        assertEquals(1f, scene.itemLayer.opacity)
    }

    @Test
    fun aHiddenLayerIsNeitherDrawnNorFound() {
        assertTrue(scene.itemAt(400f, 300f, 0, 5f) >= 0)
        assertTrue(scene.shapeAt(shapes, 411f, 307f, 1f) >= 0)
        scene.itemLayer.isVisible = false
        shapes.isVisible = false
        assertEquals(listOf("line"), draw())
        assertEquals(-1, scene.itemAt(400f, 300f, 0, 5f))
        assertEquals(0, scene.itemsIn(ScreenBox(0f, 0f, 800f, 600f), 0).size)
        assertEquals(-1, scene.shapeAt(shapes, 411f, 307f, 1f))
        // What changes in the meantime is there when the layers come back.
        items.resize(50)
        fill(items)
        val id = shapes.add(Shape(EllipseForm(0.0, 0.0, 90_000.0)))
        draw()
        scene.itemLayer.isVisible = true
        shapes.isVisible = true
        assertEquals(listOf("line", "item", "shape"), draw())
        assertEquals(50, device.instances["item"])
        assertEquals(id, scene.shapeAt(shapes, 411f, 307f, 1f))
    }

    @Test
    fun aLayerIsShownInItsZoomRange() {
        line.minMetresPerPixel = 100.0
        line.maxMetresPerPixel = 1000.0
        for ((scale, isShown) in listOf(1001.0 to false, 1000.0 to true, 100.0 to true, 99.0 to false)) {
            scene.view.lookAt(0.0, 0.0, scale)
            assertEquals(isShown, "line" in draw(), "$scale")
        }
    }

    @Test
    fun aLayerCanDependOnAnotherOne() {
        val texts = ShapeLayer().also { it.shownWith = shapes }
        assertTrue(texts.isShownAt(1.0))
        shapes.isVisible = false
        assertFalse(texts.isShownAt(1.0))
        assertFailsWith<IllegalArgumentException> { shapes.shownWith = texts }
    }

    private object EmptySource : TileSource {
        override val grid = TileGrid.webMercator()
        override val attribution = ""
        override suspend fun load(zoom: Int, column: Int, row: Int): RasterImage? = null
    }

    /** Knows the programs of the renderer by what is in their shaders. */
    private class LoggingDevice : GraphicsDevice {
        val log = ArrayList<String>()
        val instances = HashMap<String, Int>()
        private val names = ArrayList<String>()

        override fun createPipeline(
            vertexShader: String, fragmentShader: String, attributes: List<Attribute>, blends: Boolean,
        ): Int {
            names += when {
                "texelFetch(image, ivec2(gl_FragCoord" in fragmentShader -> "group"
                "shapeColor" in vertexShader -> "shape"
                "markerColor" in vertexShader -> "cluster"
                "SHAPE[4]" in vertexShader -> "item"
                "ivec2 end;" in vertexShader -> "line"
                else -> "other"
            }
            return names.size - 1
        }

        private var buffers = 0
        override fun createBuffer(pipeline: Int) = buffers++
        override fun resizeBuffer(buffer: Int, size: Int) = Unit
        override fun writeBuffer(buffer: Int, data: IntArray, from: Int, to: Int) = Unit
        override fun createTexture(mipmaps: Boolean) = 0
        override fun resizeTexture(texture: Int, width: Int, height: Int) = Unit
        override fun writeTexture(texture: Int, x: Int, y: Int, width: Int, height: Int, pixels: IntArray, from: Int) = Unit
        override fun bindTexture(texture: Int) = Unit
        override fun beginFrame(width: Int, height: Int, rgb: Int) = Unit
        override fun beginGroup() {
            log += "begin"
        }

        override fun endGroup(): Int {
            log += "end"
            return 0
        }

        override fun draw(pipeline: Int, buffer: Int, instances: Int, ints: IntArray, floats: FloatArray) {
            val name = names[pipeline]
            this.instances[name] = instances
            log += if (name == "group") "group ${floats[3]}" else name
        }
    }
}
