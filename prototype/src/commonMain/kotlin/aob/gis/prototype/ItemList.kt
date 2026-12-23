package aob.gis.prototype

import aob.gis.map.ItemHighlights
import aob.gis.table.ChoiceColumn
import aob.gis.table.Column
import aob.gis.table.Filter
import aob.gis.table.ItemSelection
import aob.gis.table.ItemTable
import aob.gis.table.NumberColumn
import aob.gis.table.TextColumn

/**
 * The list next to the map: which columns there are, and what picking an item does on the map. The
 * web page and the desktop window only draw it.
 */
class ItemList(private val demo: Demo, highlights: ItemHighlights) {
    private val items = demo.scene.items

    val table = ItemTable(
        columns = listOf(
            TextColumn("name", "Name") { demo.name(it) },
            ChoiceColumn("side", "Side", listOf("Friend", "Hostile", "Neutral", "Unknown")) { demo.feed.sides[it].toInt() },
            ChoiceColumn("type", "Type", listOf("Ship", "Land unit", "Aircraft")) { demo.feed.kinds[it].toInt() },
            NumberColumn("speed", "Speed", " kn") { demo.knots(it).toDouble() },
            NumberColumn("course", "Course", "°") { demo.course(it).toInt().toDouble() },
            NumberColumn("latitude", "Latitude", "°", decimals = 3) { items.latitude(it) },
            NumberColumn("longitude", "Longitude", "°", decimals = 3) { items.longitude(it) },
            NumberColumn("age", "Last update", " s ago", decimals = 1) { demo.feed.age(it) },
            TextColumn("note", "Note") { demo.labels?.get(it, NOTE) ?: "" },
        ),
        itemCount = items.capacity,
        visible = listOf("name", "side", "type", "speed", "course"),
        isListed = { !items.isHidden(it) },
    )

    /** The picked items, which are highlighted on the map. */
    val selection: ItemSelection = ItemSelection(table) { highlights.set(it.items) }

    internal fun itemCountChanged() {
        table.itemCount = items.capacity
        selection.trim()
    }

    /** Shows or hides a column. A filter that nobody can see would be confusing, so it goes as well. */
    fun showColumn(column: Column, visible: Boolean) {
        table.setVisible(column, visible)
        if (!visible) table.setFilter(column, null)
    }

    fun resetColumns() {
        table.resetLayout()
        for (column in table.columns) if (!table.isVisible(column)) table.setFilter(column, null)
    }

    /**
     * Filters a column by what was typed in its field.
     *
     * @return false if a number was expected. The column is not filtered then.
     */
    fun filter(column: Column, text: String): Boolean {
        val typed = text.trim()
        val filter = when {
            typed.isEmpty() -> null
            column is NumberColumn -> Filter.parseRange(typed)
            else -> Filter.Contains(typed)
        }
        table.setFilter(column, filter)
        return filter != null || typed.isEmpty()
    }

    /** Lists some choices of a column. All of them, or none, means no filter. */
    fun choose(column: ChoiceColumn, choices: Set<Int>) {
        val all = choices.isEmpty() || choices.size == column.choices.size
        table.setFilter(column, if (all) null else Filter.OneOf(choices))
    }

    /** Moves the map to one item. Returns false if the projection can't show it. */
    fun center(item: Int, nowMillis: Int): Boolean = center(intArrayOf(item), nowMillis)

    /** Moves the map so that all picked items are on it. */
    fun centerPicked(nowMillis: Int): Boolean = center(selection.items, nowMillis)

    private fun center(chosen: IntArray, nowMillis: Int) =
        demo.scene.centerOn(chosen, nowMillis, MAX_METRES_PER_PIXEL)

    companion object {
        /** The label field that the user can write in. */
        const val NOTE = "Note"

        /** Close enough to tell an item from its neighbours. */
        private const val MAX_METRES_PER_PIXEL = 1_000.0
    }
}
