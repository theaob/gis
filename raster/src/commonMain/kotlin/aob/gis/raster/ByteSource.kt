package aob.gis.raster

/** A file, or anything else that can be read in pieces. Map files are often too large for memory. */
public interface ByteSource {
    public val size: Long

    /**
     * Reads exactly [length] bytes. It may wait for them, but it must resume on the thread that
     * called it.
     */
    public suspend fun read(offset: Long, length: Int): ByteArray
}

/** A file that is already in memory. */
public class MemorySource(private val bytes: ByteArray) : ByteSource {
    override val size: Long get() = bytes.size.toLong()

    override suspend fun read(offset: Long, length: Int): ByteArray {
        checkRange(offset, length)
        return bytes.copyOfRange(offset.toInt(), offset.toInt() + length)
    }
}

/**
 * Reads whole chunks and keeps the last ones. Map files are read in many small pieces that lie close
 * together, and in a browser each separate read takes long.
 */
internal class BufferedSource(private val source: ByteSource, private val chunkSize: Int) : ByteSource {
    private val chunks = LinkedHashMap<Long, ByteArray>()
    override val size: Long get() = source.size

    override suspend fun read(offset: Long, length: Int): ByteArray {
        checkRange(offset, length)
        if (length > chunkSize) return source.read(offset, length)
        val result = ByteArray(length)
        var filled = 0
        while (filled < length) {
            val at = offset + filled
            val chunk = chunk(at / chunkSize)
            val from = (at % chunkSize).toInt()
            val count = minOf(length - filled, chunk.size - from)
            chunk.copyInto(result, filled, from, from + count)
            filled += count
        }
        return result
    }

    private suspend fun chunk(number: Long): ByteArray {
        val start = number * chunkSize
        val chunk = chunks.remove(number) ?: source.read(start, minOf(chunkSize.toLong(), size - start).toInt())
        chunks[number] = chunk
        while (chunks.size > CHUNKS) chunks.remove(chunks.keys.first())
        return chunk
    }

    private companion object {
        const val CHUNKS = 32
    }
}

internal fun ByteSource.checkRange(offset: Long, length: Int) {
    if (offset < 0 || length < 0 || offset > size - length) {
        throw RasterException("The file is damaged or incomplete: it refers to a place after its end")
    }
}
