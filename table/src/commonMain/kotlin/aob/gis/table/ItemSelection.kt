package aob.gis.table

/** What happens to the items that were picked before. */
public enum class PickMode {
    /** Only the new ones are picked. */
    REPLACE,

    /** The new ones are picked as well. */
    ADD,

    /** The new ones are no longer picked. */
    REMOVE,
}

/**
 * The items that a user picked in an [ItemTable], or on a map with [pick]. It holds items and not rows, so the
 * choice stays the same when the rows move or a filter hides them.
 *
 * @param onChange called after each change, for example to highlight the items on the map.
 */
public class ItemSelection(private val table: ItemTable, private val onChange: (ItemSelection) -> Unit = {}) {
    // Plain arrays, because an area of a map can have 100,000 items.
    private var picked = IntArray(16)
    private var isPicked = BooleanArray(0)

    public var size: Int = 0
        private set

    /** The items, in the order in which they were picked. */
    public val items: IntArray get() = picked.copyOf(size)
    public operator fun contains(item: Int): Boolean = item in isPicked.indices && isPicked[item]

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
        requireItem(item)
        val from = if (extend && anchor >= 0) table.rowOf(anchor) else -1
        val to = if (from >= 0) table.rowOf(item) else -1
        if (!toggle) removeAll()
        if (to >= 0) {
            for (row in minOf(from, to)..maxOf(from, to)) add(table.item(row))
        } else {
            if (item in this) {
                isPicked[item] = false
                keepPicked()
            } else {
                add(item)
            }
            anchor = item
        }
        current = item
        onChange(this)
    }

    /** Picks many items at once, such as all in an area of the map. The list may hide some of them. */
    public fun pick(items: IntArray, mode: PickMode = PickMode.REPLACE) {
        items.forEach(::requireItem)
        if (mode == PickMode.REPLACE) {
            removeAll()
            current = -1
            anchor = -1
        }
        if (mode == PickMode.REMOVE) {
            for (item in items) if (item in this) isPicked[item] = false
            keepPicked()
        } else {
            for (item in items) add(item)
        }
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
        removeAll()
        for (row in 0 until table.rowCount) add(table.item(row))
        onChange(this)
    }

    public fun clear() {
        removeAll()
        current = -1
        anchor = -1
        onChange(this)
    }

    /** Forgets items that no longer exist. Call it after [ItemTable.itemCount] became smaller. */
    public fun trim() {
        val before = size
        for (i in 0 until size) if (picked[i] >= table.itemCount) isPicked[picked[i]] = false
        keepPicked()
        if (current >= table.itemCount) current = -1
        if (anchor >= table.itemCount) anchor = -1
        if (size != before) onChange(this)
    }

    /** The first row with a picked item, or -1. */
    public fun firstRow(): Int {
        if (size > 0) for (row in 0 until table.rowCount) if (table.item(row) in this) return row
        return -1
    }

    private fun requireItem(item: Int) = require(item in 0 until table.itemCount) { "Item $item does not exist" }

    private fun add(item: Int) {
        if (item in this) return
        if (item >= isPicked.size) isPicked = isPicked.copyOf(maxOf(table.itemCount, item + 1))
        if (size == picked.size) picked = picked.copyOf(size * 2)
        isPicked[item] = true
        picked[size++] = item
    }

    private fun removeAll() {
        for (i in 0 until size) isPicked[picked[i]] = false
        size = 0
    }

    /** Closes the gaps after some items were taken out of [isPicked]. */
    private fun keepPicked() {
        var kept = 0
        for (i in 0 until size) if (isPicked[picked[i]]) picked[kept++] = picked[i]
        size = kept
    }
}
