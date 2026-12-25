package aob.gis.raster

import aob.gis.map.PixelImage
import aob.gis.map.TileSource

/**
 * The colours of a [Viewshed], 0xRRGGBB, and how strong they are, from 0 for clear to 1. What is
 * unknown stays clear.
 */
public class ViewshedStyle(
    visibleRgb: Int = 0x3DDC97,
    visibleOpacity: Float = 0.45f,
    hiddenRgb: Int = 0x14091C,
    hiddenOpacity: Float = 0.55f,
) {
    internal val visible = pixel(visibleRgb, visibleOpacity)
    internal val hidden = pixel(hiddenRgb, hiddenOpacity)
}

/** A height in metres of something to be seen, and the colour 0xRRGGBB of the places where it can be. */
public data class ViewshedTarget(public val height: Double, public val rgb: Int, public val opacity: Float = 0.45f) {
    internal val pixel = pixel(rgb, opacity)
}

/** The four bytes of a [PixelImage]. */
internal fun pixel(rgb: Int, opacity: Float): IntArray {
    require(opacity in 0f..1f) { "An opacity must be between 0 and 1, but was $opacity" }
    return intArrayOf(rgb ushr 16 and 0xFF, rgb ushr 8 and 0xFF, rgb and 0xFF, 0xFF).let { bytes ->
        IntArray(4) { (bytes[it] * opacity + 0.5f).toInt() }
    }
}

/** Draws a [Viewshed] on a map, with [aob.gis.map.RasterLayer]. Make one with [Viewshed.picture]. */
public class ViewshedPicture internal constructor(public val viewshed: Viewshed, picture: TileSource) : TileSource by picture
