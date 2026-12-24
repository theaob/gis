package aob.gis.formats

import aob.gis.formats.JsonReader.Companion.CLOSE_BRACKET
import aob.gis.geometry.GeometryBatch
import aob.gis.geometry.GeometryBuilder
import aob.gis.geometry.GeometryType
import aob.gis.geometry.PartType
import kotlin.math.abs

/** Geometries read from GeoJSON, with the properties of each feature. */
public class GeoJsonData internal constructor(
    /** One geometry per feature, in file order. */
    public val geometries: GeometryBatch,
    private val source: ByteArray,
    /** Start of each feature's properties object in [source], or -1 if it has none. */
    private val propertyStarts: IntArray,
    /** Start of each feature's id in [source], or -1 if it has none. */
    private val idStarts: IntArray,
    /** Start of each value that belongs to the whole collection, by its name. */
    private val memberStarts: Map<String, Int>,
) {
    /** The id of one feature, or null if it has none. A number becomes text. */
    public fun id(feature: Int): String? {
        val start = idStarts[feature]
        if (start < 0) return null
        return when (val value = JsonReader(source, start).readValue()) {
            is String -> value
            is Double -> if (value % 1.0 == 0.0 && abs(value) < 1e15) value.toLong().toString() else value.toString()
            else -> null
        }
    }

    /**
     * A value of the feature collection itself, such as the `numberMatched` that many servers send, or
     * null if there is none. The types are those of [properties].
     */
    public fun member(name: String): Any? = memberStarts[name]?.let { JsonReader(source, it).readValue() }

    /**
     * The properties of one feature. Values are `String`, `Double`, `Boolean`, `Map`, `List` or
     * null. They are read from the original text on each call, so keep the result if you need it
     * again.
     */
    public fun properties(feature: Int): Map<String, Any?> {
        val start = propertyStarts[feature]
        if (start < 0) return emptyMap()
        @Suppress("UNCHECKED_CAST")
        return JsonReader(source, start).readValue() as Map<String, Any?>
    }
}

/** Reads and writes GeoJSON (RFC 7946). */
public object GeoJson {
    public fun read(text: String): GeoJsonData = read(text.encodeToByteArray())

    /**
     * Reads a feature collection, a single feature or a bare geometry from UTF-8 [bytes].
     *
     * The result keeps [bytes] to read properties on demand, so do not change them afterwards.
     * @throws FormatException if the input is not valid GeoJSON.
     */
    public fun read(bytes: ByteArray): GeoJsonData = GeoJsonParser(bytes).read()

    /** Writes one geometry of [batch]. A feature without a geometry becomes `null`. */
    public fun writeGeometry(batch: GeometryBatch, geometry: Int): String =
        StringBuilder().also { appendGeometry(it, batch, geometry) }.toString()

    /** Writes all of [batch] as a feature collection without properties. */
    public fun write(batch: GeometryBatch): String = buildString {
        append("""{"type":"FeatureCollection","features":[""")
        for (i in 0 until batch.size) {
            if (i > 0) append(',')
            append("""{"type":"Feature","properties":null,"geometry":""")
            appendGeometry(this, batch, i)
            append('}')
        }
        append("]}")
    }

    private fun appendGeometry(out: StringBuilder, batch: GeometryBatch, geometry: Int) {
        val type = batch.type(geometry)
        val parts = batch.partStart(geometry) until batch.partEnd(geometry)
        when (type) {
            GeometryType.NONE -> out.append("null")
            GeometryType.GEOMETRY_COLLECTION -> {
                out.append("""{"type":"GeometryCollection","geometries":[""")
                out.appendEach(parts) { part ->
                    val name = when (batch.partType(part)) {
                        PartType.POINT -> "Point"
                        PartType.LINE_STRING -> "LineString"
                        PartType.POLYGON -> "Polygon"
                    }
                    out.append("""{"type":"$name","coordinates":""")
                    appendPart(out, batch, part)
                    out.append('}')
                }
                out.append("]}")
            }
            else -> {
                out.append("""{"type":"${TYPE_NAMES.getValue(type)}","coordinates":""")
                if (type in MULTI_TYPES) {
                    out.append('[')
                    out.appendEach(parts) { appendPart(out, batch, it) }
                    out.append(']')
                } else if (parts.isEmpty()) {
                    out.append("[]")
                } else {
                    appendPart(out, batch, parts.first)
                }
                out.append('}')
            }
        }
    }

