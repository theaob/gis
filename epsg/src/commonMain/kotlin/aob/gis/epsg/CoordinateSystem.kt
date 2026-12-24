package aob.gis.epsg

import aob.gis.geometry.Bounds
import aob.gis.projection.AlbersEqualArea
import aob.gis.projection.DatumShift
import aob.gis.projection.Ellipsoid
import aob.gis.projection.Epsg
import aob.gis.projection.Equirectangular
import aob.gis.projection.LambertAzimuthal
import aob.gis.projection.LambertConformalConic
import aob.gis.projection.Mercator
import aob.gis.projection.ObliqueMercator
import aob.gis.projection.ObliqueStereographic
import aob.gis.projection.PolarStereographic
import aob.gis.projection.Projection
import aob.gis.projection.TransverseMercator
import kotlin.math.abs

/** One coordinate system of an [EpsgRegister], such as the national grid of a country. */
public class CoordinateSystem internal constructor(private val register: EpsgRegister, line: String) {
    private val fields = line.split('|')
    private val kind = fields[0][0]
    private val datumCode = fields[3].toInt()
    private val datum = register.datums.getValue(datumCode)
    private val values = fields[4].split(',').filter { it.isNotEmpty() }.map(String::toDouble)
    private val flags = fields[6]

    /** EPSG number, such as 23035. */
    public val code: Int = fields[1].toInt()

    /** Name in the register, such as `ED50 / UTM zone 35N`. */
    public val name: String = fields[2]

    /** What its longitudes and latitudes are based on, such as `European Datum 1950`. */
    public val datumName: String get() = datum.name

    /** True for longitude and latitude, false for metres or feet on a map. */
    public val isGeographic: Boolean get() = kind == 'G'

    /** The longitudes and latitudes it is made for. East can be above 180. */
    public val area: Bounds = EpsgRegister.readArea(fields[7])

    /**
     * True if the register puts north, or latitude, before east. Some services want numbers in that order. This library
     * always has east first.
     */
    public val isNorthFirst: Boolean get() = 'N' in flags

    /** Size of its unit: in metres, or for a geographic system in degrees. */
    public val unit: Double = if (isGeographic) values[0] else fields[5].toDouble()

    /** True if it is longitude and latitude in degrees from Greenwich. A few old systems count from another place. */
    public val countsDegreesFromGreenwich: Boolean get() = isGeographic && unit == 1.0 && datum.primeMeridian == 0.0

    /** Short name of the unit. */
    public val unitName: String = when {
        isGeographic -> if (unit == 1.0) "°" else if (abs(unit - 0.9) < 1e-9) "gon" else "units"
        unit == 1.0 -> "m"
        unit == 1000.0 -> "km"
        abs(unit - 0.3048) < 2e-6 -> "ft"
        else -> "units"
    }

    /** Coordinates grow to the west or to the south in a few systems, for example in South Africa. */
    public val growsWest: Boolean get() = 'W' in flags
    public val growsSouth: Boolean get() = 'S' in flags

    /** Its map, on its own datum and in metres. */
    internal val map: Projection = projection(datum.ellipsoid)

    internal val primeMeridian: Double get() = datum.primeMeridian
    internal val isWgs84: Boolean = datum.base == EpsgRegister.WGS84

    /**
     * The known ways from its datum to WGS 84, by accuracy. It is empty for WGS 84 itself, which needs none, and also if the
     * register has only ways that depend on time or on a grid file, or none at all.
     */
    public val shifts: List<DatumChange> by lazy(LazyThreadSafetyMode.PUBLICATION) { findShifts() }

    private fun findShifts(): List<DatumChange> {
        if (isWgs84) return emptyList()
        val from = register.shiftsFrom[datum.base].orEmpty()
        val to = register.shiftsTo[datum.base].orEmpty()
        var found = from.filter { it.to == EpsgRegister.WGS84 }.map { register.change(it, true) } +
            to.filter { it.from == EpsgRegister.WGS84 }.map { register.change(it, false) }
        if (found.isEmpty()) {
            // Through a third datum.
            val first = from.map { it.to to register.change(it, true) } + to.map { it.from to register.change(it, false) }
            found = first.flatMap { (middle, change) ->
                register.shiftsFrom[middle].orEmpty().filter { it.to == EpsgRegister.WGS84 }.mapNotNull { change.then(register.change(it, true)) }
            }
        }
        return found.sortedWith(ORDER)
    }

