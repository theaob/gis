package aob.gis.raster

import java.io.File
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.StandardOpenOption

/** A file on disk. Close it when the map no longer shows it. */
public class FileSource(file: File) : ByteSource, AutoCloseable {
    private val channel = FileChannel.open(file.toPath(), StandardOpenOption.READ)
    override val size: Long = channel.size()

    override suspend fun read(offset: Long, length: Int): ByteArray {
        checkRange(offset, length)
        val buffer = ByteBuffer.allocate(length)
        while (buffer.hasRemaining()) {
            if (channel.read(buffer, offset + buffer.position()) < 0) throw RasterException("The file became shorter")
        }
        return buffer.array()
    }

    override fun close(): Unit = channel.close()
}
