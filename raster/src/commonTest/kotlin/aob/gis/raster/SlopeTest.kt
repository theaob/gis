package aob.gis.raster

import aob.gis.map.PixelImage
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class SlopeTest {
    private fun DtedSource.slope(longitude: Double, latitude: Double) = await { slopeAt(longitude, latitude) }

    /** Metres between two of the 121 heights of a file from south to north. */
    private val step = 111_195.0 / 120

    @Test
    fun measuresTheSlopeAndItsDirection() {
        val north = assertNotNull(openDted(dted(10, 0) { _, row -> row * 100 }).slope(10.5, 0.5))
        assertEquals(100 / step, tan(north.degrees * PI / 180), 1e-4)
        assertEquals(100 * 100 / step, north.percent, 1e-2)
        assertEquals(180.0, assertNotNull(north.aspect), 1e-6, "Land that climbs to the north faces south")
        val east = assertNotNull(openDted(dted(10, 0) { column, _ -> column * 100 }).slope(10.5, 0.5))
        assertEquals(270.0, assertNotNull(east.aspect), 1e-6)
    }

    @Test
    fun degreesOfLongitudeGetShorterToTheNorth() {
        val slope = assertNotNull(openDted(dted(10, 60) { column, _ -> column * 100 }).slope(10.5, 60.5))
        assertEquals(100 / step / cos(60.5 * PI / 180), tan(slope.degrees * PI / 180), 1e-3)
    }

    @Test
    fun usesTheSpacingOfEachDirection() {
        // Files far from the equator have fewer columns than rows.
        val slope = assertNotNull(openDted(dted(10, 60, columns = 41) { column, _ -> column * 100 }).slope(10.5, 60.5))
        assertEquals(100 / (3 * step) / cos(60.5 * PI / 180), tan(slope.degrees * PI / 180), 2e-3)
    }

    @Test
    fun flatLandFacesNowhere() {
        assertEquals(Slope(0.0, null), openDted(dted(10, 0) { _, _ -> 300 }).slope(10.5, 0.5))
        assertNull(openDted(dted(10, 0) { _, _ -> null }).slope(10.5, 0.5))
        assertNull(openDted(dted(10, 0) { _, _ -> 0 }).slope(20.5, 0.5))
    }

    /** The colour of the picture in the middle of a file, 0xRRGGBB, or null where it is clear. */
    private fun color(style: TerrainStyle, height: (column: Int, row: Int) -> Int?): Int? {
        val source = openDted(dted(10, 0, height = height)).also { it.style = style }
        val zoom = source.grid.maxZoom
        val pixel = 180.0 / 256 / (1 shl zoom)
        val x = floor(190.5 / pixel).toInt()
        val y = floor(89.5 / pixel).toInt()
        val image = await { source.load(zoom, x / 256, y / 256) } as PixelImage?
        val color = image?.pixels?.get(y % 256 * 256 + x % 256) ?: 0
        return if (color == 0) null else (color and 0xFF shl 16) or (color and 0xFF00) or (color ushr 16 and 0xFF)
    }

    @Test
    fun theMapHasTheColoursOfTheSlopes() {
        val style = SlopeStyle.STEEPNESS
        // 100 metres on 927 are 6.2 degrees, and 1000 are 47.2.
        assertEquals(style.colorAt(0.0), color(style) { _, _ -> 100 })
        assertEquals(style.colorAt(6.2), color(style) { _, row -> row * 100 })
        assertEquals(style.colorAt(47.2), color(style) { _, row -> row % 30 * 1000 })
        assertNull(color(SlopeStyle(listOf(10.0 to 0xFF0000))) { _, row -> row * 100 })
    }

    @Test
    fun theMapOfDirectionsHasEight() {
        val style = AspectStyle.DIRECTIONS
        assertEquals(style.colors[4], color(style) { _, row -> row * 100 }, "south")
        assertEquals(style.colors[6], color(style) { column, _ -> column * 100 }, "west")
        assertEquals(style.colors[1], color(style) { column, row -> (240 - column - row) * 50 }, "north east")
        assertEquals(style.colors[0], style.colorAt(359.0))
        assertEquals(style.flat, color(style) { _, _ -> 100 })
    }
}
