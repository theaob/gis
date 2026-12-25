package aob.gis.table

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration

class ItemTableTest {
    private val names = mutableListOf("Delta", "alpha", "Charlie", "", "bravo")
    private val sides = intArrayOf(1, 0, 1, 2, 0)
    private val speeds = doubleArrayOf(20.0, 5.0, Double.NaN, 20.4, -3.0)

    private val name = TextColumn("name", "Name") { names[it] }
    private val side = ChoiceColumn("side", "Side", listOf("Friend", "Hostile", "Unknown")) { sides[it] }
    private val speed = NumberColumn("speed", "Speed", " kn") { speeds[it] }
    private val table = ItemTable(listOf(name, side, speed), itemCount = 5)

    private fun rows(): List<Int> {
        table.refresh()
        return List(table.rowCount, table::item)
    }

    @Test
    fun columnsShowTheirValues() {
        assertEquals("Hostile", side.text(0))
        assertEquals("20 kn", speed.text(3))
        assertEquals("", speed.text(2))
        val precise = NumberColumn("p", "P", decimals = 2) { doubleArrayOf(-0.05, 12.0, -0.001, 1234.567)[it] }
        assertEquals(listOf("-0.05", "12.00", "0.00", "1234.57"), List(4, precise::text))
    }

    @Test
    fun rowsAreSortedByAnyColumn() {
        assertEquals(listOf(0, 1, 2, 3, 4), rows())
        table.toggleSort(name)
        assertEquals(listOf(1, 4, 2, 0, 3), rows(), "capitals make no difference, and empty comes last")
        table.toggleSort(name)
        assertEquals(listOf(0, 2, 4, 1, 3), rows())
        table.toggleSort(name)
        assertNull(table.sortColumn)
        assertEquals(listOf(0, 1, 2, 3, 4), rows())
        table.sort(speed)
        assertEquals(listOf(4, 1, 0, 3, 2), rows())
        table.sort(speed, descending = true)
        assertEquals(listOf(0, 3, 1, 4, 2), rows(), "a missing number stays last, and 20.4 reads 20")
        table.sort(side)
        assertEquals(listOf(1, 4, 0, 2, 3), rows())
    }

    @Test
    fun filtersWorkTogether() {
        table.setFilter(side, Filter.OneOf(setOf(0, 1)))
        assertEquals(listOf(0, 1, 2, 4), rows())
        table.setFilter(speed, Filter.parseRange("> 0"))
        assertEquals(listOf(0, 1), rows())
        table.setFilter(name, Filter.Contains("ALP"))
        assertEquals(listOf(1), rows())
        table.setFilter(side, null)
        table.setFilter(name, null)
        table.setFilter(speed, Filter.parseRange("20"))
        assertEquals(listOf(0, 3), rows(), "20.4 is shown as 20")
        assertTrue(table.isFiltered)
        table.clearFilters()
        assertFalse(table.isFiltered)
        assertEquals(5, rows().size)
        assertFailsWith<IllegalArgumentException> { table.setFilter(name, Filter.Range()) }
        assertFailsWith<IllegalArgumentException> { table.setFilter(speed, Filter.OneOf(setOf(0))) }
    }

    @Test
    fun theSearchLooksForEveryWordInTextAndChoices() {
        table.search = "a"
        assertEquals(listOf(0, 1, 2, 4), rows())
        table.search = "host  a"
        assertEquals(listOf(0, 2), rows())
        table.search = "20"
        assertEquals(emptyList(), rows(), "numbers have their own filter")
    }

    @Test
    fun liveValuesAreFollowedAndOthersAfterInvalidate() {
        assertTrue(table.refresh())
        assertFalse(table.refresh(), "nothing to do")
        table.sort(speed)
        rows()
        speeds[4] = 100.0
        assertEquals(listOf(1, 0, 3, 4, 2), rows())
        table.sort(name)
        table.setFilter(speed, Filter.Range(from = 50.0))
        assertEquals(listOf(4), rows())
        speeds[2] = 60.0
        assertEquals(listOf(4, 2), rows())
        table.clearFilters()
        rows()
        names[3] = "aaa"
        assertEquals(listOf(1, 4, 2, 0, 3), rows())
        table.invalidate()
        assertEquals(listOf(3, 1, 4, 2, 0), rows())
    }

