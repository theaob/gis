package aob.gis.benchmarks

import aob.gis.formats.GeoJson
import aob.gis.geometry.Triangulator
import aob.gis.index.PackedRTree
import aob.gis.map.Attribute
import aob.gis.map.EllipseForm
import aob.gis.map.Glyph
import aob.gis.map.GraphicsDevice
import aob.gis.map.IconImage
import aob.gis.map.ItemClustering
import aob.gis.map.LabelFont
import aob.gis.map.LineForm
import aob.gis.map.MapRenderer
import aob.gis.map.MapScene
import aob.gis.map.MapView
import aob.gis.map.MovingItems
import aob.gis.map.PolygonForm
import aob.gis.map.RectangleForm
import aob.gis.map.ScreenBox
import aob.gis.map.ScreenPolygon
import aob.gis.map.Shape
import aob.gis.map.ShapeLayer
import aob.gis.projection.PolarStereographic
import aob.gis.projection.Projection
import aob.gis.projection.TransverseMercator
import aob.gis.projection.WebMercator
import aob.gis.prototype.Demo
import aob.gis.prototype.LabelMode
import aob.gis.table.Filter
import kotlinx.serialization.json.JsonObject
import org.maplibre.spatialk.geojson.FeatureCollection
import org.maplibre.spatialk.geojson.LineString
import org.maplibre.spatialk.geojson.MultiPolygon
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.round
import kotlin.math.sin
import kotlin.random.Random
import kotlin.time.TimeSource

/** Runs every benchmark that needs only the processor, and prints one line for each. */
internal fun runBenchmarks(platform: String, landGeoJson: ByteArray) {
    println(platform)
    projections()
    projectionChange(landGeoJson)
    frameWork(landGeoJson)
    labels(landGeoJson)
    aMillionItems(landGeoJson)
    grouping(landGeoJson)
    selecting(landGeoJson)
    shapes()
    itemList(landGeoJson)
    parsing(landGeoJson)
    index()
}

/** Keeps results alive, so that a compiler cannot remove the work that made them. */
private var sink = 0.0

/**
 * Median time of [action] in milliseconds, after enough runs for the compiler to settle. The time of
 * [prepare], which comes before each run, does not count.
 */
internal fun measure(
    warmUpMillis: Int = 1500, runs: Int = 25, prepare: () -> Unit = {}, action: () -> Double,
): Double {
    val start = TimeSource.Monotonic.markNow()
    while (start.elapsedNow().inWholeMilliseconds < warmUpMillis) {
        prepare()
        sink += action()
    }
    val times = DoubleArray(runs) {
        prepare()
        val run = TimeSource.Monotonic.markNow()
        sink += action()
        run.elapsedNow().inWholeNanoseconds / 1e6
    }
    times.sort()
    return times[runs / 2]
}

internal fun Double.rounded(digits: Int = 2): String {
    var scale = 1.0
    repeat(digits) { scale *= 10 }
    return (round(this * scale) / scale).toString()
}

private fun projections() {
    val count = 100_000
    val random = Random(1)
    val source = DoubleArray(count * 2) {
        if (it % 2 == 0) random.nextDouble(0.0, 50.0) else random.nextDouble(1.0, 80.0)
    }
    val target = DoubleArray(count * 2)
    val projections = listOf<Projection>(
        WebMercator,
        TransverseMercator.utm(35, north = true),
        PolarStereographic.ARCTIC,
    )
    for (projection in projections) {
        val millis = measure {
            projection.forward(source, 0, target, 0, count)
            target[count]
        }
        println("  Project 100,000 points, ${projection.name}: ${millis.rounded()} ms")
    }
}

private fun projectionChange(land: ByteArray) {
    val demo = Demo(land, Demo.ITEM_COUNT, 1920, 1080)
    demo.scene.view.lookAt(29.0, 45.0, 2000.0)
    var next = 0
    val renderer = MapRenderer(NullDevice(), demo.scene, 0)
    // Each run is one round of all four projections, so divide by four.
    val millis = measure {
        repeat(4) {
            next = (next + 1) % 4
            demo.changeProjection(next)
            renderer.draw(0, 5f)
        }
        demo.scene.view.centerX
    } / 4
    println("  Change projection, 100,000 items and ${demo.staticPoints} static points: ${millis.rounded()} ms")
}

