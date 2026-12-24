package aob.gis.drawing

import aob.gis.map.ShapeForm
import aob.gis.projection.Geodesic
import aob.gis.projection.GeodesicLine
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Lengths, directions and the area of a form on the WGS 84 ellipsoid. They don't depend on the
 * projection of the map. Sides are the shortest ways between the points.
 */
public class Measurement private constructor(
    /** The ways from each point to the next. For an area, the last one leads back to the first point. */
    public val legs: List<GeodesicLine>,
    /** Square metres, without the holes. Null for a line, and for an outline that crosses itself. */
    public val area: Double?,
    /** True for an outline whose sides cross, which has no clear area. */
    public val crossesItself: Boolean,
) {
    /** Metres along the line, or around the area. */
    public val length: Double = legs.sumOf { it.distance }

    public companion object {
        /** Measures a form. Curves, such as circles, are measured along the points of their outline. */
        public fun of(form: ShapeForm): Measurement {
            val rings = form.rings()
            val ring = rings[0]
            val points = ring.size / 2
            val legs = List(if (form.isArea) points else points - 1) { i ->
                val next = (i + 1) % points
                Geodesic.between(ring[2 * i], ring[2 * i + 1], ring[2 * next], ring[2 * next + 1])
            }
            if (!form.isArea) return Measurement(legs, null, false)
            if (crosses(ring)) return Measurement(legs, null, true)
            return Measurement(legs, Geodesic.area(ring) - rings.drop(1).sumOf(Geodesic::area), false)
        }

        /** Compares each two sides that don't share a point, as great circles on a sphere. */
        private fun crosses(ring: DoubleArray): Boolean {
            val points = ring.size / 2
            val places = Array(points) { i ->
                val longitude = ring[2 * i] * PI / 180
                val latitude = ring[2 * i + 1] * PI / 180
                doubleArrayOf(cos(latitude) * cos(longitude), cos(latitude) * sin(longitude), sin(latitude))
            }
            for (i in 0 until points - 2) {
                val a = places[i]
                val b = places[i + 1]
                for (j in i + 2 until points) {
                    if (i == 0 && j == points - 1) continue
                    val c = places[j]
                    val d = places[(j + 1) % points]
                    val abc = side(a, b, c)
                    val abd = side(a, b, d)
                    val cda = side(c, d, a)
                    val cdb = side(c, d, b)
                    // The ends lie on different sides of each other, and the crossing is not the one
                    // on the far side of the earth.
                    if (abc * abd < 0 && cda * cdb < 0 && abc * cda < 0) return true
                }
            }
            return false
        }

        /** Above zero if [c] is to the left of the way from [a] to [b]. */
        private fun side(a: DoubleArray, b: DoubleArray, c: DoubleArray): Double {
            // Differences keep their digits where the points are close together.
            val x1 = b[0] - a[0]
            val y1 = b[1] - a[1]
            val z1 = b[2] - a[2]
            val x2 = c[0] - a[0]
            val y2 = c[1] - a[1]
            val z2 = c[2] - a[2]
            return a[0] * (y1 * z2 - z1 * y2) + a[1] * (z1 * x2 - x1 * z2) + a[2] * (x1 * y2 - y1 * x2)
        }
    }
}
