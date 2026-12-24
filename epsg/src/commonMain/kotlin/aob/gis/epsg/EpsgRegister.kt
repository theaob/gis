package aob.gis.epsg

import aob.gis.geometry.Bounds
import aob.gis.projection.DatumShift
import aob.gis.projection.Ellipsoid
import kotlin.math.abs

/**
 * Coordinate systems by their number in the EPSG register, which map files, services and national grids use.
 *
 * It holds the systems of the EPSG Geodetic Parameter Dataset whose projection is in the core module, and the
 * shifts between their datums and WGS 84. The dataset is owned by the International Association of
 * Oil & Gas Producers (IOGP). Its [notice] has to go with every copy, so programs should show it to people.
 *
 * The data is the file `epsg.txt`. On the desktop it is in the JAR, and `EpsgRegister.load()` reads it. In a browser, the
 * page loads it when someone needs it, and gives it to [read].
 */
public class EpsgRegister private constructor(
    /** Who owns the data, its version, and where its terms of use are. */
    public val notice: String,
    datumLines: List<String>,
    shiftLines: List<String>,
    private val lines: List<String>,
) {
    /*
     * The lines of the file, with | between the fields. Angles are degrees, lengths metres, and longitudes count
     * from Greenwich.
     *
     * D | code | name | equator radius | inverse flattening | prime meridian | the same datum with Greenwich
     * S | code | from datum | to datum | accuracy | west,south,east,north | 3, 7 or 10 parameters
     * other letters | code | name | datum | parameters | unit | flags | west,south,east,north
     *
     * The other letters are G for longitude and latitude, and the projections in CoordinateSystem.
     * Flags: N if north comes before east, W and S if coordinates grow to the west and the south.
     */
    internal class Datum(val name: String, val ellipsoid: Ellipsoid, val primeMeridian: Double, val base: Int)

    internal class Shift(val code: Int, val from: Int, val to: Int, val accuracy: Double?, val area: Bounds, val values: List<Double>)

    internal val datums: Map<Int, Datum> = datumLines.associate { line ->
        val fields = line.split('|')
        val code = fields[1].toInt()
        code to Datum(
            fields[2], Ellipsoid(fields[3].toDouble(), fields[4].toDouble()), fields[5].toDouble(), fields[6].toIntOrNull() ?: code,
        )
    }

    /** The shifts from each datum, and those to it. */
    internal val shiftsFrom: Map<Int, List<Shift>>
    internal val shiftsTo: Map<Int, List<Shift>>

    init {
        val shifts = shiftLines.map { line ->
            val fields = line.split('|')
            Shift(
                fields[1].toInt(), fields[2].toInt(), fields[3].toInt(), fields[4].toDoubleOrNull(), readArea(fields[5]),
                fields[6].split(',').map(String::toDouble),
            )
        }
        shiftsFrom = shifts.groupBy { it.from }
        shiftsTo = shifts.groupBy { it.to }
    }

    /** A shift for use, or its reverse. */
    internal fun change(shift: Shift, forward: Boolean): DatumChange {
        val numbers = shift.values.toDoubleArray()
        val change = DatumShift(
            datums.getValue(shift.from).ellipsoid, datums.getValue(shift.to).ellipsoid,
            numbers.copyOfRange(0, 3),
            if (numbers.size > 3) numbers.copyOfRange(3, 6) else DoubleArray(3),
            if (numbers.size > 3) numbers[6] else 0.0,
            if (numbers.size > 7) numbers.copyOfRange(7, 10) else DoubleArray(3),
        )
        return DatumChange(listOf(shift.code), shift.accuracy, shift.area, listOf(change to forward))
    }

    private val codes = IntArray(lines.size) { lines[it].substring(2, lines[it].indexOf('|', 2)).toInt() }
    private val names = lines.map { it.split('|', limit = 4)[2] }
    private val searchNames by lazy(LazyThreadSafetyMode.PUBLICATION) { names.map { it.lowercase() } }
    private val areas by lazy(LazyThreadSafetyMode.PUBLICATION) { lines.map { readArea(it.substringAfterLast('|')) } }

    /** Number of coordinate systems. */
    public val size: Int get() = lines.size

    /** The system with this number, or null if the register doesn't have it or this library can't calculate it. */
    public fun system(code: Int): CoordinateSystem? {
        val at = codes.asList().binarySearch(code)
        return if (at >= 0) systemAt(at) else null
    }

    private fun systemAt(index: Int): CoordinateSystem = CoordinateSystem(this, lines[index])

    /**
     * Finds systems by their number, or by words of their name in any order, such as `utm 35n ed50`.
     *
     * Those with this number come first, and then those that are made for the place, if there is one.
     */
    public fun search(
        text: String, longitude: Double = Double.NaN, latitude: Double = Double.NaN, limit: Int = 50,
    ): List<CoordinateSystem> {
        val words = text.lowercase().removePrefix("epsg:").split(' ', '/', ',', ':', '(', ')').filter { it.isNotEmpty() }
        if (words.isEmpty()) return emptyList()
        val number = words.singleOrNull()?.toIntOrNull()
        val found = lines.indices.filter { i ->
            number != null && codes[i].toString().startsWith(words[0]) || words.all { it in searchNames[i] }
        }
        return found.sortedWith(
            compareBy(
                { codes[it] != number },
                { !areas[it].covers(longitude, latitude) },
                { number != null && !codes[it].toString().startsWith(words[0]) },
                { names[it].length },
                { codes[it] },
            ),
        ).take(limit).map(::systemAt)
    }

    /** The systems that are made for a place. Those for the smallest area, which fit best, come first. */
    public fun systemsAt(longitude: Double, latitude: Double, limit: Int = 50): List<CoordinateSystem> =
        lines.indices.filter { areas[it].covers(longitude, latitude) && lines[it][0] != 'G' }
            .sortedWith(compareBy({ areas[it].width * areas[it].height }, { codes[it] })).take(limit).map(::systemAt)

    public companion object {
        /** EPSG number of the datum WGS 84. */
        internal const val WGS84 = 6326

        /** Reads the text of `epsg.txt`. */
        public fun read(text: String): EpsgRegister {
            val groups = text.lineSequence().filter { it.isNotEmpty() }.groupBy {
                when (it[0]) {
                    '#' -> 'N'
                    'D', 'S' -> it[0]
                    else -> 'C'
                }
            }
            require('D' in groups && 'C' in groups) { "This is not the register of coordinate systems" }
            return EpsgRegister(
                groups['N'].orEmpty().joinToString("\n") { it.drop(2) }, groups.getValue('D'), groups['S'].orEmpty(), groups.getValue('C'),
            )
        }

        /** An area across longitude 180 gets an end above 180. */
        internal fun readArea(text: String): Bounds {
            val (west, south, east, north) = text.split(',').map(String::toDouble)
            return Bounds(west, south, if (east < west) east + 360.0 else east, north)
        }
    }
}

/** True if a place is in the area, also if its longitude is counted another way round. */
internal fun Bounds.covers(longitude: Double, latitude: Double): Boolean = distanceTo(longitude, latitude) == 0.0

/** How many degrees a place is outside an area. */
internal fun Bounds.distanceTo(longitude: Double, latitude: Double): Double {
    if (longitude.isNaN() || latitude.isNaN()) return Double.POSITIVE_INFINITY
    val across = (longitude - minX).mod(360.0)
    val east = if (across <= width) 0.0 else minOf(across - width, 360.0 - across)
    return east + maxOf(minY - latitude, latitude - maxY, 0.0)
}

/** The part that two areas have in common, or null if there is none. */
internal fun Bounds.intersection(other: Bounds): Bounds? = listOf(0.0, 360.0, -360.0).mapNotNull { turn ->
    val west = maxOf(minX, other.minX + turn)
    val east = minOf(maxX, other.maxX + turn)
    val south = maxOf(minY, other.minY)
    val north = minOf(maxY, other.maxY)
    if (west < east && south < north) Bounds(west, south, east, north) else null
}.maxByOrNull { abs(it.width) }
