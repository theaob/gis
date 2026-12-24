package aob.gis.raster

import aob.gis.map.PixelImage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class DtedPackTest {
    private val asked = ArrayList<String>()

    /** Land in the square from 5 to 10 degrees east and 45 to 50 degrees north, in all three sizes. */
    private fun pack(height: (column: Int, row: Int, factor: Int) -> Int = { column, row, factor -> (column + 2 * row) * factor }) =
        mapOf(
            "overview" to "DTEDPACK1".encodeToByteArray() + (0 until 36 * 72).map { square ->
                if (square == LAND) part(packed(39, 39) { column, row -> height(column, row, 16) }) else ByteArray(4)
            }.reduce(ByteArray::plus),
            "4/${LAND / 6}" to (0 until 6).map { square ->
                if (square == LAND % 6) part(packed(151, 151) { column, row -> height(column, row, 4) }) else ByteArray(4)
            }.reduce(ByteArray::plus),
            "1/$LAND" to packed(601, 601) { column, row -> height(column, row, 1) },
        )

    private suspend fun open(files: Map<String, ByteArray>) = DtedPack.open { path ->
        asked += path
        files[path] ?: throw RasterException("$path is missing")
    }

    @Test
    fun givesTheHeightsOfLandAndSea() = await {
        val source = DtedSource(open(pack()).files)
        // Columns count from the west and rows from the north.
        assertEquals(120.0 + 2 * 240, source.heightAt(6.0, 48.0))
        assertEquals(0.0, source.heightAt(5.0, 50.0))
        assertEquals(600.0 + 2 * 600, source.heightAt(9.9999999999, 45.0)!!, 0.001)
        assertEquals(480.5, source.heightAt(5 + 0.5 / 120, 48.0)!!, 0.001)
        assertEquals(0.0, source.heightAt(-150.0, 0.0))
        assertEquals(0.0, source.heightAt(10.0, -89.9))
        assertEquals(listOf("overview", "1/$LAND"), asked)
    }

    @Test
    fun loadsOnlyTheDetailThatTheMapShows() = await {
        val source = DtedSource(open(pack()).files)
        assertNotNull(source.load(0, 1, 0))
        assertNotNull(source.load(2, 4, 1))
        assertEquals(listOf("overview"), asked)
        assertNotNull(source.load(4, 16, 3))
        assertEquals(listOf("overview", "4/${LAND / 6}"), asked)
        assertNotNull(source.load(7, 132, 30))
        assertEquals(listOf("overview", "4/${LAND / 6}", "1/$LAND"), asked)
        // The sea needs no file.
        assertNotNull(source.load(7, 0, 63))
        assertEquals(3, asked.size)
    }

    @Test
    fun makesSmallerCopiesFromTheNextFinerOne() = await {
        val file = open(pack { _, _, factor -> 100 * factor }).files[LAND]
        for ((factor, height) in listOf(1 to 100, 2 to 100, 4 to 400, 8 to 400, 16 to 1600, 64 to 1600)) {
            val reduction = DtedFile.Reduction(file.columns, file.rows, factor)
            val heights = file.read(reduction, 0, reduction.columns)
            assertEquals(reduction.columns * reduction.rows, heights.size)
            assertEquals(setOf(height), heights.map { it.toInt() }.toSet(), "$factor")
        }
    }

    @Test
    fun canLeaveTheSeaClear() = await {
        val source = DtedSource(open(pack { column, _, _ -> if (column < 2) 0 else 50 }).files)
        assertNotNull(source.load(7, 0, 63))
        source.isSeaClear = true
        assertNull(source.load(7, 0, 63))
        val coast = source.load(7, 131, 30) as PixelImage
        assertEquals(0, coast.pixels[128 * 256])
        assertNotEquals(0, coast.pixels[128 * 256 + 255])
    }

    @Test
    fun triesAgainAfterAFileDidNotArrive() = await {
        val files = pack().toMutableMap()
        val land = files.remove("1/$LAND")!!
        val source = DtedSource(open(files).files)
        assertFailsWith<RasterException> { source.heightAt(6.0, 48.0) }
        files["1/$LAND"] = land
        assertEquals(600.0, source.heightAt(6.0, 48.0))
    }

    @Test
    fun refusesOtherFiles() = await {
        assertFailsWith<RasterException> { DtedPack.open { "<html>Not found</html>".encodeToByteArray() } }
        assertFailsWith<RasterException> { DtedPack.open { "DTEDPACK1".encodeToByteArray() } }
        Unit
    }

    private companion object {
        const val LAND = 27 * 72 + 37

        fun part(bytes: ByteArray) = ByteArray(4) { (bytes.size ushr (24 - 8 * it)).toByte() } + bytes

        /** Without real compression: Deflate also has blocks of plain bytes. */
        fun packed(columns: Int, rows: Int, height: (Int, Int) -> Int): ByteArray {
            val coded = IntArray(columns * rows) { at ->
                val x = at % columns
                val y = at / columns
                val expected = when {
                    at == 0 -> 0
                    y == 0 -> height(x - 1, y)
                    x == 0 -> height(x, y - 1)
                    else -> {
                        val west = height(x - 1, y)
                        val north = height(x, y - 1)
                        val corner = height(x - 1, y - 1)
                        if (corner >= maxOf(west, north)) minOf(west, north)
                        else if (corner <= minOf(west, north)) maxOf(west, north)
                        else west + north - corner
                    }
                }
                val difference = height(x, y) - expected
                (difference shl 1) xor (difference shr 31)
            }
            val data = ByteArray(2 * coded.size) {
                (if (it < coded.size) coded[it] ushr 8 else coded[it - coded.size]).toByte()
            }
            var result = byteArrayOf(0x78, 1)
            for (start in data.indices step 65535) {
                val size = minOf(65535, data.size - start)
                val isLast = if (start + size == data.size) 1 else 0
                val header = listOf(isLast, size, size ushr 8, size.inv(), size.inv() ushr 8)
                result += ByteArray(5) { header[it].toByte() } + data.copyOfRange(start, start + size)
            }
            return result
        }
    }
}
