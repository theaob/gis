package aob.gis.map

import aob.gis.geometry.GeometryBatch
import aob.gis.geometry.GeometryBuilder
import aob.gis.geometry.GeometryType
import aob.gis.geometry.PartType
import aob.gis.projection.WebMercator
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class VisibleLinesTest {
    private val view = MapView(WebMercator, 1000, 800)

    private fun line(points: Int, place: (Int) -> Pair<Double, Double>): GeometryBatch = GeometryBuilder().apply {
        beginGeometry(GeometryType.LINE_STRING)
        beginPart(PartType.LINE_STRING)
        beginRing()
        for (i in 0 until points) place(i).let { (x, y) -> point(x, y) }
    }.build()

    /** A coast with bays of every size. */
    private val coast = LineLayer(
        line(40_000) { it * 0.008 - 160 to 30 * sin(it * 0.0007) + 2 * sin(it * 0.013) + 0.05 * sin(it * 0.9) }, 0xFFFFFF, 1f,
    )
    private val scene = MapScene(view, listOf(coast), MovingItems(1))
    private val lines = VisibleLines(coast)
    private fun refresh() = lines.refresh(scene.view, scene.grid)

    /** The longest way in pixels from a point of the coast on the screen to what is drawn. */
    private fun worstError(): Double {
        val scale = 1 / (view.metresPerPixel * scene.grid.unitsPerMetre)
        val centerX = scene.grid.toUnitsX(view.centerX)
        val centerY = scene.grid.toUnitsY(view.centerY)
        var worst = 0.0
        for (i in 0 until coast.segmentCount step 7) {
            val x = coast.segments[4 * i].toDouble()
            val y = coast.segments[4 * i + 1].toDouble()
            if (kotlin.math.abs(x - centerX) * scale > 500 || kotlin.math.abs(y - centerY) * scale > 400) continue
            var nearest = Double.POSITIVE_INFINITY
            for (j in 0 until lines.count) {
                val startX = lines.segments[4 * j].toDouble()
                val startY = lines.segments[4 * j + 1].toDouble()
                val wayX = lines.segments[4 * j + 2] - startX
                val wayY = lines.segments[4 * j + 3] - startY
                val part = (((x - startX) * wayX + (y - startY) * wayY) / maxOf(wayX * wayX + wayY * wayY, 1.0)).coerceIn(0.0, 1.0)
                nearest = minOf(nearest, hypot(startX + part * wayX - x, startY + part * wayY - y))
            }
            worst = maxOf(worst, nearest * scale)
        }
        return worst
    }

    @Test
    fun aWholeWorldNeedsFewSegmentsAndLooksTheSame() {
        assertTrue(refresh())
        assertTrue(lines.count in 100..coast.segmentCount / 10, "${lines.count} of ${coast.segmentCount}")
        assertTrue(worstError() < 0.3, "${worstError()} pixels")
        assertFalse(refresh(), "nothing has changed")
        // Neighbours still meet.
        for (i in 1 until lines.count) assertEquals(lines.segments[4 * i - 2], lines.segments[4 * i])
    }

    @Test
    fun aCloseViewHasOnlyWhatIsNear() {
        for (scale in listOf(5000.0, 700.0, 50.0)) {
            view.lookAt(20.0, 0.0, scale)
            refresh()
            val middle = coast.segments.asList().chunked(4).minBy { hypot(it[0] - scene.grid.toUnitsX(view.centerX), 0.0) }
            view.show(view.centerX, scene.grid.toMetresY(middle[1].toDouble()), scale)
            refresh()
            assertTrue(lines.count in 1..coast.segmentCount / 5, "${lines.count} at $scale")
            assertTrue(worstError() < 0.6, "${worstError()} pixels at $scale")
        }
    }

    @Test
    fun movingAndZoomingChoosesAgainInTime() {
        view.lookAt(0.0, 0.0, 2000.0)
        refresh()
        val step = 100 * view.metresPerPixel
        var choices = 0
        for (i in 1..20) {
            view.show(view.centerX + step, view.centerY, view.metresPerPixel)
            if (refresh()) choices++
            assertTrue(worstError() < 0.6)
        }
        assertTrue(choices in 5..10, "$choices choices")
        for (i in 1..20) {
            view.show(view.centerX, view.centerY, view.metresPerPixel * 0.8)
            refresh()
            assertTrue(worstError() < 0.6)
        }
    }

    @Test
    fun aLineAcrossLongitude180ShowsOnBothSides() {
        val layer = LineLayer(line(400) { val x = 170 + it * 0.05; (if (x > 180) x - 360 else x) to 10.0 }, 0xFFFFFF, 1f)
        val scene = MapScene(view, listOf(layer), MovingItems(1))
        val lines = VisibleLines(layer)
        for (longitude in listOf(179.0, -179.0)) {
            view.lookAt(longitude, 10.0, 1000.0)
            lines.refresh(view, scene.grid)
            val length = (0 until lines.count).sumOf { (lines.segments[4 * it + 2] - lines.segments[4 * it]).toDouble() }
            assertTrue(length * 360 / WorldGrid.RANGE > 9, "$length")
        }
    }

    @Test
    fun theGlobeKeepsLinesOnTheBall() {
        val parallel = LineLayer(line(1441) { it * 0.25 - 180 to 50.0 }, 0xFFFFFF, 1f)
        val scene = MapScene(view, listOf(parallel), MovingItems(1))
        val lines = VisibleLines(parallel)
        scene.showGlobe(1000)
        scene.advanceGlobe(0)
        scene.advanceGlobe(500)
        lines.refresh(view, scene.grid)
        assertEquals(parallel.segmentCount, lines.count, "everything while the map bends")
        scene.advanceGlobe(2000)
        assertTrue(lines.refresh(view, scene.grid))
        assertTrue(lines.count in 40..400, "${lines.count}")
        view.lookAt(0.0, -40.0, 500.0)
        lines.refresh(view, scene.grid)
        assertEquals(0, lines.count)
        view.lookAt(0.0, 50.0, 500.0)
        lines.refresh(view, scene.grid)
        assertTrue(lines.count > 0)
    }

    @Test
    fun aNewProjectionBringsNewLines() {
        refresh()
        scene.changeProjection(aob.gis.projection.LambertCylindrical())
        assertTrue(refresh())
        assertTrue(lines.count > 100)
    }
}
