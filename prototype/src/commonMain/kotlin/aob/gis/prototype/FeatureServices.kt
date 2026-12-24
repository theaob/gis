package aob.gis.prototype

import aob.gis.geometry.Bounds
import aob.gis.map.MapScene
import aob.gis.map.ShapeStyle
import aob.gis.projection.Equirectangular
import aob.gis.wfs.WfsFeature
import aob.gis.wfs.WfsLayer
import aob.gis.wfs.WfsService
import aob.gis.wfs.WfsType
import kotlin.concurrent.Volatile
import kotlin.coroutines.Continuation
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.startCoroutine

/** Map data from feature services (WFS): one server at a time to choose from, and the layers that were added. */
class FeatureServices(private val scene: MapScene, private val list: LayerList, private val pixelRatio: Float) {
    /** The server that was connected last, or null. */
    var service: WfsService? = null
        private set
    var isConnecting = false
        private set

    /** Why there is no connection, or an empty text. */
    var problem = ""
        private set

    /** A server answers on another thread. The next [update] takes it from here. */
    @Volatile
    private var answered: Pair<String, Result<WfsService>>? = null

    /** Sent with each request. A desktop program should name itself, and browsers do so on their own. */
    var headers: Map<String, String> = emptyMap()

    /** The address that [connect] was called with last. Older answers don't count. */
    private var address = ""

    private val added = ArrayList<WfsLayer>()
    private var addedInAll = 0

    /** From bottom to top, as they were added. */
    val layers: List<WfsLayer> get() = added

    /** Goes up when the panels have something new to show. */
    var version = 0
        private set

    /** The feature that was clicked last, as title and properties, or null. */
    var picked: PickedFeature? = null
        private set

    class PickedFeature(val title: String, val properties: List<Pair<String, String>>, val layer: WfsLayer, val feature: WfsFeature)

    fun connect(typed: String) {
        val text = typed.trim()
        if (text.isEmpty()) return
        address = if ("://" in text) text else "https://$text"
        val asked = address
        problem = ""
        service = null
        isConnecting = true
        version++
        val open: suspend () -> WfsService = { WfsService.open(asked, headers) }
        open.startCoroutine(Continuation(EmptyCoroutineContext) { answered = asked to it })
    }

    /** Call it before each frame. */
    fun update(nowMillis: Int) {
        answered?.let { (asked, result) ->
            answered = null
            if (asked == address && isConnecting) {
                isConnecting = false
                service = result.getOrNull()
                problem = when {
                    result.isFailure -> result.exceptionOrNull()?.message ?: "The server can't be used"
                    service?.types.isNullOrEmpty() -> "The server has no data to offer"
                    else -> ""
                }
                version++
            }
        }
        for (layer in added) layer.update(scene.view, nowMillis)
    }

    /** The layer that shows a type of the connected server, or null. */
    fun layer(type: WfsType): WfsLayer? = added.firstOrNull { it.service === service && it.type === type }

    /** Puts a type of the connected server on the map, under the moving items. */
    fun add(type: WfsType) {
        val service = service ?: return
        if (!type.isReadable || layer(type) != null) return
        val layer = WfsLayer(service, type, style = WfsLayer.style(COLORS[addedInAll++ % COLORS.size]))
        val names = scene.layers.map { it.name }
        layer.shapes.name = generateSequence(1) { it + 1 }.map { if (it == 1) type.title else "${type.title} ($it)" }.first { it !in names }
        layer.shapes.pixelScale = pixelRatio
        scene.addShapes(layer.shapes)
        added += layer
        list.added[layer.shapes] = AddedLayer(note = { note(layer) }, remove = { remove(layer) })
        showPlace(type)
        version++
    }

    fun remove(layer: WfsLayer) {
        if (!added.remove(layer)) return
        if (picked?.layer === layer) pick(null, null)
        scene.removeShapes(layer.shapes)
        list.added.remove(layer.shapes)
        version++
    }

