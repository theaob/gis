package aob.gis.map

import aob.gis.projection.LambertCylindrical
import aob.gis.projection.PolarStereographic
import aob.gis.projection.TransverseMercator
import aob.gis.projection.WebMercator
import kotlin.math.hypot
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AreaSelectorTest {
    private val items = MovingItems(5000)
    private val scene = MapScene(MapView(WebMercator, 1000, 800), emptyList(), items)
    private val areas = ArrayList<ScreenArea>()
    private val clicks = ArrayList<Pair<Float, Float>>()
    private val selector = AreaSelector(scene, onArea = { areas += it }, onClick = { x, y -> clicks += x to y })

    init {
        val random = Random(5)
        repeat(items.capacity) {
            items.setColor(it, 0xFFFFFF)
            items.update(it, random.nextDouble(-180.0, 180.0), random.nextDouble(-85.0, 85.0), 0f, 0f, 0)
        }
        items.hide(7)
    }

    private fun click(x: Float, y: Float) {
        selector.pointerMove(x, y)
        assertFalse(selector.pointerDown(x, y), "the map can be moved between two corners")
        selector.pointerUp(x, y)
    }

    private fun drag(fromX: Float, fromY: Float, toX: Float, toY: Float) {
        assertTrue(selector.pointerDown(fromX, fromY))
        selector.pointerMove(toX, toY)
        selector.pointerUp(toX, toY)
    }

    /** Compares with the public function that finds one place at a time. */
    private fun assertFindsWhatIsInside(name: String) {
        val areas = listOf(
            ScreenBox(700f, 600f, 250f, 150f) to { x: Double, y: Double -> x in 250.0..700.0 && y in 150.0..600.0 },
            ScreenCircle(450f, 420f, 230f) to { x: Double, y: Double -> hypot(x - 450, y - 420) <= 230 },
            // A triangle with its right angle at the top left.
            ScreenPolygon(floatArrayOf(200f, 100f, 800f, 100f, 200f, 700f)) to
                { x: Double, y: Double -> x >= 200 && y >= 100 && x - 200 + y - 100 <= 600 },
        )
        for ((area, isInside) in areas) {
            val found = scene.itemsIn(area, 0).toSet()
            var expected = 0
            for (item in 0 until items.capacity) {
                val pixel = scene.view.toPixel(items.longitude(item), items.latitude(item))
                val wanted = item != 7 && !pixel[0].isNaN() && isInside(pixel[0], pixel[1])
                if (wanted) expected++
                assertEquals(wanted, item in found, "$name, ${area::class.simpleName}, item $item at ${pixel.toList()}")
            }
            assertTrue(expected > 10, "$name has $expected items to find")
        }
    }

    @Test
    fun findsTheItemsInAnAreaInEveryProjection() {
        for (projection in listOf(WebMercator, LambertCylindrical(), PolarStereographic.ARCTIC, TransverseMercator.utm(35, north = true))) {
            scene.changeProjection(projection)
            scene.view.showAll()
            assertFindsWhatIsInside(projection.name)
        }
        scene.changeProjection(WebMercator)
        // The edge of the world is in the middle of the screen.
        scene.view.lookAt(179.0, 20.0, 15_000.0)
        assertFindsWhatIsInside("Edge of the world")
    }

    @Test
    fun findsOnlyTheNearSideOfTheGlobe() {
        scene.showGlobe()
        scene.view.lookAt(120.0, 50.0)
        assertFindsWhatIsInside("Globe")
        val all = scene.itemsIn(ScreenBox(0f, 0f, 1000f, 800f), 0).size
        assertTrue(all in 1500..3500, "about half of the items, not $all")
    }

    @Test
    fun findsItemsWhereTheyHaveMovedTo() {
        items.update(0, 0.0, 0.0, 90f, 1000f, 0)
        scene.view.lookAt(0.0, 0.0, 100.0)
        val east = ScreenBox(540f, 390f, 560f, 410f)
        assertFalse(0 in scene.itemsIn(east, 0))
        assertTrue(0 in scene.itemsIn(east, 5000), "5 km further east, which is 50 pixels")
    }

    @Test
    fun findsItemsInGroups() {
        val box = ScreenBox(0f, 0f, 1000f, 800f)
        val before = scene.itemsIn(box, 0)
        scene.clustering = ItemClustering()
        scene.refreshItems(0, 5f, 1f)
        assertTrue(checkNotNull(scene.clustering).groupCount > 0)
        assertContentEquals(before, scene.itemsIn(box, 0))
    }

    @Test
    fun aPolygonThatCrossesItselfHasNoMiddle() {
        val star = ScreenPolygon(floatArrayOf(50f, 0f, 80f, 95f, 2f, 36f, 98f, 36f, 20f, 95f))
        assertFalse(star.contains(50f, 50f))
        assertTrue(star.contains(50f, 15f))
        assertFalse(star.contains(5f, 90f))
    }

    @Test
    fun dragsMakeBoxesAndCircles() {
        drag(300f, 300f, 100f, 200f)
        val box = areas.single()
        assertTrue(box.contains(101f, 299f) && !box.contains(99f, 250f))
        selector.tool = AreaTool.CIRCLE
        drag(300f, 300f, 330f, 340f)
        val circle = areas.last() as ScreenCircle
        assertEquals(50f, circle.radius)
        drag(300f, 300f, 302f, 301f)
        assertEquals(2, areas.size, "a hand is never quite still")
        assertEquals(listOf(300f to 300f), clicks)
    }

    @Test
    fun theOutlineIsThereOnlyWhileDragging() {
        selector.build()
        assertEquals(0, selector.quadCount)
        selector.pointerDown(100f, 100f)
        selector.pointerMove(200f, 180f)
        selector.build()
        assertEquals(8, selector.quadCount)
        assertTrue(selector.isSelecting)
        selector.pointerCancel()
        selector.pointerUp(200f, 180f)
        selector.build()
        assertEquals(0, selector.quadCount)
        assertTrue(areas.isEmpty())
    }

    @Test
    fun clicksMakeAPolygon() {
        selector.tool = AreaTool.POLYGON
        click(100f, 100f)
        click(500f, 100f)
        assertFalse(selector.finish(), "two corners are not enough")
        click(300f, 400f)
        click(103f, 102f)
        val polygon = areas.single()
        assertTrue(polygon.contains(300f, 200f) && !polygon.contains(120f, 300f))
        assertEquals(0, selector.cornerCount)
        for ((x, y) in listOf(100f to 100f, 500f to 100f, 300f to 400f)) click(x, y)
        assertTrue(selector.removeLastCorner())
        click(500f, 500f)
        click(500f, 500f)
        assertEquals(2, areas.size, "a second click on the last corner finishes too")
        assertTrue(areas.last().contains(450f, 400f))
    }

    @Test
    fun aPolygonStaysOnTheMapWhileItMoves() {
        selector.tool = AreaTool.POLYGON
        for (place in listOf(0.0, 179.9)) {
            areas.clear()
            scene.view.lookAt(place, 20.0, 5000.0)
            click(400f, 300f)
            // This drag moves the map and adds no corner.
            selector.pointerDown(600f, 300f)
            selector.pointerMove(500f, 300f)
            scene.view.pan(-100.0, 0.0)
            selector.pointerUp(500f, 300f)
            assertEquals(1, selector.cornerCount)
            click(500f, 300f)
            click(400f, 500f)
            scene.view.zoom(2.0, 500.0, 400.0)
            assertTrue(selector.finish())
            // The corners are now at 100, 200 and 500, 200 and 300, 600.
            val polygon = areas.single()
            assertTrue(polygon.contains(110f, 205f), "$place")
            assertFalse(polygon.contains(90f, 205f), "$place")
            assertTrue(polygon.contains(480f, 205f), "$place")
            assertFalse(polygon.contains(510f, 205f), "$place")
            assertTrue(polygon.contains(300f, 590f), "$place")
        }
    }

    @Test
    fun aPolygonOnTheGlobeStaysOnTheNearSide() {
        scene.showGlobe()
        selector.tool = AreaTool.POLYGON
        // The first corner is next to the globe.
        click(2f, 400f)
        click(500f, 200f)
        click(500f, 600f)
        scene.view.lookAt(scene.view.toGeographic(700.0, 400.0)[0], 0.0)
        assertTrue(selector.finish())
        val polygon = areas.single()
        val edge = 500f - scene.view.globeRadius.toFloat()
        assertTrue(polygon.contains(edge + 20, 400f) && !polygon.contains(edge - 5, 400f))
    }

    @Test
    fun anotherProjectionDropsTheCorners() {
        selector.tool = AreaTool.POLYGON
        for (x in listOf(100f, 200f, 300f)) click(x, x * x / 200)
        scene.changeProjection(LambertCylindrical())
        assertFalse(selector.finish())
        assertEquals(0, selector.cornerCount)
        assertTrue(areas.isEmpty())
    }

    @Test
    fun framesOfHighlightedItemsMoveLikeTheItems() {
        scene.highlights = ItemHighlights(items, scene.icons).also { it.set(intArrayOf(1, 2, 3)) }
        scene.addShapes(ShapeLayer(aboveItems = true).also { it.add(Shape(EllipseForm(0.0, 0.0, 9_000_000.0))) })
        val predictions = HashMap<Int, Float>()
        val device = object : GraphicsDevice {
            override fun createPipeline(
                vertexShader: String, fragmentShader: String, attributes: List<Attribute>, blends: Boolean,
            ) = 0
            override fun createBuffer(pipeline: Int) = 0
            override fun resizeBuffer(buffer: Int, size: Int) = Unit
            override fun writeBuffer(buffer: Int, data: IntArray, from: Int, to: Int) = Unit
            override fun createTexture(mipmaps: Boolean) = 0
            override fun resizeTexture(texture: Int, width: Int, height: Int) = Unit
            override fun writeTexture(
                texture: Int, x: Int, y: Int, width: Int, height: Int, pixels: IntArray, from: Int,
            ) = Unit
            override fun bindTexture(texture: Int) = Unit
            override fun beginFrame(width: Int, height: Int, rgb: Int) = Unit
            override fun beginGroup() = Unit
            override fun endGroup() = 0
            override fun draw(pipeline: Int, buffer: Int, instances: Int, ints: IntArray, floats: FloatArray) {
                predictions[instances] = floats[6]
            }
        }
        MapRenderer(device, scene, 0).draw(0, 5f)
        assertEquals(MovingItems.MAX_PREDICTION_SECONDS, predictions[3])
    }
}
