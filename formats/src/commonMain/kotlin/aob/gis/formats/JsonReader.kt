package aob.gis.formats

import aob.gis.text.toNumber
import kotlin.math.abs

/** Reads JSON straight from UTF-8 bytes, without building a tree first. */
internal class JsonReader(private val bytes: ByteArray, var position: Int = 0) {

    /** The next byte that is not white space, without moving past it. */
    fun peek(): Int {
        while (position < bytes.size) {
            val byte = bytes[position].toInt()
            if (byte != SPACE && byte != NEW_LINE && byte != RETURN && byte != TAB) return byte
            position++
        }
        formatError("The JSON ends too early")
    }

    fun expect(byte: Int) {
        if (peek() != byte) fail("expected '${byte.toChar()}'")
        position++
    }

    fun atEnd(): Boolean {
        for (i in position until bytes.size) {
            val byte = bytes[i].toInt()
            if (byte != SPACE && byte != NEW_LINE && byte != RETURN && byte != TAB) return false
        }
        return true
    }

    fun fail(problem: String): Nothing = formatError("Invalid JSON at byte $position: $problem")

    /** Reads an object. [member] gets each name and must read the value after it. */
    inline fun readObject(member: (name: String) -> Unit) {
        expect(OPEN_BRACE)
        if (peek() == CLOSE_BRACE) {
            position++
            return
        }
        while (true) {
            val name = readString()
            expect(COLON)
            member(name)
            if (!anotherItem(CLOSE_BRACE)) return
        }
    }

    /** Reads an array. [item] must read one value. */
    inline fun readArray(item: () -> Unit) {
        expect(OPEN_BRACKET)
        if (peek() == CLOSE_BRACKET) {
            position++
            return
        }
        while (true) {
            item()
            if (!anotherItem(CLOSE_BRACKET)) return
        }
    }

    /** Moves past a comma and returns true, or past [close] and returns false. */
    fun anotherItem(close: Int): Boolean {
        val byte = peek()
        if (byte != COMMA && byte != close) fail("expected ',' or '${close.toChar()}'")
        position++
        return byte == COMMA
    }

    fun readString(): String {
        expect(QUOTE)
        val start = position
        while (position < bytes.size) {
            when (bytes[position].toInt()) {
                QUOTE -> return bytes.decodeToString(start, position++)
                BACKSLASH -> return readEscapedString(start)
                in 0 until SPACE -> fail("control character in a string")
            }
            position++
        }
        fail("the string never ends")
    }

    private fun readEscapedString(start: Int): String {
        val text = StringBuilder()
        var plainStart = start
        while (position < bytes.size) {
            when (bytes[position].toInt()) {
                QUOTE -> {
                    text.append(bytes.decodeToString(plainStart, position++))
                    return text.toString()
                }
                BACKSLASH -> {
                    text.append(bytes.decodeToString(plainStart, position))
                    position++
                    text.append(readEscape())
                    plainStart = position
                }
                in 0 until SPACE -> fail("control character in a string")
                else -> position++
            }
        }
        fail("the string never ends")
    }

    private fun readEscape(): Char {
        if (position >= bytes.size) fail("the string never ends")
        return when (bytes[position++].toInt().toChar()) {
            '"' -> '"'
            '\\' -> '\\'
            '/' -> '/'
            'b' -> '\b'
            'f' -> '\u000C'
            'n' -> '\n'
            'r' -> '\r'
            't' -> '\t'
            'u' -> {
                if (position + 4 > bytes.size) fail("incomplete \\u escape")
                var code = 0
                repeat(4) {
                    val digit = bytes[position].toInt().toChar().digitToIntOrNull(16) ?: fail("invalid \\u escape")
                    code = code * 16 + digit
                    position++
                }
                code.toChar()
            }
            else -> fail("unknown escape")
        }
    }

    fun readNumber(): Double {
        peek()
        val start = position
        val negative = byteAt(position) == MINUS
        if (negative) position++

        // Up to 18 digits fit in a long. Longer numbers take the slow path below.
        var digits = 0L
        val integerStart = position
        while (isDigit(byteAt(position))) digits = digits * 10 + (bytes[position++] - ZERO)
        val integerDigits = position - integerStart
        if (integerDigits == 0) fail("expected a number")
        if (integerDigits > 1 && bytes[integerStart].toInt() == ZERO) fail("a number cannot start with 0")

        var fractionDigits = 0
        if (byteAt(position) == DOT) {
            val fractionStart = ++position
            while (isDigit(byteAt(position))) digits = digits * 10 + (bytes[position++] - ZERO)
            fractionDigits = position - fractionStart
            if (fractionDigits == 0) fail("expected a digit after the decimal point")
        }

        var exponent = 0
        if (byteAt(position) or 0x20 == LOWER_E) {
            position++
            val sign = byteAt(position)
            if (sign == MINUS || sign == PLUS) position++
            val exponentStart = position
            while (isDigit(byteAt(position))) {
                if (exponent < 10_000) exponent = exponent * 10 + (bytes[position] - ZERO)
                position++
            }
            if (position == exponentStart) fail("expected a digit in the exponent")
            if (sign == MINUS) exponent = -exponent
        }

        // Both numbers are exact doubles here, so one multiplication or division rounds once and
        // gives the same result as a full parser (Clinger 1990).
        val power = exponent - fractionDigits
        if (integerDigits + fractionDigits <= 18 && digits <= MAX_EXACT_INTEGER && abs(power) < POWERS_OF_TEN.size) {
            val value = if (power < 0) digits / POWERS_OF_TEN[-power] else digits * POWERS_OF_TEN[power]
            return if (negative) -value else value
        }
        if (integerDigits + fractionDigits <= 18 && power < 0 && -power < POWERS_OF_TEN.size) {
            val value = divideExactly(digits, POWERS_OF_TEN[-power])
            if (!value.isNaN()) return if (negative) -value else value
        }
        return bytes.decodeToString(start, position).toNumber()
    }

