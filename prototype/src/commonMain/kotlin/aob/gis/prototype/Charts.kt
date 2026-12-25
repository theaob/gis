package aob.gis.prototype

import aob.gis.charts.ChartCell
import aob.gis.charts.ChartDetail
import aob.gis.charts.ChartException
import aob.gis.charts.ChartHit
import aob.gis.charts.ChartLayer
import aob.gis.charts.ChartNames
import aob.gis.charts.ChartPalette
import aob.gis.charts.ChartSettings
import aob.gis.charts.S57
import aob.gis.geometry.Bounds
import aob.gis.map.LabelFont
import aob.gis.map.MapScene
import aob.gis.projection.Equirectangular
import aob.gis.raster.ByteSource
import aob.gis.raster.MemorySource
import aob.gis.raster.ZipFile
import kotlin.concurrent.Volatile
import kotlin.coroutines.Continuation
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.startCoroutine
import kotlin.math.roundToInt

/** Nautical charts from files, as a layer above the map pictures and under everything else. */
class Charts(
    private val scene: MapScene,
    private val list: LayerList,
    font: LabelFont?,
    private val pixelRatio: Float,
    private val showWholeWorld: () -> Unit,
) {
    private val layer = ChartLayer(font, pixelRatio).also { it.shapes.name = "Nautical charts" }

    private class Opened(val cells: List<ChartCell>, val problems: List<String>)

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

    /** What was clicked last, from the smallest thing to the largest. */
    var picked: List<PickedObject> = emptyList()
        private set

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
        layer.settings = edit(layer.settings)
        version++
    }

    /** Opens charts, given with their names: `.000` files with their updates, or ZIP files with them. The charts from before stay. */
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
        val groups = parts.keys.groupBy { it.substringBeforeLast('.') }
        for ((name, group) in groups) {
            // A read from the file itself lets the browser draw between two charts.
            files.first().second.let { if (it.size > 0) it.read(0, 1) }
            try {
                val base = parts["$name.000"] ?: throw ChartException("The file $name.000 is missing, which its updates change")
                val updates = group.filter { !it.endsWith(".000") }.sorted().map { parts.getValue(it)() }
                cells += S57.read(base(), updates)
            } catch (error: ChartException) {
                problems += if (name in error.message.orEmpty()) error.message.orEmpty() else "$name: ${error.message}"
            }
        }
        if (groups.isEmpty()) problems += "There are no charts in it"
        return Opened(cells, problems)
    }

    /** Call it before each frame. */
    fun update(nowMillis: Int) {
        opened?.let { result ->
            opened = null
            isOpening = false
            version++
            result.onSuccess(::show).onFailure { problem = it.message ?: "The charts could not be opened" }
        }
        if (cells.isNotEmpty()) layer.update(scene.view, nowMillis)
    }

    private fun show(new: Opened) {
        // Hundreds of broken files are not worth hundreds of lines.
        problem = new.problems.take(3).joinToString("\n") + if (new.problems.size > 3) "\nand ${new.problems.size - 3} more" else ""
        if (new.cells.isEmpty()) return
        val names = new.cells.map { it.name }.toSet()
        if (cells.isEmpty()) {
            scene.addShapes(layer.shapes, 0)
            layer.shapes.resetSettings()
            list.added[layer.shapes] = AddedLayer(note = { describe() }, remove = ::clear)
        }
        layer.cells = cells.filter { it.name !in names } + new.cells
        showPlace(new.cells)
    }

    private fun showPlace(cells: List<ChartCell>) {
        // Charts of different oceans would only be dots together.
        val area = cells.filterNot { it.bounds.isEmpty }.minByOrNull { if (it.scale > 0) it.scale else Int.MAX_VALUE }?.bounds ?: return
        val degree = Equirectangular.METRES_PER_DEGREE
        val place = Bounds(area.minX * degree, area.minY * degree, area.maxX * degree, area.maxY * degree)
        if (!scene.view.showArea(place, Equirectangular)) {
            showWholeWorld()
            scene.view.showArea(place, Equirectangular)
        }
    }

    /** Takes all charts off the map. */
    fun clear() {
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
        cells.isEmpty() -> ""
        cells.size == 1 -> cells[0].let { "${it.name}, 1:${it.scale}, edition ${it.edition}, update ${it.update}" }
        else -> "${cells.size} charts"
    }

    /** Finds what is at a pixel for [picked]. Returns false if there is no chart. */
    fun pickAt(x: Float, y: Float): Boolean {
        val hits = if (cells.isEmpty()) emptyList() else layer.featuresAt(scene, x, y, CLICK_RADIUS * pixelRatio)
        if (hits.isEmpty() && picked.isEmpty()) return false
        picked = hits.map(::describe)
        version++
        return hits.isNotEmpty()
    }

    fun clearPicked() {
        if (picked.isEmpty()) return
        picked = emptyList()
        version++
    }

    private fun describe(hit: ChartHit): PickedObject {
        val feature = hit.feature
        val properties = ArrayList<Pair<String, String>>()
        hit.depth?.let { properties += "Depth" to "${(it * 10).roundToInt() / 10.0} m" }
        for ((name, value) in feature.attributes) {
            if (value.isBlank() || name in UNINTERESTING) continue
            properties += ChartNames.attribute(name) to ChartNames.value(name, value)
        }
        properties += "Chart" to "${hit.cell.name}, 1:${hit.cell.scale}"
        val name = feature["OBJNAM"]?.let { ": $it" }.orEmpty()
        return PickedObject(ChartNames.type(feature.type) + name, properties)
    }

    companion object {
        private const val CLICK_RADIUS = 8f
        private const val IN_MEMORY = 100_000_000L
        val PALETTES = listOf("Day", "Dusk", "Night")
        val DETAILS = listOf("Base", "Standard", "Everything")
        const val NOTICE = "Not for navigation. The charts are drawn in a simplified way."

        /** For the people who make charts. */
        private val UNINTERESTING = setOf("SCAMIN", "SCAMAX", "SORDAT", "SORIND", "RECDAT", "RECIND", "OBJNAM")
        private val CHART_NAME = Regex(""".*\.[0-9]{3}""")

        private fun plainName(name: String) = name.substringAfterLast('/').substringAfterLast('\\').uppercase()

        fun isZip(name: String): Boolean = name.endsWith(".zip", ignoreCase = true)

        /** True for a chart or its update. The catalogue of a set of charts looks the same, but has none. */
        fun isChart(name: String): Boolean = CHART_NAME.matches(name) && !plainName(name).startsWith("CATALOG")
    }
}
