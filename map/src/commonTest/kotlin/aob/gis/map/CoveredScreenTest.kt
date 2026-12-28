package aob.gis.map

import aob.gis.projection.WebMercator
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CoveredScreenTest {
    private val view = MapView(WebMercator, 400, 300)

    /** A disc and a diamond with soft edges, and a frame that can be seen through. */
    private val pictures = listOf<(Float, Float) -> Boolean>(
        { x, y -> hypot(x, y) < 18 },
        { x, y -> kotlin.math.abs(x) + kotlin.math.abs(y) < 19 },
        { x, y -> maxOf(kotlin.math.abs(x), kotlin.math.abs(y)) in 14f..18f },
    ).map { isInside ->
        IconImage(40, 40, IntArray(1600) {
            val x = it % 40 - 19.5f
            val y = it / 40 - 19.5f
            val isEdge = isInside(x, y) && !(isInside(x + 1, y) && isInside(x - 1, y) && isInside(x, y + 1) && isInside(x, y - 1))
            if (!isInside(x, y)) 0 else if (isEdge) 0x80FFFFFF.toInt() else -1
        })
    }

    private fun scene(count: Int): MapScene {
        val items = MovingItems(count)
        val scene = MapScene(view, emptyList(), items)
        val icons = pictures.map(scene.icons::add)
        val random = Random(3)
        for (item in 0 until count) {
            val place = view.toGeographic(random.nextDouble(0.0, 400.0), random.nextDouble(0.0, 300.0))
            items.update(item, place[0], place[1], 0f, 0f, 0)
            items.setIcon(item, icons[random.nextInt(icons.size)])
        }
        return scene
    }

    /** Paints every pixel from the top item down, and compares. */
    private fun check(scene: MapScene, scale: Float): Int {
        val covered = CoveredScreen(scene, 1.5f)
        covered.clear(0, 40 * scale, scale)
        val place = ScreenPlacement(scene, 0)
        val solid = BooleanArray(600 * 500)
        var hidden = 0
        for (item in scene.items.capacity - 1 downTo 0) {
            assertTrue(place.locate(item, 0f) || view.isGlobe)
            val picture = pictures[scene.items.icon(item) - 1]
            val left = place.x - 20 * scale + 100
            val top = place.y - 20 * scale + 100
            var seen = 0
            val size = 40 * scale
            val paint = ArrayList<Int>()
            for (y in top.roundToInt() until (top + size).roundToInt()) for (x in left.roundToInt() until (left + size).roundToInt()) {
                val column = ((x + 0.5f - left) / scale).toInt()
                val row = ((y + 0.5f - top) / scale).toInt()
                if (column !in 0..39 || row !in 0..39) continue
                val alpha = picture.pixels[row * 40 + column] ushr 24
                if (alpha > 0 && !solid[y * 600 + x]) seen++
                if (alpha == 255) paint += y * 600 + x
            }
            if (covered.hides(scene.items.records, item * MovingItems.RECORD_SIZE)) {
                hidden++
                assertEquals(0, seen, "item $item can be seen, but would not be drawn")
            } else {
                for (pixel in paint) solid[pixel] = true
            }
        }
        return hidden
    }

    @Test
    fun onlySymbolsThatCannotBeSeenAreHidden() {
        val scene = scene(3000)
        val counts = listOf(check(scene, 1f), check(scene, 0.55f))
        assertTrue(counts[0] > 1400 && counts[1] > 300, "$counts of 3000 are hidden")
    }

    @Test
    fun theSameHoldsOnTheGlobe() {
        val scene = scene(8000)
        scene.showGlobe()
        val count = check(scene, 0.8f)
        assertTrue(count > 300, "$count of 8000 are hidden")
    }

    @Test
    fun arrowsAndPicturesThatAreNotReadyHideNothing() {
        val scene = scene(2)
        for (item in 0..1) scene.items.update(item, 0.0, 0.0, 0f, 0f, 0)
        val covered = CoveredScreen(scene, 1.5f)
        for (icon in listOf(0, scene.icons.reserve())) {
            scene.items.setIcon(1, icon)
            scene.items.setIcon(0, 1)
            covered.clear(0, 40f, 1f)
            assertFalse(covered.hides(scene.items.records, MovingItems.RECORD_SIZE))
            assertFalse(covered.hides(scene.items.records, 0))
        }
    }

    @Test
    fun aSymbolUnderSeveralOthersIsHidden() {
        val scene = scene(6)
        for (item in 0..5) {
            // Four around the middle, and two in it.
            val x = if (item < 2) 200.0 else 192.0 + 16 * (item % 2)
            val y = if (item < 2) 150.0 else 142.0 + 16 * (item / 4)
            val place = view.toGeographic(x, y)
            scene.items.update(item, place[0], place[1], 0f, 0f, 0)
            scene.items.setIcon(item, 1)
        }
        val covered = CoveredScreen(scene, 1.5f)
        covered.clear(0, 40f, 1f)
        assertEquals(listOf(1, 0), (5 downTo 0).filter { covered.hides(scene.items.records, it * MovingItems.RECORD_SIZE) })
    }
}
