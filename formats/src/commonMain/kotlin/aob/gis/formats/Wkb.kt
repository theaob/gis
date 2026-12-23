package aob.gis.formats

import aob.gis.geometry.GeometryBatch
import aob.gis.geometry.GeometryBuilder
import aob.gis.geometry.GeometryType
import aob.gis.geometry.PartType

/**
 * Reads and writes well-known binary (WKB).
 *
 * Reads both byte orders, and heights in both the ISO and the PostGIS (EWKB) style. Measure (M)
 * values and the EWKB coordinate system number are read past and dropped.
 */
public object Wkb {
    /** @throws FormatException if [bytes] is not one valid geometry. */
    public fun read(bytes: ByteArray): GeometryBatch {
        val builder = GeometryBuilder(expectedPoints = bytes.size / 16)
        read(bytes, builder)
        return builder.build()
    }

    /** Reads one geometry from [bytes] and adds it to [builder]. */
    public fun read(bytes: ByteArray, builder: GeometryBuilder) {
        val reader = WkbReader(bytes, builder)
        reader.readGeometry()
        if (reader.position != bytes.size) formatError("${bytes.size - reader.position} bytes left after the geometry")
    }

    /** Writes one geometry in little-endian ISO WKB. */
    public fun write(batch: GeometryBatch, geometry: Int): ByteArray {
        val writer = WkbWriter(batch, geometry)
        writer.writeGeometry(geometry)
        return writer.bytes.copyOf(writer.position)
    }
}

private class WkbReader(private val bytes: ByteArray, private val builder: GeometryBuilder) {
    var position = 0
    private var littleEndian = true
    private var hasHeight = false
    private var hasMeasure = false

    fun readGeometry() {
        val type = readHeader()
        builder.beginGeometry(type)
        readParts(type, 0)
    }

    private fun readHeader(): GeometryType {
        need(5)
        littleEndian = when (bytes[position++].toInt()) {
            0 -> false
            1 -> true
            else -> formatError("Unknown WKB byte order at byte ${position - 1}")
        }
        val code = readInt()
        val number = code and 0x0FFFFFFF
        val dimensions = number / 1000
        if (dimensions > 3) formatError("Unknown WKB geometry type $number")
        hasHeight = code and EWKB_Z != 0 || dimensions == 1 || dimensions == 3
        hasMeasure = code and EWKB_M != 0 || dimensions == 2 || dimensions == 3
        if (code and EWKB_SRID != 0) {
            need(4)
            position += 4
        }
        return GeometryType.entries.firstOrNull { it.code == number % 1000 && it != GeometryType.NONE }
            ?: formatError("Unknown WKB geometry type $number")
    }

    private fun readParts(type: GeometryType, depth: Int) {
        if (depth > JsonReader.MAX_DEPTH) formatError("The WKB is nested too deeply")
        when (type) {
            GeometryType.POINT -> readPointPart()
            GeometryType.LINE_STRING -> {
                val count = readCount(pointSize())
                if (count > 0) {
                    builder.beginPart(PartType.LINE_STRING)
                    readRing(count)
                }
            }
            GeometryType.POLYGON -> {
                val rings = readCount(4)
                if (rings > 0) builder.beginPart(PartType.POLYGON)
                repeat(rings) { readRing(readCount(pointSize())) }
            }
            else -> repeat(readCount(5)) {
                val member = readHeader()
                val expected = MEMBER_TYPES[type]
                if (expected != null && member != expected) formatError("A $type cannot contain a $member")
                readParts(member, depth + 1)
            }
        }
    }

    private fun readPointPart() {
        need(pointSize())
        val x = readDouble()
        val y = readDouble()
        val height = if (hasHeight) readDouble() else Double.NaN
        if (hasMeasure) position += 8
        // An empty point has no other notation in WKB.
        if (x.isNaN() && y.isNaN()) return
        builder.beginPart(PartType.POINT)
        builder.beginRing()
        builder.point(x, y, height)
    }

    private fun readRing(count: Int) {
        builder.beginRing()
        repeat(count) {
            val x = readDouble()
            val y = readDouble()
            builder.point(x, y, if (hasHeight) readDouble() else Double.NaN)
            if (hasMeasure) position += 8
        }
    }

    private fun pointSize() = 16 + (if (hasHeight) 8 else 0) + (if (hasMeasure) 8 else 0)

