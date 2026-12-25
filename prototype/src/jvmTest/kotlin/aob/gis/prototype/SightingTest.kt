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

    private fun layers(kind: String) = demo.layers.layers.filter { it.name.startsWith("$kind ") }
    private fun viewsheds() = layers("Viewshed")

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
        // The height of the target and both clicks.
        repeat(3) { demo.press(ToolKey.UNDO) }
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
        fun coverage() = layers("Antenna")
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
        click(700f, 400f)
        waitFor { "% visible" in sighting.result }
        assertEquals(1, coverage().size)
        assertEquals(1, viewsheds().size)
    }

    @Test
    fun manyAnalysesStayOnTheMap() {
        sighting.mode = SightMode.ANTENNA
        sighting.radius = 5_000.0
        click(200f, 200f)
        click(500f, 400f)
        sighting.targetHeight = 1000.0
        sighting.mode = SightMode.VIEWSHED
        click(800f, 200f)
        sighting.mode = SightMode.LINE
        click(300f, 600f)
        click(600f, 650f)
        waitFor { sighting.names.none { "working" in it } }
        assertEquals(listOf("Antenna 1", "Antenna 2", "Viewshed 1", "Line of sight 1"), sighting.names.map { it.substringBefore(':') })
        waitFor { layers("Antenna").size == 2 && viewsheds().size == 1 }
        assertEquals(3, sighting.selectedIndex)
        assertNotNull(sighting.sight)

        // A click on a point selects it, with its own numbers.
        click(200f, 200f)
        assertEquals(4, sighting.names.size)
        assertEquals(SightMode.ANTENNA, sighting.mode)
        assertEquals(100.0, sighting.targetHeight)
        sighting.select(1)
        assertEquals(1000.0, sighting.targetHeight)
        sighting.update()
        assertNull(sighting.sight)

        // One goes, the others stay. The next one takes the free name.
        demo.press(ToolKey.REMOVE)
        waitFor { layers("Antenna").size == 1 }
        assertEquals(3, sighting.names.size)
        assertEquals(-1, sighting.selectedIndex)
        demo.press(ToolKey.REMOVE)
        assertEquals(3, sighting.names.size, "nothing is selected")
        demo.press(ToolKey.UNDO)
        waitFor { layers("Antenna").size == 2 && sighting.names.none { "working" in it } }
        assertEquals(1, sighting.selectedIndex)
        sighting.clear()
        waitFor { layers("Antenna").isEmpty() && viewsheds().isEmpty() }
        demo.press(ToolKey.UNDO)
        assertEquals(4, sighting.names.size)
        repeat(30) { click(100f + 25 * it, 750f) }
        assertEquals(20, sighting.names.size)
        assertContains(sighting.result, "room for 20")
    }

    @Test
    fun anAntennaHasSeveralTargetAltitudes() {
        sighting.mode = SightMode.ANTENNA
        sighting.radius = 10_000.0
        click(500f, 400f)
        sighting.addTarget()
        sighting.setTargetHeight(1, 2000.0)
        sighting.setTargetColor(1, 0x123456)
        waitFor { "2000 m: " in sighting.result }
        assertEquals(listOf(100.0, 2000.0), sighting.targets.map { it.height })
        assertEquals(0x123456, sighting.targets[1].rgb)
        fun percents() = Regex("(\\d+) % covered").findAll(sighting.result).map { it.groupValues[1].toInt() }.toList()
        val (low, high) = percents()
        assertTrue(low < high, sighting.result)
        assertContains(sighting.names.single(), "$low to $high %")
        assertContains(sighting.describe(), """"targets":[{"height":100.0,"color":"#3ddc97"},{"height":2000.0,"color":"#123456"}]""")

        // At 100 m above the sea, everything here is inside the mountains.
        sighting.isAboveSea = true
        waitFor { percents().first() == 0 }

        // The next antenna starts with the same altitudes, and can have others.
        click(200f, 200f)
        assertEquals(2, sighting.targets.size)
        assertTrue(sighting.isAboveSea)
        sighting.removeTarget(1)
        sighting.removeTarget(0)
        assertEquals(listOf(100.0), sighting.targets.map { it.height }, "one stays")
        sighting.select(0)
        assertEquals(2, sighting.targets.size)
        repeat(10) { sighting.addTarget() }
        assertEquals(Sighting.MAX_TARGETS, sighting.targets.size)
        assertEquals(Sighting.MAX_TARGETS, sighting.targets.map { it.rgb }.toSet().size)
        demo.press(ToolKey.UNDO)
        assertEquals(Sighting.MAX_TARGETS - 1, sighting.targets.size)
        sighting.mode = SightMode.VIEWSHED
        assertFalse(sighting.isAboveSea)
    }

    @Test
    fun severalAntennasBecomeOne() {
        fun percent() = Regex("(\\d+) % covered").find(sighting.result)!!.groupValues[1].toInt()
        fun overlap() = Regex("(\\d+) % by two").find(sighting.result)!!.groupValues[1].toInt()
        fun names() = sighting.names.map { it.substringBefore(':') }
        sighting.mode = SightMode.ANTENNA
        sighting.radius = 10_000.0
        sighting.targetHeight = 1000.0
        click(450f, 400f)
        click(550f, 400f)
        sighting.addTarget()
        click(200f, 200f)
        sighting.mode = SightMode.VIEWSHED
        click(800f, 700f)
        waitFor { layers("Antenna").size == 3 }

        sighting.merge(listOf(1, 0, 3))
        assertEquals(listOf("Merged 1", "Antenna 1", "Antenna 2", "Antenna 3", "Viewshed 1"), names(), "a viewshed can't be merged")
        assertTrue(sighting.isMerged && sighting.isPart(1) && sighting.isPart(2) && !sighting.isPart(3))
        assertEquals(listOf(0, 3), sighting.mergeable)
        assertEquals(listOf(1000.0, 2000.0), sighting.targets.map { it.height }, "the altitudes of both")
        assertEquals(2, sighting.targets.map { it.rgb }.toSet().size)
        waitFor { "by two or more" in sighting.result && layers("Merged").size == 1 && layers("Antenna").size == 1 }
        assertContains(sighting.result, "2 antennas together")
        val together = percent()
        val both = overlap()
        assertTrue(both in 1 until together, sighting.result)
        sighting.showsOverlap = true
        val before = layers("Merged").single()
        waitFor { layers("Merged").singleOrNull().let { it != null && it != before } }

        // A part can still be changed, and the merged one follows.
        sighting.select(2)
        assertContains(sighting.result, "Part of Merged 1")
        assertEquals(2, sighting.targets.size)
        sighting.isFixed = true
        sighting.beamWidth = 10.0
        sighting.select(0)
        waitFor { overlap() < both }
        assertTrue(sighting.down(550f, 400f, 8f))
        sighting.move(900f, 600f)
        sighting.up(900f, 600f)
        sighting.select(0)
        waitFor { overlap() == 0 }

        // The next click makes an antenna on its own, with the numbers of the last one.
        click(300f, 700f)
        assertEquals(10.0, sighting.beamWidth)
        assertEquals(6, sighting.names.size)
        demo.press(ToolKey.UNDO)

        // All three become one, and taking one out leaves the other two.
        sighting.merge(listOf(0, 3))
        assertEquals(listOf("Merged 1", "Antenna 1", "Antenna 2", "Antenna 3", "Viewshed 1"), names())
        assertTrue(sighting.isPart(3))
        waitFor { "3 antennas together" in sighting.result && layers("Antenna").isEmpty() }
        sighting.split(1)
        assertEquals(listOf("Merged 1", "Antenna 2", "Antenna 3", "Antenna 1", "Viewshed 1"), names())
        sighting.remove(1)
        assertEquals(listOf("Antenna 3", "Antenna 1", "Viewshed 1"), names(), "one alone is not merged")
        repeat(2) { demo.press(ToolKey.UNDO) }
        waitFor { "3 antennas together" in sighting.result }
        sighting.split(0)
        assertEquals(listOf("Antenna 1", "Antenna 2", "Antenna 3", "Viewshed 1"), names())
        waitFor { layers("Merged").isEmpty() && layers("Antenna").size == 3 }
        demo.press(ToolKey.UNDO)
        assertTrue(sighting.isMerged)
    }

    @Test
    fun theResultFollowsThePointer() {
        sighting.mode = SightMode.VIEWSHED
        sighting.radius = 20_000.0
        sighting.move(300f, 300f)
        assertEquals("", sighting.result, "only if it is switched on")
        sighting.followsPointer = true
        val results = HashSet<String>()
        for (x in 300..600 step 30) {
            val before = sighting.result
            sighting.move(x.toFloat(), 300f)
            // The one from before stays until the new one is there, which takes longer on a busy computer.
            waitFor { "% visible" in sighting.result && sighting.result != before }
            results += sighting.result
        }
        assertTrue(results.size > 5, "$results")
        assertTrue(sighting.isEmpty)
        assertTrue(viewsheds().isEmpty(), "it is no layer of its own")

        // At rest, it is as exact as after the click.
        Thread.sleep(200)
        val end = System.nanoTime() + 1_500_000_000
        waitFor { System.nanoTime() > end }
        val exact = sighting.result
        click(600f, 300f)
        val later = System.nanoTime() + 1_500_000_000
        waitFor { System.nanoTime() > later }
        assertEquals(exact, sighting.result)
        assertEquals(1, viewsheds().size)
        assertEquals(1, sighting.names.size)

        sighting.move(400f, 500f)
        waitFor { sighting.result != exact }
        sighting.leave()
        waitFor { true }
        assertEquals(exact, sighting.result, "the selected one again")
    }
}
