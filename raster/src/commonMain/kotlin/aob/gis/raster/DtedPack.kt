package aob.gis.raster

import aob.gis.geometry.Bounds
import kotlin.coroutines.Continuation
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine

/**
 * The land of the whole world at DTED level 0, about 900 m between two heights, in small compressed files that
 * an application brings along. Only the ones for the places in view are loaded.
 *
 * `tools/dted_world.py` makes the files. Heights are the same as in DTED files, and the sea has the height 0.
 */
public class DtedPack private constructor(
    private val load: suspend (path: String) -> ByteArray,
    /** For each square of 5 degrees, from the south west and row by row, if it has any land. */
    private val hasLand: BooleanArray,
    overview: List<ByteArray>,
) {
    /** The whole world in squares of 5 degrees, for a [DtedSource], alone or together with other files. */
    public val files: List<DtedFile> = List(ROWS * COLUMNS) { index ->
        val south = -90.0 + index / COLUMNS * DEGREES
        val west = -180.0 + index % COLUMNS * DEGREES
        DtedFile(
            NO_FILE, Bounds(west, south, west + DEGREES, south + DEGREES), columns(index / COLUMNS), HEIGHTS + 1,
            security = 'U', firstRecord = 0, places = null, packed = Square(index),
        )
    }

    /** Files that were loaded, not yet unpacked. The one used last is at the end. */
    private val loaded = LinkedHashMap<String, ByteArray>()
    private var loadedBytes = 0
    private val overview = overview.toTypedArray()

    /** Unpacked squares, by their number and factor. */
    private val copies = LinkedHashMap<Int, PackedHeights.Copy>()
    private var copiedHeights = 0

    /** Those that wait for a file that is on its way. */
    private val waiting = HashMap<String, MutableList<Continuation<Unit>>>()

    private inner class Square(private val index: Int) : PackedHeights {
        override suspend fun load(factor: Int): PackedHeights.Copy {
            val packed = FACTORS.last { it <= factor }
            val key = index * (FACTORS.last() + 1) + packed
            copies.remove(key)?.let {
                copies[key] = it
                return it
            }
            val row = index / COLUMNS
            val columns = DtedFile.Reduction(columns(row), HEIGHTS + 1, packed)
            if (!hasLand[index]) return PackedHeights.Copy(columns.columns, columns.rows, packed, null)
            val bytes = when (packed) {
                1 -> file("1/$index")
                FACTORS[1] -> part(file("$packed/${index / SQUARES_PER_FILE}"), index % SQUARES_PER_FILE)
                else -> overview[index]
            }
            val copy = PackedHeights.Copy(columns.columns, columns.rows, packed, unpack(bytes, columns.columns, columns.rows))
            // Another one can have done the same while this one waited.
            if (copies.put(key, copy) == null) copiedHeights += copy.size
            while (copiedHeights > MAX_COPIED_HEIGHTS && copies.size > 1) {
                copiedHeights -= checkNotNull(copies.remove(copies.keys.first())).size
            }
            return copy
        }
    }

    /** Loads a file once, also if several need it at the same time. */
    private suspend fun file(path: String): ByteArray {
        while (true) {
            loaded.remove(path)?.let {
                loaded[path] = it
                return it
            }
            val others = waiting[path] ?: break
            suspendCoroutine { others += it }
        }
        waiting[path] = ArrayList()
        try {
            val bytes = load(path)
            loaded[path] = bytes
            loadedBytes += bytes.size
            while (loadedBytes > MAX_LOADED_BYTES && loaded.size > 1) {
                loadedBytes -= checkNotNull(loaded.remove(loaded.keys.first())).size
            }
            return bytes
        } finally {
            // If it failed, the next one tries again.
            waiting.remove(path)?.forEach { it.resume(Unit) }
        }
    }

    public companion object {
        private const val DEGREES = 5
        private const val ROWS = 180 / DEGREES
        private const val COLUMNS = 360 / DEGREES

        /** Steps from the southern to the northern edge of a square. */
        private const val HEIGHTS = DEGREES * 120

        /** The full detail, and two smaller copies. */
        private val FACTORS = intArrayOf(1, 4, 16)
        private const val SQUARES_PER_FILE = 6
        private const val MARK = "DTEDPACK1"
        private const val MAX_COPIED_HEIGHTS = 1 shl 22
        private const val MAX_LOADED_BYTES = 1 shl 23
        private val NO_FILE = MemorySource(ByteArray(0))

        /**
         * Opens a pack.
         *
         * @param load gives the bytes of a file of the pack, such as `overview` or `1/1337`. In a browser
         *   `fetchBytes` can load them from a web address. It must resume on the thread that called it.
         */
        public suspend fun open(load: suspend (path: String) -> ByteArray): DtedPack {
            enterFileThread()
            val bytes = load("overview")
            if (bytes.size < MARK.length || bytes.decodeToString(0, MARK.length) != MARK) {
                throw RasterException("This is not a pack of DTED heights")
            }
            val squares = List(ROWS * COLUMNS) { part(bytes, it, MARK.length) }
            return DtedPack(load, BooleanArray(squares.size) { squares[it].isNotEmpty() }, squares)
        }

        /** DTED has fewer columns near the poles. */
        private fun columns(row: Int): Int {
            val south = -90 + row * DEGREES
            val nearest = if (south >= 0) south else -south - DEGREES
            val seconds = when {
                nearest < 50 -> 30
                nearest < 70 -> 60
                nearest < 75 -> 90
                nearest < 80 -> 120
                else -> 180
            }
            return DEGREES * 3600 / seconds + 1
        }

        /** Each part begins with its length in four bytes. */
        private fun part(bytes: ByteArray, number: Int, start: Int = 0): ByteArray {
            var at = start
            for (part in 0..number) {
                if (at + 4 > bytes.size) break
                var size = 0
                for (i in 0 until 4) size = (size shl 8) or (bytes[at + i].toInt() and 0xFF)
                at += 4
                if (size < 0 || size > bytes.size - at) break
                if (part == number) return bytes.copyOfRange(at, at + size)
                at += size
            }
            throw RasterException("The pack of DTED heights is damaged")
        }

        /** The upper bytes of all differences to the expected heights, and then the lower ones, with Deflate. */
        private fun unpack(bytes: ByteArray, columns: Int, rows: Int): ShortArray {
            val size = columns * rows
            val data = Decompress.deflate(bytes, 2 * size)
            val heights = ShortArray(size)
            for (at in 0 until size) {
                val coded = (data[at].toInt() and 0xFF shl 8) or (data[size + at].toInt() and 0xFF)
                val difference = (coded ushr 1) xor -(coded and 1)
                val x = at % columns
                val expected = when {
                    at == 0 -> 0
                    at < columns -> heights[at - 1].toInt()
                    x == 0 -> heights[at - columns].toInt()
                    else -> expected(heights[at - 1].toInt(), heights[at - columns].toInt(), heights[at - columns - 1].toInt())
                }
                heights[at] = (expected + difference).toShort()
            }
            return heights
        }

        /** Continues a slope, but not past an edge. This is the predictor of the JPEG-LS picture format. */
        private fun expected(west: Int, north: Int, northWest: Int): Int {
            val low = minOf(west, north)
            val high = maxOf(west, north)
            return if (northWest >= high) low else if (northWest <= low) high else west + north - northWest
        }
    }
}

/** Heights that do not come from a DTED file. All of them are known. */
internal interface PackedHeights {
    /** The smallest copy that a copy with this factor can be made from. */
    suspend fun load(factor: Int): Copy

    /** @param heights row by row from the north west, or null if all are 0. */
    class Copy(val columns: Int, val rows: Int, val factor: Int, private val heights: ShortArray?) {
        val size: Int get() = heights?.size ?: 0

        /** @param row counts from the south. */
        fun height(column: Int, row: Int): Int = heights?.get((rows - 1 - row) * columns + column)?.toInt() ?: 0
    }
}
