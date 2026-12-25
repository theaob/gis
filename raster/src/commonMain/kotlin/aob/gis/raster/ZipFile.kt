package aob.gis.raster

/** Reads the files in a ZIP file, one at a time. Files over 4 GB and encrypted ones can't be read. */
public class ZipFile private constructor(private val source: ByteSource, private val entries: Map<String, Entry>) {
    private class Entry(val method: Int, val packedSize: Int, val size: Int, val start: Long)

    /** Names with their folders, such as `ENC_ROOT/US5NY1CM/US5NY1CM.000`. */
    public val names: Set<String> get() = entries.keys

    /** Unpacks a file. */
    public suspend fun read(name: String): ByteArray {
        val entry = entries[name] ?: throw RasterException("The ZIP file has no $name")
        // The header in front of the data repeats the name, and can have other additions than the list at the end.
        val header = source.read(entry.start, 30)
        if (header.int(0) != 0x04034B50) throw RasterException("The ZIP file is damaged")
        val from = entry.start + 30 + header.short(26) + header.short(28)
        // Nothing gets smaller than this, so a wrong size can't ask for all of the memory.
        if (entry.size > 1100L * entry.packedSize + 1100) throw RasterException("The ZIP file is damaged")
        val packed = source.read(from, entry.packedSize)
        return when (entry.method) {
            0 -> packed
            // The two bytes of a header that ZIP files leave out.
            8 -> Decompress.deflate(byteArrayOf(0x78, 0x01) + packed, entry.size)
            else -> throw RasterException("$name is packed in a way that can't be read")
        }
    }

    public companion object {
        public suspend fun open(source: ByteSource): ZipFile {
            // The list of files is at the end, and after it comes only a short comment.
            val tail = source.read(maxOf(0, source.size - 66_000), minOf(source.size, 66_000).toInt())
            val end = (tail.size - 22 downTo 0).firstOrNull { tail.int(it) == 0x06054B50 } ?: throw RasterException("This is not a ZIP file")
            val list = source.read(tail.int(end + 16).toLong() and 0xFFFFFFFFL, tail.int(end + 12))
            val entries = LinkedHashMap<String, Entry>()
            var at = 0
            while (at + 46 <= list.size && list.int(at) == 0x02014B50) {
                val nameEnd = at + 46 + list.short(at + 28)
                if (nameEnd > list.size) throw RasterException("The ZIP file is damaged")
                val name = list.decodeToString(at + 46, nameEnd)
                val packedSize = list.int(at + 20)
                val size = list.int(at + 24)
                if (packedSize >= 0 && size >= 0 && !name.endsWith("/")) {
                    entries[name] = Entry(list.short(at + 10), packedSize, size, list.int(at + 42).toLong() and 0xFFFFFFFFL)
                }
                at = nameEnd + list.short(at + 30) + list.short(at + 32)
            }
            return ZipFile(source, entries)
        }

        private fun ByteArray.short(at: Int) = (this[at].toInt() and 0xFF) or (this[at + 1].toInt() and 0xFF shl 8)
        private fun ByteArray.int(at: Int) = short(at) or (short(at + 2) shl 16)
    }
}
