package aob.gis.prototype

import aob.gis.charts.ChartCell
import aob.gis.charts.ChartDetail
import aob.gis.charts.ChartException
import aob.gis.charts.ChartHit
import aob.gis.charts.ChartLayer
import aob.gis.charts.ChartNames
import aob.gis.charts.ChartPalette
import aob.gis.charts.ChartSettings
import aob.gis.geometry.Bounds
import aob.gis.map.LabelFont
import aob.gis.map.MapScene
import aob.gis.map.RasterLayer
import aob.gis.projection.Equirectangular
import aob.gis.raster.ByteSource
import aob.gis.raster.DepthGrid
import aob.gis.raster.DepthSource
import aob.gis.raster.MemorySource
import aob.gis.raster.RasterException
import aob.gis.raster.ZipFile
import kotlin.concurrent.Volatile
import kotlin.coroutines.Continuation
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.startCoroutine
import kotlin.math.roundToInt

/**
 * Nautical charts from files, as a layer above the map pictures and under everything else. Depth grids are layers just below it.
 */
class Charts(
    private val scene: MapScene,
    private val list: LayerList,
    font: LabelFont?,
    private val pixelRatio: Float,
    private val showWholeWorld: () -> Unit,
) {
    private val layer = ChartLayer(font, pixelRatio).also { it.shapes.name = "Nautical charts" }

    /** The charts once more, below the depth grids, for the water in the gaps of a grid. */
    private val below = ChartLayer(pixelScale = pixelRatio)

    private class Opened(val cells: List<ChartCell>, val grids: Map<String, DepthGrid>, val problems: List<String>)

    /** Depth grids by the names of their files, and a layer for each coordinate system. */
    private val grids = LinkedHashMap<String, DepthGrid>()
    private val gridLayers = HashMap<Int, RasterLayer>()

    /** Files are read on another thread. The next [update] takes the result from here. */
    @Volatile
    private var opened: Result<Opened>? = null

    var isOpening = false
        private set

    /** What went wrong last, or an empty text. */
    var problem = ""
        private set

    /** Goes up when the panels have something new to show. */
    var version = 0
        private set

    val cells: List<ChartCell> get() = layer.cells

    /** The number of open files. */
    val count: Int get() = cells.size + grids.size

    /** What was clicked last, from the smallest thing to the largest. */
    var picked: List<PickedObject> = emptyList()
        private set

    /** The measured depth at the last click, which can come after some time, with the number of the click. */
    @Volatile
    private var measured: Pair<Int, Double>? = null
    private var clicks = 0

    /** A thing on a chart for people: its name, and what is known about it. */
    class PickedObject(val title: String, val properties: List<Pair<String, String>>)

    var palette: Int
        get() = layer.settings.palette.ordinal
        set(value) = change { it.copy(palette = ChartPalette.entries[value]) }

    var detail: Int
        get() = layer.settings.detail.ordinal
        set(value) = change { it.copy(detail = ChartDetail.entries[value]) }

    /** Metres. The other two depths that divide the colours follow it. */
    var safetyDepth: Double
        get() = layer.settings.safetyDepth
        set(value) {
            val depth = if (value.isFinite()) value.coerceIn(0.0, 1000.0) else return
            change { it.copy(safetyDepth = depth, shallowDepth = depth / 2, deepDepth = maxOf(30.0, depth * 2)) }
        }

    var showsSoundings: Boolean
        get() = layer.settings.showsSoundings
        set(value) = change { it.copy(showsSoundings = value) }

    var showsTexts: Boolean
        get() = layer.settings.showsTexts
        set(value) = change { it.copy(showsTexts = value) }

    var inFeet: Boolean
        get() = layer.settings.inFeet
        set(value) = change { it.copy(inFeet = value) }

    private fun change(edit: (ChartSettings) -> ChartSettings) {
        val before = layer.settings.waterColors
        layer.settings = edit(layer.settings)
        if (layer.settings.waterColors != before) for (grid in gridLayers.values) {
            (grid.source as DepthSource).style = depthStyle()
            grid.reload()
        }
        version++
    }

    /** The colours of the charts, with less light on the slopes in the dark. */
    private fun depthStyle() = DepthSource.bands(layer.settings.waterColors, if (layer.settings.palette == ChartPalette.DAY) 0.5f else 0.2f)

    /**
     * Opens charts, given with their names: `.000` files with their updates, depth grids that end
     * with `.h5`, or ZIP files with them. What is open already stays.
     */
    fun open(files: List<Pair<String, ByteSource>>) {
        if (isOpening) return
        isOpening = true
        problem = ""
        version++
        val open: suspend () -> Opened = { read(files) }
        open.startCoroutine(Continuation(EmptyCoroutineContext) { opened = it })
    }

    private suspend fun read(files: List<Pair<String, ByteSource>>): Opened {
        // Each file by its name without folders, because an update can be in another place than its chart.
        val parts = HashMap<String, suspend () -> ByteArray>()
        val problems = ArrayList<String>()
        for ((name, file) in files) {
            if (isZip(name)) {
                // In a browser, every read waits for the next frame, and a ZIP file can have hundreds of files.
                val zip = ZipFile.open(if (file.size < IN_MEMORY) MemorySource(file.read(0, file.size.toInt())) else file)
                for (inside in zip.names) if (isChart(inside)) parts[plainName(inside)] = { zip.read(inside) }
            } else if (isChart(name)) {
                parts[plainName(name)] = { file.read(0, file.size.toInt()) }
            }
        }
        val cells = ArrayList<ChartCell>()
        val grids = LinkedHashMap<String, DepthGrid>()
        for (name in parts.keys.filter(::isGrid).sorted()) {
            try {
                grids[name] = DepthGrid.open(MemorySource(parts.getValue(name)()))
            } catch (error: RasterException) {
                problems += "$name: ${error.message}"
            }
        }
        val groups = parts.keys.filterNot(::isGrid).groupBy { it.substringBeforeLast('.') }
        for ((name, group) in groups) {
            // A read from the file itself lets the browser draw between two charts.
            files.first().second.let { if (it.size > 0) it.read(0, 1) }
            try {
                val base = parts["$name.000"] ?: throw ChartException("The file $name.000 is missing, which its updates change")
                val updates = group.filter { !it.endsWith(".000") }.sorted().map { parts.getValue(it)() }
                cells += ChartCell.read(base(), updates)
            } catch (error: ChartException) {
                problems += if (name in error.message.orEmpty()) error.message.orEmpty() else "$name: ${error.message}"
            }
        }
        if (parts.isEmpty()) problems += "There are no charts in it"
        return Opened(cells, grids, problems)
    }

    /** Call it before each frame. */
    fun update(nowMillis: Int) {
        opened?.let { result ->
            opened = null
            isOpening = false
            version++
            result.onSuccess(::show).onFailure { problem = it.message ?: "The charts could not be opened" }
        }
        measured?.let { (click, depth) ->
            measured = null
            if (click == clicks) {
                picked = listOf(PickedObject("Measured depth", listOf("Depth" to formatDepth(depth)))) + picked
                version++
            }
        }
        updateWater(nowMillis)
        if (cells.isNotEmpty()) layer.update(scene.view, nowMillis)
    }

    /** Where a grid is shown, the charts above it leave out their colours of the water, and those [below] it have them. */
    private fun updateWater(nowMillis: Int) {
        val areas = grids.values.filter { gridLayers[it.epsg]?.let(list::isShown) == true }.map { it.bounds }
        layer.settings = layer.settings.copy(measuredAreas = areas)
        val covered = if (areas.isEmpty()) emptyList() else cells
        if (below.cells != covered) {
            if (below.cells.isEmpty()) scene.addShapes(below.shapes, 0) else if (covered.isEmpty()) scene.removeShapes(below.shapes)
            below.cells = covered
        }
        if (covered.isEmpty()) return
        below.settings = layer.settings.copy(detail = ChartDetail.BASE, showsTexts = false, measuredAreas = emptyList())
        LayerSettings(layer.shapes).applyTo(below.shapes)
        val place = scene.layers.indexOfFirst { it in gridLayers.values }
        if (scene.layers.indexOf(below.shapes) > place) scene.moveLayer(below.shapes, place)
        below.update(scene.view, nowMillis)
    }

    private fun show(new: Opened) {
        // Hundreds of broken files are not worth hundreds of lines.
        problem = new.problems.take(3).joinToString("\n") + if (new.problems.size > 3) "\nand ${new.problems.size - 3} more" else ""
        if (new.grids.isNotEmpty()) {
            grids += new.grids
            showGrids()
        }
        if (new.cells.isEmpty()) {
            // The finest grid, as with charts.
            val grid = new.grids.values.minByOrNull { it.bounds.height } ?: return
            return showPlace(grid.bounds)
        }
        val names = new.cells.map { it.name }.toSet()
        if (cells.isEmpty()) {
            scene.addShapes(layer.shapes, 0)
            layer.shapes.resetSettings()
            list.added[layer.shapes] = AddedLayer(note = { describe() }, remove = ::clearCells)
        }
        layer.cells = cells.filter { it.name !in names } + new.cells
        // Charts of different oceans would only be dots together.
        new.cells.filterNot { it.bounds.isEmpty }.minByOrNull { if (it.scale > 0) it.scale else Int.MAX_VALUE }?.let { showPlace(it.bounds) }
    }

    /** Makes the layers for [grids] again. Each keeps its settings. */
    private fun showGrids() {
        val wanted = grids.values.groupBy { it.epsg }
        for (epsg in gridLayers.keys - wanted.keys) removeGridLayer(epsg)
        for ((epsg, files) in wanted) {
            val old = gridLayers[epsg]
            if ((old?.source as? DepthSource)?.grids == files) continue
            val new = RasterLayer(DepthSource(files, depthStyle())).also { it.name = "Measured depths" }
            if (old == null) scene.addRaster(new) else scene.replaceRaster(old, new)
            old?.let(list.added::remove)
            gridLayers[epsg] = new
            val note = if (files.size == 1) "Depth grid" else "${files.size} depth grids"
            list.added[new] = AddedLayer(note = { note }, remove = {
                grids.values.removeAll { it.epsg == epsg }
                removeGridLayer(epsg)
                version++
            })
        }
    }

    private fun removeGridLayer(epsg: Int) {
        val layer = gridLayers.remove(epsg) ?: return
        scene.removeRaster(layer)
        list.added.remove(layer)
    }

    private fun showPlace(area: Bounds) {
        val degree = Equirectangular.METRES_PER_DEGREE
        val place = Bounds(area.minX * degree, area.minY * degree, area.maxX * degree, area.maxY * degree)
        if (!scene.view.showArea(place, Equirectangular)) {
            showWholeWorld()
            scene.view.showArea(place, Equirectangular)
        }
    }

    /** Takes all charts and depth grids off the map. */
    fun clear() {
        gridLayers.keys.toList().forEach(::removeGridLayer)
        grids.clear()
        clearCells()
    }

    private fun clearCells() {
        scene.removeShapes(layer.shapes)
        list.added.remove(layer.shapes)
        layer.cells = emptyList()
        picked = emptyList()
        problem = ""
        version++
    }

    /** What is on the map, for people. */
    fun describe(): String = when {
        isOpening -> "Opening the charts"
        cells.isEmpty() && grids.isEmpty() -> ""
        grids.isNotEmpty() -> listOf("chart" to cells.size, "depth grid" to grids.size).filter { it.second > 0 }
            .joinToString(" and ") { (name, count) -> if (count == 1) "1 $name" else "$count ${name}s" }
        cells.size == 1 -> cells[0].let { "${it.name}, 1:${it.scale}, edition ${it.edition}, update ${it.update}" }
        else -> "${cells.size} charts"
    }

    /** Finds what is at a pixel for [picked]. Returns false if there is no chart. */
    fun pickAt(x: Float, y: Float): Boolean {
        measureAt(x, y)
        val hits = if (cells.isEmpty()) emptyList() else layer.featuresAt(scene, x, y, CLICK_RADIUS * pixelRatio)
        if (hits.isEmpty() && picked.isEmpty()) return false
        picked = hits.map(::describe)
        version++
        return hits.isNotEmpty()
    }

    /** Reads the measured depth at a pixel for [measured]. */
    private fun measureAt(x: Float, y: Float) {
        val click = ++clicks
        val (longitude, latitude) = scene.view.toGeographic(x.toDouble(), y.toDouble())
        if (longitude.isNaN() || latitude.isNaN()) return
        val sources = gridLayers.values.filter(list::isShown).map { it.source as DepthSource }
        if (sources.isEmpty()) return
        val read: suspend () -> Double? = { sources.firstNotNullOfOrNull { it.depthAt(longitude, latitude) } }
        read.startCoroutine(Continuation(EmptyCoroutineContext) { result -> result.getOrNull()?.let { measured = click to it } })
    }

    fun clearPicked() {
        clicks++
        if (picked.isEmpty()) return
        picked = emptyList()
        version++
    }

    private fun describe(hit: ChartHit): PickedObject {
        val feature = hit.feature
        val properties = ArrayList<Pair<String, String>>()
        hit.depth?.let { properties += "Depth" to formatDepth(it) }
        for ((name, value) in feature.attributes) {
            if (value.isBlank() || name in UNINTERESTING) continue
            properties += ChartNames.attribute(name) to ChartNames.value(name, value)
        }
        properties += "Chart" to "${hit.cell.name}, 1:${hit.cell.scale}"
        val name = feature["OBJNAM"]?.let { ": $it" }.orEmpty()
        return PickedObject(ChartNames.type(feature.type) + name, properties)
    }

    private fun formatDepth(metres: Double) = "${(metres * 10).roundToInt() / 10.0} m"

    companion object {
        private const val CLICK_RADIUS = 8f
        private const val IN_MEMORY = 100_000_000L
        val PALETTES = listOf("Day", "Dusk", "Night")
        val DETAILS = listOf("Base", "Standard", "Everything")
        const val NOTICE = "Not for navigation. The charts are drawn in a simplified way."

        /** For the people who make charts. */
        private val UNINTERESTING = setOf("SCAMIN", "SCAMAX", "SORDAT", "SORIND", "RECDAT", "RECIND", "OBJNAM")

        private fun plainName(name: String) = name.substringAfterLast('/').substringAfterLast('\\').uppercase()

        fun isZip(name: String): Boolean = name.endsWith(".zip", ignoreCase = true)

        private fun isGrid(name: String) = name.endsWith(".h5", ignoreCase = true)

        /** True for a chart, its update or a depth grid. The catalogue of a set of charts looks the same, but has none. */
        /** The end of a name such as `.000`. */
        private fun isEdition(end: String) = end.length == 4 && end[0] == '.' && end.drop(1).all { it in '0'..'9' }

        fun isChart(name: String): Boolean = isGrid(name) || isEdition(name.takeLast(4)) && !plainName(name).startsWith("CATALOG")
    }
}
