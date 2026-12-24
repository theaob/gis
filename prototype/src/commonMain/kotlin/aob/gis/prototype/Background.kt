package aob.gis.prototype

import aob.gis.map.MapScene
import aob.gis.map.RasterLayer
import aob.gis.map.TileGrid
import aob.gis.map.TileSource
import aob.gis.raster.ByteSource
import aob.gis.raster.GeoTiffSource
import aob.gis.raster.GeoTiffSystems
import aob.gis.raster.MbTilesSource
import aob.gis.raster.WmsSource
import aob.gis.raster.XyzSource
import kotlin.concurrent.Volatile
import kotlin.coroutines.Continuation
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.startCoroutine

/** The map picture under the coastlines: one from the internet, one from a file, or none. */
class Background(
    private val scene: MapScene,
    /** Coordinate systems of map files. */
    private val systems: GeoTiffSystems,
    private val showWholeWorld: () -> Unit,
) {
    var name = NAMES[0]
        private set
    private var layer: RasterLayer? = null
    private var fileProblem = ""

    /** A file is opened on another thread. The next [update] takes it from here. */
    @Volatile
    private var opened: Pair<String, Result<TileSource>>? = null

    val attribution: String
        get() = layer?.takeIf { it.isShownAt(scene.view.metresPerPixel) }?.source?.attribution.orEmpty()

    /** What went wrong last, or an empty text. */
    val problem: String get() = fileProblem.ifEmpty { layer?.lastError?.message.orEmpty() }

    /** @param pixelRatio of the screen, so that text on street maps stays large enough. */
    fun choose(index: Int, pixelRatio: Float) {
        fileProblem = ""
        val source = CHOICES[index].second?.invoke()
        show(NAMES[index], source)
        layer?.isVisible = true
        if (NAMES[index] == "Streets") layer?.pixelSize = pixelRatio
    }

    /** Opens an MBTiles or GeoTIFF file, and moves the map there. */
    fun open(name: String, file: ByteSource) {
        fileProblem = ""
        val open: suspend () -> TileSource = {
            val start = if (file.size < 2) "" else file.read(0, 2).decodeToString()
            if (start == "II" || start == "MM") GeoTiffSource.open(file, systems = systems) else MbTilesSource.open(file)
        }
        open.startCoroutine(Continuation(EmptyCoroutineContext) { opened = name to it })
    }

    /** Call it in each frame. */
    fun update() {
        val (name, result) = opened ?: return
        opened = null
        val source = result.getOrElse {
            fileProblem = "$name: ${it.message}"
            return
        }
        show(name, source)
        // Someone who opens a file wants to see it.
        layer?.resetSettings()
        val grid = source.grid
        if (!scene.view.showArea(grid.area, grid.projection)) {
            showWholeWorld()
            scene.view.showArea(grid.area, grid.projection)
        }
    }

    private fun show(name: String, source: TileSource?) {
        val old = layer
        val new = source?.let(::RasterLayer)
        new?.name = "$name (background)"
        layer = new
        when {
            old != null && new != null -> scene.replaceRaster(old, new)
            old != null -> scene.removeRaster(old)
            // Under the terrain, if that is on the map too.
            new != null -> scene.addRaster(new, 0)
        }
        this.name = name
    }

    companion object {
        private const val NASA = "Imagery: NASA EOSDIS GIBS"

        private val CHOICES: List<Pair<String, (() -> TileSource)?>> = listOf(
            "None" to null,
            "Blue Marble" to ::includedBlueMarble,
            // The same picture from the internet, down to 500 m per pixel.
            "Satellite" to {
                XyzSource(
                    "https://gibs.earthdata.nasa.gov/wmts/epsg4326/best/BlueMarble_ShadedRelief_Bathymetry/" +
                        "default/500m/{z}/{y}/{x}.jpeg",
                    BlueMarble.grid(maxZoom = 7),
                    NASA,
                )
            },
            "Streets" to {
                XyzSource(
                    "https://tile.openstreetmap.org/{z}/{x}/{y}.png",
                    attribution = "© OpenStreetMap contributors",
                    headers = mapOf("User-Agent" to "AoB-GIS-prototype (https://github.com/theaob/gis)"),
                )
            },
            "Latest satellite pass (WMS)" to {
                WmsSource(
                    "https://gibs.earthdata.nasa.gov/wms/epsg4326/best/wms.cgi",
                    listOf("VIIRS_NOAA21_CorrectedReflectance_TrueColor"),
                    epsg = 4326,
                    grid = TileGrid.geographic(maxZoom = 7, tileSize = 512),
                    attribution = NASA,
                )
            },
        )

        val NAMES: List<String> = CHOICES.map { it.first }
    }
}
