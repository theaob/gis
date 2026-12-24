package aob.gis.wfs

import aob.gis.geometry.Bounds
import aob.gis.geometry.GeometryType
import aob.gis.map.MapScene
import aob.gis.map.MapView
import aob.gis.map.MovingItems
import aob.gis.projection.WebMercator
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.coroutines.Continuation
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.startCoroutine
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Loads from a small server of its own, which has a point on every whole degree. */
class WfsLayerTest {
    private val requests = CopyOnWriteArrayList<Map<String, String>>()
    private var sendsLatitudeFirst = false
    private var failure: Pair<Int, String>? = null
    private var mostAtOnce = Int.MAX_VALUE

    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/wfs", ::answer)
        start()
    }
    private val url = "http://127.0.0.1:${server.address.port}/wfs?map=x"
    private var time = 0

    @AfterTest
    fun stop() = server.stop(0)

    private fun answer(exchange: HttpExchange) {
        val query = exchange.requestURI.query.split('&').associate { it.substringBefore('=') to it.substringAfter('=') }
        requests += query
        val (status, text) = failure ?: (200 to if (query["REQUEST"] == "GetCapabilities") CAPABILITIES else features(query))
        val bytes = text.encodeToByteArray()
        exchange.sendResponseHeaders(status, bytes.size.toLong())
        exchange.responseBody.use { it.write(bytes) }
    }

    private fun features(query: Map<String, String>): String {
        val (south, west, north, east) = query["BBOX"]?.split(',')?.take(4)?.map { it.toDouble() } ?: listOf(-90.0, -180.0, 90.0, 180.0)
        val places = (-180..180).flatMap { x -> (-90..90).map { x to it } }
            .filter { (x, y) -> x.toDouble() in west..east && y.toDouble() in south..north }
        val sent = places.take(minOf(query.getValue("COUNT").toInt(), mostAtOnce))
        return sent.joinToString(",", """{"type":"FeatureCollection","numberMatched":${places.size},"features":[""", "]}") { (x, y) ->
            val (first, second) = if (sendsLatitudeFirst) y to x else x to y
            """{"type":"Feature","id":"p.$x.$y","properties":{"x":$x,"y":$y},"geometry":{"type":"Point","coordinates":[$first,$second]}}"""
        }
    }

    private fun <T> run(action: suspend () -> T): T {
        var result: Result<T>? = null
        val done = java.util.concurrent.CountDownLatch(1)
        action.startCoroutine(Continuation(EmptyCoroutineContext) {
            result = it
            done.countDown()
        })
        assertTrue(done.await(10, java.util.concurrent.TimeUnit.SECONDS))
        return checkNotNull(result).getOrThrow()
    }

    private val featureRequests get() = requests.filter { it["REQUEST"] == "GetFeature" }

    private fun scene() = MapScene(MapView(WebMercator, 1000, 700), emptyList(), MovingItems(1))

    /** Lets time pass until nothing is loading. */
    private fun WfsLayer.settle(view: MapView) {
        update(view, time)
        time += 1000
        update(view, time)
        val end = System.nanoTime() + 10_000_000_000
        while (isLoading) {
            assertTrue(System.nanoTime() < end, "it never ends")
            Thread.sleep(2)
            update(view, time)
        }
        update(view, time)
    }

    @Test
    fun readsFeaturesWithTheirProperties() {
        val service = run { WfsService.open("$url&service=WFS&request=GetFeature") }
        assertEquals("x", requests[0]["map"])
        val answer = run { service.features(service.types[0], Bounds(28.5, 40.5, 30.5, 41.5)) }
        assertEquals(2, answer.size)
        assertEquals(2, answer.matched)
        assertTrue(answer.isComplete)
        assertEquals(listOf(29.0, 41.0, 30.0, 41.0), answer.data.geometries.coordinates.toList())
        assertEquals(mapOf("x" to 29.0, "y" to 41.0), answer.data.properties(0))
        val part = run { service.features(service.types[0], limit = 10) }
        assertFalse(part.isComplete)
        assertEquals(361 * 181, part.matched)
    }

    @Test
    fun turnsPositionsWithLatitudeFirst() {
        sendsLatitudeFirst = true
        val service = run { WfsService.open(url) }
        val answer = run { service.features(service.types[0], Bounds(28.5, 40.5, 30.5, 41.5)) }
        assertEquals(listOf(29.0, 41.0, 30.0, 41.0), answer.data.geometries.coordinates.toList())
        // Here both orders are inside, so only the answer before can tell.
        val square = run { service.features(service.types[0], Bounds(39.5, 39.5, 41.5, 41.5)) }
        assertEquals(listOf(40.0, 40.0, 40.0, 41.0), square.data.geometries.coordinates.toList().take(4))
    }

    @Test
    fun reportsWhatWentWrong() {
        fun problem() = assertFailsWith<WfsException> { run { WfsService.open(url) } }.message.orEmpty()
        failure = 400 to "<ows:ExceptionReport xmlns:ows='o'><ows:Exception><ows:ExceptionText>No\n such layer</ows:ExceptionText></ows:Exception></ows:ExceptionReport>"
        assertContains(problem(), "No such layer")
        failure = 200 to "<ServiceExceptionReport><ServiceException>Not allowed</ServiceException></ServiceExceptionReport>"
        assertContains(problem(), "Not allowed")
        failure = 200 to "<!DOCTYPE html><html><br></html>"
        assertContains(problem(), "web page")
        failure = 503 to "<html><br></html>"
        assertContains(problem(), "503")
        failure = 200 to "{}"
        assertContains(problem(), "no feature service")
        assertContains(assertFailsWith<WfsException> { run { WfsService.open("http://a b/") } }.message.orEmpty(), "valid address")
        assertContains(assertFailsWith<WfsException> { run { WfsService.open("http://127.0.0.1:1/") } }.message.orEmpty(), "can't be reached")
    }

    @Test
    fun loadsWhatIsOnTheScreen() {
        val scene = scene()
        val layer = run { WfsService.open(url) }.let { WfsLayer(it, it.types[0]) }
        scene.addShapes(layer.shapes)
        scene.view.lookAt(29.0, 41.0, 1000.0)
        layer.settle(scene.view)
        assertEquals("", layer.problem)
        assertEquals(1, featureRequests.size)
        assertTrue(layer.isComplete)
        assertEquals(layer.featureCount, layer.shapes.size)
        assertEquals(layer.featureCount, layer.matchedCount)

        val (x, y) = scene.view.toPixel(30.0, 42.0)
        val feature = assertNotNull(layer.featureAt(scene, x.toFloat(), y.toFloat(), 3f))
        assertEquals("p.30.42", feature.id)
        assertEquals(GeometryType.POINT, feature.type)
        assertEquals(mapOf("x" to 30.0, "y" to 42.0), feature.properties)
        assertEquals(1, layer.shapesOf(feature).size)
        assertNull(layer.featureAt(scene, x.toFloat() + 30, y.toFloat(), 3f))

        // Short ways and closer views need nothing new.
        scene.view.pan(100.0, 50.0)
        layer.settle(scene.view)
        scene.view.zoom(4.0, 500.0, 350.0)
        layer.settle(scene.view)
        assertEquals(1, featureRequests.size)

        scene.view.lookAt(-70.0, -30.0)
        // Nothing loads while the map moves.
        layer.update(scene.view, time)
        assertFalse(layer.isLoading)
        layer.settle(scene.view)
        assertEquals(2, featureRequests.size)
        assertNull(layer.featureOf(1), "the old features are gone")

        layer.shapes.isVisible = false
        scene.view.lookAt(100.0, 10.0)
        layer.settle(scene.view)
        assertEquals(2, featureRequests.size, "a hidden layer loads nothing")

        layer.shapes.isVisible = true
        layer.settle(scene.view)
        layer.reload()
        layer.settle(scene.view)
        assertEquals(4, featureRequests.size)
    }

    @Test
    fun loadsMoreWhenCloser() {
        val scene = scene()
        val layer = run { WfsService.open(url) }.let { WfsLayer(it, it.types[0], limit = 1000) }
        scene.addShapes(layer.shapes)
        layer.settle(scene.view)
        assertEquals(1000, layer.featureCount)
        assertEquals(361 * 181, layer.matchedCount)
        layer.settle(scene.view)
        assertEquals(1, featureRequests.size, "the same view is not loaded again")
        scene.view.lookAt(10.0, 10.0, 2000.0)
        layer.settle(scene.view)
        assertTrue(layer.isComplete)
        assertEquals(2, featureRequests.size)
    }

    @Test
    fun loadsBothSidesOfLongitude180Once() {
        val scene = scene()
        val layer = run { WfsService.open(url) }.let { WfsLayer(it, it.types[0]) }
        scene.addShapes(layer.shapes)
        scene.view.lookAt(179.8, 0.0, 1000.0)
        layer.settle(scene.view)
        assertEquals(2, featureRequests.size)
        val longitudes = layer.shapes.ids.mapNotNull { layer.featureOf(it)?.properties?.get("x") as? Double }
        assertTrue(-179.0 in longitudes && 179.0 in longitudes)
        assertTrue(longitudes.all { it > 170 || it < -170 })
        assertEquals(longitudes.size, layer.featureCount)
    }

    @Test
    fun triesAgainAfterAProblem() {
        val scene = scene()
        val layer = run { WfsService.open(url) }.let { WfsLayer(it, it.types[0]) }
        scene.addShapes(layer.shapes)
        scene.view.lookAt(29.0, 41.0, 1000.0)
        failure = 500 to ""
        layer.settle(scene.view)
        assertContains(layer.problem, "500")
        assertEquals(1, featureRequests.size)
        layer.settle(scene.view)
        assertEquals(1, featureRequests.size, "it waits a little")
        failure = null
        time += 10_000
        layer.settle(scene.view)
        assertEquals("", layer.problem)
        assertTrue(layer.featureCount > 0)
    }

    private companion object {
        const val CAPABILITIES = """<WFS_Capabilities version="2.0.0"><OperationsMetadata><Operation name="GetFeature">
            <Parameter name="outputFormat"><AllowedValues><Value>application/json</Value></AllowedValues></Parameter></Operation></OperationsMetadata>
            <FeatureTypeList><FeatureType><Name>p</Name><Title>Points</Title><DefaultCRS>urn:ogc:def:crs:EPSG::4326</DefaultCRS></FeatureType>
            </FeatureTypeList></WFS_Capabilities>"""
    }
}
