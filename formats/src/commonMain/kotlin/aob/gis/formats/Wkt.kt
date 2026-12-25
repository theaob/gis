package aob.gis.formats

import aob.gis.geometry.GeometryBatch
import aob.gis.geometry.GeometryBuilder
import aob.gis.geometry.GeometryType
import aob.gis.geometry.PartType
import aob.gis.text.toNumberOrNull

/**
 * Reads and writes well-known text (WKT).
 *
 * Reads `Z`, `M` and `ZM` coordinates and the PostGIS `SRID=...;` prefix. Measure (M) values and
 * the coordinate system number are read past and dropped.
 */
public object Wkt {
    /** @throws FormatException if [text] is not one valid geometry. */
    public fun read(text: String): GeometryBatch = GeometryBuilder().also { read(text, it) }.build()

    /** Reads one geometry from [text] and adds it to [builder]. */
    public fun read(text: String, builder: GeometryBuilder): Unit = WktReader(text, builder).read()

    /** Writes one geometry. */
    public fun write(batch: GeometryBatch, geometry: Int): String = WktWriter(batch, geometry).write(geometry)

    internal val TYPE_NAMES: Map<GeometryType, String> = mapOf(
        GeometryType.POINT to "POINT",
        GeometryType.LINE_STRING to "LINESTRING",
        GeometryType.POLYGON to "POLYGON",
        GeometryType.MULTI_POINT to "MULTIPOINT",
        GeometryType.MULTI_LINE_STRING to "MULTILINESTRING",
        GeometryType.MULTI_POLYGON to "MULTIPOLYGON",
        GeometryType.GEOMETRY_COLLECTION to "GEOMETRYCOLLECTION",
    )
}

private class WktReader(private val text: String, private val builder: GeometryBuilder) {
    private var position = 0
    private var hasMeasureOnly = false

    fun read() {
        if (text.trimStart().startsWith("SRID=", ignoreCase = true)) {
            position = text.indexOf(';') + 1
            if (position == 0) fail("expected ';' after the SRID")
        }
        val type = readType()
        builder.beginGeometry(type)
        readBody(type, 0)
        if (peek() != END) fail("unexpected text after the geometry")
    }

    private fun readType(): GeometryType {
        var word = readWord().uppercase()
        var dimensions = ""
        if (word !in TYPES) {
            // PostGIS and others also write the dimensions without a space, as in POINTZ.
            dimensions = listOf("ZM", "Z", "M").firstOrNull { word.endsWith(it) && word.removeSuffix(it) in TYPES } ?: ""
            word = word.removeSuffix(dimensions)
        }
        val type = TYPES[word] ?: fail("unknown geometry type \"$word\"")
        if (dimensions.isEmpty() && peek().isLetter()) {
            val start = position
            val next = readWord().uppercase()
            if (next == "Z" || next == "M" || next == "ZM") dimensions = next else position = start
        }
        hasMeasureOnly = dimensions == "M"
        return type
    }

    private fun readBody(type: GeometryType, depth: Int) {
        if (depth > JsonReader.MAX_DEPTH) fail("nested too deeply")
        if (readEmpty()) return
        when (type) {
            GeometryType.POINT -> readPointPart()
            GeometryType.LINE_STRING -> readLinePart()
            GeometryType.POLYGON -> readPolygonPart()
            // Both MULTIPOINT (1 2, 3 4) and MULTIPOINT ((1 2), (3 4)) are in use.
            GeometryType.MULTI_POINT -> readList {
                if (!readEmpty()) {
                    if (peek() == '(') {
                        readPointPart()
                    } else {
                        builder.beginPart(PartType.POINT)
                        builder.beginRing()
                        readPoint()
                    }
                }
            }
            GeometryType.MULTI_LINE_STRING -> readList { if (!readEmpty()) readLinePart() }
            GeometryType.MULTI_POLYGON -> readList { if (!readEmpty()) readPolygonPart() }
            else -> readList { readBody(readType(), depth + 1) }
        }
    }

    private fun readPointPart() {
        builder.beginPart(PartType.POINT)
        builder.beginRing()
        expect('(')
        readPoint()
        expect(')')
    }

    private fun readLinePart() {
        builder.beginPart(PartType.LINE_STRING)
        builder.beginRing()
        readList { readPoint() }
    }

    private fun readPolygonPart() {
        builder.beginPart(PartType.POLYGON)
        readList {
            builder.beginRing()
            if (!readEmpty()) readList { readPoint() }
        }
    }

