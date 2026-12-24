package aob.gis.raster

import aob.gis.projection.Geodesic

/** If something can be seen from a place. */
public enum class Sight {
    VISIBLE,
    HIDDEN,

    /** The height is not known there, or somewhere on the way, and the known heights don't hide it. */
    UNKNOWN,
}

/**
 * How rays bend in the air. The earth's curvature hides what is far away, and the air bends rays
 * around it a little. In calculations, that is the same as straight rays over a larger earth.
 *
 * @param earthFactor how much larger. 1 is a world without air.
 */
public class Refraction(public val earthFactor: Double) {
    init {
        require(earthFactor > 0) { "The earth must have a size" }
    }

    /** Metres that the ground drops below a level line, for each square metre of distance. */
    internal val drop: Double = 1 / (2 * EARTH_RADIUS * earthFactor)

    public companion object {
        private const val EARTH_RADIUS = 6_371_008.8

        /** For the eye and cameras, in average air. GDAL uses the same. */
        public val LIGHT: Refraction = Refraction(7.0 / 6)

        /** For radar and radio, the usual four thirds. */
        public val RADAR: Refraction = Refraction(4.0 / 3)
    }
}

/** Heights are whole metres, stored with 24 bits, so less than this is rounding. */
internal const val SAME_HEIGHT = 1e-3

/** The place some metres away. */
internal fun destination(longitude: Double, latitude: Double, bearing: Double, distance: Double): DoubleArray =
    DoubleArray(2).also { Geodesic.destination(longitude, latitude, bearing, distance, it) }
