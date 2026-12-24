package aob.gis.prototype

import aob.gis.map.LabelFont
import aob.gis.map.MapScene
import aob.gis.map.RasterLayer
import aob.gis.map.ShapeStyle
import aob.gis.raster.AspectStyle
import aob.gis.raster.ByteSource
import aob.gis.raster.ContourLayer
import aob.gis.raster.DtedFile
import aob.gis.raster.DtedPack
import aob.gis.raster.DtedSource
import aob.gis.raster.HeightStyle
import aob.gis.raster.RasterException
import aob.gis.raster.Slope
import aob.gis.raster.SlopeStyle
import kotlin.concurrent.Volatile
import kotlin.coroutines.Continuation
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.startCoroutine
import kotlin.math.roundToInt

/** How the demo draws heights. */
enum class TerrainLook(val title: String) {
    HIDDEN("Hidden"),
    RELIEF("Coloured heights"),
    GRAY("Gray height map"),
    SHADING("Hill shading only"),
    SLOPE("Slope"),
    ASPECT("Slope direction"),
}

/**
 * Heights of the whole world and from DTED files, above the background and under the coastlines, and contour lines
 * under the shapes.
 */
class Terrain(
    private val scene: MapScene,
    private val font: LabelFont?,
    private val pixelRatio: Float,
    private val showWholeWorld: () -> Unit,
) {
    /**
     * @param own the files that someone opened, without the rest of the world, or null.
     * @param problem why the rest of the world is missing, or an empty text.
     */
    private class Opened(val source: DtedSource, val own: DtedSource?, val credit: String, val problem: String) {
        /** Found when it is needed, because that takes a look into every file. */
        var gray: HeightStyle? = null
    }

    /** Files are opened on another thread. The next [update] takes the result from here. */
    @Volatile
    private var opened: Pair<Int, Result<Opened>>? = null
    private var openings = 0

    /** Kept, because it never changes. */
    @Volatile
    private var world: DtedPack? = null

    private var layer: RasterLayer? = null
    private var shown: Opened? = null
    private var fileProblem = ""

    private var pointerX = Double.NaN
    private var pointerY = Double.NaN
    private var askedLongitude = Double.NaN
    private var askedLatitude = Double.NaN
    private var isAsking = false

    @Volatile
    private var measured: Pair<Opened, Result<ClosedFloatingPointRange<Double>?>>? = null
    private var measuring: Opened? = null

    @Volatile
    private var answer: Result<Pair<Double, Slope?>?>? = null

    /** The height under the pointer in metres and feet, or an empty text. */
    var heightText = ""
        private set

    /** How steep the land is under the pointer, and where it faces, or an empty text. */
    var slopeText = ""
        private set

    private var contours: ContourLayer? = null

    /** Position of the current choice in [CONTOURS]. The layer list can hide the lines too. */
    var contourChoice: Int
        get() = if (contours?.shapes?.isVisible == false) 0 else chosenContours
        set(value) {
            val layer = contours
            // A hidden layer keeps its interval for when it is shown again.
            if (layer == null || value != 0) chosenContours = value
            layer?.shapes?.isVisible = value != 0
            layer?.interval = CONTOUR_INTERVALS[chosenContours]
        }
    private var chosenContours = 0

    /** What the contour lines show, or an empty text. */
    val contourText: String
        get() = contours?.takeIf { showsContours }?.shownInterval?.let { "Contour lines every ${it.roundToInt()} m" }.orEmpty()

    private val showsContours: Boolean get() = contours?.shapes?.isShownAt(scene.view.metresPerPixel) == true

    /** True until files are opened for the first time. */
    val isEmpty: Boolean get() = openings == 0

    val credit: String get() = if (isShown || showsContours) shown?.credit.orEmpty() else ""

    /** What went wrong last, or an empty text. */
    val problem: String get() = fileProblem.ifEmpty { layer?.lastError?.message ?: contours?.problem.orEmpty() }

    /** The look of the layer, also while it is hidden. */
    private var chosen = TerrainLook.HIDDEN

    /** How the terrain is drawn, or [TerrainLook.HIDDEN] if its layer is hidden, here or in the layer list. */
    var look: TerrainLook
        get() = if (layer?.isVisible == false) TerrainLook.HIDDEN else chosen
        set(value) {
            val layer = layer
            // A hidden layer keeps its look for when it is shown again.
            if (layer == null || value != TerrainLook.HIDDEN) chosen = value
            layer?.isVisible = value != TerrainLook.HIDDEN
            applyLook()
        }

    /** The heights of the open files, also while the layer is hidden. */
    val source: DtedSource? get() = shown?.source

    private val isShown: Boolean get() = layer?.isShownAt(scene.view.metresPerPixel) == true

    /** What the colours of the terrain mean, or null if they have no meaning. */
    val legend: TerrainLegend?
        get() = if (!isShown) null else when (val style = shown?.source?.style) {
            // Nothing on Earth reaches the last colour.
            is HeightStyle -> style.colors.filter { it.first < 9000 }.takeIf { it.isNotEmpty() }?.let { colors ->
                val low = colors.first().first
                val high = colors.last().first
                TerrainLegend(
                    colors.map { (height, rgb) -> (height - low) / (high - low) to rgb },
                    listOf(0.0, 0.5, 1.0).map { it to "${(low + (high - low) * it).roundToInt()} m" },
                )
            }
            is SlopeStyle -> TerrainLegend(
                style.colors.flatMapIndexed { index, (slope, rgb) ->
                    listOf(slope / STEEPEST to rgb, (style.colors.getOrNull(index + 1)?.first ?: STEEPEST) / STEEPEST to rgb)
                },
                listOf(0, 15, 30, 45).map { it / STEEPEST to "$it°" },
            )
            is AspectStyle -> TerrainLegend(
                (0..style.colors.size).flatMap { index ->
                    val rgb = style.colors[index % style.colors.size]
                    listOf(-0.5, 0.5).map { ((index + it) / style.colors.size).coerceIn(0.0, 1.0) to rgb }
                },
                listOf("North", "East", "South", "West", "North").mapIndexed { index, name -> index / 4.0 to name },
            )
            null -> null
        }

    /**
     * Opens DTED files, given with their names, in place of the ones before, and moves the map there. Around them
     * and in their gaps, the terrain that comes with the demo shows the rest of the world.
     */
    fun open(files: List<Pair<String, ByteSource>>, credit: String): Unit = open(files, credit, isIncluded = false)

    /** Opens the terrain that comes with the demo. The map stays where it is. @param sample the files in [SAMPLE]. */
    fun openIncluded(sample: List<Pair<String, ByteSource>>): Unit = open(sample, WORLD_CREDIT, isIncluded = true)

    private fun open(files: List<Pair<String, ByteSource>>, credit: String, isIncluded: Boolean) {
        fileProblem = ""
        val number = ++openings
        val open: suspend () -> Opened = {
            val own = files.map { (name, file) ->
                try {
                    DtedFile.open(file)
                } catch (error: RasterException) {
                    throw RasterException("$name: ${error.message}", error)
                }
            }
            var problem = ""
            val rest = try {
                (world ?: DtedPack.open(::loadWorldTerrain).also { world = it }).files
            } catch (error: RasterException) {
                // People can still work with their own files.
                if (own.isEmpty()) throw error
                problem = error.message.orEmpty()
                emptyList()
            }
            val credits = listOf(credit, if (rest.isEmpty()) "" else WORLD_CREDIT).filter { it.isNotEmpty() }.distinct()
            val source = DtedSource(own + rest)
            source.isSeaClear = true
            Opened(source, if (isIncluded) null else DtedSource(own), credits.joinToString(" · "), problem)
        }
        open.startCoroutine(Continuation(EmptyCoroutineContext) { opened = number to it })
    }

    /** Remembers which pixel the pointer is on. */
    fun pointAt(x: Double, y: Double) {
        pointerX = x
        pointerY = y
    }

    /** Call it in each frame. */
    fun update(nowMillis: Int) {
        opened?.let { (number, result) ->
            opened = null
            // Only the files that were chosen last count.
            if (number == openings) result.fold(::show) { fileProblem = it.message ?: "The DTED files could not be opened ($it)" }
        }
        measured?.let { (files, result) ->
            measured = null
            val range = result.getOrElse {
                fileProblem = it.message.orEmpty()
                null
            } ?: 0.0..0.0
            files.gray = HeightStyle.gray(range.start, maxOf(range.endInclusive, range.start + 1))
            applyLook()
        }
        answer?.let { result ->
            answer = null
            isAsking = false
            val known = result.getOrNull()
            heightText = known?.first?.let { "${it.roundToInt()} m (${(it * FEET_PER_METRE).roundToInt()} ft)" }.orEmpty()
            slopeText = known?.second?.let(::describe).orEmpty()
        }
        contours?.update(scene.view, nowMillis)
        contours?.style = contourStyle()
        askHeight()
    }

    /** Asks for one height at a time, so that a fast pointer can't pile up questions. */
    private fun askHeight() {
        val source = shown?.source
        if (source == null || !(isShown || showsContours) || pointerX.isNaN()) {
            heightText = ""
            slopeText = ""
            askedLongitude = Double.NaN
            return
        }
        if (isAsking) return
        // The map can move under a pointer that rests.
        val (longitude, latitude) = scene.view.toGeographic(pointerX, pointerY)
        if (longitude == askedLongitude && latitude == askedLatitude) return
        askedLongitude = longitude
        askedLatitude = latitude
        if (longitude.isNaN() || latitude.isNaN()) {
            heightText = ""
            slopeText = ""
            return
        }
        isAsking = true
        val ask: suspend () -> Pair<Double, Slope?>? = {
            source.heightAt(longitude, latitude)?.let { it to source.slopeAt(longitude, latitude) }
        }
        ask.startCoroutine(Continuation(EmptyCoroutineContext) { answer = it })
    }

    private fun show(next: Opened) {
        val old = layer
        val new = RasterLayer(next.source)
        new.name = "Terrain"
        if (old == null) scene.addRaster(new) else scene.replaceRaster(old, new)
        // Someone who opens files wants to see them, unless they hid the terrain in the meantime.
        new.resetSettings()
        new.isVisible = look != TerrainLook.HIDDEN
        if (chosen == TerrainLook.HIDDEN) chosen = TerrainLook.RELIEF
        layer = new
        shown = next
        fileProblem = next.problem
        showContours(next.source)
        askedLongitude = Double.NaN
        applyLook()
        val grid = next.own?.grid ?: return
        if (!scene.view.showArea(grid.area, grid.projection)) {
            showWholeWorld()
            scene.view.showArea(grid.area, grid.projection)
        }
    }

    /** Puts lines for these files on the map, with the settings of the ones before. */
    private fun showContours(source: DtedSource) {
        val old = contours
        val isVisible = contourChoice != 0
        val new = ContourLayer(source, font, pixelRatio)
        new.shapes.name = "Contour lines"
        new.interval = CONTOUR_INTERVALS[chosenContours]
        new.style = contourStyle()
        // Under the moving items and everything that people draw.
        if (old == null) {
            scene.addShapes(new.shapes)
        } else {
            val place = scene.layers.indexOf(old.shapes)
            scene.removeShapes(old.shapes)
            scene.addShapes(new.shapes)
            scene.moveLayer(new.shapes, place)
            LayerSettings(old.shapes).applyTo(new.shapes)
        }
        new.shapes.isVisible = isVisible
        contours = new
    }

    /** Dark lines on a coloured map, and light ones on a dark map. */
    private fun contourStyle() =
        if (isShown && chosen != TerrainLook.SHADING && chosen != TerrainLook.GRAY) DARK_LINES else LIGHT_LINES

    private fun applyLook() {
        val layer = layer ?: return
        val shown = shown ?: return
        val style = when (chosen) {
            TerrainLook.HIDDEN -> return
            TerrainLook.RELIEF -> HeightStyle.RELIEF
            TerrainLook.GRAY -> shown.gray ?: return measure(shown)
            TerrainLook.SHADING -> HeightStyle.SHADING
            TerrainLook.SLOPE -> SlopeStyle.STEEPNESS
            TerrainLook.ASPECT -> AspectStyle.DIRECTIONS
        }
        if (shown.source.style === style) return
        shown.source.style = style
        layer.reload()
    }

    /** Finds the range of the gray height map. Until then, the map stays as it is. */
    private fun measure(files: Opened) {
        if (measuring === files) return
        measuring = files
        val measure: suspend () -> ClosedFloatingPointRange<Double>? = { (files.own ?: files.source).heightRange() }
        measure.startCoroutine(Continuation(EmptyCoroutineContext) { measured = files to it })
    }

    companion object {
        private const val FEET_PER_METRE = 3.28084

        /** The end of the legend for slopes, in degrees. */
        private const val STEEPEST = 60.0
        private val DARK_LINES = ShapeStyle(lineRgb = 0x3A2417, lineWidth = 1f, lineOpacity = 0.8f)
        private val LIGHT_LINES = ShapeStyle(lineRgb = 0xE0A868, lineWidth = 1f, lineOpacity = 0.85f)

        /** Metres between two contour lines. Null stands for no lines at first, and then for a choice by the zoom. */
        private val CONTOUR_INTERVALS = listOf(null, null, 10.0, 20.0, 50.0, 100.0, 200.0, 500.0)

        /** The choices for contour lines. */
        val CONTOURS: List<String> =
            CONTOUR_INTERVALS.mapIndexed { index, metres -> metres?.let { "Every ${it.roundToInt()} m" } ?: if (index == 0) "Hidden" else "Automatic" }

        private val DIRECTIONS = listOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")

        private fun describe(slope: Slope): String {
            val aspect = slope.aspect
            if (aspect == null || slope.degrees < 0.5) return "flat"
            val direction = DIRECTIONS[(aspect / 45).roundToInt() % DIRECTIONS.size]
            return "${slope.degrees.roundToInt()}° (${slope.percent.roundToInt()}%), facing $direction"
        }

        private val DTED_NAME = Regex(""".*\.dt[0-9]""", RegexOption.IGNORE_CASE)

        fun isDted(name: String): Boolean = DTED_NAME.matches(name)

        /** A part of the Alps in level 1, for more detail. `tools/dted_sample.py` made it. */
        val SAMPLE: List<String> = listOf("e007/n46.dt1")

        const val WORLD_CREDIT: String =
            "Terrain: produced using Copernicus WorldDEM-90 © DLR e.V. 2010-2014 and © Airbus Defence and Space GmbH " +
                "2014-2018 provided under COPERNICUS by the European Union and ESA; all rights reserved"
    }
}

/**
 * What the colours of a terrain mean.
 *
 * @param colors places from 0 to 1 with their colour, 0xRRGGBB. Colours in between are mixed.
 * @param marks texts for some of the places.
 */
class TerrainLegend(val colors: List<Pair<Double, Int>>, val marks: List<Pair<Double, String>>)
