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
    private val attributes by lazy { read(S57_ATTRIBUTES) }
    private val classNames by lazy { classes.associate { it.short to it.name } }
    private val attributesByShort by lazy { attributes.associateBy { it.short } }

    internal val typesByCode: Map<Int, String> by lazy { classes.associate { it.code to it.short } }
    internal val attributesByCode: Map<Int, String> by lazy { attributes.associate { it.code to it.short } }

    /** The name of a [ChartFeature.type], such as `Buoy, lateral`. */
    public fun type(short: String): String = classNames[short] ?: short

    /** The name of an attribute. */
    public fun attribute(short: String): String = attributesByShort[short]?.name ?: short

    /** What a value of an attribute means, such as `red, white` for the `COLOUR` `3,1`. Values without a meaning stay as they are. */
    public fun value(attribute: String, value: String): String {
        val meanings = attributesByShort[attribute]?.values?.takeIf { it.isNotEmpty() } ?: return value
        return value.split(',').joinToString { meanings[it.trim().toIntOrNull()] ?: it }
    }
}
