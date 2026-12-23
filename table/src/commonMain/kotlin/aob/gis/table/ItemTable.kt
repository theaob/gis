package aob.gis.table

import kotlin.time.Duration
import kotlin.time.TimeSource

/**
 * A list of items with columns that a user can choose, reorder, sort by and filter by. It decides
 * which items are listed and in what order, and leaves the drawing to the app, so it works with any
 * user interface.
 *
 * An item is a number from 0 to [itemCount] - 1, such as a slot of `MovingItems`. Values are read
 * from the columns when they are needed. Call [refresh] once or twice per second to keep the list in
 * step with live values, and draw only the rows on the screen, with [item] and [Column.text].
 *
 * It is not safe to use from several threads.
 *
 * @param columns every column that can be shown.
 * @param visible ids of the columns to show at first, in order.
 * @param isListed leaves items out, for example unused slots. It is asked again after [invalidate].
 */
public class ItemTable(
    public val columns: List<Column>,
    itemCount: Int,
    visible: List<String> = columns.map(Column::id),
    private val isListed: (item: Int) -> Boolean = { true },
) {
    private val byId = columns.associateBy(Column::id)
    private val defaultLayout = visible.map(::column)
    private var shown = ArrayList(defaultLayout)
    private val filters = LinkedHashMap<Column, Filter>()

    private var rows = IntArray(itemCount)
    private var nextRows = IntArray(itemCount)
    private var accepted = BooleanArray(itemCount)
    private var passes = BooleanArray(itemCount)
    private var keys = DoubleArray(itemCount)
    private val sorter = IndexSort()

    /** False if something other than a live value changed, so that nothing can be reused. */
    private var fixedPartIsValid = false
    private var keysAreValid = false
    private var isCurrent = false

    /** A refresh that is not finished. Any change makes it useless. */
    private var work: Iterator<Unit>? = null

    init {
        require(byId.size == columns.size) { "Two columns have the same id" }
        require(defaultLayout.toSet().size == visible.size) { "A column can only be shown once" }
    }

    /** Number of items, listed or not. */
    public var itemCount: Int = itemCount
        set(value) {
            require(value >= 0) { "The number of items can't be negative" }
            if (field == value) return
            field = value
            rows = IntArray(value)
            nextRows = IntArray(value)
            accepted = BooleanArray(value)
            passes = BooleanArray(value)
            keys = DoubleArray(value)
            rowCount = 0
            invalidate()
        }

    /** Number of items in the list, as of the last [refresh]. */
    public var rowCount: Int = 0
        private set

    /** The item in a row, as of the last [refresh]. */
    public fun item(row: Int): Int {
        if (row !in 0 until rowCount) throw IndexOutOfBoundsException("Row $row of $rowCount")
        return rows[row]
    }

    /** The row of an item, or -1 if it is not in the list. This looks through all rows. */
    public fun rowOf(item: Int): Int {
        for (row in 0 until rowCount) if (rows[row] == item) return row
        return -1
    }

    public fun column(id: String): Column = requireNotNull(byId[id]) { "There is no column \"$id\"" }

    // Which columns are shown, and in what order.

    /** The columns on the screen, from left to right. */
    public val visibleColumns: List<Column> get() = shown

    public fun isVisible(column: Column): Boolean = column in shown

    /** Shows a column after the others, or hides it. A hidden column still sorts and filters. */
    public fun setVisible(column: Column, visible: Boolean) {
        if (visible == isVisible(column)) return
        if (visible) shown += column else shown -= column
    }

    /** Moves a visible column to another place, where 0 is the first. */
    public fun moveColumn(column: Column, to: Int) {
        require(shown.remove(column)) { "${column.id} is not shown" }
        shown.add(to.coerceIn(0, shown.size), column)
    }

    /**
     * The visible columns as text, to be saved and set again the next time. Setting it leaves out
     * columns that no longer exist, and a layout without any known column changes nothing.
     */
    public var layout: String
        get() = shown.joinToString(",", transform = Column::id)
        set(value) {
            val known = value.split(',').mapNotNull { byId[it] }.distinct()
            if (known.isNotEmpty()) shown = ArrayList(known)
        }

    public fun resetLayout() {
        shown = ArrayList(defaultLayout)
    }

    // Order of the rows.

    /** The column that the rows are sorted by, or null for the order of the items. */
    public var sortColumn: Column? = null
        private set
    public var isDescending: Boolean = false
        private set

    public fun sort(column: Column?, descending: Boolean = false) {
        if (column !== sortColumn) keysAreValid = false
        sortColumn = column
        isDescending = descending
        isCurrent = false
        work = null
    }

    /** What a click on a column title does: ascending, then descending, then the order of the items. */
    public fun toggleSort(column: Column): Unit = when {
        column !== sortColumn -> sort(column)
        !isDescending -> sort(column, descending = true)
        else -> sort(null)
    }

    // Which items are listed.

    /** Text that one of the text or choice columns must contain, shown or not. */
    public var search: String = ""
        set(value) {
            if (field == value) return
            field = value
            invalidateFilters()
        }

    public fun filter(column: Column): Filter? = filters[column]

    /** Lists only items that match, together with the filters of other columns. Null removes it. */
    public fun setFilter(column: Column, filter: Filter?) {
        when (filter) {
            is Filter.Range -> require(column is NumberColumn) { "${column.id} has no numbers" }
            is Filter.OneOf -> require(column is ChoiceColumn) { "${column.id} has no choices" }
            is Filter.Contains, null -> Unit
        }
        if (filter == null) filters -= column else filters[column] = filter
        invalidateFilters()
    }

    /** Removes the search and every filter. */
    public fun clearFilters() {
        filters.clear()
        search = ""
        invalidateFilters()
    }

    public val isFiltered: Boolean get() = search.isNotEmpty() || filters.isNotEmpty()

    /** Call it after a value changed in a column that is not live. */
    public fun invalidate() {
        keysAreValid = false
        invalidateFilters()
    }

    private fun invalidateFilters() {
        fixedPartIsValid = false
        isCurrent = false
        work = null
    }

    /**
     * Brings the rows up to date, and returns true if it had to do any work. Without live columns in
     * the sorting and the filters that is only the case after a change.
     */
    public fun refresh(): Boolean {
        val isNeeded = work != null || needsRefresh()
        refreshPart(Duration.INFINITE)
        return isNeeded
    }

    /**
     * Does a part of what [refresh] does, and returns true when all of it is done. Call it once per
     * frame until then, so that a long list never holds up the map. The old rows stay until the end.
     *
     * @param limit stop soon after this time.
     */
    public fun refreshPart(limit: Duration): Boolean {
        val steps = work ?: if (needsRefresh()) steps().also { work = it } else return true
        val start = TimeSource.Monotonic.markNow()
        do {
            if (!steps.hasNext()) {
                work = null
                return true
            }
            steps.next()
        } while (start.elapsedNow() < limit)
        return false
    }

    private fun needsRefresh() = !isCurrent || sortColumn?.isLive == true ||
        filters.keys.any(Column::isLive) || searchedColumns().any(Column::isLive)

    private fun searchedColumns() = if (search.isEmpty()) emptyList() else columns.filter { it !is NumberColumn }

    /**
     * The work of a refresh. After each element it can be left alone for a while, or for good. The
     * inner loops are functions of their own, because the JVM is slow at loops in here.
     */
    private fun steps(): Iterator<Unit> = iterator {
        val fixed = ArrayList<(Int) -> Boolean>()
        val live = ArrayList<(Int) -> Boolean>()
        for ((column, filter) in filters) (if (column.isLive) live else fixed) += matcher(column, filter)
        val searched = searchedColumns()
        if (searched.isNotEmpty()) (if (searched.any(Column::isLive)) live else fixed) += searchMatcher(searched)

        // What can't have changed by itself is worked out once and kept.
        if (!fixedPartIsValid) {
            for (from in 0 until itemCount step PART) {
                testFixed(fixed, from, minOf(from + PART, itemCount))
                yield(Unit)
            }
            fixedPartIsValid = true
        }
        for (from in 0 until itemCount step PART) {
            testLive(live, from, minOf(from + PART, itemCount))
            yield(Unit)
        }
        val count = collectRows()
        yield(Unit)

        val column = sortColumn
        if (column != null) {
            if (column.isLive || !keysAreValid) {
                keysAreValid = false
                if (column is TextColumn) {
                    readRanks(column)
                } else {
                    for (from in 0 until itemCount step PART) {
                        readKeys(column, from, minOf(from + PART, itemCount))
                        yield(Unit)
                    }
                }
                keysAreValid = !column.isLive
            }
            yieldAll(sorter.sort(nextRows, count, keys, isDescending))
        }
        val old = rows
        rows = nextRows
        nextRows = old
        rowCount = count
        isCurrent = true
    }

    private fun testFixed(tests: List<(Int) -> Boolean>, from: Int, to: Int) {
        for (item in from until to) passes[item] = isListed(item) && passesAll(tests, item)
    }

    private fun testLive(tests: List<(Int) -> Boolean>, from: Int, to: Int) {
        for (item in from until to) accepted[item] = passes[item] && passesAll(tests, item)
    }

    private fun passesAll(tests: List<(Int) -> Boolean>, item: Int): Boolean {
        for (i in tests.indices) if (!tests[i](item)) return false
        return true
    }

    /**
     * Fills [nextRows] with the accepted items, and returns their number. Items that are in the list
     * already stay in their order, because that makes sorting them again fast.
     */
    private fun collectRows(): Int {
        var count = 0
        if (sortColumn != null) {
            for (row in 0 until rowCount) {
                val item = rows[row]
                if (!accepted[item]) continue
                accepted[item] = false
                nextRows[count++] = item
            }
        }
        for (item in 0 until itemCount) if (accepted[item]) nextRows[count++] = item
        return count
    }

    private fun readKeys(column: Column, from: Int, to: Int) {
        when (column) {
            is NumberColumn -> for (item in from until to) keys[item] = column.value(item)
            is ChoiceColumn -> for (item in from until to) keys[item] = column.choice(item).toDouble()
            is TextColumn -> error("Texts are compared with each other")
        }
    }

    /** Compares the texts of all items once. After that their rank stands in for them. */
    private fun readRanks(column: TextColumn) {
        val texts = Array(itemCount) { column.text(it).lowercase() }
        val order = (0 until itemCount).sortedWith { a, b -> texts[a].compareTo(texts[b]) }
        var rank = 0
        for (i in order.indices) {
            if (i > 0 && texts[order[i]] != texts[order[i - 1]]) rank++
            // Items without a text come last, like items without a number.
            keys[order[i]] = if (texts[order[i]].isEmpty()) Double.NaN else rank.toDouble()
        }
    }

    private fun matcher(column: Column, filter: Filter): (Int) -> Boolean = when (filter) {
        is Filter.Contains -> { item -> column.text(item).contains(filter.text, ignoreCase = true) }
        is Filter.Range -> {
            val numbers = column as NumberColumn
            { item -> filter.accepts(numbers.value(item)) }
        }
        is Filter.OneOf -> {
            val choices = column as ChoiceColumn
            val chosen = BooleanArray(choices.choices.size)
            for (choice in filter.choices) if (choice in chosen.indices) chosen[choice] = true
            { item -> chosen[choices.choice(item)] }
        }
    }

    /** Every word of the search must be somewhere in the item. */
    private fun searchMatcher(searched: List<Column>): (Int) -> Boolean {
        val words = search.split(' ').filter(String::isNotEmpty)
        // A choice column only has a few texts, so they are looked at once.
        val tests = words.map { word ->
            searched.map { column ->
                if (column is ChoiceColumn) {
                    val chosen = column.choices.indices.filter { column.choices[it].contains(word, ignoreCase = true) }
                    matcher(column, Filter.OneOf(chosen.toSet()))
                } else {
                    matcher(column, Filter.Contains(word))
                }
            }
        }
        return { item -> tests.all { columns -> columns.any { it(item) } } }
    }

    private companion object {
        /** Items to look at before a refresh can pause. */
        const val PART = 2048
    }
}
