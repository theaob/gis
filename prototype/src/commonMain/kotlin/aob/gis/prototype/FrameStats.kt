package aob.gis.prototype

import kotlin.math.ceil

/** Collects frame times and answers with percentiles. */
class FrameStats {
    /** Time from the start of one frame to the start of the next. */
    val intervals = Samples()

    /** Time our own code took on the processor. The graphics card works on after that. */
    val work = Samples()

    fun clear() {
        intervals.clear()
        work.clear()
    }
}

class Samples {
    private var values = DoubleArray(1024)
    var size = 0
        private set

    fun add(value: Double) {
        if (size == values.size) values = values.copyOf(size * 2)
        values[size++] = value
    }

    fun clear() {
        size = 0
    }

    /** The smallest value that at least this share of all values does not exceed. */
    fun percentile(share: Double): Double {
        if (size == 0) return Double.NaN
        val sorted = values.copyOf(size).also { it.sort() }
        return sorted[(ceil(share * size).toInt() - 1).coerceIn(0, size - 1)]
    }

    val max: Double get() = percentile(1.0)
}
