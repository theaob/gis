package aob.gis.charts

import aob.gis.map.MapScene
import aob.gis.map.MapView
import aob.gis.map.MovingItems
import aob.gis.map.PictureMark
import aob.gis.map.TextMark
import aob.gis.projection.WebMercator
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ChartLayerTest {
    private fun square(type: String, west: Double, east: Double, vararg attributes: Pair<String, String>): ChartFeature {
        val ring = doubleArrayOf(west, 50.0, east, 50.0, east, 50.1, west, 50.1, west, 50.0)
        return ChartFeature(type, mapOf(*attributes), ChartGeometry.AREA, lines = listOf(ring), rings = listOf(ring))
    }

    private fun buoy(x: Double, name: String) = ChartFeature("BOYLAT", mapOf("OBJNAM" to name, "BOYSHP" to "1"), ChartGeometry.POINT, doubleArrayOf(x, 50.05))
    private fun cell(name: String, scale: Int, vararg features: ChartFeature) = ChartCell(name, "1", 0, "", scale, features.toList(), 0, emptyList())

    private val harbour = cell("HARBOUR", 20_000, square("M_COVR", 10.0, 10.1, "CATCOV" to "1"), square("DEPARE", 10.0, 10.1, "DRVAL1" to "5", "DRVAL2" to "10"), buoy(10.05, "Inner"))
    private val coast = cell(
        "COAST", 90_000, square("M_COVR", 10.0, 10.3, "CATCOV" to "1"), square("DEPARE", 10.0, 10.3, "DRVAL1" to "0", "DRVAL2" to "20"),
        buoy(10.06, "Hidden"), buoy(10.15, "Outer"),
        ChartFeature("SOUNDG", emptyMap(), ChartGeometry.SOUNDINGS, doubleArrayOf(10.15, 50.02, 10.15001, 50.02), doubleArrayOf(9.0, 7.0)),
    )
    private val scene = MapScene(MapView(WebMercator, 1000, 800), emptyList(), MovingItems(0))
    private val layer = ChartLayer().also { scene.addShapes(it.shapes) }

    private fun show(longitude: Double, metresPerPixel: Double) {
        scene.view.lookAt(longitude, 50.05, metresPerPixel)
        var steps = 0
        do layer.update(scene.view, 1000 * ++steps) while (layer.isWorking || steps < 3)
    }

    @Test
    fun hidesWhatAMoreDetailedChartCovers() {
        layer.cells = listOf(harbour, coast)
        show(10.1, 25.0)
        assertEquals(listOf(coast, harbour), layer.shownCells)
        val buoys = layer.shapes.marks.filterIsInstance<PictureMark>().map { it.longitude }.distinct().sorted()
        assertEquals(listOf(10.05, 10.15), buoys)
        // Of two soundings at almost the same place, the least depth is shown.
        assertEquals(listOf("7"), layer.shapes.marks.filterIsInstance<TextMark>().filter { it.latitude == 50.02 }.map { it.text })
    }

    @Test
    fun showsAFrameFromFarAway() {
        layer.cells = listOf(harbour)
        show(10.1, 2_000.0)
        assertEquals(emptyList(), layer.shownCells)
        assertEquals(1, layer.shapes.ids.size)
        layer.cells = emptyList()
        show(10.1, 2_000.0)
        assertEquals(0, layer.shapes.ids.size)
        assertEquals(0, layer.shapes.marks.size)
    }

    @Test
    fun findsWhatIsUnderAClick() {
        layer.cells = listOf(harbour, coast)
        show(10.05, 25.0)
        val hits = layer.featuresAt(scene, 500f, 400f, 6f)
        assertEquals(listOf("BOYLAT", "DEPARE"), hits.map { it.feature.type })
        assertTrue(hits.all { it.cell === harbour })
        assertEquals("Inner", hits.first().feature["OBJNAM"])
    }
}
