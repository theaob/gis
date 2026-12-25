package aob.gis.raster

/**
 * Reads the part of HDF5 that the depth grids of S-102 use: groups by name, attributes that are numbers, and tables with
 * one or two dimensions, in one piece or in chunks.
 *
 * Files in the older layout of HDF5 are supported, which its library writes unless told otherwise.
 */
internal class Hdf5File(private val bytes: ByteArray) {
    /** A group or a table. */
    val root: Node

    init {
        if (bytes.size < 96 || SIGNATURE.indices.any { bytes[it] != SIGNATURE[it].toByte() }) throw RasterException("This is not an HDF5 file")
        val version = byte(8)
        // The sizes of an address and of a length.
        val sizes = if (version < 2) 13 else 9
        if (version > 3 || byte(sizes) != 8 || byte(sizes + 1) != 8) throw unsupported()
        root = Node(address(when (version) { 0 -> 64; 1 -> 68; else -> 36 }))
    }

    private fun byte(at: Int): Int {
        if (at < 0 || at >= bytes.size) throw RasterException("The file is damaged or incomplete: it refers to a place after its end")
        return bytes[at].toInt() and 0xFF
    }

    private fun checked(at: Long) = if (at < bytes.size) at.toInt() else bytes.size

    private fun short(at: Int) = byte(at) or (byte(at + 1) shl 8)
    private fun int(at: Int) = short(at) or (short(at + 2) shl 16)
    private fun long(at: Int) = (int(at).toLong() and 0xFFFFFFFFL) or (int(at + 4).toLong() shl 32)

    /** A place in the file, or -1 if there is nothing. */
    private fun address(at: Int): Int = long(at).let { if (it in 0 until bytes.size) it.toInt() else -1 }

    private fun size(at: Int): Int = long(at).let { if (it in 0..Int.MAX_VALUE) it.toInt() else throw unsupported() }

    private fun text(at: Int): String {
        var end = at
        while (byte(end) != 0) end++
        return bytes.decodeToString(at, end)
    }

    private fun isAt(at: Int, tag: String) = tag.indices.all { byte(at + it) == tag[it].code }
    private fun unsupported() = RasterException("The file uses a newer or a rare form of HDF5, which can't be read")

    /** How one number is stored. */
    internal class Type(val kind: Int, val size: Int, val isBig: Boolean, val isSigned: Boolean) {
        val isNumber get() = kind == INTEGER && size <= 8 || kind == FLOAT && (size == 4 || size == 8)
    }

    private fun type(at: Int) = Type(byte(at) and 15, int(at + 4), byte(at + 1) and 1 != 0, byte(at + 1) and 8 != 0)

    private fun number(data: ByteArray, at: Int, type: Type): Double {
        var bits = 0L
        for (i in 0 until type.size) {
            val value = data[if (type.isBig) at + i else at + type.size - 1 - i].toLong() and 0xFF
            bits = (bits shl 8) or value
        }
        return when {
            type.kind == FLOAT && type.size == 4 -> Float.fromBits(bits.toInt()).toDouble()
            type.kind == FLOAT -> Double.fromBits(bits)
            type.isSigned -> ((bits shl (64 - 8 * type.size)) shr (64 - 8 * type.size)).toDouble()
            else -> bits.toDouble()
        }
    }

    private class Message(val kind: Int, val at: Int, val size: Int)

    /** Something with a name in the file. */
    inner class Node(header: Int) {
        private val messages = messages(header)

        /** What is in this group. */
        val children: Map<String, Int> by lazy(LazyThreadSafetyMode.NONE) {
            val found = LinkedHashMap<String, Int>()
            for (message in messages) when (message.kind) {
                SYMBOL_TABLE -> {
                    val heap = address(message.at + 8)
                    if (!isAt(heap, "HEAP")) throw unsupported()
                    readNames(address(message.at), address(heap + 24), found, 0)
                }
                LINK -> readLink(message.at, found)
                LINK_INFO -> if (address(message.at + if (byte(message.at + 1) and 1 != 0) 10 else 2) >= 0) throw unsupported()
            }
            found
        }

        fun child(name: String): Node? = children[name]?.let { Node(it) }

        /** The attributes that are single numbers. */
        val numbers: Map<String, Double> by lazy(LazyThreadSafetyMode.NONE) {
            val found = HashMap<String, Double>()
            for (message in messages) if (message.kind == ATTRIBUTE) {
                val version = byte(message.at)
                // The oldest version fills up each part to a multiple of eight.
                fun padded(size: Int) = if (version == 1) (size + 7) / 8 * 8 else size
                val name = message.at + if (version == 3) 9 else 8
                val form = name + padded(short(message.at + 2))
                val shape = form + padded(short(message.at + 4))
                val data = shape + padded(short(message.at + 6))
                val type = type(form)
                if (!type.isNumber) continue
                byte(data + type.size - 1)
                found[text(name)] = number(bytes, data, type)
            }
            found
        }

        /** The table here, with the numbers of one of its columns, or null if this is no such table. */
        fun table(member: String): Table? {
            fun find(kind: Int) = messages.firstOrNull { it.kind == kind }?.at
            val shape = find(SHAPE) ?: return null
            val form = find(TYPE) ?: return null
            val layout = find(LAYOUT) ?: return null
            if (byte(shape + 1) != 2) return null
            val sizes = shape + if (byte(shape) == 1) 8 else 4
            val (offset, type) = member(form, member) ?: return null
            return Table(size(sizes), size(sizes + 8), int(form + 4), offset, type, layout, find(FILTERS))
        }
    }

