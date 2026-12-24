package aob.gis.projection

import aob.gis.geometry.Bounds
import kotlin.math.PI
import kotlin.math.abs

/**
 * The true Mercator projection, for sea charts and countries at the equator. A straight line on it has
 * the same bearing everywhere, so it is the way of a ship that keeps its course. [WebMercator] is a simpler
 * relative, which is a little off with bearings. For the shortest way, there is [Gnomonic].
 *
 * It shows latitudes up to [MAX_LATITUDE] degrees.
 *
 * @param scale the scale at the equator. [scaleFor] finds it for a standard parallel.
 * @param ellipsoid the shape of the earth that longitudes and latitudes refer to.
 */
public class Mercator(
    public val centralMeridian: Double = 0.0,
    scale: Double = 1.0,
    private val falseEasting: Double = 0.0,
    private val falseNorthing: Double = 0.0,
    override val name: String = "Mercator",
    private val ellipsoid: Ellipsoid = Ellipsoid.WGS84,
) : Projection {
    private val radius = scale * ellipsoid.semiMajorAxis

    override val area: Bounds = Bounds(centralMeridian - 180.0, -MAX_LATITUDE, centralMeridian + 180.0, MAX_LATITUDE)
    override val bounds: Bounds
    override val wrapsAround: Boolean get() = true

    init {
        val halfHeight = radius * ellipsoid.isometricLatitude(MAX_LATITUDE)
        bounds = Bounds(falseEasting - radius * PI, falseNorthing - halfHeight, falseEasting + radius * PI, falseNorthing + halfHeight)
    }

    override fun forward(source: DoubleArray, sourceOffset: Int, target: DoubleArray, targetOffset: Int, count: Int) {
        for (i in 0 until count) {
            val latitude = source[2 * (sourceOffset + i) + 1]
            val at = 2 * (targetOffset + i)
            if (abs(latitude) <= MAX_LATITUDE) {
                target[at] = falseEasting + radius * (source[2 * (sourceOffset + i)] - centralMeridian) * DEGREES_TO_RADIANS
                target[at + 1] = falseNorthing + radius * ellipsoid.isometricLatitude(latitude)
            } else {
                target[at] = Double.NaN
                target[at + 1] = Double.NaN
            }
        }
    }

    override fun inverse(source: DoubleArray, sourceOffset: Int, target: DoubleArray, targetOffset: Int, count: Int) {
        for (i in 0 until count) {
            val x = source[2 * (sourceOffset + i)]
            val y = source[2 * (sourceOffset + i) + 1]
            val at = 2 * (targetOffset + i)
            target[at] = centralMeridian + (x - falseEasting) / radius * RADIANS_TO_DEGREES
            target[at + 1] = ellipsoid.latitudeOfIsometric((y - falseNorthing) / radius)
        }
    }

    public companion object {
        public const val MAX_LATITUDE: Double = 85.0

        /** The scale at the equator of a map that is true to scale at a latitude. */
        public fun scaleFor(standardParallel: Double, ellipsoid: Ellipsoid = Ellipsoid.WGS84): Double =
            ellipsoid.parallelRadius(standardParallel)
    }
}
