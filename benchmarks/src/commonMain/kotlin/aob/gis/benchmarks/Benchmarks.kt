package aob.gis.benchmarks

import aob.gis.formats.GeoJson
import aob.gis.index.PackedRTree
import aob.gis.map.Attribute
import aob.gis.map.Glyph
import aob.gis.map.GraphicsDevice
import aob.gis.map.IconImage
import aob.gis.map.ItemClustering
import aob.gis.map.LabelFont
import aob.gis.map.MapRenderer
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
import kotlin.math.round
import kotlin.random.Random
import kotlin.time.TimeSource

/** Runs every benchmark that needs only the processor, and prints one line for each. */
internal fun runBenchmarks(platform: String, landGeoJson: ByteArray) {
    println(platform)
    projections()
    projectionChange(landGeoJson)
    frameWork(landGeoJson)
    labels(landGeoJson)
    grouping(landGeoJson)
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
private fun measure(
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

private fun Double.rounded(digits: Int = 2): String {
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
    println("    AoB GIS when every property is read too: ${withProperties.rounded()} ms (${data.geometries.size} features)")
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
private class NullDevice : GraphicsDevice {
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
    override fun draw(pipeline: Int, buffer: Int, instances: Int, ints: IntArray, floats: FloatArray) = Unit
}