    /** The descriptions of an object, which can be in several places. */
    private fun messages(header: Int): List<Message> {
        val found = ArrayList<Message>()
        val isNew = isAt(header, "OHDR")
        val flags = if (isNew) byte(header + 5) else 0
        val parts = ArrayList<IntArray>()
        if (isNew) {
            var at = header + 6
            if (flags and 32 != 0) at += 16
            if (flags and 16 != 0) at += 4
            val width = 1 shl (flags and 3)
            val length = (0 until minOf(width, 4)).sumOf { byte(at + it) shl (8 * it) }
            parts += intArrayOf(at + width, length)
        } else {
            if (byte(header) != 1) throw unsupported()
            parts += intArrayOf(header + 16, int(header + 8))
        }
        val head = if (!isNew) 8 else if (flags and 4 != 0) 6 else 4
        var next = 0
        while (next < parts.size) {
            var (at, length) = parts[next++]
            val end = at + length
            if (length < 0 || parts.size > MOST_PARTS) throw unsupported()
            while (at + head <= end) {
                val kind = if (isNew) byte(at) else short(at)
                val size = short(at + if (isNew) 1 else 2)
                val isShared = byte(at + if (isNew) 3 else 4) and 2 != 0
                val data = at + head
                if (isShared && (kind == TYPE || kind == SHAPE)) throw unsupported()
                if (kind == CONTINUATION) {
                    val part = address(data)
                    // The newer form has a word in front and a check sum behind.
                    parts += if (isNew) intArrayOf(part + 4, size(data + 8) - 8) else intArrayOf(part, size(data + 8))
                } else if (!isShared) {
                    found += Message(kind, data, size)
                }
                at = data + size
            }
        }
        return found
    }

    private fun readNames(node: Int, names: Int, to: MutableMap<String, Int>, depth: Int) {
        if (!isAt(node, "TREE") || depth > DEEPEST) throw unsupported()
        for (i in 0 until short(node + 6)) {
            val child = address(node + 32 + 16 * i)
            if (byte(node + 5) > 0) {
                readNames(child, names, to, depth + 1)
                continue
            }
            if (!isAt(child, "SNOD")) throw unsupported()
            for (entry in 0 until short(child + 6)) {
                val at = child + 8 + 40 * entry
                to[text(names + size(at))] = address(at + 8)
            }
        }
    }

    private fun readLink(message: Int, to: MutableMap<String, Int>) {
        val flags = byte(message + 1)
        var at = message + 2
        // Links to another name or to another file are left out.
        if (flags and 8 != 0 && byte(at++) != 0) return
        if (flags and 4 != 0) at += 8
        if (flags and 16 != 0) at++
        val width = 1 shl (flags and 3)
        val length = (0 until minOf(width, 4)).sumOf { byte(at + it) shl (8 * it) }
        at += width
        byte(at + length)
        to[bytes.decodeToString(at, at + maxOf(length, 0))] = address(at + length)
    }

    /** Where in a row of a table this column is, and how its numbers are stored. */
    private fun member(form: Int, name: String): Pair<Int, Type>? {
        val version = byte(form) ushr 4
        if (byte(form) and 15 != COMPOUND) return null
        val rowSize = int(form + 4)
        var at = form + 8
        repeat(short(form + 1)) {
            val found = text(at)
            val length = found.encodeToByteArray().size + 1
            at += if (version >= 3) length else (length + 7) / 8 * 8
            val offset: Int
            if (version >= 3) {
                // As many bytes as the size of the row needs.
                val width = (0..3).first { it == 3 || rowSize ushr (8 * (it + 1)) == 0 } + 1
                offset = (0 until width).sumOf { byte(at + it) shl (8 * it) }
                at += width
            } else {
                offset = int(at)
                at += if (version == 1) 32 else 4
            }
            val type = type(at)
            if (found == name) return if (type.isNumber && offset >= 0 && offset + type.size <= rowSize) offset to type else null
            at += when (type.kind) {
                INTEGER -> 12
                FLOAT -> 20
                else -> return null
            }
        }
        return null
    }

