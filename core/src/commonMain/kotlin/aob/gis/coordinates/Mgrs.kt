package aob.gis.coordinates

import aob.gis.projection.PolarStereographic
import aob.gis.projection.Projection
import aob.gis.projection.TransverseMercator
import aob.gis.projection.forward
import aob.gis.projection.inverse
import kotlin.math.abs
import kotlin.math.floor

/**
 * The Military Grid Reference System (MGRS) on WGS 84, such as `35T PF 68207 40683`.
 *
 * A reference names a square and not a point: a zone and a band, two letters for 100 km, and then as many digits as
 * the size of the square needs. Near the poles, where UTM ends, it uses UPS and has no zone.
 */
public object Mgrs {
    /** Five digits for east and north, which is a square of 1 m. */
    public const val MAX_DIGITS: Int = 5

    /**
     * The square that contains a position.
     *
     * @param digits for each direction, from 0 for 100 km to 5 for 1 m.
     * @param spaced false to leave out the spaces, as in `35TPF6820740683`.
     * @return an empty text if there is no such position.
     */
    public fun format(longitude: Double, latitude: Double, digits: Int = MAX_DIGITS, spaced: Boolean = true): String {
        require(digits in 0..MAX_DIGITS) { "MGRS has 0 to $MAX_DIGITS digits, but $digits were asked for" }
        if (!longitude.isFinite() || !(abs(latitude) <= 90.0)) return ""
        val isPolar = latitude >= NORTH_END || latitude < SOUTH_END
        val north = latitude >= 0.0
        val projection = if (isPolar) PolarStereographic.ups(north) else TransverseMercator.utmFor(longitude, latitude)
        val (x, y) = projection.forward(doubleArrayOf(longitude, latitude))
        // The digits are cut off and not rounded, so a rounding error must not push a corner into the next square.
        val east = floor(x + ROUNDING).toLong()
        // Just south of the equator, that would be a row which doesn't exist.
        val up = floor(y + ROUNDING).toLong().coerceAtMost(9_999_999)
        val column = (east / SQUARE).toInt()
        val row = (up / SQUARE).toInt()
        val area: String
        val square: String
        if (isPolar) {
            val zone = Pole.of(north, column >= 20)
            area = zone.letter.toString()
            square = "${zone.columns[column - zone.firstColumn]}${zone.rows[row - zone.firstRow]}"
        } else {
            val zone = TransverseMercator.utmZone(longitude, latitude)
            area = "${zone.toString().padStart(2, '0')}${BANDS[bandOf(latitude)]}"
            square = "${COLUMNS[(zone - 1) % 3][(column - 1).coerceIn(0, 7)]}${ROWS[(row + rowShift(zone)) % ROWS.length]}"
        }
        val unit = unit(digits)
        fun part(metres: Long) = if (digits == 0) "" else (metres % SQUARE / unit).toString().padStart(digits, '0')
        return listOf(area, square, part(east), part(up)).filter { it.isNotEmpty() }.joinToString(if (spaced) " " else "")
    }

    /**
     * Reads a reference, with or without spaces and in small or capital letters.
     *
     * @throws CoordinateException if the text is no reference, or names a square that doesn't exist.
     */
    public fun parse(text: String): MgrsSquare {
        val compact = text.filterNot { it.isWhitespace() }.uppercase()
        val zoneText = compact.takeWhile { it in '0'..'9' }
        val letters = compact.drop(zoneText.length).takeWhile { it in 'A'..'Z' }
        val numbers = compact.drop(zoneText.length + letters.length)
        if (letters.length != 3 || zoneText.length > 2 || numbers.any { it !in '0'..'9' }) {
            fail("“${text.trim()}” is not an MGRS reference such as 35T PF 68207 40683")
        }
        if (numbers.length % 2 != 0) fail("The reference needs as many digits for north as for east, but has ${numbers.length} in all")
        val digits = numbers.length / 2
        if (digits > MAX_DIGITS) fail("The reference has more than $MAX_DIGITS digits for each direction")
        val unit = unit(digits)
        val east = if (digits == 0) 0L else numbers.take(digits).toLong() * unit
        val up = if (digits == 0) 0L else numbers.drop(digits).toLong() * unit
        return if (zoneText.isEmpty()) polar(letters, east, up, unit) else inZone(zoneText.toInt(), letters, east, up, unit)
    }

    private fun polar(letters: String, east: Long, up: Long, unit: Long): MgrsSquare {
        val zone = Pole.entries.firstOrNull { it.letter == letters[0] } ?: fail("The zone number is missing before ${letters[0]}")
        val column = zone.columns.indexOf(letters[1])
        val row = zone.rows.indexOf(letters[2])
        if (column < 0 || row < 0) fail("There is no square ${letters.drop(1)} in ${zone.letter}")
        val square = MgrsSquare(
            PolarStereographic.ups(zone.north), (column + zone.firstColumn) * SQUARE + east, (row + zone.firstRow) * SQUARE + up, unit,
        )
        // The corner squares lie outside the circle that UPS covers.
        if (if (zone.north) square.latitude < NORTH_END - 1.0 else square.latitude > SOUTH_END + 1.0) {
            fail("The square ${letters.drop(1)} lies too far from the pole")
        }
        return square
    }

