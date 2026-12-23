package aob.gis.prototype

import aob.gis.geometry.Bounds
import aob.gis.map.MapScene
import aob.gis.map.RasterLayer
import aob.gis.map.TileGrid
import aob.gis.map.TileSource
import aob.gis.projection.Equirectangular
import aob.gis.raster.ByteSource
import aob.gis.raster.GeoTiffSource
import aob.gis.raster.MbTilesSource
import aob.gis.raster.WmsSource
import aob.gis.raster.XyzSource
import kotlin.concurrent.Volatile
import kotlin.coroutines.Continuation
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.startCoroutine

/** The map picture under the coastlines: one from the internet, one from a file, or none. */
class Background(private val scene: MapScene, private val showWholeWorld: () -> Unit) {
    var name = NAMES[0]
        private set
    private var layer: RasterLayer? = null
    private var fileProblem = ""

    /** A file is opened on another thread. The next [update] takes it from here. */
    @Volatile
    private var opened: Pair<String, Result<TileSource>>? = null

    val attribution: String get() = layer?.source?.attribution.orEmpty()

    /** What went wrong last, or an empty text. */
    val problem: String get() = fileProblem.ifEmpty { layer?.lastError?.message.orEmpty() }

    /** @param pixelRatio of the screen, so that text on street maps stays large enough. */
    fun choose(index: Int, pixelRatio: Float) {
        fileProblem = ""
        val source = CHOICES[index].second?.invoke()
        show(NAMES[index], source)
        if (NAMES[index] == "Streets") layer?.pixelSize = pixelRatio
    }

    /** Opens an MBTiles or GeoTIFF file, and moves the map there. */
    fun open(name: String, file: ByteSource) {
        fileProblem = ""
        val open: suspend () -> TileSource = {
            val start = if (file.size < 2) "" else file.read(0, 2).decodeToString()
            if (start == "II" || start == "MM") GeoTiffSource.open(file) else MbTilesSource.open(file)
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
        val grid = source.grid
        if (!scene.view.showArea(grid.area, grid.projection)) {
            showWholeWorld()
            scene.view.showArea(grid.area, grid.projection)
        }
    }

    private fun show(name: String, source: TileSource?) {
        layer?.let(scene::removeRaster)
        // Under the terrain, if that is on the map too.
        layer = source?.let(::RasterLayer)?.also { scene.addRaster(it, 0) }
        this.name = name
    }

    companion object {
        private const val NASA = "Imagery: NASA EOSDIS GIBS"

        private val CHOICES: List<Pair<String, (() -> TileSource)?>> = listOf(
            "None" to null,
            // Degrees instead of Web Mercator, because that includes the poles.
            "Satellite" to {
                val degree = Equirectangular.METRES_PER_DEGREE
                XyzSource(
                    "https://gibs.earthdata.nasa.gov/wmts/epsg4326/best/BlueMarble_ShadedRelief_Bathymetry/" +
                        "default/500m/{z}/{y}/{x}.jpeg",
                    TileGrid(
                        Equirectangular, left = -180 * degree, top = 90 * degree, rootSize = 288 * degree,
                        tileSize = 512, minZoom = 0, maxZoom = 7,
                        area = Bounds(-180 * degree, -90 * degree, 180 * degree, 90 * degree),
                    ),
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