    /** A column of a table with [rows] and [columns]. It is read in blocks of [blockRows] and [blockColumns]. */
    inner class Table(
        val rows: Int, val columns: Int, private val cellSize: Int, private val offset: Int, private val type: Type, layout: Int, filters: Int?,
    ) {
        val blockRows: Int
        val blockColumns: Int

        /** Where the only block is, or -1 if there are several. */
        private val single: Int

        /** Address, size, and the filters that were not used, by the number of the block. */
        private val chunks = HashMap<Int, IntArray>()
        private val methods = ArrayList<Int>()

        init {
            if (rows <= 0 || columns <= 0 || rows.toLong() * columns > MOST_CELLS || cellSize !in 1..MOST_BYTES) throw unsupported()
            if (byte(layout) != 3) throw unsupported()
            when (byte(layout + 1)) {
                CONTIGUOUS -> {
                    blockRows = minOf(rows, maxOf(1, PIECE / columns))
                    blockColumns = columns
                    single = address(layout + 2)
                }
                CHUNKED -> {
                    if (byte(layout + 2) != 3) throw unsupported()
                    blockRows = int(layout + 11)
                    blockColumns = int(layout + 15)
                    if (blockRows <= 0 || blockColumns <= 0 || blockRows.toLong() * blockColumns * cellSize > MOST_BLOCK_BYTES) throw unsupported()
                    single = -1
                    if (address(layout + 3) >= 0) readChunks(address(layout + 3), 0)
                }
                else -> throw unsupported()
            }
            if (filters != null) readMethods(filters)
        }

        private fun number(row: Int, column: Int) = row * ((columns + blockColumns - 1) / blockColumns) + column

        private fun readChunks(node: Int, depth: Int) {
            if (!isAt(node, "TREE") || depth > DEEPEST) throw unsupported()
            for (i in 0 until short(node + 6)) {
                // Size, filters, and the place in the table with one more dimension, for the bytes of a cell.
                val key = node + 24 + 40 * i
                val child = address(key + 32)
                if (byte(node + 5) > 0) readChunks(child, depth + 1)
                else chunks[number(size(key + 8) / blockRows, size(key + 16) / blockColumns)] = intArrayOf(child, int(key), int(key + 4))
            }
        }

        private fun readMethods(filters: Int) {
            val version = byte(filters)
            var at = filters + if (version == 1) 8 else 2
            repeat(byte(filters + 1)) {
                val method = short(at)
                val hasName = version == 1 || method >= 256
                val nameSize = if (hasName) short(at + 2) else 0
                val values = short(at + if (hasName) 6 else 4)
                at += (if (hasName) 8 else 6) + (if (version == 1) (nameSize + 7) / 8 * 8 else nameSize) + 4 * values
                if (version == 1 && values % 2 == 1) at += 4
                if (method !in DEFLATE..CHECK_SUM) throw unsupported()
                methods += method
            }
        }

        /** The numbers of a block, row by row, or null if it was never written. Blocks at the edge have cells outside of the table. */
        fun block(row: Int, column: Int): FloatArray? {
            var data: ByteArray
            var start = 0
            if (single >= 0) {
                data = bytes
                start = checked(single + row.toLong() * blockRows * columns * cellSize)
                val count = minOf(blockRows, rows - row * blockRows) * columns
                byte(start + count * cellSize - 1)
                return FloatArray(blockRows * columns) { if (it < count) number(data, start + it * cellSize + offset, type).toFloat() else Float.NaN }
            }
            val (address, size, unused) = chunks[number(row, column)] ?: return null
            if (address < 0 || size < 0 || address.toLong() + size > bytes.size) throw RasterException("The file is damaged or incomplete")
            data = bytes.copyOfRange(address, address + size)
            val whole = blockRows * blockColumns * cellSize
            for (i in methods.indices.reversed()) if (unused ushr i and 1 == 0) data = when (methods[i]) {
                DEFLATE -> Decompress.deflate(data, whole)
                SHUFFLE -> unshuffle(data)
                else -> data.copyOf(maxOf(data.size - 4, 0))
            }
            if (data.size < whole) throw RasterException("The file is damaged or incomplete")
            return FloatArray(blockRows * blockColumns) { number(data, it * cellSize + offset, type).toFloat() }
        }

        /** The first bytes of all cells come first, then all second ones, and so on. */
        private fun unshuffle(data: ByteArray): ByteArray {
            val count = data.size / cellSize
            return ByteArray(count * cellSize) { data[it % cellSize * count + it / cellSize] }
        }
    }

    private companion object {
        val SIGNATURE = intArrayOf(0x89, 'H'.code, 'D'.code, 'F'.code, 0x0D, 0x0A, 0x1A, 0x0A)

        // Kinds of messages.
        const val SHAPE = 1
        const val LINK_INFO = 2
        const val TYPE = 3
        const val LINK = 6
        const val LAYOUT = 8
        const val FILTERS = 11
        const val ATTRIBUTE = 12
        const val CONTINUATION = 16
        const val SYMBOL_TABLE = 17

        // Kinds of values.
        const val INTEGER = 0
        const val FLOAT = 1
        const val COMPOUND = 6

        const val CONTIGUOUS = 1
        const val CHUNKED = 2
        const val DEFLATE = 1
        const val SHUFFLE = 2
        const val CHECK_SUM = 3

        /** Damaged files must not lead around in circles, or ask for all memory. */
        const val DEEPEST = 10
        const val MOST_PARTS = 1000
        const val MOST_CELLS = 400_000_000L
        const val MOST_BYTES = 1024
        const val MOST_BLOCK_BYTES = 200_000_000L
        const val PIECE = 40_000
    }
}
