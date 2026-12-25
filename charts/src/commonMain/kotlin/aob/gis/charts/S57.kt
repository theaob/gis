package aob.gis.charts

/** Reads electronic navigational charts in the format S-57, edition 3. */
public object S57 {
    /**
     * Reads a cell.
     *
     * @param base the file that ends with `.000`.
     * @param updates the files that end with `.001`, `.002` and so on, in this order. Those from before the base file are left out.
     * @throws ChartException if a file can't be read, or if an update is missing.
     */
    public fun read(base: ByteArray, updates: List<ByteArray> = emptyList()): ChartCell {
        val builder = S57Builder()
        builder.read(base, isUpdate = false)
        for (update in updates) builder.read(update, isUpdate = true)
        return builder.build()
    }
}

/** A reference from a feature to a place, or from an edge to its nodes. */
private class Link(val target: Long, val orientation: Int, val usage: Int, val role: Int, val mask: Int)

private class Spatial(val kind: Int) {
    val links = ArrayList<Link>()

    /** Latitude, longitude and, for soundings, depth, as the whole numbers in the file. */
    var places = IntArray(0)
    var hasDepths = false
}

private class Feature(val geometry: Int, val type: Int) {
    val attributes = LinkedHashMap<Int, String>()
    val links = ArrayList<Link>()
}

/** Keeps the records as they are in the file, because an update changes them one by one. */
private class S57Builder {
    private val spatials = LinkedHashMap<Long, Spatial>()
    private val features = LinkedHashMap<Int, Feature>()
    private var name = ""
    private var edition = ""
    private var update = 0
    private var issued = ""
    private var scale = 0
    private var placeFactor = 1e7
    private var depthFactor = 10.0
    private var nationalEncoding = FieldReader.Encoding.LATIN

    fun read(bytes: ByteArray, isUpdate: Boolean) {
        val file = Iso8211(bytes)
        if ("DSID" !in file.open()) throw ChartException("This file is not a nautical chart")
        while (true) {
            val record = file.next() ?: break
            // Every record starts with its number, and then a field that tells what it is.
            val main = record.firstOrNull { it.tag != "0001" } ?: continue
            when (main.tag) {
                "DSID" -> if (!readHeader(bytes, record, isUpdate)) return
                "DSPM" -> readParameters(bytes, main)
                "FRID" -> readFeature(bytes, record)
                "VRID" -> readSpatial(bytes, record)
            }
        }
    }

    /** Returns false for an update that the base file already has. */
    private fun readHeader(bytes: ByteArray, record: List<Field>, isUpdate: Boolean): Boolean {
        val reader = FieldReader(bytes, record.first { it.tag == "DSID" })
        reader.skip(7)
        val fileName = reader.text()
        val newEdition = reader.text().trim()
        val number = reader.text().trim().toIntOrNull() ?: 0
        reader.skip(8)
        val date = reader.text(8)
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
        record.firstOrNull { it.tag == "DSSI" }?.let {
            val structure = FieldReader(bytes, it)
            structure.skip(2)
            nationalEncoding = if (structure.byte() == 2) FieldReader.Encoding.UTF16 else FieldReader.Encoding.LATIN
        }
        return true
    }

    private fun readParameters(bytes: ByteArray, field: Field) {
        val reader = FieldReader(bytes, field)
        reader.skip(8)
        scale = reader.int()
        reader.skip(3)
        if (reader.byte() != 1) throw ChartException("$name is not in degrees, which can't be read")
        placeFactor = reader.int().toDouble()
        depthFactor = reader.int().toDouble()
        if (placeFactor <= 0 || depthFactor <= 0) throw ChartException("$name has no scale for its numbers")
    }

    private fun readFeature(bytes: ByteArray, record: List<Field>) {
        val reader = FieldReader(bytes, record.first { it.tag == "FRID" })
        reader.skip(1)
        val id = reader.int()
        val geometry = reader.byte()
        reader.skip(1)
        val type = reader.short()
        reader.skip(2)
        val feature = when (reader.byte()) {
            DELETE -> {
                features.remove(id)
                return
            }
            MODIFY -> features[id] ?: throw ChartException("An update of $name changes something that is not there")
            else -> Feature(geometry, type).also { features[id] = it }
        }
        var control = CHANGE_ALL
        for (field in record) when (field.tag) {
            "ATTF" -> readAttributes(FieldReader(bytes, field), feature, FieldReader.Encoding.LATIN)
            "NATF" -> readAttributes(FieldReader(bytes, field), feature, nationalEncoding)
            "FSPC" -> {
                control = readControl(FieldReader(bytes, field))
                if (control[0] == DELETE) change(feature.links, control, emptyList())
            }
            "FSPT" -> {
                val links = readLinks(FieldReader(bytes, field), hasRole = false)
                change(feature.links, control, links)
            }
        }
    }

