package aob.gis.prototype

import aob.gis.raster.MemorySource
import aob.gis.raster.Sight
import kotlin.math.PI
import kotlin.math.cos
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Uses the tool on the Alps that come with the demo. */
class SightingTest {
    private val land = """{"type":"LineString","coordinates":[[0,0],[10,10]]}""".encodeToByteArray()
    private val demo = Demo(land, itemCount = 1, width = 1000, height = 800)
    private val sighting = demo.sighting

    init {
        val file = checkNotNull(javaClass.getResourceAsStream("/terrain/e007/n46.dt1")).use { it.readBytes() }
        demo.terrain.look = TerrainLook.RELIEF
        demo.terrain.open(listOf("n46.dt1" to MemorySource(file)), "")
        waitFor { demo.terrain.source != null }
        demo.scene.view.lookAt(7.5, 46.5, 100.0)
        demo.use(sighting)
    }

    private fun waitFor(isDone: () -> Boolean) {
        val end = System.nanoTime() + 30_000_000_000
        do {
            demo.tools.forEach(MapTool::update)
            demo.terrain.update((System.nanoTime() / 1_000_000).toInt())
            check(System.nanoTime() < end) { "It did not finish: ${sighting.result}" }
            Thread.sleep(2)
        } while (!isDone())
    }

    private fun click(x: Float, y: Float) {
        demo.activeTool!!.move(x, y)
        demo.activeTool!!.down(x, y, 8f)
        demo.activeTool!!.up(x, y)
    }

    private fun viewsheds() = demo.layers.layers.filter { it.name == "Viewshed" }

    @Test
    fun twoClicksShowTheLineOfSight() {
        click(300f, 400f)
        // The line follows the pointer before the second click.
        sighting.move(500f, 300f)
        waitFor { sighting.sight != null }
        click(700f, 420f)
        // Web Mercator is larger here than the ground.
        val length = 400 * 100.0 * cos(46.5 * PI / 180)
        waitFor { sighting.profile.let { it != null && it.length > length * 0.99 } }
        assertEquals(length, sighting.profile!!.length, length * 0.02)
        assertContains(sighting.result, "bearing 09")
        assertEquals(600, sighting.chartPlaces(600).size)
        assertContains(sighting.describeChart(600), "\"seen\":[0")

        val needed = sighting.sight!!.neededHeight
        assertEquals(Sight.HIDDEN, sighting.sight!!.sight)
        assertTrue(sighting.result.startsWith("Hidden"))
        sighting.targetHeight = needed + 1
        waitFor { sighting.sight!!.sight == Sight.VISIBLE }

        // A drag moves the target, and undo brings it back.
        val before = sighting.profile!!.places.last()
        assertTrue(sighting.down(700f, 420f, 8f))
        sighting.move(700f, 200f)
        sighting.up(700f, 200f)
        waitFor { sighting.profile!!.places.last() > before + 0.1 }
        demo.press(ToolKey.UNDO)
        waitFor { sighting.profile!!.places.last() == before }
        demo.press(ToolKey.UNDO)
        demo.press(ToolKey.UNDO)
        assertTrue(sighting.isEmpty)
        waitFor { sighting.profile == null }
    }

    @Test
    fun aProfileHasAnyNumberOfPoints() {
        sighting.mode = SightMode.PROFILE
        click(300f, 400f)
        click(500f, 300f)
        click(700f, 420f)
        sighting.move(900f, 420f)
        assertTrue(demo.secondClick(900f, 420f), "finishes")
        waitFor { sighting.profile?.places?.size.let { it != null } && sighting.result.startsWith("Length") }
        waitFor { sighting.profile!!.length < 50_000 }
        assertNull(sighting.sight)
        demo.press(ToolKey.CANCEL)
        assertNull(demo.activeTool, "nothing was unfinished, so the tool ends")
        assertFalse(sighting.isEmpty)
    }

    @Test
    fun escapeDropsAnUnfinishedLine() {
        click(300f, 400f)
        demo.press(ToolKey.CANCEL)
        assertTrue(sighting.isEmpty)
        assertEquals(sighting, demo.activeTool)
    }

    @Test
    fun aClickShowsTheViewshed() {
        sighting.mode = SightMode.VIEWSHED
        click(500f, 400f)
        waitFor { viewsheds().isNotEmpty() }
        assertContains(sighting.result, "% visible")
        val first = viewsheds().single()
        first.opacity = 0.5f
        sighting.observerHeight = 100.0
        waitFor { viewsheds().single() != first }
        assertEquals(0.5f, viewsheds().single().opacity, "the new one keeps the settings")
        demo.use(null)
        assertNotNull(viewsheds().single(), "it stays after the tool ends")
        sighting.clear()
        waitFor { viewsheds().isEmpty() }
        sighting.lookFrom(20.0, 20.0)
        // Outside the open file, there is the terrain of the whole world.
        waitFor { "% visible" in sighting.result }
    }

    @Test
    fun anAntennaCanBeTurnedOnTheMap() {
        fun coverage() = demo.layers.layers.filter { it.name == "Antenna coverage" }
        fun percent() = sighting.result.substringBefore(" %").toIntOrNull()
        sighting.mode = SightMode.ANTENNA
        sighting.radius = 10_000.0
        click(500f, 400f)
        waitFor { "% covered" in sighting.result }
        assertEquals(1, coverage().size)

        // The highest angle leaves a hole above the antenna.
        val all = percent()!!
        sighting.targetHeight = 3000.0
        waitFor { percent()!! > all }
        val high = percent()!!
        sighting.limitAngles(-90.0, 20.0)
        waitFor { percent()!! < high }

        sighting.isFixed = true
        sighting.beamWidth = 60.0
        val length = (10_000 / (100 * cos(46.5 * PI / 180))).toFloat()
        // The end of the middle line starts in the north. A drag takes it to the east.
        assertTrue(sighting.down(500f, 400f - length, 8f))
        sighting.move(500f + length, 400f)
        sighting.up(500f + length, 400f)
        assertEquals(90.0, sighting.bearing, 0.5)
        waitFor { "% covered" in sighting.result }
        demo.press(ToolKey.UNDO)
        assertEquals(0.0, sighting.bearing)

        // The other modes keep their own numbers, and leave the antenna alone.
        sighting.mode = SightMode.VIEWSHED
        assertEquals(2.0, sighting.targetHeight)
        assertEquals("", sighting.result)
        assertFalse(sighting.down(500f, 400f, 8f))
        sighting.cancelPointer()
        click(500f, 400f)
        waitFor { "% visible" in sighting.result }
        waitFor { coverage().isEmpty() && viewsheds().size == 1 }
    }
}
