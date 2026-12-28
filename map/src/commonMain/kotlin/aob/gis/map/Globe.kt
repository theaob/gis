package aob.gis.map

import aob.gis.math.fastCos
import aob.gis.math.fastSin
import aob.gis.projection.AzimuthalEquidistant
import aob.gis.projection.Equirectangular
import aob.gis.projection.Gnomonic
import aob.gis.projection.LambertConformalConic
import aob.gis.projection.LambertCylindrical
import aob.gis.projection.Mercator
import aob.gis.projection.PolarStereographic
import aob.gis.projection.Projection
import aob.gis.projection.TransverseMercator
import aob.gis.projection.WebMercator
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.round
import kotlin.math.sin
import kotlin.math.sinh
import kotlin.math.sqrt

/*
 * The 3D world. The graphics card gets the same whole numbers as for the geographic projection,
 * longitude and latitude, and its shaders bend them around a ball. Turning the globe therefore
 * changes a few uniform values and no data, just as moving the flat map does.
 *
 * While the map changes between flat and round, every point is on its way from its place on the flat
 * map to its place on the ball. Both agree in the middle of the screen, so the change seems to start
 * there. The formulas exist twice: here, and as pixelsOf in MapRenderer.
 */

/** The state of a [MapView] that shows the globe. */
internal class Globe(
    /** 0 is the flat map in [flat], and 1 is the ball. */
    var bend: Double,
    /** The flat map that the globe came from, or will become. */
    val flat: Projection,
)

/** The flat maps that a globe can unfold into, for the shaders. The formulas are those of a ball. */
internal enum class FlatForm {
    MERCATOR,
    GEOGRAPHIC,
    EQUAL_AREA,
    NORTH_POLE,
    SOUTH_POLE,

    /** Lambert's conformal conic. */
    CONIC,

    /** Azimuthal equidistant around any place. */
    AZIMUTHAL,

    /** The same with great circles as straight lines. */
    GNOMONIC,

    /** Transverse Mercator around the middle of the screen. For UTM, and near enough for any other. */
    LOCAL,
    ;

    companion object {
        fun of(projection: Projection): FlatForm = when {
            projection === WebMercator || projection is Mercator -> MERCATOR
            projection === Equirectangular -> GEOGRAPHIC
            projection is LambertCylindrical -> EQUAL_AREA
            projection is PolarStereographic -> if (projection.isNorth) NORTH_POLE else SOUTH_POLE
            projection is LambertConformalConic -> CONIC
            projection is AzimuthalEquidistant -> AZIMUTHAL
            projection is Gnomonic -> GNOMONIC
            else -> LOCAL
        }
    }
}

/** Where places on the globe are on the screen. It is valid until the view changes. */
internal class GlobeCamera(view: MapView) {
    private val globe = checkNotNull(view.globe) { "The view shows a flat map" }
    private val bend = globe.bend
    private val form = FlatForm.of(globe.flat)
    private val isAzimuthal = form == FlatForm.AZIMUTHAL || form == FlatForm.GNOMONIC
    private val latitude: Double
    private val sine: Double
    private val cosine: Double

    /** Pixels from the middle of the ball to its edge. */
    val radius: Double = view.globeRadius

    /** Pixels on the flat map for one unit of [flatten], divided by [radius]. */
    private val flatScale: Double

    /** Where the equal-area map is true to scale: the cosine of that latitude. */
    private val parallel: Double

    /** Rotation of the picture. North is up on the globe, but not on a map around a pole. */
    private val turnSine: Double
    private val turnCosine: Double

    /** Places whose [depth] is below this are on the far side. */
    private val limit = if (form == FlatForm.LOCAL) 0.0 else if (bend <= 0.5) -2.0 else -(1 - bend) / bend

