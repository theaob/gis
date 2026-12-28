package aob.gis.map

import aob.gis.math.fastCos
import aob.gis.math.fastSin
import aob.gis.projection.Equirectangular
import aob.gis.projection.Projection
import aob.gis.projection.WebMercator
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.sqrt

/**
 * Items that move all the time, such as aircraft, ships and vehicles.
 *
 * An item is a slot from 0 to `capacity - 1`, not an object. A feed calls [update] when a new
 * position arrives. Between updates the item keeps moving at its last speed and course, and the
 * graphics card does that work, so an item without news costs nothing. [resize] changes the
 * number of items.
 *
 * Positions are kept as longitude and latitude. The projected copy is made again when the
 * projection changes. All calls must come from the thread that draws the map.
 */
public class MovingItems(capacity: Int) {
    /** Number of slots. */
    public var capacity: Int = capacity
        private set

    private var positions = DoubleArray(capacity * 2)

    // Course and speed, as the bits of floats, and colour. They are together because each update
    // needs all three, and one trip to the memory takes longer than the calculation.
    private var motions = IntArray(capacity * MOTION_SIZE)

    /** The projected copy, laid out exactly as the graphics card reads it. */
    internal var records = IntArray(capacity * RECORD_SIZE)
        private set

    /** Called with the new capacity after [resize]. */
    internal val onResize = ArrayList<(Int) -> Unit>()

    /** Goes up with every change, so that others know when to look again. */
    internal var version = 0
        private set

    private var projection: Projection? = null
    private var grid: WorldGrid? = null
    private val scratch = DoubleArray(BATCH_SIZE * POINTS_PER_ITEM * 2)

    /**
     * Changes the number of items while the map is running. Items below the new [capacity] stay as
     * they are. New ones are hidden until their first [setColor] or [setIcon].
     *
     * This copies everything, so don't call it for every new item. Double the capacity instead,
     * and [hide] what is not used.
     */
    public fun resize(capacity: Int) {
        require(capacity >= 0) { "The capacity can't be negative" }
        if (capacity == this.capacity) return
        positions = positions.copyOf(capacity * 2)
        motions = motions.copyOf(capacity * MOTION_SIZE)
        records = records.copyOf(capacity * RECORD_SIZE)
        this.capacity = capacity
        version++
        for (listener in onResize) listener(capacity)
    }

    public fun longitude(item: Int): Double = positions[2 * item]
    public fun latitude(item: Int): Double = positions[2 * item + 1]

    /** Direction of travel in degrees, clockwise from true north. */
    public fun course(item: Int): Float = Float.fromBits(motions[item * MOTION_SIZE + COURSE])

    /** Speed in metres per second. */
    public fun speed(item: Int): Float = Float.fromBits(motions[item * MOTION_SIZE + SPEED])

    /**
     * Puts an item at a new position.
     *
     * @param course direction of travel in degrees, clockwise from true north.
     * @param speed in metres per second.
     * @param timeMillis time of the position, on the clock that is also used for drawing.
     */
    public fun update(item: Int, longitude: Double, latitude: Double, course: Float, speed: Float, timeMillis: Int) {
        positions[2 * item] = longitude
        positions[2 * item + 1] = latitude
        motions[item * MOTION_SIZE + COURSE] = course.toRawBits()
        motions[item * MOTION_SIZE + SPEED] = speed.toRawBits()
        records[item * RECORD_SIZE + TIME] = timeMillis
        project(item, 1)
        version++
    }

    /** Sets the colour as `0xRRGGBB` and makes the item visible. */
    public fun setColor(item: Int, rgb: Int) {
        motions[item * MOTION_SIZE + ITEM_COLOR] = (0xFF shl 24) or ((rgb and 0xFF) shl 16) or (rgb and 0xFF00) or ((rgb shr 16) and 0xFF)
        project(item, 1)
        version++
    }

    /**
     * Draws the item as an icon of the scene's [IconAtlas], upright and in the icon's own colours,
     * and makes the item visible. Icon 0 is an arrow in the direction of travel, as at first.
     */
    public fun setIcon(item: Int, icon: Int) {
        if (isHidden(item)) setColor(item, 0xFFFFFF)
        records[item * RECORD_SIZE + ICON] = icon
        version++
    }

