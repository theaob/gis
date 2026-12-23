package aob.gis.geometry

/**
 * Builds a [GeometryBatch] without creating an object per point.
 *
 * Call [beginGeometry], then [beginPart], then [beginRing] for each ring (points and line strings
 * have one), then [point] for each point. Each `begin` call closes the element before it.
 */
public class GeometryBuilder(expectedPoints: Int = 64) {
    private var coordinates = DoubleArray(maxOf(expectedPoints, 1) * 2)
    private var heights: DoubleArray? = null
    private var points = 0

    private val ringEnds = IntList()
    private val partEnds = IntList()
    private val geometryEnds = IntList()
    private var partTypes = ByteArray(16)
    private var types = ByteArray(16)

    // Index of the open element at each level. The ends lists hold only closed elements.
    private var rings = 0
    private var parts = 0
    private var geometries = 0

    public val pointCount: Int get() = points
    public val geometryCount: Int get() = geometries

    public fun beginGeometry(type: GeometryType) {
        closeGeometry()
        if (geometries == types.size) types = types.copyOf(types.size * 2)
        types[geometries++] = type.ordinal.toByte()
    }

    public fun beginPart(type: PartType) {
        check(geometries > 0) { "beginPart called before beginGeometry" }
        closePart()
        if (parts == partTypes.size) partTypes = partTypes.copyOf(partTypes.size * 2)
        partTypes[parts++] = type.ordinal.toByte()
    }

    public fun beginRing() {
        check(parts > partEnds.size) { "beginRing called before beginPart" }
        closeRing()
        rings++
    }

    public fun point(x: Double, y: Double) {
        check(rings > ringEnds.size) { "point called before beginRing" }
        if (points * 2 == coordinates.size) grow()
        coordinates[points * 2] = x
        coordinates[points * 2 + 1] = y
        points++
    }

    /** Adds a point with a height. A `NaN` height means that the point has none. */
    public fun point(x: Double, y: Double, height: Double) {
        point(x, y)
        if (height.isNaN()) return
        val array = heights ?: DoubleArray(coordinates.size / 2) { Double.NaN }.also { heights = it }
        array[points - 1] = height
    }

    /** Finishes the batch. The arrays are trimmed, so a finished batch holds no spare room. */
    public fun build(): GeometryBatch {
        closeGeometry()
        val batch = GeometryBatch(
            coordinates = coordinates.trimmed(points * 2),
            heights = heights?.trimmed(points),
            ringEnds = ringEnds.toArray(),
            partEnds = partEnds.toArray(),
            geometryEnds = geometryEnds.toArray(),
            partTypes = partTypes.copyOf(parts),
            types = types.copyOf(geometries),
        )
        // The batch may now own the arrays, so this builder starts again from nothing.
        coordinates = DoubleArray(2)
        heights = null
        points = 0
        rings = 0
        parts = 0
        geometries = 0
        ringEnds.clear()
        partEnds.clear()
        geometryEnds.clear()
        return batch
    }

    private fun closeRing() {
        if (ringEnds.size < rings) ringEnds.add(points)
    }

    private fun closePart() {
        closeRing()
        if (partEnds.size < parts) partEnds.add(rings)
    }

    private fun closeGeometry() {
        closePart()
        if (geometryEnds.size < geometries) geometryEnds.add(parts)
    }

    private fun grow() {
        val capacity = coordinates.size * 2
        coordinates = coordinates.copyOf(capacity)
        heights = heights?.let { old ->
            DoubleArray(capacity / 2) { if (it < old.size) old[it] else Double.NaN }
        }
    }

    private fun DoubleArray.trimmed(size: Int) = if (this.size == size) this else copyOf(size)
}

private class IntList {
    private var items = IntArray(16)
    var size = 0
        private set

    fun add(value: Int) {
        if (size == items.size) items = items.copyOf(size * 2)
        items[size++] = value
    }

    fun clear() {
        size = 0
    }

    fun toArray(): IntArray = items.copyOf(size)
}
