package aob.gis.prototype

import aob.gis.map.TileSource
import aob.gis.raster.ResourceSource

internal actual fun includedBlueMarble(): TileSource =
    ResourceSource("/${BlueMarble.PATH}", BlueMarble::class.java, BlueMarble.grid(BlueMarble.INCLUDED_ZOOM), BlueMarble.CREDIT)
