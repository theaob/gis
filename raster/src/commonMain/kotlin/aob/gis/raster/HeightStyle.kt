package aob.gis.raster

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * How heights turn into a picture: a colour for each height, and shadows on the slopes as if the
 * sun shone on them.
 *
 * @param colors heights in metres with their colour, 0xRRGGBB, from low to high. Colours in between
 *   are mixed. Without any, only the shadows are drawn, for use above another map picture.
 * @param shading strength of the shadows, from 0 for none to 1.
 * @param sunAzimuth where the light comes from, in degrees clockwise from north. People see hills
 *   as hollows if it comes from below.
 * @param sunHeight degrees above the horizon.
 * @param exaggeration how much steeper than in reality the slopes look.
 */
public class HeightStyle(
    public val colors: List<Pair<Double, Int>>,
    public val shading: Float = 0.7f,
    public val sunAzimuth: Double = 315.0,
    public val sunHeight: Double = 45.0,
    public val exaggeration: Double = 1.0,
) {
    private val lowest = colors.firstOrNull()?.first ?: 0.0
    private val highest = colors.lastOrNull()?.first ?: 0.0

    /** Colours at equal steps from the lowest to the highest height, as in a picture but without alpha. */
    private val table = if (colors.isEmpty()) IntArray(0) else IntArray(TABLE_SIZE) {
        val rgb = colorAt(lowest + (highest - lowest) * it / (TABLE_SIZE - 1))
        (rgb ushr 16) or (rgb and 0xFF00) or (rgb and 0xFF shl 16)
    }
    private val tableScale = if (highest > lowest) (TABLE_SIZE - 1) / (highest - lowest) else 0.0

    private val sunX = sin(sunAzimuth * PI / 180) * cos(sunHeight * PI / 180)
    private val sunY = cos(sunAzimuth * PI / 180) * cos(sunHeight * PI / 180)
    private val sunZ = sin(sunHeight * PI / 180)

    init {
        require(colors.zipWithNext().all { (a, b) -> a.first < b.first }) { "Heights must go from low to high" }
        require(sunHeight > 0 && sunHeight <= 90) { "The sun must be above the horizon" }
    }

    /** The colour of a height without shadows, 0xRRGGBB, for example for a legend. */
    public fun colorAt(height: Double): Int {
        val next = colors.indexOfFirst { it.first >= height }
        if (next < 0) return colors.last().second
        if (next == 0) return colors[0].second
        val (low, from) = colors[next - 1]
        val (high, to) = colors[next]
        val share = (height - low) / (high - low)
        fun mix(shift: Int): Int {
            val a = from ushr shift and 0xFF
            return (a + ((to ushr shift and 0xFF) - a) * share).roundToInt() shl shift
        }
        return mix(16) or mix(8) or mix(0)
    }

    /**
     * One pixel of a [aob.gis.map.PixelImage].
     *
     * @param slopeX metres of climb for each metre to the east.
     * @param slopeY the same to the north.
     */
    internal fun pixel(height: Float, slopeX: Double, slopeY: Double): Int {
        val x = slopeX * exaggeration
        val y = slopeY * exaggeration
        val light = (sunZ - x * sunX - y * sunY) / sqrt(1 + x * x + y * y)
        // Flat land keeps its colour, so that it matches the legend.
        val shade = ((light.coerceAtLeast(0.0) / sunZ - 1) * shading)
        if (table.isEmpty()) {
            if (shade <= 0) return (-shade * 255).toInt().coerceAtMost(255) shl 24
            val white = (shade * 255).toInt().coerceAtMost(255)
            return white * 0x01010101
        }
        val color = table[((height - lowest) * tableScale).toInt().coerceIn(0, TABLE_SIZE - 1)]
        return (0xFF shl 24) or shaded(color and 0xFF, shade) or (shaded(color ushr 8 and 0xFF, shade) shl 8) or
            (shaded(color ushr 16, shade) shl 16)
    }

    /** Shadow makes a colour darker, and light moves it towards white. */
    private fun shaded(color: Int, shade: Double): Int =
        (if (shade <= 0) color * (1 + shade) else color + (255 - color) * shade).toInt().coerceIn(0, 255)

    public companion object {
        private const val TABLE_SIZE = 2048

        /** Green plains, brown hills and white peaks. */
        public val RELIEF: HeightStyle = HeightStyle(
            listOf(
                -400.0 to 0x2F6670, 0.0 to 0x3F7D5A, 200.0 to 0x7FA35F, 600.0 to 0xC9BD74, 1200.0 to 0xB98A4E,
                2000.0 to 0x8F5E3C, 3000.0 to 0xA79A92, 4500.0 to 0xF5F5F5, 9000.0 to 0xFFFFFF,
            ),
        )

        /** Only light and shadow, to put above another map picture. */
        public val SHADING: HeightStyle = HeightStyle(emptyList())

        /** A plain height map: black at the lowest height, white at the highest, and no shadows. */
        public fun gray(lowest: Double, highest: Double): HeightStyle =
            HeightStyle(listOf(lowest to 0x000000, highest to 0xFFFFFF), shading = 0f)
    }
}
