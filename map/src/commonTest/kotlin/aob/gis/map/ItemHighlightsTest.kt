package aob.gis.map

import aob.gis.projection.PolarStereographic
import aob.gis.projection.WebMercator
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ItemHighlightsTest {
    private val view = MapView(WebMercator, 1000, 800).also { it.lookAt(0.0, 0.0, 100.0) }
    private val items = MovingItems(4)
    private val scene = MapScene(view, emptyList(), items)
    private val highlights = ItemHighlights(items, scene.icons, sizePixels = 40f)

    init {
        for (item in 0 until 4) items.setColor(item, 0xFFFFFF)
        put(0, 0.0, 0.0)
        put(1, 0.2, 0.1)
        put(2, 179.9, 10.0)
        put(3, -179.9, 10.0)
        scene.highlights = highlights
    }

    private fun put(item: Int, longitude: Double, latitude: Double, course: Float = 0f, speed: Float = 0f) =
        items.update(item, longitude, latitude, course, speed, 0)

    private fun assertOnScreen(item: Int, x: Float, y: Float, now: Int = 0) {
        assertEquals(item, scene.itemAt(x, y, now, 2f))
    }

    @Test
    fun framesAreDrawnAroundTheChosenItems() {
        highlights.set(intArrayOf(1, 0, 1, 2))
        assertEquals(3, highlights.count)
        assertTrue(1 in highlights)
        assertFalse(3 in highlights)
        val mesh = MeshBuilder(scene)
        mesh.buildItems(0, 10f)
        assertEquals(2, mesh.buildHighlights(0), "one is off the screen")
        // The second frame is that of item 0, in the middle, 40 pixels wide.
        val corners = mesh.positions.copyOfRange(12, 24).toList()
        assertEquals(480f, corners.filterIndexed { i, _ -> i % 2 == 0 }.min(), 0.1f)
        assertEquals(420f, corners.filterIndexed { i, _ -> i % 2 == 1 }.max(), 0.1f)
        assertEquals(0.6f, highlights.scale(0.2f), "a frame stays large enough to see")

        highlights.build(null)
        assertEquals(3, highlights.drawnCount)
        assertEquals(items.records[MovingItems.RECORD_SIZE], highlights.records[0])
        assertEquals(highlights.icon, highlights.records[MovingItems.ICON])
        items.resize(1)
        assertEquals(1, highlights.count)
        highlights.clear()
        assertFalse(0 in highlights)
        assertFailsWith<IllegalArgumentException> { MapScene(view, emptyList(), items).highlights = highlights }
    }

    @Test
    fun aHighlightedItemInAGroupHasNoFrameUnlessItIsKeptOut() {
        put(1, 0.001, 0.0)
        highlights.set(intArrayOf(0))
        val mesh = MeshBuilder(scene)
        scene.clustering = ItemClustering()
        mesh.buildItems(0, 10f)
        assertEquals(0, mesh.buildHighlights(0))
        highlights.build(scene.clustering)
        assertEquals(0, highlights.drawnCount)
        scene.clustering = ItemClustering(keepSingle = highlights::contains)
        mesh.buildItems(0, 10f)
        assertEquals(1, mesh.buildHighlights(0))
    }

    @Test
    fun theViewCentresOnOneItemWithoutZooming() {
        assertTrue(scene.centerOn(intArrayOf(1), 0))
        assertEquals(100.0, view.metresPerPixel, 1e-9)
        assertOnScreen(1, 500f, 400f)
        // It is centred where it is drawn now, not where its last position was.
        put(1, 0.2, 0.1, course = 90f, speed = 2000f)
        assertTrue(scene.centerOn(intArrayOf(1), 5000))
        assertOnScreen(1, 500f, 400f, now = 5000)
        view.showAll()
        assertTrue(scene.centerOn(intArrayOf(1), 0, maxMetresPerPixel = 500.0))
        assertEquals(500.0, view.metresPerPixel, 1e-9)
    }

    @Test
    fun theViewShowsAllItemsAlsoAcrossLongitude180() {
        view.lookAt(0.0, 0.0, 10.0)
        assertTrue(scene.centerOn(intArrayOf(2, 3), 0, marginPixels = 100))
        // 0.2 degrees are 22,264 projected metres, over 800 pixels.
        assertEquals(27.83, view.metresPerPixel, 0.01)
        assertOnScreen(2, 100f, 400f)
        assertOnScreen(3, 900f, 400f)
        assertTrue(abs(abs(view.toGeographic(500.0, 400.0)[0]) - 180) < 1e-6)
    }

    @Test
    fun itemsThatTheProjectionCannotShowAreLeftOut() {
        scene.changeProjection(PolarStereographic.ARCTIC)
        put(0, 10.0, -80.0)
        put(1, 10.0, 80.0)
        val before = view.centerX
        assertFalse(scene.centerOn(intArrayOf(0), 0))
        assertFalse(scene.centerOn(IntArray(0), 0))
        assertEquals(before, view.centerX)
        assertTrue(scene.centerOn(intArrayOf(0, 1), 0))
        assertOnScreen(1, 500f, 400f)
        items.hide(1)
        assertTrue(items.isHidden(1))
        assertFalse(scene.centerOn(intArrayOf(1), 0))
    }
}