    /** The best way to WGS 84 at a place: one that is made for it, or else the nearest. Null if [shifts] is empty. */
    public fun shiftAt(longitude: Double, latitude: Double): DatumChange? =
        shifts.minWithOrNull(compareBy<DatumChange> { it.area.distanceTo(longitude, latitude) }.then(ORDER))

    /**
     * Converts between this system and WGS 84.
     *
     * One datum shift is used everywhere, because a map must not have steps in it. If you work in one
     * country, take [shiftAt] of a place there. That matters for a system such as ED50, which has another one in each country.
     */
    public fun converter(shift: DatumChange? = middleShift()): CoordinateConverter = CoordinateConverter(this, shift)

    /** A converter for the surroundings of a place, which is given in this system, east first. */
    public fun converterNear(x: Double, y: Double): CoordinateConverter {
        val (longitude, latitude) = converter(null).toWgs84(x, y)
        return converter(shiftAt(longitude, latitude))
    }

    private fun middleShift() = shiftAt((area.minX + area.maxX) / 2, (area.minY + area.maxY) / 2)

    /** Its projection, on the datum's own ellipsoid. The register's formulas have the same parameters in the same order. */
    private fun projection(earth: Ellipsoid): Projection {
        val v = values
        return when (kind) {
            'G' -> Equirectangular
            'C' -> checkNotNull(Epsg.projection(code))
            'T' -> TransverseMercator(name, v[0], v[2], v[3], v[4], v[1], earth)
            'L' -> LambertConformalConic(v[0], v[1], v[2], v[3], v[5], v[6], name, v[4], earth)
            'A' -> AlbersEqualArea(v[0], v[1], v[2], v[3], v[4], v[5], name, earth)
            'M' -> Mercator(v[0], v[1], v[2], v[3], name, earth)
            'N' -> Mercator(v[0], Mercator.scaleFor(v[1], earth), v[2], v[3], name, earth)
            'P' -> PolarStereographic.withPoleScale(name, v[1] > 0, v[0], v[2], v[3], v[4], earth)
            'Q' -> PolarStereographic.withStandardParallel(name, v[1], v[0], v[2], v[3], earth)
            'Z' -> LambertAzimuthal(v[0], v[1], v[2], v[3], name, earth)
            'O' -> ObliqueStereographic(v[0], v[1], v[2], v[3], v[4], name, earth)
            'H', 'I' -> ObliqueMercator(v[0], v[1], v[2], v[3], v[4], v[5], v[6], kind == 'I', name, earth)
            else -> error("EPSG:$code has the unknown projection $kind")
        }
    }

    override fun toString(): String = "EPSG:$code $name"

    private companion object {
        /** The most accurate one first. Of two, the one for a smaller area usually fits better. */
        val ORDER = compareBy<DatumChange>({ it.accuracy ?: 1e6 }, { it.area.width * it.area.height }, { it.codes[0] })
    }
}

/** A way from one datum to WGS 84, in one step or two. */
public class DatumChange internal constructor(
    /** EPSG numbers of its steps, in their order. */
    public val codes: List<Int>,
    /** How many metres it can be off, or null if the register doesn't tell. */
    public val accuracy: Double?,
    /** The longitudes and latitudes it is made for. East can be above 180. */
    public val area: Bounds,
    /** The shifts, and false for those that are used the other way round. */
    private val steps: List<Pair<DatumShift, Boolean>>,
) {
    /** Both changes, one after the other, or null if they are for different areas. */
    internal fun then(next: DatumChange): DatumChange? {
        val both = area.intersection(next.area) ?: return null
        val sum = if (accuracy == null || next.accuracy == null) null else accuracy + next.accuracy
        return DatumChange(codes + next.codes, sum, both, steps + next.steps)
    }

    /** True if the datum is the same as WGS 84 for a map. */
    public val isNothing: Boolean get() = steps.all { it.first.isNothing }

    /** Converts places in an array of `longitude, latitude` pairs to WGS 84. */
    public fun toWgs84(places: DoubleArray, offset: Int = 0, count: Int = places.size / 2) {
        for ((shift, forward) in steps) {
            if (forward) shift.forward(places, offset, places, offset, count) else shift.inverse(places, offset, places, offset, count)
        }
    }

    /** The reverse of [toWgs84]. */
    public fun fromWgs84(places: DoubleArray, offset: Int = 0, count: Int = places.size / 2) {
        for ((shift, forward) in steps.asReversed()) {
            if (forward) shift.inverse(places, offset, places, offset, count) else shift.forward(places, offset, places, offset, count)
        }
    }
}