    /**
     * How far east and west the map reaches, in radians of longitude. A transverse Mercator map
     * shows a strip and is endless a quarter of the way around, so the rest comes in bit by bit. A conic
     * map has a gap, across which nothing may be drawn. It closes when the ball is almost finished.
     */
    private val sideways = when (form) {
        FlatForm.LOCAL -> STRIP + 1.2 * bend * bend + 1.3 * bend.pow(8)
        FlatForm.CONIC -> LambertConformalConic.MAX_LONGITUDE_DIFFERENCE * DEGREES + 0.6 * bend.pow(16)
        else -> 4.0
    }

    /** What only the conic and the azimuthal maps need, as [FORM_FLOATS] values. Their names are below. */
    private val more = DoubleArray(FORM_FLOATS)

    /** Pixels right of the middle of the screen, and above it, after [locate]. */
    var x = 0.0
        private set
    var y = 0.0
        private set

    /** From 1 in the middle of the ball to 0 at its edge and -1 on the far side. */
    var depth = 0.0
        private set

    init {
        val longitudeDegrees = view.centerX / Equirectangular.METRES_PER_DEGREE
        val latitudeDegrees = view.centerY / Equirectangular.METRES_PER_DEGREE
        latitude = latitudeDegrees * DEGREES
        sine = sin(latitude)
        cosine = cos(latitude)
        parallel = (globe.flat as? LambertCylindrical)?.let { cos(it.standardParallel * DEGREES) } ?: 1.0
        // At the poles, some maps would be stretched without end.
        val safe = maxOf(cosine, 0.0017)
        val growth = when (form) {
            FlatForm.MERCATOR -> 1 / safe
            FlatForm.GEOGRAPHIC -> 1 / sqrt(safe)
            FlatForm.NORTH_POLE -> 2 / maxOf(1 + sine, 0.001)
            FlatForm.SOUTH_POLE -> 2 / maxOf(1 - sine, 0.001)
            FlatForm.AZIMUTHAL, FlatForm.GNOMONIC -> {
                val (flatLongitude, flatLatitude) = middleOf(globe.flat)
                val half = sin((flatLongitude - longitudeDegrees) * DEGREES / 2)
                val middle = flatLatitude * DEGREES
                val across = stretch(cos(latitude - middle) - 2 * cosine * cos(middle) * half * half)
                // Away from the middle, a gnomonic map grows by the square of what it grows to the sides.
                if (form == FlatForm.GNOMONIC) across.pow(1.5) else sqrt(across)
            }
            else -> 1.0
        }
        flatScale = MapView.earthRadius(latitudeDegrees) / EARTH_RADIUS / growth
        val turn = if (bend == 1.0) 0.0 else (1 - bend) * flatTurn(longitudeDegrees, latitudeDegrees)
        turnSine = sin(turn)
        turnCosine = cos(turn)
        if (form == FlatForm.CONIC) prepareConic(globe.flat as LambertConformalConic, longitudeDegrees)
        if (isAzimuthal) prepareAzimuthal(longitudeDegrees, latitudeDegrees)
    }

    private fun prepareConic(flat: LambertConformalConic, longitude: Double) {
        // At a pole, the scale of the map has no end.
        val from = latitude.coerceIn(-MAX_CONIC_LATITUDE, MAX_CONIC_LATITUDE)
        val sign = if (flat.isNorth) 1.0 else -1.0
        val difference = longitude - flat.centralMeridian
        more[CONE] = sign * flat.coneConstant
        more[CONE_RADIUS] = cos(from) / more[CONE]
        more[CONE_SINE] = sin(from)
        more[CONE_SHIFT] = latitude - from
        more[CONE_OFFSET] = (difference - 360 * round(difference / 360)) * DEGREES
        more[CONE_SIDE] = sign
        more[CONE_REACH] = LambertConformalConic.BEYOND_EQUATOR * DEGREES + 1.1 * bend.pow(4)
    }

