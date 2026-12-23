package aob.gis.prototype

import aob.gis.map.MovingItems
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/**
 * Stands in for a live feed: every item gets a new position once per second, in a random order
 * spread evenly over the second.
 */
class SimulatedFeed(private val items: MovingItems) {
    private val random = Random(2026)
    private val order = IntArray(items.capacity) { it }.also { it.shuffle(random) }
    private val courses = FloatArray(items.capacity)
    private val speeds = FloatArray(items.capacity)

    /** Updates sent so far. */
    var updates = 0L
        private set

    init {
        for (item in 0 until items.capacity) {
            val hub = if (random.nextInt(10) < 4) HUBS[random.nextInt(HUBS.size)] else null
            val longitude: Double
            val latitude: Double
            if (hub == null) {
                // Even over the globe, which needs fewer items near the poles.
                longitude = random.nextDouble(-180.0, 180.0)
                latitude = asin(random.nextDouble(-1.0, 1.0)) * 180.0 / PI
            } else {
                longitude = hub.first + (random.nextDouble() + random.nextDouble() - 1) * 25
                latitude = hub.second + (random.nextDouble() + random.nextDouble() - 1) * 15
            }
            courses[item] = random.nextFloat() * 360f
            speeds[item] = when (random.nextInt(3)) {
                0 -> 5f + random.nextFloat() * 7f
                1 -> 10f + random.nextFloat() * 20f
                else -> 180f + random.nextFloat() * 100f
            } * TIME_FACTOR
            items.setColor(item, COLORS[random.nextInt(COLORS.size)])
            items.update(item, longitude, latitude, courses[item], speeds[item], 0)
        }
    }

    /** Sends every update that is due by [nowMillis]. */
    fun advance(nowMillis: Double) {
        val due = (nowMillis * items.capacity / UPDATE_INTERVAL_MILLIS).toLong()
        // After a long pause, such as a hidden browser tab, one update per item is enough.
        if (due - updates > items.capacity) updates = due - items.capacity
        while (updates < due) {
            val turn = (updates % items.capacity).toInt()
            update(order[turn], (updates * UPDATE_INTERVAL_MILLIS / items.capacity).toInt())
            updates++
        }
    }

    private fun update(item: Int, timeMillis: Int) {
        val seconds = UPDATE_INTERVAL_MILLIS / 1000
        val course = courses[item] * PI / 180
        val distance = speeds[item] * seconds / METRES_PER_DEGREE
        var latitude = items.latitude(item) + distance * cos(course)
        var longitude = items.longitude(item) + distance * sin(course) / cos(items.latitude(item) * PI / 180)
        // Turn back shortly before a pole, where longitude stops making sense.
        if (latitude > MAX_LATITUDE || latitude < -MAX_LATITUDE) {
            latitude = latitude.coerceIn(-MAX_LATITUDE, MAX_LATITUDE)
            courses[item] = 180f - courses[item]
        }
        if (longitude > 180) longitude -= 360 else if (longitude < -180) longitude += 360
        courses[item] += (random.nextFloat() - 0.5f) * 4f
        items.update(item, longitude, latitude, courses[item], speeds[item], timeMillis)
    }

    companion object {
        /** Real speeds are too slow to see on a world map, so the simulation runs faster. */
        const val TIME_FACTOR = 20f
        const val UPDATE_INTERVAL_MILLIS = 1000.0
        private const val METRES_PER_DEGREE = 111_195.0
        private const val MAX_LATITUDE = 89.5

        private val COLORS = intArrayOf(0x80E0FF, 0xFF8080, 0xAAFFAA, 0xFFFF80)
        private val HUBS = listOf(33.0 to 38.0, 5.0 to 50.0, -80.0 to 38.0, 125.0 to 33.0, 55.0 to 24.0)
    }
}
