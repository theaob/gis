package aob.gis.map

import aob.gis.projection.PolarStereographic
import aob.gis.projection.TransverseMercator
import aob.gis.projection.WebMercator
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ItemClusteringTest {
    private fun scene(items: MovingItems, clustering: ItemClustering?, width: Int = 1000, height: Int = 800) =
        MapScene(MapView(WebMercator, width, height), emptyList(), items).also { it.clustering = clustering }

    private fun MovingItems.place(item: Int, longitude: Double, latitude: Double, rgb: Int = 0xFF0000) {
        setColor(item, rgb)
        update(item, longitude, latitude, 0f, 0f, 0)
    }

    private fun randomItems(count: Int, seed: Int = 1): MovingItems {
        val random = Random(seed)
        return MovingItems(count).also { items ->
            repeat(count) {
                items.setColor(it, random.nextInt(4) * 0x3F)
                items.update(
                    it, random.nextDouble(-180.0, 180.0), random.nextDouble(-80.0, 80.0),
                    random.nextFloat() * 360, random.nextFloat() * 300, 0,
                )
            }
        }
    }

    @Test
    fun clusteringIsOffByDefault() {
        val scene = MapScene(MapView(WebMercator, 100, 100), emptyList(), MovingItems(1))
        assertNull(scene.clustering)
        assertNull(scene.refreshClustering(0))
    }

    @Test
    fun everyVisibleItemIsShownExactlyOnce() {
        val items = randomItems(5000)
        val clustering = ItemClustering(minimumItems = 3)
        val scene = scene(items, clustering)
        val projections = listOf(
            WebMercator, TransverseMercator.utm(35, north = true), PolarStereographic.ARCTIC,
        )
        for (projection in projections) {
            scene.changeProjection(projection)
            scene.view.showAll()
            scene.refreshClustering(1000)
            assertTrue(clustering.groupCount > 0, projection.name)
            val seen = IntArray(items.capacity)
            for (i in 0 until clustering.singleCount) seen[clustering.singles[i]]++
            for (group in 0 until clustering.groupCount) {
                val members = clustering.items(group)
                assertEquals(clustering.itemCount(group), members.size)
                assertTrue(members.size >= 3)
                for (item in members) seen[item]++
                var colored = 0
                clustering.forEachColor(group) { _, count -> colored += count }
                assertEquals(members.size, colored)
            }
            for (item in 0 until items.capacity) {
                val visible = items.records[item * MovingItems.RECORD_SIZE + MovingItems.COLOR] != 0
                // With all of the map on the screen, only items the projection can't show are left out.
                assertEquals(if (visible) 1 else 0, seen[item], "${projection.name}, item $item")
            }
        }
    }

    @Test
    fun markersKeepTheirDistanceAlsoAcrossLongitude180() {
        val clustering = ItemClustering()
        for (width in listOf(1000, 700)) {
            for (scale in listOf(1e9, 9000.0)) {
                val scene = scene(randomItems(20_000), clustering, width)
                scene.view.lookAt(180.0, 20.0, scale)
                scene.refreshClustering(0)
                val pixels = scene.view.metresPerPixel * scene.grid.unitsPerMetre
                val records = clustering.groupRecords
                for (a in 0 until clustering.groupCount) for (b in 0 until a) {
                    val atA = a * MovingItems.RECORD_SIZE
                    val atB = b * MovingItems.RECORD_SIZE
                    val x = (records[atA] - records[atB]) / pixels
                    val y = (records[atA + 1].toDouble() - records[atB + 1]) / pixels
                    assertTrue(hypot(x, y) > 55.9, "groups $a and $b are ${hypot(x, y)} pixels apart")
                }
            }
        }
    }

    @Test
    fun panningDoesNotChangeTheGroupsInTheMiddle() {
        val clustering = ItemClustering()
        val scene = scene(randomItems(20_000), clustering)
        scene.view.lookAt(10.0, 20.0, 5000.0)
        scene.refreshClustering(0)
        val before = clustering.items(clustering.groupAt(scene, 10.0, 20.0))
        val version = clustering.version
        scene.view.pan(400.0, 0.0)
        scene.refreshClustering(1)
        assertTrue(clustering.version > version, "the view left the grouped area")
        assertContentEquals(before, clustering.items(clustering.groupAt(scene, 10.0, 20.0)))
    }

    /** The group nearest to a place. */
    private fun ItemClustering.groupAt(scene: MapScene, longitude: Double, latitude: Double): Int {
        return (0 until groupCount).minBy {
            val place = scene.view.toGeographic(screenX(it, 0), screenY(it, 0))
            hypot(place[0] - longitude, place[1] - latitude)
        }
    }

    @Test
    fun aStillViewIsGroupedAgainOnlyAfterTheRefreshTime() {
        val clustering = ItemClustering(refreshMillis = 250)
        val scene = scene(randomItems(100), clustering)
        scene.refreshClustering(1000)
        val version = clustering.version
        scene.refreshClustering(1249)
        assertEquals(version, clustering.version)
        scene.refreshClustering(1250)
        assertEquals(version + 1, clustering.version)
        scene.changeProjection(PolarStereographic.ARCTIC)
        scene.refreshClustering(1251)
        assertEquals(version + 2, clustering.version)
    }

    @Test
    fun aMixedGroupKeepsItsColours() {
        val items = MovingItems(4)
        for (item in 0..2) items.place(item, 29.0, 41.0, 0x3366CC)
        items.place(3, 29.0, 41.0, 0xFF1100)
        val clustering = ItemClustering()
        scene(items, clustering).refreshClustering(0)
        assertEquals(1, clustering.groupCount)
        val colors = ArrayList<Pair<Int, Int>>()
        clustering.forEachColor(0) { rgb, count -> colors += rgb to count }
        assertEquals(listOf(0x3366CC to 3, 0xFF1100 to 1), colors)
    }

    @Test
    fun manyColoursEndInGrey() {
        val items = MovingItems(12)
        for (item in 0 until 12) items.place(item, 29.0, 41.0, 0x10 + item)
        val clustering = ItemClustering()
        scene(items, clustering).refreshClustering(0)
        val counts = ArrayList<Int>()
        clustering.forEachColor(0) { _, count -> counts += count }
        assertEquals(List(8) { 1 } + 4, counts)
    }

    @Test
    fun chosenAndHiddenItemsAreNeverGrouped() {
        val items = MovingItems(5)
        for (item in 0 until 5) items.place(item, 29.0, 41.0)
        items.hide(4)
        val clustering = ItemClustering(keepSingle = { it == 2 })
        scene(items, clustering).refreshClustering(0)
        assertContentEquals(intArrayOf(0, 1, 3), clustering.items(0))
        assertEquals(listOf(2), clustering.singles.take(clustering.singleCount))
        assertEquals(listOf(0, 0, -1, 0, -1), List(5) { clustering.groupOf(it) })
    }

    @Test
    fun nothingIsGroupedWhenZoomedInFar() {
        val items = MovingItems(3)
        for (item in 0 until 3) items.place(item, 29.0, 41.0)
        val clustering = ItemClustering(minimumMetresPerPixel = 2.0)
        val scene = scene(items, clustering)
        scene.view.lookAt(29.0, 41.0, 2.5)
        scene.refreshClustering(0)
        assertEquals(1, clustering.groupCount)
        scene.view.lookAt(29.0, 41.0, 1.9)
        scene.refreshClustering(0)
        assertEquals(0, clustering.groupCount)
        assertEquals(3, clustering.singleCount)
    }

    @Test
    fun aMarkerMovesWithItsItemsAndCanBeClicked() {
        val items = MovingItems(2)
        for (item in 0..1) {
            items.setColor(item, 0xFFFFFF)
            items.update(item, 0.0, 0.0, 90f, 1000f, 0)
        }
        val clustering = ItemClustering(refreshMillis = 5000)
        val scene = scene(items, clustering)
        scene.view.lookAt(0.0, 0.0, 100.0)
        scene.refreshClustering(0)
        assertTrue(abs(clustering.screenX(0, 0) - 500) < 0.1)
        // 1000 m/s for 4 s at 100 m per pixel.
        assertTrue(abs(clustering.screenX(0, 4000) - 540) < 0.1, "at ${clustering.screenX(0, 4000)}")
        assertEquals(0, clustering.groupAt(545.0, 400.0, 4000))
        assertEquals(-1, clustering.groupAt(500.0, 400.0, 4000))
    }

    @Test
    fun theMeshLeavesOutGroupedItems() {
        val items = MovingItems(3)
        items.place(0, 0.0, 0.0)
        items.place(1, 0.0, 0.0)
        items.place(2, 90.0, 0.0)
        val scene = scene(items, ItemClustering())
        val mesh = MeshBuilder(scene)
        assertEquals(1, mesh.buildItems(0, 10f))
        scene.clustering = null
        assertEquals(3, mesh.buildItems(0, 10f))
    }

    @Test
    fun updatesDuringClusteringAreDrawnAfterIt() {
        val items = MovingItems(100)
        val scene = scene(items, null)
        val device = RecordingDevice()
        val renderer = MapRenderer(device, scene, 0)
        renderer.draw(0, 5f)
        scene.clustering = ItemClustering()
        for (item in 0 until 100) items.place(item, 29.0, 41.0)
        renderer.draw(1, 5f)
        val groupedInstances = device.drawn.toList()
        assertTrue(groupedInstances.none { it == 100 }, "grouped items are not drawn one by one")
        assertTrue(groupedInstances.last() > 1, "a marker has a ring, a disc and digits")
        scene.clustering = null
        renderer.draw(2, 5f)
        assertEquals(listOf(100), device.drawn)
        assertTrue(device.buffers.any { it.contentEquals(items.records) })
    }

    @Test
    fun theNumberOfItemsCanChangeWhileTheMapIsRunning() {
        val items = randomItems(100)
        val clustering = ItemClustering()
        val scene = scene(items, clustering)
        val device = RecordingDevice()
        val renderer = MapRenderer(device, scene, 0)
        val longitude = items.longitude(7)
        for (count in listOf(500, 20)) {
            items.resize(count)
            assertEquals(longitude, items.longitude(7))
            scene.clustering = clustering
            renderer.draw(1, 5f)
            assertTrue((0 until clustering.singleCount).all { clustering.singles[it] < count })
            scene.clustering = null
            renderer.draw(2, 5f)
            // New items are hidden at first.
            val visible = minOf(count, 100)
            assertEquals(listOf(visible), device.drawn)
            val records = items.records.copyOf(visible * MovingItems.RECORD_SIZE)
            assertTrue(device.buffers.any { it.contentEquals(records) })
        }
    }

    @Test
    fun headingLinesAreDrawnForSingleItemsOnly() {
        val items = randomItems(100)
        val scene = scene(items, null)
        val device = RecordingDevice()
        val renderer = MapRenderer(device, scene, 0)
        renderer.draw(0, 5f)
        assertEquals(listOf(100), device.drawn, "they are off at first")
        scene.headings = HeadingLines()
        renderer.draw(0, 5f)
        assertEquals(listOf(100, 100), device.drawn)
        val clustering = ItemClustering()
        scene.clustering = clustering
        renderer.draw(0, 5f)
        assertEquals(listOf(clustering.singleCount, clustering.singleCount), device.drawn.take(2))
    }

    @Test
    fun aHeadingLinePointsWhereTheItemGoes() {
        val view = MapView(WebMercator, 1000, 800).also { it.lookAt(0.0, 0.0, 100.0) }
        val items = MovingItems(3)
        val scene = MapScene(view, emptyList(), items)
        // To the east, and a second one that stands still. The third is off the screen.
        for ((item, speed) in listOf(10f, 0f, 10f).withIndex()) {
            items.setColor(item, 0x80E0FF)
            items.setIcon(item, scene.icons.add(IconImage(40, 20, IntArray(800) { -1 })))
            items.update(item, if (item == 2) 90.0 else 0.0, 0.0, 90f, speed, 0)
        }
        val mesh = MeshBuilder(scene)
        assertEquals(0, mesh.buildHeadings(0, 10f))
        scene.headings = HeadingLines(lengthPixels = 30f, widthPixels = 2f, headPixels = 10f)
        assertEquals(1, mesh.buildHeadings(0, 10f, iconScale = 0.5f))
        // Half the icon is 10 pixels wide, and the arrow reaches 15 further.
        val x = (0 until 12).map { mesh.positions[2 * it] }
        val y = (0 until 12).map { mesh.positions[2 * it + 1] }
        assertEquals(500f, x.min(), 0.01f)
        assertEquals(525f, x.max(), 0.01f)
        assertEquals(400f, y[x.indexOf(x.max())], 0.01f)
        assertEquals(397.75f, y.min(), 0.01f)
        assertEquals(402.25f, y.max(), 0.01f)
        assertEquals(0xFF80E0FF.toInt(), mesh.colors[0])
        // To the north, half the icon is 5 pixels high.
        items.update(0, 0.0, 0.0, 0f, 10f, 0)
        mesh.buildHeadings(0, 10f, iconScale = 0.5f)
        assertEquals(380f, (0 until 12).minOf { mesh.positions[2 * it + 1] }, 0.01f)
    }

    @Test
    fun numbersStayShort() {
        for ((count, label) in listOf(9999 to "9999", 12_999 to "12k")) {
            val items = MovingItems(count)
            for (item in 0 until count) items.place(item, 29.0, 41.0)
            val clustering = ItemClustering()
            scene(items, clustering).refreshClustering(0)
            assertEquals(label, clustering.label(0))
        }
    }

    private class RecordingDevice : GraphicsDevice {
        val buffers = ArrayList<IntArray>()
        val drawn = ArrayList<Int>()
        private var pipelines = 0

        override fun createPipeline(
            vertexShader: String,
            fragmentShader: String,
            attributes: List<Attribute>,
            blends: Boolean,
        ) = pipelines++

        override fun createBuffer(pipeline: Int): Int {
            buffers += IntArray(0)
            return buffers.size - 1
        }

        override fun resizeBuffer(buffer: Int, size: Int) {
            buffers[buffer] = IntArray(size)
        }

        override fun writeBuffer(buffer: Int, data: IntArray, from: Int, to: Int) {
            data.copyInto(buffers[buffer], from, from, to)
        }

        override fun createTexture(mipmaps: Boolean) = 0
        override fun resizeTexture(texture: Int, width: Int, height: Int) = Unit
        override fun writeTexture(texture: Int, x: Int, y: Int, width: Int, height: Int, pixels: IntArray, from: Int) = Unit
        override fun bindTexture(texture: Int) = Unit

        override fun beginFrame(width: Int, height: Int, rgb: Int) = drawn.clear()
        override fun beginGroup() = Unit
        override fun endGroup() = 0

        override fun draw(pipeline: Int, buffer: Int, instances: Int, ints: IntArray, floats: FloatArray) {
            drawn += instances
        }
    }
}
