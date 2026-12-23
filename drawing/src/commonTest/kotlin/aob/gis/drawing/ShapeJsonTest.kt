package aob.gis.drawing

import aob.gis.formats.FormatException
import aob.gis.map.CorridorForm
import aob.gis.map.EllipseForm
import aob.gis.map.FillPattern
import aob.gis.map.LineDash
import aob.gis.map.LineForm
import aob.gis.map.PointForm
import aob.gis.map.PolygonForm
import aob.gis.map.RectangleForm
import aob.gis.map.SectorForm
import aob.gis.map.Shape
import aob.gis.map.ShapeStyle
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

class ShapeJsonTest {
    @Test
    fun everyShapeComesBackAsItWas() {
        val style = ShapeStyle(0x12AB00, 0.5f, 3f, LineDash.DASH_DOT, true, true, 0x00FF7F, 0.25f, FillPattern.CROSS, 0x010203)
        val shapes = listOf(
            Shape(PointForm(1.5, -2.5), style, "A \"quoted\"\n\\text\u0001 ğüş"),
            Shape(LineForm(doubleArrayOf(1.0, 2.0, 3.0, 4.0)), greatCircle = true),
            Shape(PolygonForm(listOf(doubleArrayOf(0.0, 0.0, 9.0, 0.0, 9.0, 9.0), doubleArrayOf(5.0, 2.0, 7.0, 4.0, 7.0, 2.0)))),
            Shape(RectangleForm(10.0, 20.0, 3000.0, 4000.0, 12.5)),
            Shape(EllipseForm(10.0, 20.0, 3000.0, 4000.0, 12.5)),
            Shape(SectorForm(10.0, 20.0, 100.0, 4000.0, 350.0, 40.0)),
            Shape(CorridorForm(doubleArrayOf(1.0, 2.0, 3.0, 4.0), 700.0)),
        )
        val text = ShapeJson.write(shapes)
        val back = ShapeJson.read(text)
        assertEquals(shapes.map { it.style }, back.map { it.style })
        assertEquals(shapes.map { it.text }, back.map { it.text })
        assertEquals(shapes.map { it.greatCircle }, back.map { it.greatCircle })
        for ((a, b) in shapes zip back) {
            assertEquals(a.form::class, b.form::class)
            for ((ring, other) in a.form.rings() zip b.form.rings()) {
                assertEquals(ring.size, other.size)
                // A polygon may start somewhere else and run the other way.
                assertContentEquals(ring.sortedArray(), other.sortedArray())
            }
        }
        assertEquals(text, ShapeJson.write(ShapeJson.read(text)))
    }

    @Test
    fun filesOfOtherProgramsCanBeRead() {
        val shapes = ShapeJson.read(
            """{"type":"FeatureCollection","features":[
            {"type":"Feature","properties":{"name":"Two","stroke":"#f00","shape":"blob","fill-opacity":7},"geometry":{"type":"MultiPolygon",
              "coordinates":[[[[0,0],[1,0],[1,1],[0,0]]],[[[5,5],[6,5],[6,6],[5,5]]]]}},
            {"type":"Feature","properties":null,"geometry":{"type":"Point","coordinates":[3,4]}},
            {"type":"Feature","properties":null,"geometry":null}]}""",
        )
        assertEquals(3, shapes.size)
        assertEquals("Two", shapes[1].text)
        assertEquals(0xFF0000, shapes[0].style.lineRgb)
        assertEquals(0xFF0000, shapes[0].style.fillRgb)
        assertEquals(1f, shapes[0].style.fillOpacity)
        assertEquals(6, shapes[0].form.rings()[0].size)
        assertIs<PointForm>(shapes[2].form)
    }

    @Test
    fun brokenShapesAreReported() {
        assertFailsWith<FormatException> { ShapeJson.read("{") }
        val problem = assertFailsWith<FormatException> {
            ShapeJson.read("""{"type":"Feature","properties":{"shape":"ellipse","center":[1,2],"radiusX":-5,"radiusY":1,"rotation":0},"geometry":null}""")
        }
        assertTrue("radius" in problem.message!!, problem.message)
    }
}
