package aob.gis.raster

/** The compression methods of TIFF files. Each returns exactly [size] bytes, zeros if data is missing. */
internal object Decompress {
    /** Deflate with a zlib header (RFC 1950 and 1951). */
    fun deflate(data: ByteArray, size: Int): ByteArray = Inflater(data, size).run()

    fun packBits(data: ByteArray, size: Int): ByteArray {
        val result = ByteArray(size)
        var from = 0
        var to = 0
        while (from < data.size && to < size) {
            val count = data[from++].toInt()
            if (count >= 0) {
                val length = minOf(count + 1, size - to, data.size - from)
                data.copyInto(result, to, from, from + length)
                from += count + 1
                to += length
            } else if (count != -128 && from < data.size) {
                val length = minOf(1 - count, size - to)
                result.fill(data[from++], to, to + length)
                to += length
            }
        }
        return result
    }

    fun lzw(data: ByteArray, size: Int): ByteArray {
        val result = ByteArray(size)
        // Each code stands for text that was already written: where it starts, and how long it is.
        val starts = IntArray(4097)
        val lengths = IntArray(4097)
        var next = 258
        var width = 9
        var bits = 0
        var available = 0
        var from = 0
        var to = 0
        var lastStart = 0
        var lastLength = 0
        while (to < size) {
            while (available < width) {
                if (from == data.size) return result
                bits = (bits shl 8) or (data[from++].toInt() and 0xFF)
                available += 8
            }
            available -= width
            val code = (bits ushr available) and ((1 shl width) - 1)
            if (code == 257) return result
            if (code == 256) {
                next = 258
                width = 9
                lastLength = 0
                continue
            }
            val start = to
            if (code < 256) {
                result[to++] = code.toByte()
            } else {
                // A code that is just being defined is the last text plus its own first byte.
                val isNew = code == next && lastLength > 0
                if (code > next || (code == next && !isNew)) throw RasterException("The picture data is damaged")
                val copyFrom = if (isNew) lastStart else starts[code]
                val length = minOf(if (isNew) lastLength + 1 else lengths[code], size - to)
                // Byte by byte, because the two places can overlap.
                for (i in 0 until length) result[to++] = result[copyFrom + i]
            }
            if (lastLength > 0 && next < 4096) {
                starts[next] = lastStart
                lengths[next] = lastLength + 1
                next++
            }
            lastStart = start
            lastLength = to - start
            // TIFF widens the codes one step earlier than necessary.
            width = if (next >= 2047) 12 else if (next >= 1023) 11 else if (next >= 511) 10 else 9
        }
        return result
    }

    private class Inflater(private val data: ByteArray, size: Int) {
        private val result = ByteArray(size)
        private var to = 0
        private var from = 2
        private var bits = 0
        private var available = 0

        fun run(): ByteArray {
            do {
                val isLast = bits(1) == 1
                when (bits(2)) {
                    0 -> stored()
                    1 -> compressed(FIXED_LITERALS, FIXED_DISTANCES)
                    2 -> dynamic()
                    else -> throw damaged()
                }
            } while (!isLast && to < result.size)
            return result
        }

        private fun fill(count: Int) {
            while (available < count) {
                // Zeros after the end let the last code be looked up. Real data never needs many.
                val byte = if (from < data.size) data[from].toInt() and 0xFF else 0
                if (from++ > data.size + 4) throw damaged()
                bits = bits or (byte shl available)
                available += 8
            }
        }

        private fun bits(count: Int): Int {
            if (count == 0) return 0
            fill(count)
            val value = bits and ((1 shl count) - 1)
            bits = bits ushr count
            available -= count
            return value
        }

        private fun code(table: IntArray): Int {
            val width = table[table.size - 1]
            fill(width)
            val entry = table[bits and ((1 shl width) - 1)]
            if (entry == 0) throw damaged()
            val length = entry and 0xF
            bits = bits ushr length
            available -= length
            return entry ushr 4
        }

