package aob.gis.charts

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class PortrayalTest {
    private fun light(vararg attributes: Pair<String, String>) =
        ChartFeature("LIGHTS", mapOf(*attributes), ChartGeometry.POINT, doubleArrayOf(10.0, 50.0))

    private fun square(type: String, from: Double, to: Double, vararg attributes: Pair<String, String>): ChartFeature {
        val ring = doubleArrayOf(from, from, to, from, to, to, from, to, from, from)
        return ChartFeature(type, mapOf(*attributes), ChartGeometry.AREA, lines = listOf(ring), rings = listOf(ring))
    }

    private fun draw(settings: ChartSettings, vararg features: ChartFeature): DrawnCell {
        val portrayal = Portrayal(ChartCell("TEST", "1", 0, "", 20_000, features.toList(), 0, emptyList()), settings)
        portrayal.steps().forEach { _ -> }
        return portrayal.result()
    }

    @Test
    fun neverShowsMoreWaterThanThereIs() {
        assertEquals("4" to "9", Portrayal.depthParts(4.99, inFeet = false))
        assertEquals("4" to "", Portrayal.depthParts(4.0, inFeet = false))
        // A number that the computer can't store exactly.
        assertEquals("8" to "2", Portrayal.depthParts(8.2, inFeet = false))
        assertEquals("35" to "", Portrayal.depthParts(35.9, inFeet = false))
        assertEquals("0" to "6", Portrayal.depthParts(-0.6, inFeet = false))
        assertEquals("32" to "", Portrayal.depthParts(10.0, inFeet = true))
    }

    @Test
    fun describesLights() {
        val white = light("LITCHR" to "2", "SIGGRP" to "(3)", "SIGPER" to "10.0", "COLOUR" to "1", "HEIGHT" to "25", "VALNMR" to "12")
        assertEquals("Fl(3).10s 25m 12M", Portrayal.lightText(white, listOf(white)))
        val red = light("COLOUR" to "3", "VALNMR" to "14.5")
        assertEquals("Fl(3)WR.10s 25m 14.5M", Portrayal.lightText(white, listOf(white, red)))
        val single = light("LITCHR" to "7", "SIGGRP" to "(1)", "SIGPER" to "04.0", "COLOUR" to "4")
        assertEquals("IsoG.4s", Portrayal.lightText(single, listOf(single)))
    }

    @Test
    fun coloursTheWaterByTheSafetyDepth() {
        val water = square("DEPARE", 0.0, 1.0, "DRVAL1" to "10", "DRVAL2" to "20")
        val day = ChartColors.of(ChartPalette.DAY)
        fun color(safety: Double) = draw(ChartSettings(safetyDepth = safety), water).shapes.first().shape.style.fillRgb
        assertEquals(day.medium, color(10.0))
        assertEquals(day.shallow, color(12.0))
    }

    @Test
    fun showsLessWithLessDetail() {
        val features = arrayOf(
            square("LNDARE", 0.0, 1.0), light("COLOUR" to "3"),
            ChartFeature("SOUNDG", emptyMap(), ChartGeometry.SOUNDINGS, doubleArrayOf(0.5, 0.5), doubleArrayOf(7.0)),
        )
        val (base, standard, all) = ChartDetail.entries.map { draw(ChartSettings(detail = it), *features) }
        // The inside of the land and its coast.
        assertEquals(listOf(2, 2, 2), listOf(base, standard, all).map { it.shapes.size })
        assertEquals(0, base.marks.size)
        assertTrue(standard.marks.isNotEmpty())
        assertEquals(listOf(0, 0, 1), listOf(base, standard, all).map { it.soundings.size })
    }

    @Test
    fun knowsWhatIsInsideAnArea() {
        val area = ChartFeature(
            "DEPARE", emptyMap(), ChartGeometry.AREA,
            rings = listOf(doubleArrayOf(0.0, 0.0, 4.0, 0.0, 4.0, 4.0, 0.0, 4.0), doubleArrayOf(1.0, 1.0, 3.0, 1.0, 3.0, 3.0, 1.0, 3.0)),
        )
        assertTrue(area.contains(0.5, 2.0))
        assertTrue(!area.contains(2.0, 2.0))
        val (x, y) = area.middle
        assertTrue(area.contains(x, y))
    }

    @Test
    fun refusesDepthsInTheWrongOrder() {
        assertFailsWith<IllegalArgumentException> { ChartSettings(safetyDepth = 40.0) }
    }
}
