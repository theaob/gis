package aob.gis.prototype

import aob.gis.map.TileSource
import aob.gis.raster.XyzSource

/** The files lie next to the page, which loads only the tiles that it shows. */
internal actual fun includedBlueMarble(): TileSource =
    XyzSource(BlueMarble.PATH, BlueMarble.grid(BlueMarble.INCLUDED_ZOOM), BlueMarble.CREDIT)
