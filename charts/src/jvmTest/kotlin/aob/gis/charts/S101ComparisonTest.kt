package aob.gis.charts

import aob.gis.charts.Comparison.file
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** The same chart as in [S57ComparisonTest], written in S-101 by `tools/s101_sample.py`, has to give the same features. */
class S101ComparisonTest {
    private val base = file("101XX00TEST1.000")
    private val update = file("101XX00TEST1.001")

    @Test
    fun readsTheSameAsFromS57() {
        val cell = ChartCell.read(base, listOf(update))
        assertEquals("101XX00TEST1", cell.name)
        assertEquals("2", cell.edition)
        assertEquals(1, cell.update)
        assertEquals("20261224", cell.issued)
        assertEquals(20_000, cell.scale)
        assertEquals(0, cell.skipped)
        // S-57 has the scale in another place.
        val features = cell.features.map { feature -> feature.with(feature.type, feature.attributes.filterKeys { "DisplayScale" !in it }) }
        Comparison.assertSame("XX5TEST1.txt", features)
    }

    @Test
    fun changesTheChartOnlyWithTheUpdate() {
        val before = ChartCell.read(base)
        assertEquals(0, before.update)
        assertEquals(3, before.features.count { it.type == "WRECKS" })
        assertEquals("2", before.features.single { it["OBJNAM"] == "Fairway" }["COLPAT"])
    }

    @Test
    fun leavesOutLinesThatAreNotToBeDrawn() {
        val area = ChartCell.read(base, listOf(update)).features.single { it.type == "DEPARE" && it["DRVAL1"] == "0" }
        val isEastEdge = { line: DoubleArray -> (0 until line.size - 2 step 2).any { line[it] == 10.12 && line[it + 2] == 10.12 } }
        assertTrue(area.rings.any(isEastEdge))
        assertTrue(area.lines.none(isEastEdge))
    }

    @Test
    fun refusesWhatDoesNotFit() {
        assertFailsWith<ChartException> { S101.read(file("XX5TEST1.000")) }
        assertFailsWith<ChartException> { S101.read(base, listOf(file("XX5TEST1.001"))) }
        assertFailsWith<ChartException> { S101.read(base.copyOf(base.size / 2)) }
        // An update that is there already is left out.
        assertEquals(1, S101.read(base, listOf(update, update)).update)
        assertEquals("Update 1 of 101XX00TEST1 is missing", assertFailsWith<ChartException> { S101.read(base, listOf(withEdition("2.3"))) }.message)
        assertTrue("edition 3" in assertFailsWith<ChartException> { S101.read(base, listOf(withEdition("3.1"))) }.message!!)
    }

    private fun withEdition(text: String): ByteArray {
        val content = String(update, Charsets.ISO_8859_1)
        return content.replaceFirst("\u001F2.1\u001F", "\u001F$text\u001F").toByteArray(Charsets.ISO_8859_1)
    }

    @Test
    fun hasWordsForNamesThatS57DoesNotHave() {
        assertEquals("Virtual AIS aid to navigation", ChartNames.type("VirtualAISAidToNavigation"))
        assertEquals("Mooring area", ChartNames.type("MooringArea"))
        assertEquals("Buoy, lateral", ChartNames.type("BOYLAT"))
        assertEquals("yes", ChartNames.value("majorLight", "1"))
    }

    @Test
    fun neverFailsInAnotherWayForDamagedFiles() {
        Comparison.readDamaged(base) { S101.read(it) }
        Comparison.readDamaged(update) { S101.read(base, listOf(it)) }
    }
}
