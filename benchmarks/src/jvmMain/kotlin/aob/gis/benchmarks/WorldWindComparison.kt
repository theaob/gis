package aob.gis.benchmarks

import aob.gis.map.MapRenderer
import aob.gis.prototype.Demo
import aob.gis.prototype.SimulatedFeed
import earth.worldwind.WorldWind
import earth.worldwind.frame.Frame
import earth.worldwind.geom.Angle.Companion.degrees
import earth.worldwind.geom.Position
import earth.worldwind.globe.projection.MercatorProjection
import earth.worldwind.globe.projection.Wgs84Projection
import earth.worldwind.layer.RenderableLayer
import earth.worldwind.render.Color
import earth.worldwind.render.RenderResourceCache
import earth.worldwind.shape.Placemark
import earth.worldwind.shape.PlacemarkAttributes
import earth.worldwind.util.BasicPool

/**
 * One frame at 60 frames per second with every item updated once per second, here and in WorldWind
 * Kotlin. Both draw plain items at the same places over the whole world, without labels and without
 * a map below. The OpenGL calls do nothing, so only the work of the two libraries is measured. A real
 * graphics driver adds its own time for each drawing command.
 */
internal fun compareWithWorldWind(land: ByteArray) {
    println("Processor work per frame, compared with WorldWind Kotlin 2.2.1")
    for (count in listOf(10_000, Demo.ITEM_COUNT)) for (globe in listOf(false, true)) {
        val ours = ourFrame(land, count, globe)
        val (theirs, draws) = worldWindFrame(land, count, globe)
        println(
            "  $count items, ${if (globe) "3D globe" else "flat map"}: ${ours.rounded(3)} ms, WorldWind ${theirs.rounded(1)} ms " +
                "with $draws drawing commands (${(theirs / ours).rounded(0)} times as fast)",
        )
    }
}

private const val WIDTH = 1920
private const val HEIGHT = 1080
private const val ITEM_PIXELS = 5f

private fun ourFrame(land: ByteArray, count: Int, globe: Boolean): Double {
    val demo = Demo(land, count, WIDTH, HEIGHT)
    if (globe) demo.scene.showGlobe(0)
    val renderer = MapRenderer(NullDevice(), demo.scene, 0)
    var now = 0.0
    return measure(runs = 101) {
        now += 1000.0 / 60
        demo.feed.advance(now)
        renderer.draw(now.toInt(), ITEM_PIXELS)
        now
    }
}

/** Milliseconds, and drawing commands per frame. */
private fun worldWindFrame(land: ByteArray, count: Int, globe: Boolean): Pair<Double, Long> {
    // The same places, so that as many items are on the screen.
    val demo = Demo(land, count, WIDTH, HEIGHT)
    val items = demo.scene.items
    val looks = SimulatedFeed.SIDE_COLORS.map { rgb ->
        PlacemarkAttributes().apply {
            imageColor = Color(rgb shr 16 and 0xFF, rgb shr 8 and 0xFF, rgb and 0xFF)
            imageScale = ITEM_PIXELS.toDouble()
        }
    }
    val placemarks = List(count) {
        val position = Position.fromDegrees(items.latitude(it), items.longitude(it), 0.0)
        Placemark(position, looks[demo.feed.sides[it].toInt()])
    }
    val gl = NullKgl()
    val engine = WorldWind(gl, RenderResourceCache())
    engine.globe.projection = if (globe) Wgs84Projection() else MercatorProjection()
    engine.setupDrawContext()
    engine.setupViewport(WIDTH, HEIGHT, 1f)
    engine.camera.position.set(0.0.degrees, 0.0.degrees, engine.distanceToViewGlobeExtents * if (globe) 1.1 else 3.0)
    engine.layers.addLayer(RenderableLayer("Items").apply { addAllRenderables(placemarks) })
    val pool = BasicPool<Frame>()
    var turn = 0
    fun frame(): Double {
        repeat(count / 60) {
            val position = placemarks[turn].position
            position.setDegrees(position.latitude.inDegrees + 0.0001, position.longitude.inDegrees, 0.0)
            turn = (turn + 1) % count
        }
        val frame = Frame.obtain(pool)
        engine.renderFrame(frame)
        engine.drawFrame(frame)
        frame.recycle()
        return turn.toDouble()
    }
    val millis = measure(runs = 101) { frame() }
    val before = gl.draws
    frame()
    return millis to gl.draws - before
}