    private fun readAttributes(reader: FieldReader, feature: Feature, encoding: FieldReader.Encoding) {
        while (reader.hasMore) {
            val code = reader.short()
            val value = reader.text(encoding)
            if (value == DELETED) feature.attributes.remove(code) else feature.attributes[code] = value
        }
    }

    private fun readSpatial(bytes: ByteArray, record: List<Field>) {
        val reader = FieldReader(bytes, record.first { it.tag == "VRID" })
        val kind = reader.byte()
        val key = key(kind, reader.int())
        reader.skip(2)
        val spatial = when (reader.byte()) {
            DELETE -> {
                spatials.remove(key)
                return
            }
            MODIFY -> spatials[key] ?: throw ChartException("An update of $name changes something that is not there")
            else -> Spatial(kind).also { spatials[key] = it }
        }
        var linkControl = CHANGE_ALL
        var placeControl = CHANGE_ALL
        for (field in record) when (field.tag) {
            "VRPC" -> {
                linkControl = readControl(FieldReader(bytes, field))
                if (linkControl[0] == DELETE) change(spatial.links, linkControl, emptyList())
            }
            "VRPT" -> change(spatial.links, linkControl, readLinks(FieldReader(bytes, field), hasRole = true))
            "SGCC" -> {
                placeControl = readControl(FieldReader(bytes, field))
                if (placeControl[0] == DELETE) changePlaces(spatial, placeControl, IntArray(0))
            }
            "SG2D", "SG3D" -> {
                spatial.hasDepths = field.tag == "SG3D"
                val places = FieldReader(bytes, field)
                changePlaces(spatial, placeControl, IntArray((field.end - field.start) / 4) { places.int() })
            }
        }
    }

    /** What to do, the number of the first entry from 0, and how many entries. */
    private fun readControl(reader: FieldReader) = intArrayOf(reader.byte(), reader.short() - 1, reader.short())

    private fun readLinks(reader: FieldReader, hasRole: Boolean): List<Link> {
        val links = ArrayList<Link>()
        while (reader.hasMore) {
            val target = key(reader.byte(), reader.int())
            val orientation = reader.byte()
            val usage = reader.byte()
            links += Link(target, orientation, usage, if (hasRole) reader.byte() else 0, reader.byte())
        }
        return links
    }

    private fun change(links: MutableList<Link>, control: IntArray, new: List<Link>) {
        val (action, index, count) = control
        if (control === CHANGE_ALL) {
            links += new
            return
        }
        checkRange(links.size, action, index, count, new.size)
        if (action != INSERT) links.subList(index, index + count).clear()
        links.addAll(index, new)
    }

    private fun changePlaces(spatial: Spatial, control: IntArray, new: IntArray) {
        val size = if (spatial.hasDepths) 3 else 2
        val old = spatial.places
        if (control === CHANGE_ALL) {
            // Long lines can have more than one field.
            spatial.places = old + new
            return
        }
        val (action, index, count) = control
        checkRange(old.size / size, action, index, count, new.size / size)
        val from = index * size
        val to = if (action == INSERT) from else from + count * size
        spatial.places = old.copyOfRange(0, from) + new + old.copyOfRange(to, old.size)
    }

    private fun checkRange(size: Int, action: Int, index: Int, count: Int, given: Int) {
        val end = if (action == INSERT) index else index + count
        val fits = index in 0..size && end in 0..size && (action == DELETE || given == count)
        if (!fits) throw ChartException("An update of $name doesn't fit to the chart")
    }

    // ---- From records to features

    private val edgeNumbers = HashMap<Long, Int>()
    private val edges = ArrayList<DoubleArray>()

    fun build(): ChartCell {
        var skipped = 0
        val result = ArrayList<ChartFeature>(features.size)
        for (feature in features.values) {
            val built = build(feature)
            if (built != null) result += built else skipped++
        }
        return ChartCell(name, edition, update, issued, scale, result, skipped, edges)
    }

