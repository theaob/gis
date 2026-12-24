package aob.gis.drawing

import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToLong

/** How lengths and areas are written. */
public enum class MeasureUnits(private val lengths: List<Unit>, private val areas: List<Unit>) {
    /** Metres and kilometres. Areas also in hectares. */
    METRIC(
        listOf(Unit("m", 1.0), Unit("km", 1000.0)),
        listOf(Unit("m²", 1.0), Unit("ha", 1e4), Unit("km²", 1e6)),
    ),

    /** Nautical miles of 1,852 metres. */
    NAUTICAL(
        listOf(Unit("NM", 1852.0)),
        listOf(Unit("NM²", 1852.0 * 1852.0)),
    ),

    /** Feet and miles. Areas also in acres. */
    IMPERIAL(
        listOf(Unit("ft", 0.3048), Unit("mi", 1609.344)),
        listOf(Unit("ft²", 0.3048 * 0.3048), Unit("acres", 4046.8564224), Unit("mi²", 1609.344 * 1609.344)),
    ),
    ;

    internal class Unit(val name: String, val size: Double)

    /** For example `12.35 km`. */
    public fun length(metres: Double): String = write(metres, lengths)

    /** For example `3.20 ha`. */
    public fun area(squareMetres: Double): String = write(squareMetres, areas)

    private fun write(value: Double, units: List<Unit>): String {
        val unit = units.lastOrNull { value >= it.size } ?: units[0]
        val amount = value / unit.size
        val digits = if (amount < 1) 3 else if (amount < 100) 2 else if (amount < 10_000) 1 else 0
        return "${decimal(amount, digits)} ${unit.name}"
    }

    public companion object {
        /** Degrees clockwise from true north, for example `045.2°`. */
        public fun bearing(degrees: Double): String {
            val tenths = (degrees.mod(360.0) * 10).roundToLong() % 3600
            return "${(tenths / 10).toString().padStart(3, '0')}.${tenths % 10}°"
        }

        /** Writes a positive number with a comma between thousands. */
        private fun decimal(value: Double, digits: Int): String {
            val scale = 10.0.pow(digits).toLong()
            val scaled = (abs(value) * scale).roundToLong()
            val whole = (scaled / scale).toString().reversed().chunked(3).joinToString(",").reversed()
            return if (digits == 0) whole else "$whole.${(scaled % scale).toString().padStart(digits, '0')}"
        }
    }
}
