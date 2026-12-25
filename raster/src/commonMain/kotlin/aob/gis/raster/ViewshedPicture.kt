package aob.gis.raster

import aob.gis.geometry.Bounds
import aob.gis.map.PixelImage
import aob.gis.map.RasterImage
import aob.gis.map.TileGrid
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
private fun pixel(rgb: Int, opacity: Float): IntArray {
    require(opacity in 0f..1f) { "An opacity must be between 0 and 1, but was $opacity" }
    return intArrayOf(rgb ushr 16 and 0xFF, rgb ushr 8 and 0xFF, rgb and 0xFF, 0xFF).let { bytes ->
        IntArray(4) { (bytes[it] * opacity + 0.5f).toInt() }
    }
}

/** Draws a [Viewshed] on a map, with [aob.gis.map.RasterLayer]. Make one with [Viewshed.picture]. */
public class ViewshedPicture internal constructor(
    public val viewshed: Viewshed,
    /** The heights from the lowest to the highest, with their pixels. */
    private val targets: List<Pair<Double, IntArray>>,
    private val reference: HeightReference,
    private val hiddenPixel: IntArray,
) : TileSource {
    // One pixel is one cell on the last level.
    private val levels = generateSequence(0) { it + 1 }.first { TILE_SIZE shl it >= viewshed.size }
    private val edge = (viewshed.reach + 0.5) * viewshed.cellSize

    override val grid: TileGrid = TileGrid(
        viewshed.projection, -edge, edge, (TILE_SIZE shl levels) * viewshed.cellSize, TILE_SIZE, 0, levels,
        Bounds(-edge, -edge, edge, edge),
    )

    override suspend fun load(zoom: Int, column: Int, row: Int): RasterImage {
        enterWorkThread()
        val cells = 1 shl (levels - zoom)
        // At most four by four cells stand for one pixel.
        val step = maxOf(1, cells / 4)
        val samples = (cells / step) * (cells / step)
        val pixels = IntArray(TILE_SIZE * TILE_SIZE)
        val heights = FloatArray(targets.size) { targets[it].first.toFloat() }
        // How many cells of a pixel show each target.
        val counts = IntArray(targets.size)
        for (y in 0 until TILE_SIZE) for (x in 0 until TILE_SIZE) {
            counts.fill(0)
            var known = 0
            var hidden = 0
            for (cellY in (row * TILE_SIZE + y) * cells + step / 2 until (row * TILE_SIZE + y + 1) * cells step step) {
                if (cellY >= viewshed.size) break
                for (cellX in (column * TILE_SIZE + x) * cells + step / 2 until (column * TILE_SIZE + x + 1) * cells step step) {
                    if (cellX >= viewshed.size) break
                    val cell = cellY * viewshed.size + cellX
                    var isKnown = true
                    var lowest = 0
                    while (lowest < heights.size) {
                        val sight = viewshed.sight(cell, heights[lowest], reference)
                        if (sight == Sight.VISIBLE) break
                        if (sight == Sight.UNKNOWN) isKnown = false
                        lowest++
                    }
                    if (lowest < heights.size) counts[lowest]++ else if (isKnown) hidden++ else continue
                    known++
                }
            }
            if (known == 0) continue
            var pixel = 0
            for (channel in 0..3) {
                var sum = hiddenPixel[channel] * hidden
                for (i in counts.indices) sum += targets[i].second[channel] * counts[i]
                pixel = pixel or (sum / samples shl 8 * channel)
            }
            pixels[y * TILE_SIZE + x] = pixel
        }
        return PixelImage(TILE_SIZE, TILE_SIZE, pixels)
    }

    private companion object {
        const val TILE_SIZE = 256
    }
}
