package aob.gis.map

import aob.gis.projection.PolarStereographic
import aob.gis.projection.WebMercator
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

    private fun build(now: Int = 0) = labels.build(scene, now, 10f, 1f)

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