/** One frame at 60 frames per second, with every item updated once per second. */
private fun frameWork(land: ByteArray) {
    val demo = Demo(land, Demo.ITEM_COUNT, 1920, 1080)
    val renderer = MapRenderer(NullDevice(), demo.scene, 0)
    var now = 0.0
    val millis = measure(runs = 101) {
        now += 1000.0 / 60
        demo.feed.advance(now)
        renderer.draw(now.toInt(), 5f)
        now
    }
    println("  One frame of updates (1,667 items), without the upload: ${millis.rounded(3)} ms")
}

/** The same frame with labels, which are laid out on the processor. Every item has one. */
private fun labels(land: ByteArray) {
    val demo = Demo(land, Demo.ITEM_COUNT, 1920, 1080, BlockFont)
    val renderer = MapRenderer(NullDevice(), demo.scene, 0)
    var now = 0.0
    val places = listOf("the whole world" to 1e9, "a region" to 1000.0)
    for (all in listOf(false, true)) for ((place, metresPerPixel) in places) {
        demo.labelMode = if (all) LabelMode.ALL else LabelMode.WHERE_THEY_FIT
        demo.labels?.maxMetresPerPixel = Double.POSITIVE_INFINITY
        demo.scene.view.lookAt(33.0, 38.0, metresPerPixel)
        val millis = measure(runs = 101) {
            now += 1000.0 / 60
            demo.feed.advance(now)
            renderer.draw(now.toInt(), 5f)
            now
        }
        println("  The same frame with labels, $place (${demo.labels?.drawnCount} ${if (all) "in sight of all" else "fit"}): ${millis.rounded()} ms")
    }
}

/** One frame at 60 frames per second with a million items, each updated once per second. */
private fun aMillionItems(land: ByteArray) {
    val demo = Demo(land, Demo.MAX_ITEM_COUNT, 1920, 1080, BlockFont)
    val renderer = MapRenderer(NullDevice(), demo.scene, 0)
    var now = 0.0
    val feed = measure(runs = 101) {
        now += 1000.0 / 60
        demo.feed.advance(now)
        now
    }
    println("  A million items, one frame of updates (16,667 items): ${feed.rounded()} ms")
    for (mode in LabelMode.entries) {
        demo.labelMode = mode
        demo.labels?.maxMetresPerPixel = Double.POSITIVE_INFINITY
        val millis = measure(runs = 101) {
            now += 1000.0 / 60
            demo.feed.advance(now)
            // As large as the symbols of the demo are at this scale.
            renderer.draw(now.toInt(), 12f)
            now
        }
        println("  The same with drawing, labels $mode (${demo.labels?.drawnCount}): ${millis.rounded()} ms")
    }
}

/** Letters without a picture of their own, because only the layout is measured. */
private object BlockFont : LabelFont {
    override val lineHeight = 15f
    override val ascent = 12f
    override fun draw(codePoint: Int) = Glyph(IconImage(7, 10, IntArray(70) { -1 }, 0f, 10f), 7f)
}

/** Grouping again on every frame, which is what a fast zoom costs at most. */
private fun grouping(land: ByteArray) {
    val demo = Demo(land, Demo.ITEM_COUNT, 1920, 1080)
    // The time stands still, so without a refresh time of 0 only the first frame would group.
    val clustering = ItemClustering(refreshMillis = 0)
    demo.scene.clustering = clustering
    val renderer = MapRenderer(NullDevice(), demo.scene, 0)
    for ((place, metresPerPixel) in listOf("the whole world" to 1e9, "a region" to 1000.0)) {
        demo.scene.view.lookAt(33.0, 38.0, metresPerPixel)
        val millis = measure {
            renderer.draw(500, 5f)
            clustering.groupCount.toDouble()
        }
        println("  Group 100,000 items, $place (${clustering.groupCount} groups): ${millis.rounded()} ms")
    }
}

