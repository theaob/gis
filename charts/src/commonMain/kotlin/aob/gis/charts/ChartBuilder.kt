package aob.gis.charts

/** A reference to another record. What [usage], [role] and [mask] mean depends on the kind of file. */
internal class Link(val target: Long, val orientation: Int, val usage: Int, val role: Int = 0, val mask: Int = 0)

/**
 * What reading S-57 and S-101 has in common. Both keep the records as they are in the file, because an update
 * changes them one by one, and turn them into features at the end.
 */
internal abstract class ChartBuilder {
    protected var name: String = ""
    protected var edition: String = ""
    protected var update: Int = 0
    protected var issued: String = ""
    protected var scale: Int = 0
    protected var placeFactor: Double = 1e7
    protected var depthFactor: Double = 10.0
    protected var skipped: Int = 0

    /** Takes over what a file says about itself. Returns false for an update that the base file already has. */
    protected fun start(fileName: String, newEdition: String, number: Int, date: String, isUpdate: Boolean): Boolean {
        if (isUpdate) {
            // Edition 0 cancels the chart.
            if (newEdition == "0") throw ChartException("$name has been cancelled by its update $number")
            if (newEdition != edition) throw ChartException("Update $number of $name is for edition $newEdition, but the chart has edition $edition")
            if (number <= update) return false
            if (number != update + 1) throw ChartException("Update ${update + 1} of $name is missing")
        } else {
            name = fileName.substringBefore('.')
            edition = newEdition
        }
        update = number
        issued = date
        return true
    }

    protected fun notThere() = ChartException("An update of $name changes something that is not there")
    protected fun doesNotFit() = ChartException("An update of $name doesn't fit to the chart")

    // ---- Changes to lists

    /** What to do, the number of the first entry from 0, and how many entries. */
    protected fun readControl(reader: FieldReader) = intArrayOf(reader.byte(), reader.short() - 1, reader.short())

    protected fun change(links: MutableList<Link>, control: IntArray, new: List<Link>) {
        val (action, index, count) = control
        if (control === CHANGE_ALL) {
            links += new
            return
        }
        checkRange(links.size, action, index, count, new.size)
        if (action != INSERT) links.subList(index, index + count).clear()
        links.addAll(index, new)
    }

    /** Changes numbers of which [width] belong together. */
    protected fun change(old: IntArray, control: IntArray, new: IntArray, width: Int): IntArray {
        // Long lines can have more than one field.
        if (control === CHANGE_ALL) return old + new
        val (action, index, count) = control
        checkRange(old.size / width, action, index, count, new.size / width)
        val from = index * width
        val to = if (action == INSERT) from else from + count * width
        return old.copyOfRange(0, from) + new + old.copyOfRange(to, old.size)
    }

    private fun checkRange(size: Int, action: Int, index: Int, count: Int, given: Int) {
        val end = if (action == INSERT) index else index + count
        val fits = index in 0..size && end in 0..size && (action == DELETE || given == count)
        if (!fits) throw doesNotFit()
    }

    // ---- Features

    private val edgeNumbers = HashMap<Long, Int>()
    protected val edges = ArrayList<DoubleArray>()

    /** The points of an edge from its first node to its last, or null if it is not whole. */
    protected abstract fun findEdge(key: Long): DoubleArray?

    /** The number of an edge in [edges], or null if it is not whole. */
    protected fun edge(key: Long): Int? = edgeNumbers[key] ?: findEdge(key)?.let {
        edges += it
        edgeNumbers[key] = edges.size - 1
        edges.size - 1
    }

    /** The edges of a line. */
    protected fun line(type: String, attributes: Map<String, String>, parts: List<ChartEdge>): ChartFeature? {
        val lines = ChartEdge.join(parts, edges)
        return if (parts.isEmpty()) null
        else ChartFeature(type, attributes, ChartGeometry.LINE, lines = lines, edges = IntArray(parts.size) { parts[it].number })
    }

    /** The edges of an area, with those of its holes. */
    protected fun area(type: String, attributes: Map<String, String>, parts: List<ChartEdge>): ChartFeature? {
        val (holes, outline) = parts.partition { it.isHole }
        val outer = ChartEdge.rings(outline, edges)
        return if (outer.isEmpty()) null
        else ChartFeature(
            type, attributes, ChartGeometry.AREA, lines = ChartEdge.join(parts, edges), rings = outer + ChartEdge.rings(holes, edges),
            edges = IntArray(parts.size) { parts[it].number },
        )
    }

    /** Soundings from latitude, longitude and depth. */
    protected fun soundings(type: String, attributes: Map<String, String>, places: List<IntArray>): ChartFeature {
        val count = places.sumOf { it.size / 3 }
        val points = DoubleArray(2 * count)
        val depths = DoubleArray(count)
        var at = 0
        for (part in places) for (i in 0 until part.size / 3) {
            points[2 * at] = part[3 * i + 1] / placeFactor
            points[2 * at + 1] = part[3 * i] / placeFactor
            depths[at++] = part[3 * i + 2] / depthFactor
        }
        return ChartFeature(type, attributes, ChartGeometry.SOUNDINGS, points, depths)
    }

    /** Turns latitude and longitude into longitude and latitude. */
    protected fun toDegrees(places: IntArray) = DoubleArray(places.size / 2 * 2) { places[it xor 1] / placeFactor }

    protected fun key(kind: Int, id: Int): Long = (kind.toLong() shl 32) or (id.toLong() and 0xFFFFFFFFL)

    protected fun cell(features: List<ChartFeature>) = ChartCell(name, edition, update, issued, scale, features, skipped, edges)

    companion object {
        /** Stands for all entries, in a record that is new. */
        val CHANGE_ALL = intArrayOf(0, 0, 0)
        const val INSERT = 1
        const val DELETE = 2
        const val MODIFY = 3
        const val REVERSE = 2
        const val INTERIOR = 2
    }
}