    private fun inZone(zone: Int, letters: String, east: Long, up: Long, unit: Long): MgrsSquare {
        if (zone !in 1..60) fail("The zone must be from 1 to 60, but is $zone")
        val band = BANDS.indexOf(letters[0])
        if (band < 0) fail("There is no band ${letters[0]} in a zone with a number")
        if (letters[0] == 'X' && (zone == 32 || zone == 34 || zone == 36)) fail("There is no ${zone}X. Svalbard has the zones 31, 33, 35 and 37")
        val column = COLUMNS[(zone - 1) % 3].indexOf(letters[1])
        val rowLetter = ROWS.indexOf(letters[2])
        if (column < 0 || rowLetter < 0) fail("There is no square ${letters.drop(1)} in zone $zone")
        val north = band >= FIRST_NORTH
        val projection = TransverseMercator.utm(zone, north)
        val x = (column + 1) * SQUARE
        val first = (rowLetter - rowShift(zone)).mod(ROWS.length)
        val south = SOUTH_END + 8 * band
        val end = if (band == BANDS.length - 1) NORTH_END else south + 8
        // The letters of the rows start again every 2,000 km. The band tells which of them is meant.
        for (row in first until ROW_COUNT step ROWS.length) {
            val y = row * SQUARE
            val corners = projection.inverse(
                doubleArrayOf(
                    x.toDouble(), y.toDouble(), (x + SQUARE).toDouble(), y.toDouble(),
                    x.toDouble(), (y + SQUARE).toDouble(), (x + SQUARE).toDouble(), (y + SQUARE).toDouble(),
                    // Straight lines of the grid bend towards the pole here.
                    500_000.0.coerceIn(x.toDouble(), (x + SQUARE).toDouble()), y.toDouble(),
                    500_000.0.coerceIn(x.toDouble(), (x + SQUARE).toDouble()), (y + SQUARE).toDouble(),
                ),
            )
            val latitudes = corners.filterIndexed { i, _ -> i % 2 == 1 }
            if (latitudes.max() > south && latitudes.min() < end) return MgrsSquare(projection, x + east, y + up, unit)
        }
        fail("The square ${letters.drop(1)} is not in $zone${letters[0]}")
    }

    private fun fail(problem: String): Nothing = throw CoordinateException(problem)

    private fun unit(digits: Int): Long {
        var unit = SQUARE
        repeat(digits) { unit /= 10 }
        return unit
    }

    private fun bandOf(latitude: Double): Int = floor((latitude - SOUTH_END) / 8.0).toInt().coerceIn(0, BANDS.length - 1)

    /** In zones with an even number, the rows start five letters later. */
    private fun rowShift(zone: Int): Int = if (zone % 2 == 0) 5 else 0

    private const val SQUARE = 100_000L
    private const val ROUNDING = 1e-6
    private const val SOUTH_END = -80.0
    private const val NORTH_END = 84.0

    /** Rows of 100 km between the equator and a pole. */
    private const val ROW_COUNT = 100

    /** Eight degrees each, from 80 degrees south. The last one has twelve. */
    private const val BANDS = "CDEFGHJKLMNPQRSTUVWX"
    private const val FIRST_NORTH = 10
    private val COLUMNS = listOf("ABCDEFGH", "JKLMNPQR", "STUVWXYZ")
    private const val ROWS = "ABCDEFGHJKLMNPQRSTUV"

    /** The four parts of the UPS grids. */
    private enum class Pole(
        val letter: Char, val north: Boolean, val columns: String, val firstColumn: Int, val rows: String, val firstRow: Int,
    ) {
        SOUTH_WEST('A', false, "JKLPQRSTUXYZ", 8, "ABCDEFGHJKLMNPQRSTUVWXYZ", 8),
        SOUTH_EAST('B', false, "ABCFGHJKLPQR", 20, "ABCDEFGHJKLMNPQRSTUVWXYZ", 8),
        NORTH_WEST('Y', true, "RSTUXYZ", 13, "ABCDEFGHJKLMNP", 13),
        NORTH_EAST('Z', true, "ABCFGHJ", 20, "ABCDEFGHJKLMNP", 13),
        ;

        companion object {
            fun of(north: Boolean, isEast: Boolean) =
                if (north) if (isEast) NORTH_EAST else NORTH_WEST else if (isEast) SOUTH_EAST else SOUTH_WEST
        }
    }
}

/** The square on the ground that an MGRS reference names. */
public class MgrsSquare internal constructor(
    projection: Projection,
    /** Metres of its southwestern corner in the grid of its zone. */
    public val easting: Long,
    public val northing: Long,
    /** Length of its sides in metres, from 1 to 100,000. */
    public val size: Long,
) {
    /** Name of the grid, such as `UTM 35N`. */
    public val grid: String = projection.name

    private val places = projection.inverse(
        doubleArrayOf(
            easting.toDouble(), northing.toDouble(), easting + size / 2.0, northing + size / 2.0,
        ),
    )

    /** The southwestern corner, where most programs put the position. */
    public val longitude: Double get() = places[0]
    public val latitude: Double get() = places[1]

    /** The middle, which is never further away than 71% of [size]. */
    public val middleLongitude: Double get() = places[2]
    public val middleLatitude: Double get() = places[3]
}

/** Tells people what is wrong with a coordinate that they typed. */
public class CoordinateException(message: String) : IllegalArgumentException(message)
