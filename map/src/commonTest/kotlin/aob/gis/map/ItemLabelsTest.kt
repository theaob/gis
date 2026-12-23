package aob.gis.map

import aob.gis.projection.PolarStereographic
import aob.gis.projection.WebMercator
import kotlin.math.round
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ItemLabelsTest {
    /** Every letter is 10 pixels wide, and a line is 20 pixels high. */
    private object BlockFont : LabelFont {
        override val lineHeight = 20f
        override val ascent = 15f
        override fun draw(codePoint: Int) =
            Glyph(if (codePoint == ' '.code) null else IconImage(8, 12, IntArray(96) { -1 }, 0f, 12f), 10f)
    }

    private val view = MapView(WebMercator, 1000, 800).also { it.lookAt(0.0, 0.0, 100.0) }
    private val items = MovingItems(3)
    private val icons = IconAtlas()
    private val labels = ItemLabels(items, icons, BlockFont, LabelStyle(padding = 5f, offsetX = 30f, offsetY = -50f))
    private val scene = MapScene(view, emptyList(), items, icons, labels)

    init {
        for (item in 0 until 3) items.setColor(item, 0xFFFFFF)
        // 300 pixels apart, with the first in the middle of the screen and the third outside it.
        for (item in 0 until 3) items.update(item, item * 0.2695, 0.0, 0f, 0f, 0)
    }

    private fun build(now: Int = 0) {
        scene.refreshItems(now, 10f, 1f)
        labels.build(scene, now, 10f, 1f)
    }

    @Test
    fun aLabelShowsItsFieldsAndFollowsChanges() {
        labels.set(0, "Speed", "10")
        build()
        assertEquals(1, labels.drawnCount)
        // Left 530, top 350, 8 letters wide and one line high.
        assertEquals(0, labels.itemAt(531f, 351f))
        assertEquals(0, labels.itemAt(619f, 379f))
        assertEquals(-1, labels.itemAt(621f, 351f))
        assertEquals(-1, labels.itemAt(531f, 381f))
        // The line to the symbol, two rectangles and seven letters.
        assertEquals(10, labels.quadCount)

        labels.set(0, "Speed", "1000")
        labels.set(0, "Height", "300")
        build()
        assertEquals(0, labels.itemAt(639f, 399f))
        assertEquals("1000", labels.get(0, "Speed"))

        labels.remove(0, "Speed")
        assertNull(labels.get(0, "Speed"))
        labels.clear(0)
        build()
        assertEquals(0, labels.drawnCount)
        assertEquals(-1, labels.itemAt(531f, 351f))
    }

    @Test
    fun aDraggedLabelKeepsItsPlaceNextToAMovingItem() {
        labels.set(0, "A", "1")
        labels.move(0, 100f, 200f)
        assertTrue(labels.isMoved(0))
        build()
        assertEquals(0, labels.itemAt(631f, 551f))
        assertEquals(-1, labels.itemAt(531f, 351f))
        // 90 km to the east is 900 pixels to the right in total, and off the screen.
        items.update(0, 0.08983, 0.0, 0f, 0f, 1000)
        build(1000)
        assertEquals(0, labels.itemAt(732f, 551f), "100 pixels further")
        labels.resetPosition(0)
        build(1000)
        assertEquals(0, labels.itemAt(632f, 351f))
        assertFalse(labels.isMoved(0))
    }

    @Test
    fun aDraggedLabelStaysUnderThePointerWhileItsItemMoves() {
        labels.set(0, "A", "1")
        labels.set(1, "A", "1")
        build()
        // The label is at 530..570, 350..380.
        assertEquals(-1, labels.startDrag(525f, 360f))
        assertEquals(0, labels.startDrag(525f, 360f, radius = 12f), "a finger may miss it a little")
        labels.endDrag()
        assertEquals(0, labels.startDrag(540f, 360f))
        assertFalse(labels.isMoved(0), "a click does not move it")
        labels.dragTo(240f, 700f)
        build()
        assertEquals(0, labels.itemAt(231f, 691f))
        // The item moves 100 pixels to the right, and the pointer stands still.
        items.update(0, 0.08983, 0.0, 0f, 0f, 1000)
        build(1000)
        assertEquals(0, labels.itemAt(231f, 691f))
        labels.endDrag()
        assertEquals(-1, labels.draggedItem)
        items.update(0, 0.0, 0.0, 0f, 0f, 2000)
        build(2000)
        assertEquals(0, labels.itemAt(132f, 691f), "after the drag it follows the item again")
        // The item leaves the screen at the top, but its label can still be seen.
        view.pan(300.0, -420.0)
        build(2000)
        assertEquals(0, labels.itemAt(432f, 271f))
        // Nothing happens without a label in hand.
        labels.dragTo(0f, 0f)
        build(2000)
        assertEquals(0, labels.itemAt(432f, 271f))
    }

    @Test
    fun aDoubleClickPutsALabelBack() {
        for (item in 0 until 2) labels.set(item, "A", "1")
        labels.move(0, 100f, 100f)
        build()
        fun click(x: Float, y: Float, now: Int): Boolean {
            labels.startDrag(x, y)
            return labels.endDrag(now)
        }
        assertFalse(click(640f, 460f, 1000))
        assertFalse(click(640f, 460f, 2000), "too slow")
        assertFalse(click(840f, 360f, 2100), "another label")
        assertFalse(click(640f, 460f, 2200))
        // A drag between two clicks starts again.
        labels.startDrag(640f, 460f)
        labels.dragTo(640f, 470f)
        assertFalse(labels.endDrag(2300))
        build()
        assertFalse(click(640f, 470f, 2400))
        assertTrue(labels.isMoved(0))
        assertTrue(click(640f, 470f, 2700))
        assertFalse(labels.isMoved(0))
        build()
        assertEquals(0, labels.itemAt(531f, 351f))
        assertFalse(click(540f, 360f, 2800), "a third click is a first one")
        assertFalse(click(540f, 360f, 2900), "it is already in its place")
    }

    @Test
    fun theLabelThatWasDraggedLastIsOnTop() {
        for (item in 0 until 2) labels.set(item, "A", "1")
        for (all in listOf(false, true)) for (item in listOf(0, 1, 0)) {
            labels.avoidOverlap = !all
            for (other in 0 until 2) labels.resetPosition(other)
            build()
            labels.move(1 - item, if (item == 0) -300f else 300f, 0f)
            assertEquals(item, labels.startDrag(535f + 300 * item, 355f))
            labels.dragTo(535f + 300 * (1 - item), 355f)
            labels.move(1 - item, if (item == 0) 300f else -300f, 0f)
            build()
            assertEquals(2, labels.drawnCount)
            assertEquals(item, labels.itemAt(540f + 300 * (1 - item), 360f))
            labels.endDrag()
            build()
            assertEquals(item, labels.itemAt(540f + 300 * (1 - item), 360f))
        }
        labels.startDrag(540f, 360f)
        items.resize(0)
        assertEquals(-1, labels.draggedItem)
        labels.dragTo(1f, 1f)
        build()
    }

    @Test
    fun aLabelFollowsItsItemBetweenUpdatesAndInAnotherProjection() {
        labels.set(0, "A", "1")
        items.update(0, 0.0, 0.0, 90f, 1000f, 0)
        build(5000)
        assertEquals(0, labels.itemAt(581f, 351f), "5 km is 50 pixels")
        items.update(0, 20.0, 80.0, 0f, 0f, 0)
        scene.changeProjection(PolarStereographic.ARCTIC)
        view.lookAt(20.0, 80.0, 100.0)
        build()
        assertEquals(0, labels.itemAt(531f, 351f))
    }

    @Test
    fun eachLabelCanBeSwitchedOff() {
        for (item in 0 until 2) labels.set(item, "A", "1")
        labels.setEnabled(0, false)
        build()
        assertEquals(1, labels.drawnCount)
        assertEquals(1, labels.itemAt(832f, 351f))
        assertFalse(labels.isEnabled(0))
        labels.setEnabled(0, true)
        items.hide(1)
        build()
        assertEquals(0, labels.itemAt(531f, 351f))
        assertEquals(1, labels.drawnCount, "a hidden item has no label")
        labels.visible = false
        build()
        assertEquals(0, labels.drawnCount)
    }

    @Test
    fun labelsDoNotCoverEachOther() {
        for (item in 0 until 3) labels.set(item, "A", "1")
        for (item in 0 until 3) items.update(item, item * 0.001, 0.0, 0f, 0f, 0)
        build()
        assertEquals(1, labels.drawnCount)
        val first = labels.itemAt(535f, 355f)
        // The label that was drawn keeps its place when another item comes first.
        items.hide(first)
        build()
        val second = labels.itemAt(535f, 355f)
        items.setColor(first, 0xFFFFFF)
        build()
        assertEquals(second, labels.itemAt(535f, 355f))
        // One that was moved by hand is always there, and above the others.
        labels.move(2, 5f, 5f)
        build()
        assertEquals(2, labels.itemAt(540f, 360f))
        labels.avoidOverlap = false
        build()
        assertEquals(3, labels.drawnCount)
        assertEquals(2, labels.itemAt(540f, 360f))
    }

    @Test
    fun allLabelsAreDrawnExceptThoseThatCannotBeSeen() {
        labels.avoidOverlap = false
        // The first is 110 by 50 pixels. The second sticks out on the right, the third lies under it.
        labels.set(0, "A", "11111111")
        labels.set(0, "B", "1")
        for (item in 1 until 3) labels.set(item, "A", "1")
        items.update(1, 0.0898, 0.0, 0f, 0f, 0)
        items.update(2, 0.0072, -0.0072, 0f, 0f, 0)
        repeat(2) {
            build()
            assertEquals(2, labels.drawnCount)
            assertEquals(0, labels.itemAt(545f, 365f))
            assertEquals(1, labels.itemAt(650f, 355f))
        }
        // A longer text makes the hidden one visible again.
        labels.set(2, "A", "1".repeat(20))
        build()
        assertEquals(3, labels.drawnCount)
        assertEquals(2, labels.itemAt(700f, 365f))
        labels.set(2, "A", "1")
        build()
        assertEquals(2, labels.drawnCount)
        // So does taking away the one above it.
        labels.setEnabled(0, false)
        build()
        assertEquals(2, labels.itemAt(545f, 365f))
    }

    @Test
    fun everyPixelShowsALabelIfOneIsThere() {
        val random = Random(5)
        val items = MovingItems(3000)
        val labels = ItemLabels(items, icons, BlockFont, LabelStyle(padding = 5f, offsetX = 30f, offsetY = -50f))
        val scene = MapScene(view, emptyList(), items, icons, labels)
        labels.avoidOverlap = false
        for (item in 0 until 3000) {
            items.setColor(item, 0xFFFFFF)
            items.update(item, random.nextDouble(-0.5, 0.5), random.nextDouble(-0.4, 0.4), 0f, 0f, 0)
            labels.set(item, "A", "1".repeat(1 + item % 5))
        }
        scene.refreshItems(0, 10f, 1f)
        labels.build(scene, 0, 10f, 1f)
        assertTrue(labels.drawnCount in 100..2000, "${labels.drawnCount} of 3000 can be seen")
        // The topmost label at a pixel is the first item whose label is there.
        val placement = ScreenPlacement(scene, 0)
        val boxes = (0 until 3000).filter { placement.locate(it, 0f) }.map { item ->
            placement.locate(item, 0f)
            Triple(item, round(placement.x + 30f), round(placement.y - 50f))
        }
        for (x in 0 until 1000 step 7) for (y in 0 until 800 step 7) {
            val top = boxes.firstOrNull { (item, left, top) ->
                x >= left && y >= top && x < left + 10 * (3 + item % 5) + 10 && y < top + 30
            }
            assertEquals(top?.first ?: -1, labels.itemAt(x.toFloat(), y.toFloat()), "$x, $y")
        }
    }

    @Test
    fun labelsFollowTheNumberOfItems() {
        labels.set(0, "A", "1")
        labels.set(2, "A", "1")
        labels.move(2, 5f, 5f)
        build()
        items.resize(1)
        assertEquals(-1, labels.itemAt(531f, 351f), "the last frame may show items that are gone")
        build()
        assertEquals(1, labels.drawnCount)
        items.resize(1000)
        assertNull(labels.get(2, "A"))
        assertFalse(labels.isMoved(2))
        items.setColor(999, 0xFFFFFF)
        items.update(999, 0.2695, 0.0, 0f, 0f, 0)
        labels.set(999, "A", "1")
        build()
        assertEquals(999, labels.itemAt(832f, 351f))
    }

    @Test
    fun aFormatterCanShowLiveValues() {
        var calls = 0
        labels.formatter = LabelFormatter { item, fields, label ->
            calls++
            if (item != 0) return@LabelFormatter
            label.line("${items.speed(item).toInt()}")
            fields["Note"]?.let { label.line(it, 0xFF0000) }
        }
        items.update(0, 0.0, 0.0, 0f, 5f, 0)
        build()
        assertEquals(0, labels.itemAt(549f, 379f))
        assertEquals(-1, labels.itemAt(551f, 379f))
        val afterFirst = calls
        items.update(0, 0.0, 0.0, 0f, 500f, 1)
        build(1)
        assertEquals(0, labels.itemAt(569f, 379f), "a new speed changes the text")
        assertEquals(afterFirst + 1, calls, "only the item with news is formatted again")
        labels.set(0, "Note", "Low fuel")
        build(1)
        assertEquals(0, labels.itemAt(619f, 399f))
    }

    @Test
    fun zoomedOutOnlyMovedLabelsStay() {
        for (item in 0 until 2) labels.set(item, "A", "1")
        labels.maxMetresPerPixel = 50.0
        labels.move(1, 0f, 10f)
        build()
        assertEquals(1, labels.drawnCount)
        assertEquals(1, labels.itemAt(832f, 365f))
    }

    @Test
    fun groupedItemsHaveNoLabel() {
        for (item in 0 until 3) labels.set(item, "A", "1")
        items.update(1, 0.0, 0.0, 0f, 0f, 0)
        items.update(2, 0.2695, 0.0, 0f, 0f, 0)
        scene.clustering = ItemClustering(keepSingle = labels::isMoved)
        scene.refreshClustering(0)
        build()
        assertEquals(1, labels.drawnCount)
        assertEquals(-1, labels.itemAt(531f, 351f))
        assertEquals(-1, scene.itemAt(500f, 400f, 0, 10f))
        // A moved label takes its item out of the group.
        labels.move(0, 0f, 100f)
        items.update(2, 0.0, 0.0, 0f, 0f, 1)
        scene.refreshClustering(1000)
        build(1000)
        assertEquals(0, labels.itemAt(531f, 451f))
        assertEquals(1, labels.drawnCount)
    }

    @Test
    fun theNearestItemIsFound() {
        assertEquals(0, scene.itemAt(504f, 403f, 0, 10f))
        assertEquals(1, scene.itemAt(803f, 398f, 0, 10f))
        assertEquals(-1, scene.itemAt(520f, 400f, 0, 10f))
    }

    @Test
    fun theDesktopMeshHasTheSameLabels() {
        labels.set(0, "A", "1")
        val mesh = MeshBuilder(scene)
        val count = mesh.buildLabels(0, 10f)
        assertEquals(labels.quadCount, count)
        // The second quad is the border. Its first corner is at the bottom left.
        assertEquals(listOf(530f, 380f, 570f, 380f, 530f, 350f), mesh.positions.toList().subList(12, 18))
    }
}
