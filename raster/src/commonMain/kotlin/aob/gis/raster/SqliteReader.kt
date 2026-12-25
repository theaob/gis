package aob.gis.raster

/**
 * Reads tables of an SQLite 3 file. It knows just enough of the format to look up map tiles, which
 * saves an application the whole database engine.
 *
 * Changes that a writing program still keeps in a `-wal` file next to the database are
 * not seen.
 */
internal class SqliteReader private constructor(
    private val source: ByteSource,
    private val pageSize: Int,
    private val usableSize: Int,
) {
    /** An entry of the schema: a table, an index or a view. */
    class Entry(val type: String, val name: String, val table: String, val root: Int, val sql: String)

    lateinit var schema: List<Entry>
        private set

    fun table(name: String): Entry? = schema.find { it.type == "table" && it.name.equals(name, ignoreCase = true) }

    /** The index of [table] that starts with these columns, in any order, with their order in it. */
    fun index(table: Entry, columns: Set<String>): Pair<Entry, List<String>>? = schema
        .filter { it.type == "index" && it.table.equals(table.name, ignoreCase = true) && " where " !in it.sql.lowercase() }
        .firstNotNullOfOrNull { index ->
            // An index that comes from PRIMARY KEY or UNIQUE has no text of its own.
            val lists = if (index.sql.isEmpty()) constraintColumns(table.sql) else listOf(columnNames(index.sql))
            val order = lists.singleOrNull()?.takeIf { names -> names.none { ' ' in it } }?.take(columns.size)
            if (order?.toSet() == columns) index to order else null
        }

    /** Names of the columns in a `CREATE` statement, in lower case. */
    fun columnNames(sql: String): List<String> =
        splitList(sql.substringAfter('(', "")).map { part ->
            val text = part.trim()
            val quote = QUOTES.indexOf(text.firstOrNull() ?: ' ')
            val name = if (quote >= 0) text.drop(1).substringBefore(CLOSING_QUOTES[quote]) else text.takeWhile { !it.isWhitespace() }
            // Keeps DESC and COLLATE visible, because such an index has another order.
            val rest = text.substringAfter(name).trim('"', '`', ']', '\'', ' ', '\n', '\r', '\t').lowercase()
            if (sql.trimStart().startsWith("create table", ignoreCase = true) || rest.isEmpty() || rest == "asc") {
                name.lowercase()
            } else {
                "$name $rest"
            }
        }

    /** The columns of each `PRIMARY KEY (...)` and `UNIQUE (...)`. */
    private fun constraintColumns(sql: String): List<List<String>> {
        // All spaces and line breaks become one space, and those before a bracket go.
        val text = sql.split(' ', '\n', '\r', '\t').filter { it.isNotEmpty() }.joinToString(" ").replace(" (", "(")
        return text.indices.mapNotNull { at ->
            val word = CONSTRAINTS.firstOrNull { text.startsWith(it, at, ignoreCase = true) } ?: return@mapNotNull null
            val end = text.indexOf(')', at)
            if (end < 0) null else columnNames(text.substring(at + word.length - 1, end + 1))
        }
    }

    /** Calls [visit] for each row, with the values of the columns. */
    suspend fun scan(root: Int, visit: suspend (rowId: Long, values: List<Any?>) -> Unit) {
        val page = page(root)
        when (page.type) {
            TABLE_LEAF -> for (cell in 0 until page.cells) {
                val at = Cursor(page.bytes, page.cell(cell))
                val size = at.varint()
                val rowId = at.varint()
                visit(rowId, record(payload(page.bytes, at.position, size, isTable = true)))
            }
            TABLE_INTERIOR -> {
                for (cell in 0 until page.cells) scan(page.bytes.int(page.cell(cell)), visit)
                scan(page.rightmost, visit)
            }
            else -> throw damaged()
        }
    }

    /** The values of one row, or null if there is none with this number. */
    suspend fun row(root: Int, rowId: Long): List<Any?>? {
        var number = root
        repeat(MAX_DEPTH) {
            val page = page(number)
            val interior = page.type == TABLE_INTERIOR
            if (!interior && page.type != TABLE_LEAF) throw damaged()
            val found = firstCell(page) { cell ->
                val at = Cursor(page.bytes, page.cell(cell))
                if (interior) at.position += 4 else at.varint()
                at.varint() >= rowId
            }
            if (interior) {
                number = if (found == page.cells) page.rightmost else page.bytes.int(page.cell(found))
            } else {
                if (found == page.cells) return null
                val at = Cursor(page.bytes, page.cell(found))
                val size = at.varint()
                if (at.varint() != rowId) return null
                return record(payload(page.bytes, at.position, size, isTable = true))
            }
        }
        throw damaged()
    }

    /** The number of the first row whose index entry starts with [key], or null. */
    suspend fun find(indexRoot: Int, key: List<Any>): Long? {
        var number = indexRoot
        var match: List<Any?>? = null
        repeat(MAX_DEPTH) {
            val page = page(number)
            val interior = page.type == INDEX_INTERIOR
            if (!interior && page.type != INDEX_LEAF) throw damaged()
            var low = 0
            var high = page.cells
            while (low < high) {
                val middle = (low + high) / 2
                val entry = indexEntry(page, middle)
                val order = compare(entry, key)
                if (order == 0) match = entry
                if (order >= 0) high = middle else low = middle + 1
            }
            if (!interior) return match?.last() as Long?
            number = if (low == page.cells) page.rightmost else page.bytes.int(page.cell(low))
        }
        throw damaged()
    }

    /** The first or the last entry of an index, or null if it is empty. */
    suspend fun edge(indexRoot: Int, last: Boolean): List<Any?>? {
        var number = indexRoot
        repeat(MAX_DEPTH) {
            val page = page(number)
            if (page.type == INDEX_LEAF) {
                return if (page.cells == 0) null else indexEntry(page, if (last) page.cells - 1 else 0)
            }
            if (page.type != INDEX_INTERIOR) throw damaged()
            number = if (last) page.rightmost else page.bytes.int(page.cell(0))
        }
        throw damaged()
    }

    private suspend fun indexEntry(page: Page, cell: Int): List<Any?> {
        val at = Cursor(page.bytes, page.cell(cell) + if (page.type == INDEX_INTERIOR) 4 else 0)
        val size = at.varint()
        return record(payload(page.bytes, at.position, size, isTable = false))
    }

    private inline fun firstCell(page: Page, test: (Int) -> Boolean): Int {
        var low = 0
        var high = page.cells
        while (low < high) {
            val middle = (low + high) / 2
            if (test(middle)) high = middle else low = middle + 1
        }
        return low
    }

    private fun compare(entry: List<Any?>, key: List<Any>): Int {
        for (i in key.indices) {
            val wanted = key[i]
            val order = when (val value = entry.getOrNull(i)) {
                null -> -1
                is Long -> if (wanted is Long) value.compareTo(wanted) else -1
                is Double -> if (wanted is Long) value.compareTo(wanted.toDouble()) else -1
                is String -> if (wanted is String) compareText(value, wanted) else 1
                else -> 1
            }
            if (order != 0) return order
        }
        return 0
    }

    /** By bytes, as SQLite does. */
    private fun compareText(a: String, b: String): Int {
        val first = a.encodeToByteArray()
        val second = b.encodeToByteArray()
        for (i in 0 until minOf(first.size, second.size)) {
            val order = (first[i].toInt() and 0xFF).compareTo(second[i].toInt() and 0xFF)
            if (order != 0) return order
        }
        return first.size.compareTo(second.size)
    }

    /** Content of a cell. What does not fit on its page continues on a chain of others. */
    private suspend fun payload(page: ByteArray, start: Int, size: Long, isTable: Boolean): ByteArray {
        if (size < 0 || size > minOf(source.size, MAX_PAYLOAD)) throw damaged()
        val total = size.toInt()
        val mostLocal = if (isTable) usableSize - 35 else (usableSize - 12) * 64 / 255 - 23
        if (total <= mostLocal) return page.piece(start, total)
        val leastLocal = (usableSize - 12) * 32 / 255 - 23
        val even = leastLocal + (total - leastLocal) % (usableSize - 4)
        val local = if (even <= mostLocal) even else leastLocal
        val result = page.piece(start, local).copyOf(total)
        var next = page.int(start + local)
        var filled = local
        while (filled < total) {
            val bytes = pageBytes(next)
            val count = minOf(usableSize - 4, total - filled)
            bytes.copyInto(result, filled, 4, 4 + count)
            filled += count
            next = bytes.int(0)
        }
        return result
    }

    private fun record(payload: ByteArray): List<Any?> {
        val header = Cursor(payload, 0)
        val headerEnd = header.varint()
        var at = headerEnd.toInt()
        val values = ArrayList<Any?>()
        while (header.position < headerEnd) {
            val type = header.varint()
            val size = when {
                type >= 12 -> ((type - 12) / 2).toInt()
                type in 1..4 -> type.toInt()
                type == 5L -> 6
                type == 6L || type == 7L -> 8
                else -> 0
            }
            values += when {
                type == 0L -> null
                type == 8L -> 0L
                type == 9L -> 1L
                type == 7L -> Double.fromBits(payload.integer(at, 8))
                type < 7 -> payload.integer(at, size)
                type % 2 == 0L -> payload.piece(at, size)
                else -> payload.piece(at, size).decodeToString()
            }
            at += size
        }
        return values
    }

    private class Page(val bytes: ByteArray, private val header: Int) {
        val type = bytes[header].toInt()
        val cells = bytes.integer(header + 3, 2).toInt() and 0xFFFF
        val rightmost get() = bytes.int(header + 8)
        private val pointers = header + if (type == TABLE_INTERIOR || type == INDEX_INTERIOR) 12 else 8
        fun cell(index: Int): Int = bytes.integer(pointers + 2 * index, 2).toInt() and 0xFFFF
    }

    private suspend fun page(number: Int) = Page(pageBytes(number), if (number == 1) FILE_HEADER else 0)

    private suspend fun pageBytes(number: Int): ByteArray {
        if (number < 1) throw damaged()
        return source.read((number - 1L) * pageSize, pageSize)
    }

    private class Cursor(private val bytes: ByteArray, var position: Int) {
        /** Seven bits per byte, highest first, and all eight bits of a ninth byte. */
        fun varint(): Long {
            var value = 0L
            repeat(8) {
                val byte = bytes[position++].toInt()
                value = (value shl 7) or (byte and 0x7F).toLong()
                if (byte >= 0) return value
            }
            return (value shl 8) or (bytes[position++].toLong() and 0xFF)
        }
    }

    companion object {
        private const val FILE_HEADER = 100
        private const val INDEX_INTERIOR = 2
        private const val TABLE_INTERIOR = 5
        private const val INDEX_LEAF = 10
        private const val TABLE_LEAF = 13
        private const val MAX_DEPTH = 40
        private const val MAX_PAYLOAD = 1L shl 28
        private const val QUOTES = "\"`['"
        private const val CLOSING_QUOTES = "\"`]'"
        private val CONSTRAINTS = listOf("primary key(", "unique(")

        suspend fun open(source: ByteSource): SqliteReader {
            val notSqlite = "This is not an SQLite file, which MBTiles must be"
            if (source.size < FILE_HEADER) throw RasterException(notSqlite)
            val header = source.read(0, FILE_HEADER)
            if (header.decodeToString(0, 15) != "SQLite format 3") throw RasterException(notSqlite)
            if (header.int(56) > 1) throw RasterException("The file stores text as UTF-16, which is not supported")
            val pageSize = (header.integer(16, 2).toInt() and 0xFFFF).let { if (it == 1) 65536 else it }
            val reader = SqliteReader(source, pageSize, pageSize - (header[20].toInt() and 0xFF))
            val entries = ArrayList<Entry>()
            reader.scan(1) { _, row ->
                entries += Entry(
                    row[0] as String, row[1] as String, row[2] as String,
                    (row[3] as Long?)?.toInt() ?: 0, row[4] as String? ?: "",
                )
            }
            reader.schema = entries
            return reader
        }

        private fun damaged() = RasterException("The SQLite file is damaged")

        /** Splits at the commas up to the closing bracket, leaving inner brackets whole. */
        private fun splitList(text: String): List<String> {
            val parts = ArrayList<String>()
            var depth = 0
            var start = 0
            for (i in text.indices) {
                when (text[i]) {
                    '(' -> depth++
                    ')' -> if (depth-- == 0) return parts + text.substring(start, i)
                    ',' -> if (depth == 0) {
                        parts += text.substring(start, i)
                        start = i + 1
                    }
                }
            }
            return parts
        }

        private fun ByteArray.piece(from: Int, length: Int): ByteArray {
            if (from < 0 || length < 0 || from > size - length) throw damaged()
            return copyOfRange(from, from + length)
        }

        private fun ByteArray.int(at: Int): Int = integer(at, 4).toInt()

        /** A signed number with the highest byte first. */
        private fun ByteArray.integer(at: Int, length: Int): Long {
            if (at < 0 || at > size - length) throw damaged()
            var value = this[at].toLong()
            for (i in 1 until length) value = (value shl 8) or (this[at + i].toLong() and 0xFF)
            return value
        }
    }
}
