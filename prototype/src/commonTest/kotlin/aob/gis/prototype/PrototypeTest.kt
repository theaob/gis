package aob.gis.prototype

import aob.gis.map.MovingItems
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class PrototypeTest {
    private val land = """{"type":"LineString","coordinates":[[0,0],[10,10]]}""".encodeToByteArray()

    @Test
    fun everyItemGetsOneUpdatePerSecond() {
        val items = MovingItems(500)
        val feed = SimulatedFeed(items)
        val before = List(500) { items.longitude(it) to items.latitude(it) }
        for (frame in 1..60) feed.advance(frame * 1000.0 / 60)
        assertEquals(500, feed.updates)
        assertTrue((0 until 500).all { before[it] != items.longitude(it) to items.latitude(it) })
    }

    @Test
    fun itemsStayOnTheGlobe() {
        val items = MovingItems(2000)
        val feed = SimulatedFeed(items)
        for (second in 1..600) feed.advance(second * 1000.0)
        for (item in 0 until 2000) {
            assertTrue(abs(items.longitude(item)) <= 180 && abs(items.latitude(item)) < 90)
        }
    }

    @Test
    fun percentilesUseTheNearestRank() {
        val samples = Samples()
        for (i in 1..100) samples.add(i.toDouble())
        assertEquals(95.0, samples.percentile(0.95))
        assertEquals(100.0, samples.max)
    }

    @Test
    fun theBenchmarkRunsToTheEnd() {
        val demo = Demo(land, itemCount = 100, width = 800, height = 600)
        val benchmark = Benchmark(demo, "Test")
        var now = 0.0
        while (benchmark.report == null && now < 60_000) {
            now += 16.0
            benchmark.frameStarted(now, 16.0)
            demo.feed.advance(now)
            benchmark.frameFinished(2.0)
        }
        val report = assertNotNull(benchmark.report)
        assertContains(report, "Whole world: ")
        assertContains(report, "median 16.0 ms")
        assertContains(report, "Projection change: ")
    }
}
