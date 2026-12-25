package aob.gis.text

/**
 * The number that a text says, such as `-12.5`, `+7` or `1.5e-3`, or null if it says something else. Spaces
 * around it don't matter.
 *
 * Use it in place of Kotlin's `toDouble`, which brings 40 KB into a page: tables for the rounding, and the
 * engine for regular expressions. Browsers have all of that already.
 */
public fun String.toNumberOrNull(): Double? {
    val text = trim()
    // Browsers would also read an empty text and other systems of numbers.
    return if (text.isNotEmpty() && text.all { it in '0'..'9' || it in "+-.eE" }) readNumber(text) else null
}

/** The same, for a text that can only be a number. */
public fun String.toNumber(): Double = toNumberOrNull() ?: throw NumberFormatException("Not a number: $this")

internal expect fun readNumber(text: String): Double?
