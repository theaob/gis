package aob.gis.raster

import aob.gis.geometry.Bounds
import aob.gis.map.PixelImage
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The files come from tools/s102_sample.py. The depths in the text were read by h5py. */
class DepthGridTest {
    private val bytes = resource("/depths.h5")
    private val expected = resource("/depths.txt").decodeToString().trim().lines().map { line -> line.split(" ").map { it.toFloatOrNull() } }
    private val grid = await { DepthGrid.open(MemorySource(bytes)) }

    private fun resource(name: String) = assertNotNull(javaClass.getResourceAsStream(name)).readBytes()

    @Test
    fun readsTheSameDepthsAsTheLibraryOfHdf5() {
        assertEquals(listOf(expected[0].size, expected.size), listOf(grid.columns, grid.rows))
        assertEquals(4326, grid.epsg)
        assertEquals(23, grid.verticalDatum)
        near(Bounds(10.0, 50.0, 10.12, 50.07), grid.bounds)
        val source = DepthSource(listOf(grid))
        for ((row, depths) in expected.withIndex()) for ((column, depth) in depths.withIndex()) {
            val found = await { source.depthAt(10 + (column + 0.5) * 0.0025, 50 + (row + 0.5) * 0.0025) }
            assertEquals(depth, found?.toFloat(), "row $row, column $column")
        }
        assertNull(await { source.depthAt(9.99, 50.01) })
        assertNull(await { source.depthAt(10.01, 50.0701) })
    }

    private fun near(expected: Bounds, found: Bounds) {
        val pairs = listOf(expected.minX to found.minX, expected.minY to found.minY, expected.maxX to found.maxX, expected.maxY to found.maxY)
        for ((a, b) in pairs) assertEquals(a, b, 1e-6)
    }

    @Test
    fun showsTheLeastDepthWhenZoomedOut() {
        // Each depth gets a colour of its own, so the picture tells it.
        val source = DepthSource(listOf(grid), HeightStyle(listOf(-51.2 to 0x000000, 0.0 to 0x0000FF), shading = 0f))
        val finest = source.grid.maxZoom
        assertEquals(0, finest)
        val image = await { source.load(0, 0, 0) } as PixelImage
        for (row in expected.indices) for (column in expected[0].indices) {
            // The first row of the picture is in the north.
            val color = image.pixels[(expected.lastIndex - row) * 256 + column]
            val depth = expected[row][column]
            if (depth == null) assertEquals(0, color) else assertEquals(255 - depth * 5, (color ushr 16 and 0xFF).toFloat(), 1.5f)
        }
        val least = expected.flatten().filterNotNull().min()
        assertEquals(-least, grid.overview.filterNot { it.isNaN() }.max())
    }

    @Test
    fun colorsNeverShowMoreWaterThanThereIs() {
        val style = DepthSource.bands(listOf(Double.NEGATIVE_INFINITY to 1, 0.0 to 2, 5.0 to 3, 10.0 to 4, 10.0 to 5, 30.0 to 6), shading = 0f)
        fun colorOf(depth: Double) = style.pixel(-depth.toFloat(), 0.0, 0.0, 1.0) ushr 16 and 0xFF
        val found = listOf(-3.0, -0.01, 0.1, 4.99, 5.1, 9.99, 10.1, 29.9, 30.1, 4000.0).map(::colorOf)
        assertEquals(listOf(1, 1, 2, 2, 3, 3, 5, 5, 6, 6), found)
        assertEquals(7, DepthSource.bands(listOf(0.0 to 7), shading = 0f).colorAt(-20.0))
    }

    @Test
    fun explainsWhatItCannotRead() {
        assertFailsWith<RasterException> { await { DepthGrid.open(MemorySource(ByteArray(500))) } }
        assertFailsWith<RasterException> { await { DepthGrid.open(MemorySource(bytes.copyOf(bytes.size / 2))) } }
        val random = Random(1)
        var read = 0
        repeat(2000) {
            val damaged = bytes.copyOf()
            repeat(3) { damaged[random.nextInt(damaged.size)] = random.nextInt().toByte() }
            try {
                await { DepthSource(listOf(DepthGrid.open(MemorySource(damaged)))).load(0, 0, 0) }
                read++
            } catch (_: RasterException) {
                // Any other exception is a mistake.
            }
        }
        assertTrue(read < 2000)
    }
}
