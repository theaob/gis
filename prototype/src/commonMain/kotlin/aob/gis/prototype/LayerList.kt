package aob.gis.prototype

import aob.gis.map.MapLayer
import aob.gis.map.MapScene
import aob.gis.map.RasterLayer
import kotlin.math.ln
import kotlin.math.pow

/**
 * The layers of the map as a list for people, from top to bottom. Layers without a name are left out,
 * such as the handles of a drawing.
 *
 * Zoom ranges are in the usual zoom levels of web maps. At 0 the world is 256 pixels wide, and each
 * level doubles that.
 */
class LayerList(private val scene: MapScene, private val pixelRatio: Float) {
    private val numbers = HashMap<MapLayer, Int>()
    private var lastNumber = 0

    /** The layers that the user has added, for example from a server. Only these can be removed. */
    val added = HashMap<MapLayer, AddedLayer>()

    /** The layers in the list, from top to bottom. */
    val layers: List<MapLayer> get() = scene.layers.filter { it.name.isNotEmpty() }.asReversed()

    /** The zoom level that the map shows now. */
    val zoom: Double get() = ln(LEVEL_0 / (scene.view.metresPerPixel * pixelRatio)) / ln(2.0)

    fun isShown(layer: MapLayer): Boolean = layer.isShownAt(scene.view.metresPerPixel)

    /** A number that stays with the layer, wherever it goes in the list. */
    fun number(layer: MapLayer): Int = numbers.getOrPut(layer) {
        numbers.keys.retainAll(scene.layers.toSet())
        ++lastNumber
    }

    /** The layer with this number, or null if it is no longer on the map. */
    fun layer(number: Int): MapLayer? = layers.firstOrNull { number(it) == number }

    /** Moves a layer to a row of the list. Row 0 is the top. */
    fun move(layer: MapLayer, row: Int) {
        val others = layers - layer
        if (others.isEmpty()) return
        val places = scene.layers - layer
        val index = if (row <= 0) places.indexOf(others.first()) + 1 else places.indexOf(others[minOf(row, others.size) - 1])
        scene.moveLayer(layer, index)
    }

    /** First and last level at which the layer is shown, or null where it has no limit. */
    fun firstZoom(layer: MapLayer): Int? = level(layer.maxMetresPerPixel)
    fun lastZoom(layer: MapLayer): Int? = level(layer.minMetresPerPixel)

    fun setFirstZoom(layer: MapLayer, level: Int?) {
        layer.maxMetresPerPixel = level?.let(::metresPerPixel) ?: Double.POSITIVE_INFINITY
        layer.minMetresPerPixel = minOf(layer.minMetresPerPixel, layer.maxMetresPerPixel)
    }

    fun setLastZoom(layer: MapLayer, level: Int?) {
        layer.minMetresPerPixel = level?.let(::metresPerPixel) ?: 0.0
        layer.maxMetresPerPixel = maxOf(layer.maxMetresPerPixel, layer.minMetresPerPixel)
    }

    private fun metresPerPixel(level: Int) = LEVEL_0 / pixelRatio / 2.0.pow(level)

    private fun level(metresPerPixel: Double): Int? = LEVELS.firstOrNull { metresPerPixel(it) == metresPerPixel }

    companion object {
        /** Metres per pixel of zoom level 0, at the equator. */
        private const val LEVEL_0 = 156543.03392804097

        /** The levels to choose from. */
        val LEVELS = 1..20
    }
}

/** What a user can change about a layer, to give it to another one. */
internal class LayerSettings(layer: MapLayer) {
    private val isVisible = layer.isVisible
    private val opacity = layer.opacity
    private val minMetresPerPixel = layer.minMetresPerPixel
    private val maxMetresPerPixel = layer.maxMetresPerPixel

    fun applyTo(layer: MapLayer) {
        layer.isVisible = isVisible
        layer.opacity = opacity
        layer.minMetresPerPixel = minMetresPerPixel
        layer.maxMetresPerPixel = maxMetresPerPixel
    }
}

/** Shows a layer in full at every zoom level. */
internal fun MapLayer.resetSettings() {
    isVisible = true
    opacity = 1f
    minMetresPerPixel = 0.0
    maxMetresPerPixel = Double.POSITIVE_INFINITY
}

/** Puts another picture in the place of [old], with its settings. */
internal fun MapScene.replaceRaster(old: RasterLayer, new: RasterLayer) {
    val place = layers.indexOf(old)
    removeRaster(old)
    addRaster(new)
    moveLayer(new, place)
    LayerSettings(old).applyTo(new)
}
