package aob.gis.map

import aob.gis.projection.PolarStereographic
import aob.gis.projection.WebMercator
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.PI
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class VisibleItemsTest {
    private val view = MapView(WebMercator, 1000, 800)

    private fun items(count: Int, speed: Float = 0f): MovingItems {
        val random = Random(7)
        val items = MovingItems(count)
        for (item in 0 until count) {
            items.setColor(item, 0xFFFFFF)
            val latitude = asin(random.nextDouble(-0.9, 0.9)) * 180 / PI
            items.update(item, random.nextDouble(-180.0, 180.0), latitude, 90f, speed, 0)
        }
        return items
    }

    private fun MapScene.drawn(now: Int = 0): List<Int> {
        refreshItems(now, 12f, 1f)
        return visibleItems.items.take(visibleItems.count)
    }

    @Test
    fun aMapThatIsNotCrowdedDrawsEveryItemNearTheScreen() {
        val items = items(VisibleItems.CROWDED)
        // All at the same place, and still none is left out.
        for (item in 0 until 100) items.update(item, 29.0, 41.0, 0f, 0f, 0)
        items.hide(50)
        val scene = MapScene(view, emptyList(), items)
        assertEquals((0 until VisibleItems.CROWDED).filter { it != 50 }, scene.drawn())
        val size = MovingItems.RECORD_SIZE
        assertContentEquals(items.records.copyOf(50 * size), scene.visibleItems.records.copyOf(50 * size))

        view.lookAt(29.0, 41.0, 1000.0)
        val near = scene.drawn()
        assertTrue(near.size in 99..2000, "${near.size} items near the screen")
        val placement = ScreenPlacement(scene, 0)
        assertTrue(near.containsAll((0 until items.capacity).filter { placement.locate(it, 100f) }))
    }

    @Test
    fun aCrowdedMapDrawsTheTopItemOfEverySquare() {
        val items = items(200_000)
        val scene = MapScene(view, emptyList(), items)
        val drawn = scene.drawn()
        assertTrue(drawn.size in 30_000..90_000, "${drawn.size} items are drawn")
        assertEquals(drawn.sorted(), drawn, "later items stay on top")
        assertEquals(199_999, drawn.last())
        // Each item that is left out has a drawn one above it, less than a square away. Squares are 3 pixels.
        val placement = ScreenPlacement(scene, 0)
        val isDrawn = BooleanArray(items.capacity).also { for (item in drawn) it[item] = true }
        val xs = FloatArray(items.capacity)
        val ys = FloatArray(items.capacity)
        val byRow = HashMap<Int, ArrayList<Int>>()
        for (item in 0 until items.capacity) {
            placement.locate(item, Float.POSITIVE_INFINITY)
            xs[item] = placement.x
            ys[item] = placement.y
            if (isDrawn[item]) byRow.getOrPut(placement.y.toInt() * 1000 + placement.x.toInt()) { ArrayList() } += item
        }
        for (item in 0 until items.capacity step 37) {
            if (isDrawn[item]) continue
            val covered = (-3..3).any { dy ->
                (-3..3).any { dx ->
                    byRow[(ys[item].toInt() + dy) * 1000 + xs[item].toInt() + dx].orEmpty().any {
                        it > item && abs(xs[it] - xs[item]) <= 3.01f && abs(ys[it] - ys[item]) <= 3.01f
                    }
                }
            }
            assertTrue(covered, "item $item can be seen, but is not drawn")
        }
    }

    @Test
    fun updatesOfACrowdedMapAppearAfterATenthOfASecond() {
        val items = items(60_000)
        items.hide(3)
        val scene = MapScene(view, emptyList(), items)
        val before = scene.drawn()
        items.update(59_999, 10.0, 10.0, 0f, 0f, 50)
        val version = scene.visibleItems.version
        assertEquals(before, scene.drawn(50))
        assertEquals(version, scene.visibleItems.version, "nothing to upload")
        scene.drawn(100)
        val last = (scene.visibleItems.count - 1) * MovingItems.RECORD_SIZE
        assertEquals(items.records[59_999 * MovingItems.RECORD_SIZE], scene.visibleItems.records[last])
    }

    @Test
    fun aSearchThatIsSpreadOverFramesFindsTheSame() {
        val items = items(700_000)
        val scene = MapScene(view, emptyList(), items)
        val whole = scene.drawn()
        items.setIcon(0, 0)
        val version = scene.visibleItems.version
        var now = 100
        while (scene.visibleItems.version == version) scene.drawn(now++)
        assertEquals(104, now, "200,000 items in each frame")
        assertEquals(whole, scene.drawn(now))
    }

    @Test
    fun aViewOfAnotherPlaceIsCompleteAtOnce() {
        val items = items(300_000)
        val scene = MapScene(view, emptyList(), items)
        scene.drawn()
        for (place in listOf(-120.0, 120.0, 179.9)) {
            view.lookAt(place, 41.0, 5000.0)
            val placement = ScreenPlacement(scene, 1)
            val onScreen = (0 until items.capacity).filter { placement.locate(it, 0f) }
            assertTrue(onScreen.size in 100..VisibleItems.CROWDED)
            assertTrue(scene.drawn(1).containsAll(onScreen), "$place")
        }
        view.showAll()
        assertTrue(scene.drawn(1).size > 30_000)
        scene.changeProjection(PolarStereographic.ARCTIC)
        val placement = ScreenPlacement(scene, 1)
        assertTrue(scene.drawn(1).any { placement.locate(it, 0f) })
        items.resize(10)
        assertTrue(scene.drawn(1).all { it < 10 })
    }

    @Test
    fun aLabelledOrHighlightedItemStaysAboveTheCrowd() {
        val items = items(60_000)
        items.update(0, 0.0, 0.0, 0f, 0f, 0)
        items.update(1, 0.0, 0.0, 0f, 0f, 0)
        items.update(2, 0.0, 0.0, 0f, 0f, 0)
        val scene = MapScene(view, emptyList(), items)
        assertFalse(0 in scene.drawn())
        val highlights = ItemHighlights(items, scene.icons)
        highlights.set(intArrayOf(0))
        scene.highlights = highlights
        items.hide(59_999)
        val drawn = scene.drawn(1000)
        assertTrue(0 in drawn)
        assertFalse(1 in drawn)
    }

    @Test
    fun itemsWithoutNewsAreFollowed() {
        // 60,000 items at one place, of which one moves away at 200 km/s.
        val items = MovingItems(60_000)
        for (item in 0 until 60_000) {
            items.setColor(item, 0xFFFFFF)
            items.update(item, 0.0, 0.0, 90f, if (item == 7) 200_000f else 0f, 0)
        }
        val scene = MapScene(view, emptyList(), items)
        assertEquals(listOf(59_999), scene.drawn())
        assertEquals(listOf(7, 59_999), scene.drawn(5000))
    }
}
