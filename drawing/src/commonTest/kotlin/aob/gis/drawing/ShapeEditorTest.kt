package aob.gis.drawing

import aob.gis.map.CorridorForm
import aob.gis.map.EllipseForm
import aob.gis.map.LineForm
import aob.gis.map.MapScene
import aob.gis.map.MapView
import aob.gis.map.MovingItems
import aob.gis.map.PointForm
import aob.gis.map.PolygonForm
import aob.gis.map.RectangleForm
import aob.gis.map.SectorForm
import aob.gis.map.Shape
import aob.gis.map.ShapeForm
import aob.gis.map.ShapeLayer
import aob.gis.projection.PolarStereographic
import aob.gis.projection.TransverseMercator
import aob.gis.projection.WebMercator
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class ShapeEditorTest {
    private val scene = MapScene(MapView(WebMercator, 1000, 800), emptyList(), MovingItems(0))
    private val layer = ShapeLayer()
    private val editor: ShapeEditor

    init {
        scene.view.lookAt(29.0, 41.0, 100.0)
        scene.addShapes(layer)
        editor = ShapeEditor(scene, layer)
    }

    private fun click(x: Int, y: Int) {
        editor.pointerMove(x.toFloat(), y.toFloat())
        editor.pointerDown(x.toFloat(), y.toFloat())
        editor.pointerUp(x + 1f, y.toFloat())
    }

    private fun drag(vararg points: Int): Boolean {
        val isUsed = editor.pointerDown(points[0].toFloat(), points[1].toFloat())
        for (i in 2 until points.size step 2) editor.pointerMove(points[i].toFloat(), points[i + 1].toFloat())
        editor.pointerUp(points[points.size - 2].toFloat(), points[points.size - 1].toFloat())
        return isUsed
    }

    private fun assertAt(x: Int, y: Int, longitude: Double, latitude: Double, within: Double = 1.5) {
        val pixel = scene.view.toPixel(longitude, latitude)
        assertTrue(hypot(pixel[0] - x, pixel[1] - y) <= within, "at ${pixel.toList()}, not $x, $y")
    }

    private inline fun <reified T : ShapeForm> only(): T {
        assertEquals(1, layer.size)
        return assertIs<T>(layer[layer.ids[0]]!!.form)
    }

    @Test
    fun aPolygonIsDrawnWithClicksAndClosedOnItsFirstPoint() {
        editor.tool = DrawingTool.POLYGON
        click(400, 300)
        click(600, 300)
        assertEquals(-1, editor.finish(), "two points are not enough")
        click(600, 500)
        assertFalse(drag(100, 100, 200, 200), "the map can be moved while drawing")
        click(400, 500)
        assertTrue(editor.isDrawing)
        click(402, 301)
        val ring = only<PolygonForm>().rings()[0]
        assertEquals(8, ring.size)
        assertAt(600, 500, ring[4], ring[5])
        assertEquals(DrawingTool.SELECT, editor.tool)
        assertEquals(layer.ids[0], editor.selected)
    }

    @Test
    fun aSecondClickOnTheLastPointEndsALine() {
        editor.tool = DrawingTool.ARROW
        click(400, 300)
        click(400, 300)
        assertTrue(editor.isDrawing, "one point is not a line")
        click(500, 300)
        click(500, 300)
        assertEquals(4, only<LineForm>().points.size)
        assertTrue(layer[layer.ids[0]]!!.style.endArrow)
    }

    @Test
    fun aRightClickKeepsAnUnfinishedShapeWithoutItsOwnPlace() {
        editor.tool = DrawingTool.LINE
        assertFalse(editor.secondClick(300f, 300f), "nothing is drawn yet")
        click(400, 300)
        assertTrue(editor.secondClick(700f, 700f))
        assertFalse(editor.isDrawing)
        assertEquals(0, layer.size, "one point is not a line")
        assertEquals(DrawingTool.LINE, editor.tool)
        click(400, 300)
        click(500, 300)
        editor.pointerMove(700f, 700f)
        assertTrue(editor.secondClick(700f, 700f))
        assertEquals(4, only<LineForm>().points.size)
        assertTrue(editor.secondClick(700f, 700f), "a miss does not end the selection")
        assertEquals(layer.ids[0], editor.selected)
    }

    @Test
    fun aRightClickDuringAPressLeavesNoClickBehind() {
        editor.tool = DrawingTool.LINE
        editor.keepTool = true
        click(400, 300)
        click(500, 300)
        editor.pointerDown(600f, 300f)
        editor.secondClick(600f, 300f)
        editor.pointerUp(600f, 300f)
        assertEquals(4, only<LineForm>().points.size)
        assertFalse(editor.isDrawing)
        layer.clear()

        editor.tool = DrawingTool.FREEHAND_LINE
        editor.pointerDown(600f, 300f)
        assertTrue(editor.secondClick(600f, 300f))
        editor.pointerUp(600f, 300f)
        assertEquals(0, layer.size)
        editor.tool = DrawingTool.RECTANGLE
        editor.pointerDown(300f, 200f)
        editor.pointerMove(500f, 400f)
        assertTrue(editor.secondClick(500f, 400f))
        editor.pointerUp(500f, 400f)
        only<RectangleForm>()
    }

    @Test
    fun cancelDropsTheShapeOrPutsItBack() {
        editor.tool = DrawingTool.POLYGON
        assertFalse(editor.cancel())
        click(400, 300)
        click(600, 300)
        click(600, 500)
        assertTrue(editor.cancel())
        assertEquals(0, layer.size)

        editor.tool = DrawingTool.RECTANGLE
        drag(300, 200, 400, 300, 700, 500)
        val before = layer[layer.ids[0]]
        editor.pointerDown(500f, 350f)
        editor.pointerMove(600f, 450f)
        assertTrue(layer[layer.ids[0]] != before)
        assertTrue(editor.cancel())
        editor.pointerMove(650f, 450f)
        editor.pointerUp(650f, 450f)
        assertEquals(before, layer[layer.ids[0]])
    }

    @Test
    fun draggedFormsStartAndEndUnderThePointer() {
        editor.tool = DrawingTool.RECTANGLE
        assertTrue(drag(300, 200, 400, 300, 700, 500))
        val rectangle = only<RectangleForm>()
        val ring = rectangle.rings()[0]
        assertTrue((ring.indices step 2).any { scene.view.toPixel(ring[it], ring[it + 1]).let { (x, y) -> hypot(x - 300, y - 200) < 1 } })
        layer.clear()

        editor.tool = DrawingTool.CIRCLE
        drag(500, 400, 600, 400)
        assertAt(500, 400, only<EllipseForm>().longitude, only<EllipseForm>().latitude)
        assertTrue(only<EllipseForm>().isCircle)
        layer.clear()

        editor.tool = DrawingTool.SECTOR
        drag(500, 400, 600, 400)
        val sector = only<SectorForm>()
        assertTrue(abs(sector.startBearing + sector.sweep / 2 - 90) < 0.5)
        layer.clear()

        editor.tool = DrawingTool.ELLIPSE
        drag(500, 400, 600, 350)
        assertTrue(abs(only<EllipseForm>().radiusX / only<EllipseForm>().radiusY - 2) < 0.02)
        layer.clear()

        editor.tool = DrawingTool.FREEHAND_LINE
        drag(*IntArray(200) { if (it % 2 == 0) 300 + it else 300 })
        assertTrue(only<LineForm>().points.size / 2 in 30..60, "${only<LineForm>().points.size}")
        layer.clear()

        editor.tool = DrawingTool.CIRCLE
        drag(500, 400, 501, 400)
        assertEquals(0, layer.size, "a click is not a circle")
    }

    @Test
    fun pointsCanBeMovedAddedAndRemoved() {
        editor.tool = DrawingTool.POLYGON
        for ((x, y) in listOf(400 to 300, 600 to 300, 600 to 500, 400 to 500, 400 to 500)) click(x, y)
        assertTrue(drag(600, 300, 650, 250))
        assertAt(650, 250, only<PolygonForm>().rings()[0][2], only<PolygonForm>().rings()[0][3])
        // The middle of the lower edge.
        drag(500, 500, 500, 600)
        assertEquals(10, only<PolygonForm>().rings()[0].size)
        assertAt(500, 600, only<PolygonForm>().rings()[0][6], only<PolygonForm>().rings()[0][7])
        assertTrue(editor.removePointAt(650f, 250f))
        assertTrue(editor.removePointAt(500f, 600f))
        assertFalse(editor.removePointAt(400f, 300f), "a triangle needs its points")
        assertFalse(editor.removePointAt(10f, 10f))
    }

    @Test
    fun handlesChangeEveryForm() {
        val id = editor.add(Shape(RectangleForm.between(28.9, 40.9, 29.1, 41.1)))
        editor.select(id)
        val corner = scene.view.toPixel(29.1, 41.1)
        val opposite = scene.view.toPixel(28.9, 40.9)
        drag(corner[0].toInt(), corner[1].toInt(), 700, 200)
        val ring = only<RectangleForm>().rings()[0]
        fun hasCorner(x: Double, y: Double) = (ring.indices step 2).any { i ->
            scene.view.toPixel(ring[i], ring[i + 1]).let { hypot(it[0] - x, it[1] - y) < 2 }
        }
        assertTrue(hasCorner(700.0, 200.0) && hasCorner(opposite[0], opposite[1]))

        editor.change(id, Shape(EllipseForm(29.0, 41.0, 10_000.0)))
        val top = scene.view.toPixel(29.0, 41.09)
        drag(500, top[1].toInt(), 500, 200)
        assertTrue(only<EllipseForm>().isCircle && only<EllipseForm>().radiusX > 14_000)

        editor.change(id, Shape(SectorForm(29.0, 41.0, 0.0, 15_000.0, 0.0, 90.0)))
        val end = scene.view.toPixel(29.178, 41.0)
        drag(end[0].toInt(), end[1].toInt(), 500, 600)
        assertTrue(abs(only<SectorForm>().sweep - 180) < 1.0, "${only<SectorForm>().sweep}")
        drag(500, 400, 500, 330)
        assertTrue(only<SectorForm>().innerRadius > 4000)

        editor.change(id, Shape(CorridorForm(doubleArrayOf(28.9, 41.0, 29.1, 41.0), 3000.0)))
        drag(500, 420, 500, 440)
        assertTrue(only<CorridorForm>().width in 5500.0..6700.0, "${only<CorridorForm>().width}")

        editor.change(id, Shape(PointForm(29.0, 41.0)))
        drag(500, 400, 520, 420)
        assertAt(520, 420, only<PointForm>().longitude, only<PointForm>().latitude)
    }

    @Test
    fun rotationFollowsThePointer() {
        val id = editor.add(Shape(RectangleForm(29.0, 41.0, 10_000.0, 10_000.0)))
        editor.select(id)
        val top = handlesOf(layer[id]!!.form, 28 * scene.view.metresPerPixel).filterIsInstance<Handle.Rotation>().single()
        val pixel = scene.view.toPixel(top.longitude, top.latitude)
        drag(pixel[0].toInt(), pixel[1].toInt(), 600, 300)
        assertTrue(abs(only<RectangleForm>().rotation - 45) < 0.5, "${only<RectangleForm>().rotation}")
    }

    @Test
    fun aSelectedShapeMovesAndAClickSelects() {
        val a = editor.add(Shape(EllipseForm(29.0, 41.0, 8_000.0)))
        assertFalse(drag(500, 400, 600, 400), "a shape that is not selected stays, and the map moves")
        click(500, 400)
        assertEquals(a, editor.selected)
        assertTrue(drag(500, 400, 600, 500))
        assertAt(600, 500, only<EllipseForm>().longitude, only<EllipseForm>().latitude)
        assertTrue(abs(only<EllipseForm>().radiusX - 8000) < 1e-6)
        click(50, 50)
        assertEquals(-1, editor.selected)
    }

    @Test
    fun aSecondFingerPutsAMovedShapeBack() {
        val shape = Shape(EllipseForm(29.0, 41.0, 8_000.0))
        editor.select(editor.add(shape))
        editor.pointerDown(500f, 400f)
        editor.pointerMove(600f, 400f)
        editor.pointerCancel()
        assertEquals(shape, layer[editor.selected])
        editor.undo()
        assertEquals(0, layer.size, "the move is not in the history")
    }

    @Test
    fun undoAndRedoGoThroughEveryState() {
        val random = Random(3)
        fun state() = layer.ids.map { it to layer[it] }
        val states = arrayListOf(state())
        repeat(60) {
            val ids = layer.ids
            val before = state()
            when (if (ids.size < 3) 0 else random.nextInt(4)) {
                0 -> editor.add(Shape(PointForm(random.nextDouble(28.9, 29.1), 41.0)))
                1 -> editor.remove(ids.random(random))
                2 -> ids.random(random).let { id -> editor.change(id, layer[id]!!.copy(text = "$it")) }
                else -> {
                    editor.select(ids.random(random))
                    val place = layer[editor.selected]!!.form.center
                    val pixel = scene.view.toPixel(place[0], place[1])
                    drag(pixel[0].toInt(), pixel[1].toInt(), random.nextInt(100, 900), 400)
                }
            }
            if (state() != before) states += state()
        }
        for (state in states.dropLast(1).reversed()) {
            editor.undo()
            assertEquals(state, state())
        }
        assertFalse(editor.canUndo)
        for (state in states.drop(1)) {
            editor.redo()
            assertEquals(state, state())
        }
        assertFalse(editor.canRedo)
    }

    @Test
    fun undoTakesBackPointsOfAnUnfinishedShape() {
        editor.tool = DrawingTool.LINE
        click(100, 100)
        click(200, 100)
        editor.undo()
        click(300, 200)
        editor.finish()
        assertAt(300, 200, only<LineForm>().points[2], only<LineForm>().points[3])
    }

    @Test
    fun drawingWorksInOtherProjectionsAndStopsAtTheirEdge() {
        for (projection in listOf(TransverseMercator.utm(35, true), PolarStereographic.ARCTIC)) {
            layer.clear()
            scene.changeProjection(projection)
            editor.tool = DrawingTool.RECTANGLE
            drag(400, 300, 600, 500)
            val center = only<RectangleForm>()
            assertAt(500, 400, center.longitude, center.latitude, within = 5.0)
        }
        scene.view.showAll()
        assertFalse(editor.pointerDown(3f, 3f), "a corner outside the round map")
        editor.pointerMove(6f, 100f)
        editor.pointerUp(6f, 100f)
        editor.tool = DrawingTool.POINT
        click(3, 3)
        assertEquals(1, layer.size)
    }
}
