package aob.gis.prototype

import aob.gis.map.MovingItems
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Stands in for a live feed. Every item gets [updatesPerSecond] new positions per second, in a
 * random order spread evenly over the time. The number of items and the rate can change at any time.
 */
class SimulatedFeed(private val items: MovingItems) {
    private val random = Random(2026)
    private var order = shuffledItems()
    private var courses = FloatArray(items.capacity)
    private var speeds = FloatArray(items.capacity)

    /** Time of the last position of each item. */
    private var times = DoubleArray(items.capacity)

    /** 0 is a ship, 1 a land unit and 2 an aircraft. */
    var kinds = ByteArray(items.capacity)
        private set

    /** Seconds since the last position of an item. */
    fun age(item: Int): Double = (lastAdvance - times[item]) / 1000

    /** Position in [SIDE_COLORS]: friend, hostile, neutral or unknown. */
    var sides = ByteArray(items.capacity)
        private set

    /** Updates sent so far. */
    var updates = 0L
        private set

    /** How often each item gets a new position. 0 stops the feed, as if the connection was lost. */
    var updatesPerSecond = 1.0
        set(value) {
            require(value >= 0) { "The rate can't be negative" }
            field = value
            lastUpdate = lastAdvance
        }

    private var turn = 0
    private var lastUpdate = 0.0
    private var lastAdvance = 0.0

    init {
        for (item in 0 until items.capacity) add(item)
    }

    /** Adds or removes items at the end. The others keep moving as they are. */
    fun resize(count: Int) {
        require(count > 0) { "The feed needs an item" }
        val before = items.capacity
        items.resize(count)
        courses = courses.copyOf(count)
        speeds = speeds.copyOf(count)
        times = times.copyOf(count)
        kinds = kinds.copyOf(count)
        sides = sides.copyOf(count)
        order = shuffledItems()
        turn = 0
        for (item in before until count) add(item)
    }

    private fun shuffledItems() = IntArray(items.capacity) { it }.also { it.shuffle(random) }

    private fun add(item: Int) {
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
        kinds[item] = random.nextInt(3).toByte()
        speeds[item] = when (kinds[item].toInt()) {
            0 -> 5f + random.nextFloat() * 7f
            1 -> 10f + random.nextFloat() * 20f
            else -> 180f + random.nextFloat() * 100f
        } * TIME_FACTOR
        sides[item] = random.nextInt(SIDE_COLORS.size).toByte()
        times[item] = lastAdvance
        items.setColor(item, SIDE_COLORS[sides[item].toInt()])
        items.update(item, longitude, latitude, courses[item], speeds[item], lastAdvance.toInt())
    }

    /** Sends every update that is due by [nowMillis]. */
    fun advance(nowMillis: Double) {
        lastAdvance = nowMillis
        if (updatesPerSecond == 0.0) return
        val round = 1000 / updatesPerSecond
        val step = round / items.capacity
        // After a long pause, such as a hidden browser tab, one update per item is enough. The same
        // goes for a rate that is faster than the frames.
        lastUpdate = maxOf(lastUpdate, nowMillis - round)
        while (lastUpdate + step <= nowMillis) {
            lastUpdate += step
            update(order[turn], lastUpdate)
            turn = (turn + 1) % items.capacity
            updates++
        }
    }

    private fun update(item: Int, timeMillis: Double) {
        // The map stops an item without news after ten seconds, so it goes on from there.
        val seconds = ((timeMillis - times[item]) / 1000).coerceIn(0.0, MAX_SECONDS)
        times[item] = maxOf(times[item], timeMillis)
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
        courses[item] += (random.nextFloat() - 0.5f) * 4f * sqrt(seconds).toFloat()
        items.update(item, longitude, latitude, courses[item], speeds[item], times[item].toInt())
    }

    companion object {
        /** Real speeds are too slow to see on a world map, so the simulation runs faster. */
        const val TIME_FACTOR = 20f
        private const val MAX_SECONDS = 10.0
        private const val METRES_PER_DEGREE = 111_195.0
        private const val MAX_LATITUDE = 89.5

        val SIDE_COLORS = intArrayOf(0x80E0FF, 0xFF8080, 0xAAFFAA, 0xFFFF80)
        private val HUBS = listOf(33.0 to 38.0, 5.0 to 50.0, -80.0 to 38.0, 125.0 to 33.0, 55.0 to 24.0)
    }
}
