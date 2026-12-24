package aob.gis.prototype

import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FeatureServicesTest {
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/wfs") { exchange ->
            val bytes = (if ("GetCapabilities" in exchange.requestURI.query) CAPABILITIES else FEATURES).encodeToByteArray()
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        start()
    }
    private val land = """{"type":"LineString","coordinates":[[0,0],[1,1]]}""".encodeToByteArray()
    private val demo = Demo(land, itemCount = 1, width = 800, height = 600)
    private val services = demo.services
    private var time = 0

    @AfterTest
    fun stop() = server.stop(0)

    private fun waitUntil(isDone: () -> Boolean) {
        val end = System.nanoTime() + 10_000_000_000
        while (!isDone()) {
            assertTrue(System.nanoTime() < end, "it never ends")
            Thread.sleep(2)
            time += 100
            services.update(time)
        }
    }

    private fun connect(path: String = "wfs") {
        services.connect(" http://127.0.0.1:${server.address.port}/$path ")
        assertTrue(services.isConnecting)
        waitUntil { !services.isConnecting }
    }

    @Test
    fun addsAndRemovesLayers() {
        connect()
        val (areas, other) = checkNotNull(services.service).types
        services.add(other)
        assertNull(services.layer(other), "it can't be read")
        services.add(areas)
        services.add(areas)
        val layer = assertNotNull(services.layer(areas))
        fun names() = demo.layers.layers.map { it.name }
        assertEquals(listOf("Measurements", "Tactical graphics", "Drawings", "Line of sight", "Moving items", "Areas", "Coastlines", "Grid"), names())
        waitUntil { layer.featureCount > 0 && !layer.isLoading }
        val added = assertNotNull(demo.layers.added[layer.shapes])
        assertEquals("1 feature here", added.note())

        // The same data from a new connection is another layer, with its own name.
        connect()
        services.add(services.service!!.types[0])
        assertEquals(listOf("Measurements", "Tactical graphics", "Drawings", "Line of sight", "Moving items", "Areas (2)", "Areas", "Coastlines", "Grid"), names())

        added.remove()
        assertFalse(layer.shapes in demo.scene.layers)
        assertEquals(1, services.layers.size)
        assertEquals(1, demo.layers.added.size)
    }

    @Test
    fun showsThePropertiesOfAFeature() {
        connect()
        val type = services.service!!.types[0]
        services.add(type)
        val layer = services.layer(type)!!
        waitUntil { layer.featureCount > 0 }
        val (x, y) = demo.scene.view.toPixel(20.0, 20.0)
        assertTrue(services.pickAt(x.toFloat(), y.toFloat()))
        val picked = assertNotNull(services.picked)
        assertEquals("Alpha", picked.title)
        assertEquals(listOf("Name" to "Alpha", "size" to "12", "none" to ""), picked.properties)
        val shape = layer.shapesOf(picked.feature).single()
        assertEquals(0xFFFFFF, layer.shapes[shape]?.style?.lineRgb)
        assertFalse(services.pickAt(5f, 5f))
        assertNull(services.picked)
        assertEquals(0xF4A259, layer.shapes[shape]?.style?.lineRgb)
    }

    @Test
    fun tellsWhatIsWrong() {
        connect("nothing")
        assertNull(services.service)
        assertContains(services.problem, "server")
        connect()
        assertEquals("", services.problem)
    }

    @Test
    fun theBenchmarkHidesThem() {
        connect()
        services.add(services.service!!.types[0])
        val shapes = services.layers[0].shapes
        shapes.opacity = 0.5f
        val benchmark = Benchmark(demo, "Test", items = 200)
        assertFalse(shapes.isVisible)
        benchmark.cancel()
        assertTrue(shapes.isVisible)
        assertEquals(0.5f, shapes.opacity)
    }

    private companion object {
        const val CAPABILITIES = """<WFS_Capabilities version="2.0.0"><FeatureTypeList>
            <FeatureType><Name>a</Name><Title>Areas</Title><OutputFormats><Format>application/json</Format></OutputFormats></FeatureType>
            <FeatureType><Name>b</Name><OutputFormats><Format>GML3</Format></OutputFormats></FeatureType>
            </FeatureTypeList></WFS_Capabilities>"""
        const val FEATURES = """{"type":"FeatureCollection","features":[{"type":"Feature","id":"a.1",
            "properties":{"Name":"Alpha","size":12,"none":null},
            "geometry":{"type":"Polygon","coordinates":[[[10,10],[30,10],[30,30],[10,30],[10,10]]]}}]}"""
    }
}