    private fun appendPart(out: StringBuilder, batch: GeometryBatch, part: Int) {
        val rings = batch.ringStart(part) until batch.ringEnd(part)
        when (batch.partType(part)) {
            PartType.POINT -> appendPoint(out, batch, batch.pointStart(rings.first))
            PartType.LINE_STRING -> appendRing(out, batch, rings.first)
            PartType.POLYGON -> {
                out.append('[')
                out.appendEach(rings) { appendRing(out, batch, it) }
                out.append(']')
            }
        }
    }

    private fun appendRing(out: StringBuilder, batch: GeometryBatch, ring: Int) {
        out.append('[')
        out.appendEach(batch.pointStart(ring) until batch.pointEnd(ring)) { appendPoint(out, batch, it) }
        out.append(']')
    }

    private fun appendPoint(out: StringBuilder, batch: GeometryBatch, point: Int) {
        val x = batch.x(point)
        val y = batch.y(point)
        require(x.isFinite() && y.isFinite()) { "GeoJSON cannot store the point $x, $y" }
        out.append('[').append(x).append(',').append(y)
        val height = batch.heights?.get(point) ?: Double.NaN
        if (!height.isNaN()) out.append(',').append(height)
        out.append(']')
    }

    internal val TYPE_NAMES: Map<GeometryType, String> = mapOf(
        GeometryType.POINT to "Point",
        GeometryType.LINE_STRING to "LineString",
        GeometryType.POLYGON to "Polygon",
        GeometryType.MULTI_POINT to "MultiPoint",
        GeometryType.MULTI_LINE_STRING to "MultiLineString",
        GeometryType.MULTI_POLYGON to "MultiPolygon",
        GeometryType.GEOMETRY_COLLECTION to "GeometryCollection",
    )

    private val MULTI_TYPES =
        setOf(GeometryType.MULTI_POINT, GeometryType.MULTI_LINE_STRING, GeometryType.MULTI_POLYGON)
}

internal inline fun StringBuilder.appendEach(range: IntRange, item: (Int) -> Unit) {
    for (i in range) {
        if (i > range.first) append(',')
        item(i)
    }
}

private class GeoJsonParser(private val bytes: ByteArray) {
    private val json = JsonReader(bytes)

    // Roughly 25 to 40 bytes of text per point is typical. The builder grows if that is too low.
    private val builder = GeometryBuilder(expectedPoints = bytes.size / 32 + 1)
    private var propertyStarts = IntArray(16)
    private var idStarts = IntArray(16)
    private val memberStarts = HashMap<String, Int>()
    private var features = 0

    fun read(): GeoJsonData {
        val start = json.position
        when (val type = findType()) {
            "FeatureCollection" -> readFeatureCollection()
            "Feature" -> readFeature()
            in GEOMETRY_TYPES -> {
                json.position = start
                addFeature(readGeometry(), -1, -1)
            }
            else -> formatError("Unknown GeoJSON type \"$type\"")
        }
        if (!json.atEnd()) json.fail("unexpected text after the end")
        return GeoJsonData(builder.build(), bytes, propertyStarts.copyOf(features), idStarts.copyOf(features), memberStarts)
    }

    /** Returns the `type` of the object that starts here, without moving. */
    private fun findType(): String {
        val start = json.position
        json.expect(JsonReader.OPEN_BRACE)
        while (json.peek() != JsonReader.CLOSE_BRACE) {
            val name = json.readString()
            json.expect(JsonReader.COLON)
            if (name == "type") return json.readString().also { json.position = start }
            json.skipValue()
            if (!json.anotherItem(JsonReader.CLOSE_BRACE)) break
        }
        formatError("The GeoJSON object at byte $start has no \"type\"")
    }

    private fun readFeatureCollection() {
        var found = false
        json.readObject { name ->
            if (name == "features") {
                found = true
                json.readArray { readFeature() }
            } else {
                json.peek()
                memberStarts[name] = json.position
                json.skipValue()
            }
        }
        if (!found) formatError("The feature collection has no \"features\"")
    }

