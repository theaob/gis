package aob.gis.wfs

import aob.gis.geometry.Bounds
import aob.gis.geometry.GeometryType
import aob.gis.map.LabelFont
import aob.gis.map.MapScene
import aob.gis.map.MapView
import aob.gis.map.Shape
import aob.gis.map.ShapeLayer
import aob.gis.map.ShapeStyle
import kotlin.concurrent.Volatile
import kotlin.coroutines.Continuation
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.startCoroutine

/**
 * Shows one type of a [WfsService] on a map, and loads what is on the screen.
 *
 * Add [shapes] to the map with [MapScene.addShapes], and call [update] before each frame. When the map
 * stops somewhere new, the features there are loaded, with some room around them. What was there stays until
 * they arrive. If the server has more than [limit], a closer view loads again and shows more.
 *
 * @param limit the most features to show at once.
 * @param font for [text]. Without it there are no texts.
 * @param text what to write at each feature. On the desktop, this and [style] run on another thread.
 * @param style the look of each feature.
 */
public class WfsLayer(
    public val service: WfsService,
    public val type: WfsType,
    public val limit: Int = 5_000,
    font: LabelFont? = null,
    private val text: (WfsFeature) -> String = { "" },
    private val style: (WfsFeature) -> ShapeStyle = style(0x80E0FF),
) {
    /** The layer for the map. Its visibility, opacity and zoom range work as usual. A hidden layer loads nothing. */
    public val shapes: ShapeLayer = ShapeLayer(font).also { it.name = type.title }

    private class Loaded(val area: Bounds, val features: List<WfsFeature>, val shapes: List<Shape>, val owners: IntArray, val matched: Int?, val isComplete: Boolean)

    /** What the shapes on the map show, or null before the first answer. */
    private var shown: Loaded? = null

    /** The number of the first shape on the map. The others follow without a gap. */
    private var firstShape = 0

    /** An answer that arrived on another thread. The next [update] takes it from here. */
    @Volatile
    private var arrived: Result<Loaded>? = null
    private var isStale = false
    private var failures = 0
    private var retryAt = 0

    private var lastView = emptyList<Any>()
    private var movedAt = 0
    private var isChecked = false

    public var isLoading: Boolean = false
        private set

    /** What went wrong last, or an empty text. The layer tries again by itself. */
    public var problem: String = ""
        private set

    /** Number of features on the map. */
    public val featureCount: Int get() = shown?.features?.size ?: 0

    /** How many the server has in the area that was loaded, or null if it doesn't say. */
    public val matchedCount: Int? get() = shown?.matched

    /** False if the server has more features in the loaded area than are shown. */
    public val isComplete: Boolean get() = shown?.isComplete ?: false

    /** Loads the features again, because they may have changed on the server. */
    public fun reload() {
        isStale = true
        isChecked = false
        failures = 0
        retryAt = movedAt
    }

    /** Loads what is missing on the screen. Call it before each frame, from the thread that draws. */
    public fun update(view: MapView, nowMillis: Int) {
        arrived?.let {
            arrived = null
            isLoading = false
            take(it, nowMillis)
        }
        val now = listOf(
            view.centerX, view.centerY, view.metresPerPixel, view.width, view.height, view.projection.name, view.globeBend,
        )
        if (now != lastView) {
            // The first view needs no time to come to rest.
            movedAt = if (lastView.isEmpty()) nowMillis - SETTLE_MILLIS else nowMillis
            lastView = now
            isChecked = false
        }
        if (isLoading || isChecked || nowMillis - movedAt < SETTLE_MILLIS || !shapes.isShownAt(view.metresPerPixel)) return
        if (failures > 0 && nowMillis - retryAt < 0) return
        val area = view.visibleArea()
        if (area.isEmpty) return
        isChecked = true
        val wanted = withRoom(area)
        val before = shown
        if (!isStale && failures == 0 && before != null && before.area.covers(area)) {
            val isCloser = wanted.width * wanted.height < before.area.width * before.area.height * CLOSER
            if (before.isComplete || !isCloser) return
        }
        isStale = false
        isLoading = true
        val load: suspend () -> Loaded = { load(wanted) }
        load.startCoroutine(Continuation(EmptyCoroutineContext) { arrived = it })
    }

    private suspend fun load(area: Bounds): Loaded {
        val holdsAll = type.area?.let { area.covers(it) } ?: (area == WORLD)
        val boxes = when {
            holdsAll -> listOf(null)
            area.maxX > 180 -> listOf(area.copy(maxX = 180.0), area.copy(minX = -180.0, maxX = area.maxX - 360))
            else -> listOf(area)
        }
        val answers = boxes.map { service.features(type, it, limit) }
        val features = ArrayList<WfsFeature>()
        val known = HashSet<String>()
        for (answer in answers) for (i in 0 until answer.size) {
            val feature = WfsFeature(answer.data, i)
            // A feature on longitude 180 comes with both boxes.
            if (answers.size > 1) feature.id?.let { if (!known.add(it)) continue }
            features += feature
        }
        val shapes = ArrayList<Shape>(features.size)
        val owners = ArrayList<Int>(features.size)
        features.forEachIndexed { index, feature ->
            val forms = feature.forms()
            if (forms.isEmpty()) return@forEachIndexed
            val style = style(feature)
            // Of many parts, the largest one gets the text.
            val named = if (forms.size == 1) forms[0] else forms.maxBy { form -> form.rings().sumOf { it.size } }
            val text = text(feature)
            for (form in forms) {
                shapes += Shape(form, style, if (form === named) text else "")
                owners += index
            }
        }
        val isComplete = answers.all { it.isComplete }
        return Loaded(
            // Once the server has sent all that it has, there is nothing more anywhere.
            area = if (holdsAll && isComplete) WORLD else area,
            features, shapes, owners.toIntArray(),
            matched = if (isComplete) features.size else answers.map { it.matched ?: return@map null }.reduce { a, b -> if (a == null || b == null) null else a + b },
            isComplete,
        )
    }

    private fun take(result: Result<Loaded>, nowMillis: Int) {
        val loaded = result.getOrElse { error ->
            problem = error.message ?: error::class.simpleName.orEmpty()
            retryAt = nowMillis + (FIRST_RETRY_MILLIS shl minOf(failures++, MAX_DOUBLINGS))
            isChecked = false
            return
        }
        problem = ""
        failures = 0
        isChecked = false
        shown = loaded
        shapes.clear()
        firstShape = 0
        for (shape in loaded.shapes) {
            val id = shapes.add(shape)
            if (firstShape == 0) firstShape = id
        }
    }

    /** The feature that a shape of [shapes] belongs to, or null. */
    public fun featureOf(shape: Int): WfsFeature? {
        val loaded = shown ?: return null
        return loaded.owners.getOrNull(shape - firstShape)?.let(loaded.features::get)
    }

    /** The topmost feature at a pixel, or null. See [MapScene.shapeAt]. */
    public fun featureAt(scene: MapScene, pixelX: Float, pixelY: Float, radius: Float): WfsFeature? =
        scene.shapeAt(shapes, pixelX, pixelY, radius).takeIf { it >= 0 }?.let(::featureOf)

    /** The shapes that show a feature, one for each of its parts. Empty if it is no longer on the map. */
    public fun shapesOf(feature: WfsFeature): List<Int> {
        val loaded = shown ?: return emptyList()
        return loaded.owners.indices.filter { loaded.features[loaded.owners[it]] === feature }.map { firstShape + it }
    }

    public companion object {
        private const val SETTLE_MILLIS = 300
        private const val FIRST_RETRY_MILLIS = 5_000
        private const val MAX_DOUBLINGS = 5

        /** Part of the screen that is loaded beyond each of its edges, so that short ways load nothing. */
        private const val ROOM = 0.25

        /** An incomplete layer loads again when the area is this much smaller. */
        private const val CLOSER = 0.5

        private val WORLD = Bounds(-180.0, -90.0, 180.0, 90.0)

        /** A look in one colour, with larger dots for points and a light filling for areas. */
        public fun style(rgb: Int): (WfsFeature) -> ShapeStyle {
            val point = ShapeStyle(lineRgb = rgb, lineWidth = 8f)
            val line = ShapeStyle(lineRgb = rgb, lineWidth = 2f)
            val area = ShapeStyle(lineRgb = rgb, lineWidth = 1.5f, fillOpacity = 0.2f)
            return { feature ->
                when (feature.type) {
                    GeometryType.POINT, GeometryType.MULTI_POINT -> point
                    GeometryType.LINE_STRING, GeometryType.MULTI_LINE_STRING -> line
                    else -> area
                }
            }
        }

        internal fun withRoom(area: Bounds): Bounds {
            val acrossRoom = area.width * ROOM
            val upRoom = area.height * ROOM
            val south = maxOf(area.minY - upRoom, -90.0)
            val north = minOf(area.maxY + upRoom, 90.0)
            if (area.width + 2 * acrossRoom >= 360) return Bounds(-180.0, south, 180.0, north)
            val west = (area.minX - acrossRoom).let { if (it < -180) it + 360 else it }
            return Bounds(west, south, west + area.width + 2 * acrossRoom, north)
        }

        /** True if all of [other] is inside. Both can reach past longitude 180. */
        internal fun Bounds.covers(other: Bounds): Boolean {
            if (other.minY < minY || other.maxY > maxY) return false
            return width >= 360 || listOf(-360, 0, 360).any { other.minX + it >= minX && other.maxX + it <= maxX }
        }
    }
}