    /**
     * Finds the directions of the flat map in its middle: right, up, and away from the earth. Each has
     * three parts, to the east, to the north and upwards in the middle of the screen.
     */
    private fun prepareAzimuthal(longitude: Double, latitude: Double) {
        val (flatLongitude, flatLatitude) = middleOf(globe.flat)
        val east = (flatLongitude - longitude) * DEGREES
        val middleSine = sin(flatLatitude * DEGREES)
        val middleCosine = cos(flatLatitude * DEGREES)
        val away = doubleArrayOf(
            middleCosine * sin(east),
            middleSine * cosine - middleCosine * sine * cos(east),
            middleSine * sine + middleCosine * cosine * cos(east),
        )
        val right = doubleArrayOf(cos(east), sine * sin(east), -cosine * sin(east))
        val up = DoubleArray(3) { away[(it + 1) % 3] * right[(it + 2) % 3] - away[(it + 2) % 3] * right[(it + 1) % 3] }
        // The other flat maps are upright in the middle of the screen, and turned afterwards.
        val turn = flatTurn(longitude, latitude)
        for (i in 0..2) {
            more[MAP_RIGHT + i] = cos(turn) * right[i] + sin(turn) * up[i]
            more[MAP_UP + i] = cos(turn) * up[i] - sin(turn) * right[i]
            more[MAP_AWAY + i] = away[i]
        }
        more[MAP_STRETCH] = stretch(away[2])
        val reach = if (form == FlatForm.GNOMONIC) Gnomonic.MAX_ANGLE * DEGREES else AzimuthalEquidistant.MAX_DISTANCE / MEAN_RADIUS
        // On the finished ball, nothing is missing.
        more[MAP_REACH] = cos(reach) - (1.02 + cos(reach)) * bend.pow(16)
    }

    /** How far the flat map is turned to the left in the middle of the screen, in radians. */
    private fun flatTurn(longitude: Double, latitude: Double): Double {
        val flat = globe.flat
        if (flat is PolarStereographic) {
            val difference = longitude - flat.centralMeridian
            val turn = (difference - 360 * round(difference / 360)) * DEGREES
            return if (flat.isNorth) turn else -turn
        }
        if (form != FlatForm.LOCAL && form != FlatForm.CONIC && !isAzimuthal) return 0.0
        val step = if (latitude > 0) -1e-4 else 1e-4
        val points = doubleArrayOf(longitude, latitude, longitude, latitude + step)
        flat.forward(points, 0, points, 0, 2)
        val turn = atan2(-(points[2] - points[0]) / step, (points[3] - points[1]) / step)
        return if (turn.isNaN()) 0.0 else turn
    }

    /**
     * Finds a place, given as the way from the middle of the screen in radians of longitude and
     * latitude. Returns false if it is on the far side.
     */
    fun locate(east: Double, north: Double): Boolean {
        val cosLatitude = fastCos(latitude + north)
        val halfEast = fastSin(east / 2)
        val halfNorth = fastSin(north / 2)
        // Written with differences from the middle only, so that no digits are lost when zoomed in.
        val back = 2 * cosLatitude * halfEast * halfEast
        val ballX = cosLatitude * fastSin(east)
        val ballY = fastSin(north) + sine * back
        val sunk = 2 * halfNorth * halfNorth + cosine * back
        depth = 1 - sunk
        x = ballX
        y = ballY
        if (bend < 1) {
            flatten(east, north, halfEast, halfNorth, sunk)
            x = x * flatScale * (1 - bend) + ballX * bend
            y = y * flatScale * (1 - bend) + ballY * bend
            val turned = x * turnCosine - y * turnSine
            y = x * turnSine + y * turnCosine
            x = turned
        }
        x *= radius
        y *= radius
        return depth >= limit && isOnFlatMap(east, north, ballX, ballY, sunk)
    }

