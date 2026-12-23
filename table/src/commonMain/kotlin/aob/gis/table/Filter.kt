package aob.gis.table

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
        private const val NUMBER = """([+-]?(?:\d+\.?\d*|\.\d+))"""
        private val COMPARISON = Regex("""(>=|<=|>|<|=)?\s*$NUMBER""")
        private val RANGE = Regex("""$NUMBER\s*(?:\.\.|-|–|to)\s*$NUMBER""")

        /**
         * Reads what a user typed for a number: `> 500`, `<= 20`, `12`, `100-250`, `-10..20` or
         * `100 to 250`. Returns null if it is something else.
         */
        public fun parseRange(text: String): Range? {
            // A comma can be typed instead of a decimal point.
            val typed = text.trim().lowercase().replace(',', '.').replace("≥", ">=").replace("≤", "<=")
            COMPARISON.matchEntire(typed)?.let { match ->
                val number = match.groupValues[2].toDouble()
                return when (match.groupValues[1]) {
                    ">" -> Range(from = number, includesFrom = false)
                    ">=" -> Range(from = number)
                    "<" -> Range(to = number, includesTo = false)
                    "<=" -> Range(to = number)
                    else -> Range(number, number)
                }
            }
            val match = RANGE.matchEntire(typed) ?: return null
            val first = match.groupValues[1].toDouble()
            val second = match.groupValues[2].toDouble()
            return Range(minOf(first, second), maxOf(first, second))
        }
    }
}
