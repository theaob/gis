package aob.gis.projection

import aob.gis.geometry.Bounds

/**
 * Converts WGS 84 longitude and latitude, in degrees, to flat map coordinates in metres and back.
 *
 * Both directions work on whole arrays, so the cost of the interface call is paid once per batch.
 * Source and target may be the same array. Implementations hold no changing state and are safe to
 * use from several threads.
 */
public interface Projection {
    /** Short name for people, such as `UTM 35N`. */
    public val name: String

    /** The projected area that this projection can show. */
    public val bounds: Bounds

    /**
     * The longitudes and latitudes that this projection can show, in degrees. All longitudes are a
     * width of 360. Otherwise the range can reach past 180 or -180.
     */
    public val area: Bounds get() = Bounds(-180.0, -90.0, 180.0, 90.0)

    /** True if the left edge of [bounds] joins the right edge, as in Web Mercator. */
    public val wrapsAround: Boolean get() = false

    /**
     * Projects [count] points from [source] into [target].
     *
     * Arrays hold `longitude, latitude` and `x, y` pairs, and offsets are counted in points.
     * A point that this projection cannot show becomes `NaN, NaN`.
     */
    public fun forward(
        source: DoubleArray,
        sourceOffset: Int,
        target: DoubleArray,
        targetOffset: Int,
        count: Int,
    )

    /**
     * The reverse of [forward], with the same array layout. Beside the map, the result is a place that
     * the projection doesn't show, or `NaN, NaN` if there is none.
     */
    public fun inverse(
        source: DoubleArray,
        sourceOffset: Int,
        target: DoubleArray,
        targetOffset: Int,
        count: Int,
    )
}

/** Projects a whole array of `longitude, latitude` pairs into a new array. */
public fun Projection.forward(coordinates: DoubleArray): DoubleArray =
    DoubleArray(coordinates.size).also { forward(coordinates, 0, it, 0, coordinates.size / 2) }

/** Converts a whole array of `x, y` pairs back to longitude and latitude in a new array. */
public fun Projection.inverse(coordinates: DoubleArray): DoubleArray =
    DoubleArray(coordinates.size).also { inverse(coordinates, 0, it, 0, coordinates.size / 2) }
