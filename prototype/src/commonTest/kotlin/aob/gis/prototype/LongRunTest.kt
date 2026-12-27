package aob.gis.prototype

import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LongRunTest {
    private val land = """{"type":"LineString","coordinates":[[0,0],[10,10]]}""".encodeToByteArray()

    /** Goes through the test without drawing. [dataAt] and [programAt] get the minute and return megabytes. */
    private fun run(
        minutes: Double,
        dataAt: (Int) -> Double = { 50.0 },
        programAt: (Int) -> Double = { 400.0 },
        onReading: (Demo, LongRun) -> Unit = { _, _ -> },
    ): LongRun {
        val demo = Demo(land, itemCount = 300, width = 800, height = 600)
        val run = LongRun(demo, "A test", minutes, items = 300) { "12:34:56" }
        var now = 0.0
        while (!run.isFinished) {
            run.frameStarted(FRAME_MILLIS)
            demo.feed.advance(now)
            demo.nowMillis = now.toInt()
            demo.scene.advanceGlobe(now.toInt())
            now += FRAME_MILLIS
            if (!run.wantsReading) continue
            val minute = (now / 60_000).toInt()
            run.addReading(dataAt(minute) * 1e6, programAt(minute) * 1e6)
            onReading(demo, run)
        }
        return run
    }

    @Test
    fun everyRoundEndsWhereItBegan() {
        val run = run(14.0) { demo, _ ->
            assertEquals(300, demo.itemCount)
            assertEquals(0, demo.projection)
            assertFalse(demo.showsGlobe)
            assertNull(demo.scene.clustering)
            assertNull(demo.activeTool)
            assertEquals(0, demo.drawing.layer.size)
            assertEquals(0, demo.tactical.layer.size)
            assertEquals(0, demo.measuring.tool.layer.size)
            assertEquals(0, demo.list.selection.size)
            assertFalse(demo.list.table.isFiltered)
            assertEquals("None", demo.background.name)
            assertTrue((0 until 300).none { demo.labels?.isMoved(it) == true })
        }
        assertEquals(7, run.readingCount)
        assertEquals(false, run.memoryGrows)
        // Short runs must not look like the real test.
        assertFalse("PASSED" in run.report())
    }

    @Test
    fun growingDataIsFound() = assertContains(run(14.0, dataAt = { 50 + it * 0.3 }).report(), "MEMORY GROWS")

    @Test
    fun aGrowingProgramIsFound() = assertContains(run(14.0, programAt = { 400 + it * 5.0 }).report(), "MEMORY GROWS")

    @Test
    fun noiseAndTheStartDoNotCountAsGrowth() {
        val run = run(18.0, dataAt = { 50.0 + it % 3 * 0.5 }, programAt = { if (it < 3) 200.0 else 400.0 })
        assertEquals(false, run.memoryGrows)
    }

    @Test
    fun timeWithoutFramesDoesNotCount() {
        val demo = Demo(land, itemCount = 300, width = 800, height = 600)
        val run = LongRun(demo, "A test", 14.0, items = 300) { "12:34:56" }
        run.frameStarted(FRAME_MILLIS)
        run.frameStarted(3_600_000.0)
        assertFalse(run.wantsReading)
        assertContains(run.report(), "NOT FINISHED")
        assertContains(run.report(), "1, 1 h 0 min in all")
    }

    @Test
    fun theReportTellsWhatTheMapDidInSlowFrames() {
        val demo = Demo(land, itemCount = 300, width = 800, height = 600)
        val run = LongRun(demo, "A test", 14.0, items = 300) { "12:34:56" }
        repeat(121) { run.frameStarted(FRAME_MILLIS) }
        run.addReading(5e7, 4e8, listOf("Textures" to 7.0))
        run.frameStarted(FRAME_MILLIS)
        repeat(4200) { run.frameStarted(10.0) }
        // The step at 42 seconds has run. Now a frame ends that took long to draw.
        run.times[LongRun.Part.DRAW.ordinal] = 300.0
        run.frameStarted(500.0)
        val lines = run.report().lines()
        val slow = lines.single { it.startsWith("Shapes appear") }.trim().split(Regex(" {2,}"))
        assertEquals(listOf("Shapes appear", "1", "500.0"), slow.take(3))
        assertContains(slow, "12:34:56")
        assertContains(slow, "300.0")
        assertTrue(lines.any { it.startsWith("Loading") })
        assertContains(lines.first { "Textures" in it }, "Updates")
    }

    private companion object {
        const val FRAME_MILLIS = 1000.0
    }
}
