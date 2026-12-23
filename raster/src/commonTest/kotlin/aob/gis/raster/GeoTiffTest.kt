package aob.gis.raster

import aob.gis.map.PixelImage
import aob.gis.projection.Equirectangular
import aob.gis.projection.WebMercator
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class GeoTiffTest {
    private fun open(bytes: ByteArray) = await { GeoTiffSource.open(MemorySource(bytes)) }

    private fun GeoTiffSource.pixels(zoom: Int = grid.maxZoom, column: Int = 0, row: Int = 0): PixelImage =
        assertNotNull(await { load(zoom, column, row) }) as PixelImage

    private fun PixelImage.at(x: Int, y: Int) = pixels[y * width + x]

    private fun rgb(red: Int, green: Int, blue: Int) = red or (green shl 8) or (blue shl 16) or (0xFF shl 24)

    /** The formula in tools/geotiff_samples.py. */
    private fun noise(x: Int, y: Int) = (x * 7919 + y * 104729) % 251
    private fun sample(x: Int, y: Int) = rgb(x * 5, y * 6, noise(x, y))

    private fun PixelImage.check(expected: (Int, Int) -> Int) {
        for (y in 0 until 40) for (x in 0 until 48) assertEquals(expected(x, y), at(x, y), "pixel $x, $y")
        assertEquals(0, at(48, 0))
        assertEquals(0, at(0, 40))
    }

    @Test
    fun readsTilesWithDeflateAndPredictor() {
        val source = open(GeoTiffSamples.DEFLATE_TILED_UTM)
        assertEquals("UTM 35N", source.grid.projection.name)
        assertEquals(500000.0, source.grid.area.minX)
        assertEquals(4600000.0 - 400, source.grid.area.minY)
        assertEquals(10.0, source.grid.tileMetres(source.grid.maxZoom) / 256)
        source.pixels().check(::sample)
    }

    @Test
    fun readsStripsWithLzwInDegrees() {
        val source = open(GeoTiffSamples.LZW_STRIP_DEGREES)
        assertEquals(Equirectangular, source.grid.projection)
        assertEquals(20.0, source.grid.area.minX / Equirectangular.METRES_PER_DEGREE, 1e-9)
        assertEquals(50.0, source.grid.area.maxY / Equirectangular.METRES_PER_DEGREE, 1e-9)
        assertEquals(32.0, source.grid.area.maxX / Equirectangular.METRES_PER_DEGREE, 1e-9)
        source.pixels().check(::sample)
    }

    @Test
    fun readsPalettes() = open(GeoTiffSamples.PACKBITS_PALETTE).pixels().check { x, y ->
        rgb(if ((x / 4 + y / 4) % 3 == 0) 255 else 0, if ((x / 4 + y / 4) % 3 == 1) 255 else 0, if ((x / 4 + y / 4) % 3 == 2) 255 else 0)
    }

    @Test
    fun readsBigEndianBigTiffAndLeavesNoDataClear() = open(GeoTiffSamples.GRAY_NODATA_BIG_ENDIAN).pixels().check { x, y ->
        val gray = noise(x, y)
        if (gray == 7) 0 else rgb(gray, gray, gray)
    }

    @Test
    fun readsSeparateColoursWithAlpha() = open(GeoTiffSamples.ALPHA_PLANAR).pixels().check { x, y ->
        if (x < 24) sample(x, y) else 0
    }

    @Test
    fun readsOneBitPictures() = open(GeoTiffSamples.ONE_BIT).pixels().check { x, y ->
        if ((x + y) % 2 == 1) rgb(255, 255, 255) else rgb(0, 0, 0)
    }

    @Test
    fun aFileOutsideTheTileIsClear() {
        val source = open(GeoTiffSamples.DEFLATE_TILED_UTM)
        assertNull(await { source.load(source.grid.maxZoom, 5, 5) })
    }

    @Test
    fun explainsWhatItCannotRead() {
        assertContains(assertFailsWith<RasterException> { open(GeoTiffSamples.UNKNOWN_CRS) }.message!!, "EPSG:2154")
        assertContains(assertFailsWith<RasterException> { open(ByteArray(100)) }.message!!, "not a TIFF")
        val cut = GeoTiffSamples.LZW_STRIP_DEGREES.copyOf(200)
        assertFailsWith<RasterException> { open(cut) }
    }

    @Test
    fun aGivenProjectionReplacesAnUnknownOne() {
        val source = await { GeoTiffSource.open(MemorySource(GeoTiffSamples.UNKNOWN_CRS), WebMercator) }
        assertEquals(WebMercator, source.grid.projection)
        assertEquals(48.0, source.grid.area.width)
    }

    @Test
    fun aTileOfALargePictureAveragesItsPixels() {
        // 1024 x 512 gray pixels without compression, in columns of 0 and 200.
        val source = open(uncompressed(1024, 512) { x, _ -> if (x % 2 == 0) 0 else 200 })
        assertEquals(2, source.grid.maxZoom)
        val small = source.pixels(zoom = 0)
        assertEquals(rgb(100, 100, 100), small.at(10, 10))
        assertEquals(0, small.at(10, 200))
        assertEquals(rgb(200, 200, 200), source.pixels(2, 3, 1).at(255, 255))
        assertEquals(1024 to 512, source.width to source.height)
    }

    /** A little-endian TIFF in Web Mercator with one strip and pixels of one metre. */
    private fun uncompressed(width: Int, height: Int, value: (Int, Int) -> Int): ByteArray {
        val bytes = ArrayList<Byte>()
        fun short(v: Int) { bytes += v.toByte(); bytes += (v shr 8).toByte() }
        fun int(v: Int) { short(v); short(v shr 16) }
        fun double(v: Double) { val b = v.toRawBits(); int(b.toInt()); int((b shr 32).toInt()) }
        val entries = 12
        val end = 8 + 2 + entries * 12 + 4
        short(0x4949); short(42); int(8); short(entries)
        fun entry(tag: Int, type: Int, count: Int, v: Int) { short(tag); short(type); int(count); int(v) }
        entry(256, 4, 1, width)
        entry(257, 4, 1, height)
        entry(258, 3, 1, 8)
        entry(259, 3, 1, 1)
        entry(262, 3, 1, 1)
        entry(273, 4, 1, end + 24 + 48 + 24)
        entry(277, 3, 1, 1)
        entry(278, 4, 1, height)
        entry(279, 4, 1, width * height)
        entry(33550, 12, 3, end)
        entry(33922, 12, 6, end + 24)
        entry(34735, 3, 12, end + 72)
        int(0)
        double(1.0); double(1.0); double(0.0)
        repeat(6) { double(0.0) }
        for (key in intArrayOf(1, 1, 0, 2, 1024, 0, 1, 1, 3072, 0, 1, 3857)) short(key)
        for (y in 0 until height) for (x in 0 until width) bytes += value(x, y).toByte()
        return bytes.toByteArray()
    }
}
