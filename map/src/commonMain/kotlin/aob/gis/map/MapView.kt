package aob.gis.map

import aob.gis.geometry.Bounds
import aob.gis.projection.Projection
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.round
import kotlin.math.sqrt

/** What part of the world is on screen: a projection, a centre, a scale and a size in pixels. */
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

    init {
        showAll()
    }

    /** Zooms out until the whole area of the projection fits on the screen. */
    public fun showAll() {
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
        metresPerPixel = limitScale(maxOf((xs.max() - xs.min()) / width, (ys.max() - ys.min()) / height))
        moveTo((xs.min() + xs.max()) / 2, (ys.min() + ys.max()) / 2)
        return true
    }

    /** Centres the view on projected metres, at this scale or the nearest one that is allowed. */
    internal fun show(x: Double, y: Double, metresPerPixel: Double) {
        this.metresPerPixel = limitScale(metresPerPixel)
        moveTo(x, y)
    }

    /** Moves the map with a pointer that travelled this many pixels, right and down. */
    public fun pan(deltaX: Double, deltaY: Double): Unit =
        moveTo(centerX - deltaX * metresPerPixel, centerY + deltaY * metresPerPixel)

    /** Zooms in ([factor] above 1) or out, keeping the place under the given pixel where it is. */
    public fun zoom(factor: Double, pixelX: Double, pixelY: Double) {
        val offsetX = pixelX - width / 2.0
        val offsetY = height / 2.0 - pixelY
        val scale = limitScale(metresPerPixel / factor)
        val x = centerX + offsetX * (metresPerPixel - scale)
        val y = centerY + offsetY * (metresPerPixel - scale)
        metresPerPixel = scale
        moveTo(x, y)
    }

    /** Longitude and latitude at a pixel. */
    public fun toGeographic(pixelX: Double, pixelY: Double): DoubleArray {
        val point = doubleArrayOf(
            centerX + (pixelX - width / 2.0) * metresPerPixel,
            centerY + (height / 2.0 - pixelY) * metresPerPixel,
        )
        projection.inverse(point, 0, point, 0, 1)
        return point
    }

    /**
     * The pixel at a longitude and latitude, as `x, y`, or `NaN` if the projection cannot show it.
     * Of a world that repeats, it is the copy nearest to the middle of the screen.
     */
    public fun toPixel(longitude: Double, latitude: Double): DoubleArray {
        val point = doubleArrayOf(longitude, latitude)
        projection.forward(point, 0, point, 0, 1)
        var x = point[0] - centerX
        if (projection.wrapsAround) x -= round(x / projection.bounds.width) * projection.bounds.width
        point[0] = width / 2.0 + x / metresPerPixel
        point[1] = height / 2.0 - (point[1] - centerY) / metresPerPixel
        return point
    }

    /**
     * Switches to another projection, keeping the place in the middle of the screen and its real
     * scale. If the new projection cannot show that place, the view shows all of it instead.
     */
    internal fun changeProjection(next: Projection) {
        val center = toGeographic(width / 2.0, height / 2.0)
        val groundMetresPerPixel = metresPerPixel / scaleFactor(projection, center[0], center[1])
        projection = next
        val point = DoubleArray(2)
        next.forward(center, 0, point, 0, 1)
        val scale = groundMetresPerPixel * scaleFactor(next, center[0], center[1])
        if (point[0].isNaN() || scale.isNaN()) {
            showAll()
        } else {
            metresPerPixel = limitScale(scale)
            moveTo(point[0], point[1])
        }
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
        get() = maxOf(projection.bounds.width / width, projection.bounds.height / height)

    private fun limitScale(scale: Double): Double = scale.coerceIn(MIN_METRES_PER_PIXEL, wholeScale)

    private companion object {
        const val MIN_METRES_PER_PIXEL = 0.05
        const val AREA_STEPS = 8
        const val STEP = 1e-4
        const val MAX_SCALE_LATITUDE = 89.9

        /**
         * How many projected metres stand for one real metre at a position. Where that depends on the
         * direction, it is the middle between them: the square root of how much areas grow.
         */
        fun scaleFactor(projection: Projection, longitude: Double, latitude: Double): Double {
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
        fun metresPerDegree(latitude: Double): Double = 111132.954 - 559.822 * cos(2 * latitude * PI / 180)

        /** Length of one degree of longitude on WGS 84. */
        fun metresPerDegreeEast(latitude: Double): Double =
            111412.84 * cos(latitude * PI / 180) - 93.5 * cos(3 * latitude * PI / 180)
    }
}
