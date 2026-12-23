package aob.gis.table

/**
 * Sorts item numbers by a key per item. It is a merge sort that keeps parts which are already in
 * order, so sorting a list again after its values changed a little is much faster than the first
 * time. Nothing is allocated once the buffer is large enough.
 */
internal class IndexSort {
    private var buffer = IntArray(0)

    /**
     * Sorts the first [count] of [items] by [keys]. NaN comes last either way, and equal keys go by
     * item. Each element of the result is a small part of the work.
     */
    fun sort(items: IntArray, count: Int, keys: DoubleArray, descending: Boolean): Iterator<Unit> = iterator {
        if (buffer.size < count) buffer = IntArray(items.size)
        for (start in 0 until count step PART) {
            sortRuns(items, start, minOf(start + PART, count), keys, descending)
            yield(Unit)
        }
        var width = RUN
        while (width < count) {
            // As many pairs of sorted parts as make up one part of the work, but at least one.
            val step = maxOf(PART, 2 * width)
            for (from in 0 until count step step) {
                mergePairs(items, from, minOf(from + step, count), width, keys, descending)
                yield(Unit)
            }
            width *= 2
        }
    }

    /** Insertion sort for short runs, which costs next to nothing if they are in order. */
    private fun sortRuns(items: IntArray, from: Int, to: Int, keys: DoubleArray, descending: Boolean) {
        for (start in from until to step RUN) {
            for (i in start + 1 until minOf(start + RUN, to)) {
                val item = items[i]
                var at = i
                while (at > start && isAfter(items[at - 1], item, keys, descending)) {
                    items[at] = items[at - 1]
                    at--
                }
                items[at] = item
            }
        }
    }

    private fun mergePairs(items: IntArray, from: Int, to: Int, width: Int, keys: DoubleArray, descending: Boolean) {
        for (left in from until to - width step 2 * width) {
            merge(items, left, left + width, minOf(left + 2 * width, to), keys, descending)
        }
    }

    private fun merge(items: IntArray, left: Int, middle: Int, right: Int, keys: DoubleArray, descending: Boolean) {
        if (!isAfter(items[middle - 1], items[middle], keys, descending)) return
        // The items at the start that are in place already don't need to move.
        var first = left
        while (!isAfter(items[first], items[middle], keys, descending)) first++
        val size = middle - first
        items.copyInto(buffer, 0, first, middle)
        var a = 0
        var b = middle
        var to = first
        while (a < size && b < right) {
            items[to++] = if (isAfter(buffer[a], items[b], keys, descending)) items[b++] else buffer[a++]
        }
        buffer.copyInto(items, to, a, size)
    }

    private fun isAfter(a: Int, b: Int, keys: DoubleArray, descending: Boolean): Boolean {
        val keyA = keys[a]
        val keyB = keys[b]
        if (keyA < keyB) return descending
        if (keyA > keyB) return !descending
        if (keyA == keyB) return a > b
        // At least one is NaN.
        val missingA = keyA.isNaN()
        return if (missingA == keyB.isNaN()) a > b else missingA
    }

    private companion object {
        const val RUN = 16

        /** A multiple of [RUN]. */
        const val PART = 4096
    }
}
