package aob.gis.raster

import aob.gis.geometry.Bounds
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.min

/**
 * One DTED file (MIL-PRF-89020): the heights of a piece of land, usually one degree wide and high.
 * Show files on a map, and ask for heights, with [DtedSource].
 *
 * Heights are in whole metres above mean sea level. The file is read piece by piece.
 */
public class DtedFile internal constructor(
    private val file: ByteSource,
    /** The area between the outermost heights, in degrees. */
    public val area: Bounds,
    /** Number of heights from west to east. */
    public val columns: Int,
    /** Number of heights from south to north. */
    public val rows: Int,
    /** The security classification in the file, such as `U` for unclassified, or a space. */
    public val security: Char,
    private val firstRecord: Long,
    /** For a file without all columns, the place of each column in the file, or -1. */
    private val places: IntArray?,
    /** Where the heights are if they are not in [file]. */
    private val packed: PackedHeights? = null,
) {
    /** Degrees between two heights. */
    public val spacingX: Double get() = area.width / (columns - 1)
    public val spacingY: Double get() = area.height / (rows - 1)

    /** The usual level for this spacing: 0 for about 900 m, 1 for about 90 m, 2 for about 30 m. */
    public val level: Int
        get() = when {
            spacingY > 10.0 / 3600 -> 0
            spacingY > 2.0 / 3600 -> 1
            else -> 2
        }

    private val recordBytes = rows * 2 + RECORD_EXTRA_BYTES

    /**
     * Reads a smaller copy of some columns.
     *
     * @param first first column of the copy.
     * @param count number of columns.
     * @return the heights from south to north, column after column. Unknown ones are [UNKNOWN].
     */
    internal suspend fun read(reduction: Reduction, first: Int, count: Int): ShortArray {
        if (packed != null) return readPacked(packed.load(reduction.factor), reduction, first, count)
        val result = ShortArray(count * reduction.rows)
        val sums = IntArray(reduction.rows)
        val counts = IntArray(reduction.rows)
        val from = reduction.firstColumn(first)
        val to = reduction.lastColumn(first + count - 1)
        // One large piece is much faster than many small ones, above all in a browser.
        val bytes = (to - from + 1L) * recordBytes
        val all = if (places == null && (bytes <= MAX_READ_BYTES || reduction.factor <= FULL_FACTOR)) {
            file.read(firstRecord + from.toLong() * recordBytes, bytes.toInt())
        } else {
            null
        }
        for (column in 0 until count) {
            sums.fill(0)
            counts.fill(0)
            val start = reduction.firstColumn(first + column)
            val end = reduction.lastColumn(first + column)
            // Two columns stand for many. Along a column, every height counts.
            val step = if (reduction.factor <= FULL_FACTOR) 1 else (end - start) / 2 + 1
            for (source in start + step / 2..end step step) {
                if (all != null) {
                    addColumn(all, (source - from) * recordBytes, reduction, sums, counts)
                } else {
                    val place = places?.get(source) ?: source
                    if (place < 0) continue
                    addColumn(file.read(firstRecord + place.toLong() * recordBytes, recordBytes), 0, reduction, sums, counts)
                }
            }
            for (row in 0 until reduction.rows) {
                result[column * reduction.rows + row] =
                    if (counts[row] == 0) UNKNOWN else floor(sums[row].toDouble() / counts[row] + 0.5).toInt().toShort()
            }
        }
        return result
    }

    /** Loads what [read] will need, without holding up others that read at the same time. */
    internal suspend fun prepare(factor: Int) {
        packed?.load(factor)
    }

    /** A pack holds some smaller copies already. Others are made from the next finer one. */
    private fun readPacked(copy: PackedHeights.Copy, reduction: Reduction, first: Int, count: Int): ShortArray {
        val rows = reduction.rows
        val result = ShortArray(count * rows)
        val rest = Reduction(copy.columns, copy.rows, reduction.factor / copy.factor)
        for (column in 0 until count) {
            val columns = rest.firstColumn(first + column)..rest.lastColumn(first + column)
            for (row in 0 until rows) {
                var sum = 0
                var number = 0
                for (y in rest.firstRow(row)..rest.lastRow(row)) {
                    for (x in columns) sum += copy.height(x, y)
                    number += columns.last - columns.first + 1
                }
                result[column * rows + row] = floor(sum.toDouble() / number + 0.5).toInt().toShort()
            }
        }
        return result
    }

    private fun addColumn(bytes: ByteArray, record: Int, reduction: Reduction, sums: IntArray, counts: IntArray) {
        if (bytes[record] != RECORD_START) throw RasterException("The DTED file is damaged: a column of heights is missing")
        val heights = record + RECORD_HEADER_BYTES
        for (row in 0 until reduction.rows) {
            for (source in reduction.firstRow(row)..reduction.lastRow(row)) {
                val height = height(bytes, heights + 2 * source)
                if (height == UNKNOWN.toInt()) continue
                sums[row] += height
                counts[row]++
            }
        }
    }

    /**
     * A copy with about [factor] times fewer heights in each direction. The outermost columns and
     * rows stay in their place and are not mixed with others, so that neighbouring files still meet.
     */
    internal class Reduction(private val fileColumns: Int, private val fileRows: Int, val factor: Int) {
        val columns = reduced(fileColumns)
        val rows = reduced(fileRows)
        private val stepX = (fileColumns - 1.0) / (columns - 1)
        private val stepY = (fileRows - 1.0) / (rows - 1)

        fun firstColumn(column: Int) = first(column * stepX, stepX, fileColumns - 1)
        fun lastColumn(column: Int) = last(column * stepX, stepX, fileColumns - 1)
        fun firstRow(row: Int) = first(row * stepY, stepY, fileRows - 1)
        fun lastRow(row: Int) = last(row * stepY, stepY, fileRows - 1)

        private fun reduced(size: Int) = ceil((size - 1.0) / factor).toInt().coerceAtLeast(1) + 1

        /** The averaged piece shrinks towards the edge, and stays centred on [middle]. */
        private fun reach(middle: Double, step: Double, last: Int) = min(step / 2, min(middle, last - middle))
        private fun first(middle: Double, step: Double, last: Int) =
            ceil(middle - reach(middle, step, last) - 1e-6).toInt().coerceIn(0, last)
        private fun last(middle: Double, step: Double, last: Int) =
            floor(middle + reach(middle, step, last) + 1e-6).toInt().coerceIn(first(middle, step, last), last)
    }

    public companion object {
        /** What DTED writes where the height is not known. */
        internal const val UNKNOWN: Short = -32767

        private const val HEADER_BYTES = 80 + 648 + 2700
        private const val RECORD_HEADER_BYTES = 8
        private const val RECORD_EXTRA_BYTES = RECORD_HEADER_BYTES + 4
        private const val RECORD_START = 0xAA.toByte()

        /** Up to here a smaller copy uses every height. */
        private const val FULL_FACTOR = 8
        private const val MAX_READ_BYTES = 8L shl 20
        private const val MAX_TAPE_LABELS = 5
        private const val SMALL_FILE_BYTES = 1 shl 16
        private const val CHUNK_BYTES = 1 shl 18

        /** No place on Earth is this far below the sea. */
        private const val TOO_DEEP = 16000

        /** Reads the description of a file with the extension `.dt0`, `.dt1` or `.dt2`. */
        public suspend fun open(file: ByteSource): DtedFile {
            enterFileThread()
            // A level 0 file takes 34 KB, and a browser needs as long for a few bytes as for all of them.
            if (file.size <= SMALL_FILE_BYTES) return read(MemorySource(file.read(0, file.size.toInt())))
            return read(file)
        }

        private suspend fun read(file: ByteSource): DtedFile {
            // Copies of old tapes have labels before the first header.
            var start = 0L
            var header = ""
            for (label in 0..MAX_TAPE_LABELS) {
                start = label * 80L
                if (file.size < start + HEADER_BYTES) break
                header = file.read(start, 80).decodeToString()
                if (header.startsWith("UHL")) break
            }
            if (!header.startsWith("UHL")) throw RasterException("This is not a DTED file")
            fun number(from: Int, length: Int): Int =
                header.substring(from, from + length).trim().toIntOrNull()
                    ?: throw RasterException("The DTED file has a header that can't be read")

            val west = angle(header.substring(4, 12))
            val south = angle(header.substring(12, 20))
            val columns = number(47, 4)
            val rows = number(51, 4)
            val width = (columns - 1) * number(20, 4) / 36000.0
            val height = (rows - 1) * number(24, 4) / 36000.0
            val isPlausible = columns >= 2 && rows >= 2 && width > 0 && height > 0 &&
                abs(west) <= 180 && south >= -90 && south + height <= 90 + 1e-9 && width <= 360
            if (!isPlausible) throw RasterException("The DTED file has a header that can't be read")
            val firstRecord = start + HEADER_BYTES
            val recordBytes = rows * 2 + RECORD_EXTRA_BYTES
            val present = ((file.size - firstRecord) / recordBytes).toInt()
            return DtedFile(
                file, Bounds(west, south, west + width, south + height), columns, rows, header[32], firstRecord,
                places = if (present >= columns) null else findColumns(file, firstRecord, recordBytes, columns, present),
            )
        }

        /** Some producers leave out columns without heights. Each column that is there has its number. */
        private suspend fun findColumns(
            file: ByteSource, firstRecord: Long, recordBytes: Int, columns: Int, present: Int,
        ): IntArray {
            if (present == 0) throw RasterException("The DTED file has no heights")
            val buffered = BufferedSource(file, CHUNK_BYTES)
            val places = IntArray(columns) { -1 }
            for (place in 0 until present) {
                val record = buffered.read(firstRecord + place.toLong() * recordBytes, RECORD_HEADER_BYTES)
                val column = (record[4].toInt() and 0xFF shl 8) or (record[5].toInt() and 0xFF)
                if (record[0] != RECORD_START || column >= columns) throw RasterException("The DTED file is damaged or incomplete")
                places[column] = place
            }
            return places
        }

        /** Degrees, minutes, seconds and a letter, such as `0301530E`. */
        private fun angle(text: String): Double {
            val digits = text.dropLast(1).trim().padStart(7, '0').toIntOrNull()
            val sign = when (text.last()) {
                'N', 'E' -> 1
                'S', 'W' -> -1
                else -> 0
            }
            if (digits == null || sign == 0) throw RasterException("The DTED file does not say where on the map it belongs")
            return sign * (digits / 10000 + digits / 100 % 100 / 60.0 + digits % 100 / 3600.0)
        }

        /** The first bit is the sign, and the others the number. */
        private fun height(bytes: ByteArray, at: Int): Int {
            val high = bytes[at].toInt()
            val low = bytes[at + 1].toInt() and 0xFF
            val number = (high and 0x7F shl 8) or low
            if (high >= 0) return number
            // Some producers write negative numbers the way computers do. Those look far too low.
            return if (number > TOO_DEEP && number != -UNKNOWN) (high shl 8) or low else -number
        }
    }
}
