package aob.gis.wfs

/** An element of an XML text. Names come without their namespace prefix, because servers choose those freely. */
internal class XmlElement(val name: String, val attributes: Map<String, String>) {
    val children = ArrayList<XmlElement>()
    private val ownText = StringBuilder()

    /** The text directly inside, without that of the children. */
    val text: String get() = ownText.trim().toString()

    fun child(name: String): XmlElement? = children.firstOrNull { it.name == name }

    /** All elements with this name, at any depth. */
    fun all(name: String): List<XmlElement> = buildList { collect(name, this) }

    private fun collect(name: String, found: MutableList<XmlElement>) {
        for (child in children) {
            if (child.name == name) found += child
            child.collect(name, found)
        }
    }

    fun addText(text: String) {
        ownText.append(text)
    }
}

/**
 * Reads the XML that map services send. It checks no schema and loads nothing from elsewhere: a document
 * type is skipped, so entities other than the usual five stay as they are.
 */
internal class XmlReader(private val source: String) {
    private var position = 0

    fun read(): XmlElement {
        var root: XmlElement? = null
        val open = ArrayList<XmlElement>()
        while (position < source.length) {
            val start = source.indexOf('<', position)
            if (start != position) {
                val text = source.substring(position, if (start < 0) source.length else start)
                open.lastOrNull()?.addText(unescape(text))
                if (start < 0) break
                position = start
            }
            when {
                source.startsWith("<!--", position) -> skipPast("-->")
                source.startsWith("<![CDATA[", position) -> {
                    val from = position + 9
                    skipPast("]]>")
                    open.lastOrNull()?.addText(source.substring(from, position - 3))
                }
                source.startsWith("<?", position) -> skipPast("?>")
                source.startsWith("<!", position) -> skipDocumentType()
                source.startsWith("</", position) -> {
                    val name = localName(source.substring(position + 2, skipPast(">") - 1).trim())
                    if (open.removeLastOrNull()?.name != name) fail("</$name> closes nothing")
                    if (open.isEmpty()) return checkNotNull(root)
                }
                else -> {
                    val (element, isClosed) = readTag()
                    open.lastOrNull()?.children?.add(element)
                    if (root == null) root = element
                    if (!isClosed) open += element else if (open.isEmpty()) return element
                }
            }
        }
        fail(if (root == null) "there is no element" else "it ends too early")
    }

    private fun readTag(): Pair<XmlElement, Boolean> {
        position++
        val name = readName()
        val attributes = HashMap<String, String>()
        while (true) {
            skipSpace()
            when (current()) {
                '>' -> {
                    position++
                    return XmlElement(localName(name), attributes) to false
                }
                '/' -> {
                    position++
                    if (current() != '>') fail("a / without >")
                    position++
                    return XmlElement(localName(name), attributes) to true
                }
            }
            val attribute = readName()
            skipSpace()
            if (current() != '=') fail("the attribute $attribute has no value")
            position++
            skipSpace()
            val quote = current()
            if (quote != '"' && quote != '\'') fail("the attribute $attribute has no quotes")
            val from = ++position
            skipPast(quote.toString())
            attributes[localName(attribute)] = unescape(source.substring(from, position - 1))
        }
    }

    private fun readName(): String {
        val start = position
        while (current() !in "=/> \t\r\n\"'<") position++
        if (position == start) fail("a name is missing")
        return source.substring(start, position)
    }

    private fun current(): Char = if (position < source.length) source[position] else fail("it ends too early")

    private fun skipSpace() {
        while (current().isWhitespace()) position++
    }

    private fun skipPast(end: String): Int {
        val found = source.indexOf(end, position)
        if (found < 0) fail("$end is missing")
        position = found + end.length
        return position
    }

    /** It can have declarations with their own `>` in square brackets. */
    private fun skipDocumentType() {
        var depth = 0
        while (true) {
            when (current()) {
                '[' -> depth++
                ']' -> depth--
                '>' -> if (depth <= 0) {
                    position++
                    return
                }
            }
            position++
        }
    }

    private fun fail(problem: String): Nothing = throw WfsException("The server sent damaged XML: $problem")

    private companion object {
        val ENTITIES = mapOf("lt" to "<", "gt" to ">", "amp" to "&", "quot" to "\"", "apos" to "'")

        fun localName(name: String) = name.substringAfter(':')

        fun unescape(text: String): String {
            if ('&' !in text) return text
            return buildString {
                var at = 0
                while (at < text.length) {
                    val end = if (text[at] == '&') text.indexOf(';', at) else -1
                    val value = if (end < 0) null else entity(text.substring(at + 1, end))
                    if (value == null) append(text[at++]) else {
                        append(value)
                        at = end + 1
                    }
                }
            }
        }

        private fun entity(name: String): String? {
            if (!name.startsWith("#")) return ENTITIES[name]
            val code = if (name.startsWith("#x")) name.drop(2).toIntOrNull(16) else name.drop(1).toIntOrNull()
            return when (code) {
                null -> null
                in 0..0xFFFF -> code.toChar().toString()
                in 0x10000..0x10FFFF -> charArrayOf(
                    (0xD800 + (code - 0x10000 shr 10)).toChar(), (0xDC00 + (code - 0x10000 and 0x3FF)).toChar(),
                ).concatToString()
                else -> null
            }
        }
    }
}