    private fun readFeature() {
        val start = json.position
        var isFeature = false
        var hasGeometry = false
        var properties = -1
        var id = -1
        json.readObject { name ->
            when (name) {
                "type" -> isFeature = json.readString() == "Feature"
                "geometry" -> {
                    if (hasGeometry) json.fail("a second geometry in one feature")
                    if (!json.readNull()) hasGeometry = readGeometry()
                }
                "properties" -> if (!json.readNull()) {
                    if (json.peek() != JsonReader.OPEN_BRACE) json.fail("properties must be an object")
                    properties = json.position
                    json.skipValue()
                }
                "id" -> {
                    json.peek()
                    id = json.position
                    json.skipValue()
                }
                else -> json.skipValue()
            }
        }
        if (!isFeature) formatError("The object at byte $start is not a feature")
        addFeature(hasGeometry, properties, id)
    }

    private fun addFeature(hasGeometry: Boolean, properties: Int, id: Int) {
        if (!hasGeometry) builder.beginGeometry(GeometryType.NONE)
        if (features == propertyStarts.size) {
            propertyStarts = propertyStarts.copyOf(features * 2)
            idStarts = idStarts.copyOf(features * 2)
        }
        propertyStarts[features] = properties
        idStarts[features++] = id
    }

    private fun readGeometry(): Boolean {
        val type = GEOMETRY_TYPES[findType()] ?: json.fail("unknown geometry type")
        builder.beginGeometry(type)
        readMembers(type, 0)
        return true
    }

    /** Reads the geometry object that starts here, whose type is already known, as new parts. */
    private fun readMembers(type: GeometryType, depth: Int) {
        if (depth > JsonReader.MAX_DEPTH) json.fail("nested too deeply")
        val member = if (type == GeometryType.GEOMETRY_COLLECTION) "geometries" else "coordinates"
        var found = false
        json.readObject { name ->
            if (name != member) {
                json.skipValue()
            } else {
                if (found) json.fail("a second \"$member\"")
                found = true
                if (type == GeometryType.GEOMETRY_COLLECTION) {
                    json.readArray {
                        val inner = GEOMETRY_TYPES[findType()] ?: json.fail("unknown geometry type")
                        readMembers(inner, depth + 1)
                    }
                } else {
                    readCoordinates(type)
                }
            }
        }
        if (!found) json.fail("the geometry has no \"$member\"")
    }

    private fun readCoordinates(type: GeometryType) {
        when (type) {
            GeometryType.POINT -> if (!isEmptyArray()) readPointPart()
            GeometryType.LINE_STRING -> if (!isEmptyArray()) readLinePart()
            GeometryType.POLYGON -> if (!isEmptyArray()) readPolygonPart()
            GeometryType.MULTI_POINT -> json.readArray { readPointPart() }
            GeometryType.MULTI_LINE_STRING -> json.readArray { readLinePart() }
            GeometryType.MULTI_POLYGON -> json.readArray { readPolygonPart() }
            else -> json.skipValue()
        }
    }

    /** Moves past `[]` and returns true, or returns false without moving. */
    private fun isEmptyArray(): Boolean {
        val start = json.position
        json.expect(JsonReader.OPEN_BRACKET)
        if (json.peek() == CLOSE_BRACKET) {
            json.position++
            return true
        }
        json.position = start
        return false
    }

    private fun readPointPart() {
        builder.beginPart(PartType.POINT)
        builder.beginRing()
        readPoint()
    }

    private fun readLinePart() {
        builder.beginPart(PartType.LINE_STRING)
        builder.beginRing()
        json.readArray { readPoint() }
    }

    private fun readPolygonPart() {
        builder.beginPart(PartType.POLYGON)
        json.readArray {
            builder.beginRing()
            json.readArray { readPoint() }
        }
    }

    private fun readPoint() {
        json.expect(JsonReader.OPEN_BRACKET)
        val x = json.readNumber()
        json.expect(JsonReader.COMMA)
        val y = json.readNumber()
        if (!json.anotherItem(CLOSE_BRACKET)) {
            builder.point(x, y)
            return
        }
        builder.point(x, y, json.readNumber())
        // RFC 7946 tells readers to ignore anything after the height.
        while (json.anotherItem(CLOSE_BRACKET)) json.readNumber()
    }

    private companion object {
        val GEOMETRY_TYPES = GeoJson.TYPE_NAMES.entries.associate { it.value to it.key }
    }
}