        private fun stored() {
            bits(available and 7)
            val length = bits(16)
            bits(16)
            // Whole bytes that were read ahead go back.
            from -= available / 8
            bits = 0
            available = 0
            val count = minOf(length, result.size - to)
            if (from + count > data.size) throw damaged()
            data.copyInto(result, to, from, from + count)
            from += length
            to += count
        }

        private fun dynamic() {
            val literals = bits(5) + 257
            val distances = bits(5) + 1
            val lengthCodes = bits(4) + 4
            val order = IntArray(19)
            for (i in 0 until lengthCodes) order[LENGTH_ORDER[i]] = bits(3)
            val table = table(order, 0, 19)
            val lengths = IntArray(literals + distances)
            var i = 0
            while (i < lengths.size) {
                val symbol = code(table)
                if (symbol < 16) {
                    lengths[i++] = symbol
                    continue
                }
                if (symbol == 16 && i == 0) throw damaged()
                val value = if (symbol == 16) lengths[i - 1] else 0
                val count = when (symbol) {
                    16 -> 3 + bits(2)
                    17 -> 3 + bits(3)
                    else -> 11 + bits(7)
                }
                if (i + count > lengths.size) throw damaged()
                lengths.fill(value, i, i + count)
                i += count
            }
            compressed(table(lengths, 0, literals), table(lengths, literals, lengths.size))
        }

        private fun compressed(literals: IntArray, distances: IntArray) {
            while (true) {
                val symbol = code(literals)
                if (symbol == 256) return
                if (to == result.size) return
                if (symbol < 256) {
                    result[to++] = symbol.toByte()
                    continue
                }
                if (symbol > 285) throw damaged()
                val length = LENGTHS[symbol - 257] + bits(LENGTH_BITS[symbol - 257])
                val step = code(distances)
                if (step > 29) throw damaged()
                val distance = DISTANCES[step] + bits(DISTANCE_BITS[step])
                if (distance > to) throw damaged()
                // Byte by byte, because the two places can overlap.
                repeat(minOf(length, result.size - to)) {
                    result[to] = result[to - distance]
                    to++
                }
            }
        }
    }

    private fun damaged() = RasterException("The picture data is damaged")

    /**
     * Turns code lengths into a table that is indexed by the next bits of the data. An entry holds
     * the symbol and, in its lowest four bits, the length. The last element is the longest length.
     */
    private fun table(lengths: IntArray, from: Int, to: Int): IntArray {
        var longest = 1
        for (i in from until to) longest = maxOf(longest, lengths[i])
        val table = IntArray((1 shl longest) + 1)
        table[table.size - 1] = longest
        var code = 0
        for (length in 1..longest) {
            for (i in from until to) {
                if (lengths[i] != length) continue
                if (code >= 1 shl length) throw damaged()
                // The data has the bits of a code in reverse.
                var reversed = 0
                for (bit in 0 until length) reversed = reversed or ((code ushr bit and 1) shl (length - 1 - bit))
                var at = reversed
                while (at < 1 shl longest) {
                    table[at] = ((i - from) shl 4) or length
                    at += 1 shl length
                }
                code++
            }
            code = code shl 1
        }
        return table
    }

    private val LENGTH_ORDER = intArrayOf(16, 17, 18, 0, 8, 7, 9, 6, 10, 5, 11, 4, 12, 3, 13, 2, 14, 1, 15)
    private val LENGTH_BITS = IntArray(29) { if (it < 8 || it == 28) 0 else it / 4 - 1 }
    private val LENGTHS = IntArray(29) { if (it < 8) 3 + it else if (it == 28) 258 else 3 + ((4 + it % 4) shl (it / 4 - 1)) }
    private val DISTANCE_BITS = IntArray(30) { if (it < 4) 0 else it / 2 - 1 }
    private val DISTANCES = IntArray(30) { if (it < 4) 1 + it else 1 + ((2 + it % 2) shl (it / 2 - 1)) }
    private val FIXED_LITERALS =
        table(IntArray(288) { if (it < 144) 8 else if (it < 256) 9 else if (it < 280) 7 else 8 }, 0, 288)
    private val FIXED_DISTANCES = table(IntArray(30) { 5 }, 0, 30)
}