    private fun build(feature: Feature): ChartFeature? {
        val type = ChartNames.typesByCode[feature.type] ?: feature.type.toString()
        val attributes = feature.attributes.entries.associate { (code, value) -> (ChartNames.attributesByCode[code] ?: code.toString()) to value }
        return when (feature.geometry) {
            POINT -> {
                val spatial = feature.links.map { spatials[it.target] ?: return null }.ifEmpty { return null }
                if (spatial.any { it.hasDepths }) {
                    val places = spatial.filter { it.hasDepths }.map { it.places }
                    val count = places.sumOf { it.size / 3 }
                    val points = DoubleArray(2 * count)
                    val depths = DoubleArray(count)
                    var at = 0
                    for (part in places) for (i in 0 until part.size / 3) {
                        points[2 * at] = part[3 * i + 1] / placeFactor
                        points[2 * at + 1] = part[3 * i] / placeFactor
                        depths[at++] = part[3 * i + 2] / depthFactor
                    }
                    ChartFeature(type, attributes, ChartGeometry.SOUNDINGS, points, depths)
                } else {
                    val places = spatial.map { toDegrees(it.places) }.reduce { a, b -> a + b }
                    if (places.isEmpty()) null else ChartFeature(type, attributes, ChartGeometry.POINT, places)
                }
            }
            LINE -> {
                val parts = feature.links.map { ChartEdge(edge(it.target) ?: return null, it.orientation == REVERSE, it.mask == MASKED) }
                val lines = ChartEdge.join(parts, edges)
                if (lines.isEmpty() && parts.isEmpty()) null
                else ChartFeature(type, attributes, ChartGeometry.LINE, lines = lines, edges = IntArray(parts.size) { parts[it].number })
            }
            AREA -> {
                val isOuter = feature.links.map { it.usage != INTERIOR }
                val parts = feature.links.map {
                    ChartEdge(edge(it.target) ?: return null, it.orientation == REVERSE, it.mask == MASKED || it.usage == TRUNCATED)
                }
                val outer = ChartEdge.rings(parts.filterIndexed { i, _ -> isOuter[i] }, edges)
                val holes = ChartEdge.rings(parts.filterIndexed { i, _ -> !isOuter[i] }, edges)
                if (outer.isEmpty()) null
                else ChartFeature(
                    type, attributes, ChartGeometry.AREA, lines = ChartEdge.join(parts, edges), rings = outer + holes,
                    edges = IntArray(parts.size) { parts[it].number },
                )
            }
            else -> ChartFeature(type, attributes, ChartGeometry.NONE)
        }
    }

    /** The number of an edge in [edges], or null if it is not whole. */
    private fun edge(key: Long): Int? = edgeNumbers[key] ?: findEdge(key)?.let {
        edges += it
        edgeNumbers[key] = edges.size - 1
        edges.size - 1
    }

    private fun findEdge(key: Long): DoubleArray? {
        val spatial = spatials[key]?.takeIf { it.kind == EDGE } ?: return null
        val start = spatial.links.firstOrNull { it.role == START } ?: return null
        val end = spatial.links.firstOrNull { it.role == END } ?: return null
        val first = spatials[start.target]?.places ?: return null
        val last = spatials[end.target]?.places ?: return null
        if (first.size < 2 || last.size < 2) return null
        return toDegrees(first.copyOf(2) + spatial.places + last.copyOf(2))
    }

    /** Turns latitude and longitude into longitude and latitude. */
    private fun toDegrees(places: IntArray) = DoubleArray(places.size / 2 * 2) { places[it xor 1] / placeFactor }

    private fun key(kind: Int, id: Int): Long = (kind.toLong() shl 32) or (id.toLong() and 0xFFFFFFFFL)

    private companion object {
        /** Stands for all entries, in a record that is new. */
        val CHANGE_ALL = intArrayOf(0, 0, 0)
        const val INSERT = 1
        const val DELETE = 2
        const val MODIFY = 3

        /** An update deletes an attribute with this value. */
        const val DELETED = "\u007F"
        const val EDGE = 130
        const val POINT = 1
        const val LINE = 2
        const val AREA = 3
        const val REVERSE = 2
        const val INTERIOR = 2
        const val TRUNCATED = 3
        const val MASKED = 1
        const val START = 1
        const val END = 2
    }
}
