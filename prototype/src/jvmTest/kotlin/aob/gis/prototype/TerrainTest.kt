package aob.gis.prototype

import aob.gis.raster.DtedFile
import aob.gis.raster.DtedPack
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
            update(((System.nanoTime() - start) / 1_000_000).toInt())
            Thread.sleep(1)
        }
    }

    @Test
    fun theIncludedTerrainHasTheHeightsOfItsSource() {
        val demo = Demo(land, itemCount = 1, width = 800, height = 600)
        val terrain = demo.terrain
        val before = demo.scene.view.toGeographic(0.0, 0.0).toList()
        terrain.look = TerrainLook.RELIEF
        terrain.openIncluded(sample())
        terrain.updateUntil { terrain.credit.isNotEmpty() }
        assertEquals(before, demo.scene.view.toGeographic(0.0, 0.0).toList())
        // Read from the Copernicus files with GDAL. The first two are in the detailed file.
        val expected = listOf(
            Triple(7.5, 46.5, 2360), Triple(7 + 790 / 1200.0, 46 + 100 / 1200.0, 3055), Triple(10.25, 46.75, 2051),
            Triple(9.5, 45.25, 71), Triple(12.0, 48.0, 486),
            Triple(-70 - 1 / 120.0, -32.65, 6616), Triple(35 + 58 / 120.0, 31.5, -427), Triple(-150.5, 63.25, 1441),
            Triple(-40.5, 77.25, 2560), Triple(-30.5, 82.25, 109), Triple(170.5, -85.25, 2117),
            Triple(-30.0, 0.0, 0),
        )
        var heights: List<Double?>? = null
        val read: suspend () -> List<Double?> = {
            val source = DtedSource(sample().map { DtedFile.open(it.second) } + DtedPack.open(::loadWorldTerrain).files)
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
        demo.terrain.updateUntil { demo.terrain.legend != null }
        assertEquals(Terrain.WORLD_CREDIT, demo.terrain.credit)
        // The map moved to the Alps, so its middle has a height.
        demo.terrain.pointAt(400.0, 300.0)
        demo.terrain.updateUntil { demo.terrain.heightText.isNotEmpty() }
        assertContains(demo.terrain.heightText, Regex("""^\d+ m \(\d+ ft\)$"""))
        demo.terrain.look = TerrainLook.GRAY
        demo.terrain.updateUntil { demo.terrain.legend?.colors?.size == 2 }
        assertTrue(demo.terrain.legend!!.marks.last().second.removeSuffix(" m").toInt() > 3000)
        demo.terrain.look = TerrainLook.HIDDEN
        demo.terrain.update(0)
        assertEquals("", demo.terrain.heightText)
    }

    @Test
    fun showsContourLinesWithoutTheTerrain() {
        val demo = Demo(land, itemCount = 1, width = 800, height = 600)
        val terrain = demo.terrain
        terrain.contourChoice = 1
        terrain.open(sample(), "credit")
        terrain.updateUntil { terrain.contourText.isNotEmpty() }
        assertEquals(TerrainLook.HIDDEN, terrain.look)
        assertEquals("credit · ${Terrain.WORLD_CREDIT}", terrain.credit)
        assertContains(terrain.contourText, Regex("""^Contour lines every \d+ m$"""))
        terrain.pointAt(400.0, 300.0)
        terrain.updateUntil { terrain.slopeText.isNotEmpty() }
        val layer = demo.layers.layers.single { it.name == "Contour lines" }
        assertTrue(demo.scene.layers.indexOf(layer) < demo.scene.layers.indexOf(demo.scene.itemLayer), "Contour lines cover the items")
        terrain.contourChoice = 0
        assertTrue(!layer.isVisible)
        // The layer list shows it again, with the interval of before.
        layer.isVisible = true
        assertEquals(1, terrain.contourChoice)

        layer.opacity = 0.5f
        terrain.open(sample(), "other")
        terrain.updateUntil { terrain.credit.startsWith("other") }
        assertEquals(0.5f, demo.layers.layers.single { it.name == "Contour lines" }.opacity)
    }

    @Test
    fun theLegendsOfSlopesReachFromEndToEnd() {
        val terrain = Demo(land, itemCount = 1, width = 800, height = 600).terrain
        terrain.look = TerrainLook.SLOPE
        terrain.open(sample(), "")
        for (look in listOf(TerrainLook.SLOPE, TerrainLook.ASPECT)) {
            terrain.look = look
            terrain.updateUntil { terrain.legend != null }
            val places = terrain.legend!!.colors.map { it.first }
            assertEquals(places.sorted(), places)
            assertEquals(listOf(0.0, 1.0), listOf(places.first(), places.last()))
        }
    }

    @Test
    fun namesTheFileThatIsWrong() {
        val terrain = Demo(land, itemCount = 1, width = 800, height = 600).terrain
        terrain.open(listOf("n01.dt1" to MemorySource(ByteArray(9000))), "")
        terrain.updateUntil { terrain.problem.isNotEmpty() }
        assertEquals("n01.dt1: This is not a DTED file", terrain.problem)
    }
}