    /**
     * Divides a whole number of up to 18 digits by an exact power of ten. Returns the correctly
     * rounded result, or `NaN` in the rare case where it lies too close to the middle between two
     * doubles to be sure. Coordinates written with full precision have 16 or 17 digits, so this
     * path matters for speed.
     */
    private fun divideExactly(digits: Long, divisor: Double): Double {
        val high = digits.toDouble()
        val low = (digits - high.toLong()).toDouble()
        val quotient = high / divisor

        // The exact error of `quotient * divisor` (Dekker 1971), and from it the remainder.
        val product = quotient * divisor
        val quotientHigh = SPLITTER * quotient - (SPLITTER * quotient - quotient)
        val quotientLow = quotient - quotientHigh
        val divisorHigh = SPLITTER * divisor - (SPLITTER * divisor - divisor)
        val divisorLow = divisor - divisorHigh
        val productError = ((quotientHigh * divisorHigh - product) + quotientHigh * divisorLow +
            quotientLow * divisorHigh) + quotientLow * divisorLow
        val correction = ((high - product) - productError + low) / divisor

        val result = quotient + correction
        val rest = correction - (result - quotient)
        return if (result + rest * SAFETY == result) result else Double.NaN
    }

    /** Moves past one value of any kind, checking that it is well formed. */
    fun skipValue(depth: Int = 0) {
        if (depth > MAX_DEPTH) fail("nested too deeply")
        when (peek()) {
            OPEN_BRACE -> readObject { skipValue(depth + 1) }
            OPEN_BRACKET -> readArray { skipValue(depth + 1) }
            QUOTE -> skipString()
            LOWER_T -> literal("true")
            LOWER_F -> literal("false")
            LOWER_N -> literal("null")
            else -> readNumber()
        }
    }

    private fun skipString() {
        expect(QUOTE)
        while (position < bytes.size) {
            when (bytes[position++].toInt()) {
                QUOTE -> return
                BACKSLASH -> readEscape()
                in 0 until SPACE -> fail("control character in a string")
            }
        }
        fail("the string never ends")
    }

    /** Reads any value into `Map`, `List`, `String`, `Double`, `Boolean` or null. */
    fun readValue(depth: Int = 0): Any? {
        if (depth > MAX_DEPTH) fail("nested too deeply")
        return when (peek()) {
            OPEN_BRACE -> buildMap { readObject { name -> put(name, readValue(depth + 1)) } }
            OPEN_BRACKET -> buildList { readArray { add(readValue(depth + 1)) } }
            QUOTE -> readString()
            LOWER_T -> { literal("true"); true }
            LOWER_F -> { literal("false"); false }
            LOWER_N -> { literal("null"); null }
            else -> readNumber()
        }
    }

    /** Moves past `null` and returns true, or returns false without moving. */
    fun readNull(): Boolean {
        if (peek() != LOWER_N) return false
        literal("null")
        return true
    }

    private fun literal(word: String) {
        for (char in word) {
            if (byteAt(position) != char.code) fail("expected $word")
            position++
        }
    }

    private fun byteAt(index: Int): Int = if (index < bytes.size) bytes[index].toInt() else -1
    private fun isDigit(byte: Int): Boolean = byte in ZERO..NINE

    companion object {
        const val SPACE = 0x20
        const val NEW_LINE = 0x0A
        const val RETURN = 0x0D
        const val TAB = 0x09
        const val QUOTE = '"'.code
        const val BACKSLASH = '\\'.code
        const val OPEN_BRACE = '{'.code
        const val CLOSE_BRACE = '}'.code
        const val OPEN_BRACKET = '['.code
        const val CLOSE_BRACKET = ']'.code
        const val COMMA = ','.code
        const val COLON = ':'.code
        const val DOT = '.'.code
        const val MINUS = '-'.code
        const val PLUS = '+'.code
        const val ZERO = '0'.code
        const val NINE = '9'.code
        const val LOWER_E = 'e'.code
        const val LOWER_T = 't'.code
        const val LOWER_F = 'f'.code
        const val LOWER_N = 'n'.code

        /** Deep enough for real data, and shallow enough not to overflow the stack. */
        const val MAX_DEPTH = 200
        const val MAX_EXACT_INTEGER = 1L shl 53

        /** Splits a double into two halves that multiply without rounding. */
        const val SPLITTER = 134217729.0

        /** Just above 1 by far more than the error of the correction in `divideExactly`. */
        const val SAFETY = 1.0 + 1.0 / (1L shl 40)

        val POWERS_OF_TEN = doubleArrayOf(
            1e0, 1e1, 1e2, 1e3, 1e4, 1e5, 1e6, 1e7, 1e8, 1e9, 1e10, 1e11,
            1e12, 1e13, 1e14, 1e15, 1e16, 1e17, 1e18, 1e19, 1e20, 1e21, 1e22,
        )
    }
}
