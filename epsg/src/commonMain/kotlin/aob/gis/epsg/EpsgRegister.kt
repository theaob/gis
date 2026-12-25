package aob.gis.epsg

import aob.gis.geometry.Bounds
import aob.gis.projection.DatumShift
import aob.gis.projection.Ellipsoid
import aob.gis.text.toNumber
import aob.gis.text.toNumberOrNull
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
    columns: Columns,
) {
    /*
     * The file has a table in each of its lines after the notice, with | between the values. It keeps columns together
     * instead of rows, because that makes the file half as large when it is compressed. Angles are degrees, lengths
     * metres, and longitudes count from Greenwich. The columns are in the order in which they are read below.
     *
     * Columns.filled, Columns.numbers:  an empty value is the same as the one before.
     * Columns.sums:                     each value is how much the number grows from the one before.
     *
     * The first line has the letters of all projections, each with its number of parameters. The letters are G for
     * longitude and latitude, and those in CoordinateSystem.
     */
    internal class Columns(private val lines: List<String>) {
        private var next = 0

        fun plain(): List<String> = lines[next++].split('|')

        fun filled(): List<String> {
            var last = ""
            return plain().map { value -> value.ifEmpty { last }.also { last = it } }
        }

        fun numbers(): DoubleArray {
            var last = 0.0
            return plain().let { values ->
                DoubleArray(values.size) {
                    if (values[it].isNotEmpty()) last = values[it].toNumber()
                    last
                }
            }
        }

        fun sums(): IntArray {
            var sum = 0
            return plain().let { values -> IntArray(values.size) { sum += values[it].toInt(); sum } }
        }
    }

    internal class Datum(val name: String, val ellipsoid: Ellipsoid, val primeMeridian: Double, val base: Int)

    internal class Shift(val code: Int, val from: Int, val to: Int, val accuracy: Double?, val area: Bounds, val values: List<Double>)

    internal val datums: Map<Int, Datum>

    /** The shifts from each datum, and those to it. */
    internal val shiftsFrom: Map<Int, List<Shift>>
    internal val shiftsTo: Map<Int, List<Shift>>

    /** The letter of the projection of each system. */
    internal val kinds: List<String>
    internal val codes: IntArray
    internal val names: List<String>
    internal val datumCodes: IntArray

    /** The size of the unit in metres. */
    internal val units: DoubleArray

    /** N if north comes before east, W and S if coordinates grow to the west and the south. */
    internal val flags: List<String>

    /** The longitudes and latitudes of each system. An area across longitude 180 has an end above 180. */
    internal val areas: List<Bounds>

    /** The parameters of each projection. */
    internal val parameters: List<DoubleArray>

    init {
        val counts = columns.plain().drop(1)

        val numbers = columns.sums()
        val datumNames = columns.plain()
        val ellipsoids = columns.filled().map { it.split(',') }
        val meridians = columns.numbers()
        // The same datum with longitudes from Greenwich, or 0 if it has them itself.
        val bases = columns.filled()
        datums = numbers.indices.associate { i ->
            val (radius, flattening) = ellipsoids[i]
            val base = bases[i].toInt()
            numbers[i] to Datum(
                datumNames[i], Ellipsoid(radius.toNumber(), flattening.toNumber()), meridians[i], if (base == 0) numbers[i] else base,
            )
        }

        // First those of the systems and then those of the shifts. A number tells how many new areas back the same one is.
        val back = columns.plain()
        val west = columns.sums()
        val south = columns.sums()
        val widths = columns.plain()
        val heights = columns.plain()
        val different = ArrayList<Bounds>(west.size)
        val allAreas = back.map { steps ->
            if (steps.isEmpty()) {
                val i = different.size
                // Hundredths of a degree.
                different += Bounds(
                    west[i] / 100.0, south[i] / 100.0, (west[i] + widths[i].toInt()) / 100.0, (south[i] + heights[i].toInt()) / 100.0,
                )
                different[i]
            } else {
                different[different.size - steps.toInt()]
            }
        }

        val shiftCodes = columns.plain()
        val from = columns.sums()
        val to = columns.filled()
        val accuracies = columns.filled()
        val values = columns.filled()
        val shifts = shiftCodes.indices.map { i ->
            Shift(
                shiftCodes[i].toInt(), numbers[from[i]], numbers[to[i].toInt()], accuracies[i].toNumberOrNull(),
                allAreas[allAreas.size - shiftCodes.size + i], values[i].split(',').map(String::toNumber),
            )
        }
        shiftsFrom = shifts.groupBy { it.from }
        shiftsTo = shifts.groupBy { it.to }

        kinds = columns.plain()
        codes = columns.sums()
        datumCodes = columns.sums().let { places -> IntArray(places.size) { numbers[places[it]] } }
        names = fullNames(columns.plain())
        units = columns.numbers()
        flags = columns.filled()
        areas = allAreas.subList(0, codes.size)

        val ofKind = counts.associate { count -> count.take(1) to List(count.drop(1).toInt()) { columns.numbers() } }
        val used = HashMap<String, Int>()
        parameters = kinds.map { kind ->
            val row = used[kind] ?: 0
            used[kind] = row + 1
            val list = ofKind.getValue(kind)
            DoubleArray(list.size) { list[it][row] }
        }
    }

    /**
     * Each name starts with a character that tells how many letters are the same as in the one before: 0 for none, 1
     * for one, and so on through the characters that follow. A + alone is the name before with its last number one
     * higher. After that, a ~ stands for the name of the geographic system with the same datum.
     */
    private fun fullNames(short: List<String>): List<String> {
        var last = ""
        val names = short.map { name ->
            last = if (name == "+") {
                val end = last.indexOfLast { it in '0'..'9' } + 1
                val start = last.substring(0, end).indexOfLast { it !in '0'..'9' } + 1
                last.substring(0, start) + (last.substring(start, end).toInt() + 1) + last.substring(end)
            } else {
                last.substring(0, name[0] - '0') + name.substring(1)
            }
            last
        }
        val geographic = HashMap<Int, String>()
        for (i in names.indices) if (kinds[i] == "G" && datumCodes[i] !in geographic) geographic[datumCodes[i]] = names[i]
        return names.mapIndexed { i, name ->
            if (name.startsWith('~')) "${geographic[datumCodes[i]]} / ${name.substring(1)}" else name
        }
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

    private val searchNames by lazy(LazyThreadSafetyMode.PUBLICATION) { names.map { it.lowercase() } }

    /** Number of coordinate systems. */
    public val size: Int get() = codes.size

    /** The system with this number, or null if the register doesn't have it or this library can't calculate it. */
    public fun system(code: Int): CoordinateSystem? {
        val at = codes.asList().binarySearch(code)
        return if (at >= 0) systemAt(at) else null
    }

    private fun systemAt(index: Int): CoordinateSystem = CoordinateSystem(this, index)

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
        val found = codes.indices.filter { i ->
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
        codes.indices.filter { areas[it].covers(longitude, latitude) && kinds[it] != "G" }
            .sortedWith(compareBy({ areas[it].width * areas[it].height }, { codes[it] })).take(limit).map(::systemAt)

    public companion object {
        /** EPSG number of the datum WGS 84. */
        internal const val WGS84 = 6326

        /** Reads the text of `epsg.txt`. */
        public fun read(text: String): EpsgRegister {
            val (notice, data) = text.lines().partition { it.startsWith('#') }
            require(data.firstOrNull().orEmpty().startsWith("columns|")) { "This is not the register of coordinate systems" }
            return EpsgRegister(notice.joinToString("\n") { it.drop(2) }, Columns(data))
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
