package aob.gis.prototype

import aob.gis.map.MapScene
import aob.gis.map.RasterLayer
import aob.gis.raster.ByteSource
import aob.gis.raster.DtedFile
import aob.gis.raster.DtedSource
import aob.gis.raster.HeightStyle
import aob.gis.raster.RasterException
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
}

/** Heights from DTED files, above the background and under the coastlines. */
class Terrain(private val scene: MapScene, private val showWholeWorld: () -> Unit) {
    private class Opened(val source: DtedSource, val credit: String) {
        /** Found when it is needed, because that takes a look into every file. */
        var gray: HeightStyle? = null
    }

    /** Files are opened on another thread. The next [update] takes the result from here. */
    @Volatile
    private var opened: Pair<Int, Result<Opened>>? = null
    private var openings = 0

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
    private var answer: Result<Double?>? = null

    /** The height under the pointer in metres and feet, or an empty text. */
    var heightText = ""
        private set

    /** True until files are opened for the first time. */
    val isEmpty: Boolean get() = openings == 0

    val credit: String get() = if (isShown) shown?.credit.orEmpty() else ""

    /** What went wrong last, or an empty text. */
    val problem: String get() = fileProblem.ifEmpty { layer?.lastError?.message.orEmpty() }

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

    /** Colours for heights in whole metres, from low to high. Empty if heights have no colours. */
    val legend: List<Pair<Int, Int>>
        get() = if (!isShown) emptyList() else shown?.source?.style?.colors.orEmpty()
            // Nothing on Earth reaches the last colour.
            .filter { it.first < 9000 }.map { it.first.roundToInt() to it.second }

    /** Opens DTED files, given with their names, in place of the ones before, and moves the map there. */
    fun open(files: List<Pair<String, ByteSource>>, credit: String) {
        fileProblem = ""
        val number = ++openings
        val open: suspend () -> Opened = {
            val source = DtedSource(
                files.map { (name, file) ->
                    try {
                        DtedFile.open(file)
                    } catch (error: RasterException) {
                        throw RasterException("$name: ${error.message}", error)
                    }
                },
            )
            Opened(source, credit)
        }
        open.startCoroutine(Continuation(EmptyCoroutineContext) { opened = number to it })
    }

    /** Remembers which pixel the pointer is on. */
    fun pointAt(x: Double, y: Double) {
        pointerX = x
        pointerY = y
    }

    /** Call it in each frame. */
    fun update() {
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
            heightText = result.getOrNull()?.let {
                "${it.roundToInt()} m (${(it * FEET_PER_METRE).roundToInt()} ft)"
            }.orEmpty()
        }
        askHeight()
    }

    /** Asks for one height at a time, so that a fast pointer can't pile up questions. */
    private fun askHeight() {
        val source = shown?.source
        if (source == null || !isShown || pointerX.isNaN()) {
            heightText = ""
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
            return
        }
        isAsking = true
        val ask: suspend () -> Double? = { source.heightAt(longitude, latitude) }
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
        askedLongitude = Double.NaN
        applyLook()
        val grid = next.source.grid
        if (!scene.view.showArea(grid.area, grid.projection)) {
            showWholeWorld()
            scene.view.showArea(grid.area, grid.projection)
        }
    }

    private fun applyLook() {
        val layer = layer ?: return
        val shown = shown ?: return
        val style = when (chosen) {
            TerrainLook.HIDDEN -> return
            TerrainLook.RELIEF -> HeightStyle.RELIEF
            TerrainLook.GRAY -> shown.gray ?: return measure(shown)
            TerrainLook.SHADING -> HeightStyle.SHADING
        }
        if (shown.source.style === style) return
        shown.source.style = style
        layer.reload()
    }

    /** Finds the range of the gray height map. Until then, the map stays as it is. */
    private fun measure(files: Opened) {
        if (measuring === files) return
        measuring = files
        val measure: suspend () -> ClosedFloatingPointRange<Double>? = { files.source.heightRange() }
        measure.startCoroutine(Continuation(EmptyCoroutineContext) { measured = files to it })
    }

    companion object {
        private const val FEET_PER_METRE = 3.28084
        private val DTED_NAME = Regex(""".*\.dt[0-9]""", RegexOption.IGNORE_CASE)

        fun isDted(name: String): Boolean = DTED_NAME.matches(name)

        /** The Alps in level 0, with one square in level 1. `tools/dted_sample.py` made the files. */
        val SAMPLE: List<String> = (6..11).flatMap { longitude ->
            (45..47).map { "e${longitude.toString().padStart(3, '0')}/n$it.dt0" }
        } + "e007/n46.dt1"

        const val SAMPLE_CREDIT: String =
            "Terrain: produced using Copernicus WorldDEM-90 © DLR e.V. 2010-2014 and © Airbus Defence and Space GmbH " +
                "2014-2018 provided under COPERNICUS by the European Union and ESA; all rights reserved"
    }
}
