package aob.gis.prototype

import aob.gis.geometry.Bounds
import aob.gis.map.TileGrid
import aob.gis.map.TileSource
import aob.gis.projection.Equirectangular

/** NASA's picture of the Earth without clouds, in tiles of degrees, so that it includes the poles. */
internal object BlueMarble {
    /** The last level that comes with the demo, 4 km per pixel. `tools/blue_marble.sh` loads the tiles. */
    const val INCLUDED_ZOOM = 4

    /** Where the tiles are among the resources. */
    const val PATH = "bluemarble/{z}/{y}/{x}.jpeg"
    const val CREDIT = "Blue Marble: NASA"

    /** The grid of NASA GIBS. */
    fun grid(maxZoom: Int): TileGrid {
        val degree = Equirectangular.METRES_PER_DEGREE
        return TileGrid(
            Equirectangular, left = -180 * degree, top = 90 * degree, rootSize = 288 * degree,
            tileSize = 512, minZoom = 0, maxZoom = maxZoom,
            area = Bounds(-180 * degree, -90 * degree, 180 * degree, 90 * degree),
        )
    }
}

/** The tiles that come with the demo. They need no network. */
internal expect fun includedBlueMarble(): TileSource
