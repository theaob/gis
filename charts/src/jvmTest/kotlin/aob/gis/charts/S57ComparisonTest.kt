package aob.gis.charts

import aob.gis.charts.Comparison.file
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** Compares with what GDAL reads. The files come from `tools/s57_sample.py` and `tools/s57_expected.py`. */
class S57ComparisonTest {
    @Test
    fun readsAChartWithItsUpdateAsGdalDoes() {
        val cell = S57.read(file("XX5TEST1.000"), listOf(file("XX5TEST1.001")))
        assertEquals("XX5TEST1", cell.name)
        assertEquals("2", cell.edition)
        assertEquals(1, cell.update)
        assertEquals("20261224", cell.issued)
        assertEquals(20_000, cell.scale)
        assertEquals(0, cell.skipped)
        Comparison.assertSame("XX5TEST1.txt", cell.features)
    }

    @Test
    fun changesTheChartOnlyWithTheUpdate() {
        val before = S57.read(file("XX5TEST1.000"))
        assertEquals(0, before.update)
        assertEquals(3, before.features.count { it.type == "WRECKS" })
        assertTrue(before.features.any { it["OBJNAM"] == "Fairway" })
    }

    @Test
    fun refusesWhatDoesNotFit() {
        val base = file("XX5TEST1.000")
        val update = file("XX5TEST1.001")
        assertFailsWith<ChartException> { S57.read(byteArrayOf(1, 2, 3)) }
        assertFailsWith<ChartException> { S57.read("This is a text and not a nautical chart at all.".encodeToByteArray()) }
        assertFailsWith<ChartException> { S57.read(base.copyOf(base.size / 2)) }
        // An update that is there already is left out.
        assertEquals(1, S57.read(base, listOf(update, update)).update)
        val later = update.copyOf()
        val number = String(later, Charsets.ISO_8859_1).indexOf("XX5TEST1.001") + 15
        later[number] = '3'.code.toByte()
        assertEquals("Update 1 of XX5TEST1 is missing", assertFailsWith<ChartException> { S57.read(base, listOf(later)) }.message)
    }

    @Test
    fun neverFailsInAnotherWayForDamagedFiles() {
        Comparison.readDamaged(file("XX5TEST1.000")) { S57.read(it) }
    }
}
