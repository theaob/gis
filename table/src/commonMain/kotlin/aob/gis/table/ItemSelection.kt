package aob.gis.table

/**
 * The items that a user picked in an [ItemTable]. It holds items and not rows, so the choice stays
 * the same when the rows move or a filter hides them.
 *
 * @param onChange called after each change, for example to highlight the items on the map.
 */
public class ItemSelection(private val table: ItemTable, private val onChange: (ItemSelection) -> Unit = {}) {
    private val picked = LinkedHashSet<Int>()

    /** The items, in the order in which they were picked. */
    public val items: IntArray get() = picked.toIntArray()
    public val size: Int get() = picked.size
    public operator fun contains(item: Int): Boolean = item in picked

    /** The item that the keyboard moves on from, or -1. */
    public var current: Int = -1
        private set

    /** Where a range with the shift key starts. */
    private var anchor = -1

    /**
     * What a click on an item does.
     *
     * @param toggle with the control or command key: adds the item, or takes it out.
     * @param extend with the shift key: picks all rows from the last clicked item to this one.
     */
    public fun click(item: Int, toggle: Boolean = false, extend: Boolean = false) {
        require(item in 0 until table.itemCount) { "Item $item does not exist" }
        val from = if (extend && anchor >= 0) table.rowOf(anchor) else -1
        val to = if (from >= 0) table.rowOf(item) else -1
        if (to >= 0) {
            if (!toggle) picked.clear()
            for (row in minOf(from, to)..maxOf(from, to)) picked += table.item(row)
        } else {
            if (!toggle) picked.clear()
            if (!picked.remove(item)) picked += item
            anchor = item
        }
        current = item
        onChange(this)
    }

    /** Moves [current] up or down by some rows and picks that item. Returns its row, or -1. */
    public fun step(rows: Int, extend: Boolean = false): Int {
        if (table.rowCount == 0) return -1
        val from = if (current >= 0) table.rowOf(current) else -1
        val row = if (from < 0) 0 else (from.toLong() + rows).coerceIn(0L, table.rowCount - 1L).toInt()
        click(table.item(row), extend = extend)
        return row
    }

    /** Picks everything that the list shows. */
    public fun pickAll() {
        picked.clear()
        for (row in 0 until table.rowCount) picked += table.item(row)
        onChange(this)
    }

    public fun clear() {
        picked.clear()
        current = -1
        anchor = -1
        onChange(this)
    }

    /** Forgets items that no longer exist. Call it after [ItemTable.itemCount] became smaller. */
    public fun trim() {
        val before = picked.size
        picked.removeAll { it >= table.itemCount }
        if (current >= table.itemCount) current = -1
        if (anchor >= table.itemCount) anchor = -1
        if (picked.size != before) onChange(this)
    }
}
