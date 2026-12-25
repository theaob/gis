package aob.gis.table

import kotlin.math.pow

/** What a column has to contain for an item to be listed. */
public sealed interface Filter {
    /** For any column: its text contains [text], in upper or lower case. */
    public class Contains(public val text: String) : Filter

    /** For a [NumberColumn]: the value as shown lies between two numbers, or on one of them. */
    public class Range(
        public val from: Double = Double.NEGATIVE_INFINITY,
        public val to: Double = Double.POSITIVE_INFINITY,
        public val includesFrom: Boolean = true,
        public val includesTo: Boolean = true,
    ) : Filter {
        internal fun accepts(value: Double): Boolean =
            (if (includesFrom) value >= from else value > from) && (if (includesTo) value <= to else value < to)
    }

    /** For a [ChoiceColumn]: the value is one of these positions in [ChoiceColumn.choices]. */
    public class OneOf(public val choices: Set<Int>) : Filter

    public companion object {
        /**
         * Reads what a user typed for a number: `> 500`, `<= 20`, `12`, `100-250`, `-10..20` or
         * `100 to 250`. Returns null if it is something else.
         */
        public fun parseRange(text: String): Range? {
            // A comma can be typed instead of a decimal point.
            val typed = text.trim().lowercase().replace(',', '.').replace("≥", ">=").replace("≤", "<=")
            val sign = COMPARISONS.firstOrNull { typed.startsWith(it) }.orEmpty()
            number(typed.drop(sign.length).trimStart())?.let { number ->
                return when (sign) {
                    ">" -> Range(from = number, includesFrom = false)
                    ">=" -> Range(from = number)
                    "<" -> Range(to = number, includesTo = false)
                    "<=" -> Range(to = number)
                    else -> Range(number, number)
                }
            }
            for (word in BETWEEN) {
                // A number can begin with a minus or a point too, so not every one of them stands between two.
                var at = typed.lastIndexOf(word)
                while (at > 0) {
                    val first = number(typed.substring(0, at).trimEnd())
                    val second = number(typed.substring(at + word.length).trimStart())
                    if (first != null && second != null) return Range(minOf(first, second), maxOf(first, second))
                    at = typed.lastIndexOf(word, at - 1)
                }
            }
            return null
        }

        // Neither regular expressions nor toDouble, because together they take 40 KB in a browser.
        private val COMPARISONS = listOf(">=", "<=", ">", "<", "=")
        private val BETWEEN = listOf("..", "-", "–", "to")

        /** Digits with a sign and a point or without, and nothing else such as `1e5` or `NaN`. */
        private fun number(text: String): Double? {
            val isNegative = text.startsWith('-')
            val digits = if (isNegative || text.startsWith('+')) text.drop(1) else text
            if (digits.count { it == '.' } > 1 || digits.any { it !in '0'..'9' && it != '.' }) return null
            // Both parts are whole numbers, and dividing them rounds only once.
            val number = digits.replace(".", "").toLongOrNull()?.toDouble() ?: return null
            val value = number / 10.0.pow(digits.substringAfter('.', "").length)
            return if (isNegative) -value else value
        }
    }
}
