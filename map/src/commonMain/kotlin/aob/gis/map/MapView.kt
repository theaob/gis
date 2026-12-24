package aob.gis.map

import aob.gis.geometry.Bounds
import aob.gis.projection.Equirectangular
import aob.gis.projection.PolarStereographic
import aob.gis.projection.Projection
import aob.gis.projection.forward
import aob.gis.projection.inverse
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.round
import kotlin.math.sqrt

/**
 * What part of the world is on screen: a projection, a centre, a scale and a size in pixels.
 *
 * The view can also show the globe, after [MapScene.showGlobe]. The projection is then the geographic
 * one, with longitude and latitude, and the scale is the one in the middle of the screen.
 */
public class MapView(projection: Projection, width: Int, height: Int) {
    public var projection: Projection = projection
        private set
    public var width: Int = width
        private set
    public var height: Int = height
        private set

    /** Centre of the screen, in projected metres. */
    public var centerX: Double = 0.0
        private set
    public var centerY: Double = 0.0
        private set

    /** Projected metres covered by one pixel. */
    public var metresPerPixel: Double = 1.0
        private set

    /** Set while the view shows the globe, or changes between it and a flat map. */
    internal var globe: Globe? = null
        private set

    /** True while the view shows the globe, or changes between it and a flat map. */
    public val isGlobe: Boolean get() = globe != null

    /** How round the world is, from 0 for a flat map to 1 for the globe. */
    public val globeBend: Double get() = globe?.bend ?: 0.0

    /** Radius of the globe in pixels. Its middle is in the middle of the screen. */
    public val globeRadius: Double get() = GlobeCamera.EARTH_RADIUS / metresPerPixel

    init {
        showAll()
    }

    /** Zooms out until the whole area of the projection fits on the screen. The globe keeps its place. */
    public fun showAll() {
        if (globe != null) {
            metresPerPixel = wholeScale
            return
        }
        val bounds = projection.bounds
        centerX = (bounds.minX + bounds.maxX) / 2
        centerY = (bounds.minY + bounds.maxY) / 2
        metresPerPixel = wholeScale
    }

    /** True if the view is zoomed out as far as possible. */
    public val isZoomedOut: Boolean get() = metresPerPixel >= wholeScale * 0.999

    /** Changes the size of the screen. A view that is zoomed out stays zoomed out. */
    public fun resize(width: Int, height: Int) {
        // A minimised window reports a size of 0.
        val newWidth = maxOf(width, 1)
        val newHeight = maxOf(height, 1)
        if (newWidth == this.width && newHeight == this.height) return
        val wasZoomedOut = isZoomedOut
        this.width = newWidth
        this.height = newHeight
        metresPerPixel = if (wasZoomedOut) wholeScale else limitScale(metresPerPixel)
    }

    /** Centres the view on a position. Does nothing if the projection cannot show it. */
    public fun lookAt(longitude: Double, latitude: Double, metresPerPixel: Double = this.metresPerPixel) {
        val point = doubleArrayOf(longitude, latitude)
        projection.forward(point, 0, point, 0, 1)
        if (point[0].isNaN()) return
        this.metresPerPixel = limitScale(metresPerPixel)
        moveTo(point[0], point[1])
    }

    /**
     * Shows an area, such as that of a map file, as large as fits on the screen.
     *
     * @param areaProjection the projection of [area], which may differ from that of the view.
     * @return false, without moving, if the projection of the view cannot show the area.
     */
    public fun showArea(area: Bounds, areaProjection: Projection): Boolean {
        val points = DoubleArray((AREA_STEPS + 1) * (AREA_STEPS + 1) * 2)
        for (i in 0 until points.size / 2) {
            points[2 * i] = area.minX + area.width * (i % (AREA_STEPS + 1)) / AREA_STEPS
            points[2 * i + 1] = area.minY + area.height * (i / (AREA_STEPS + 1)) / AREA_STEPS
        }
        areaProjection.inverse(points, 0, points, 0, points.size / 2)
        projection.forward(points, 0, points, 0, points.size / 2)
        val xs = points.filterIndexed { i, value -> i % 2 == 0 && !value.isNaN() }
        val ys = points.filterIndexed { i, value -> i % 2 == 1 && !value.isNaN() }
        if (xs.isEmpty()) return false
        val middleY = (ys.min() + ys.max()) / 2
        // On the globe, a degree of longitude is shorter away from the equator.
        val share = if (globe == null) 1.0 else cos(middleY / GlobeCamera.EARTH_RADIUS)
        metresPerPixel = limitScale(maxOf((xs.max() - xs.min()) * share / width, (ys.max() - ys.min()) / height))
        moveTo((xs.min() + xs.max()) / 2, middleY)
        return true
    }