    @Test
    fun rangesAreReadAsByRegularExpressions() {
        val number = """([+-]?(?:[0-9]+\.?[0-9]*|\.[0-9]+))"""
        val comparison = Regex("""(>=|<=|>|<|=)?\s*$number""")
        val range = Regex("""$number\s*(?:\.\.|-|–|to)\s*$number""")
        val random = Random(1)
        val pieces = listOf(">", "=", "<", "5", "12", "5", ".", "..", "-", "–", "+", " ", " ", "to", "e")
        repeat(100_000) {
            val text = List(random.nextInt(1, 7)) { pieces.random(random) }.joinToString("").trim()
            val read = Filter.parseRange(text)
            val single = comparison.matchEntire(text)?.groupValues
            val two = range.matchEntire(text)?.groupValues?.drop(1)?.map { it.toDouble() }?.sorted()
            when {
                single != null -> {
                    val value = single[2].toDouble()
                    val expected = when (single[1].take(1)) {
                        ">" -> listOf(value, Double.POSITIVE_INFINITY)
                        "<" -> listOf(Double.NEGATIVE_INFINITY, value)
                        else -> listOf(value, value)
                    }
                    assertEquals(expected, listOf(read?.from, read?.to), text)
                    assertEquals(single[1] !in listOf(">", "<"), read!!.includesFrom && read.includesTo, text)
                }
                else -> assertEquals(two, read?.let { listOf(it.from, it.to) }, text)
            }
        }
    }

    @Test
    fun rangesAreReadAsPeopleTypeThem() {
        fun accepts(text: String, vararg values: Double) =
            assertNotNull(Filter.parseRange(text), text).let { range -> values.map(range::accepts) }
        assertEquals(listOf(false, true), accepts(">500", 500.0, 501.0))
        assertEquals(listOf(true, false), accepts(" <= 2,5 ", 2.5, 2.6))
        assertEquals(listOf(false, true, true, false), accepts("100-250", 99.0, 100.0, 250.0, 251.0))
        assertEquals(listOf(true, true, false), accepts("-10..20", -10.0, 0.0, 21.0))
        assertEquals(listOf(true, false), accepts("-10--5", -7.0, 7.0))
        assertEquals(listOf(true, false), accepts("20 to 10", 15.0, 21.0))
        assertEquals(listOf(true, false), accepts("= -3", -3.0, 3.0))
        assertEquals(listOf(false), accepts("> 0", Double.NaN))
        for (text in listOf("", "fast", ">", "1-", "1 2", "> 1-2")) assertNull(Filter.parseRange(text), text)
    }

    @Test
    fun columnsCanBeHiddenMovedAndSaved() {
        val table = ItemTable(listOf(name, side, speed), 5, visible = listOf("name", "speed"))
        assertEquals("name,speed", table.layout)
        table.setVisible(side, true)
        table.moveColumn(side, 0)
        assertEquals(listOf<Column>(side, name, speed), table.visibleColumns)
        table.moveColumn(side, 9)
        table.setVisible(name, false)
        assertEquals("speed,side", table.layout)
        table.layout = "side,gone,name,side"
        assertEquals("side,name", table.layout)
        table.layout = "gone"
        assertEquals("side,name", table.layout)
        table.resetLayout()
        assertEquals("name,speed", table.layout)
        assertFailsWith<IllegalArgumentException> { ItemTable(listOf(name, name), 1) }
    }

    @Test
    fun theNumberOfItemsCanChange() {
        val table = ItemTable(listOf(speed), 5, isListed = { it != 1 })
        table.refresh()
        assertEquals(4, table.rowCount)
        table.itemCount = 3
        assertEquals(0, table.rowCount, "no row of an item that is gone")
        table.refresh()
        assertEquals(listOf(0, 2), List(table.rowCount, table::item))
        assertEquals(1, table.rowOf(2))
        assertEquals(-1, table.rowOf(1))
        table.itemCount = 0
        table.refresh()
        assertEquals(0, table.rowCount)
    }