    /** Reads a count, and checks that this many elements can still follow. */
    private fun readCount(elementSize: Int): Int {
        need(4)
        val count = readInt()
        if (count < 0 || count > (bytes.size - position) / elementSize) {
            formatError("The WKB ends too early: $count elements announced at byte ${position - 4}")
        }
        return count
    }

    private fun need(size: Int) {
        if (bytes.size - position < size) formatError("The WKB ends too early, at byte ${bytes.size}")
    }

    private fun readInt(): Int {
        val a = bytes[position].toInt() and 0xFF
        val b = bytes[position + 1].toInt() and 0xFF
        val c = bytes[position + 2].toInt() and 0xFF
        val d = bytes[position + 3].toInt() and 0xFF
        position += 4
        return if (littleEndian) (d shl 24) or (c shl 16) or (b shl 8) or a else (a shl 24) or (b shl 16) or (c shl 8) or d
    }

    private fun readDouble(): Double {
        val first = readInt().toLong() and 0xFFFFFFFFL
        val second = readInt().toLong() and 0xFFFFFFFFL
        return Double.fromBits(if (littleEndian) (second shl 32) or first else (first shl 32) or second)
    }

    private companion object {
        const val EWKB_Z = 1 shl 31
        const val EWKB_M = 1 shl 30
        const val EWKB_SRID = 1 shl 29
        val MEMBER_TYPES = mapOf(
            GeometryType.MULTI_POINT to GeometryType.POINT,
            GeometryType.MULTI_LINE_STRING to GeometryType.LINE_STRING,
            GeometryType.MULTI_POLYGON to GeometryType.POLYGON,
        )
    }
}

private class WkbWriter(private val batch: GeometryBatch, geometry: Int) {
    var bytes = ByteArray(64)
    var position = 0

    /** WKB has one setting for the whole geometry, so one point with a height is enough. */
    private val hasHeight: Boolean = batch.hasHeights(geometry)

    fun writeGeometry(geometry: Int) {
        val type = batch.type(geometry)
        require(type != GeometryType.NONE) { "Item $geometry has no geometry to write" }
        val parts = batch.partStart(geometry) until batch.partEnd(geometry)
        val single = type.code <= GeometryType.POLYGON.code
        when {
            single && !parts.isEmpty() -> writePart(parts.first)
            type == GeometryType.POINT -> {
                writeHeader(type)
                writeDouble(Double.NaN)
                writeDouble(Double.NaN)
            }
            else -> {
                writeHeader(type)
                writeInt(parts.last - parts.first + 1)
                for (part in parts) writePart(part)
            }
        }
    }

    private fun writePart(part: Int) {
        val rings = batch.ringStart(part) until batch.ringEnd(part)
        when (batch.partType(part)) {
            PartType.POINT -> {
                writeHeader(GeometryType.POINT)
                writePoint(batch.pointStart(rings.first))
            }
            PartType.LINE_STRING -> {
                writeHeader(GeometryType.LINE_STRING)
                writeRing(rings.first)
            }
            PartType.POLYGON -> {
                writeHeader(GeometryType.POLYGON)
                writeInt(rings.last - rings.first + 1)
                for (ring in rings) writeRing(ring)
            }
        }
    }

    private fun writeRing(ring: Int) {
        val points = batch.pointStart(ring) until batch.pointEnd(ring)
        writeInt(points.last - points.first + 1)
        for (point in points) writePoint(point)
    }

    private fun writePoint(point: Int) {
        writeDouble(batch.x(point))
        writeDouble(batch.y(point))
        if (hasHeight) writeDouble(batch.heights!![point])
    }

    private fun writeHeader(type: GeometryType) {
        reserve(1)
        bytes[position++] = 1
        writeInt(type.code + if (hasHeight) 1000 else 0)
    }

    private fun writeInt(value: Int) {
        reserve(4)
        for (shift in 0..24 step 8) bytes[position++] = (value shr shift).toByte()
    }

    private fun writeDouble(value: Double) {
        reserve(8)
        val bits = value.toRawBits()
        for (shift in 0..56 step 8) bytes[position++] = (bits shr shift).toByte()
    }

    private fun reserve(size: Int) {
        if (position + size > bytes.size) bytes = bytes.copyOf(bytes.size * 2)
    }
}