    /** Centres the view on projected metres, at this scale or the nearest one that is allowed. */
    internal fun show(x: Double, y: Double, metresPerPixel: Double) {
        this.metresPerPixel = limitScale(metresPerPixel)
        moveTo(x, y)
    }

    /** Moves the map with a pointer that travelled this many pixels, right and down. */
    public fun pan(deltaX: Double, deltaY: Double) {
        // Near a pole a short way is many degrees, but the globe should not spin.
        val share = if (globe == null) 1.0 else maxOf(cos(centerY / GlobeCamera.EARTH_RADIUS), 0.1)
        moveTo(centerX - deltaX * metresPerPixel / share, centerY + deltaY * metresPerPixel)
    }

    /** Zooms in ([factor] above 1) or out, keeping the place under the given pixel where it is. */
    public fun zoom(factor: Double, pixelX: Double, pixelY: Double) {
        if (globe != null) return zoomGlobe(factor, pixelX - width / 2.0, height / 2.0 - pixelY)
        val offsetX = pixelX - width / 2.0
        val offsetY = height / 2.0 - pixelY
        val scale = limitScale(metresPerPixel / factor)
        val x = centerX + offsetX * (metresPerPixel - scale)
        val y = centerY + offsetY * (metresPerPixel - scale)
        metresPerPixel = scale
        moveTo(x, y)
    }

    private fun zoomGlobe(factor: Double, offsetX: Double, offsetY: Double) {
        val before = GlobeCamera(this).placeAt(offsetX, offsetY, this)
        metresPerPixel = limitScale(metresPerPixel / factor)
        // At the edge of the ball a pixel is a long way, and holding on to a place would spin it.
        if (before[0].isNaN() || hypot(offsetX, offsetY) > MAX_ZOOM_OFFSET * globeRadius) return
        repeat(ZOOM_ROUNDS) {
            val now = GlobeCamera(this).placeAt(offsetX, offsetY, this)
            val across = before[0] - now[0]
            moveTo(
                centerX + (across - 360 * round(across / 360)) * Equirectangular.METRES_PER_DEGREE,
                centerY + (before[1] - now[1]) * Equirectangular.METRES_PER_DEGREE,
            )
        }
    }

    /**
     * Longitude and latitude at a pixel. Both are `NaN` where there is no place on earth, such as beside
     * the globe or in the gap of a conic map, and while the map changes
     * between flat and round, except in the middle of the screen.
     */
    public fun toGeographic(pixelX: Double, pixelY: Double): DoubleArray {
        if (globe != null && (pixelX != width / 2.0 || pixelY != height / 2.0)) {
            return GlobeCamera(this).placeAt(pixelX - width / 2.0, height / 2.0 - pixelY, this)
        }
        val point = doubleArrayOf(
            centerX + (pixelX - width / 2.0) * metresPerPixel,
            centerY + (height / 2.0 - pixelY) * metresPerPixel,
        )
        projection.inverse(point, 0, point, 0, 1)
        return point
    }

