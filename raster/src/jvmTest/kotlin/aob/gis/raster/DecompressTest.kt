package aob.gis.raster

import java.io.ByteArrayOutputStream
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertFailsWith

class DecompressTest {
    private val random = Random(5)
    private val inputs = listOf(
        ByteArray(0),
        byteArrayOf(1),
        ByteArray(100_000),
        random.nextBytes(70_000),
        ByteArray(300_000) { (it / 7 % 50 * (it / 1000)).toByte() },
        ByteArray(200_000) { (random.nextInt(4) * random.nextInt(4)).toByte() },
    )

    @Test
    fun inflatesWhatJavaDeflates() {
        for (input in inputs) for (level in 0..9) {
            for (strategy in listOf(Deflater.DEFAULT_STRATEGY, Deflater.HUFFMAN_ONLY, Deflater.FILTERED)) {
                val deflater = Deflater(level).apply { setStrategy(strategy) }
                val packed = ByteArrayOutputStream().also { out -> DeflaterOutputStream(out, deflater).use { it.write(input) } }
                assertContentEquals(input, Decompress.deflate(packed.toByteArray(), input.size), "level $level, ${input.size} bytes")
            }
        }
    }

    @Test
    fun damagedDataNeverHangsOrLeavesTheBuffer() {
        val packed = ByteArrayOutputStream().also { out -> DeflaterOutputStream(out).use { it.write(inputs[4]) } }.toByteArray()
        repeat(100) {
            val damaged = packed.copyOf()
            repeat(5) { damaged[random.nextInt(2, damaged.size)] = random.nextInt().toByte() }
            for (method in listOf(Decompress::deflate, Decompress::lzw, Decompress::packBits)) {
                try {
                    method(damaged, 300_000)
                } catch (_: RasterException) {
                }
            }
        }
        assertFailsWith<RasterException> { Decompress.deflate(byteArrayOf(0x78, 0x9C.toByte(), 7), 10) }
    }
}