    /** False for what the flat map leaves out. As the map gets rounder, less and less is missing. */
    private fun isOnFlatMap(east: Double, north: Double, ballX: Double, ballY: Double, sunk: Double): Boolean = when (form) {
        FlatForm.CONIC -> abs(east - conicTurns(east) + more[CONE_OFFSET]) <= sideways &&
            more[CONE_SIDE] * (latitude + north) >= -more[CONE_REACH]
        FlatForm.AZIMUTHAL, FlatForm.GNOMONIC -> more[MAP_AWAY + 2] + along(MAP_AWAY, ballX, ballY, sunk) >= more[MAP_REACH]
        else -> abs(east) <= sideways
    }

    /** Whole turns to take off a longitude, so that it lies between the two sides of a conic map. */
    private fun conicTurns(east: Double): Double = 2 * PI * round((east + more[CONE_OFFSET]) / (2 * PI))

    /** How far a place on the ball is from the middle of the screen, along one of the directions in [more]. */
    private fun along(direction: Int, ballX: Double, ballY: Double, sunk: Double): Double =
        more[direction] * ballX + more[direction + 1] * ballY - more[direction + 2] * sunk

    /** Finds a place on the grid of the map, given the way from the middle of the screen in units. */
    fun locateUnits(east: Double, north: Double): Boolean = locate(east * RADIANS_PER_UNIT, north * RADIANS_PER_UNIT)

    /**
     * Puts a place on the flat map of a ball with radius 1 in [x] and [y]. They hold it on the ball before.
     *
     * @param sunk how far the place is below the middle of the screen, as the ball bends away.
     */
    private fun flatten(east: Double, north: Double, halfEast: Double, halfNorth: Double, sunk: Double) {
        val sineDifference = 2 * cos(latitude + north / 2) * halfNorth
        when (form) {
            FlatForm.MERCATOR -> {
                x = east
                y = steep(sineDifference / maxOf(1 - sine * (sine + sineDifference), 1e-9))
            }
            FlatForm.GEOGRAPHIC -> {
                x = east
                y = north
            }
            FlatForm.EQUAL_AREA -> {
                x = east * parallel
                y = sineDifference / parallel
            }
            FlatForm.NORTH_POLE, FlatForm.SOUTH_POLE -> {
                val sign = if (form == FlatForm.NORTH_POLE) 1 else -1
                val half = PI / 4 - sign * (latitude + north) / 2
                val halfCosine = maxOf(cos(half), 0.05)
                val centerCosine = maxOf(cos(PI / 4 - sign * latitude / 2), 0.05)
                val distance = 2 * sin(half) / halfCosine
                x = distance * sin(east)
                y = sign * (2 * sign * halfNorth / (centerCosine * halfCosine) + 2 * distance * halfEast * halfEast)
            }
            FlatForm.CONIC -> {
                val halfWay = (north + more[CONE_SHIFT]) / 2
                val difference = 2 * cos(latitude - more[CONE_SHIFT] + halfWay) * sin(halfWay)
                val from = more[CONE_SINE]
                val share = difference / maxOf(1 - from * (from + difference), 1e-6)
                // Far away, towards the tip of the fan, the first formula ends too early.
                val start = latitude - more[CONE_SHIFT]
                val way = more[CONE] * if (abs(share) < 0.9) steep(share) else steepness(latitude + north) - steepness(start)
                val distance = exp(-way)
                val turn = more[CONE] * (east - conicTurns(east))
                val halfTurn = sin(turn / 2)
                x = more[CONE_RADIUS] * distance * sin(turn)
                y = more[CONE_RADIUS] * (2 * exp(-way / 2) * sinh(way / 2) + 2 * distance * halfTurn * halfTurn)
            }
            FlatForm.AZIMUTHAL, FlatForm.GNOMONIC -> {
                val from = more[MAP_AWAY + 2]
                val change = along(MAP_AWAY, x, y, sunk)
                val stretch = stretch(from + change)
                // The difference of two numbers that are almost the same would lose digits.
                val more = if (abs(change) < 0.02) stretchSlope(from + change / 2) * change else stretch - this.more[MAP_STRETCH]
                val right = along(MAP_RIGHT, x, y, sunk) * stretch + this.more[MAP_RIGHT + 2] * more
                y = along(MAP_UP, x, y, sunk) * stretch + this.more[MAP_UP + 2] * more
                x = right
            }
            FlatForm.LOCAL -> {
                x = steep(x)
                y = atan2(y, depth)
            }
        }
    }