    /** Moves the map to the data if none of it is on the screen, or if it would only be a dot. */
    private fun showPlace(type: WfsType) {
        val area = type.area ?: return
        val seen = scene.view.visibleArea()
        val isSeen = area.minY <= seen.maxY && area.maxY >= seen.minY &&
            listOf(-360, 0, 360).any { area.minX + it <= seen.maxX && area.maxX + it >= seen.minX }
        val isDot = maxOf(area.width / seen.width, area.height / seen.height) < DOT
        if (isSeen && !isDot) return
        val degree = Equirectangular.METRES_PER_DEGREE
        scene.view.showArea(Bounds(area.minX * degree, area.minY * degree, area.maxX * degree, area.maxY * degree), Equirectangular)
    }

    /** What a layer shows, for people. */
    private fun note(layer: WfsLayer): String {
        val count = grouped(layer.featureCount)
        return when {
            layer.problem.isNotEmpty() -> layer.problem
            layer.isLoading -> "Loading"
            !list.isShown(layer.shapes) -> ""
            layer.isComplete -> if (layer.featureCount == 1) "1 feature here" else "$count features here"
            layer.featureCount == 0 -> ""
            else -> layer.matchedCount?.let { "$count of ${grouped(it)} features here. Zoom in to see all." }
                ?: "$count features here, and there are more. Zoom in to see all."
        }
    }

    /** Shows what is known about the feature at a pixel. Returns false if there is none. */
    fun pickAt(x: Float, y: Float): Boolean {
        for (shapes in scene.layers.asReversed()) {
            val layer = added.firstOrNull { it.shapes === shapes } ?: continue
            val feature = layer.featureAt(scene, x, y, CLICK_RADIUS * pixelRatio) ?: continue
            pick(layer, feature)
            return true
        }
        pick(null, null)
        return false
    }

    fun clearPicked() = pick(null, null)

    private fun pick(layer: WfsLayer?, feature: WfsFeature?) {
        if (layer == null && picked == null) return
        picked?.let { before -> restyle(before) { WfsLayer.style(before.color)(before.feature) } }
        picked = if (layer == null || feature == null) null else {
            val properties = feature.properties
            val name = properties.entries.firstOrNull { (key, value) -> key.lowercase() in NAME_KEYS && value is String && value.isNotBlank() }
            PickedFeature(
                name?.value as? String ?: feature.id ?: layer.type.title,
                properties.map { (key, value) -> key to describe(value) }, layer, feature,
            )
        }
        picked?.let { now -> restyle(now) { it.copy(lineRgb = 0xFFFFFF, lineWidth = it.lineWidth + 2) } }
        version++
    }

    /** The colour that the layer has, which its shapes tell. */
    private val PickedFeature.color: Int
        get() = layer.shapesOf(feature).firstOrNull()?.let { layer.shapes[it] }?.style?.fillRgb ?: COLORS[0]

    private fun restyle(picked: PickedFeature, change: (ShapeStyle) -> ShapeStyle) {
        // After a new load, the feature is another one, and there is nothing to change.
        for (id in picked.layer.shapesOf(picked.feature)) {
            val shape = picked.layer.shapes[id] ?: continue
            picked.layer.shapes[id] = shape.copy(style = change(shape.style))
        }
    }

    companion object {
        private const val CLICK_RADIUS = 6f

        /** The share of the screen under which data is too small to see. */
        private const val DOT = 0.05
        private val COLORS = listOf(0xF4A259, 0xC792EA, 0x7BD389, 0xFF8FA3, 0xE9D758, 0x5AA9E6)
        private val NAME_KEYS = setOf("name", "title", "label", "name_en", "state_name")

        private fun describe(value: Any?): String = when (value) {
            null -> ""
            is Double -> if (value % 1.0 == 0.0 && value in -1e15..1e15) value.toLong().toString() else value.toString()
            else -> value.toString()
        }

        private fun grouped(number: Int): String = number.toString().reversed().chunked(3).joinToString(",").reversed()
    }
}

/** What the app knows about a layer that the user has added. */
class AddedLayer(val note: () -> String, val remove: () -> Unit)
