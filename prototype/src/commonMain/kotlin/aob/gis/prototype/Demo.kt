package aob.gis.prototype

import aob.gis.formats.GeoJson
import aob.gis.geometry.GeometryBatch
import aob.gis.geometry.GeometryBuilder
import aob.gis.geometry.GeometryType
import aob.gis.geometry.PartType
import aob.gis.map.HeadingLines
import aob.gis.map.IconAtlas
import aob.gis.map.ItemClustering
import aob.gis.map.ItemHighlights
import aob.gis.map.ItemLabels
import aob.gis.map.LabelFont
import aob.gis.map.LabelFormatter
import aob.gis.map.LabelStyle
import aob.gis.map.LineLayer
import aob.gis.map.MapScene
import aob.gis.map.MapView
import aob.gis.map.MovingItems
import aob.gis.projection.AzimuthalEquidistant
import aob.gis.projection.Equirectangular
import aob.gis.projection.Gnomonic
import aob.gis.projection.LambertConformalConic
import aob.gis.projection.LambertCylindrical
import aob.gis.projection.Mercator
import aob.gis.projection.PolarStereographic
import aob.gis.projection.Projection
import aob.gis.projection.TransverseMercator
import aob.gis.projection.WebMercator
import aob.gis.symbols.SymbolIcons
import aob.gis.symbols.SymbolSource
import aob.gis.symbols.SymbolStandard
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.roundToInt

/** Which items show their labels. */
enum class LabelMode { NONE, WHERE_THEY_FIT, ALL }

