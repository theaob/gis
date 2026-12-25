package aob.gis.projection

/** Projections by their number in the EPSG register, which map files and services use. */
public object Epsg {
    /**
     * The projection with this number, or null if it is not supported.
     *
     * EPSG:4326 is longitude and latitude in degrees, which has no projection. For it this returns
     * [Equirectangular], whose metres are degrees times [Equirectangular.METRES_PER_DEGREE].
     */
    public fun projection(code: Int): Projection? = when (code) {
        4326 -> Equirectangular
        3857 -> WebMercator
        3395 -> Mercator()
        6933 -> LambertCylindrical(30.0)
        3413 -> PolarStereographic.ARCTIC
        3031 -> PolarStereographic.ANTARCTIC
        // The same with easting first.
        5041, 32661 -> PolarStereographic.ups(north = true)
        5042, 32761 -> PolarStereographic.ups(north = false)
        in 32601..32660 -> TransverseMercator.utm(code - 32600, north = true)
        in 32701..32760 -> TransverseMercator.utm(code - 32700, north = false)
        else -> null
    }
}