    /**
     * How much longer an arc on the flat map is than its shadow on the ground, given the cosine of the angle
     * to the middle of the map. The angle divided by its sine makes a map equidistant.
     */
    private fun stretch(cosine: Double): Double {
        if (form == FlatForm.GNOMONIC) return 1 / maxOf(cosine, GNOMONIC_END)
        val down = 1 - cosine
        if (down < 0.05) return 1 + down * (1.0 / 3 + down * (2.0 / 15 + down * (2.0 / 35 + down * 8 / 315)))
        val sine = sqrt(maxOf(1 - cosine * cosine, 1e-4))
        return atan2(sine, cosine) / sine
    }

    /** How fast [stretch] changes with the cosine. */
    private fun stretchSlope(cosine: Double): Double {
        if (form == FlatForm.GNOMONIC) return if (cosine < GNOMONIC_END) 0.0 else -1 / (cosine * cosine)
        val down = 1 - cosine
        if (down < 0.05) return -(1.0 / 3 + down * (4.0 / 15 + down * (6.0 / 35 + down * 32 / 315)))
        return (cosine * stretch(cosine) - 1) / maxOf(1 - cosine * cosine, 1e-4)
    }

    /** The place at a pixel, as longitude and latitude in degrees, or `NaN` beside the ball. Only for a finished ball. */
    fun placeAt(x: Double, y: Double, view: MapView): DoubleArray {
        val right = x / radius
        val up = y / radius
        val square = right * right + up * up
        if (bend < 1 || square > 1) return doubleArrayOf(Double.NaN, Double.NaN)
        val near = sqrt(1 - square)
        val outward = near * cosine - up * sine
        val longitude = view.centerX / Equirectangular.METRES_PER_DEGREE + atan2(right, outward) / DEGREES
        return doubleArrayOf(
            longitude - 360 * round(longitude / 360),
            atan2(near * sine + up * cosine, hypot(right, outward)) / DEGREES,
        )
    }

    /** Copies what the shaders need, as [UNIFORM_FLOATS] values. */
    fun writeUniforms(floats: FloatArray, at: Int) {
        floats[at] = latitude.toFloat()
        floats[at + 1] = sine.toFloat()
        floats[at + 2] = cosine.toFloat()
        floats[at + 3] = bend.toFloat()
        floats[at + 4] = form.ordinal.toFloat()
        floats[at + 5] = flatScale.toFloat()
        floats[at + 6] = parallel.toFloat()
        floats[at + 7] = limit.toFloat()
        floats[at + 8] = turnCosine.toFloat()
        floats[at + 9] = turnSine.toFloat()
        floats[at + 10] = radius.toFloat()
        floats[at + 11] = sideways.toFloat()
        for (i in 0 until FORM_FLOATS) floats[at + 12 + i] = more[i].toFloat()
    }