/** Finding the items in an area that covers most of the screen, and highlighting them on the map and in the list. */
private fun selecting(land: ByteArray) {
    val demo = Demo(land, Demo.ITEM_COUNT, 1920, 1080)
    val box = ScreenBox(100f, 50f, 1820f, 1030f)
    val polygon = ScreenPolygon(
        FloatArray(40) {
            val angle = 2 * PI * (it / 2) / 20
            if (it % 2 == 0) 960 + 800 * cos(angle).toFloat() else 540 + 500 * sin(angle).toFloat()
        },
    )
    for (globe in listOf(false, true)) {
        if (globe) demo.scene.showGlobe()
        for ((name, area) in listOf("a box" to box, "a polygon with 20 corners" to polygon)) {
            val millis = measure {
                demo.list.selection.pick(demo.scene.itemsIn(area, 500))
                demo.list.selection.size.toDouble()
            }
            val place = if (globe) "3D globe" else "flat map"
            println("  Select the items in $name among 100,000, $place (${demo.list.selection.size} found): ${millis.rounded()} ms")
        }
    }
}

/** 10,000 shapes of four kinds, all over the world. */
private fun shapes() {
    val random = Random(6)
    val layer = ShapeLayer()
    val scene = MapScene(MapView(WebMercator, 1920, 1080), emptyList(), MovingItems(0))
    scene.addShapes(layer)
    val renderer = MapRenderer(NullDevice(), scene, 0)
    fun ring(points: Int, x: Double, y: Double) = DoubleArray(points * 2) {
        val angle = 2 * PI * (it / 2) / points
        val radius = random.nextDouble(0.3, 0.6)
        if (it % 2 == 0) x + radius * cos(angle) else y + radius * sin(angle)
    }
    fun shape(kind: Int): Shape {
        val x = random.nextDouble(-179.0, 179.0)
        val y = random.nextDouble(5.0, 75.0)
        return Shape(
            when (kind % 4) {
                0 -> PolygonForm(listOf(ring(40, x, y)))
                1 -> EllipseForm(x, y, 40_000.0)
                2 -> LineForm(ring(20, x, y))
                else -> RectangleForm(x, y, 60_000.0, 30_000.0, 20.0)
            },
        )
    }
    val ids = List(10_000) { layer.add(shape(it)) }
    for (projection in listOf(WebMercator, TransverseMercator.utm(35, north = true), PolarStereographic.ARCTIC)) {
        val change = measure(runs = 9) {
            scene.changeProjection(projection)
            renderer.draw(0, 5f)
            0.0
        }
        println("  Change projection of 10,000 shapes to ${projection.name}: ${change.rounded(1)} ms")
    }
    scene.changeProjection(WebMercator)
    val moved = layer[ids[5000]]!!
    val edit = measure(runs = 101) {
        val form = moved.form.moved(doubleArrayOf(0.0, 0.0), doubleArrayOf(random.nextDouble(), 0.0))
        layer[ids[5000]] = moved.copy(form = form)
        renderer.draw(0, 5f)
        0.0
    }
    println("  Move one of them and draw, before the upload: ${edit.rounded(3)} ms")
    var hits = 0
    val pick = measure(runs = 101) {
        if (scene.shapeAt(layer, random.nextFloat() * 1920, random.nextFloat() * 1080, 5f) >= 0) hits++
        0.0
    }
    println("  Find the shape under the pointer: ${pick.rounded(3)} ms")
    // As uneven as a coastline.
    val large = DoubleArray(200_000) {
        val angle = 2 * PI * (it / 2) / 100_000
        val radius = 5 + sin(7 * angle) + 0.3 * sin(90 * angle) + 0.02 * sin(2500 * angle) + random.nextDouble(0.0001)
        if (it % 2 == 0) radius * cos(angle) else radius * sin(angle)
    }
    val triangulator = Triangulator()
    val cut = measure(runs = 9) { triangulator.triangulate(large, intArrayOf(large.size / 2)).toDouble() }
    println("  Cut a polygon with 100,000 points into triangles: ${cut.rounded(1)} ms")
}

/** The item list, half a second after it was last brought up to date. */
private fun itemList(land: ByteArray) {
    val demo = Demo(land, Demo.ITEM_COUNT, 1920, 1080)
    val table = demo.list.table
    var now = 0.0
    fun refresh(name: String, change: () -> Unit = {}) {
        val millis = measure(
            prepare = {
                now += 500
                demo.feed.advance(now)
                change()
            },
        ) {
            table.refresh()
            table.rowCount.toDouble()
        }
        println("  List of 100,000 items, $name (${table.rowCount} rows): ${millis.rounded()} ms")
    }
    table.sort(table.column("course"))
    refresh("sorted by a live value")
    var descending = false
    refresh("sorted the other way round") {
        descending = !descending
        table.sort(table.column("course"), descending)
    }
    table.setFilter(table.column("speed"), Filter.Range(from = 400.0))
    refresh("sorted and filtered by live values")
    table.clearFilters()
    table.sort(null)
    refresh("searched by name") {
        table.search = ""
        table.search = "hos 12"
    }
}