    /**
     * The longitudes and latitudes on the screen, and a little more, in degrees. Around longitude 180 the
     * range reaches past 180. While the map changes between flat and round, it is empty or too small.
     */
    public fun visibleArea(): Bounds {
        val longitudes = ArrayList<Double>()
        var south = Double.POSITIVE_INFINITY
        var north = Double.NEGATIVE_INFINITY
        // The furthest that latitude changes from one place to the next.
        var edge = 0.0
        /** Latitude of a place, or `NaN` if there is none. */
        fun look(x: Double, y: Double): Double {
            val (longitude, latitude) = toGeographic(x, y)
            if (longitude.isNaN() || latitude !in -90.0..90.0) return Double.NaN
            longitudes += longitude - 360 * floor((longitude + 180) / 360)
            south = minOf(south, latitude)
            north = maxOf(north, latitude)
            return latitude
        }
        for (column in 0..VISIBLE_STEPS) {
            val x = width.toDouble() * column / VISIBLE_STEPS
            var last = Double.NaN
            for (row in 0..VISIBLE_STEPS) {
                val y = height.toDouble() * row / VISIBLE_STEPS
                val latitude = look(x, y)
                if (row > 0 && latitude.isNaN() != last.isNaN()) {
                    // The map ends between these two. It can be steep there, so find the place.
                    var inside = if (latitude.isNaN()) y - height.toDouble() / VISIBLE_STEPS else y
                    var outside = if (latitude.isNaN()) y else y - height.toDouble() / VISIBLE_STEPS
                    repeat(END_ROUNDS) {
                        val middle = (inside + outside) / 2
                        if (look(x, middle).isNaN()) outside = middle else inside = middle
                    }
                } else if (!latitude.isNaN() && !last.isNaN()) {
                    edge = maxOf(edge, abs(latitude - last))
                }
                last = latitude
            }
        }
        if (longitudes.isEmpty()) return Bounds.EMPTY
        longitudes.sort()
        // The largest step between two longitudes is what is not on the screen, and the next one tells how
        // far apart the places are that were looked at.
        var gap = longitudes.first() + 360 - longitudes.last()
        var west = longitudes.first()
        var spacing = 0.0
        for (i in 1 until longitudes.size) {
            val step = longitudes[i] - longitudes[i - 1]
            if (step > gap) {
                spacing = maxOf(spacing, gap)
                gap = step
                west = longitudes[i]
            } else {
                spacing = maxOf(spacing, step)
            }
        }
        val isNorthSeen = isPoleSeen(90.0)
        val isSouthSeen = isPoleSeen(-90.0)
        south = if (isSouthSeen) -90.0 else maxOf(south - edge, -90.0)
        north = if (isNorthSeen) 90.0 else minOf(north + edge, 90.0)
        val across = 360 - gap + 2 * spacing
        if (isNorthSeen || isSouthSeen || across >= 360) return Bounds(-180.0, south, 180.0, north)
        west -= spacing
        if (west < -180) west += 360
        return Bounds(west, south, west + across, north)
    }

    /** True if a pole is on the screen, in a projection that shows it as a point. */
    private fun isPoleSeen(latitude: Double): Boolean =
        // One of these longitudes can lie in the gap of a conic map.
        isOnePointOnScreen(0.0, 90.0, latitude) || isOnePointOnScreen(180.0, -90.0, latitude)

    private fun isOnePointOnScreen(longitude: Double, otherLongitude: Double, latitude: Double): Boolean {
        val (x, y) = toPixel(longitude, latitude)
        val (otherX, otherY) = toPixel(otherLongitude, latitude)
        return hypot(x - otherX, y - otherY) < 1 && x in 0.0..width.toDouble() && y in 0.0..height.toDouble()
    }