    companion object {
        /** Names of the values in `more`. The same places have other names in the shader. */
        private const val FORM_FLOATS = 12
        private const val CONE = 0
        private const val CONE_RADIUS = 1
        private const val CONE_SINE = 2
        private const val CONE_SHIFT = 3
        private const val CONE_OFFSET = 4
        private const val CONE_REACH = 5
        private const val CONE_SIDE = 6
        private const val MAP_RIGHT = 0
        private const val MAP_STRETCH = 3
        private const val MAP_UP = 4
        private const val MAP_REACH = 7
        private const val MAP_AWAY = 8

        const val UNIFORM_FLOATS = 12 + FORM_FLOATS
        const val EARTH_RADIUS = 6378137.0
        private const val MEAN_RADIUS = 6371008.8
        const val DEGREES = PI / 180
        private const val MAX_CONIC_LATITUDE = 89.9 * DEGREES
        const val STRIP = TransverseMercator.MAX_LONGITUDE_DIFFERENCE * DEGREES
        const val RADIANS_PER_UNIT = 2 * PI / WorldGrid.RANGE

        /** Inverse hyperbolic tangent that ends before it gets out of hand. */
        private fun steep(value: Double): Double {
            val x = value.coerceIn(-0.99999, 0.99999)
            return if (abs(x) < 0.01) x + x * x * x / 3 else 0.5 * ln((1 + x) / (1 - x))
        }

        /** How far north a latitude is on a Mercator map, with an end close to the poles. */
        private fun steepness(latitude: Double): Double {
            val half = PI / 4 - latitude / 2
            return ln(maxOf(cos(half), 1e-6) / maxOf(sin(half), 1e-6))
        }

        /** Longitude and latitude in the middle of an azimuthal map. */
        private fun middleOf(flat: Projection): Pair<Double, Double> =
            if (flat is Gnomonic) flat.longitude to flat.latitude
            else (flat as AzimuthalEquidistant).run { longitude to latitude }

        /** A gnomonic map has no end 90 degrees from its middle. From this cosine on, it stops growing. */
        const val GNOMONIC_END = 0.2

        /**
         * How far east and west a circle on the ball reaches at a latitude, in radians. The circle has
         * its middle at [center]. Returns a negative number if it doesn't reach that latitude.
         */
        fun widthOfCircle(center: Double, reach: Double, latitude: Double): Double {
            if (reach >= PI) return PI
            val across = sin(reach / 2)
            val up = sin((latitude - center) / 2)
            val rest = across * across - up * up
            if (rest < 0) return -1.0
            val part = rest / maxOf(cos(center) * cos(latitude), 1e-12)
            return if (part >= 1) PI else 2 * asin(sqrt(part))
        }
    }
}

/** A change between the flat map and the globe that is under way. */
internal class GlobeChange(
    private val view: MapView,
    private val fromBend: Double,
    private val toBend: Double,
    private val durationMillis: Int,
    /** Where the view ends up, in metres of the globe. */
    private val endX: Double,
    private val endY: Double,
    private val endScale: Double,
) {
    private var hasStarted = false
    private var start = 0
    private var done = 0.0

    // What the last step left. If the user has moved the map since, only the bending goes on.
    private var lastX = view.centerX
    private var lastY = view.centerY
    private var lastScale = view.metresPerPixel
    private var isFree = false

    /** The flat map to change to at the end, or null for the globe. */
    var next: Projection? = null

    /** Goes on to a time. Returns true at the end. */
    fun advance(nowMillis: Int): Boolean {
        // The clock starts with the first frame, because projecting everything takes a moment.
        if (!hasStarted) {
            hasStarted = true
            start = nowMillis
        }
        val part = if (durationMillis <= 0) 1.0 else ((nowMillis - start) / durationMillis.toDouble()).coerceIn(0.0, 1.0)
        val eased = part * part * (3 - 2 * part)
        checkNotNull(view.globe).bend = fromBend + (toBend - fromBend) * eased
        if (view.centerX != lastX || view.centerY != lastY || view.metresPerPixel != lastScale) isFree = true
        if (!isFree && eased > done) {
            val step = (eased - done) / (1 - done)
            val world = Equirectangular.bounds.width
            val across = endX - view.centerX
            view.show(
                view.centerX + (across - world * round(across / world)) * step,
                view.centerY + (endY - view.centerY) * step,
                view.metresPerPixel * exp(ln(endScale / view.metresPerPixel) * step),
            )
        }
        done = eased
        lastX = view.centerX
        lastY = view.centerY
        lastScale = view.metresPerPixel
        return part == 1.0
    }
}
