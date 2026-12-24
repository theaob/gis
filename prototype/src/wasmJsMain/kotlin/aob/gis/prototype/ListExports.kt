@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class, kotlin.js.ExperimentalJsExport::class)

package aob.gis.prototype

import aob.gis.table.ChoiceColumn
import aob.gis.table.NumberColumn
import kotlin.time.Duration.Companion.milliseconds

/*
 * The functions that list.mjs calls. Lines are separated by \n and their parts by \t, because one
 * long text crosses from Kotlin to JavaScript much faster than many short ones.
 */

private val list get() = demo.list
private val table get() = list.table

private fun clean(text: String) = text.replace('\t', ' ').replace('\n', ' ')

/** One line per column: id, title, kind (`text`, `choice` or `number`) and the choices. */
@JsExport
fun listColumns(): String = table.columns.joinToString("\n") { column ->
    val kind = when (column) {
        is ChoiceColumn -> "choice"
        is NumberColumn -> "number"
        else -> "text"
    }
    (listOf(column.id, column.title, kind) + ((column as? ChoiceColumn)?.choices ?: emptyList())).joinToString("\t")
}

/** Ids of the visible columns, separated by commas. */
@JsExport
fun listLayout(): String = table.layout

@JsExport
fun setListLayout(layout: String) {
    table.layout = layout
}

@JsExport
fun resetListLayout(): Unit = list.resetColumns()

@JsExport
fun showListColumn(id: String, visible: Boolean): Unit = list.showColumn(table.column(id), visible)

@JsExport
fun moveListColumn(id: String, to: Int): Unit = table.moveColumn(table.column(id), to)

@JsExport
fun sortList(id: String): Unit = table.toggleSort(table.column(id))

/** The id of the sorted column, with a minus in front if it is descending, or an empty text. */
@JsExport
fun listSort(): String = table.sortColumn?.let { if (table.isDescending) "-${it.id}" else it.id } ?: ""

@JsExport
fun searchList(text: String) {
    table.search = text.trim()
}

/** Returns false if [text] makes no sense for the column. */
@JsExport
fun filterList(id: String, text: String): Boolean = list.filter(table.column(id), text)

/** @param choices positions of the choices, separated by commas. */
@JsExport
fun filterListChoices(id: String, choices: String): Unit =
    list.choose(table.column(id) as ChoiceColumn, choices.split(',').mapNotNull(String::toIntOrNull).toSet())

@JsExport
fun clearListFilters(): Unit = table.clearFilters()

/** Works on the rows for about this long, and returns true when they are up to date. */
@JsExport
fun refreshList(millis: Double): Boolean = table.refreshPart(millis.milliseconds)

@JsExport
fun listRowCount(): Int = table.rowCount

/** One line per row: the item, 1 if it is picked, and the text of each visible column. */
@JsExport
fun listRows(from: Int, count: Int): String = buildString {
    for (row in maxOf(from, 0) until minOf(from + count, table.rowCount)) {
        if (isNotEmpty()) append('\n')
        val item = table.item(row)
        append(item).append('\t').append(if (item in list.selection) 1 else 0)
        for (column in table.visibleColumns) append('\t').append(clean(column.text(item)))
    }
}

@JsExport
fun listRowOf(item: Int): Int = table.rowOf(item)

@JsExport
fun pickItem(item: Int, toggle: Boolean, extend: Boolean): Unit = list.selection.click(item, toggle, extend)

/** Moves the picked row up or down, and returns the new row or -1. */
@JsExport
fun stepPicked(rows: Int, extend: Boolean): Int = list.selection.step(rows, extend)

/** The first row with a picked item, or -1. */
@JsExport
fun firstPickedRow(): Int = list.selection.firstRow()

@JsExport
fun currentItem(): Int = list.selection.current

@JsExport
fun pickAllItems(): Unit = list.selection.pickAll()

@JsExport
fun clearPicked(): Unit = list.selection.clear()

@JsExport
fun pickedCount(): Int = list.selection.size

/** Returns false if the projection can't show the item. */
@JsExport
fun centerItem(item: Int): Boolean = list.center(item, lastDraw)

@JsExport
fun centerPicked(): Boolean = list.centerPicked(lastDraw)