    @Test
    fun sortingAgainGivesTheSameAsSortingAfresh() {
        val random = Random(1)
        for (count in listOf(1, 15, 16, 17, 33, 1000, 4097)) {
            val values = DoubleArray(count) { random.nextInt(count).toDouble() }
            val column = NumberColumn("v", "V") { if (values[it] == 0.0) Double.NaN else values[it] }
            val old = ItemTable(listOf(column), count).also { it.sort(column) }
            repeat(4) {
                old.refresh()
                repeat(count / 10) { values[random.nextInt(count)] = random.nextInt(count).toDouble() }
                old.sort(column, descending = random.nextBoolean())
                old.refresh()
                val sign = if (old.isDescending) -1 else 1
                val expected = (0 until count).sortedWith(
                    compareBy<Int> { values[it] == 0.0 }.thenBy { sign * values[it] }.thenBy { it },
                )
                assertEquals(expected, List(old.rowCount, old::item))
            }
        }
    }

    @Test
    fun aRefreshInPartsKeepsTheOldRowsUntilItIsDone() {
        val count = 20_000
        val values = DoubleArray(count) { it.toDouble() }
        val column = NumberColumn("v", "V") { values[it] }
        val table = ItemTable(listOf(column), count)
        table.sort(column)
        table.refresh()
        for (item in 0 until count) values[item] = -item.toDouble()
        assertFalse(table.refreshPart(Duration.ZERO))
        assertEquals(0, table.item(0))
        var parts = 1
        while (!table.refreshPart(Duration.ZERO)) parts++
        assertTrue(parts > 10)
        assertEquals(List(count) { count - 1 - it }, List(count, table::item))

        // A change in the middle starts again.
        table.refreshPart(Duration.ZERO)
        table.setFilter(column, Filter.Range(from = -9.0))
        while (!table.refreshPart(Duration.ZERO)) assertEquals(count, table.rowCount)
        assertEquals((9 downTo 0).toList(), List(table.rowCount, table::item))
        table.refreshPart(Duration.ZERO)
        table.itemCount = 3
        assertTrue(table.refresh())
        assertEquals(listOf(2, 1, 0), List(table.rowCount, table::item))
    }

    @Test
    fun aSelectionStaysWithItsItems() {
        var changes = 0
        val selection = ItemSelection(table) { changes++ }
        table.sort(name)
        rows() // 1, 4, 2, 0, 3
        selection.click(4)
        selection.click(0, extend = true)
        assertEquals(setOf(4, 2, 0), selection.items.toSet())
        selection.click(1, extend = true)
        assertEquals(setOf(1, 4), selection.items.toSet(), "the range starts at the same row")
        selection.click(3, toggle = true)
        selection.click(4, toggle = true)
        assertContentEquals(intArrayOf(1, 3), selection.items)
        table.sort(speed)
        rows()
        assertTrue(1 in selection)
        assertEquals(5, changes)

        selection.click(4)
        assertEquals(1, selection.step(1))
        assertEquals(4, selection.step(100))
        assertEquals(2, selection.current)
        selection.pickAll()
        assertEquals(5, selection.size)
        table.itemCount = 2
        selection.trim()
        assertContentEquals(intArrayOf(1, 0), selection.items.sortedDescending().toIntArray())
        assertEquals(-1, selection.current)
        selection.clear()
        assertEquals(0, selection.size)
        assertEquals(-1, selection.step(1), "no rows before the next refresh")
    }

    @Test
    fun manyItemsArePickedAtOnce() {
        var changes = 0
        val selection = ItemSelection(table) { changes++ }
        table.sort(name)
        rows() // 1, 4, 2, 0, 3
        selection.click(1)
        selection.pick(intArrayOf(3, 0, 3))
        assertContentEquals(intArrayOf(3, 0), selection.items)
        assertEquals(-1, selection.current)
        assertEquals(3, selection.firstRow())
        selection.pick(intArrayOf(0, 4), PickMode.ADD)
        assertContentEquals(intArrayOf(3, 0, 4), selection.items)
        assertEquals(1, selection.firstRow())
        selection.pick(intArrayOf(3, 2), PickMode.REMOVE)
        assertContentEquals(intArrayOf(0, 4), selection.items)
        assertFalse(3 in selection)
        selection.pick(intArrayOf())
        assertEquals(0, selection.size)
        assertEquals(-1, selection.firstRow())
        assertEquals(5, changes)
        assertFailsWith<IllegalArgumentException> { selection.pick(intArrayOf(1, 5)) }
        assertEquals(0, selection.size, "nothing is picked if one item does not exist")
    }
}
