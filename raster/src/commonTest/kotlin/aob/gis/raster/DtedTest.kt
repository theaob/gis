package aob.gis.raster

import aob.gis.map.PixelImage
import kotlin.math.abs
import kotlin.math.floor
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DtedTest {
    /** A DTED file of one square degree. A height of null is unknown. */
    private fun dted(
        west: Int, south: Int, columns: Int = 121, rows: Int = 121, leaveOut: Set<Int> = emptySet(),
        twosComplement: Boolean = false, height: (column: Int, row: Int) -> Int?,
    ): ByteArray {
        fun angle(degrees: Int, letters: String) =
            abs(degrees).toString().padStart(3, '0') + "0000" + letters[if (degrees < 0) 1 else 0]
        fun four(number: Int) = number.toString().padStart(4, '0')
        val header = "UHL1" + angle(west, "EW") + angle(south, "NS") + four(36000 / (columns - 1)) +
            four(36000 / (rows - 1)) + "NA  U  " + " ".repeat(12) + four(columns) + four(rows)
        val bytes = ArrayList<Byte>()
        header.padEnd(80 + 648 + 2700).forEach { bytes += it.code.toByte() }
        fun short(value: Int) { bytes += (value shr 8).toByte(); bytes += value.toByte() }
        for (column in 0 until columns) {
            if (column in leaveOut) continue
            short(0xAA00); short(column); short(column); short(0)
            for (row in 0 until rows) {
                val value = height(column, row) ?: -32767
                short(if (value >= 0) value else if (twosComplement) value else -value or 0x8000)
            }
            short(0); short(0)
        }
        return bytes.toByteArray()
    }

    private fun open(vararg files: ByteArray) =
        DtedSource(files.map { await { DtedFile.open(MemorySource(it)) } })

    private fun DtedSource.height(longitude: Double, latitude: Double) = await { heightAt(longitude, latitude) }

    /** The colour at a place, on one zoom level. */
    private fun DtedSource.pixel(longitude: Double, latitude: Double, zoom: Int = grid.maxZoom): Int {
        val pixel = 180.0 / 256 / (1 shl zoom)
        val x = floor((longitude + 180) / pixel).toInt()
        val y = floor((90 - latitude) / pixel).toInt()
        val image = await { load(zoom, x / 256, y / 256) } as PixelImage?
        return image?.pixels?.get(y % 256 * 256 + x % 256) ?: 0
    }

    @Test
    fun readsTheDescription() {
        val file = open(dted(-71, -34, columns = 61) { _, _ -> 0 }).files[0]
        assertEquals(listOf(-71.0, -34.0, -70.0, -33.0), with(file.area) { listOf(minX, minY, maxX, maxY) })
        assertEquals(listOf(61, 121, 0), listOf(file.columns, file.rows, file.level))
        assertEquals('U', file.security)
    }

    @Test
    fun columnsGoEastAndRowsGoNorth() {
        val source = open(dted(29, 40) { column, row -> column * 10 + row })
        assertEquals(0.0, source.height(29.0, 40.0))
        assertEquals(1200.0, source.height(30.0, 40.0))
        assertEquals(120.0, source.height(29.0, 41.0))
        assertEquals(1320.0, source.height(30.0, 41.0))
        assertEquals(605.0 + 60.5, assertNotNull(source.height(29 + 60.5 / 120, 40 + 60.5 / 120)), 1e-3)
        assertNull(source.height(28.9, 40.5))
        assertNull(source.height(29.5, 41.1))
    }

    @Test
    fun readsHeightsBelowTheSea() {
        val expected = -430.0
        assertEquals(expected, open(dted(35, 31) { _, _ -> -430 }).height(35.5, 31.5))
        assertEquals(expected, open(dted(35, 31, twosComplement = true) { _, _ -> -430 }).height(35.5, 31.5))
    }

    @Test
    fun unknownHeightsStayEmpty() {
        val source = open(dted(10, 50) { column, _ -> if (column < 60) null else 100 })
        assertNull(source.height(10.2, 50.5))
        assertEquals(100.0, source.height(10.8, 50.5))
        assertEquals(0, source.pixel(10.2, 50.5))
        for (zoom in 3..source.grid.maxZoom) assertEquals(0xFF, source.pixel(10.8, 50.5, zoom) ushr 24, "zoom $zoom")
    }

    @Test
    fun aCoarseFileFillsTheGapsOfAFineOne() {
        val fine = dted(10, 50, columns = 301, rows = 301) { column, _ -> if (column < 150) null else 200 }
        val source = open(dted(10, 50) { _, _ -> 100 }, fine)
        assertEquals(100.0, source.height(10.2, 50.5))
        assertEquals(200.0, source.height(10.8, 50.5))
    }

    @Test
    fun columnsCanBeLeftOut() {
        val source = open(dted(10, 50, leaveOut = (0..30).toSet() + 90) { column, _ -> column })
        assertNull(source.height(10.1, 50.5))
        assertEquals(60.0, source.height(10.5, 50.5))
        assertEquals(100.0, assertNotNull(source.height(10 + 100 / 120.0, 50.5)), 1e-3)
    }

    @Test
    fun neighboursMeetWithoutASeam() {
        // One slope over two files, seen on every zoom level.
        val source = open(dted(-1, 10) { column, _ -> column * 8 }, dted(0, 10) { column, _ -> 960 + column * 8 })
        source.style = HeightStyle.gray(0.0, 1920.0)
        for (zoom in 2..source.grid.maxZoom) {
            val pixel = 180.0 / 256 / (1 shl zoom)
            val west = source.pixel(-pixel / 2, 10.5, zoom) and 0xFF
            val east = source.pixel(pixel / 2, 10.5, zoom) and 0xFF
            assertEquals(127.5, west + (east - west) / 2.0, 1.5, "zoom $zoom")
        }
    }

    @Test
    fun theSunShinesFromTheNorthWest() {
        fun shade(height: (Int, Int) -> Int) =
            open(dted(10, 0, height = height)).also { it.style = HeightStyle(listOf(0.0 to 0x808080), shading = 1f) }.pixel(10.5, 0.5) and 0xFF
        val flat = shade { _, _ -> 500 }
        assertEquals(0x80, flat)
        assertTrue(shade { column, _ -> column * 100 } > flat, "a slope that faces west")
        assertTrue(shade { column, _ -> 12000 - column * 100 } < flat, "a slope that faces east")
        assertTrue(shade { _, row -> 12000 - row * 100 } > flat, "a slope that faces north")
        assertTrue(shade { _, row -> row * 100 } < flat, "a slope that faces south")
    }

    @Test
    fun shadingAloneLeavesFlatLandClear() {
        val source = open(dted(10, 0) { _, _ -> 500 })
        source.style = HeightStyle.SHADING
        assertEquals(0, source.pixel(10.5, 0.5))
    }

    @Test
    fun findsTheRangeOfHeights() {
        val source = open(dted(10, 0) { column, _ -> column * 10 }, dted(20, 0) { _, _ -> null })
        assertEquals(0.0..1200.0, await { source.heightRange() })
        assertNull(await { open(dted(20, 0) { _, _ -> null }).heightRange() })
    }

    @Test
    fun colorsAreMixedBetweenHeights() {
        val style = HeightStyle(listOf(0.0 to 0x000000, 100.0 to 0xFF0080))
        assertEquals(0x800040, style.colorAt(50.0))
        assertEquals(0x000000, style.colorAt(-10.0))
        assertEquals(0xFF0080, style.colorAt(1000.0))
    }

    @Test
    fun explainsWhatItCannotRead() {
        assertContains(assertFailsWith<RasterException> { open(ByteArray(5000)) }.message!!, "not a DTED file")
        assertContains(assertFailsWith<RasterException> { open(ByteArray(10)) }.message!!, "not a DTED file")
        val damaged = dted(10, 50) { _, _ -> 5 }.also { it[3428 + 60 * 254] = 0 }
        assertContains(assertFailsWith<RasterException> { open(damaged).height(10.5, 50.5) }.message!!, "damaged")
    }
}
