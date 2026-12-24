package aob.gis.raster

import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.roundToInt

/** How a [DtedSource] turns land into a picture: a [HeightStyle], a [SlopeStyle] or an [AspectStyle]. */
public sealed class TerrainStyle {
    /**
     * One pixel of a [aob.gis.map.PixelImage].
     *
     * @param slopeX metres of climb for each metre to the east.
     * @param slopeY the same to the north.
     * @param contrast how much steeper the land should look, to make up for heights that are averages.
     */
    internal abstract fun pixel(height: Float, slopeX: Double, slopeY: Double, contrast: Double): Int
}

/**
 * Colours the land by how steep it is.
 *
 * Slopes are measured between neighbouring heights of the file, or between averages of them when the map
 * is zoomed out, which makes the land look less steep. [DtedSource.slopeAt] always uses the heights of the file.
 *
 * @param colors slopes in degrees with their colour, 0xRRGGBB, from flat to steep. Each colour counts up to the
 *   next slope. Land that is flatter than the first one stays clear.
 */
public class SlopeStyle(public val colors: List<Pair<Double, Int>>) : TerrainStyle() {
    /** A colour for each tenth of a degree. */
    private val table = IntArray(901) { step ->
        colors.lastOrNull { it.first <= step / 10.0 + 1e-9 }?.second?.let(::opaque) ?: 0
    }

    init {
        require(colors.isNotEmpty()) { "A slope map needs colours" }
        require(colors.all { it.first in 0.0..90.0 }) { "Slopes lie between 0 and 90 degrees" }
        require(colors.zipWithNext().all { (a, b) -> a.first < b.first }) { "Slopes must go from flat to steep" }
    }

    /** The colour of a slope in degrees, 0xRRGGBB, or null where the land stays clear. */
    public fun colorAt(degrees: Double): Int? = colors.lastOrNull { it.first <= degrees }?.second

    override fun pixel(height: Float, slopeX: Double, slopeY: Double, contrast: Double): Int =
        table[(atan(hypot(slopeX, slopeY)) * (1800 / PI)).toInt().coerceIn(0, 900)]

    public companion object {
        /** From green for flat land to purple for 45 degrees and more. */
        public val STEEPNESS: SlopeStyle = SlopeStyle(
            listOf(
                0.0 to 0x3F8F5B, 5.0 to 0x9CC265, 10.0 to 0xF0DF7A, 15.0 to 0xF2B04F,
                20.0 to 0xE57A3C, 30.0 to 0xC43C39, 45.0 to 0x6E2A6B,
            ),
        )
    }
}

/**
 * Colours the land by the direction that it faces, which is the way water runs down.
 *
 * @param colors a colour for each direction, 0xRRGGBB, clockwise from north and at equal steps. Eight of them
 *   stand for north, north east, east and so on.
 * @param flat the colour of land without a direction, or null to leave it clear.
 * @param flatDegrees land that is less steep than this counts as flat.
 */
public class AspectStyle(
    public val colors: List<Int>,
    public val flat: Int? = 0x8A9298,
    public val flatDegrees: Double = 1.0,
) : TerrainStyle() {
    init {
        require(colors.isNotEmpty()) { "A map of directions needs colours" }
    }

    /** The colour of a direction in degrees clockwise from north, 0xRRGGBB. */
    public fun colorAt(degrees: Double): Int = colors[(degrees / 360 * colors.size).roundToInt().mod(colors.size)]

    override fun pixel(height: Float, slopeX: Double, slopeY: Double, contrast: Double): Int {
        if (atan(hypot(slopeX, slopeY)) * 180 / PI < flatDegrees) return flat?.let(::opaque) ?: 0
        return opaque(colorAt(aspect(slopeX, slopeY)))
    }

    public companion object {
        /** Eight directions around the colour circle, with red for north. */
        public val DIRECTIONS: AspectStyle = AspectStyle(
            listOf(0xD9524A, 0xE59A3F, 0xE6D452, 0x86BF55, 0x45A89A, 0x4A8FD0, 0x5A5FC0, 0xB257A8),
        )
    }
}

/**
 * How steep the land is at one place.
 *
 * @param degrees 0 for flat land, and 45 where it climbs one metre for each metre.
 * @param aspect the direction that the land faces, which is the way down, in degrees clockwise from north. Null
 *   for flat land.
 */
public data class Slope(public val degrees: Double, public val aspect: Double?) {
    /** Metres of climb for each 100 metres. */
    public val percent: Double get() = kotlin.math.tan(degrees * PI / 180) * 100

    internal companion object {
        fun of(slopeX: Double, slopeY: Double): Slope = Slope(
            atan(hypot(slopeX, slopeY)) * 180 / PI,
            if (slopeX == 0.0 && slopeY == 0.0) null else aspect(slopeX, slopeY),
        )
    }
}

/** Direction of the way down in degrees clockwise from north. */
private fun aspect(slopeX: Double, slopeY: Double): Double = (atan2(-slopeX, -slopeY) * 180 / PI).mod(360.0)

/** 0xRRGGBB as a pixel of a picture, which has red in the lowest byte. */
private fun opaque(rgb: Int): Int = (0xFF shl 24) or (rgb ushr 16 and 0xFF) or (rgb and 0xFF00) or (rgb and 0xFF shl 16)
