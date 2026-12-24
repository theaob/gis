package aob.gis.epsg

import aob.gis.geometry.Bounds
import aob.gis.projection.Epsg
import aob.gis.projection.Equirectangular
import aob.gis.projection.Projection
import kotlin.math.round

/** Converts between a [CoordinateSystem] and WGS 84 longitude and latitude. */
public class CoordinateConverter internal constructor(
    public val system: CoordinateSystem,
    /** How the datum is shifted, or null if there is nothing to do or no way is known. */
    public val shift: DatumChange?,
) {
    private val change = shift?.takeUnless { it.isNothing }
    private val signX = if (system.growsWest) -1.0 else 1.0
    private val signY = if (system.growsSouth) -1.0 else 1.0

    /**
     * False if no way from the datum to WGS 84 is known. Longitude and latitude are then taken as they are. That is
     * a metre or so off for modern systems, and up to several hundred metres for old ones, so tell people.
     */
    public val isShiftKnown: Boolean get() = shift != null || system.isWgs84

    /** How many metres the shift of the datum can be off, or null if that is unknown. The projection itself is exact. */
    public val accuracy: Double? get() = if (system.isWgs84) 0.0 else shift?.accuracy

    /**
     * Coordinates in the system, east first and in its own unit, from WGS 84. They are `NaN` where the
     * projection has no place.
     */
    public fun fromWgs84(longitude: Double, latitude: Double): DoubleArray {
        val point = doubleArrayOf(longitude, latitude)
        change?.fromWgs84(point)
        if (system.isGeographic) {
            val fromMeridian = point[0] - system.primeMeridian
            point[0] = (fromMeridian - 360.0 * round(fromMeridian / 360.0)) / system.unit
            point[1] = point[1] / system.unit
            return point
        }
        // On the side of the map that is nearer.
        val middle = (system.map.area.minX + system.map.area.maxX) / 2
        point[0] -= 360.0 * round((point[0] - middle) / 360.0)
        system.map.forward(point, 0, point, 0, 1)
        point[0] *= signX / system.unit
        point[1] *= signY / system.unit
        return point
    }

    /** WGS 84 longitude and latitude from coordinates in the system, east first and in its own unit. */
    public fun toWgs84(x: Double, y: Double): DoubleArray {
        val point = doubleArrayOf(x * system.unit, y * system.unit)
        if (system.isGeographic) {
            point[0] += system.primeMeridian
        } else {
            point[0] *= signX
            point[1] *= signY
            system.map.inverse(point, 0, point, 0, 1)
        }
        change?.toWgs84(point)
        return point
    }

    /**
     * The system as a projection for the map or for a map file, from WGS 84 to metres, with x to the east and y to
     * the north. A geographic system gives degrees times [Equirectangular.METRES_PER_DEGREE].
     *
     * It shows the area that the system is made for and its surroundings. Far away, such maps are torn or
     * stretched without end. WGS 84 systems with a class of their own, such as UTM, show all they can.
     */
    public val projection: Projection by lazy(LazyThreadSafetyMode.PUBLICATION) {
        Epsg.projection(system.code) ?: RegionalProjection(system, change)
    }
}

/** A projection on another datum, for a part of the world. */
private class RegionalProjection(private val system: CoordinateSystem, private val change: DatumChange?) : Projection {
    private val map = system.map
    override val name: String get() = system.name
    override val area: Bounds
    override val bounds: Bounds

    init {
        val use = system.area
        val east = maxOf(use.width * SPARE, MIN_SPARE)
        val north = maxOf(use.height * SPARE, MIN_SPARE)
        val whole = map.area
        var west = use.minX - east
        var end = use.maxX + east
        if (whole.width < 360.0) {
            // The two areas can count their longitudes from different turns.
            val turn = 360.0 * round(((whole.minX + whole.maxX) - (use.minX + use.maxX)) / 720.0)
            west = maxOf(west + turn, whole.minX + EDGE)
            end = minOf(end + turn, whole.maxX - EDGE)
        } else if (end - west >= 360.0) {
            west = whole.minX
            end = whole.maxX
        }
        area = Bounds(west, maxOf(use.minY - north, whole.minY), end, minOf(use.maxY + north, whole.maxY))
        bounds = findBounds()
    }

    private fun findBounds(): Bounds {
        val points = DoubleArray((STEPS + 1) * (STEPS + 1) * 2)
        for (i in 0 until points.size / 2) {
            points[2 * i] = area.minX + area.width * (i % (STEPS + 1)) / STEPS
            points[2 * i + 1] = area.minY + area.height * (i / (STEPS + 1)) / STEPS
        }
        map.forward(points, 0, points, 0, points.size / 2)
        val xs = points.filterIndexed { i, value -> i % 2 == 0 && !value.isNaN() }
        val ys = points.filterIndexed { i, value -> i % 2 == 1 && !value.isNaN() }
        // Room for edges that bend outwards, and for the shift of the datum.
        val spare = maxOf(xs.max() - xs.min(), ys.max() - ys.min()) / 500.0 + 1000.0
        return Bounds(xs.min() - spare, ys.min() - spare, xs.max() + spare, ys.max() + spare)
    }

    override fun forward(source: DoubleArray, sourceOffset: Int, target: DoubleArray, targetOffset: Int, count: Int) {
        for (i in 0 until count) {
            val longitude = source[2 * (sourceOffset + i)]
            val latitude = source[2 * (sourceOffset + i) + 1]
            val at = 2 * (targetOffset + i)
            // The usual case needs no division.
            val near = if (longitude >= area.minX && longitude <= area.maxX) longitude else area.minX + (longitude - area.minX).mod(360.0)
            val isShown = near <= area.maxX && latitude >= area.minY && latitude <= area.maxY
            target[at] = if (isShown) near else Double.NaN
            target[at + 1] = if (isShown) latitude else Double.NaN
        }
        if (change != null) {
            change.fromWgs84(target, targetOffset, count)
            // The shift counts longitudes from -180 to 180, and the area can reach further.
            for (at in 2 * targetOffset until 2 * (targetOffset + count) step 2) {
                if (target[at] < area.minX - 1.0) target[at] += 360.0 else if (target[at] > area.maxX + 1.0) target[at] -= 360.0
            }
        }
        map.forward(target, targetOffset, target, targetOffset, count)
    }

    override fun inverse(source: DoubleArray, sourceOffset: Int, target: DoubleArray, targetOffset: Int, count: Int) {
        map.inverse(source, sourceOffset, target, targetOffset, count)
        change?.toWgs84(target, targetOffset, count)
    }

    private companion object {
        /** Shown around the area of use, as a part of its size and at least in degrees. */
        const val SPARE = 0.5
        const val MIN_SPARE = 3.0
        const val EDGE = 1e-6
        const val STEPS = 32
    }
}
