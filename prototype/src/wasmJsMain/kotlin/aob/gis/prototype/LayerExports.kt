@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class, kotlin.js.ExperimentalJsExport::class)

package aob.gis.prototype

import kotlin.math.roundToInt

/* The functions that layers.mjs calls. A layer is named by its number, which it keeps when it moves. */

/**
 * One line per layer, from top to bottom, with parts between tabs: number, name, visible (1 or 0),
 * opacity in percent, first and last zoom level (0 for no limit), 1 if this view shows it, 1 if it can be
 * removed, and a note, which can be empty.
 */
@JsExport
fun layerList(): String {
    val list = demo.layers
    return list.layers.joinToString("\n") { layer ->
        listOf(
            list.number(layer), layer.name.replace('\t', ' ').replace('\n', ' '), if (layer.isVisible) 1 else 0,
            (layer.opacity * 100).roundToInt(), list.firstZoom(layer) ?: 0, list.lastZoom(layer) ?: 0,
            if (list.isShown(layer)) 1 else 0, if (layer in list.added) 1 else 0,
            list.added[layer]?.note?.invoke().orEmpty().replace(Regex("\\s+"), " "),
        ).joinToString("\t")
    }
}

/** The zoom level of the map now. */
@JsExport
fun zoomLevel(): Double = demo.layers.zoom

@JsExport
fun lastZoomLevel(): Int = LayerList.LEVELS.last

/** @param row the new place in the list. 0 is the top. */
@JsExport
fun moveLayer(number: Int, row: Int) {
    demo.layers.layer(number)?.let { demo.layers.move(it, row) }
}

@JsExport
fun showLayer(number: Int, visible: Boolean) {
    demo.layers.layer(number)?.isVisible = visible
}

@JsExport
fun removeLayer(number: Int) {
    demo.layers.layer(number)?.let { demo.layers.added[it] }?.remove?.invoke()
}

@JsExport
fun setLayerOpacity(number: Int, percent: Int) {
    demo.layers.layer(number)?.opacity = percent / 100f
}

/** @param level 0 for no limit. */
@JsExport
fun setFirstZoom(number: Int, level: Int) {
    demo.layers.layer(number)?.let { demo.layers.setFirstZoom(it, level.takeIf { it > 0 }) }
}

/** @param level 0 for no limit. */
@JsExport
fun setLastZoom(number: Int, level: Int) {
    demo.layers.layer(number)?.let { demo.layers.setLastZoom(it, level.takeIf { it > 0 }) }
}
