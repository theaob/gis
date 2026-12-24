package aob.gis.drawing

import aob.gis.map.EllipseForm
import aob.gis.map.LineForm
import aob.gis.map.MapScene
import aob.gis.map.MapView
import aob.gis.map.MovingItems
import aob.gis.map.PolygonForm
import aob.gis.projection.Equirectangular
import aob.gis.projection.LambertCylindrical
import aob.gis.projection.PolarStereographic
import aob.gis.projection.TransverseMercator
import aob.gis.projection.WebMercator
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MeasureToolTest {
    private val scene = MapScene(MapView(WebMercator, 1000, 800), emptyList(), MovingItems(0))
    private val tool = MeasureTool(scene, null)
    private val editor get() = tool.editor

    /** Istanbul, Ankara and Izmir. */
    private val places = doubleArrayOf(28.98, 41.01, 32.85, 39.93, 27.14, 38.42)

    private fun click(longitude: Double, latitude: Double) {
        val pixel = scene.view.toPixel(longitude, latitude)
        editor.pointerMove(pixel[0].toFloat(), pixel[1].toFloat())
        editor.pointerDown(pixel[0].toFloat(), pixel[1].toFloat())
        editor.pointerUp(pixel[0].toFloat(), pixel[1].toFloat())
        tool.update()
    }

    private fun clickPlaces() {
        for (i in 0 until 3) click(places[2 * i], places[2 * i + 1])
    }

    @Test
    fun everyMapGivesTheSameNumbers() {
        val line = Measurement.of(LineForm(places))
        val area = assertNotNull(Measurement.of(PolygonForm(listOf(places))).area)
        assertEquals(350_000.0, line.legs[0].distance, 5_000.0)
        val maps = listOf(
            WebMercator, TransverseMercator.utmFor(29.0, 41.0), PolarStereographic.ARCTIC, LambertCylindrical(), Equirectangular, null,
        )
        for (projection in maps) {
            if (projection == null) scene.showGlobe(0) else scene.changeProjection(projection)
            scene.view.lookAt(30.0, 40.0, 1500.0)
            editor.tool = DrawingTool.LINE
            clickPlaces()
            editor.finish()
            // A pixel is 1.5 km, and the clicks are only a small part of one off.
            assertEquals(line.length, tool.current!!.length, 300.0, "$projection")
            editor.tool = DrawingTool.POLYGON
            clickPlaces()
            editor.finish()
            assertEquals(area, tool.current!!.area!!, area * 0.001, "$projection")
        }
        assertEquals(2 * maps.size, tool.layer.size)
        tool.clear()
        assertEquals(0, tool.layer.size)
        assertNull(tool.current)
        editor.undo()
        assertEquals(1, tool.layer.size)
    }

    @Test
    fun theUnfinishedMeasurementFollowsThePointer() {
        scene.view.lookAt(30.0, 40.0, 1500.0)
        editor.tool = DrawingTool.LINE
        click(28.98, 41.01)
        val pixel = scene.view.toPixel(32.85, 39.93)
        editor.pointerMove(pixel[0].toFloat(), pixel[1].toFloat())
        val current = assertNotNull(tool.current)
        assertEquals(Measurement.of(LineForm(places.copyOf(4))).length, current.length, 300.0)
        assertEquals(0, tool.layer.size)
    }

    @Test
    fun crossedLinesHaveNoArea() {
        val crossed = Measurement.of(PolygonForm(0.0, 0.0, 1.0, 1.0, 1.0, 0.0, 0.0, 1.0))
        assertTrue(crossed.crossesItself)
        assertNull(crossed.area)
        assertTrue(Measurement.of(PolygonForm(179.5, 0.0, -179.5, 0.001, -179.5, 0.0, 179.5, 0.001)).crossesItself)
        assertFalse(Measurement.of(PolygonForm(0.0, 0.0, 2.0, 0.0, 1.0, 0.5, 2.0, 2.0, 0.0, 2.0)).crossesItself)
        // Around the pole, and one side on the far side of the earth from another.
        assertFalse(Measurement.of(PolygonForm(0.0, 40.0, 90.0, 40.0, 180.0, 40.0, -90.0, 40.0)).crossesItself)
        assertFalse(Measurement.of(PolygonForm(0.0, 10.0, 60.0, -10.0, 180.0, 10.0, -120.0, -10.0)).crossesItself)
        // A few metres wide.
        assertTrue(Measurement.of(PolygonForm(29.0, 41.0, 29.0001, 41.0001, 29.0001, 41.0, 29.0, 41.0001)).crossesItself)
        assertFalse(Measurement.of(PolygonForm(29.0, 41.0, 29.0001, 41.0, 29.0001, 41.0001, 29.0, 41.0001)).crossesItself)
    }

    @Test
    fun holesAndCirclesAreMeasured() {
        val outer = doubleArrayOf(0.0, 0.0, 2.0, 0.0, 2.0, 2.0, 0.0, 2.0)
        val hole = doubleArrayOf(0.5, 0.5, 1.0, 0.5, 1.0, 1.0, 0.5, 1.0)
        val all = Measurement.of(PolygonForm(listOf(outer))).area!!
        assertEquals(all - Measurement.of(PolygonForm(listOf(hole))).area!!, Measurement.of(PolygonForm(listOf(outer, hole))).area!!, 1.0)
        val circle = Measurement.of(EllipseForm(29.0, 41.0, 10_000.0))
        assertEquals(PI * 1e8, circle.area!!, PI * 1e8 * 0.002)
    }

    @Test
    fun numbersAreWrittenInEachUnit() {
        assertEquals("0.000 m", MeasureUnits.METRIC.length(0.0))
        assertEquals("999.4 m", MeasureUnits.METRIC.length(999.4))
        assertEquals("12.35 km", MeasureUnits.METRIC.length(12_345.6))
        assertEquals("1,234.6 km", MeasureUnits.METRIC.length(1_234_560.0))
        assertEquals("20,004 km", MeasureUnits.METRIC.length(20_003_931.0))
        assertEquals("3.20 ha", MeasureUnits.METRIC.area(32_000.0))
        assertEquals("1.00 km²", MeasureUnits.METRIC.area(1e6))
        assertEquals("0.540 NM", MeasureUnits.NAUTICAL.length(1000.0))
        assertEquals("328.1 ft", MeasureUnits.IMPERIAL.length(100.0))
        assertEquals("62.14 mi", MeasureUnits.IMPERIAL.length(100_000.0))
        assertEquals("045.2°", MeasureUnits.bearing(45.21))
        assertEquals("000.0°", MeasureUnits.bearing(359.97))
    }
}