    /**
     * The pixel at a longitude and latitude, as `x, y`, or `NaN` if the projection cannot show it or
     * it is on the far side of the globe. Of a world that repeats, it is the copy nearest to the middle of the screen.
     */
    public fun toPixel(longitude: Double, latitude: Double): DoubleArray {
        val point = doubleArrayOf(longitude, latitude)
        projection.forward(point, 0, point, 0, 1)
        var x = point[0] - centerX
        if (projection.wrapsAround) x -= round(x / projection.bounds.width) * projection.bounds.width
        if (globe != null) {
            val camera = GlobeCamera(this)
            val isSeen = camera.locate(x / GlobeCamera.EARTH_RADIUS, (point[1] - centerY) / GlobeCamera.EARTH_RADIUS)
            point[0] = if (isSeen) width / 2.0 + camera.x else Double.NaN
            point[1] = if (isSeen) height / 2.0 - camera.y else Double.NaN
            return point
        }
        point[0] = width / 2.0 + x / metresPerPixel
        point[1] = height / 2.0 - (point[1] - centerY) / metresPerPixel
        return point
    }

    /**
     * Switches to another projection, keeping the place in the middle of the screen and its real
     * scale. If the new projection cannot show that place, the view shows all of it instead.
     */
    internal fun changeProjection(next: Projection) {
        val center = middle()
        val scale = groundScale
        globe = null
        projection = next
        showPlace(center, scale)
    }

    /** Real metres per pixel in the middle of the screen. */
    private val groundScale: Double
        get() {
            if (globe != null) return metresPerPixel
            val center = middle()
            return metresPerPixel / scaleFactor(projection, center[0], center[1])
        }

    private fun showPlace(center: DoubleArray, groundMetresPerPixel: Double) {
        val point = DoubleArray(2)
        projection.forward(center, 0, point, 0, 1)
        val scale = groundMetresPerPixel * scaleFactor(projection, center[0], center[1])
        if (point[0].isNaN() || scale.isNaN()) {
            showAll()
        } else {
            metresPerPixel = limitScale(scale)
            moveTo(point[0], point[1])
        }
    }

    /** Turns the flat map into a globe that looks just like it, because it is not bent yet. */
    internal fun enterGlobe() {
        val center = middle()
        val scale = groundScale
        globe = Globe(0.0, projection)
        projection = Equirectangular
        metresPerPixel = scale
        moveTo(center[0] * Equirectangular.METRES_PER_DEGREE, center[1] * Equirectangular.METRES_PER_DEGREE)
    }

    /** Sets the flat map that a globe unfolds into. */
    internal fun unfoldInto(next: Projection) {
        globe = Globe(globeBend, next)
    }

    /**
     * Where the view of a globe will be on a flat map, as centre and scale in metres of the globe.
     *
     * @param whole true to show the whole flat map.
     */
    internal fun placeOnFlat(next: Projection, whole: Boolean): DoubleArray {
        val flat = MapView(next, width, height)
        if (!whole) flat.showPlace(middle(), groundScale)
        val center = flat.middle()
        return doubleArrayOf(
            center[0] * Equirectangular.METRES_PER_DEGREE, center[1] * Equirectangular.METRES_PER_DEGREE, flat.groundScale,
        )
    }

    /** Longitude and latitude in the middle of the screen, or near it if there is nothing in the middle. */
    public fun middle(): DoubleArray {
        val place = toGeographic(width / 2.0, height / 2.0)
        if (place[0].isNaN()) return nearestPlace()
        val projection = projection
        // Every longitude is right at a pole, but only one keeps the picture from turning.
        if (projection is PolarStereographic && abs(place[1]) > 89.999) place[0] = projection.centralMeridian
        return place
    }

    /** The first place on the way from a point beside the map to the middle of what the map shows. */
    private fun nearestPlace(): DoubleArray {
        val area = projection.area
        val point = doubleArrayOf((area.minX + area.maxX) / 2, (area.minY + area.maxY) / 2)
        val inside = projection.forward(point)
        for (step in 1..NEAREST_STEPS) {
            val share = step / NEAREST_STEPS.toDouble()
            val place = projection.inverse(
                doubleArrayOf(centerX + (inside[0] - centerX) * share, centerY + (inside[1] - centerY) * share),
            )
            if (!projection.forward(place)[0].isNaN()) return place
        }
        return point
    }

