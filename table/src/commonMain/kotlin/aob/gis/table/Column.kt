package aob.gis.table

import kotlin.math.round

/**
 * One column of an [ItemTable]. It does not hold values: it knows how to read them for an item, so
 * a list always shows what the map shows.
 *
 * @property id a short name that never changes. Saved layouts use it, so it can't contain a comma.
 * @property isLive true if values change by themselves, such as a speed. A list that is sorted or
 * filtered by a live column is worked out again at each [ItemTable.refresh]. For other columns, call
 * [ItemTable.invalidate] after a change.
 */
public sealed class Column(public val id: String, public val title: String, public val isLive: Boolean) {
    init {
        require(id.isNotBlank() && ',' !in id) { "\"$id\" can't be the id of a column" }
    }

    /** The value of an item as it is shown in the list. */
    public abstract fun text(item: Int): String
}

/** Any text, such as a name. The list can be searched for it. */
public class TextColumn(
    id: String,
    title: String,
    isLive: Boolean = false,
    private val read: (item: Int) -> String,
) : Column(id, title, isLive) {
    override fun text(item: Int): String = read(item)
}

/** One of a few fixed values, such as friend or hostile. */
public class ChoiceColumn(
    id: String,
    title: String,
    public val choices: List<String>,
    isLive: Boolean = false,
    private val read: (item: Int) -> Int,
) : Column(id, title, isLive) {
    /** Position in [choices]. */
    public fun choice(item: Int): Int = read(item)
    override fun text(item: Int): String = choices[read(item)]
}

/**
 * A number, such as a speed.
 *
 * @param decimals digits after the point. Filters use the value as it is shown, so that `= 12`
 * finds everything that reads 12.
 * @param read returns the value, or NaN if the item has none.
 */
public class NumberColumn(
    id: String,
    title: String,
    public val unit: String = "",
    private val decimals: Int = 0,
    isLive: Boolean = true,
    private val read: (item: Int) -> Double,
) : Column(id, title, isLive) {
    private val steps: Double

    init {
        require(decimals in 0..9) { "A column can show 0 to 9 decimals" }
        var steps = 1.0
        repeat(decimals) { steps *= 10 }
        this.steps = steps
    }

    /** The value, rounded as it is shown. */
    public fun value(item: Int): Double = round(read(item) * steps) / steps

    override fun text(item: Int): String {
        val value = read(item)
        if (value.isNaN()) return ""
        val scaled = round(value * steps).toLong()
        val digits = (if (scaled < 0) -scaled else scaled).toString().padStart(decimals + 1, '0')
        val whole = digits.dropLast(decimals)
        val number = if (decimals == 0) whole else "$whole.${digits.takeLast(decimals)}"
        val signed = if (scaled < 0) "-$number" else number
        return if (unit.isEmpty()) signed else "$signed$unit"
    }
}