    private fun readPoint() {
        val x = readNumber()
        val y = readNumber()
        var height = Double.NaN
        if (startsNumber(peek()) || peek() == 'N') {
            val third = readNumber()
            if (!hasMeasureOnly) height = third
            if (startsNumber(peek())) readNumber()
        }
        builder.point(x, y, height)
    }

    private inline fun readList(item: () -> Unit) {
        expect('(')
        while (true) {
            item()
            if (peek() != ',') break
            position++
        }
        expect(')')
    }

    private fun readEmpty(): Boolean {
        if (!peek().isLetter()) return false
        val start = position
        if (readWord().equals("EMPTY", ignoreCase = true)) return true
        position = start
        return false
    }

    private fun readWord(): String {
        peek()
        val start = position
        while (position < text.length && text[position].isLetter()) position++
        if (position == start) fail("expected a word")
        return text.substring(start, position)
    }

    private fun readNumber(): Double {
        if (peek() == 'N' && text.startsWith("NaN", position)) {
            position += 3
            return Double.NaN
        }
        val start = position
        while (position < text.length && (startsNumber(text[position]) || text[position] == 'e' || text[position] == 'E')) {
            position++
        }
        return text.substring(start, position).toNumberOrNull() ?: fail("expected a number")
    }

    private fun startsNumber(char: Char) = char in '0'..'9' || char == '-' || char == '+' || char == '.'

    private fun expect(char: Char) {
        if (peek() != char) fail("expected '$char'")
        position++
    }

    /** The next character that is not white space, without moving past it. */
    private fun peek(): Char {
        while (position < text.length && text[position].isWhitespace()) position++
        return if (position < text.length) text[position] else END
    }

    private fun fail(problem: String): Nothing = formatError("Invalid WKT at character $position: $problem")

    private companion object {
        const val END = '\u0000'
        val TYPES = Wkt.TYPE_NAMES.entries.associate { it.value to it.key }
    }
}

private class WktWriter(private val batch: GeometryBatch, geometry: Int) {
    private val out = StringBuilder()
    private val hasHeight: Boolean = batch.hasHeights(geometry)

    fun write(geometry: Int): String {
        val type = batch.type(geometry)
        require(type != GeometryType.NONE) { "Item $geometry has no geometry to write" }
        val parts = batch.partStart(geometry) until batch.partEnd(geometry)
        writeName(type)
        when {
            parts.isEmpty() -> out.append("EMPTY")
            type.code <= GeometryType.POLYGON.code -> writePart(parts.first)
            else -> {
                out.append('(')
                out.appendEach(parts) { part ->
                    if (type == GeometryType.GEOMETRY_COLLECTION) {
                        writeName(
                            when (batch.partType(part)) {
                                PartType.POINT -> GeometryType.POINT
                                PartType.LINE_STRING -> GeometryType.LINE_STRING
                                PartType.POLYGON -> GeometryType.POLYGON
                            },
                        )
                    }
                    writePart(part)
                }
                out.append(')')
            }
        }
        return out.toString()
    }

    private fun writeName(type: GeometryType) {
        out.append(Wkt.TYPE_NAMES.getValue(type)).append(if (hasHeight) " Z " else " ")
    }

    private fun writePart(part: Int) {
        val rings = batch.ringStart(part) until batch.ringEnd(part)
        if (rings.isEmpty()) {
            out.append("EMPTY")
        } else if (batch.partType(part) == PartType.POLYGON) {
            out.append('(')
            out.appendEach(rings) { writeRing(it) }
            out.append(')')
        } else {
            writeRing(rings.first)
        }
    }

    private fun writeRing(ring: Int) {
        if (batch.pointStart(ring) == batch.pointEnd(ring)) {
            out.append("EMPTY")
            return
        }
        out.append('(')
        out.appendEach(batch.pointStart(ring) until batch.pointEnd(ring)) { point ->
            writeNumber(batch.x(point))
            out.append(' ')
            writeNumber(batch.y(point))
            if (hasHeight) {
                // A point without a height keeps its place as NaN, because 0 would be a real height.
                out.append(' ').append(batch.heights!![point])
            }
        }
        out.append(')')
    }

    private fun writeNumber(value: Double) {
        require(value.isFinite()) { "WKT cannot store the number $value" }
        out.append(value)
    }
}
