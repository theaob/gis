package aob.gis.charts

/** Names for people, for the short names and numbers in chart files. */
public object ChartNames {
    private class Entry(val code: Int, val short: String, val name: String, val values: Map<Int, String>)

    private fun read(text: String): List<Entry> = text.split('\n').map { line ->
        val parts = line.split('|')
        val (code, short, name) = parts[0].split(' ', limit = 3)
        Entry(code.toInt(), short, name, parts.drop(1).associate { it.substringBefore(' ').toInt() to it.substringAfter(' ') })
    }

    private val classes by lazy { read(S57_CLASSES) }
    private val entries by lazy { read(S57_ATTRIBUTES) }
    private val classNames by lazy { classes.associate { it.short to it.name } }
    private val attributesByShort by lazy { entries.associateBy { it.short } }

    /** The names by their short names. */
    internal val types: Map<String, String> get() = classNames
    internal val attributes: Map<String, String> by lazy { entries.associate { it.short to it.name } }

    internal val typesByCode: Map<Int, String> by lazy { classes.associate { it.code to it.short } }
    internal val attributesByCode: Map<Int, String> by lazy { entries.associate { it.code to it.short } }

    /** The name of a [ChartFeature.type], such as `Buoy, lateral`. */
    public fun type(short: String): String = classNames[short] ?: sentence(short)

    /** The name of an attribute. */
    public fun attribute(short: String): String = attributesByShort[short]?.name ?: sentence(short)

    /** What a value of an attribute means, such as `red, white` for the `COLOUR` `3,1`. Values without a meaning stay as they are. */
    public fun value(attribute: String, value: String): String {
        if (attribute in YES_NO) return if (value == "1") "yes" else "no"
        val meanings = attributesByShort[attribute]?.values?.takeIf { it.isNotEmpty() } ?: return value
        return value.split(',').joinToString { meanings[it.trim().toIntOrNull()] ?: it }
    }

    /** The words of a name of S-57 or S-101 in lower case, such as `virtual`, `ais`, `aid`, `to` and `navigation` for `VirtualAISAidToNavigation`. */
    internal fun words(name: String): List<String> = split(name).map { it.lowercase() }

    private fun split(name: String): List<String> {
        val words = ArrayList<String>()
        var start = 0
        for (i in 0..name.length) {
            val isEnd = i == name.length || !name[i].isLetterOrDigit()
            // A new word starts after a small letter, or with the last capital letter of an abbreviation.
            val isStart = !isEnd && i > start && name[i].isUpperCase() && (!name[i - 1].isUpperCase() || i + 1 < name.length && name[i + 1].isLowerCase())
            if (!isEnd && !isStart) continue
            if (i > start) words += name.substring(start, i)
            start = if (isEnd) i + 1 else i
        }
        return words
    }

    /** Words for a name of S-101 that has no other, such as `Virtual AIS aid to navigation`. Short names of S-57 and numbers stay as they are. */
    private fun sentence(name: String): String = split(name).joinToString(" ") { if (it == it.uppercase()) it else it.lowercase() }
        .takeIf { name.any { letter -> letter.isLowerCase() } }?.replaceFirstChar { it.uppercase() } ?: name

    /** Attributes that only S-101 has. */
    private val YES_NO = setOf(
        "featuresDetected", "fullSeafloorCoverageAchieved", "iMOAdopted", "inTheWater", "isMRCC", "majorLight",
        "multiplicityKnown", "significantFeaturesDetected", "verticalClearanceUnlimited",
    )
}