    public fun icon(item: Int): Int = records[item * RECORD_SIZE + ICON]

    /** Hides an item until its next [setColor] or [setIcon]. */
    public fun hide(item: Int) {
        motions[item * MOTION_SIZE + ITEM_COLOR] = 0
        records[item * RECORD_SIZE + COLOR] = 0
        version++
    }

    /** True for an item without a colour or an icon: one after [hide], or a slot that was never used. */
    public fun isHidden(item: Int): Boolean = motions[item * MOTION_SIZE + ITEM_COLOR] == 0

    internal fun changeProjection(projection: Projection, grid: WorldGrid) {
        this.projection = projection
        this.grid = grid
        var item = 0
        while (item < capacity) {
            val count = minOf(BATCH_SIZE, capacity - item)
            project(item, count)
            item += count
        }
        version++
    }

    /**
     * Projects up to [BATCH_SIZE] items. Each item is projected twice: where it is, and where it
     * will be one second later. The difference is its speed on the map, which includes the local
     * scale and rotation of any projection.
     */
    private fun project(first: Int, count: Int) {
        val projection = projection ?: return
        val grid = grid ?: return
        if (projection === WebMercator) {
            for (item in first until first + count) projectToWebMercator(item, grid)
            return
        }
        if (projection === Equirectangular) {
            for (item in first until first + count) projectToDegrees(item, grid)
            return
        }
        for (i in 0 until count) {
            val item = first + i
            val longitude = positions[2 * item]
            val latitude = positions[2 * item + 1]
            val course = course(item) * DEGREES_TO_RADIANS
            val speed = speed(item).toDouble()
            val sinLatitude = fastSin(latitude * DEGREES_TO_RADIANS)
            // Radii of WGS 84 across the meridian and along it.
            val w = 1.0 - E2 * sinLatitude * sinLatitude
            val across = A / sqrt(w)
            val along = across * (1.0 - E2) / w
            val parallelRadius = maxOf(across * sqrt(1.0 - sinLatitude * sinLatitude), 1.0)
            val at = i * POINTS_PER_ITEM * 2
            scratch[at] = longitude
            scratch[at + 1] = latitude
            scratch[at + 2] = longitude + speed * fastSin(course) / parallelRadius / DEGREES_TO_RADIANS
            scratch[at + 3] = latitude + speed * fastCos(course) / along / DEGREES_TO_RADIANS
        }
        projection.forward(scratch, 0, scratch, 0, count * POINTS_PER_ITEM)
        for (i in 0 until count) {
            val at = i * POINTS_PER_ITEM * 2
            val record = (first + i) * RECORD_SIZE
            val x = scratch[at]
            if (x.isNaN()) {
                records.fill(0, record + X, record + TIME)
                records[record + COLOR] = 0
                continue
            }
            val y = scratch[at + 1]
            val velocityX = ((scratch[at + 2] - x) * grid.unitsPerMetre).toFloat()
            val velocityY = ((scratch[at + 3] - y) * grid.unitsPerMetre).toFloat()
            // An item about to cross the edge of the projection stops there.
            val moves = !velocityX.isNaN()
            records[record + X] = WorldGrid.wrap(grid.toUnitsX(x))
            records[record + Y] = WorldGrid.wrap(grid.toUnitsY(y))
            records[record + VELOCITY_X] = if (moves) velocityX.toRawBits() else 0
            records[record + VELOCITY_Y] = if (moves) velocityY.toRawBits() else 0
            records[record + COLOR] = motions[(first + i) * MOTION_SIZE + ITEM_COLOR]
        }
    }