private fun parsing(land: ByteArray) {
    val landText = land.decodeToString()
    compare(
        "coastlines, ${land.size / 1000} KB",
        ours = measure { GeoJson.read(land).geometries.x(0) },
        spatialK = measure { MultiPolygon.fromJson(landText).coordinates.size.toDouble() },
    )
    val features = features()
    val featuresText = features.decodeToString()
    compare(
        "10,000 features with properties, ${features.size / 1000} KB",
        ours = measure { GeoJson.read(features).geometries.x(0) },
        spatialK = measure { parseFeatures(featuresText) },
    )
    val data = GeoJson.read(features)
    val withProperties = measure {
        val read = GeoJson.read(features)
        var sum = 0
        for (i in 0 until read.geometries.size) sum += read.properties(i).size
        sum.toDouble()
    }
    println("    The AoB's GIS when every property is read too: ${withProperties.rounded()} ms (${data.geometries.size} features)")
}

private fun parseFeatures(text: String): Double =
    FeatureCollection.fromJson<LineString, JsonObject>(text).features.size.toDouble()

private fun compare(name: String, ours: Double, spatialK: Double) = println(
    "  Parse GeoJSON, $name: ${ours.rounded()} ms, Spatial K ${spatialK.rounded()} ms " +
        "(${(spatialK / ours).rounded(1)} times as fast)",
)

private fun features(): ByteArray {
    val random = Random(5)
    return buildString {
        append("""{"type":"FeatureCollection","features":[""")
        repeat(10_000) { id ->
            if (id > 0) append(',')
            append("""{"type":"Feature","properties":{"id":$id,"name":"Track $id","speed":${random.nextInt(300)},"active":true},""")
            append(""""geometry":{"type":"LineString","coordinates":[""")
            repeat(10) {
                if (it > 0) append(',')
                append("[${random.nextDouble(-180.0, 180.0)},${random.nextDouble(-90.0, 90.0)}]")
            }
            append("]}}")
        }
        append("]}")
    }.encodeToByteArray()
}

private fun index() {
    val random = Random(9)
    val count = 100_000
    val boxes = DoubleArray(count * 4)
    for (i in 0 until count) {
        boxes[i * 4] = random.nextDouble(-180.0, 179.0)
        boxes[i * 4 + 1] = random.nextDouble(-90.0, 89.0)
        boxes[i * 4 + 2] = boxes[i * 4] + 0.1
        boxes[i * 4 + 3] = boxes[i * 4 + 1] + 0.1
    }
    val build = measure { PackedRTree.build(boxes).size.toDouble() }
    val tree = PackedRTree.build(boxes)
    var found = 0
    val search = measure {
        found = 0
        for (i in 0 until 1000) {
            val x = -180.0 + i * 0.35
            tree.search(x, 10.0, x + 5, 15.0) { found++; true }
        }
        found.toDouble()
    }
    println("  Index 100,000 boxes: ${build.rounded()} ms. One search with about ${found / 1000} results: ${(search).rounded()} µs")
}

/** Accepts every drawing command and does nothing, so that only our own work is measured. */
internal class NullDevice : GraphicsDevice {
    private var last = 0
    override fun createPipeline(vertexShader: String, fragmentShader: String, attributes: List<Attribute>, blends: Boolean) = last++
    override fun createBuffer(pipeline: Int) = last++
    override fun resizeBuffer(buffer: Int, size: Int) = Unit
    override fun writeBuffer(buffer: Int, data: IntArray, from: Int, to: Int) = Unit
    override fun createTexture(mipmaps: Boolean) = 0
    override fun resizeTexture(texture: Int, width: Int, height: Int) = Unit
    override fun writeTexture(texture: Int, x: Int, y: Int, width: Int, height: Int, pixels: IntArray, from: Int) = Unit
    override fun bindTexture(texture: Int) = Unit
    override fun beginFrame(width: Int, height: Int, rgb: Int) = Unit
    override fun beginGroup() = Unit
    override fun endGroup() = 0
    override fun draw(pipeline: Int, buffer: Int, instances: Int, ints: IntArray, floats: FloatArray) = Unit
}
