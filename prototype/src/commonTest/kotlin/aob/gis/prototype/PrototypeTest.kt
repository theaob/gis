package aob.gis.prototype

import aob.gis.drawing.DrawingTool
import aob.gis.drawing.ShapeEditor
import aob.gis.map.MovingItems
import aob.gis.table.ChoiceColumn
import aob.gis.table.PickMode
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PrototypeTest {
    private var clock = 0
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
    fun theUpdateRateAndTheNumberOfItemsCanChange() {
        val demo = Demo(land, itemCount = 100, width = 800, height = 600)
        val feed = demo.feed
        fun updatesUntil(millis: Int): Long {
            val before = feed.updates
            for (now in clock + 10..millis step 10) feed.advance(now.toDouble())
            clock = millis
            return feed.updates - before
        }
        assertEquals(100, updatesUntil(1000))
        feed.updatesPerSecond = 5.0
        assertEquals(500.0, updatesUntil(2000).toDouble(), 2.0)
        demo.itemCount = 300
        assertEquals(1500.0, updatesUntil(3000).toDouble(), 5.0)
        feed.updatesPerSecond = 0.0
        assertEquals(0, updatesUntil(20_000))
        // A lost connection comes back: the items go on from where the map stopped them.
        val latitude = demo.scene.items.latitude(0)
        feed.updatesPerSecond = 1.0
        updatesUntil(21_000)
        assertTrue(abs(demo.scene.items.latitude(0) - latitude) < 1.0)
        demo.itemCount = 10
        assertEquals(10.0, updatesUntil(22_000).toDouble(), 1.0)
    }

    @Test
    fun itemsMoveEquallyFarAtAnyRate() {
        fun distance(rate: Double): Double {
            val items = MovingItems(200)
            val feed = SimulatedFeed(items)
            val before = List(200) { items.latitude(it) }
            feed.updatesPerSecond = rate
            for (now in 0..4000 step 10) feed.advance(now.toDouble())
            return (0 until 200).sumOf { abs(items.latitude(it) - before[it]) }
        }
        assertEquals(1.0, distance(20.0) / distance(2.0), 0.15)
    }

    @Test
    fun theListFindsItemsAndShowsThemOnTheMap() {
        val demo = Demo(land, itemCount = 300, width = 800, height = 600)
        demo.feed.advance(1000.0)
        val list = demo.list
        val table = list.table
        val speed = table.column("speed")
        assertTrue(list.filter(speed, "> 300"))
        assertFalse(list.filter(speed, "fast"), "not a number, so no filter")
        assertFalse(table.isFiltered)
        list.filter(speed, "> 300")
        list.choose(table.column("side") as ChoiceColumn, setOf(1))
        table.refresh()
        assertTrue(table.rowCount in 1..100)
        for (row in 0 until table.rowCount) assertTrue(demo.name(table.item(row)).startsWith("HOS"))
        list.showColumn(speed, false)
        assertNull(table.filter(speed), "a hidden column has no filter")

        val item = table.item(0)
        list.selection.click(item)
        assertTrue(item in assertNotNull(demo.scene.highlights))
        assertTrue(list.centerPicked(1000))
        val middle = demo.scene.view.toGeographic(400.0, 300.0)
        assertEquals(demo.scene.items.latitude(item), middle[1], 0.1)
        assertEquals(item, demo.scene.itemAt(400f, 300f, 1000, 2f))

        demo.itemCount = 1
        table.refresh()
        assertTrue(table.rowCount <= 1)
    }

    @Test
    fun anAreaOnTheMapHighlightsItemsInTheList() {
        val demo = Demo(land, itemCount = 2000, width = 800, height = 600)
        val selection = demo.list.selection
        fun drag(fromX: Float, toX: Float) {
            demo.selecting.down(fromX, 0f, 8f)
            demo.selecting.move(toX, 600f)
            demo.selecting.up(toX, 600f)
        }
        demo.use(demo.drawing)
        demo.use(demo.selecting)
        assertFalse(demo.drawing.isActive, "one tool at a time")
        drag(0f, 800f)
        val all = selection.size
        assertTrue(all > 1000)
        drag(0f, 400f)
        val left = selection.items
        demo.selecting.heldMode = PickMode.ADD
        drag(400f, 800f)
        assertEquals(all, selection.size)
        demo.selecting.heldMode = null
        demo.selecting.mode = PickMode.REMOVE
        drag(400f, 800f)
        assertTrue(selection.size in 1..left.size)
        assertTrue(left.first() in assertNotNull(demo.scene.highlights))

        demo.selecting.mode = PickMode.REPLACE
        val pixel = demo.scene.view.toPixel(demo.scene.items.longitude(5), demo.scene.items.latitude(5))
        demo.selecting.down(pixel[0].toFloat(), pixel[1].toFloat(), 8f)
        demo.selecting.up(pixel[0].toFloat(), pixel[1].toFloat())
        assertEquals(1, selection.size, "a click picks one item")
        demo.press(ToolKey.CANCEL)
        assertNull(demo.activeTool)
        assertNull(demo.scene.areaSelector)
        assertEquals(1, selection.size, "the items stay highlighted")
    }

    @Test
    fun rightClickAndEscapeWorkTheSameForMeasuringAndDrawing() {
        val demo = Demo(land, itemCount = 10, width = 800, height = 600)
        fun check(tool: MapTool, editor: ShapeEditor) {
            fun start() {
                demo.use(tool)
                editor.tool = DrawingTool.LINE
                for (x in listOf(200f, 400f)) {
                    tool.down(x, 300f, 8f)
                    tool.up(x, 300f)
                }
                assertTrue(editor.isDrawing)
            }
            start()
            demo.press(ToolKey.CANCEL)
            assertEquals(0, editor.layer.size)
            assertTrue(tool.isActive, "the first Escape only drops the line")
            demo.press(ToolKey.CANCEL)
            assertFalse(tool.isActive)

            start()
            assertTrue(demo.secondClick(600f, 300f))
            assertEquals(1, editor.layer.size)
            assertTrue(tool.isActive)
            editor.tool = DrawingTool.LINE
            demo.secondClick(600f, 300f)
            assertFalse(tool.isActive)
            assertEquals(1, editor.layer.size, "it stays on the map")
        }
        check(demo.drawing, demo.drawing.editor)
        check(demo.measuring, demo.measuring.editor)
        assertFalse(demo.secondClick(600f, 300f), "no tool is active")
    }

    @Test
    fun percentilesUseTheNearestRank() {
        val samples = Samples()
        for (i in 1..100) samples.add(i.toDouble())
        assertEquals(95.0, samples.percentile(0.95))
        assertEquals(100.0, samples.max)
    }

    @Test
    fun theBenchmarkRunsToTheEndAndPutsTheMapBack() {
        val demo = Demo(land, itemCount = 100, width = 800, height = 600)
        demo.changeProjection(1)
        val benchmark = Benchmark(demo, "Test", items = 200, manyItems = 300)
        val steps = HashSet<String>()
        var now = 0.0
        while (benchmark.report == null && now < 120_000) {
            now += 16.0
            benchmark.frameStarted(now, 16.0)
            demo.feed.advance(now)
            demo.scene.advanceGlobe(now.toInt())
            benchmark.frameFinished(2.0)
            steps += benchmark.progress
        }
        val report = assertNotNull(benchmark.report)
        assertEquals(8, steps.size)
        assertContains(report, "1  200 arrows, whole world")
        assertContains(report, "8  300 symbols, moving the map")
        assertContains(report, "One projection change: ")
        assertContains(report, Regex("16\\.0 +16\\.0 +16\\.0 +2\\.0 +2\\.0 +yes"))
        assertEquals(100, demo.itemCount)
        assertEquals(1, demo.projection)
        assertFalse(demo.showsGlobe)
    }

    @Test
    fun theSearchForACauseLeavesOutOnePartAtATime() {
        val demo = Demo(land, itemCount = 100, width = 800, height = 600)
        val benchmark = Benchmark(demo, "Test", items = 200, speed = 10.0, findsCause = true)
        val steps = HashMap<String, Triple<Boolean, Boolean, Boolean>>()
        var now = 0.0
        while (benchmark.report == null && now < 60_000) {
            now += 16.0
            benchmark.frameStarted(now, 16.0)
            demo.scene.advanceGlobe(now.toInt())
            benchmark.frameFinished(2.0)
            val scene = demo.scene
            steps[benchmark.progress] = Triple(scene.itemLayer.isVisible, scene.lines.all { it.isVisible }, demo.showsHeadings)
        }
        val report = assertNotNull(benchmark.report)
        assertContains(report, "13 200 symbols, globe, once more")
        fun step(name: String) = steps.entries.single { it.key.endsWith(name) }.value
        assertEquals(Triple(true, true, true), step("200 symbols, globe"))
        assertEquals(Triple(false, true, true), step("symbols hidden, globe"))
        assertEquals(Triple(true, false, true), step("globe, no coastlines"))
        assertEquals(Triple(true, true, false), step("world, no heading lines"))
        assertFalse(demo.showsGlobe)
        assertTrue(demo.scene.lines.all { it.isVisible })
    }

    @Test
    fun aCancelledBenchmarkPutsTheMapBackToo() {
        val demo = Demo(land, itemCount = 100, width = 800, height = 600)
        val benchmark = Benchmark(demo, "Test", items = 200)
        benchmark.frameStarted(0.0, 16.0)
        assertEquals(200, demo.itemCount)
        benchmark.cancel()
        assertEquals(100, demo.itemCount)
    }

    @Test
    fun theLayerListMovesLayersPastThoseItLeavesOut() {
        val demo = Demo(land, itemCount = 10, width = 800, height = 600)
        val list = demo.layers
        fun names() = list.layers.map { it.name }
        assertEquals(listOf("Measurements", "Tactical graphics", "Drawings", "Line of sight", "Moving items", "Coastlines", "Grid"), names())
        val handles = demo.scene.layers.last()
        assertEquals("", handles.name)
        val items = demo.scene.itemLayer
        list.move(items, 0)
        assertEquals(listOf("Moving items", "Measurements", "Tactical graphics", "Drawings", "Line of sight", "Coastlines", "Grid"), names())
        assertEquals(handles, demo.scene.layers.last(), "the handles stay on top")
        list.move(items, 6)
        assertEquals(listOf("Measurements", "Tactical graphics", "Drawings", "Line of sight", "Coastlines", "Grid", "Moving items"), names())
        assertEquals(items, list.layer(list.number(items)))
    }

    @Test
    fun zoomRangesUseLevels() {
        val demo = Demo(land, itemCount = 10, width = 800, height = 600, pixelRatio = 1.5f)
        val list = demo.layers
        val items = demo.scene.itemLayer
        for (level in LayerList.LEVELS) {
            list.setLastZoom(items, null)
            list.setFirstZoom(items, level)
            assertEquals(level, list.firstZoom(items))
            demo.scene.view.lookAt(0.0, 0.0, items.maxMetresPerPixel)
            assertEquals(level.toDouble(), list.zoom, 1e-9)
            assertTrue(list.isShown(items))
        }
        list.setLastZoom(items, 5)
        assertEquals(5 to 5, list.firstZoom(items) to list.lastZoom(items), "the range is never empty")
        list.setFirstZoom(items, null)
        assertNull(list.firstZoom(items))
    }

    @Test
    fun anotherBackgroundKeepsPlaceAndSettings() {
        val demo = Demo(land, itemCount = 10, width = 800, height = 600)
        val satellite = Background.NAMES.indexOf("Satellite")
        demo.background.choose(satellite, 1f)
        val list = demo.layers
        assertEquals("Satellite (background)", list.layers.last().name)
        list.layers.last().opacity = 0.4f
        list.move(list.layers.last(), 1)
        demo.background.choose(satellite + 1, 1f)
        assertEquals("Streets (background)", list.layers[1].name)
        assertEquals(0.4f, list.layers[1].opacity)
        assertEquals(8, list.layers.size)
        val credit = demo.background.attribution
        assertTrue(credit.isNotEmpty())
        list.layers[1].isVisible = false
        assertEquals("", demo.background.attribution)

        // The benchmark needs all items on an empty map, and puts everything back.
        demo.scene.itemLayer.isVisible = false
        val before = list.layers.map { it.name }
        val benchmark = Benchmark(demo, "Test", items = 200)
        assertTrue(demo.scene.itemLayer.isVisible)
        benchmark.frameStarted(0.0, 16.0)
        benchmark.cancel()
        assertEquals(before, list.layers.map { it.name })
        assertFalse(demo.scene.itemLayer.isVisible)
        assertFalse(list.layers[1].isVisible)
        assertEquals(0.4f, list.layers[1].opacity)
    }
}
