@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class, kotlin.js.ExperimentalJsExport::class)

package aob.gis.prototype

import aob.gis.raster.BlobSource

/* The functions that charts.mjs calls. Lines are separated by \n and their parts by \t. */

private val charts get() = demo.charts
private val chartFiles = ArrayList<Pair<String, BlobSource>>()

private fun clean(text: String) = text.replace(Regex("\\s+"), " ")

/** True if a file can have nautical charts in it, by its name. */
@JsExport
fun isChartFile(name: String): Boolean = Charts.isChart(name) || Charts.isZip(name)

/** Adds a file for the next [openCharts]. @param file a `File` or `Blob`. */
@JsExport
fun addChartFile(name: String, file: JsAny) {
    chartFiles += name to BlobSource(file)
}

@JsExport
fun openCharts() {
    charts.open(chartFiles.toList())
    chartFiles.clear()
}

@JsExport
fun removeCharts(): Unit = charts.clear()

/** Goes up when one of the functions below has something new. */
@JsExport
fun chartsVersion(): Int = charts.version

/** What is on the map, or an empty text. */
@JsExport
fun chartsText(): String = charts.describe()

@JsExport
fun chartsProblem(): String = charts.problem

@JsExport
fun chartsNotice(): String = Charts.NOTICE

/** The number of open charts and depth grids. */
@JsExport
fun chartCount(): Int = charts.count

/** The names for a setting, one per line. */
@JsExport
fun chartChoices(setting: String): String = (if (setting == "palette") Charts.PALETTES else Charts.DETAILS).joinToString("\n")

@JsExport
fun chartSetting(setting: String): Double = when (setting) {
    "palette" -> charts.palette.toDouble()
    "detail" -> charts.detail.toDouble()
    "safety" -> charts.safetyDepth
    "soundings" -> if (charts.showsSoundings) 1.0 else 0.0
    "texts" -> if (charts.showsTexts) 1.0 else 0.0
    else -> if (charts.inFeet) 1.0 else 0.0
}

@JsExport
fun changeChart(setting: String, value: Double) {
    when (setting) {
        "palette" -> charts.palette = value.toInt()
        "detail" -> charts.detail = value.toInt()
        "safety" -> charts.safetyDepth = value
        "soundings" -> charts.showsSoundings = value > 0
        "texts" -> charts.showsTexts = value > 0
        "feet" -> charts.inFeet = value > 0
    }
}

/** Finds what is at a pixel for [chartObjects]. */
@JsExport
fun pickChartObjects(x: Double, y: Double): Boolean = charts.pickAt(x.toFloat(), y.toFloat())

@JsExport
fun clearChartObjects(): Unit = charts.clearPicked()

/** What was clicked: a line with the title of each thing, then one per property with name and value. */
@JsExport
fun chartObjects(): String = charts.picked.joinToString("\n") { picked ->
    (listOf(clean(picked.title)) + picked.properties.map { (name, value) -> "${clean(name)}\t${clean(value)}" }).joinToString("\n")
}