/** The map that every prototype window shows: coastlines, a grid and simulated moving items. */
class Demo(
    landGeoJson: ByteArray,
    itemCount: Int = ITEM_COUNT,
    width: Int,
    height: Int,
    labelFont: LabelFont? = null,
    val pixelRatio: Float = 1f,
    /** For the texts of tactical graphics, which are bold and 12 pixels high in the standard's libraries. */
    graphicFont: LabelFont? = labelFont,
) {
    private val land = GeoJson.read(landGeoJson).geometries
    private val grid = coordinateGrid()

    private val items = MovingItems(itemCount)
    private val icons = IconAtlas()
    val labels: ItemLabels? = labelFont?.let { ItemLabels(items, icons, it, labelStyle()) }

    val scene = MapScene(
        view = MapView(WebMercator, width, height),
        lines = listOf(
            LineLayer(grid, 0x1D3645, 1f).also { it.name = "Grid" },
            LineLayer(land, 0x5B8296, 1.25f).also { it.name = "Coastlines" },
        ),
        items = items,
        icons = icons,
        labels = labels,
    ).also { it.itemLayer.name = "Moving items" }
    val layers = LayerList(scene, pixelRatio)
    val services = FeatureServices(scene, layers, pixelRatio)
    val feed = SimulatedFeed(scene.items)
    val stats = FrameStats()

    /** Frames around the items that are picked in [list]. */
    private val highlights = ItemHighlights(items, icons, SYMBOL_SIZE * 1.6f * pixelRatio, 3 * pixelRatio)
    val list = ItemList(this, highlights)

    private var symbols: SymbolIcons? = null

    /** Kept while arrows are shown, because the atlas can't forget pictures. */
    private var knownSymbols: SymbolIcons? = null
    val staticPoints: Int get() = land.pointCount + grid.pointCount

    /** Position of the current projection in [PROJECTIONS], or [OWN_PROJECTION]. */
    var projection = 0
        private set

    var labelMode = LabelMode.WHERE_THEY_FIT
        set(value) {
            field = value
            val labels = labels ?: return
            val all = value == LabelMode.ALL
            labels.visible = value != LabelMode.NONE
            labels.avoidOverlap = !all
            labels.maxMetresPerPixel =
                if (all) Double.POSITIVE_INFINITY else LABELS_FROM_METRES_PER_PIXEL / pixelRatio
        }

    /** Number of moving items. */
    var itemCount: Int
        get() = items.capacity
        set(value) {
            val before = items.capacity
            feed.resize(value)
            list.itemCountChanged()
            symbols?.let { for (item in before until value) setSymbol(item, it) }
        }

    /** The time that the last frame was drawn with. */
    var nowMillis = 0

    val coordinates = Coordinates(this, labelFont, pixelRatio)
    val background = Background(scene, coordinates::fileSystem) { if (projection != 0) changeProjection(0) }
    val terrain = Terrain(scene, labelFont, pixelRatio) { if (projection != 0) changeProjection(0) }
    val charts = Charts(scene, layers, labelFont, pixelRatio) { if (projection != 0) changeProjection(0) }
    val sighting = Sighting(scene, terrain, pixelRatio)

    val drawing = Drawing(scene, labelFont, pixelRatio)
    val tactical = Tactical(scene, graphicFont, pixelRatio)
    val measuring = Measuring(scene, labelFont, pixelRatio)
    val selecting = Selecting(this, pixelRatio)

    /** Everything that can take the pointer from the map. */
    val tools: List<MapTool> = listOf(drawing, tactical, measuring, selecting, sighting)
    val activeTool: MapTool? get() = tools.firstOrNull { it.isActive }

    /** Gives the pointer to one tool, or back to the map with null. */
    fun use(tool: MapTool?) {
        for (other in tools) if (other !== tool && other.isActive) other.activate(false)
        if (tool != null && !tool.isActive) tool.activate(true)
    }

    /** Gives a key to the active tool. Without one, it belongs to the drawing, for example to undo. */
    fun press(key: ToolKey) {
        val isUsed = (activeTool ?: drawing).key(key)
        if (!isUsed && key == ToolKey.CANCEL) use(null)
    }

    /** Gives a right click to the active tool. Returns false if there is none. */
    fun secondClick(x: Float, y: Float): Boolean {
        val tool = activeTool ?: return false
        if (!tool.secondClick(x, y)) use(null)
        return true
    }

    init {
        scene.highlights = highlights
        labelMode = LabelMode.WHERE_THEY_FIT
        labels?.formatter = LabelFormatter { item, fields, label ->
            label.borderRgb = SimulatedFeed.SIDE_COLORS[feed.sides[item].toInt()]
            label.line(name(item))
            label.line("${knots(item).roundToInt()} kn  ${course(item).toInt()}°", 0xB4CBD6)
            for ((name, value) in fields) label.line("$name: $value", 0xFFD166)
        }
    }

    /** A made-up name, such as `HOS 00042`. */
    fun name(item: Int): String = "${SIDE_NAMES[feed.sides[item].toInt()]} ${item.toString().padStart(5, '0')}"

    fun knots(item: Int): Float = items.speed(item) / SimulatedFeed.TIME_FACTOR * KNOTS_PER_METRE_PER_SECOND

    /** Direction from 0 to 360 degrees. The % operator is slow on the JVM, and lists read this a lot. */
    fun course(item: Int): Float {
        val course = items.course(item)
        return course - floor(course / 360) * 360
    }

    /** Draws an arrow from every item in its direction of travel. */
    var showsHeadings: Boolean
        get() = scene.headings != null
        set(value) {
            scene.headings = if (value) {
                HeadingLines(22 * pixelRatio, 1.5f * pixelRatio, 7 * pixelRatio)
            } else {
                null
            }
        }

    val showsSymbols: Boolean get() = symbols != null

    /** Where the pictures of the symbols come from, once they have been shown. */
    var symbolSource: SymbolSource? = null
        private set

    /** The standard of the symbols and of new tactical graphics. A graphic on the map keeps its own. */
    var standard: SymbolStandard
        get() = tactical.standard
        set(value) {
            if (tactical.standard == value) return
            tactical.standard = value
            symbols?.let(::setSymbols)
        }

    /** Position in [SYMBOL_CHOICES] of what the items look like. */
    val symbolChoice: Int get() = if (showsSymbols) standard.ordinal else SymbolStandard.entries.size

    /** Draws the items as military symbols of the [standard]. The first [source] stays, with the pictures that it has drawn. */
    fun showSymbols(source: SymbolSource) {
        val symbols = knownSymbols ?: SymbolIcons(source, icons, (SYMBOL_SIZE * pixelRatio).roundToInt())
        if (knownSymbols == null) symbolSource = source
        knownSymbols = symbols
        this.symbols = symbols
        setSymbols(symbols)
    }

    private fun setSymbols(symbols: SymbolIcons) {
        for (item in 0 until items.capacity) setSymbol(item, symbols)
    }

    private fun setSymbol(item: Int, symbols: SymbolIcons) =
        items.setIcon(item, symbols.icon(DemoSymbols.code(feed, item, standard)))

    /** Draws the items as arrows. */
    fun showArrows() {
        symbols = null
        for (item in 0 until items.capacity) items.setIcon(item, 0)
    }

    /** Symbols shrink when zoomed out, so that they don't cover the whole map. */
    fun iconScale(): Float = itemSize(pixelRatio) / (MAX_ITEM_SIZE * pixelRatio)

    /** The item with a label or a symbol at a pixel, or -1. */
    fun itemAt(x: Float, y: Float, nowMillis: Int): Int {
        val label = labels?.itemAt(x, y) ?: -1
        return if (label >= 0) label else scene.itemAt(x, y, nowMillis, SYMBOL_SIZE / 2 * iconScale() * pixelRatio)
    }

    private fun labelStyle() = LabelStyle(
        padding = 5 * pixelRatio, lineWidth = pixelRatio, offsetX = 26 * pixelRatio, offsetY = -44 * pixelRatio,
    )

    /** How long the map takes to become a globe, or flat again. */
    var globeMillis = 1200

    /** True for the 3D globe, false for a flat map. */
    var showsGlobe: Boolean
        get() = scene.showsGlobe
        set(value) {
            if (value) scene.showGlobe(globeMillis) else if (scene.showsGlobe) changeProjection(projection)
        }

    /** What the map shows now, for people. */
    val projectionName: String get() = if (showsGlobe) "3D globe" else scene.view.projection.name

    /** The one of [OWN_PROJECTION]. */
    private var ownProjection: Projection = WebMercator

    /** Shows a flat map in a projection that is not in the list, such as a national grid. */
    fun showProjection(own: Projection) {
        ownProjection = own
        changeProjection(OWN_PROJECTION)
    }

    /** Shows a flat map. The globe unfolds into it. */
    fun changeProjection(index: Int) {
        val view = scene.view
        val next = if (index == OWN_PROJECTION) ownProjection else PROJECTIONS[index].second(view)
        if (view.isGlobe) {
            projection = index
            scene.changeProjection(next, globeMillis)
            return
        }
        val wasZoomedOut = view.isZoomedOut
        projection = index
        scene.changeProjection(next)
        // Someone who looks at the whole map wants to see the whole of the next one too.
        if (wasZoomedOut) view.showAll()
    }

    /** Shows a flat map at once, without unfolding the globe. */
    fun showFlat(index: Int) {
        val millis = globeMillis
        globeMillis = 0
        changeProjection(index)
        globeMillis = millis
    }

    /** Shows nearby items as one marker, or every item again. */
    fun groupItems(on: Boolean, pixelRatio: Float) {
        scene.clustering = if (on) ItemClustering(
            spacingPixels = 56f * pixelRatio,
            // Someone who moved a label or picked an item wants to keep an eye on it.
            keepSingle = { item -> item in highlights || labels?.isMoved(item) == true },
        ) else null
    }

    /** Zooms in on the group at a pixel, and returns false if there is none. */
    fun openGroup(pixelX: Double, pixelY: Double, nowMillis: Int): Boolean {
        val clustering = scene.clustering ?: return false
        if (!layers.isShown(scene.itemLayer)) return false
        val group = clustering.groupAt(pixelX, pixelY, nowMillis)
        if (group < 0) return false
        val place = scene.view.toGeographic(clustering.screenX(group, nowMillis), clustering.screenY(group, nowMillis))
        scene.view.lookAt(place[0], place[1], scene.view.metresPerPixel / 4)
        return true
    }

    /** Length of an item in pixels: small enough to see the map behind it, larger when close. */
    fun itemSize(pixelRatio: Float): Float {
        val zoom = ln(WORLD_METRES_PER_PIXEL / (scene.view.metresPerPixel * pixelRatio)) / ln(2.0)
        return (4 + zoom.toFloat()).coerceIn(4f, MAX_ITEM_SIZE) * pixelRatio
    }

    companion object {
        const val ITEM_COUNT = 100_000
        const val MAX_ITEM_COUNT = 1_000_000
        const val MAX_UPDATES_PER_SECOND = 60.0
        const val BACKGROUND = 0x0B1A24
        const val OWN_PROJECTION = -1

        private const val WORLD_METRES_PER_PIXEL = 40_000.0
        private const val MAX_ITEM_SIZE = 12f
        private const val SYMBOL_SIZE = 36f
        private const val LABELS_FROM_METRES_PER_PIXEL = 2_500.0
        private const val KNOTS_PER_METRE_PER_SECOND = 1.943844f
        private val SIDE_NAMES = listOf("FRD", "HOS", "NEU", "UNK")

        /** The standards of the symbols, and arrows instead of symbols. */
        val SYMBOL_CHOICES: List<String> = SymbolStandard.entries.map { it.title } + "Arrows"

        /** Some are made for the middle of the screen. Choosing them again moves them to where it is by then. */
        val PROJECTIONS = listOf(
            "Web Mercator" to { _: MapView -> WebMercator },
            "UTM" to { view: MapView ->
                val center = view.middle()
                TransverseMercator.utmFor(center[0], center[1])
            },
            "Arctic" to { _: MapView -> PolarStereographic.ARCTIC },
            "Antarctic" to { _: MapView -> PolarStereographic.ANTARCTIC },
            "Lambert cylindrical" to { _: MapView -> LambertCylindrical() },
            "Geographic" to { _: MapView -> Equirectangular },
            "Lambert conformal conic" to { view: MapView ->
                val center = view.middle()
                LambertConformalConic.around(center[0], center[1])
            },
            "Azimuthal equidistant" to { view: MapView ->
                val center = view.middle()
                AzimuthalEquidistant(center[0], center[1])
            },
            "Mercator (constant bearing)" to { _: MapView -> Mercator() },
            "Gnomonic (great circles)" to { view: MapView ->
                val center = view.middle()
                Gnomonic(center[0], center[1])
            },
        )

        /** Lines every 10 degrees with a point every quarter degree. */
        private fun coordinateGrid(): GeometryBatch = GeometryBuilder().apply {
            fun line(from: Int, to: Int, point: (Double) -> Unit) {
                beginGeometry(GeometryType.LINE_STRING)
                beginPart(PartType.LINE_STRING)
                beginRing()
                for (quarter in from * 4..to * 4) point(quarter / 4.0)
            }
            for (longitude in -180 until 180 step 10) line(-80, 80) { point(longitude.toDouble(), it) }
            for (latitude in -80..80 step 10) line(-180, 180) { point(it, latitude.toDouble()) }
        }.build()
    }
}