    /**
     * The same for Web Mercator in one step, which is three times as fast. Its scale is the same in
     * all directions, so the speed on the map follows from the latitude.
     */
    private fun projectToWebMercator(item: Int, grid: WorldGrid) {
        val record = item * RECORD_SIZE
        val latitude = positions[2 * item + 1]
        if (!(abs(latitude) <= WebMercator.MAX_LATITUDE)) {
            records.fill(0, record + X, record + TIME)
            records[record + COLOR] = 0
            return
        }
        val sinLatitude = fastSin(latitude * DEGREES_TO_RADIANS)
        val x = A * DEGREES_TO_RADIANS * positions[2 * item]
        val y = A * 0.5 * ln((1 + sinLatitude) / (1 - sinLatitude))
        records[record + X] = WorldGrid.wrap(grid.toUnitsX(x))
        records[record + Y] = WorldGrid.wrap(grid.toUnitsY(y))
        records[record + COLOR] = motions[item * MOTION_SIZE + ITEM_COLOR]
        val speed = speed(item)
        if (speed == 0f) {
            records[record + VELOCITY_X] = 0
            records[record + VELOCITY_Y] = 0
            return
        }
        // Radii of WGS 84, as above, divided by the radius of the circle of latitude on the sphere.
        val w = 1.0 - E2 * sinLatitude * sinLatitude
        val across = 1 / sqrt(w)
        val perMetre = speed * grid.unitsPerMetre / sqrt(1.0 - sinLatitude * sinLatitude)
        val course = course(item) * DEGREES_TO_RADIANS
        records[record + VELOCITY_X] = (perMetre * fastSin(course) / across).toFloat().toRawBits()
        records[record + VELOCITY_Y] = (perMetre * fastCos(course) * w / (across * (1.0 - E2))).toFloat().toRawBits()
    }

    /** The same for the geographic projection, which the globe uses too. */
    private fun projectToDegrees(item: Int, grid: WorldGrid) {
        val record = item * RECORD_SIZE
        val latitude = positions[2 * item + 1]
        if (!(abs(latitude) <= 90.0)) {
            records.fill(0, record + X, record + TIME)
            records[record + COLOR] = 0
            return
        }
        val metres = Equirectangular.METRES_PER_DEGREE
        records[record + X] = WorldGrid.wrap(grid.toUnitsX(positions[2 * item] * metres))
        records[record + Y] = WorldGrid.wrap(grid.toUnitsY(latitude * metres))
        records[record + COLOR] = motions[item * MOTION_SIZE + ITEM_COLOR]
        val speed = speed(item)
        if (speed == 0f) {
            records[record + VELOCITY_X] = 0
            records[record + VELOCITY_Y] = 0
            return
        }
        // Radii of WGS 84, as above, divided by the radius of the equator.
        val sinLatitude = fastSin(latitude * DEGREES_TO_RADIANS)
        val w = 1.0 - E2 * sinLatitude * sinLatitude
        val across = 1 / sqrt(w)
        val parallelRadius = maxOf(across * sqrt(1.0 - sinLatitude * sinLatitude), 1 / A)
        val course = course(item) * DEGREES_TO_RADIANS
        val units = speed * grid.unitsPerMetre
        records[record + VELOCITY_X] = (units * fastSin(course) / parallelRadius).toFloat().toRawBits()
        records[record + VELOCITY_Y] = (units * fastCos(course) * w / (across * (1.0 - E2))).toFloat().toRawBits()
    }

    internal companion object {
        /** Position in grid units. */
        const val X = 0
        const val Y = 1

        /** Speed in grid units per second, as the bits of a float. */
        const val VELOCITY_X = 2
        const val VELOCITY_Y = 3

        /** Time of the position in milliseconds. */
        const val TIME = 4

        /** Red, green, blue and alpha bytes, red first in memory. Alpha 0 hides the item. */
        const val COLOR = 5

        /** Number of the icon, or 0 for an arrow. */
        const val ICON = 6
        const val RECORD_SIZE = 7

        /** An item without news stops after this time, so that lost items don't drift for ever. */
        const val MAX_PREDICTION_SECONDS = 10f

        /** How far ahead an item is drawn, for a position of [time]. */
        fun predictedSeconds(time: Int, nowMillis: Int): Float =
            ((nowMillis - time) * 0.001f).coerceIn(0f, MAX_PREDICTION_SECONDS)

        private const val COURSE = 0
        private const val SPEED = 1
        private const val ITEM_COLOR = 2
        private const val MOTION_SIZE = 3

        private const val BATCH_SIZE = 256
        private const val POINTS_PER_ITEM = 2
        private const val DEGREES_TO_RADIANS = PI / 180.0
        private const val A = 6378137.0
        private const val E2 = 0.0066943799901413165
    }
}
