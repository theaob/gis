package aob.gis.prototype

import aob.gis.raster.DtedFile
import aob.gis.raster.DtedSource
import aob.gis.raster.MemorySource
import kotlin.coroutines.Continuation
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.startCoroutine
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class TerrainTest {
    private val land = """{"type":"LineString","coordinates":[[0,0],[10,10]]}""".encodeToByteArray()

    private fun sample() = Terrain.SAMPLE.map { name ->
        name to MemorySource(assertNotNull(javaClass.getResourceAsStream("/terrain/$name"), name).use { it.readBytes() })
    }

    /** Draws no map, but gives other threads the time to answer. */
    private fun Terrain.updateUntil(condition: () -> Boolean) {
        val start = System.nanoTime()
        while (!condition()) {
            check(System.nanoTime() - start < 30e9) { "Nothing happened" }
            update()
            Thread.sleep(1)
        }
    }

    @Test
    fun theSampleHasTheHeightsThatGdalReads() {
        val terrain = Demo(land, itemCount = 1, width = 800, height = 600).terrain
        terrain.look = TerrainLook.RELIEF
        terrain.open(sample(), Terrain.SAMPLE_CREDIT)
        terrain.updateUntil { terrain.credit.isNotEmpty() }
        val expected = listOf(
            Triple(7.5, 46.5, 2360), Triple(7 + 790 / 1200.0, 46 + 100 / 1200.0, 3055), Triple(10.25, 46.75, 2051),
            Triple(9.5, 45.25, 71), Triple(12.0, 48.0, 486),
        )
        var heights: List<Double?>? = null
        val read: suspend () -> List<Double?> = {
            val source = DtedSource(sample().map { DtedFile.open(it.second) })
            expected.map { (longitude, latitude) -> source.heightAt(longitude, latitude) }
        }
        read.startCoroutine(Continuation(EmptyCoroutineContext) { heights = it.getOrThrow() })
        terrain.updateUntil { heights != null }
        expected.zip(heights!!).forEach { (place, height) -> assertEquals(place.third.toDouble(), assertNotNull(height), 0.01) }
    }

    @Test
    fun showsTheHeightUnderThePointer() {
        val demo = Demo(land, itemCount = 1, width = 800, height = 600)
        demo.terrain.look = TerrainLook.RELIEF
        demo.terrain.open(sample(), "")
        demo.terrain.updateUntil { demo.terrain.legend.isNotEmpty() }
        // The map moved to the Alps, so its middle has a height.
        demo.terrain.pointAt(400.0, 300.0)
        demo.terrain.updateUntil { demo.terrain.heightText.isNotEmpty() }
        assertContains(demo.terrain.heightText, Regex("""^\d+ m \(\d+ ft\)$"""))
        demo.terrain.look = TerrainLook.GRAY
        demo.terrain.updateUntil { demo.terrain.legend.size == 2 }
        assertTrue(demo.terrain.legend[1].first > 3000)
        demo.terrain.look = TerrainLook.HIDDEN
        demo.terrain.update()
        assertEquals("", demo.terrain.heightText)
    }

    @Test
    fun namesTheFileThatIsWrong() {
        val terrain = Demo(land, itemCount = 1, width = 800, height = 600).terrain
        terrain.open(listOf("n01.dt1" to MemorySource(ByteArray(9000))), "")
        terrain.updateUntil { terrain.problem.isNotEmpty() }
        assertEquals("n01.dt1: This is not a DTED file", terrain.problem)
    }
}
