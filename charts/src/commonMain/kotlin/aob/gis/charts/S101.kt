package aob.gis.charts

/** Reads electronic navigational charts in the format S-101, the one of S-100 that follows S-57. */
public object S101 {
    /**
     * Reads a cell. Its features get the short names of S-57, so that both kinds of charts can be used in the same way.
     * What S-57 doesn't know keeps its name from S-101, such as `MooringArea`.
     *
     * @param base the file that ends with `.000`.
     * @param updates the files that end with `.001`, `.002` and so on, in this order. Those from before the base file are left out.
     * @throws ChartException if a file can't be read, or if an update is missing.
     */
    public fun read(base: ByteArray, updates: List<ByteArray> = emptyList()): ChartCell {
        val builder = S101Builder()
        builder.read(base, isUpdate = false)
        for (update in updates) builder.read(update, isUpdate = true)
        return builder.build()
    }

    /** True if the first record of a file describes the fields of S-101. */
    internal fun isFormatOf(file: ByteArray): Boolean = FEATURE_CODES in Iso8211(file).open()

    internal const val FEATURE_CODES = "FTCS"
}

/** A point, a set of soundings, a curve, a curve of curves, a surface or a feature. */
private class Record(val type: String) {
    val attributes = ArrayList<ChartAttribute>()
    val links = ArrayList<Link>()

    /** What of its outline is not drawn. */
    val hidden = HashSet<Long>()

    /** Latitude, longitude and, if [hasDepths], depth, as the whole numbers in the file. */
    var places = IntArray(0)
    var hasDepths = false
}

/** An attribute of S-101, which can have others in it. [index] counts those of the same name from 1. */
internal class ChartAttribute(val name: String, var index: Int, var value: String) {
    val parts = ArrayList<ChartAttribute>()
}

private class S101Builder : ChartBuilder() {
    private val records = LinkedHashMap<Long, Record>()
    private var typeNames = emptyMap<Int, String>()
    private var attributeNames = emptyMap<Int, String>()

    fun read(bytes: ByteArray, isUpdate: Boolean) {
        val file = Iso8211(bytes)
        val tags = file.open()
        // An update only describes the fields that it uses.
        if ("DSID" !in tags || !isUpdate && S101.FEATURE_CODES !in tags) throw notThis()
        val header = file.next()?.takeIf { it.firstOrNull()?.tag == "DSID" } ?: throw notThis()
        if (!readHeader(bytes, header, isUpdate)) return
        while (true) {
            val record = file.next() ?: break
            when (record.firstOrNull()?.tag) {
                "PRID", "MRID", "CRID", "CCID", "SRID", "FRID" -> readRecord(bytes, record)
            }
        }
    }

    private fun notThis() = ChartException("This file is not an S-101 chart")

    /** Returns false for an update that the base file already has. */
    private fun readHeader(bytes: ByteArray, record: List<Field>, isUpdate: Boolean): Boolean {
        val reader = FieldReader(bytes, record[0])
        reader.skip(5)
        if (!reader.text().startsWith("S-100")) throw notThis()
        repeat(4) { reader.text() }
        val fileName = reader.text()
        reader.text()
        val date = reader.text(8)
        repeat(2) { reader.text() }
        // Such as 3.1 for the first update of the third edition.
        val (newEdition, number) = reader.text().trim().split('.') + ""
        if (!start(fileName, newEdition, number.toIntOrNull() ?: (update + 1), date, isUpdate)) return false
        for (field in record) when (field.tag) {
            // Each file has its own numbers for the names.
            S101.FEATURE_CODES -> typeNames = readNames(FieldReader(bytes, field))
            "ATCS" -> attributeNames = readNames(FieldReader(bytes, field))
            "DSSI" -> {
                val structure = FieldReader(bytes, field)
                val isMoved = (0 until 3).any { structure.double() != 0.0 }
                placeFactor = structure.int().toDouble()
                val other = structure.int().toDouble()
                depthFactor = structure.int().toDouble()
                if (isMoved || placeFactor != other || placeFactor <= 0 || depthFactor <= 0) throw ChartException("The numbers in $name can't be read")
            }
        }
        return true
    }

    private fun readNames(reader: FieldReader): Map<Int, String> {
        val names = HashMap<Int, String>()
        while (reader.hasMore) {
            val name = reader.text(FieldReader.Encoding.UTF8)
            names[reader.short()] = name
        }
        return names
    }

    private fun readRecord(bytes: ByteArray, fields: List<Field>) {
        val reader = FieldReader(bytes, fields[0])
        val key = key(reader.byte(), reader.int())
        val type = if (fields[0].tag == "FRID") reader.short().let { typeNames[it] ?: it.toString() } else fields[0].tag
        reader.skip(2)
        val action = reader.byte()
        if (action == DELETE) {
            records.remove(key)
            return
        }
        val isNew = action != MODIFY
        val record = if (isNew) Record(type).also { records[key] = it } else records[key] ?: throw notThere()
        var control = CHANGE_ALL
        for (field in fields) {
            val part = FieldReader(bytes, field)
            when (field.tag) {
                "ATTR" -> readAttributes(part, record.attributes, isNew)
                "SPAS" -> while (part.hasMore) {
                    val link = Link(key(part.byte(), part.int()), part.byte(), 0)
                    // The scales between which it is used. The attributes tell the same.
                    part.skip(8)
                    change(record.links, link, part.byte())
                }
                "RIAS" -> while (part.hasMore) change(record.links, Link(key(part.byte(), part.int()), part.byte(), part.byte()), part.byte())
                "CUCO" -> {
                    val links = ArrayList<Link>()
                    while (part.hasMore) links += Link(key(part.byte(), part.int()), part.byte(), 0)
                    change(record.links, control, links)
                }
                "MASK" -> while (part.hasMore) {
                    val target = key(part.byte(), part.int())
                    part.skip(1)
                    if (part.byte() == DELETE) record.hidden -= target else record.hidden += target
                }
                "COCC", "CCOC" -> {
                    control = readControl(part)
                    if (control[0] == DELETE) {
                        if (field.tag == "CCOC") change(record.links, control, emptyList())
                        else record.places = change(record.places, control, IntArray(0), if (record.hasDepths) 3 else 2)
                    }
                }
                "C2IT", "C3IT", "C2IL", "C3IL" -> {
                    record.hasDepths = field.tag[1] == '3'
                    // The number of the vertical reference.
                    if (record.hasDepths) part.skip(1)
                    val places = IntArray((field.end - field.start) / 4) { part.int() }
                    record.places = if (field.tag[3] == 'T') places else change(record.places, control, places, if (record.hasDepths) 3 else 2)
                }
            }
        }
    }