    /** How far from the middle of the screen a place on the globe can be seen, in radians. */
    internal val globeReach: Double
        get() {
            val part = hypot(width / 2.0, height / 2.0) / globeRadius
            return if (globeBend < 1) minOf(2 * part, PI) else asin(minOf(part, 1.0))
        }

    private fun moveTo(x: Double, y: Double) {
        val bounds = projection.bounds
        centerX = when {
            !projection.wrapsAround -> x.coerceIn(bounds.minX, bounds.maxX)
            x > bounds.maxX -> x - bounds.width
            x < bounds.minX -> x + bounds.width
            else -> x
        }
        centerY = y.coerceIn(bounds.minY, bounds.maxY)
    }

    /** The scale at which the whole projection fits on the screen. */
    private val wholeScale: Double
        get() {
            val globe = globe ?: return maxOf(projection.bounds.width / width, projection.bounds.height / height)
            if (globe.bend == 1.0) return wholeGlobeScale
            // On the way, the view can be as far out as either end allows.
            return maxOf(wholeGlobeScale, MapView(globe.flat, width, height).groundScale)
        }

    /** The scale at which the globe fits on the screen, with some space around it. */
    internal val wholeGlobeScale: Double
        get() = 2 * GlobeCamera.EARTH_RADIUS / (GLOBE_SHARE * minOf(width, height))

    private fun limitScale(scale: Double): Double = scale.coerceIn(MIN_METRES_PER_PIXEL, wholeScale)

    internal companion object {
        private const val MIN_METRES_PER_PIXEL = 0.05
        private const val AREA_STEPS = 8
        private const val NEAREST_STEPS = 64
        private const val VISIBLE_STEPS = 16
        private const val END_ROUNDS = 12
        private const val STEP = 1e-4
        private const val MAX_SCALE_LATITUDE = 89.9

        /** How much of the screen the whole globe takes. */
        private const val GLOBE_SHARE = 0.88

        /** Zooming holds on to places up to this share of the radius of the globe. */
        private const val MAX_ZOOM_OFFSET = 0.9
        private const val ZOOM_ROUNDS = 4

        /** Radius of the ball that fits the ellipsoid best around a latitude. */
        fun earthRadius(latitude: Double): Double {
            val from = latitude.coerceIn(-MAX_SCALE_LATITUDE, MAX_SCALE_LATITUDE)
            return sqrt(metresPerDegree(from) * metresPerDegreeEast(from) / cos(from * PI / 180)) * 180 / PI
        }

        /**
         * How many projected metres stand for one real metre at a position. Where that depends on the
         * direction, it is the middle between them: the square root of how much areas grow.
         */
        internal fun scaleFactor(projection: Projection, longitude: Double, latitude: Double): Double {
            // At a pole there is no east, so measure next to it.
            val from = latitude.coerceIn(-MAX_SCALE_LATITUDE, MAX_SCALE_LATITUDE)
            // A short step towards the equator, so that it never leaves the map over a pole.
            val step = if (from > 0) -STEP else STEP
            val points = doubleArrayOf(longitude, from, longitude, from + step, longitude + STEP, from)
            projection.forward(points, 0, points, 0, 3)
            // At the eastern edge of the projection, look to the west.
            if (points[4].isNaN()) {
                points[4] = longitude - STEP
                points[5] = from
                projection.forward(points, 2, points, 2, 1)
            }
            val area = (points[2] - points[0]) * (points[5] - points[1]) - (points[3] - points[1]) * (points[4] - points[0])
            val realArea = metresPerDegree(from) * metresPerDegreeEast(from) * STEP * STEP
            return sqrt(abs(area) / realArea)
        }

        /** Length of one degree of latitude on WGS 84. */
        private fun metresPerDegree(latitude: Double): Double = 111132.954 - 559.822 * cos(2 * latitude * PI / 180)

        /** Length of one degree of longitude on WGS 84. */
        private fun metresPerDegreeEast(latitude: Double): Double =
            111412.84 * cos(latitude * PI / 180) - 93.5 * cos(3 * latitude * PI / 180)
    }
}
