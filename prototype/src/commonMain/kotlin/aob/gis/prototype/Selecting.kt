package aob.gis.prototype

import aob.gis.map.AreaSelector
import aob.gis.map.AreaTool
import aob.gis.map.ScreenArea
import aob.gis.table.PickMode

/** Highlights the items in an area of the map. They are the same ones as in [ItemList.selection]. */
class Selecting(private val demo: Demo, pixelRatio: Float) : MapTool {
    val selector = AreaSelector(demo.scene, pixelRatio, onArea = ::pickArea, onClick = ::pickAt)

    override var isActive = false
        private set

    /** What an area does with the items that are highlighted already. */
    var mode = PickMode.REPLACE

    /** The same from a key that is held down. Null leaves it to [mode]. */
    var heldMode: PickMode? = null

    /** Called after the user picked something on the map. */
    var onPick: () -> Unit = {}

    override fun activate(on: Boolean) {
        isActive = on
        selector.cancel()
        demo.scene.areaSelector = if (on) selector else null
    }

    override val status: String get() = "selecting: ${selector.tool.name.lowercase()}, ${demo.list.selection.size} highlighted"

    private fun pickArea(area: ScreenArea) {
        demo.list.selection.pick(demo.scene.itemsIn(area, demo.nowMillis), heldMode ?: mode)
        onPick()
    }

    /** A click picks one item, or all of a group. Next to them, it clears the selection. */
    private fun pickAt(x: Float, y: Float) {
        val selection = demo.list.selection
        val clustering = demo.scene.clustering
        val group = clustering?.groupAt(x.toDouble(), y.toDouble(), demo.nowMillis) ?: -1
        val item = if (group < 0) demo.itemAt(x, y, demo.nowMillis) else -1
        when {
            clustering != null && group >= 0 -> selection.pick(clustering.items(group), heldMode ?: mode)
            item < 0 -> if ((heldMode ?: mode) == PickMode.REPLACE) selection.clear()
            // As in the list, the key that adds an item also takes it out.
            heldMode == PickMode.ADD -> selection.click(item, toggle = true)
            (heldMode ?: mode) == PickMode.REPLACE -> selection.click(item)
            else -> selection.pick(intArrayOf(item), heldMode ?: mode)
        }
        onPick()
    }

    override fun down(x: Float, y: Float, touchRadius: Float): Boolean {
        selector.touchRadius = touchRadius
        return selector.pointerDown(x, y)
    }

    override fun move(x: Float, y: Float): Unit = selector.pointerMove(x, y)
    override fun up(x: Float, y: Float): Unit = selector.pointerUp(x, y)
    override fun cancelPointer(): Unit = selector.pointerCancel()

    override fun key(key: ToolKey): Boolean = when (key) {
        ToolKey.FINISH -> selector.finish()
        ToolKey.CANCEL -> selector.isSelecting.also { selector.cancel() }
        ToolKey.REMOVE, ToolKey.UNDO -> selector.removeLastCorner()
        ToolKey.REDO -> false
    }

    fun nextTool() {
        selector.tool = AreaTool.entries[(selector.tool.ordinal + 1) % AreaTool.entries.size]
    }
}