    private fun change(links: MutableList<Link>, link: Link, action: Int) {
        if (action != DELETE) links += link
        else if (!links.remove(links.firstOrNull { it.target == link.target })) throw doesNotFit()
    }

    /** Each row names the row that it is a part of, or 0. */
    private fun readAttributes(reader: FieldReader, all: MutableList<ChartAttribute>, isNew: Boolean) {
        val rows = ArrayList<ChartAttribute?>()
        while (reader.hasMore) {
            val code = reader.short()
            val name = attributeNames[code] ?: code.toString()
            val index = reader.short()
            val parent = reader.short()
            val action = reader.byte()
            val value = reader.text(FieldReader.Encoding.UTF8)
            val siblings = if (parent == 0) all else rows.getOrNull(parent - 1)?.parts ?: throw doesNotFit()
            val place = siblings.indexOfFirst { it.name == name && it.index >= index }
            if (isNew || action == INSERT) {
                if (!isNew) for (other in siblings) if (other.name == name && other.index >= index) other.index++
                val added = ChartAttribute(name, index, value)
                siblings.add(if (place < 0) siblings.size else place, added)
                rows += added
            } else {
                val changed = siblings.getOrNull(place)?.takeIf { it.index == index } ?: throw notThere()
                if (action == DELETE) siblings.removeAt(place) else changed.value = value
                rows += changed.takeIf { action != DELETE }
            }
        }
    }

    // ---- From records to features

    fun build(): ChartCell {
        val features = ArrayList<ChartFeature>()
        for ((key, record) in records) {
            if ((key shr 32).toInt() != FEATURE || record.type in S101Names.UNUSED) continue
            val shape = shape(record)
            if (shape == null) {
                skipped++
                continue
            }
            for ((type, attributes) in S101Names.translate(record.type, record.attributes, shape.geometry)) {
                features += shape.with(type, attributes)
                if (type == "M_COVR") {
                    val coverScale = (attributes["optimumDisplayScale"] ?: attributes["maximumDisplayScale"])?.toIntOrNull() ?: 0
                    if (scale == 0 || coverScale in 1 until scale) scale = coverScale
                }
            }
        }
        return cell(features)
    }

    /** A feature that only has a place yet, or null if a part of it is missing. */
    private fun shape(feature: Record): ChartFeature? {
        val links = feature.links
        val first = links.firstOrNull() ?: return ChartFeature("", emptyMap(), ChartGeometry.NONE)
        return when ((first.target shr 32).toInt()) {
            POINT, SOUNDINGS -> {
                val places = links.map { records[it.target] ?: return null }
                if (feature.type == "Sounding") return soundings("", emptyMap(), places.filter { it.hasDepths }.map { it.places })
                val points = places.map { toDegrees(it.places.copyOf(2)) }.reduce { a, b -> a + b }
                ChartFeature("", emptyMap(), ChartGeometry.POINT, points)
            }
            SURFACE -> {
                val parts = ArrayList<ChartEdge>()
                for (link in links) for (ring in records[link.target]?.links ?: return null) {
                    if (!addEdges(ring, feature.hidden, false, false, ring.usage == INTERIOR, 0, parts)) return null
                }
                area("", emptyMap(), parts)
            }
            else -> {
                val parts = ArrayList<ChartEdge>()
                for (link in links) if (!addEdges(link, feature.hidden, false, false, false, 0, parts)) return null
                line("", emptyMap(), parts)
            }
        }
    }

    /** Adds a curve, or those that it is made of. Returns false if one is missing. */
    private fun addEdges(link: Link, hidden: Set<Long>, isReversed: Boolean, isHidden: Boolean, isHole: Boolean, depth: Int, to: MutableList<ChartEdge>): Boolean {
        val turned = isReversed != (link.orientation == REVERSE)
        val unseen = isHidden || link.target in hidden
        if ((link.target shr 32).toInt() == CURVE) {
            to += ChartEdge(edge(link.target) ?: return false, turned, unseen, isHole)
            return true
        }
        // A damaged file can have a curve that is made of itself.
        val parts = records[link.target]?.links?.takeIf { depth < 8 } ?: return false
        return (if (turned) parts.asReversed() else parts).all { addEdges(it, hidden, turned, unseen, isHole, depth + 1, to) }
    }

    /** Curves have their first and last point themselves. */
    override fun findEdge(key: Long): DoubleArray? = records[key]?.places?.takeIf { it.size >= 4 }?.let(::toDegrees)

    private companion object {
        const val FEATURE = 100
        const val POINT = 110
        const val SOUNDINGS = 115
        const val CURVE = 120
        const val SURFACE = 130
    }
}
