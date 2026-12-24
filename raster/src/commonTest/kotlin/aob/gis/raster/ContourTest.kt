package aob.gis.raster

import aob.gis.geometry.Bounds
import aob.gis.map.MapScene
import aob.gis.map.MapView
import aob.gis.map.MovingItems
import aob.gis.map.ShapeStyle
import aob.gis.projection.WebMercator
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ContourTest {
    private fun trace(width: Int, interval: Double, vararg heights: Float): List<ContourLine> =
        await {
            ContourTracer(heights, width, heights.size / width).trace(interval) { x, y, target, at ->
                target[at] = x
                target[at + 1] = y
            }
        }

    private fun DtedSource.lines(area: Bounds, interval: Double, spacing: Double = finestSpacing) =
        await { contours(area, interval, spacing) }

    private val square = Bounds(10.0, 50.0, 11.0, 51.0)

    /** A round hill in the middle of a square, 1200 metres high. */
    private fun hill() = openDted(dted(10, 50) { column, row -> maxOf(0, 1200 - (20 * hypot(column - 60.0, row - 60.0)).roundToInt()) })

    @Test
    fun aSlopeHasStraightLines() {
        val lines = openDted(dted(10, 50) { column, _ -> column * 10 }).lines(square, 100.0)
        // Land on the height of 0 counts as above it, so there is no line around it.
        assertEquals((1..12).map { it * 100.0 }, lines.map { it.height })
        for (line in lines) {
            for (i in 0..2 step 2) assertEquals(10 + line.height / 1200, line.points[i], 1e-9)
            assertEquals(4, line.points.size, "Points on a straight line are left out")
            assertTrue(!line.isClosed)
            // Higher land is on the right.
            assertTrue(line.points[1] < line.points[3])
        }
    }

    @Test
    fun aHillHasRings() {
        val lines = hill().lines(square, 250.0)
        assertEquals(listOf(250.0, 500.0, 750.0, 1000.0), lines.map { it.height })
        for (line in lines) {
            assertTrue(line.isClosed)
            val radius = (1200 - line.height) / 20 / 120
            for (i in line.points.indices step 2) {
                assertEquals(radius, hypot(line.points[i] - 10.5, line.points[i + 1] - 50.5), 0.002)
            }
        }
    }

    @Test
    fun aSaddleIsJoinedOnTheSideOfItsMiddle() {
        val high = trace(2, 10.0, 18f, 8f, 8f, 18f)
        val low = trace(2, 10.0, 12f, 2f, 2f, 12f)
        for (lines in listOf(high, low)) assertEquals(2, lines.size)
        // With a high middle, each line cuts off a low corner: the north east one or the south west one.
        fun cornerOf(line: ContourLine) = Pair((line.points[0] + line.points[2]).roundToInt(), (line.points[1] + line.points[3]).roundToInt())
        assertEquals(setOf(2 to 0, 0 to 2), high.map(::cornerOf).toSet())
        assertEquals(setOf(0 to 0, 2 to 2), low.map(::cornerOf).toSet())
    }

    @Test
    fun flatLandOnALevelHasOneLineAroundIt() {
        val lake = FloatArray(49) { if (it % 7 in 2..4 && it / 7 in 2..4) 100f else 90f }
        val line = trace(7, 100.0, *lake).single()
        assertTrue(line.isClosed)
        assertEquals(0, trace(7, 100.0, *FloatArray(49) { 100f }).size)
        assertEquals(0, trace(3, 100.0, 0f, 0f, 0f, 0f, 100f, 0f, 0f, 0f, 0f).size, "a single height exactly on the level")
    }

    @Test
    fun linesEndWhereHeightsAreUnknown() {
        val source = openDted(dted(10, 50) { column, row -> if (row in 50..70) null else column * 10 })
        val lines = source.lines(square, 600.0).filter { it.height == 600.0 }
        assertEquals(2, lines.size)
        assertTrue(lines.none { line -> (1 until line.points.size step 2).any { line.points[it] in 50.43..50.57 } })
    }

    @Test
    fun linesGoOnFromFileToFile() {
        val source = openDted(dted(10, 50) { _, row -> row * 10 }, dted(11, 50) { _, row -> row * 10 })
        val line = source.lines(Bounds(10.0, 50.0, 12.0, 51.0), 1000.0).single()
        assertEquals(setOf(10.0, 12.0), setOf(line.points[0], line.points[line.points.size - 2]))
    }

    @Test
    fun linesCrossLongitude180() {
        val source = openDted(dted(179, 0) { _, row -> row * 10 }, dted(-180, 0) { _, row -> row * 10 })
        val line = source.lines(Bounds(179.5, 0.0, 180.5, 1.0), 1000.0).single()
        assertEquals(1.0, abs(line.points[0] - line.points[line.points.size - 2]), 0.02)
    }

    @Test
    fun anAreaWithoutFilesHasNoLines() {
        assertEquals(0, hill().lines(Bounds(20.0, 50.0, 21.0, 51.0), 100.0).size)
        assertFailsWith<IllegalArgumentException> { hill().lines(square, 0.0) }
        assertFailsWith<IllegalArgumentException> { hill().lines(square, 100.0, 1e-5) }
    }

    @Test
    fun choosesRoundIntervals() {
        assertEquals(listOf(10.0, 20.0, 50.0, 1000.0, 1000.0), listOf(1.0, 6.0, 17.0, 300.0, 5000.0).map { ContourLayer.intervalFor(it, null) })
        assertEquals(20.0, ContourLayer.intervalFor(5.0, 20.0))
        // 20 metres would be too close, and every line that is left is one of those.
        assertEquals(100.0, ContourLayer.intervalFor(90.0, 20.0))
    }

    private fun ContourLayer.updateUntil(view: MapView, condition: () -> Boolean) {
        val start = kotlin.time.TimeSource.Monotonic.markNow()
        var millis = 0
        while (!condition()) {
            update(view, millis)
            millis += 16
            check(start.elapsedNow().inWholeSeconds < 20) { "No lines: $problem" }
        }
    }

    @Test
    fun theLayerShowsWhatIsOnTheScreen() {
        val scene = MapScene(MapView(WebMercator, 800, 600), emptyList(), MovingItems(0))
        val layer = ContourLayer(hill())
        scene.addShapes(layer.shapes)
        scene.view.lookAt(10.5, 50.5, 250.0)
        layer.interval = 200.0
        layer.updateUntil(scene.view) { layer.shownInterval != null }
        assertEquals(200.0, layer.shownInterval)
        assertEquals(5, layer.shapes.size)
        val widths = layer.shapes.ids.map { assertNotNull(layer.shapes[it]).style.lineWidth }
        assertEquals(1, widths.count { it > 1f }, "only the line at 1000 metres is thick")

        layer.style = ShapeStyle(lineRgb = 0x112233)
        layer.updateUntil(scene.view) { !layer.isLoading }
        assertEquals(5, layer.shapes.size)
        assertTrue(layer.shapes.ids.all { layer.shapes[it]?.style?.lineRgb == 0x112233 })

        layer.interval = null
        layer.updateUntil(scene.view) { layer.shownInterval != 200.0 }
        assertEquals(500.0, layer.shownInterval)
    }

    @Test
    fun aHiddenLayerLoadsNothing() {
        val view = MapView(WebMercator, 800, 600)
        val layer = ContourLayer(hill())
        view.lookAt(10.5, 50.5, 250.0)
        layer.shapes.isVisible = false
        for (frame in 0..50) layer.update(view, frame * 16)
        assertTrue(!layer.isLoading)
        assertNull(layer.shownInterval)
    }
}
