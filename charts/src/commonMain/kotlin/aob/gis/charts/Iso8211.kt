package aob.gis.charts

/** A chart file could not be read. */
public class ChartException(message: String) : Exception(message)

/** A field of a record, as bytes `start until end` of the file, without the character that ends it. */
internal class Field(val tag: String, val start: Int, val end: Int)

/**
 * Reads the records of an ISO 8211 file. Each has some fields, with a directory in front that tells where they are.
 *
 * The first record describes the format of the fields. The charts have a fixed format, so it is only used to
 * recognize the file.
 */
internal class Iso8211(val bytes: ByteArray) {
    private var at = 0
    private fun number(from: Int, digits: Int): Int {
        var result = 0
        for (i in from until from + digits) {
            val digit = bytes[i] - '0'.code
            // Some programs fill up with spaces.
            if (digit in 0..9) result = result * 10 + digit else if (bytes[i] != ' '.code.toByte()) throw broken()
        }
        return result
    }

    private fun broken() = ChartException("The file is damaged at byte $at")

    /** Skips the description, and returns the tags that it names. */
    fun open(): Set<String> {
        val isKnown = bytes.size > LEADER && bytes[6] == 'L'.code.toByte() && (0..4).all { bytes[it] in '0'.code..'9'.code }
        if (!isKnown) throw ChartException("This is not a chart file that can be read. Encrypted charts (S-63) can't be opened")
        return next()!!.mapTo(HashSet()) { it.tag }
    }

    /** The fields of the next record, or null at the end of the file. */
    fun next(): List<Field>? {
        if (at + LEADER > bytes.size) return null
        val base = at + number(at + 12, 5)
        val lengthDigits = number(at + 20, 1)
        val placeDigits = number(at + 21, 1)
        val tagSize = number(at + 23, 1)
        // With this mark, the next records would have no directory. No chart is known to use it.
        if (bytes[at + 6] == 'R'.code.toByte()) throw ChartException("This kind of chart file can't be read")
        val entry = tagSize + lengthDigits + placeDigits
        if (entry < 3 || base <= at || base > bytes.size) throw broken()
        val fields = ArrayList<Field>()
        var directory = at + LEADER
        var end = base
        while (directory + entry < base && bytes[directory] != FIELD_END) {
            val length = number(directory + tagSize, lengthDigits)
            val start = base + number(directory + tagSize + lengthDigits, placeDigits)
            if (start < base || length < 0 || start + length > bytes.size) throw broken()
            end = maxOf(end, start + length)
            fields += Field(bytes.decodeToString(directory, directory + tagSize), start, start + maxOf(length - 1, 0))
            directory += entry
        }
        // A record that is too long for its five digits has the length 0.
        val length = number(at, 5)
        at = if (length > 0) at + length else end
        return fields
    }

    companion object {
        private const val LEADER = 24
        private const val FIELD_END: Byte = 0x1E
    }
}

/** Reads the parts of a field one after the other. Numbers have their lowest byte first. */
internal class FieldReader(private val bytes: ByteArray, field: Field) {
    private var at = field.start
    private val end = field.end
    val hasMore: Boolean get() = at < end

    fun byte(): Int {
        if (at >= end) throw ChartException("The file is damaged at byte $at")
        return bytes[at++].toInt() and 0xFF
    }

    fun short(): Int = byte() or (byte() shl 8)
    fun int(): Int = short() or (short() shl 16)
    fun skip(count: Int) {
        at += count
    }

    fun double(): Double = Double.fromBits((int().toLong() and 0xFFFFFFFFL) or (int().toLong() shl 32))

    /** A text of a fixed length. */
    fun text(length: Int): String = CharArray(length) { byte().toChar() }.concatToString()

    /** A text up to the character that ends it. */
    fun text(encoding: Encoding = Encoding.LATIN): String {
        val start = at
        if (encoding == Encoding.UTF16) {
            val result = StringBuilder()
            while (at + 1 < end) {
                val character = short()
                if (character == PART_END) break
                // Some producers mark the order of the bytes at the start.
                if (character != 0xFEFF) result.append(character.toChar())
            }
            if (at + 1 == end) at = end
            return result.toString()
        }
        while (at < end && bytes[at].toInt() != PART_END) at++
        val text = if (encoding == Encoding.UTF8) bytes.decodeToString(start, at) else CharArray(at - start) { (bytes[start + it].toInt() and 0xFF).toChar() }.concatToString()
        at++
        return text
    }

    enum class Encoding { LATIN, UTF8, UTF16 }

    private companion object {
        const val PART_END = 0x1F
    }
}
